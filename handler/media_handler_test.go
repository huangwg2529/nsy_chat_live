package handler

import (
	"os"
	"path/filepath"
	"replive/config"
	"replive/dal"
	"strings"
	"testing"
	"time"

	"github.com/cloudwego/hertz/pkg/app/server"
	"github.com/cloudwego/hertz/pkg/common/ut"
)

func TestLocalMediaEndpoints(t *testing.T) {
	oldCWD, err := os.Getwd()
	if err != nil {
		t.Fatal(err)
	}
	oldConfig := config.Conf
	if err := os.Chdir(t.TempDir()); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() {
		_ = dal.CloseDB()
		_ = os.Chdir(oldCWD)
		config.Conf = oldConfig
	})
	if err := os.WriteFile("config.yaml", []byte("media_path_win: ./media\nmedia_path_linux: ./media\n"), 0600); err != nil {
		t.Fatal(err)
	}
	if err := config.LoadConfig("config.yaml"); err != nil {
		t.Fatal(err)
	}
	if err := dal.InitDB(); err != nil {
		t.Fatal(err)
	}
	dir := filepath.Join("media", "中文 日本語", "2026", "10")
	if err := os.MkdirAll(dir, 0755); err != nil {
		t.Fatal(err)
	}
	root, err := filepath.Abs("media")
	if err != nil {
		t.Fatal(err)
	}
	root, err = filepath.EvalSymlinks(root)
	if err != nil {
		t.Fatal(err)
	}
	mediaFS := newMediaFilesystem(root)
	mediaFS.CacheDuration = 50 * time.Millisecond
	mediaFilesystems.Store(root, mediaFS)
	t.Cleanup(func() {
		// Hertz 会缓存文件句柄，等待过期后 Windows 才能清理临时目录。
		time.Sleep(200 * time.Millisecond)
		mediaFilesystems.Delete(root)
	})
	image := filepath.Join(dir, "image #1.jpeg")
	video := filepath.Join(dir, "video.mp4")
	for _, file := range []string{image, video, "outside.jpeg"} {
		if err := os.WriteFile(file, []byte("0123456789"), 0644); err != nil {
			t.Fatal(err)
		}
	}
	for _, msg := range []dal.ChatMessage{
		{ChatMessageId: "image-id", UserId: "saved-user", ChatRoomId: "saved-room", ImagePath: image, ImageUrl: "https://remote/image"},
		{ChatMessageId: "video-id", VideoPath: video},
		{ChatMessageId: "moved-id", ImagePath: `X:\old\media\中文 日本語\2026\10\image #1.jpeg`},
		{ChatMessageId: "missing-id", ImagePath: filepath.Join(dir, "missing.jpeg")},
		{ChatMessageId: "outside-id", ImagePath: "outside.jpeg"},
		{ChatMessageId: "directory-id", ImagePath: dir},
	} {
		if err := dal.ReadDB().Create(&msg).Error; err != nil {
			t.Fatal(err)
		}
	}
	profileDir := filepath.Join("media", "profile", "中文 日本語", "2026", "10")
	if err := os.MkdirAll(profileDir, 0755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(profileDir, "2026-10-18_avatar.jpeg"), []byte("avatar"), 0644); err != nil {
		t.Fatal(err)
	}
	if err := dal.ReadDB().Create(&dal.ChatRoom{UserId: "saved-user", ChatRoomId: "saved-room", DisplayName: "local-room", AvatarUrl: "https://remote/2026/avatar.jpeg"}).Error; err != nil {
		t.Fatal(err)
	}
	h := server.New()
	h.GET("/api/chat/media/:file", HandleGetChatMedia)
	h.HEAD("/api/chat/media/:file", HandleGetChatMedia)
	h.GET("/api/chat/rooms/:room_id/avatar", HandleGetChatAvatar)
	h.GET("/api/chat/rooms", HandleGetChatRooms)
	h.GET("/api/chat/messages", HandleGetChatMessages)
	avatar := ut.PerformRequest(h.Engine, "GET", "/api/chat/rooms/saved-room/avatar", nil)
	if avatar.Code != 200 || avatar.Body.String() != "avatar" {
		t.Fatalf("local avatar failed: %d %s", avatar.Code, avatar.Body.String())
	}
	rooms := ut.PerformRequest(h.Engine, "GET", "/api/chat/rooms", nil)
	if !strings.Contains(rooms.Body.String(), `"avatar_local_url":"/api/chat/rooms/saved-room/avatar"`) {
		t.Fatal("room DTO missing local avatar URL")
	}
	messages := ut.PerformRequest(h.Engine, "GET", "/api/chat/messages?display_name=local-room", nil)
	if !strings.Contains(messages.Body.String(), `"image_local_url":"/api/chat/media/image-id.image"`) || !strings.Contains(messages.Body.String(), `"image_url":"https://remote/image"`) {
		t.Fatalf("media DTO must expose local URL and preserve remote archive: %s", messages.Body.String())
	}
	for _, tc := range []struct {
		file, method, rangeHeader string
		status                    int
		body                      string
	}{
		{"image-id.image", "GET", "", 200, "0123456789"},
		{"moved-id.image", "GET", "", 200, "0123456789"},
		{"video-id.mp4", "GET", "bytes=2-5", 206, "2345"},
		{"video-id.mp4", "GET", "bytes=5-", 206, "56789"},
		{"video-id.mp4", "GET", "bytes=-3", 206, "789"},
		{"video-id.mp4", "GET", "bytes=100-200", 416, ""},
		{"video-id.mp4", "HEAD", "", 200, ""},
		{"missing-id.image", "GET", "", 404, ""},
		{"unknown-id.image", "GET", "", 404, ""},
		{"outside-id.image", "GET", "", 403, ""},
		{"directory-id.image", "GET", "", 404, ""},
	} {
		t.Run(tc.file+tc.method+tc.rangeHeader, func(t *testing.T) {
			var headers []ut.Header
			if tc.rangeHeader != "" {
				headers = append(headers, ut.Header{Key: "Range", Value: tc.rangeHeader})
			}
			w := ut.PerformRequest(h.Engine, tc.method, "/api/chat/media/"+tc.file, nil, headers...)
			if w.Code != tc.status {
				t.Fatalf("status=%d want=%d body=%s", w.Code, tc.status, w.Body.String())
			}
			if tc.status == 200 || tc.status == 206 {
				if w.Body.String() != tc.body {
					t.Fatalf("body=%q want=%q", w.Body.String(), tc.body)
				}
				if tc.status == 206 && string(w.Header().Peek("Content-Range")) == "" {
					t.Fatal("missing Content-Range")
				}
			}
		})
	}
	w := ut.PerformRequest(h.Engine, "GET", "/api/chat/media/image-id.image", nil)
	modified := string(w.Header().Peek("Last-Modified"))
	if modified == "" {
		t.Fatal("missing Last-Modified")
	}
	w = ut.PerformRequest(h.Engine, "GET", "/api/chat/media/image-id.image", nil, ut.Header{Key: "If-Modified-Since", Value: modified})
	if w.Code != 304 {
		t.Fatalf("conditional request status=%d", w.Code)
	}
	for _, file := range []string{"../outside.jpeg", `..\outside.jpeg`, "/tmp/file"} {
		if id, _ := splitMessageFile(file); id != "" {
			t.Fatalf("unsafe ID accepted: %q", file)
		}
	}
}

func TestLocalMediaURLEscapingAndMissingPaths(t *testing.T) {
	if got := localMediaURL("id #1", "media/image", ".image"); got != "/api/chat/media/id%20%231.image" {
		t.Fatalf("unsafe URL encoding: %s", got)
	}
	if localMediaURL("empty", "", ".image") != "" || localMediaURL("", "media/image", ".image") != "" {
		t.Fatal("missing path or ID must not advertise media")
	}
}
