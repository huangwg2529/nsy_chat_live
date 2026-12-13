package local.replive.replay;

import android.app.AlarmManager;
import android.app.Instrumentation;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ListView;
import android.widget.TextView;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 使用实际AlarmManager与原存档，测试后恢复调试包配置及通知。 */
final class ReplayBackgroundInstrumentTests {
    private final Instrumentation runner;
    private final Context context;
    private final NotificationManager manager;
    private ReplayActivity activity;
    private int checks;
    ReplayBackgroundInstrumentTests(Instrumentation runner) {
        this.runner=runner;context=runner.getTargetContext();manager=(NotificationManager)context.getSystemService(Context.NOTIFICATION_SERVICE);
    }
    String run() throws Exception {
        SharedPreferences prefs=preferences("offline_replay"),reads=preferences("offline_replay.read"),source=preferences("offline_source");
        Map<String,?> saved=new HashMap<>(prefs.getAll()),savedReads=new HashMap<>(reads.getAll()),savedSource=new HashMap<>(source.getAll());
        boolean previousImport=ReplayAlarm.importing;
        check(!previousImport,"background checks require an idle importer");
        check(manager.areNotificationsEnabled(),"system notifications must already be enabled for the debug package");
        NotificationChannel channel=manager.getNotificationChannel("replay_messages");
        check(channel==null || channel.getImportance()!=NotificationManager.IMPORTANCE_NONE,"existing replay channel must not be blocked");
        check(((android.os.PowerManager)context.getSystemService(Context.POWER_SERVICE)).isInteractive(),"test device must remain awake; idle policy is not overridden");
        StatusBarNotification original=notification();File database=new File(context.getFilesDir(),"replay/replay.db");String before=hash(database);
        List<String> reports=new ArrayList<>();
        ReplayRoomTestState roomStates=new ReplayRoomTestState(context);
        try(ReplayData data=new ReplayData(context);SQLiteDatabase db=SQLiteDatabase.openDatabase(database.getAbsolutePath(),null,SQLiteDatabase.OPEN_READONLY)) {
            manager.cancel(100);
            activity=(ReplayActivity)runner.startActivitySync(new Intent(context,ReplayActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));ready();
            ReplayState rootState=new ReplayState(context);
            for(boolean enabled:new boolean[]{true,false}) {
                ReplayData.Message target=next(db);long now=System.currentTimeMillis(),due=ReplayClock.japanDay(now)*ReplayClock.DAY_MS-ReplayClock.JST_MS+target.second*1000L;
                target.day-=data.room(target.roomId).firstDay;ReplayState state=rootState.forRoom(data,target.roomId);
                status("waiting for "+(enabled?"enabled":"muted")+" real archive day="+(target.day+1)+", second="+target.second);
                state.setLoop(true);state.seek(data,target.day);check(state.frame(data.room(target.roomId).duration).day==target.day,"actual room seek selects the real original message date");
                for(ReplayData.Room room:data.rooms())rootState.notifications(room.id,!enabled && target.roomId.equals(room.id));
                ReplayClock.Frame frame=state.frame(data.room(target.roomId).duration);List<ReplayData.Message> prior=data.messages(target.roomId,frame,null,1);
                check(!prior.isEmpty() && state.markRead(target.roomId,prior.get(0),frame),"existing conversation is read before the future message");
                openRoom(target.roomId);main(() -> check(!contains(target.id),"future real message is not displayed early"));
                tap(() -> (View)get(activity,"bellButton"));
                check(new ReplayState(context).notifications(target.roomId)==enabled,"actual chat bell touch persists the requested room notification mode");
                check(notification()==null,"foreground preparation has no test notification");
                shell("input keyevent KEYCODE_HOME");
                await(() -> !(Boolean)get(activity,"resumed") && !ReplayAlarm.foreground && !activity.hasWindowFocus(),10000,"actual HOME stops all replay pages and enters background");
                ReplayClock.Frame start=state.noticeFrame();
                check(start!=null && start.day==target.day && start.second<target.second,"background notice baseline precedes the target message");
                check(due-System.currentTimeMillis()>20000,"at least twenty real seconds remain before delivery");
                ReplayReadState.Cursor cursor=state.readCursor(target.roomId,frame);
                long timeout=SystemClock.elapsedRealtime()+Math.max(0,due-System.currentTimeMillis())+180000;
                StatusBarNotification delivered=null;ReplayClock.Frame observed=null;
                while(SystemClock.elapsedRealtime()<timeout) {
                    StatusBarNotification posted=notification();ReplayClock.Frame notice=state.noticeFrame();
                    if(System.currentTimeMillis()<due && posted!=null)throw new AssertionError("Background notification appeared before its original send time");
                    if(!enabled && posted!=null)throw new AssertionError("Muted rooms generated a system notification");
                    if(ReplayAlarm.foreground)throw new AssertionError("Background observation unexpectedly became foreground");
                    if(notice!=null && notice.cycle==frame.cycle && notice.day==target.day && notice.second>=target.second && (!enabled || posted!=null)) {delivered=posted;observed=notice;break;}
                    SystemClock.sleep(80);
                }
                check(observed!=null,"actual system alarm advances the notice watermark within the bounded wait");
                check((Boolean)get(activity,"resumed")==false && !ReplayAlarm.foreground,"alarm delivery happens while the app remains in background");
                check(same(cursor,state.readCursor(target.roomId,frame)),"background notification does not mark the room read");
                long raw=count(db,target.roomId,start,observed,data.room(target.roomId).firstDay),allowed=enabled?raw:0;
                check(raw>0,"independent owner-only SQL confirms due real messages");
                check(data.unread(target.roomId,state.frame(data.room(target.roomId).duration),state.readCursor(target.roomId,state.frame(data.room(target.roomId).duration))).count>0,"background delivery leaves the original text unread");
                status((enabled?"enabled":"muted")+" system alarm observed; delay="+(observed.second-target.second)+"s");
                if(enabled) {
                    check(delivered!=null && delivered.getPostTime()>=due && delivered.getNotification().when>=due,"system notification post time is not early");
                    Notification notification=delivered.getNotification();String expected=allowed+" 件の新しいメッセージ";
                    check(allowed>0 && "replay_messages".equals(notification.getChannelId()) && "Replive 离线版".contentEquals(notification.extras.getCharSequence(Notification.EXTRA_TITLE))
                            && expected.contentEquals(notification.extras.getCharSequence(Notification.EXTRA_TEXT)),"system notification content matches independent due-message count and room mute policy");
                    check(notification.contentIntent!=null && (notification.flags&Notification.FLAG_AUTO_CANCEL)!=0,"posted notification has the real app return action and auto-cancel");
                    tapNotification(expected);
                    await(() -> notification()==null,5000,"actual notification touch auto-cancels the delivered notification");
                    check(data.unread(target.roomId,state.frame(data.room(target.roomId).duration),state.readCursor(target.roomId,state.frame(data.room(target.roomId).duration))).count>0,"returning to the room list leaves delivered messages unread");
                    openRoom(target.roomId);
                } else {
                    check(allowed==0 && notification()==null,"muted alarm advances bookkeeping without publishing a notification");
                    main(() -> context.startActivity(new Intent(context,ReplayActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)));
                    ready();
                    check((Boolean)get(activity,"inChat") && target.roomId.equals(((ReplayData.Room)get(activity,"room")).id),"ordinary foreground return restores the same muted conversation");
                }
                await(() -> contains(target.id) && visibleText(target.content),10000,"foreground catch-up renders the exact original delivered text");
                main(() -> {ReplayClock.Frame current=state.frame(data.room(target.roomId).duration);boolean valid=true;for(ReplayData.Message message:visible())valid&=target.roomId.equals(message.roomId) && current.includes(message.day,message.second);check(valid,"returned chat contains only the selected room and due messages");});
                await(() -> {ReplayClock.Frame current=state.frame(data.room(target.roomId).duration);ReplayReadState.Cursor read=state.readCursor(target.roomId,current);return read!=null && (read.day>target.day || read.day==target.day && (read.second>target.second || read.second==target.second && read.id>=target.id));},10000,"actual reading exposure marks the delivered text read");
                tap(() -> (View)get(activity,"backButton"));await(() -> !(Boolean)get(activity,"inChat"),5000,"chat header returns to the actual room list");
                reports.add((enabled?"enabled":"muted")+": day="+(target.day+1)+", second="+target.second+", alarm_delay="+(observed.second-target.second)+"s");
                manager.cancel(100);
            }
            check(before.equals(hash(database)),"real replay database bytes remain unchanged");
            check(savedSource.equals(source.getAll()),"source selection and source metadata remain unchanged");
            return "Replay background delivery: "+checks+" checks passed; "+String.join("; ",reports)+"; actual system alarm, notification touch and muted catch-up; preferences restored";
        } finally {
            ReplayAlarm.importing=true;
            try {
                cancelAlarm();if(activity!=null && !activity.isDestroyed())main(activity::finish);runner.waitForIdleSync();
                await(() -> {for(Thread thread:Thread.getAllStackTraces().keySet())if(thread.isAlive() && "replay-alarm".equals(thread.getName()))return false;return true;},10000,"in-flight alarm receivers finish before preference restoration");
            } finally {
                ReplayOriginalMessageComparison.restore(prefs,saved);ReplayOriginalMessageComparison.restore(reads,savedReads);roomStates.close();
                manager.cancel(100);if(original!=null)manager.notify(original.getTag(),original.getId(),original.getNotification());else if(channel==null)manager.deleteNotificationChannel("replay_messages");
                ReplayAlarm.importing=previousImport;ReplayAlarm.reschedule(context);
                if(!saved.equals(prefs.getAll()) || !savedReads.equals(reads.getAll()) || !savedSource.equals(source.getAll()))throw new AssertionError("Background tests changed active preferences");
            }
        }
    }
    private ReplayData.Message next(SQLiteDatabase db) {
        int second=(int)(Math.floorMod(System.currentTimeMillis()+ReplayClock.JST_MS,ReplayClock.DAY_MS)/1000);
        String sql="SELECT m.id,m.day,m.second,m.room_id,m.content FROM messages m JOIN rooms r ON r.id=m.room_id WHERE m.sender_id=r.sender_id AND m.type=1 AND m.content<>'' AND m.second BETWEEN ? AND ? AND NOT EXISTS(SELECT 1 FROM messages p JOIN rooms pr ON pr.id=p.room_id WHERE p.sender_id=pr.sender_id AND p.day=m.day AND p.second>? AND p.second<m.second) ORDER BY m.second,m.id LIMIT 1";
        try(Cursor c=db.rawQuery(sql,new String[]{""+(second+45),""+Math.min(86399,second+180),""+second})) {
            check(c.moveToFirst(),"archive needs a real text that is the day's next message in 45-180 seconds; rerun later without fabricating data");
            ReplayData.Message result=new ReplayData.Message();result.id=c.getLong(0);result.day=c.getInt(1);result.second=c.getInt(2);result.roomId=c.getString(3);result.content=c.getString(4);result.type=1;return result;
        }
    }
    private long count(SQLiteDatabase db,String room,ReplayClock.Frame start,ReplayClock.Frame end,int origin) {
        List<String> args=new ArrayList<>();args.add(""+(start.day+origin));args.add(""+(start.day+origin));args.add(""+start.second);args.add(""+(end.day+origin));args.add(""+(end.day+origin));args.add(""+end.second);if(room!=null)args.add(room);
        try(Cursor c=db.rawQuery("SELECT COUNT(*) FROM messages m JOIN rooms r ON r.id=m.room_id WHERE m.sender_id=r.sender_id AND (m.day>? OR(m.day=? AND m.second>?)) AND (m.day<? OR(m.day=? AND m.second<=?))"+(room==null?"":" AND m.room_id=?"),args.toArray(new String[0]))){if(!c.moveToFirst())throw new AssertionError("Missing independent count");return c.getLong(0);}
    }
    private void tapNotification(String text) throws Exception {
        Instrumentation.ActivityMonitor monitor=runner.addMonitor(ReplayActivity.class.getName(),null,false);
        try {
            shell("cmd statusbar expand-notifications");Rect[] rect={null};
            await(() -> {AccessibilityNodeInfo root=runner.getUiAutomation().getRootInActiveWindow();if(root==null)return false;try{List<Rect> found=new ArrayList<>();notificationText(root,text,found);if(found.size()!=1)return false;rect[0]=found.get(0);return !rect[0].isEmpty();}finally{root.recycle();}},10000,"posted message summary is uniquely visible in the actual system notification shade");
            SystemClock.sleep(300);capture("background-notification.png");touch(rect[0]);
            ReplayActivity opened=(ReplayActivity)runner.waitForMonitorWithTimeout(monitor,10000);
            check(opened!=null,"actual system notification touch launches the replay Activity");activity=opened;ready();
            check(!(Boolean)get(activity,"inChat"),"notification opens the normal room list");
        } finally {runner.removeMonitor(monitor);shell("cmd statusbar collapse");}
    }
    private void notificationText(AccessibilityNodeInfo node,String text,List<Rect> found) {
        if(node.isVisibleToUser() && "com.android.systemui".contentEquals(node.getPackageName()==null?"":node.getPackageName()) && text.contentEquals(node.getText()==null?"":node.getText())){Rect rect=new Rect();node.getBoundsInScreen(rect);found.add(rect);}
        for(int n=0;n<node.getChildCount();n++){AccessibilityNodeInfo child=node.getChild(n);if(child!=null)try{notificationText(child,text,found);}finally{child.recycle();}}
    }
    private void ready() throws Exception {await(() -> !activity.isDestroyed() && activity.hasWindowFocus() && (Boolean)get(activity,"resumed") && !(Boolean)get(activity,"importing") && get(activity,"data")!=null,30000,"actual replay page and source refresh are ready");}
    private void openRoom(String room) throws Exception {
        int[] position={-1};main(() -> {ListView list=(ListView)get(activity,"roomList");for(int n=0;n<list.getCount();n++)if(room.equals(((ReplayData.Room)list.getAdapter().getItem(n)).id))position[0]=n;if(position[0]>=0)list.setSelection(position[0]);});
        check(position[0]>=0,"scheduled room exists in the actual list");
        await(() -> {ListView list=(ListView)get(activity,"roomList");View row=list.getChildAt(position[0]-list.getFirstVisiblePosition());return row!=null && row.isLaidOut();},5000,"scheduled room is laid out");
        tap(() -> {ListView list=(ListView)get(activity,"roomList");return list.getChildAt(position[0]-list.getFirstVisiblePosition());});
        await(() -> (Boolean)get(activity,"inChat") && room.equals(((ReplayData.Room)get(activity,"room")).id),5000,"actual room touch opens the scheduled conversation");
    }
    private StatusBarNotification notification(){for(StatusBarNotification value:manager.getActiveNotifications())if(value.getId()==100 && value.getTag()==null)return value;return null;}
    private List<ReplayData.Message> visible(){return (List<ReplayData.Message>)get(activity,"visible");}
    private boolean contains(long id){for(ReplayData.Message message:visible())if(message.id==id)return true;return false;}
    private boolean visibleText(String text){ListView list=(ListView)get(activity,"list");for(int n=0;n<list.getChildCount();n++)if(hasText(list.getChildAt(n),text))return true;return false;}
    private static boolean hasText(View view,String text){if(view instanceof TextView && text.contentEquals(((TextView)view).getText()))return true;if(view instanceof ViewGroup)for(int n=0;n<((ViewGroup)view).getChildCount();n++)if(hasText(((ViewGroup)view).getChildAt(n),text))return true;return false;}
    private static boolean same(ReplayReadState.Cursor a,ReplayReadState.Cursor b){return a==null?b==null:b!=null && a.cycle==b.cycle && a.id==b.id && a.day==b.day && a.second==b.second;}
    private interface Target{View get();}
    private void tap(Target target) throws Exception {Rect[] rect={null};main(() -> {View view=target.get();rect[0]=new Rect();if(view==null || !view.isShown() || !view.getLocalVisibleRect(rect[0]) || rect[0].isEmpty())throw new AssertionError("Replay control is not visible");int[] xy=new int[2];view.getLocationOnScreen(xy);rect[0].offset(xy[0],xy[1]);});touch(rect[0]);runner.waitForIdleSync();SystemClock.sleep(android.view.ViewConfiguration.getPressedStateDuration()+60);}
    private void touch(Rect rect){long down=SystemClock.uptimeMillis();for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}){MotionEvent event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,rect.centerX(),rect.centerY(),0);event.setSource(InputDevice.SOURCE_TOUCHSCREEN);try{if(!runner.getUiAutomation().injectInputEvent(event,true))throw new AssertionError("Background interaction injection failed");}finally{event.recycle();}if(action==MotionEvent.ACTION_DOWN)SystemClock.sleep(45);}}
    private void capture(String name) throws Exception {Bitmap screen=runner.getUiAutomation().takeScreenshot();check(screen!=null,"system notification screen is captured");try(FileOutputStream output=new FileOutputStream(new File(context.getCacheDir(),name))){if(!screen.compress(Bitmap.CompressFormat.PNG,100,output))throw new AssertionError("Cannot save notification screenshot");}finally{screen.recycle();}}
    private void cancelAlarm(){PendingIntent intent=PendingIntent.getBroadcast(context,100,new Intent(context,ReplayAlarm.class).setAction("local.replive.replay.TICK"),PendingIntent.FLAG_NO_CREATE|PendingIntent.FLAG_IMMUTABLE);if(intent!=null)((AlarmManager)context.getSystemService(Context.ALARM_SERVICE)).cancel(intent);}
    private void shell(String command) throws Exception {try(InputStream input=new android.os.ParcelFileDescriptor.AutoCloseInputStream(runner.getUiAutomation().executeShellCommand(command))){byte[] buffer=new byte[1024];while(input.read(buffer)!=-1){}}}
    private SharedPreferences preferences(String name){return context.getSharedPreferences(name,0);}
    private void status(String message){android.os.Bundle result=new android.os.Bundle();result.putString("stream","Replay background observation: "+message+"\n");runner.sendStatus(0,result);}
    private static String hash(File file) throws Exception {MessageDigest digest=MessageDigest.getInstance("SHA-256");try(FileInputStream input=new FileInputStream(file)){byte[] buffer=new byte[65536];int n;while((n=input.read(buffer))!=-1)digest.update(buffer,0,n);}StringBuilder result=new StringBuilder();for(byte value:digest.digest())result.append(String.format(java.util.Locale.ROOT,"%02x",value&255));return result.toString();}
    private static Object get(Object owner,String name){try{Field field=owner.getClass().getDeclaredField(name);field.setAccessible(true);return field.get(owner);}catch(Exception error){throw new AssertionError(error);}}
    private interface Ready{boolean get();}
    private void await(Ready ready,long timeout,String message) throws Exception {long end=SystemClock.elapsedRealtime()+timeout;while(SystemClock.elapsedRealtime()<end){boolean[] result={false};main(() -> result[0]=ready.get());if(result[0]){checks++;return;}Thread.sleep(30);}throw new AssertionError(message);}
    private void check(boolean condition,String message){if(!condition)throw new AssertionError(message);checks++;}
    private void main(Runnable action){Throwable[] error={null};runner.runOnMainSync(() -> {try{action.run();}catch(Throwable failure){error[0]=failure;}});if(error[0]!=null)throw new AssertionError(error[0]);}
}
