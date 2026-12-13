package local.replive.replay;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

final class ReplayPrimeArchive {
    static final String TABLE = "prime_chat_messages";
    private static final String COLUMNS = "talent_id,member_id,message_id,room_name,background_path,my_role,sender_role,"
            + "message_type,sender_name,content,reaction,image_path,video_path,thumbnail_path,sent_at_ms,deleted";
    private static final int COLUMN_COUNT = 16;
    private static final String FIELDS = "message_id,sender_role,message_type,sender_name,content,reaction,image_path,video_path,thumbnail_path,sent_at_ms";

    static final class Room {
        final String talentId, memberId, name, background, preview;
        final int myRole;
        final long firstSentAt;

        Room(Cursor row) {
            talentId = row.getString(0);
            memberId = row.getString(1);
            name = row.getString(2);
            background = row.getString(3);
            myRole = row.getInt(4);
            preview = row.isNull(5) ? "" : row.getString(5);
            firstSentAt = row.getLong(6);
        }
    }

    static final class Message {
        final String id, sender, content, reaction, image, video, thumbnail;
        final int role, type;
        final long sentAt;

        Message(Cursor row) {
            id = row.getString(0);
            role = row.getInt(1);
            type = row.getInt(2);
            sender = row.getString(3);
            content = row.getString(4);
            reaction = row.getString(5);
            image = row.getString(6);
            video = row.getString(7);
            thumbnail = row.getString(8);
            sentAt = row.getLong(9);
        }
    }

    private ReplayPrimeArchive() { }

    static boolean hasSource(SQLiteDatabase source) {
        HashSet<String> columns = new HashSet<>();
        try (Cursor row = source.rawQuery("PRAGMA table_info(" + TABLE + ")", null)) {
            int name = row.getColumnIndexOrThrow("name");
            while (row.moveToNext()) columns.add(row.getString(name));
        }
        return columns.containsAll(java.util.Arrays.asList(COLUMNS.split(",")));
    }

    static void copy(SQLiteDatabase source, SQLiteDatabase destination) throws IOException {
        destination.execSQL("CREATE TABLE " + TABLE + " (talent_id TEXT NOT NULL,member_id TEXT NOT NULL,"
                + "message_id TEXT NOT NULL,room_name TEXT NOT NULL,background_path TEXT NOT NULL,my_role INTEGER NOT NULL,"
                + "sender_role INTEGER NOT NULL,message_type INTEGER NOT NULL,sender_name TEXT NOT NULL,content TEXT NOT NULL,"
                + "reaction TEXT NOT NULL,image_path TEXT NOT NULL,video_path TEXT NOT NULL,thumbnail_path TEXT NOT NULL,"
                + "sent_at_ms INTEGER NOT NULL,deleted INTEGER NOT NULL,PRIMARY KEY(talent_id,member_id,message_id))");
        destination.execSQL("CREATE INDEX prime_history ON " + TABLE + "(talent_id,member_id,deleted,sent_at_ms,message_id)");
        if (!hasSource(source)) return;
        try (Cursor row = source.rawQuery("SELECT " + COLUMNS + " FROM " + TABLE, null)) {
            while (row.moveToNext()) {
                String talent = row.getString(0), member = row.getString(1), id = row.getString(2);
                if (talent == null || talent.isEmpty() || member == null || member.isEmpty() || id == null) {
                    throw new IOException("Prime Chat 存档包含无效的房间或消息标识");
                }
                if (!id.isEmpty() && row.getInt(15) == 0 && row.getLong(14) <= 0) {
                    throw new IOException("Prime Chat 存档包含无效的消息时间");
                }
                Object[] values = new Object[COLUMN_COUNT];
                for (int i = 0; i < values.length; i++) values[i] = row.isNull(i) ? "" : row.getString(i);
                for (int i : new int[]{4, 11, 12, 13}) {
                    String path = (String) values[i];
                    if (!path.isEmpty()) {
                        try { values[i] = SourceSnapshot.normalizeMedia(path); }
                        catch (IOException ignored) { values[i] = ""; }
                    }
                }
                destination.execSQL("INSERT INTO " + TABLE + "(" + COLUMNS + ") VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)", values);
            }
        }
    }

    static List<Room> rooms(SQLiteDatabase db) {
        if (!hasSource(db)) return Collections.emptyList();
        List<Room> rooms = new ArrayList<>();
        String sql = "SELECT r.talent_id,r.member_id,r.room_name,r.background_path,r.my_role,"
                + "CASE m.message_type WHEN 2 THEN '写真' WHEN 3 THEN '動画' ELSE m.content END,"
                + "(SELECT MIN(p.sent_at_ms) FROM " + TABLE + " p WHERE p.talent_id=r.talent_id "
                + "AND p.member_id=r.member_id AND p.deleted=0 AND p.message_id<>'') "
                + "FROM " + TABLE + " r LEFT JOIN " + TABLE + " m ON m.rowid=(SELECT p.rowid FROM " + TABLE + " p "
                + "WHERE p.talent_id=r.talent_id AND p.member_id=r.member_id AND p.deleted=0 AND p.message_id<>'' "
                + "ORDER BY p.sent_at_ms DESC,p.message_id DESC LIMIT 1) WHERE r.message_id='' "
                + "ORDER BY m.sent_at_ms DESC,r.room_name,r.talent_id,r.member_id";
        try (Cursor row = db.rawQuery(sql, null)) { while (row.moveToNext()) rooms.add(new Room(row)); }
        return rooms;
    }

    static List<Message> page(SQLiteDatabase db, Room room, Message earlier, int limit) {
        if (!hasSource(db)) return Collections.emptyList();
        List<Message> messages = new ArrayList<>();
        List<String> args = new ArrayList<>();
        Collections.addAll(args, room.talentId, room.memberId);
        String sql = "SELECT " + FIELDS + " FROM " + TABLE + " WHERE talent_id=? AND member_id=? AND message_id<>'' AND deleted=0";
        if (earlier != null) {
            sql += " AND (sent_at_ms < ? OR (sent_at_ms = ? AND message_id < ?))";
            Collections.addAll(args, Long.toString(earlier.sentAt), Long.toString(earlier.sentAt), earlier.id);
        }
        sql += " ORDER BY sent_at_ms DESC,message_id DESC LIMIT ?";
        args.add(Integer.toString(limit));
        try (Cursor row = db.rawQuery(sql, args.toArray(new String[0]))) { while (row.moveToNext()) messages.add(new Message(row)); }
        return messages;
    }
}
