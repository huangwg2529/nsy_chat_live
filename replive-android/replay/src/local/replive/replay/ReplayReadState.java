package local.replive.replay;

import android.content.Context;
import android.content.SharedPreferences;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/** 本地“阅读至该条”水位；游标顺序与消息查询顺序相同。 */
final class ReplayReadState {
    private static final Object LOCK = new Object();
    private final SharedPreferences preferences;

    static final class Cursor {
        final long cycle, id;
        final int day, second;
        Cursor(long cycle, int day, int second, long id) {
            this.cycle = cycle; this.day = day; this.second = second; this.id = id;
        }
        boolean isAfter(Cursor other) {
            return cycle == other.cycle && (day > other.day || (day == other.day && (second > other.second || (second == other.second && id > other.id))));
        }
    }

    ReplayReadState(Context context, String name) { preferences = context.getSharedPreferences(name, Context.MODE_PRIVATE); }

    Cursor cursor(String room, ReplayClock.Frame frame) {
        synchronized (LOCK) {
            if (!preferences.contains("cycle") || preferences.getLong("cycle", -1) != frame.cycle)
                preferences.edit().clear().putLong("cycle", frame.cycle).commit();
            String key = key(room);
            if (!preferences.contains(key + ".id")) return null;
            return new Cursor(frame.cycle, preferences.getInt(key + ".day", 0), preferences.getInt(key + ".second", 0), preferences.getLong(key + ".id", 0));
        }
    }

    boolean mark(String room, ReplayData.Message message, ReplayClock.Frame frame) {
        if (room == null || room.isEmpty() || message == null || !room.equals(message.roomId)
                || message.day < 0 || message.second < 0 || message.second > 86399 || !frame.includes(message.day, message.second)) return false;
        synchronized (LOCK) {
            if (preferences.contains("cycle") && preferences.getLong("cycle", -1) != frame.cycle) return false;
            String key = key(room);
            Cursor next = new Cursor(frame.cycle, message.day, message.second, message.id);
            if (preferences.contains(key + ".id")) {
                Cursor previous = new Cursor(frame.cycle, preferences.getInt(key + ".day", 0), preferences.getInt(key + ".second", 0), preferences.getLong(key + ".id", 0));
                if (!next.isAfter(previous)) return false;
            }
            return preferences.edit().putLong("cycle", frame.cycle).putInt(key + ".day", next.day)
                    .putInt(key + ".second", next.second).putLong(key + ".id", next.id).commit();
        }
    }

    void reset() { synchronized (LOCK) { preferences.edit().clear().commit(); } }
    void rebaseCycle(long previous, long next) {
        synchronized (LOCK) {
            if (previous == next || !preferences.contains("cycle")) return;
            SharedPreferences.Editor edit = preferences.edit();
            if (preferences.getLong("cycle", -1) != previous) edit.clear();
            edit.putLong("cycle", next).commit();
        }
    }

    private static String key(String room) {
        if (room == null || room.isEmpty()) throw new IllegalArgumentException("room");
        return "room." + Base64.getUrlEncoder().withoutPadding().encodeToString(room.getBytes(StandardCharsets.UTF_8));
    }
}
