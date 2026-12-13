package local.replive.replay;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import java.io.File;
import java.io.FileInputStream;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.List;

/** 在隔离的 SQLite 和偏好设置中验证本地阅读水位。 */
final class ReplayUnreadInstrumentTests {
    private int checks;
    private void check(boolean value, String message) { if (!value) throw new AssertionError(message); checks++; }
    static int run(Context context) throws Exception { return new ReplayUnreadInstrumentTests().test(context); }
    private static ReplayClock.Frame frame(int day, int second, long cycle) { return new ReplayClock.Frame(day, second, cycle, false); }
    private static void insert(SQLiteDatabase db, long id, String room, String sender, int day, int second) {
        db.execSQL("INSERT INTO messages VALUES(?,?,?,?,1,?,'',?,?,?)", new Object[]{id, "message-" + id, room, sender, "fixture-" + id, 1735657200000L + day * ReplayClock.DAY_MS + second * 1000L, day, second});
    }
    private static byte[] hash(File file) throws Exception {
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        try (FileInputStream input = new FileInputStream(file)) { byte[] bytes = new byte[8192]; int n; while ((n = input.read(bytes)) != -1) hash.update(bytes, 0, n); }
        return hash.digest();
    }
    private static ReplayData.Message find(ReplayData data, String room, ReplayClock.Frame frame, long id) {
        for (ReplayData.Message m : data.messages(room, frame, null, 100)) if (m.id == id) return m;
        throw new AssertionError("Missing fixture message " + id);
    }
    private int test(Context context) throws Exception {
        String preferences = "unread-test-" + System.nanoTime(); File file = new File(context.getCacheDir(), preferences + ".db");
        ReplayState display = new ReplayState(context);
        boolean originalOwn = display.showOwnMessages("a");
        ReplayData data = null;
        try {
            try (SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(file, null)) {
                db.execSQL("CREATE TABLE rooms(id TEXT PRIMARY KEY,name TEXT,sender_id TEXT,avatar_path TEXT)");
                db.execSQL("CREATE TABLE messages(id INTEGER PRIMARY KEY,source_id TEXT,room_id TEXT,sender_id TEXT,type INTEGER,content TEXT,media_path TEXT,source_time INTEGER,day INTEGER,second INTEGER)");
                db.execSQL("CREATE TABLE meta(key TEXT PRIMARY KEY,value TEXT)");
                db.execSQL("INSERT INTO rooms VALUES('a','Fixture A','actor-a',''),('b','Fixture B','actor-b','')");
                db.execSQL("INSERT INTO meta VALUES('duration_days','2'),('data_version','fixture-v1')");
                db.execSQL("INSERT INTO meta VALUES('normalizer_version',?),('sender_policy',?)", new Object[]{SourceSnapshot.NORMALIZER_VERSION, SourceSnapshot.SENDER_POLICY});
                insert(db, 1, "a", "actor-a", 0, 100); insert(db, 2, "a", "actor-a", 0, 100);
                insert(db, 3, "a", "actor-a", 0, 200); insert(db, 4, "a", "actor-a", 1, 10);
                insert(db, 5, "a", "actor-a", 1, 70000); insert(db, 6, "b", "actor-b", 0, 100);
                insert(db, 7, "a", "unexpected-sender", 0, 100);
            }
            byte[] untouched = hash(file); data = new ReplayData(context, file);
            ReplayState state = new ReplayState(context, preferences); state.ensureVersion("fixture-v1");
            ReplayClock.Frame firstFrame = frame(0, 100, 0), all = frame(1, 86399, 0);
            display.showOwnMessages("a", true);
            check(data.searchHistory("a", firstFrame, "FIXTURE-").size() == 3, "search is room-local, case-insensitive and respects the replay cutoff");
            check(data.searchHistory("a", firstFrame, "%").isEmpty(), "search treats wildcard characters literally");
            check(data.firstOnDay("a", firstFrame, 0).id == 1, "date jump uses first message with stable same-second order");
            check(data.firstOnDay("a", firstFrame, 1) == null, "date jump cannot expose future days");
            check(data.historyMessage("b", firstFrame, 7) == null, "jump result cannot cross rooms");
            check(find(data, "a", firstFrame, 7).own, "visible message retains own role");
            check(data.messagesAfter("a", firstFrame, find(data, "a", firstFrame, 2), 80).get(0).id == 7, "forward page includes a due own message");
            display.showOwnMessages("a", false);
            check(data.searchHistory("a", firstFrame, "fixture-7").isEmpty(), "search hides filtered own messages");
            check(data.historyMessage("a", firstFrame, 7) == null, "jump rechecks the visibility of its target");
            check(!new ReplayState(context).showOwnMessages("a"), "visibility preference survives recreation");
            ReplayClock.Frame before = frame(0, 50, 0);
            check(state.notifications("a") && state.notifications("b"), "room notifications default to enabled");
            check(data.dueCount(before, firstFrame, state) == 3, "notifications only count due messages from allowed senders");
            state.notifications("a", false);
            check(data.dueCount(before, firstFrame, state) == 1, "muting a room excludes its messages from notifications");
            check(!new ReplayState(context, preferences).notifications("a"), "room notification preference survives recreation");
            state.notifications("b", false);
            check(data.dueCount(before, firstFrame, state) == 0, "all rooms muted means no notification");
            state.notifications("a", true); state.notifications("b", true);
            ReplayData.Message one = find(data, "a", all, 1), two = find(data, "a", all, 2), future = find(data, "a", all, 3), nextDay = find(data, "a", all, 4), other = find(data, "b", all, 6);
            ReplayData.Unread unread = data.unread("a", firstFrame, state.readCursor("a", firstFrame));
            check(unread.count == 2 && unread.first.id == 1, "initial unread excludes future and wrong sender");
            check("a".equals(unread.first.roomId), "unread boundary contains its room");
            check(data.unread("b", firstFrame, state.readCursor("b", firstFrame)).count == 1, "room-specific initial count");
            check(state.markRead("a", one, firstFrame), "fully visible first message advances read cursor");
            unread = data.unread("a", firstFrame, state.readCursor("a", firstFrame));
            check(unread.count == 1 && unread.first.id == 2, "same-second second message remains unread");
            check(!state.markRead("a", future, firstFrame), "cannot mark a future message read");
            check(!state.markRead("b", one, firstFrame), "cannot mark another room's message read");
            check(data.unread("b", firstFrame, state.readCursor("b", firstFrame)).count == 1, "wrong-room mark does not change count");
            ReplayState reopened = new ReplayState(context, preferences);
            check(reopened.readCursor("a", firstFrame).id == 1, "read cursor survives state recreation");
            check(state.markRead("a", two, firstFrame), "same-second ID advances cursor");
            check(!state.markRead("a", one, firstFrame), "older exposure cannot move watermark back");
            check(!state.markRead("a", two, firstFrame), "repeat exposure is idempotent");
            unread = data.unread("a", firstFrame, state.readCursor("a", firstFrame));
            check(unread.count == 0 && unread.first == null, "all currently due messages read");
            check(data.messagesAfter("a", firstFrame, one, 1).get(0).id == 2, "forward page distinguishes same-second IDs");
            check(data.messagesAfter("a", firstFrame, two, 80).isEmpty(), "forward page never reveals future");
            List<ReplayData.Message> page = data.messagesStartingAt("a", firstFrame, two, 80);
            check(page.size() == 1 && page.get(0).id == 2, "inclusive unread page starts at boundary");
            check(data.messages("a", firstFrame, two, 80).get(0).id == 1, "reverse page distinguishes same-second IDs");
            check(data.messagesStartingAt("a", firstFrame, future, 80).isEmpty(), "future starting boundary exposes no records");
            boolean wrongBoundary = false;
            try { data.messagesAfter("a", firstFrame, other, 80); } catch (IllegalArgumentException expected) { wrongBoundary = true; }
            check(wrongBoundary, "forward boundary must belong to requested room");
            state.advance(); ReplayClock.Frame advanced = frame(1, 20, 0);
            unread = data.unread("a", advanced, state.readCursor("a", advanced));
            check(unread.count == 2 && unread.first.id == 3, "fast forward preserves read cursor and counts newly due records");
            check(data.messagesAfter("a", advanced, two, 80).size() == 2, "forward page crosses dates and retains cutoff");
            check(state.markRead("a", nextDay, advanced), "watermark can advance across dates");
            check(data.unread("a", advanced, state.readCursor("a", advanced)).count == 0, "read-through semantics include earlier messages");
            check(state.markRead("b", other, advanced), "other room can independently become read");
            check(Arrays.equals(untouched, hash(file)), "reading and marking never modify replay database");
            ReplayClock.Frame cycle = frame(0, 100, 1);
            check(state.readCursor("a", cycle) == null, "new cycle clears read cursor");
            check(state.readCursor("b", cycle) == null, "new cycle clears every room");
            check(data.unread("a", cycle, state.readCursor("a", cycle)).count == 2, "new cycle's due messages become unread");
            check(!state.markRead("a", two, firstFrame), "stale cycle exposure is rejected");
            check(state.markRead("a", one, cycle), "new cycle can mark due message read");
            ReplayClock.Frame rollback = frame(0, 50, 1);
            check(data.unread("a", rollback, state.readCursor("a", rollback)).count == 0, "clock rollback counts no future records");
            check(state.readCursor("a", rollback).id == 1, "clock rollback preserves previously read watermark");
            check(!state.markRead("a", one, rollback), "rollback cutoff prevents future mark even when previously read");
            check(data.unread("a", cycle, state.readCursor("a", cycle)).count == 1, "clock catching up does not repeat already read messages");
            state.reset();
            check(state.readCursor("a", firstFrame) == null && state.readCursor("b", firstFrame) == null, "reset clears all room cursors");
            check(state.markRead("a", one, firstFrame), "reset permits first-day reading");
            state.ensureVersion("fixture-v2");
            check(state.readCursor("a", firstFrame).id == 1, "same-source version update preserves read watermark");
            data.close(); data = null;
            try (SQLiteDatabase db = SQLiteDatabase.openDatabase(file.getAbsolutePath(), null, SQLiteDatabase.OPEN_READWRITE)) { insert(db, 8, "a", "actor-a", 0, 100); }
            data = new ReplayData(context, file);
            unread = data.unread("a", firstFrame, state.readCursor("a", firstFrame));
            check(unread.count == 2 && unread.first.id == 2, "same-source same-second appended ID remains unread");
            page = data.messagesAfter("a", firstFrame, one, 1);
            check(page.size() == 1 && page.get(0).id == 2, "bounded forward first page");
            page = data.messagesAfter("a", firstFrame, page.get(0), 1);
            check(page.size() == 1 && page.get(0).id == 8, "bounded forward continuation has no gap or duplicate");
            check(data.messagesAfter("a", firstFrame, page.get(0), 1).isEmpty(), "bounded forward reaches cutoff");
            checkDurationRebase(context, preferences + ".duration");
            checkLoopToggle(context,preferences+".loop",one,other);
            return checks;
        } finally {
            display.showOwnMessages("a", originalOwn);
            if (data != null) data.close();
            context.getSharedPreferences(preferences, Context.MODE_PRIVATE).edit().clear().commit();
            context.getSharedPreferences(preferences + ".read", Context.MODE_PRIVATE).edit().clear().commit();
            file.delete(); new File(file + "-journal").delete(); new File(file + "-wal").delete(); new File(file + "-shm").delete();
        }
    }
    private void checkDurationRebase(Context context, String name) {
        android.content.SharedPreferences prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE);
        try {
            ReplayState state = new ReplayState(context, name); state.ensureData("v1", 2);
            prefs.edit().putLong("offset_days", 5).commit();
            ReplayClock.Frame before = state.frame(2);
            check(before.day == 1 && before.cycle == 2, "loop fixture spans multiple cycles");
            state.ensureData("v2", 3); ReplayClock.Frame after = state.frame(3);
            check(after.day == before.day && after.cycle == before.cycle, "archive append preserves loop day and cycle");
            check(prefs.getLong("offset_days", -1) == 7, "append rebases elapsed position to extended duration");
            ReplayState restarted = new ReplayState(context, name); restarted.ensureData("v2", 3);
            check(restarted.frame(3).day == 1 && restarted.frame(3).cycle == 2, "rebased phase survives restart without repeated adjustment");
            state.ensureData("v3", 1);
            check(state.frame(1).day == 0 && state.frame(1).cycle == 2, "shorter source clamps day without changing loop number");
            state.reset(); state.setLoop(false); state.ensureData("stop-v1", 2); prefs.edit().putLong("offset_days", 8).commit();
            check(state.frame(2).finished, "non-loop playback waits after end");
            state.ensureData("stop-v2", 4); after = state.frame(4);
            check(!after.finished && after.day == 2, "appending after stop resumes at first new source day");
            check(after.second == ReplayClock.frame(System.currentTimeMillis(), ReplayClock.japanDay(System.currentTimeMillis()), 0, 4, false).second, "resumed new day retains current time of day");
            state.setLoop(true); state.ensureData("same-hash", 4, "directory-a|2025-04-17"); prefs.edit().putLong("offset_days", 9).commit();
            check(state.frame(4).cycle == 2, "source epoch fixture has prior progress");
            check(state.ensureData("same-hash", 4, "directory-b|2025-04-17"), "different directory resets even with identical content hash");
            check(state.frame(4).day == 0 && state.frame(4).cycle == 0, "persisted new source identity recovers day1");
            check(!state.currentData("same-hash", "directory-a|2025-04-17") && state.currentData("same-hash", "directory-b|2025-04-17"), "stale source readers cannot update notifications");
            prefs.edit().putLong("offset_days", 2).commit();
            check(state.ensureData("same-hash", 4, "directory-b|2025-05-01") && state.frame(4).day == 0, "new historical origin resets source calendar");
        } finally { prefs.edit().clear().commit(); context.getSharedPreferences(name + ".read", Context.MODE_PRIVATE).edit().clear().commit(); }
    }
    private void checkLoopToggle(Context context,String name,ReplayData.Message one,ReplayData.Message other) {
        android.content.SharedPreferences prefs=context.getSharedPreferences(name,Context.MODE_PRIVATE);
        try {
            ReplayState state=new ReplayState(context,name); state.ensureData("loop-toggle",100);
            prefs.edit().putLong("offset_days",250).commit();
            ReplayClock.Frame before=state.frame(100);
            check(before.day==50 && before.cycle==2,"loop toggle starts in the third pass, not the initial cycle");
            state.readCursor("a",before); check(state.markRead("a",one,before) && state.markRead("b",other,before),"loop toggle fixture has independent read positions");
            state.setLoop(false); ReplayClock.Frame after=state.frame(100);
            check(after.day==before.day && !after.finished && after.cycle==0,"disabling a later loop preserves the playback day");
            check(after.second>=before.second && after.second-before.second<=1,"loop toggle retains current time of day");
            check(state.readCursor("a",after)!=null && state.readCursor("a",after).id==one.id && state.readCursor("b",after).id==other.id,"disabling loop rebases every read cursor without clearing positions");
            long revision=state.revision();state.setLoop(false);
            check(state.revision()==revision,"setting the same loop mode is idempotent");
            ReplayState reopened=new ReplayState(context,name);
            check(!reopened.loop() && reopened.frame(100).day==50 && reopened.readCursor("a",after).id==one.id,"loop toggle position survives state recreation");
            state.advance();check(state.frame(100).day==51 && !state.frame(100).finished,"fast forward still works after disabling a later loop");
            state.setLoop(true);after=state.frame(100);
            check(after.day==51 && after.cycle==0 && state.readCursor("a",after).id==one.id,"enabling loop before the end preserves day and reading position");
            state.setLoop(false);prefs.edit().putLong("offset_days",200).commit();
            check(state.frame(100).finished,"stop mode waits after its last source day");
            state.setLoop(true);after=state.frame(100);
            check(!after.finished && after.day==0 && after.cycle==0,"enabling loop after stopped playback resumes at day1, not an elapsed modulo date");
            check(state.readCursor("a",after)==null && state.readCursor("b",after)==null,"resuming a completed archive clears reading positions for the new pass");
            revision=state.revision();state.setLoop(true);check(state.revision()==revision,"repeated enabled mode does not restart playback");
        } finally { prefs.edit().clear().commit();context.getSharedPreferences(name+".read",Context.MODE_PRIVATE).edit().clear().commit(); }
    }
}
