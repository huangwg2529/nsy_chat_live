package local.replive.replay;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ListView;
import android.widget.TextView;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Optional foreground regression using an imported archive and the real device clock. */
final class ReplayDeliveryInstrumentTests {
    static String run(Instrumentation runner) throws Exception {
        Context context = runner.getTargetContext();
        SharedPreferences prefs = context.getSharedPreferences("offline_replay", 0);
        SharedPreferences reads = context.getSharedPreferences("offline_replay.read", 0);
        Map<String, ?> saved = new HashMap<>(prefs.getAll()), savedReads = new HashMap<>(reads.getAll());
        ReplayRoomTestState roomStates=new ReplayRoomTestState(context);
        ReplayActivity activity = null;
        try {
            Intent intent = new Intent(context, ReplayActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity = (ReplayActivity)runner.startActivitySync(intent);
            final ReplayActivity app = activity;
            long deadline = System.currentTimeMillis() + 30000;
            while (System.currentTimeMillis() < deadline) {
                boolean[] ready = {false};
                runner.runOnMainSync(() -> ready[0] = !(Boolean)get(app, "importing") && get(app, "data") != null);
                if (ready[0]) break;
                Thread.sleep(100);
            }
            int now = (int)(Math.floorMod(System.currentTimeMillis() + ReplayClock.JST_MS, ReplayClock.DAY_MS) / 1000);
            long id; int day, second; String roomId, content;
            File file = new File(context.getFilesDir(), "replay/replay.db");
            try (SQLiteDatabase db = SQLiteDatabase.openDatabase(file.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
                 Cursor c = db.rawQuery("SELECT m.id,m.day,m.second,m.room_id,m.content FROM messages m JOIN rooms r ON r.id=m.room_id WHERE m.sender_id=r.sender_id AND m.type=1 AND m.content<>'' AND m.second BETWEEN ? AND ? ORDER BY m.second,m.id LIMIT 1",
                         new String[]{Integer.toString(now + 30), Integer.toString(Math.min(86399, now + 180))})) {
                require(c.moveToFirst(), "archive has no text message in the next 30-180 seconds; rerun at another time");
                id = c.getLong(0); day = c.getInt(1); second = c.getInt(2); roomId = c.getString(3); content = c.getString(4);
            }
            final int localDay;
            try(ReplayData data=new ReplayData(context)) {
                localDay=day-data.room(roomId).firstDay;ReplayState own=new ReplayState(context).forRoom(data,roomId);
                own.setLoop(true);own.seek(data,localDay);
                ReplayClock.Frame baseline=own.noticeFrame();require(baseline!=null && baseline.day==localDay && baseline.second<second,"actual seek preserves the current time and establishes the pre-message baseline");
            }
            runner.runOnMainSync(() -> {
                ReplayData data = (ReplayData)get(app, "data"); ReplayState state = (ReplayState)get(app, "state");
                ReplayData.Room selected = null; for (ReplayData.Room r : data.rooms()) if (roomId.equals(r.id)) selected = r;
                require(selected != null, "scheduled room exists");
                state=state.forRoom(data,roomId);ReplayClock.Frame frame = state.frame(selected.duration);
                List<ReplayData.Message> before = data.messages(roomId, frame, null, 2);
                require(before.size() == 2, "room has prior messages for unread-boundary regression");
                require(state.markRead(roomId, before.get(1), frame), "prior context marked read");
                set(app, "room", selected); set(app, "inChat", true);
                ((View)get(app, "homePanel")).setVisibility(View.GONE); ((View)get(app, "chatPanel")).setVisibility(View.VISIBLE);
                invoke(app, "updateHeader"); invoke(app, "openUnread");
                require(!(Boolean)get(app, "viewPinnedHistory"), "opening the final unread message must remain live");
                require(!contains(app, id), "future message is not displayed early");
                ListView list = (ListView)get(app, "list"); list.setSelection(list.getCount() - 1);
            });
            long observed = -1;
            deadline = System.currentTimeMillis() + 185000;
            while (System.currentTimeMillis() < deadline) {
                boolean[] appeared = {false};
                runner.runOnMainSync(() -> {
                    ListView list = (ListView)get(app, "list");
                    if (contains(app, id)) for (int n = 0; n < list.getChildCount(); n++) if (hasText(list.getChildAt(n), content)) appeared[0] = true;
                });
                if (appeared[0]) { observed = System.currentTimeMillis(); break; }
                Thread.sleep(100);
            }
            require(observed > 0, "scheduled message must render without leaving the chat");
            int observedSecond = (int)(Math.floorMod(observed + ReplayClock.JST_MS, ReplayClock.DAY_MS) / 1000);
            require(observedSecond >= second && observedSecond - second <= 3, "foreground render is within 3 seconds of its scheduled time");
            return "Replay live delivery: passed; after actual seek, room day=" + (localDay + 1) + ", scheduled second=" + second + ", render delay=" + (observedSecond - second) + "s; preferences restored";
        } finally {
            if (activity != null) { ReplayActivity app = activity; runner.runOnMainSync(app::finish); runner.waitForIdleSync(); }
            restore(prefs, saved); restore(reads, savedReads);roomStates.close(); ReplayAlarm.reschedule(context);
        }
    }
    private static boolean contains(ReplayActivity app, long id) {
        for (ReplayData.Message m : (List<ReplayData.Message>)get(app, "visible")) if (m.id == id) return true;
        return false;
    }
    private static boolean hasText(View view, String expected) {
        if (view instanceof TextView && expected.contentEquals(((TextView)view).getText())) return true;
        if (view instanceof ViewGroup) for (int n = 0; n < ((ViewGroup)view).getChildCount(); n++) if (hasText(((ViewGroup)view).getChildAt(n), expected)) return true;
        return false;
    }
    private static Object get(Object object, String name) {
        try { Field f = object.getClass().getDeclaredField(name); f.setAccessible(true); return f.get(object); }
        catch (Exception e) { throw new AssertionError(e); }
    }
    private static void set(Object object, String name, Object value) {
        try { Field f = object.getClass().getDeclaredField(name); f.setAccessible(true); f.set(object, value); }
        catch (Exception e) { throw new AssertionError(e); }
    }
    private static void invoke(Object object, String name) {
        try { Method m = object.getClass().getDeclaredMethod(name); m.setAccessible(true); m.invoke(object); }
        catch (Exception e) { throw new AssertionError(e); }
    }
    private static void require(boolean value, String message) { if (!value) throw new AssertionError(message); }
    private static void restore(SharedPreferences prefs, Map<String, ?> values) {
        SharedPreferences.Editor edit = prefs.edit().clear();
        for (Map.Entry<String, ?> item : values.entrySet()) {
            String key = item.getKey(); Object value = item.getValue();
            if (value instanceof String) edit.putString(key, (String)value);
            else if (value instanceof Long) edit.putLong(key, (Long)value);
            else if (value instanceof Integer) edit.putInt(key, (Integer)value);
            else if (value instanceof Boolean) edit.putBoolean(key, (Boolean)value);
            else if (value instanceof Float) edit.putFloat(key, (Float)value);
            else if (value instanceof Set) edit.putStringSet(key, (Set<String>)value);
            else throw new AssertionError("Unsupported preference type");
        }
        edit.commit();
    }
}
