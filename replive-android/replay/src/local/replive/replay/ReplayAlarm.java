package local.replive.replay;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/** Inexact alarms may be delayed by Android; visibility always follows ReplayClock. */
public final class ReplayAlarm extends BroadcastReceiver {
    static volatile boolean foreground;
    static volatile boolean importing;
    private static PendingIntent alarmIntent(Context context) {
        Intent intent = new Intent(context, ReplayAlarm.class).setAction("local.replive.replay.TICK");
        return PendingIntent.getBroadcast(context, 100, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
    static void reschedule(Context context) {
        if (importing || !new ReplayState(context).started()) return;
        try (ReplayData data = new ReplayData(context)) { schedule(context, data, new ReplayState(context)); }
        catch (Exception ignored) { }
    }
    private static void schedule(Context context, ReplayData data, ReplayState state) {
        AlarmManager alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        long delay = Long.MAX_VALUE;
        for(ReplayData.Room room:data.rooms()) {
            long next=data.nextDelay(room.id,state.roomFrame(data,room.id));
            if(next>=0)delay=Math.min(delay,next);
        }
        if (delay == Long.MAX_VALUE) { alarms.cancel(alarmIntent(context)); return; }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + delay, alarmIntent(context));
    }
    @Override public void onReceive(Context context, Intent intent) {
        if (importing || !new ReplayState(context).started()) return;
        PendingResult pending = goAsync();
        new Thread(() -> {
            try (ReplayData data = new ReplayData(context)) {
                ReplayState state = new ReplayState(context);
                if (importing || !state.currentData(data.version, data.epoch)) return;
                int count = 0;
                for(ReplayData.Room room:data.rooms()) {
                    int due=state.collectDue(data,room.id);
                    if(state.notifications(room.id))count+=due;
                }
                if (importing || !state.currentData(data.version, data.epoch)) return;
                if (count > 0 && !foreground) notifyMessages(context, count);
                schedule(context, data, state);
            } catch (Exception ignored) { }
            finally { pending.finish(); }
        }, "replay-alarm").start();
    }
    private static void notifyMessages(Context context, int count) {
        NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        String channel = "replay_messages";
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(new NotificationChannel(channel, "Replive 离线版", NotificationManager.IMPORTANCE_DEFAULT));
        Intent open = new Intent(context, ReplayActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent click = PendingIntent.getActivity(context, 101, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new Notification.Builder(context, channel).setSmallIcon(android.R.drawable.ic_dialog_email)
                .setContentTitle("Replive 离线版").setContentText(count + " 件の新しいメッセージ")
                .setContentIntent(click).setAutoCancel(true).setOnlyAlertOnce(false).build();
        try { manager.notify(100, notification); } catch (SecurityException ignored) { }
    }
}
