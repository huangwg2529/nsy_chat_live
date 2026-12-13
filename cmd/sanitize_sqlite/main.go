// 单独编译：go build -o sanitize_sqlite.exe ./cmd/sanitize_sqlite
package main

import (
	"database/sql"
	"fmt"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"

	_ "github.com/glebarez/go-sqlite"
)

func main() {
	exe, err := os.Executable()
	if err == nil {
		err = run(filepath.Dir(exe))
	}
	if err != nil {
		fmt.Fprintln(os.Stderr, "脱敏失败：", err)
	}
	if runtime.GOOS == "windows" {
		fmt.Println("按任意键退出（包括 Enter 或 Ctrl+C）…")
		pause := exec.Command("cmd.exe", "/d", "/c", "pause")
		pause.Stdin = os.Stdin
		if pause.Run() != nil {
			_, _ = os.Stdin.Read(make([]byte, 1))
		}
	}
	if err != nil {
		os.Exit(1)
	}
}

func run(dir string) error {
	source := filepath.Join(dir, "sqlite.db")
	output := filepath.Join(dir, "sqlite脱敏.db")
	info, err := os.Stat(source)
	if err != nil {
		return err
	}
	if dst, err := os.Stat(output); err == nil && os.SameFile(info, dst) {
		return fmt.Errorf("输出与原库指向同一文件")
	}
	tmp, err := os.MkdirTemp(dir, ".sanitize-*")
	if err != nil {
		return err
	}
	defer os.RemoveAll(tmp)
	copyPath := filepath.Join(tmp, "copy.db")
	if err := snapshot(source, copyPath); err != nil {
		return fmt.Errorf("只读备份失败：%w", err)
	}
	var report strings.Builder
	if err := sanitize(copyPath, &report); err != nil {
		return err
	}
	for _, suffix := range []string{"-wal", "-shm", "-journal"} {
		if _, err := os.Stat(output + suffix); !os.IsNotExist(err) {
			return fmt.Errorf("请先关闭并检查目标库 %s", output)
		}
	}
	if err := os.Rename(copyPath, output); err != nil {
		return err
	}
	fmt.Println("已复制出一份脱敏的 DB，保存在", output)
	fmt.Print(report.String())
	fmt.Println("不影响原有的你自己的 sqlite.db，只需分享复制出来的脱敏 DB（sqlite脱敏.db）即可。")
	return nil
}

func snapshot(source, dst string) error {
	path := "/" + strings.TrimPrefix(filepath.ToSlash(source), "/")
	uri := url.URL{Scheme: "file", Path: path, RawQuery: "mode=ro"}
	db, err := sql.Open("sqlite", uri.String())
	if err != nil {
		return err
	}
	defer db.Close()
	_, err = db.Exec("VACUUM INTO ?", dst)
	return err
}

const chatSenders = `
SELECT 'chat_messages' AS kind, m.rowid AS mid, m.display_name AS sender, r.display_name AS profile, 0 AS role
FROM chat_messages m LEFT JOIN chat_rooms r USING (chat_room_id)`

// Prime 的空 message_id 行是房间资料。协议中角色 1 为声优，2 为会员。
const primeSenders = `
SELECT 'prime_chat_messages', m.rowid, m.sender_name, r.room_name,
       CASE WHEN r.my_role = 2 THEN m.sender_role ELSE -1 END
FROM prime_chat_messages m LEFT JOIN prime_chat_messages r
  ON r.talent_id = m.talent_id AND r.member_id = m.member_id AND r.message_id = ''
WHERE m.message_id <> ''`

