package local.replive.replay;

import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import android.os.Process;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ListView;
import android.widget.TextView;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/** 主机停止进程并恢复原偏好；各人的准备和验证阶段不共享内存。 */
final class ReplayProcessInstrumentTests {
    private final Instrumentation runner;
    private int checks;
    ReplayProcessInstrumentTests(Instrumentation runner) { this.runner=runner; }

    String run(Bundle args) throws Exception {
        String token=args.getString("process_token",""),scenario=args.getString("process_scenario","");
        if(!token.matches("[0-9a-f]{32}") || !scenario.matches("loop_off|loop_on|restart_finished|stop_finished|advance|reset|seek_forward|seek_backward|last_day"))throw new IllegalArgumentException("Invalid cold-start test identity");
        File directory=new File(runner.getTargetContext().getCacheDir(),"replay-process-"+token);
        if(!directory.isDirectory())throw new IllegalStateException("Host preference backup is required before process testing");
        File marker=new File(directory,scenario+".json");
        String stage=args.getString("process_stage","");
        if("prepare".equals(stage))return prepare(scenario,marker);
        if("verify".equals(stage))return verify(scenario,marker);
        throw new IllegalArgumentException("Invalid process test stage");
    }

    private String prepare(String scenario,File marker) throws Exception {
        try(ReplayData data=new ReplayData(runner.getTargetContext())) {
            int second=(int)(Math.floorMod(System.currentTimeMillis()+ReplayClock.JST_MS,ReplayClock.DAY_MS)/1000);
            check(second<86280,"do not construct a scenario across the JST date boundary");
            ReplayData.Room target=null;
            for(ReplayData.Room room:data.rooms())if(room.duration>360 && (target==null || target.firstDay==0 && room.firstDay>0))target=room;
            check(target!=null,"year-two cold starts require a real person with more than 360 days");
            ReplayState root=new ReplayState(runner.getTargetContext());root.ensureData(data.version,data.duration,data.epoch);
            check(prefs("offline_replay").edit().putString("room_id",target.id).commit(),"remembered room commits before the cold start");
            Map<String,Map<String,?>> otherClocks=new HashMap<>(),otherReads=new HashMap<>();int index=0;
            for(ReplayData.Room room:data.rooms()) {
                ReplayState own=root.forRoom(data,room.id);
                boolean chosen=target.id.equals(room.id),initialLoop;long offset;
                if(chosen) {
                    initialLoop=!scenario.equals("loop_on") && !scenario.endsWith("finished");
                    offset=scenario.endsWith("finished")?room.duration:scenario.equals("loop_on")?2:2L*room.duration+(scenario.equals("seek_backward")?360:2);
                } else {
                    initialLoop=index%2==0;
                    int day=Math.min(room.duration-1,2+index*11);
                    offset=initialLoop?(index+1L)*room.duration+day:index%3==1?room.duration:day;
                }
                SharedPreferences clock=prefs(roomName(room.id)),reads=prefs(roomName(room.id)+".read");
                check(clock.edit().putLong("anchor_day",ReplayClock.japanDay(System.currentTimeMillis())).putLong("offset_days",offset)
                        .putBoolean("loop",initialLoop).putLong("timeline_revision",own.revision()+1)
                        .remove("notice_day").remove("notice_second").remove("notice_cycle").commit(),"individual clock commits");
                check(reads.edit().clear().commit(),"individual read preparation commits");
                ReplayClock.Frame before=own.frame(room.duration);List<ReplayData.Message> prior=data.messages(room.id,before,null,1);
                if(!prior.isEmpty())check(own.markRead(room.id,prior.get(0),before),"real owner cursor commits on this person's own day and cycle");
                else check(!chosen,"the target person has a due owner message for read persistence");
                root.notifications(room.id,index%2==0);own.saveNotice(before);
                if(!chosen) {otherClocks.put(room.id,new HashMap<>(clock.getAll()));otherReads.put(room.id,new HashMap<>(reads.getAll()));}
                index++;
            }
            check(data.rooms().size()>1,"multiple real people are prepared together");
            ReplayState state=root.forRoom(data,target.id);
            switch(scenario) {
                case "loop_off": state.setLoop(false);break;
                case "loop_on": case "restart_finished": state.setLoop(true);break;
                case "advance": state.advance();break;
                case "reset": state.reset();break;
                case "seek_forward": state.seek(data,360);break;
                case "seek_backward": state.seek(data,2);break;
                case "last_day": state.seek(data,target.duration-1);break;
                case "stop_finished": break;
                default: throw new AssertionError(scenario);
            }
            boolean cleared=scenario.equals("reset") || scenario.equals("restart_finished");
            boolean loop=!scenario.equals("loop_off") && !scenario.equals("stop_finished");
            int day=cleared?0:scenario.equals("stop_finished") || scenario.equals("last_day")?target.duration-1:scenario.equals("advance")?3:scenario.equals("seek_forward")?360:2;
            long cycle=scenario.equals("advance") || scenario.startsWith("seek_") || scenario.equals("last_day")?2:0;
            ReplayClock.Frame current=state.frame(target.duration);
            check(current.day==day && current.cycle==cycle && current.finished==scenario.equals("stop_finished") && state.loop()==loop,"control action establishes the independent expected position, cycle and end policy");
            if(cleared)check(prefs(roomName(target.id)+".read").getAll().isEmpty(),"reset/end restart clears only the selected person's reads");
            for(String id:otherClocks.keySet()) {
                check(otherClocks.get(id).equals(prefs(roomName(id)).getAll()),"controlling one person leaves another person's entire clock unchanged");
                check(otherReads.get(id).equals(prefs(roomName(id)+".read").getAll()),"controlling one person leaves another person's read file unchanged");
            }
            JSONObject expected=new JSONObject();expected.put("scenario",scenario);expected.put("pid",Process.myPid());
            expected.put("version",data.version);expected.put("epoch",data.epoch);expected.put("target",target.id);
            expected.put("japan_day",ReplayClock.japanDay(System.currentTimeMillis()));expected.put("root",new JSONObject(prefs("offline_replay").getAll()));
            JSONArray rooms=new JSONArray();for(ReplayData.Room room:data.rooms())rooms.put(record(room));expected.put("rooms",rooms);
            try(FileOutputStream output=new FileOutputStream(marker)) {output.write(expected.toString().getBytes(StandardCharsets.UTF_8));output.getFD().sync();}
            return "Replay process prepare: passed; scenario="+scenario+"; pid="+Process.myPid()+"; target_day="+(current.day+1)+"; rooms="+rooms.length()+"; checks="+checks;
        }
    }

