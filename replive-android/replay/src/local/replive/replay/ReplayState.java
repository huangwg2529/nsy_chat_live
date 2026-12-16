package local.replive.replay;

import android.content.Context;
import android.content.SharedPreferences;

final class ReplayState {
    private static final Object CLOCK_LOCK = new Object();
    private final SharedPreferences prefs;
    private final SharedPreferences displayPrefs;
    private final ReplayReadState reads;
    private final Context context;
    private final String preferencesName;
    private String scopedRoom;
    ReplayState(Context context) { this(context, "offline_replay"); }
    ReplayState(Context context, String preferencesName) {
        this(context, preferencesName, preferencesName);
    }
    private ReplayState(Context context, String preferencesName, String displayPreferencesName) {
        this.context = context.getApplicationContext(); this.preferencesName = preferencesName;
        prefs = context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE);
        displayPrefs = context.getSharedPreferences(displayPreferencesName, Context.MODE_PRIVATE);
        reads = new ReplayReadState(context, preferencesName + ".read");
    }
    static String roomPreferences(String base, String room) {
        return base + ".room." + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(room.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    ReplayState forRoom(ReplayData data, String id) {
        synchronized (CLOCK_LOCK) {
            if (id.equals(scopedRoom)) return this;
            if (scopedRoom != null) throw new IllegalArgumentException("Cannot change scoped room");
            ReplayData.Room room = data.room(id);
            ReplayState result = new ReplayState(context,roomPreferences(preferencesName,id),preferencesName); result.scopedRoom = id;
            if (!result.started()) result.prefs.edit().putBoolean("loop",loop()).commit();
            String epoch=data.sourceTree+"|"+id+"|"+room.sourceStart;
            if(!result.started() || !result.currentData(data.version,epoch)) result.ensureData(data.version,room.duration,epoch);
            return result;
        }
    }
    ReplayClock.Frame roomFrame(ReplayData data,String room) { return forRoom(data,room).frame(data.room(room).duration); }
    ReplayClock.Frame displayFrame(ReplayData data, String room) { return forRoom(data, room).displayFrame(data.room(room).duration); }
    ReplayClock.Frame displayFrame(int duration) {
        return showAllMessages() ? new ReplayClock.Frame(duration - 1, 86399, 0, true) : frame(duration);
    }
    boolean showAllMessages() { return displayPrefs.getBoolean("show_all_messages", false); }
    void showAllMessages(boolean enabled) { displayPrefs.edit().putBoolean("show_all_messages", enabled).apply(); }
    void advanceAll(ReplayData data) { for(ReplayData.Room room:data.rooms()) forRoom(data,room.id).advance(); }
    void resetAll(ReplayData data) { for(ReplayData.Room room:data.rooms()) forRoom(data,room.id).reset(); }
    void setLoopAll(ReplayData data,boolean enabled) { setLoop(enabled);for(ReplayData.Room room:data.rooms()) forRoom(data,room.id).setLoop(enabled); }
    boolean allLoop(ReplayData data) { for(ReplayData.Room room:data.rooms())if(!forRoom(data,room.id).loop())return false;return true; }
    void saveRoomNotices(ReplayData data) { synchronized(CLOCK_LOCK) { for(ReplayData.Room room:data.rooms()) { ReplayState state=forRoom(data,room.id);state.saveNotice(state.frame(room.duration)); } } }
    int collectDue(ReplayData data, String room) {
        synchronized(CLOCK_LOCK) {
            ReplayState own=forRoom(data,room);
            ReplayClock.Frame current=own.frame(data.room(room).duration),previous=own.noticeFrame();
            if(previous!=null && previous.cycle!=current.cycle) previous=new ReplayClock.Frame(0,-1,current.cycle,false);
            int count=data.dueCount(room,previous,current);own.saveNotice(current);return count;
        }
    }

    boolean ensureVersion(String version) {
        synchronized (CLOCK_LOCK) {
            String previous = prefs.getString("data_version", "");
            if (prefs.contains("anchor_day")) { prefs.edit().putString("data_version", version).commit(); return false; }
            prefs.edit().putString("data_version", version).putLong("anchor_day", ReplayClock.japanDay(System.currentTimeMillis()))
                    .putLong("offset_days", 0).remove("notice_day").remove("notice_second").remove("notice_cycle").commit();
            return !previous.isEmpty();
        }
    }
    void ensureData(String version, int duration) { ensureData(version, duration, null); }
    boolean ensureData(String version, int duration, String epoch) {
        synchronized (CLOCK_LOCK) {
            if (duration < 1 || duration > 36500) throw new IllegalArgumentException("duration");
            boolean changedSource = epoch != null && prefs.contains("source_epoch") && !epoch.equals(prefs.getString("source_epoch", ""));
            long now = System.currentTimeMillis(), today = ReplayClock.japanDay(now);
            int previous = prefs.getInt("clock_duration", duration);
            SharedPreferences.Editor edit = prefs.edit().putString("data_version", version).putInt("clock_duration", duration);
            if (epoch != null) edit.putString("source_epoch", epoch);
            if (changedSource || !prefs.contains("anchor_day")) {
                reads.reset(); edit.putLong("anchor_day", today).putLong("offset_days", 0).remove("notice_day").remove("notice_second").remove("notice_cycle");
                if (changedSource) edit.putLong("timeline_revision", revision() + 1);
            } else if (previous != duration) {
                long anchor = prefs.getLong("anchor_day", today);
                ReplayClock.Frame before = ReplayClock.frame(now, anchor, prefs.getLong("offset_days", 0), previous, loop());
                long elapsed;
                if (loop()) elapsed = Math.addExact(Math.multiplyExact(before.cycle, (long)duration), Math.min(before.day, duration - 1));
                else if (before.finished && duration > previous) elapsed = previous;
                else elapsed = before.finished || before.day >= duration ? duration : before.day;
                edit.putLong("offset_days", elapsed - (today - anchor)).putLong("timeline_revision", revision() + 1);
            }
            edit.commit(); return changedSource;
        }
    }
    ReplayClock.Frame frame(int duration) {
        synchronized (CLOCK_LOCK) {
            return ReplayClock.frame(System.currentTimeMillis(), prefs.getLong("anchor_day", ReplayClock.japanDay(System.currentTimeMillis())),
                    prefs.getLong("offset_days", 0), duration, loop());
        }
    }
    boolean currentData(String version, String epoch) { synchronized (CLOCK_LOCK) { return version.equals(prefs.getString("data_version", "")) && (epoch == null || epoch.equals(prefs.getString("source_epoch", ""))); } }
    boolean loop() { return prefs.getBoolean("loop", true); }
    boolean normalDates() { return prefs.getBoolean("normal_dates", false); }
    void normalDates(boolean enabled) { prefs.edit().putBoolean("normal_dates", enabled).apply(); }
    boolean showOwnMessages(String room) { return prefs.getBoolean("show_own_messages." + room, true); }
    void showOwnMessages(String room, boolean enabled) { prefs.edit().putBoolean("show_own_messages." + room, enabled).apply(); }
    boolean started() { return prefs.contains("anchor_day"); }
    long revision() { return prefs.getLong("timeline_revision", 0); }
    void setLoop(boolean enabled) {
        synchronized (CLOCK_LOCK) {
            boolean previous = loop();
            if (previous == enabled) return;
            SharedPreferences.Editor edit = timelineEdit().putBoolean("loop", enabled);
            int duration = prefs.getInt("clock_duration", 0);
            if (started() && duration > 0) {
                long now = System.currentTimeMillis(), anchor = prefs.getLong("anchor_day", ReplayClock.japanDay(now));
                ReplayClock.Frame before = ReplayClock.frame(now, anchor, prefs.getLong("offset_days", 0), duration, previous);
                if (!enabled) {
                    // 只更改结束策略，不把后续轮次的当前日解释为已播放结束。
                    edit.putLong("offset_days", before.day - (ReplayClock.japanDay(now) - anchor));
                    reads.rebaseCycle(before.cycle, 0);
                } else if (before.finished) {
                    edit.putLong("offset_days", -(ReplayClock.japanDay(now) - anchor));
                    reads.reset();
                }
            }
            edit.commit();
        }
    }
    void advance() { synchronized (CLOCK_LOCK) { timelineEdit().putLong("offset_days", prefs.getLong("offset_days", 0) + 1).commit(); } }
    void seek(ReplayData data, int day) {
        synchronized (CLOCK_LOCK) {
            if (scopedRoom == null) throw new IllegalArgumentException("Select a room before seeking");
            ReplayData.Room selected = data.room(scopedRoom); int duration = selected.duration;
            if (day < 0 || day >= duration || !currentData(data.version, data.sourceTree+"|"+scopedRoom+"|"+selected.sourceStart)) throw new IllegalArgumentException("Invalid replay date or stale archive");
            long now = System.currentTimeMillis(), today = ReplayClock.japanDay(now), anchor = prefs.getLong("anchor_day", today);
            ReplayClock.Frame before = frame(duration);
            long cycle = loop() ? before.cycle : 0;
            long elapsed = Math.addExact(Math.multiplyExact(cycle, (long) duration), day);
            reads.reset();
            ReplayClock.Frame target = new ReplayClock.Frame(day, (int) (Math.floorMod(now + ReplayClock.JST_MS, ReplayClock.DAY_MS) / 1000), cycle, false);
            if (day > 0) {
                java.util.List<ReplayData.Message> previous = data.messages(scopedRoom, new ReplayClock.Frame(day - 1, 86399, cycle, false), null, 1);
                if (!previous.isEmpty()) reads.mark(scopedRoom, previous.get(0), target);
            }
            if (!timelineEdit().putLong("offset_days", Math.subtractExact(elapsed, today - anchor))
                    .putInt("notice_day",target.day).putInt("notice_second",target.second).putLong("notice_cycle",target.cycle).commit()) throw new IllegalStateException("Cannot persist replay date");
        }
    }
    void reset() { synchronized (CLOCK_LOCK) { reads.reset(); timelineEdit().putLong("anchor_day", ReplayClock.japanDay(System.currentTimeMillis())).putLong("offset_days", 0).commit(); } }
    ReplayReadState.Cursor readCursor(String room, ReplayClock.Frame frame) { return reads.cursor(room, frame); }
    boolean markRead(String room, ReplayData.Message message, ReplayClock.Frame frame) { return reads.mark(room, message, frame); }
    private SharedPreferences.Editor timelineEdit() { return prefs.edit().putLong("timeline_revision", revision() + 1).remove("notice_day").remove("notice_second").remove("notice_cycle"); }
    ReplayClock.Frame noticeFrame() {
        if (!prefs.contains("notice_day")) return null;
        return new ReplayClock.Frame(prefs.getInt("notice_day", 0), prefs.getInt("notice_second", 0), prefs.getLong("notice_cycle", 0), false);
    }
    void saveNotice(ReplayClock.Frame f) { prefs.edit().putInt("notice_day", f.day).putInt("notice_second", f.second).putLong("notice_cycle", f.cycle).commit(); }
    String room() { return prefs.getString("room_id", ""); }
    void room(String value) { prefs.edit().putString("room_id", value).apply(); }
    boolean notifications(String room) { return prefs.getBoolean("notification." + room, true); }
    void notifications(String room, boolean enabled) { prefs.edit().putBoolean("notification." + room, enabled).commit(); }
}
