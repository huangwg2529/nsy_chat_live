package local.replive.replay;

import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.DatePicker;
import android.widget.ListView;
import android.widget.TextView;
import java.io.File;
import java.lang.reflect.Field;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 原日期框采用真实存档边界；虚构历显示与定位使用同一时间线。 */
final class ReplayDateInstrumentTests {
    private final Instrumentation runner;
    private ReplayActivity activity;
    private ReplayMenuActivity menu;
    private int checks;
    private ReplayData.Room selectedRoom;
    ReplayDateInstrumentTests(Instrumentation runner){this.runner=runner;}
    String run() throws Exception {
        SharedPreferences prefs=preferences("offline_replay"),reads=preferences("offline_replay.read"),source=preferences("offline_source");
        Map<String,?> saved=new HashMap<>(prefs.getAll()),savedReads=new HashMap<>(reads.getAll()),savedSource=new HashMap<>(source.getAll());
        Map<String,Map<String,?>> roomPreferences=new HashMap<>();
        try(ReplayData data=new ReplayData(runner.getTargetContext());SQLiteDatabase db=SQLiteDatabase.openDatabase(new File(runner.getTargetContext().getFilesDir(),"replay/replay.db").getAbsolutePath(),null,SQLiteDatabase.OPEN_READONLY)) {
            for(ReplayData.Room room:data.rooms())for(String suffix:new String[]{"",".read"}) {String name=ReplayState.roomPreferences("offline_replay",room.id)+suffix;roomPreferences.put(name,new HashMap<>(preferences(name).getAll()));preferences(name).edit().clear().commit();}
            prefs.edit().putBoolean("loop",true).putBoolean("show_all_messages",false).commit();
            ReplayState root=new ReplayState(runner.getTargetContext());
            for(ReplayData.Room room:data.rooms()) {
                root.showOwnMessages(room.id,false);
                try(Cursor c=db.rawQuery("SELECT MIN(source_time),MAX(source_time),MIN(day),MAX(day) FROM messages WHERE room_id=? AND sender_id=?",new String[]{room.id,room.sender})) {
                    check(c.moveToFirst(),"independent per-room timestamp bounds exist");if(c.isNull(0))continue;
                    LocalDate a=Instant.ofEpochMilli(c.getLong(0)).atOffset(ZoneOffset.ofHours(9)).toLocalDate(),b=Instant.ofEpochMilli(c.getLong(1)).atOffset(ZoneOffset.ofHours(9)).toLocalDate();
                    check(a.toString().equals(room.sourceStart) && a.plusDays(room.duration-1).equals(b),"each room has its own exact original first/last dates");
                    check(room.firstDay==c.getInt(2) && room.duration==c.getInt(3)-c.getInt(2)+1,"room duration includes its own empty days only");
                    ReplayState own=root.forRoom(data,room.id);check(own.frame(room.duration).day==0 && own.loop(),"each newly initialized room starts on its own Day1 with default looping");
                    List<ReplayData.Message> firstDay=data.messagesStartingAt(room.id,new ReplayClock.Frame(0,86399,0,false),null,20000);
                    check(!firstDay.isEmpty() && firstDay.get(0).day==0,"each real first owner message maps to local day zero");
                    try(Cursor messages=db.rawQuery("SELECT id,day,second FROM messages WHERE room_id=? AND sender_id=? ORDER BY day,second,id",new String[]{room.id,room.sender})) {
                        List<ReplayData.Message> actual=data.messagesStartingAt(room.id,new ReplayClock.Frame(room.duration-1,86399,0,false),null,20000);int n=0;
                        while(messages.moveToNext()) {ReplayData.Message message=actual.get(n++);check(message.id==messages.getLong(0) && message.day==messages.getInt(1)-room.firstDay && message.second==messages.getInt(2),"all real owner messages preserve order, room-relative day and original second");}
                        check(n==actual.size(),"no self messages enter per-room timeline");
                    }
                    if(room.duration>360 && selectedRoom==null)selectedRoom=room;
                }
            }
            check(selectedRoom!=null,"year-two UI verification has a real room longer than 360 days");
            ReplayData.Room other=null;for(ReplayData.Room r:data.rooms())if(r.sourceStart!=null && r.firstDay!=selectedRoom.firstDay){other=r;break;}
            check(other!=null,"real archive contains people with different first dates");
            ReplayState state=root.forRoom(data,selectedRoom.id),otherState=root.forRoom(data,other.id);
            SharedPreferences ownPrefs=preferences(ReplayState.roomPreferences("offline_replay",selectedRoom.id));
            SharedPreferences ownReads=preferences(ReplayState.roomPreferences("offline_replay",selectedRoom.id)+".read");
            check(ownPrefs.edit().putLong("anchor_day",ReplayClock.japanDay(System.currentTimeMillis())).putLong("offset_days",2L*selectedRoom.duration+5).putBoolean("loop",true).commit(),"third playback pass is prepared for one room only");
            otherState.seek(data,other.duration-1);Map<String,?> otherBefore=new HashMap<>(preferences(ReplayState.roomPreferences("offline_replay",other.id)).getAll()),otherReads=new HashMap<>(preferences(ReplayState.roomPreferences("offline_replay",other.id)+".read").getAll());
            state.seek(data,360);assertSeek(data,db,state,selectedRoom,360,2);
            state.seek(data,0);assertSeek(data,db,state,selectedRoom,0,2);
            state.advance();check(state.frame(selectedRoom.duration).day==1,"advance moves only the selected room");state.reset();check(state.frame(selectedRoom.duration).day==0,"reset returns only the selected room to Day1");
            check(otherBefore.equals(preferences(ReplayState.roomPreferences("offline_replay",other.id)).getAll()) && otherReads.equals(preferences(ReplayState.roomPreferences("offline_replay",other.id)+".read").getAll()),"seeking, advancing, read resets and restarting one person never change the other person");
            Map<String,?> clockBefore=new HashMap<>(ownPrefs.getAll()),readsBefore=new HashMap<>(ownReads.getAll());
            for(int invalid:new int[]{-1,selectedRoom.duration}) {boolean rejected=false;try{state.seek(data,invalid);}catch(IllegalArgumentException expected){rejected=true;}check(rejected,"out-of-range room replay day is rejected");}
            check(clockBefore.equals(ownPrefs.getAll()) && readsBefore.equals(ownReads.getAll()),"invalid dates leave playback and read state unchanged");
            state.setLoop(false);state.seek(data,selectedRoom.duration-1);assertSeek(data,db,state,selectedRoom,selectedRoom.duration-1,0);check(!state.frame(selectedRoom.duration).finished,"last-day shortcut means last playback day, not forced end-of-day");
            state.setLoop(true);state.seek(data,0);
            LocalDate first=LocalDate.parse(selectedRoom.sourceStart),last=first.plusDays(selectedRoom.duration-1);
            start();assertShowAll(data,root,state,ownPrefs,ownReads);Map<String,?> cancelled=clockSettings(ownPrefs);openHomePicker();DatePicker picker=picker();
            main(() -> {check(Instant.ofEpochMilli(picker.getMinDate()).atZone(ZoneId.systemDefault()).toLocalDate().equals(first),"native minimum is the first original message date in picker-local coordinates");check(Instant.ofEpochMilli(picker.getMaxDate()).atZone(ZoneId.systemDefault()).toLocalDate().equals(last),"native maximum is the last original message date in picker-local coordinates");});
            capture("date-picker-original-range.png");tapId(android.R.id.button2);await(activity::hasWindowFocus,5000,"date cancellation restores home focus");
            check(cancelled.equals(clockSettings(ownPrefs)),"cancel does not seek or change loop policy");
            openHomePicker();setDate(first.plusDays(360));tapId(android.R.id.button1);await(() -> state.frame(selectedRoom.duration).day==360 && activity.hasWindowFocus(),10000,"native date confirmation seeks to this person's original year-two boundary");
            check(state.loop(),"date selection preserves loop mode");
            openRoom(selectedRoom.id);assertVisible(state.frame(selectedRoom.duration));
            Instrumentation.ActivityMonitor monitor=runner.addMonitor(ReplayMenuActivity.class.getName(),null,false);
            try{tap(() -> (View)get(activity,"menuButton"));menu=(ReplayMenuActivity)runner.waitForMonitorWithTimeout(monitor,10000);check(menu!=null,"actual chat menu opens");}finally{runner.removeMonitor(monitor);}
            tapText("重放设置");await(() -> focusedPrefix("噶比虚构历2年1月1日"),5000,"replay settings display year two, not the original date");capture("date-settings-year-two.png");
            tapText("推进到指定日期");await(() -> pickerOrNull()!=null,5000,"chat settings open the same original date picker");tapId(android.R.id.button3);
            await(() -> state.frame(selectedRoom.duration).day==selectedRoom.duration-1 && menu.isDestroyed(),10000,"actual neutral shortcut seeks this person's last day and closes the menu");ready();
            check(("Day "+selectedRoom.duration).contentEquals(((TextView)get(activity,"dayPill")).getText()),"returned chat shows this person's selected last playback day");
            assertVisible(state.frame(selectedRoom.duration));capture("date-last-day-chat.png");
            main(activity::finish);runner.waitForIdleSync();start();check(state.frame(selectedRoom.duration).day==selectedRoom.duration-1 && state.loop(),"date and mode survive Activity replacement");
            openHomePicker();setDate(first);tapId(android.R.id.button1);await(() -> state.frame(selectedRoom.duration).day==0 && activity.hasWindowFocus(),10000,"native picker can seek backward to this person's original first date");
            openRoom(selectedRoom.id);assertVisible(state.frame(selectedRoom.duration));check("Day 1".contentEquals(((TextView)get(activity,"dayPill")).getText()),"first-year return displays Day1 without residual year-two timeline");
            check(savedSource.equals(source.getAll()),"date controls do not change source identity or metadata");
            return "Replay date navigation: "+checks+" checks passed; actual original-date picker bounds/cancel/confirm/last-day; year-two display, history read context and Activity persistence; preferences restored";
        } catch(Exception | AssertionError error) {
            try{capture("date-failure.png");}catch(Exception ignored){}throw error;
        } finally {
            try{if(menu!=null && !menu.isDestroyed())main(menu::finish);if(activity!=null && !activity.isDestroyed())main(activity::finish);runner.waitForIdleSync();}
            finally{ReplayOriginalMessageComparison.restore(prefs,saved);ReplayOriginalMessageComparison.restore(reads,savedReads);for(Map.Entry<String,Map<String,?>> entry:roomPreferences.entrySet())ReplayOriginalMessageComparison.restore(preferences(entry.getKey()),entry.getValue());if(!saved.equals(prefs.getAll()) || !savedReads.equals(reads.getAll()) || !savedSource.equals(source.getAll()))throw new AssertionError("Date tests changed active preferences");for(Map.Entry<String,Map<String,?>> entry:roomPreferences.entrySet())if(!entry.getValue().equals(preferences(entry.getKey()).getAll()))throw new AssertionError("Date tests changed a room's preferences");ReplayAlarm.reschedule(runner.getTargetContext());}
        }
    }
    private void assertShowAll(ReplayData data, ReplayState root, ReplayState roomState, SharedPreferences clock, SharedPreferences reads) throws Exception {
        int before=checks;
        Map<String,?> savedClock=clockSettings(clock),savedReads=new HashMap<>(reads.getAll());
        ReplayClock.Frame replay=roomState.frame(selectedRoom.duration);
        ReplayClock.Frame end=new ReplayClock.Frame(selectedRoom.duration-1,86399,0,true);
        ReplayData.Message last=data.messages(selectedRoom.id,end,null,1).get(0);
        check(!replay.includes(last.day,last.second),"the latest archived message lies beyond the playback cutoff");
        tap(() -> (View)get(activity,"menuButton"));tapText("显示所有消息");
        check(new ReplayState(runner.getTargetContext()).showAllMessages(),"home menu saves the global archive display preference");
        for(ReplayData.Room room:data.rooms()) {
            ReplayClock.Frame frame=root.displayFrame(data,room.id);
            check(frame.day==room.duration-1 && frame.second==86399,"archive display covers the full range of every room");
        }
        openRoom(selectedRoom.id);
        main(() -> {
            List<ReplayData.Message> messages=(List<ReplayData.Message>)get(activity,"visible");
            check(!messages.isEmpty() && messages.get(messages.size()-1).id==last.id,"chat immediately shows the newest archived message");
        });
        main(activity::onBackPressed);
        tap(() -> (View)get(activity,"menuButton"));tapText("显示所有消息");
        ReplayClock.Frame restored=root.displayFrame(data,selectedRoom.id);
        check(!root.showAllMessages() && !restored.includes(last.day,last.second),"turning off archive display restores the playback cutoff");
        check(savedClock.equals(clockSettings(clock)) && savedReads.equals(reads.getAll()),"browsing the full archive preserves playback and read progress");
        android.os.Bundle result=new android.os.Bundle();
        result.putString("stream", "Show all messages: "+(checks-before)+" checks passed\n");
        runner.sendStatus(0,result);
    }
    private void assertSeek(ReplayData data,SQLiteDatabase db,ReplayState state,ReplayData.Room room,int day,long cycle) {
        ReplayClock.Frame frame=state.frame(room.duration);check(frame.day==day && frame.cycle==cycle && !frame.finished,"seek preserves playback pass and selects the requested day");
        int now=(int)(Math.floorMod(System.currentTimeMillis()+ReplayClock.JST_MS,ReplayClock.DAY_MS)/1000);check(Math.abs(frame.second-now)<=1,"date-only seek preserves the actual JST time of day");
        ReplayClock.Frame notice=state.noticeFrame();check(notice!=null && notice.day==day && notice.cycle==cycle && Math.abs(notice.second-frame.second)<=1,"seek starts a new notification baseline at its playback position, so the next due message is not lost");
        {
            ReplayReadState.Cursor read=state.readCursor(room.id,frame);
            try(Cursor c=db.rawQuery("SELECT id,day,second FROM messages WHERE room_id=? AND sender_id=? AND day<? ORDER BY day DESC,second DESC,id DESC LIMIT 1",new String[]{room.id,room.sender,""+(day+room.firstDay)})) {
                boolean exists=c.moveToFirst();check(exists?read!=null && read.id==c.getLong(0) && read.day==c.getInt(1)-room.firstDay && read.second==c.getInt(2) && read.cycle==cycle:read==null,"read context equals independent SQL for history before the selected date");
            }
            ReplayData.Unread unread=data.unread(room.id,frame,read);check(unread.first==null || unread.first.day==day,"first unread is on the selected date, never the old beginning of the archive");
        }
    }
    private void start() throws Exception {activity=(ReplayActivity)runner.startActivitySync(new Intent(runner.getTargetContext(),ReplayActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));ready();}
    private void ready() throws Exception {await(() -> activity.hasWindowFocus() && (Boolean)get(activity,"resumed") && !(Boolean)get(activity,"importing") && get(activity,"data")!=null,20000,"actual replay page is ready");}
    private void openHomePicker() throws Exception {tap(() -> (View)get(activity,"menuButton"));tapText("推进到指定日期");await(() -> focusedPrefix("选择房间"),5000,"room chooser owns window focus before selecting a person");tapText(selectedRoom.name);await(() -> pickerOrNull()!=null,5000,"home menu selects a room then opens its native year/month/day control");}
    private void setDate(LocalDate date){main(() -> {DatePicker picker=picker();picker.updateDate(date.getYear(),date.getMonthValue()-1,date.getDayOfMonth());check(picker.getYear()==date.getYear() && picker.getMonth()==date.getMonthValue()-1 && picker.getDayOfMonth()==date.getDayOfMonth(),"native date fields contain the intended original date");});}
    private DatePicker picker(){DatePicker picker=pickerOrNull();if(picker==null)throw new AssertionError("No focused date picker");return picker;}
    private DatePicker pickerOrNull(){for(View root:android.view.inspector.WindowInspector.getGlobalWindowViews())if(root.hasWindowFocus()){View found=type(root,DatePicker.class);if(found!=null)return (DatePicker)found;}return null;}
    private boolean focusedPrefix(String prefix){for(View root:android.view.inspector.WindowInspector.getGlobalWindowViews())if(root.hasWindowFocus() && prefix(root,prefix))return true;return false;}
    private boolean prefix(View view,String prefix){if(view instanceof TextView && ((TextView)view).getText().toString().startsWith(prefix) && view.isShown())return true;if(view instanceof ViewGroup)for(int n=0;n<((ViewGroup)view).getChildCount();n++)if(prefix(((ViewGroup)view).getChildAt(n),prefix))return true;return false;}
    private void tapId(int id) throws Exception {tap(() -> {for(View root:android.view.inspector.WindowInspector.getGlobalWindowViews())if(root.hasWindowFocus()){View found=root.findViewById(id);if(found!=null && found.isShown())return found;}return null;});}
    private void tapText(String label) throws Exception {tap(() -> {for(View root:android.view.inspector.WindowInspector.getGlobalWindowViews())if(root.hasWindowFocus()){View found=text(root,label);if(found!=null)return found;}return null;});}
    private static View text(View view,String label){if(view instanceof TextView && label.contentEquals(((TextView)view).getText()) && view.isShown())return view;if(view instanceof ViewGroup)for(int n=0;n<((ViewGroup)view).getChildCount();n++){View found=text(((ViewGroup)view).getChildAt(n),label);if(found!=null)return found;}return null;}
    private static View type(View view,Class<?> type){if(type.isInstance(view) && view.isShown())return view;if(view instanceof ViewGroup)for(int n=0;n<((ViewGroup)view).getChildCount();n++){View found=type(((ViewGroup)view).getChildAt(n),type);if(found!=null)return found;}return null;}
    private void openRoom(String id) throws Exception {int[] position={-1};main(() -> {ListView list=(ListView)get(activity,"roomList");for(int n=0;n<list.getCount();n++)if(id.equals(((ReplayData.Room)list.getAdapter().getItem(n)).id))position[0]=n;if(position[0]>=0)list.setSelection(position[0]);});check(position[0]>=0,"real room exists");await(() -> {ListView list=(ListView)get(activity,"roomList");View row=list.getChildAt(position[0]-list.getFirstVisiblePosition());return row!=null && row.isLaidOut();},5000,"real room is in the viewport");tap(() -> {ListView list=(ListView)get(activity,"roomList");return list.getChildAt(position[0]-list.getFirstVisiblePosition());});await(() -> (Boolean)get(activity,"inChat") && id.equals(((ReplayData.Room)get(activity,"room")).id),5000,"actual room click enters the selected-date conversation");}
    private void assertVisible(ReplayClock.Frame frame){main(() -> {boolean allowed=true;for(ReplayData.Message message:(List<ReplayData.Message>)get(activity,"visible"))allowed&=frame.includes(message.day,message.second) && ((ReplayData.Room)get(activity,"room")).id.equals(message.roomId);check(allowed,"visible chat never crosses the selected date/time or room");});}
    private static Map<String,?> clockSettings(SharedPreferences prefs){Map<String,Object> result=new HashMap<>();for(String key:new String[]{"anchor_day","offset_days","loop","timeline_revision"})result.put(key,prefs.getAll().get(key));return result;}
    private interface Target{View get();}
    private void tap(Target target) throws Exception {View[] chosen={null};await(() -> {chosen[0]=target.get();return chosen[0]!=null && chosen[0].isShown() && chosen[0].isLaidOut() && chosen[0].isEnabled();},10000,"date control is present");SystemClock.sleep(450);runner.waitForIdleSync();Rect[] rect={null};main(() -> {View view=target.get();rect[0]=new Rect();if(view==null || !view.hasWindowFocus() || !view.getLocalVisibleRect(rect[0]) || rect[0].isEmpty())throw new AssertionError("Date control has no focused visible touch area");int[] xy=new int[2];view.getLocationOnScreen(xy);rect[0].offset(xy[0],xy[1]);});long down=SystemClock.uptimeMillis();for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}){MotionEvent event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,rect[0].centerX(),rect[0].centerY(),0);event.setSource(InputDevice.SOURCE_TOUCHSCREEN);try{if(!runner.getUiAutomation().injectInputEvent(event,true))throw new AssertionError("Date touch failed");}finally{event.recycle();}SystemClock.sleep(45);}SystemClock.sleep(android.view.ViewConfiguration.getPressedStateDuration()+80);runner.waitForIdleSync();}
    private void capture(String name) throws Exception {SystemClock.sleep(300);android.graphics.Bitmap bitmap=runner.getUiAutomation().takeScreenshot();check(bitmap!=null,"actual date control screenshot exists");try(java.io.FileOutputStream output=new java.io.FileOutputStream(new File(runner.getTargetContext().getCacheDir(),name))){bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,output);}finally{bitmap.recycle();}}
    private SharedPreferences preferences(String name){return runner.getTargetContext().getSharedPreferences(name,0);}
    private static Object get(Object owner,String name){try{Field field=owner.getClass().getDeclaredField(name);field.setAccessible(true);return field.get(owner);}catch(Exception error){throw new AssertionError(error);}}
    private interface Ready{boolean get();}
    private void await(Ready ready,long timeout,String message) throws Exception {long end=SystemClock.elapsedRealtime()+timeout;while(SystemClock.elapsedRealtime()<end){boolean[] result={false};main(() -> result[0]=ready.get());if(result[0]){checks++;return;}Thread.sleep(30);}throw new AssertionError(message);}
    private void check(boolean value,String message){if(!value)throw new AssertionError(message);checks++;}
    private void main(Runnable action){Throwable[] error={null};runner.runOnMainSync(() -> {try{action.run();}catch(Throwable failure){error[0]=failure;}});if(error[0]!=null)throw new AssertionError(error[0]);}
}