    private JSONObject record(ReplayData.Room room) throws Exception {
        JSONObject value=new JSONObject();value.put("id",room.id);value.put("first",room.firstDay);value.put("duration",room.duration);value.put("source_start",room.sourceStart==null?JSONObject.NULL:room.sourceStart);
        value.put("clock",new JSONObject(prefs(roomName(room.id)).getAll()));value.put("reads",new JSONObject(prefs(roomName(room.id)+".read").getAll()));return value;
    }

    private String verify(String scenario,File marker) throws Exception {
        check(marker.length()>0 && marker.length()<1024*1024,"persisted process marker has a bounded size");
        byte[] bytes=new byte[(int)marker.length()];
        try(FileInputStream input=new FileInputStream(marker)){int at=0;while(at<bytes.length){int count=input.read(bytes,at,bytes.length-at);if(count<0)throw new IllegalStateException("Incomplete process marker");at+=count;}}
        JSONObject expected=new JSONObject(new String(bytes,StandardCharsets.UTF_8));
        check(scenario.equals(expected.getString("scenario")),"persisted scenario identity matches");
        check(Process.myPid()!=expected.getInt("pid"),"verification uses a distinct application process");
        check(ReplayClock.japanDay(System.currentTimeMillis())==expected.getLong("japan_day"),"controlled cold-start assertion does not silently cross midnight");
        JSONArray records=expected.getJSONArray("rooms");
        assertRaw(prefs("offline_replay"),expected.getJSONObject("root"),false);
        for(int n=0;n<records.length();n++) {
            JSONObject room=records.getJSONObject(n);String name=roomName(room.getString("id"));
            assertRaw(prefs(name),room.getJSONObject("clock"),false);assertRaw(prefs(name+".read"),room.getJSONObject("reads"),false);
        }
        ReplayActivity app=null;
        try(ReplayData data=new ReplayData(runner.getTargetContext())) {
            check(data.version.equals(expected.getString("version")) && data.epoch.equals(expected.getString("epoch")),"archive identity is unchanged across processes");
            app=(ReplayActivity)runner.startActivitySync(new Intent(runner.getTargetContext(),ReplayActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            ReplayActivity activity=app;await(() -> get(activity,"data")!=null && !(Boolean)get(activity,"importing") && activity.hasWindowFocus(),20000,"cold-start archive becomes ready");
            runner.waitForIdleSync();
            ReplayState root=new ReplayState(runner.getTargetContext());
            check(expected.getString("target").equals(root.room()),"cold startup retains the remembered room instead of assigning another person's clock");
            check(data.rooms().size()==records.length(),"all real room identities survive the cold startup");
            for(int n=0;n<records.length();n++) {
                JSONObject record=records.getJSONObject(n);ReplayData.Room room=data.room(record.getString("id"));
                check(room.firstDay==record.getInt("first") && room.duration==record.getInt("duration") && (room.sourceStart==null?record.isNull("source_start"):room.sourceStart.equals(record.getString("source_start"))),"each original date range remains independent after reopening SQLite");
                ReplayState own=root.forRoom(data,room.id);JSONObject clock=record.getJSONObject("clock");
                assertRaw(prefs(roomName(room.id)),clock,true);
                ReplayClock.Frame frame=ReplayClock.frame(System.currentTimeMillis(),clock.getLong("anchor_day"),clock.getLong("offset_days"),room.duration,clock.getBoolean("loop"));
                ReplayClock.Frame current=own.frame(room.duration);
                check(current.day==frame.day && current.cycle==frame.cycle && current.finished==frame.finished,"reopened clock follows this person's persisted anchor, offset, duration and policy");
                check(root.notifications(room.id)==expected.getJSONObject("root").getBoolean("notification."+room.id),"each room retains its own notification switch");
                assertRead(own,room,current,record.getJSONObject("reads"));
            }
            for(int n=0;n<records.length();n++) {
                ReplayData.Room room=data.room(records.getJSONObject(n).getString("id"));
                Map<String,Map<String,?>> unvisitedReads=new HashMap<>();
                for(ReplayData.Room other:data.rooms())if(!other.id.equals(room.id))unvisitedReads.put(other.id,new HashMap<>(prefs(roomName(other.id)+".read").getAll()));
                openRoom(activity,room.id);ReplayState own=root.forRoom(data,room.id);
                main(() -> assertConversation(activity,room,own.frame(room.duration)));
                if(scenario.equals("seek_forward") && room.id.equals(expected.getString("target")))assertYearAfterRestart(activity);
                tap((View)get(activity,"backButton"));await(() -> !(Boolean)get(activity,"inChat") && ((View)get(activity,"roomList")).getVisibility()==View.VISIBLE,5000,"actual header returns to the real room list");
                for(int other=0;other<records.length();other++)if(other!=n) {
                    JSONObject untouched=records.getJSONObject(other);assertRaw(prefs(roomName(untouched.getString("id"))),untouched.getJSONObject("clock"),true);
                }
                for(String other:unvisitedReads.keySet())check(unvisitedReads.get(other).equals(prefs(roomName(other)+".read").getAll()),"actually reading one restored conversation does not mark another person read or clear their cursor");
            }
            ReplayClock.Frame finalFrame=root.roomFrame(data,expected.getString("target"));
            return "Replay process verify: passed; scenario="+scenario+"; previous_pid="+expected.getInt("pid")+"; pid="+Process.myPid()+"; target_day="+(finalFrame.day+1)+"; rooms="+records.length()+"; checks="+checks+"; independent raw preferences, actual chats and return";
        } finally {if(app!=null){ReplayActivity activity=app;main(activity::finish);runner.waitForIdleSync();}}
    }

    private void assertRaw(SharedPreferences prefs,JSONObject expected,boolean ignoreNotices) throws Exception {
        Map<String,?> actual=prefs.getAll();int expectedSize=0,actualSize=0;
        for(String key:actual.keySet())if(!ignoreNotices || !key.startsWith("notice_")) {
            actualSize++;check(expected.has(key) && actual.get(key).toString().equals(expected.get(key).toString()),"each persisted field survives without being replaced by another room or initialization");
        }
        java.util.Iterator<String> keys=expected.keys();while(keys.hasNext()){String key=keys.next();if(!ignoreNotices || !key.startsWith("notice_"))expectedSize++;}
        check(actualSize==expectedSize,"persisted field set matches before normalization or excluding foreground notice ticks");
    }

    private void assertRead(ReplayState state,ReplayData.Room room,ReplayClock.Frame frame,JSONObject raw) throws Exception {
        String key="room."+java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(room.id.getBytes(StandardCharsets.UTF_8));
        ReplayReadState.Cursor actual=state.readCursor(room.id,frame);
        if(!raw.has(key+".id"))check(actual==null,"cold startup does not revive a cleared or absent read cursor");
        else check(actual!=null && actual.id==raw.getLong(key+".id") && actual.day==raw.getInt(key+".day") && actual.second==raw.getInt(key+".second") && actual.cycle==raw.getLong("cycle"),"all components of this person's read cursor survive the new process");
    }

    private void assertYearAfterRestart(ReplayActivity activity) throws Exception {
        Instrumentation.ActivityMonitor monitor=runner.addMonitor(ReplayMenuActivity.class.getName(),null,false);
        ReplayMenuActivity menu=null;
        try {
            tap((View)get(activity,"menuButton"));menu=(ReplayMenuActivity)runner.waitForMonitorWithTimeout(monitor,10000);
            check(menu!=null,"restored year-two room opens the actual menu");ReplayMenuActivity page=menu;
            await(page::hasWindowFocus,5000,"restored room menu is focused");
            tap(find(page.getWindow().getDecorView(),"重放设置"));
            await(() -> focused("噶比虚构历2年1月1日",true)!=null,5000,"cold-start settings render the original selected year-two position, not Day1 or the source year");
            android.graphics.Bitmap screen=runner.getUiAutomation().takeScreenshot();check(screen!=null,"restored year-two settings screenshot exists");
            try(FileOutputStream output=new FileOutputStream(new File(runner.getTargetContext().getCacheDir(),"room-process-year-two.png"))) {check(screen.compress(android.graphics.Bitmap.CompressFormat.PNG,100,output),"year-two screenshot is saved");}finally {screen.recycle();}
            tap(focused("关闭",false));await(page::hasWindowFocus,5000,"settings close returns to the same menu");
            tap(find(page.getWindow().getDecorView(),"戻る"));await(() -> activity.hasWindowFocus() && !(Boolean)get(activity,"importing"),15000,"year-two menu returns to the restored conversation");
        } finally {runner.removeMonitor(monitor);if(menu!=null && !menu.isDestroyed()){ReplayMenuActivity page=menu;main(page::finish);runner.waitForIdleSync();}}
    }

    private static View find(View view,String label) {
        if(!view.isShown())return null;
        if(view instanceof TextView && label.contentEquals(((TextView)view).getText()) || label.contentEquals(view.getContentDescription()==null?"":view.getContentDescription()))return view;
        if(view instanceof ViewGroup)for(int n=0;n<((ViewGroup)view).getChildCount();n++){View result=find(((ViewGroup)view).getChildAt(n),label);if(result!=null)return result;}
        return null;
    }
    private static View focused(String label,boolean prefix) {
        for(View root:android.view.inspector.WindowInspector.getGlobalWindowViews())if(root.hasWindowFocus()) {View found=prefix?prefix(root,label):find(root,label);if(found!=null)return found;}
        return null;
    }
    private static View prefix(View view,String label) {
        if(!view.isShown())return null;if(view instanceof TextView && ((TextView)view).getText().toString().startsWith(label))return view;
        if(view instanceof ViewGroup)for(int n=0;n<((ViewGroup)view).getChildCount();n++){View result=prefix(((ViewGroup)view).getChildAt(n),label);if(result!=null)return result;}
        return null;
    }

    private void openRoom(ReplayActivity activity,String id) throws Exception {
        int[] position={-1};View[] row={null};
        main(() -> {ListView list=(ListView)get(activity,"roomList");for(int n=0;n<list.getCount();n++)if(id.equals(((ReplayData.Room)list.getAdapter().getItem(n)).id))position[0]=n;if(position[0]>=0)list.setSelection(position[0]);});
        check(position[0]>=0,"real room remains present after cold startup");
        await(() -> {ListView list=(ListView)get(activity,"roomList");row[0]=list.getChildAt(position[0]-list.getFirstVisiblePosition());return row[0]!=null && row[0].isLaidOut() && row[0].getLocalVisibleRect(new android.graphics.Rect());},5000,"room row is actually in the viewport");
        tap(row[0]);await(() -> (Boolean)get(activity,"inChat") && id.equals(((ReplayData.Room)get(activity,"room")).id),5000,"actual room touch opens its own restored conversation");
    }

    private void assertConversation(ReplayActivity activity,ReplayData.Room room,ReplayClock.Frame frame) {
        check(room.name.contentEquals(((TextView)get(activity,"title")).getText()),"header shows the correct real person");
        check(("Day "+(frame.day+1)).contentEquals(((TextView)get(activity,"dayPill")).getText()),"visible Day uses this person's restored position");
        List<ReplayData.Message> visible=(List<ReplayData.Message>)get(activity,"visible");int sourceDay=room.firstDay+frame.day;
        try(SQLiteDatabase db=SQLiteDatabase.openDatabase(new File(activity.getFilesDir(),"replay/replay.db").getAbsolutePath(),null,SQLiteDatabase.OPEN_READONLY)) {
            try(Cursor count=db.rawQuery("SELECT COUNT(*) FROM messages WHERE room_id=? AND sender_id=? AND (day<? OR(day=? AND second<=?))",new String[]{room.id,room.sender,""+sourceDay,""+sourceDay,""+frame.second})) {
                check(count.moveToFirst() && visible.isEmpty()==(count.getLong(0)==0),"empty state agrees with independent owner-only source-date SQL");
            }
            for(ReplayData.Message message:visible) {
                check(room.id.equals(message.roomId) && frame.includes(message.day,message.second),"cold startup never exposes another room or a future message");
                try(Cursor c=db.rawQuery("SELECT content,day,second FROM messages WHERE id=? AND room_id=? AND sender_id=?",new String[]{""+message.id,room.id,room.sender})) {
                    check(c.moveToFirst() && message.content.equals(c.getString(0)) && message.day==c.getInt(1)-room.firstDay && message.second==c.getInt(2),"visible owner message preserves original text, personal source-day mapping and second");
                }
            }
        }
    }

    private String roomName(String id) {return ReplayState.roomPreferences("offline_replay",id);}
    private SharedPreferences prefs(String name) {return runner.getTargetContext().getSharedPreferences(name,0);}
    private interface Ready {boolean get();}
    private void await(Ready ready,long timeout,String message) throws Exception {long end=SystemClock.uptimeMillis()+timeout;while(SystemClock.uptimeMillis()<end){boolean[] value={false};main(() -> value[0]=ready.get());if(value[0]){checks++;return;}Thread.sleep(25);}throw new AssertionError(message);}
    private void tap(View view) throws Exception {
        runner.waitForIdleSync();SystemClock.sleep(450);int[] xy=new int[2];main(() -> {android.graphics.Rect rect=new android.graphics.Rect();if(view==null || !view.isShown() || !view.isLaidOut() || !view.hasWindowFocus() || !view.getLocalVisibleRect(rect) || rect.isEmpty())throw new AssertionError("Cold-start control is not focused and visible");view.getLocationOnScreen(xy);xy[0]+=rect.centerX();xy[1]+=rect.centerY();});
        long down=SystemClock.uptimeMillis();MotionEvent press=MotionEvent.obtain(down,down,MotionEvent.ACTION_DOWN,xy[0],xy[1],0),release=MotionEvent.obtain(down,down+50,MotionEvent.ACTION_UP,xy[0],xy[1],0);
        try {press.setSource(InputDevice.SOURCE_TOUCHSCREEN);release.setSource(InputDevice.SOURCE_TOUCHSCREEN);check(runner.getUiAutomation().injectInputEvent(press,true) && runner.getUiAutomation().injectInputEvent(release,true),"cold-start pointer events are accepted");}finally {press.recycle();release.recycle();}
        SystemClock.sleep(android.view.ViewConfiguration.getPressedStateDuration()+50);runner.waitForIdleSync();
    }
    private void check(boolean value,String message) {if(!value)throw new AssertionError(message);checks++;}
    private static Object get(Object owner,String name) {try {Field field=owner.getClass().getDeclaredField(name);field.setAccessible(true);return field.get(owner);}catch(Exception error){throw new AssertionError(error);}}
    private void main(Runnable action) {Throwable[] error={null};runner.runOnMainSync(() -> {try{action.run();}catch(Throwable failure){error[0]=failure;}});if(error[0]!=null)throw new AssertionError(error[0]);}
}