func sanitize(path string, report *strings.Builder) error {
	db, err := sql.Open("sqlite", path)
	if err != nil {
		return err
	}
	defer db.Close()
	db.SetMaxOpenConns(1)
	var hasPrime bool
	if err := db.QueryRow(`SELECT EXISTS(SELECT 1 FROM sqlite_master
		WHERE type='table' AND name='prime_chat_messages' COLLATE NOCASE)`).Scan(&hasPrime); err != nil {
		return err
	}
	type chatTable struct{ table, label string }
	chats := []chatTable{{"chat_messages", "普通聊天"}}
	senders := chatSenders
	if hasPrime {
		senders += " UNION ALL " + primeSenders
		chats = append(chats, chatTable{"prime_chat_messages", "Prime Chat"})
	} else {
		fmt.Fprintln(report, "未找到 Prime Chat 表，仅处理普通聊天。")
	}
	if _, err := db.Exec("PRAGMA journal_mode=DELETE; PRAGMA secure_delete=ON; CREATE TEMP TABLE senders AS " + senders); err != nil {
		return err
	}
	var invalid int
	if err := db.QueryRow(`SELECT count(*) FROM senders
		WHERE coalesce(sender,'') = '' OR coalesce(profile,'') = ''
		OR (kind = 'prime_chat_messages' AND role <> CASE WHEN sender=profile THEN 1 ELSE 2 END)`).Scan(&invalid); err != nil {
		return err
	}
	if invalid != 0 {
		return fmt.Errorf("有 %d 条消息缺少昵称或角色与房间不符", invalid)
	}
	names, err := nicknames(db)
	if err != nil {
		return err
	}
	const replacement = "xxx桑"
	if len(names) == 0 {
		fmt.Fprintln(report, "未从本人发送的消息中识别到 ID。")
	} else {
		fmt.Fprintf(report, "您的 ID 是 %s，正文中的这些 ID 统一替换为 %s。\n", strings.Join(names, "、"), replacement)
	}
	var pairs []string
	for _, name := range names {
		pairs = append(pairs, name, replacement)
	}
	mask := strings.NewReplacer(pairs...)
	var totalChanged int
	var totalDeleted int64
	for _, chat := range chats {
		table := chat.table
		result, err := db.Exec("DELETE FROM "+table+" WHERE rowid IN (SELECT mid FROM senders WHERE kind=? AND sender<>profile)", table)
		if err != nil {
			return err
		}
		deleted, err := result.RowsAffected()
		if err != nil {
			return err
		}
		count, err := redact(db, table, mask)
		if err != nil {
			return err
		}
		fmt.Fprintf(report, "%s　替换了 %d 条消息中的 ID，移除了 %d 条本人消息。\n", chat.label, count, deleted)
		totalChanged += count
		totalDeleted += deleted
	}
	fmt.Fprintf(report, "合计替换了 %d 条消息中的 ID，移除了 %d 条本人消息。\n", totalChanged, totalDeleted)
	if _, err := db.Exec("VACUUM"); err != nil {
		return err
	}
	var check string
	if err := db.QueryRow("PRAGMA integrity_check").Scan(&check); err != nil {
		return err
	}
	if check != "ok" {
		return fmt.Errorf("副本完整性检查失败：%s", check)
	}
	return nil
}

func nicknames(db *sql.DB) ([]string, error) {
	rows, err := db.Query("SELECT DISTINCT sender FROM senders WHERE sender<>profile ORDER BY length(sender) DESC, sender")
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var names []string
	for rows.Next() {
		var name string
		if err := rows.Scan(&name); err != nil {
			return nil, err
		}
		names = append(names, name)
	}
	return names, rows.Err()
}

func redact(db *sql.DB, table string, mask *strings.Replacer) (int, error) {
	rows, err := db.Query("SELECT rowid, content FROM " + table + " WHERE content IS NOT NULL")
	if err != nil {
		return 0, err
	}
	defer rows.Close()
	changes := make(map[int64]string)
	for rows.Next() {
		var id int64
		var body string
		if err := rows.Scan(&id, &body); err != nil {
			return 0, err
		}
		if masked := mask.Replace(body); masked != body {
			changes[id] = masked
		}
	}
	if err := rows.Err(); err != nil {
		return 0, err
	}
	tx, err := db.Begin()
	if err != nil {
		return 0, err
	}
	defer tx.Rollback()
	for id, body := range changes {
		if _, err := tx.Exec("UPDATE "+table+" SET content=? WHERE rowid=?", body, id); err != nil {
			return 0, err
		}
	}
	return len(changes), tx.Commit()
}
