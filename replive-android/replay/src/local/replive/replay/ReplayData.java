package local.replive.replay;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

final class ReplayData implements AutoCloseable {
    final Context context;
    private SQLiteDatabase db;
    int duration;
    String version, epoch, sourceStart, sourceTree;
    private final File databaseFile;
    private final ReplayState displayState;
    private final java.util.Map<String, Room> roomIndex = new java.util.HashMap<>();

    static final class Room {
        String id, name, sender, avatar;
        int firstDay, duration;
        String sourceStart;
    }
    static final class Message {
        long id;
        String content, media, roomId;
        int type, day, second;
        boolean own;
    }
    static final class Unread {
        final long count;
        final Message first;
        Unread(long count, Message first) { this.count = count; this.first = first; }
    }
    ReplayData(Context context) throws IOException { this(context, new File(context.getFilesDir(), "replay/replay.db")); }
    ReplayData(Context context, File databaseFile) throws IOException {
        this.context = context.getApplicationContext();
        displayState = new ReplayState(this.context);
        this.databaseFile = databaseFile;
        File previousDb = new File(databaseFile.getParentFile(), databaseFile.getName() + ".previous");
        if (!databaseFile.isFile() && previousDb.isFile()) {
            if (!previousDb.renameTo(databaseFile)) throw new IOException("Cannot recover replay database");
        }
        if (!databaseFile.isFile()) throw new IOException("尚未选择包含 sqlite.db 和 media 的数据目录");
        if (!SAFSource.hasCurrentNormalizer(databaseFile)) throw new IOException("离线数据需要按最新发送者规则重新生成");
        open();
    }
    private void open() throws IOException {
        try {
            db = SQLiteDatabase.openDatabase(databaseFile.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
            duration = Integer.parseInt(meta("duration_days"));
            version = meta("data_version");
            String tree = meta("source_tree_uri"), start = meta("source_start");
            sourceTree = tree;
            sourceStart = start;
            epoch = tree == null || start == null ? null : tree + "|" + start;
            if (duration < 1 || duration > 36500 || version == null || version.isEmpty()) throw new IOException("Invalid replay metadata");
            SAFSource.recoverSelection(context, meta("source_tree_uri"));
            loadRooms();
        } catch (Exception e) { close(); throw new IOException("Cannot open replay database", e); }
    }
    private String meta(String key) {
        try (Cursor c = db.rawQuery("SELECT value FROM meta WHERE key=?", new String[]{key})) { return c.moveToFirst() ? c.getString(0) : null; }
    }
    List<Room> rooms() {
        return new ArrayList<>(roomIndex.values()).stream().sorted(java.util.Comparator.comparing((Room r) -> r.name).thenComparing(r -> r.id)).collect(java.util.stream.Collectors.toList());
    }
    List<ReplayPrimeArchive.Room> primeRooms() { return ReplayPrimeArchive.rooms(db); }
    List<ReplayPrimeArchive.Message> primePage(ReplayPrimeArchive.Room room, ReplayPrimeArchive.Message earlier, int limit) {
        return ReplayPrimeArchive.page(db, room, earlier, limit);
    }
    private void loadRooms() {
        List<Room> rooms = new ArrayList<>();
        try (Cursor c = db.rawQuery("SELECT id,name,sender_id,avatar_path FROM rooms ORDER BY name,id", null)) {
            while (c.moveToNext()) {
                Room r = new Room(); r.id = c.getString(0); r.name = c.getString(1); r.sender = c.getString(2); r.avatar = c.getString(3); rooms.add(r);
            }
        }
        for (Room r : rooms) {
            try (Cursor c = db.rawQuery("SELECT MIN(day),MAX(day) FROM messages WHERE room_id=?", new String[]{r.id})) {
                c.moveToFirst(); r.firstDay = c.isNull(0) ? 0 : c.getInt(0); r.duration = c.isNull(0) ? 1 : c.getInt(1) - r.firstDay + 1;
                r.sourceStart = c.isNull(0) || sourceStart == null ? null : java.time.LocalDate.parse(sourceStart).plusDays(r.firstDay).toString();
            }
            roomIndex.put(r.id, r);
        }
    }
    Room room(String id) { Room r = roomIndex.get(id); if (r == null) throw new IllegalArgumentException("Unknown room"); return r; }
    private String sourceDay(String room, int day) { return Integer.toString(Math.addExact(room(room).firstDay, day)); }
    private String visibleMessages(String room) {
        return "m.room_id=? AND (m.day<? OR (m.day=? AND m.second<=?))"
                + (displayState.showOwnMessages(room) ? "" : " AND m.sender_id=r.sender_id");
    }
    private static final String MESSAGE_COLUMNS = "m.id,m.type,m.content,m.media_path,m.day,m.second,m.room_id,m.sender_id<>r.sender_id";
    List<Message> searchHistory(String room, ReplayClock.Frame frame, String keyword) {
        return historyMatches(room, frame, "instr(lower(m.content),lower(?))>0", keyword, "m.day DESC,m.second DESC,m.id DESC", 50);
    }
    Message firstOnDay(String room, ReplayClock.Frame frame, int day) {
        return firstMatch(historyMatches(room, frame, "m.day=?", sourceDay(room, day), "m.second,m.id", 1));
    }
    Message historyMessage(String room, ReplayClock.Frame frame, long id) {
        return firstMatch(historyMatches(room, frame, "m.id=?", Long.toString(id), "m.id", 1));
    }
    private static Message firstMatch(List<Message> matches) {
        return matches.isEmpty() ? null : matches.get(0);
    }
    private List<Message> historyMatches(String room, ReplayClock.Frame frame, String filter, String value, String order, int limit) {
        String cutoff = sourceDay(room, frame.day);
        String[] args = {room, cutoff, cutoff, Integer.toString(frame.second), value};
        List<Message> matches = new ArrayList<>();
        try (Cursor c = db.rawQuery("SELECT " + MESSAGE_COLUMNS + " FROM messages m JOIN rooms r ON r.id=m.room_id WHERE "
                + visibleMessages(room) + " AND " + filter + " ORDER BY " + order + " LIMIT " + limit, args)) {
            while (c.moveToNext()) matches.add(message(c, room(room).firstDay));
        }
        return matches;
    }
    List<Message> messages(String room, ReplayClock.Frame frame, Message before, int limit) {
        String where = visibleMessages(room);
        List<String> args = new ArrayList<>();
        args.add(room); args.add(sourceDay(room, frame.day)); args.add(sourceDay(room, frame.day)); args.add(Integer.toString(frame.second));
        if (before != null) {
            where += " AND (m.day<? OR (m.day=? AND m.second<?) OR (m.day=? AND m.second=? AND m.id<?))";
            args.add(sourceDay(room,before.day)); args.add(sourceDay(room,before.day)); args.add(Integer.toString(before.second));
            args.add(sourceDay(room,before.day)); args.add(Integer.toString(before.second)); args.add(Long.toString(before.id));
        }
        List<Message> messages = new ArrayList<>();
        try (Cursor c = db.rawQuery("SELECT " + MESSAGE_COLUMNS + " FROM messages m JOIN rooms r ON r.id=m.room_id WHERE " + where + " ORDER BY m.day DESC,m.second DESC,m.id DESC LIMIT " + limit, args.toArray(new String[0]))) {
            while (c.moveToNext()) messages.add(message(c, room(room).firstDay));
        }
        return messages;
    }
    Unread unread(String room, ReplayClock.Frame frame, ReplayReadState.Cursor read) {
        String where = "m.room_id=? AND m.sender_id=r.sender_id AND (m.day<? OR (m.day=? AND m.second<=?))";
        List<String> args = new ArrayList<>(); args.add(room); args.add(sourceDay(room,frame.day)); args.add(sourceDay(room,frame.day)); args.add(Integer.toString(frame.second));
        if (read != null && read.cycle == frame.cycle) {
            where += " AND (m.day>? OR (m.day=? AND m.second>?) OR (m.day=? AND m.second=? AND m.id>?))";
            args.add(sourceDay(room,read.day)); args.add(sourceDay(room,read.day)); args.add(Integer.toString(read.second));
            args.add(sourceDay(room,read.day)); args.add(Integer.toString(read.second)); args.add(Long.toString(read.id));
        }
        String[] parameters = args.toArray(new String[0]); long count;
        try (Cursor c = db.rawQuery("SELECT COUNT(*) FROM messages m JOIN rooms r ON r.id=m.room_id WHERE " + where, parameters)) { count = c.moveToFirst() ? c.getLong(0) : 0; }
        if (count == 0) return new Unread(0, null);
        try (Cursor c = db.rawQuery("SELECT " + MESSAGE_COLUMNS + " FROM messages m JOIN rooms r ON r.id=m.room_id WHERE " + where + " ORDER BY m.day,m.second,m.id LIMIT 1", parameters)) {
            return new Unread(count, c.moveToFirst() ? message(c,room(room).firstDay) : null);
        }
    }
    List<Message> messagesAfter(String room, ReplayClock.Frame frame, Message after, int limit) {
        return messagesForward(room, frame, after, false, limit);
    }
    List<Message> messagesStartingAt(String room, ReplayClock.Frame frame, Message start, int limit) {
        return messagesForward(room, frame, start, true, limit);
    }
    private List<Message> messagesForward(String room, ReplayClock.Frame frame, Message boundary, boolean inclusive, int limit) {
        if (limit < 1) return new ArrayList<>();
        String where = visibleMessages(room);
        List<String> args = new ArrayList<>(); args.add(room); args.add(sourceDay(room,frame.day)); args.add(sourceDay(room,frame.day)); args.add(Integer.toString(frame.second));
        if (boundary != null) {
            if (!room.equals(boundary.roomId)) throw new IllegalArgumentException("Message boundary belongs to another room");
            where += " AND (m.day>? OR (m.day=? AND m.second>?) OR (m.day=? AND m.second=? AND m.id" + (inclusive ? ">=" : ">") + "?))";
            args.add(sourceDay(room,boundary.day)); args.add(sourceDay(room,boundary.day)); args.add(Integer.toString(boundary.second));
            args.add(sourceDay(room,boundary.day)); args.add(Integer.toString(boundary.second)); args.add(Long.toString(boundary.id));
        }
        List<Message> result = new ArrayList<>();
        try (Cursor c = db.rawQuery("SELECT " + MESSAGE_COLUMNS + " FROM messages m JOIN rooms r ON r.id=m.room_id WHERE " + where + " ORDER BY m.day,m.second,m.id LIMIT " + limit, args.toArray(new String[0]))) {
            while (c.moveToNext()) result.add(message(c,room(room).firstDay));
        }
        return result;
    }
    private static Message message(Cursor c, int firstDay) {
        Message m = new Message(); m.id = c.getLong(0); m.type = c.getInt(1); m.content = c.getString(2); m.media = c.getString(3);
        m.day = c.getInt(4) - firstDay; m.second = c.getInt(5); m.roomId = c.getString(6); m.own = c.getInt(7) != 0; return m;
    }
    String latestSignature(String room, ReplayClock.Frame frame) {
        List<Message> list = messages(room, frame, null, 1);
        return frame.cycle + ":" + (list.isEmpty() ? "empty" : Long.toString(list.get(0).id));
    }
    int dueCount(ReplayClock.Frame previous, ReplayClock.Frame current) {
        return dueCount(previous, current, null);
    }
    int dueCount(ReplayClock.Frame previous, ReplayClock.Frame current, ReplayState state) {
        if (previous == null || previous.cycle != current.cycle || previous.day > current.day || (previous.day == current.day && previous.second >= current.second)) return 0;
        try (Cursor c = db.rawQuery("SELECT m.room_id,COUNT(*) FROM messages m JOIN rooms r ON r.id=m.room_id WHERE m.sender_id=r.sender_id AND (m.day>? OR (m.day=? AND m.second>?)) AND (m.day<? OR (m.day=? AND m.second<=?)) GROUP BY m.room_id", new String[]{"" + previous.day, "" + previous.day, "" + previous.second, "" + current.day, "" + current.day, "" + current.second})) {
            int count = 0; while (c.moveToNext()) if (state == null || state.notifications(c.getString(0))) count += c.getInt(1); return count;
        }
    }
    int dueCount(String room, ReplayClock.Frame previous, ReplayClock.Frame current) {
        if (previous == null || previous.cycle != current.cycle || previous.day > current.day || (previous.day == current.day && previous.second >= current.second)) return 0;
        try (Cursor c = db.rawQuery("SELECT COUNT(*) FROM messages m JOIN rooms r ON r.id=m.room_id WHERE m.room_id=? AND m.sender_id=r.sender_id AND (m.day>? OR(m.day=? AND m.second>?)) AND (m.day<? OR(m.day=? AND m.second<=?))",new String[]{room,sourceDay(room,previous.day),sourceDay(room,previous.day),""+previous.second,sourceDay(room,current.day),sourceDay(room,current.day),""+current.second})) { return c.moveToFirst() ? c.getInt(0) : 0; }
    }
    long nextDelay(String room, ReplayClock.Frame frame) {
        if (frame.finished) return -1;
        try (Cursor c = db.rawQuery("SELECT m.day,m.second FROM messages m JOIN rooms r ON r.id=m.room_id WHERE m.room_id=? AND m.sender_id=r.sender_id AND (m.day>? OR(m.day=? AND m.second>?)) ORDER BY m.day,m.second,m.id LIMIT 1",new String[]{room,sourceDay(room,frame.day),sourceDay(room,frame.day),""+frame.second})) {
            if(c.moveToFirst()) return Math.max(1000L,(c.getInt(0)-room(room).firstDay-frame.day)*ReplayClock.DAY_MS+(c.getInt(1)-frame.second)*1000L);
        }
        return Math.max(1000L,(room(room).duration-frame.day)*ReplayClock.DAY_MS-frame.second*1000L);
    }
    long nextDelay(ReplayClock.Frame frame) {
        if (frame.finished) return -1;
        try (Cursor c = db.rawQuery("SELECT m.day,m.second FROM messages m JOIN rooms r ON r.id=m.room_id WHERE m.sender_id=r.sender_id AND (m.day>? OR(m.day=? AND m.second>?)) ORDER BY m.day,m.second,m.id LIMIT 1", new String[]{"" + frame.day, "" + frame.day, "" + frame.second})) {
            if (c.moveToFirst()) return Math.max(1000L, (c.getInt(0) - frame.day) * ReplayClock.DAY_MS + (c.getInt(1) - frame.second) * 1000L);
        }
        return Math.max(1000L, (duration - frame.day) * ReplayClock.DAY_MS - frame.second * 1000L);
    }
    File media(String relative) throws IOException {
        synchronized (ReplayData.class) { return resolveMedia(relative); }
    }
    private File resolveMedia(String relative) throws IOException {
        if (relative == null || relative.isEmpty()) throw new IOException("媒体未归档");
        return SAFSource.media(context, relative);
    }
    static void requireMediaPath(String path) throws IOException {
        if (!path.startsWith("media/") || path.indexOf('\\') >= 0 || path.indexOf(':') >= 0 || path.indexOf('\0') >= 0) throw new IOException("Invalid media path");
        for (String part : path.split("/", -1)) if (part.isEmpty() || part.equals(".") || part.equals("..")) throw new IOException("Invalid media path");
    }
    @Override public void close() { if (db != null) { db.close(); db = null; } }
}
