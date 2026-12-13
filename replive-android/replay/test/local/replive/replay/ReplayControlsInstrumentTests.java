package local.replive.replay;

import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 使用真实存档和可见控件验证模式切换、快进与重置。 */
final class ReplayControlsInstrumentTests {
    private final Instrumentation runner;
    private ReplayActivity activity;
    private int checks;
    ReplayControlsInstrumentTests(Instrumentation runner) { this.runner=runner; }

    String run() throws Exception {
        SharedPreferences prefs=runner.getTargetContext().getSharedPreferences("offline_replay",0);
        SharedPreferences reads=runner.getTargetContext().getSharedPreferences("offline_replay.read",0);
        Map<String,?> saved=new HashMap<>(prefs.getAll()), savedReads=new HashMap<>(reads.getAll());
        ReplayRoomTestState roomStates=new ReplayRoomTestState(runner.getTargetContext());
        Instrumentation.ActivityMonitor monitor=runner.addMonitor(ReplayMenuActivity.class.getName(),null,false);
        ReplayMenuActivity menu=null;
        try (ReplayData data=new ReplayData(runner.getTargetContext())) {
            check(android.os.Build.VERSION.SDK_INT>=29,"visible control inspection requires API29 or later");
            check(data.duration>=2,"control test requires an imported archive spanning two days");
            int day=Math.min(2,data.duration-2);
            prefs.edit().putLong("anchor_day",ReplayClock.japanDay(System.currentTimeMillis())).putLong("offset_days",2L*data.duration+day)
                    .putBoolean("loop",true).putLong("timeline_revision",prefs.getLong("timeline_revision",0)+1)
                    .remove("notice_day").remove("notice_second").remove("notice_cycle").commit();
            reads.edit().clear().commit();
            ReplayState rootState=new ReplayState(runner.getTargetContext());
            for(ReplayData.Room candidate:data.rooms()) {
                rootState.forRoom(data,candidate.id).setLoop(true);
                runner.getTargetContext().getSharedPreferences(ReplayState.roomPreferences("offline_replay",candidate.id),0).edit()
                        .putLong("anchor_day",ReplayClock.japanDay(System.currentTimeMillis())).putLong("offset_days",2L*candidate.duration+day).commit();
            }
            start();
            ReplayClock.Frame before=rootState.frame(data.duration);
            check(before.day==day && before.cycle==2,"real archive is positioned in the third pass");
            ReplayData.Room room=null;
            for(ReplayData.Room candidate:data.rooms()) if(!data.messages(candidate.id,before,null,1).isEmpty()) { room=candidate;break; }
            check(room!=null,"real archive has a due room at the selected playback position");
            final ReplayData.Room selected=room;
            final int duration=room.duration;ReplayState state=rootState.forRoom(data,room.id);
            text(room.name);awaitDay(day+1);
            tap((View)get(activity,"menuButton"));
            menu=(ReplayMenuActivity)runner.waitForMonitorWithTimeout(monitor,10000);
            check(menu!=null,"chat menu opens from the actual header button");
            ReplayReadState.Cursor read=state.readCursor(room.id,before);
            text("重放设置");text("结束后自动循环");
            ReplayClock.Frame stopped=state.frame(duration);
            check(!state.loop() && !stopped.finished && stopped.day==day,"chat settings disable loop without jumping to the end");
            ReplayReadState.Cursor after=state.readCursor(room.id,stopped);
            check(read==null?after==null:after!=null && read.id==after.id,"mode toggle preserves the room reading position");
            text("关闭");text("戻る");awaitDay(day+1);
            tap((View)get(activity,"backButton"));
            home("所有房间自动循环");
            check(state.loop() && state.frame(duration).day==day,"home batch menu enables looping without changing this room's day");
            home("所有房间快进一天");
            check(state.frame(duration).day==day+1,"actual batch fast-forward advances this room exactly one day");
            for(ReplayData.Room candidate:data.rooms())check(rootState.roomFrame(data,candidate.id).day==day+1,"batch advance applies to each person's own timeline");
            text(selected.name);awaitDay(day+2);assertCutoff(state.frame(duration));
            finish();start();
            check(state.loop() && state.frame(duration).day==day+1,"playback mode and day survive Activity replacement");
            text(selected.name);awaitDay(day+2);assertCutoff(state.frame(duration));
            tap((View)get(activity,"backButton"));
            long revision=state.revision();home("所有房间回到 day1");text("取消");
            check(state.frame(duration).day==day+1 && state.revision()==revision,"reset cancellation preserves the current timeline");
            home("所有房间回到 day1");text("重新开始");
            check(state.frame(duration).day==0 && state.frame(duration).cycle==0,"reset confirmation restarts day1 and the first pass");
            for(ReplayData.Room candidate:data.rooms())check(rootState.roomFrame(data,candidate.id).day==0,"batch reset independently returns every person to Day1");
            text(selected.name);awaitDay(1);assertCutoff(state.frame(duration));
            return "Replay controls: "+checks+" checks passed; real archive duration="+data.duration+"; actual popup/dialog/header taps; Activity replacement; preferences restored";
        } catch(Exception | AssertionError error) {
            try { screenshot(); }catch(Exception capture) { error.addSuppressed(capture); }throw error;
        } finally {
            try {
                if(menu!=null && !menu.isDestroyed()) { ReplayMenuActivity last=menu;main(last::finish); }
                runner.removeMonitor(monitor);finish();
            } finally {
                ReplayOriginalMessageComparison.restore(prefs,saved);ReplayOriginalMessageComparison.restore(reads,savedReads);roomStates.close();
                if(!saved.equals(prefs.getAll()) || !savedReads.equals(reads.getAll())) throw new AssertionError("Controls test changed replay preferences");
                ReplayAlarm.reschedule(runner.getTargetContext());
            }
        }
    }
    private void start() throws Exception {
        activity=(ReplayActivity)runner.startActivitySync(new Intent(runner.getTargetContext(),ReplayActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        long deadline=SystemClock.uptimeMillis()+20000;
        while(SystemClock.uptimeMillis()<deadline) {
            boolean[] ready={false};main(() -> ready[0]=get(activity,"data")!=null && !(Boolean)get(activity,"importing"));
            if(ready[0]) { runner.waitForIdleSync();return; }Thread.sleep(50);
        }
        throw new AssertionError("Imported archive did not become ready");
    }
    private void finish() { if(activity!=null) { ReplayActivity old=activity;main(old::finish);runner.waitForIdleSync();activity=null; } }
    private void home(String label) throws Exception {
        tap((View)get(activity,"menuButton"));text(label);
        if(label.endsWith("回到 day1")) return;
        long deadline=SystemClock.uptimeMillis()+5000;
        while(SystemClock.uptimeMillis()<deadline) {
            boolean[] focused={false};main(() -> focused[0]=activity.getWindow().getDecorView().hasWindowFocus());
            if(focused[0]) return;Thread.sleep(25);
        }
        throw new AssertionError("Home popup did not return focus after "+label);
    }
    private void awaitDay(int day) throws Exception {
        long deadline=SystemClock.uptimeMillis()+10000;
        while(SystemClock.uptimeMillis()<deadline) {
            boolean[] ready={false};main(() -> ready[0]=(Boolean)get(activity,"inChat") && ("Day "+day).contentEquals(((TextView)get(activity,"dayPill")).getText()));
            if(ready[0]) { checks++;return; }Thread.sleep(50);
        }
        throw new AssertionError("Chat did not display Day "+day);
    }
    private void assertCutoff(ReplayClock.Frame frame) {
        main(() -> { for(ReplayData.Message message:(List<ReplayData.Message>)get(activity,"visible")) check(frame.includes(message.day,message.second),"chat never reveals a future message after a control action"); });
        checks++;
    }
    private void text(String label) throws Exception {
        long deadline=SystemClock.uptimeMillis()+10000;
        while(SystemClock.uptimeMillis()<deadline) {
            View[] target={null};main(() -> {
                for(View root:android.view.inspector.WindowInspector.getGlobalWindowViews()) if(root.isAttachedToWindow() && root.hasWindowFocus()) { View found=find(root,label);if(found!=null)target[0]=found; }
            });
            if(target[0]!=null) { tap(target[0]);return; }
            Thread.sleep(50);
        }
        throw new AssertionError("Visible control not found: "+label);
    }
    private void screenshot() throws Exception {
        android.graphics.Bitmap screen=runner.getUiAutomation().takeScreenshot();
        if(screen!=null) try(java.io.FileOutputStream output=new java.io.FileOutputStream(new java.io.File(runner.getTargetContext().getCacheDir(),"controls-failure.png"))) { screen.compress(android.graphics.Bitmap.CompressFormat.PNG,100,output); }finally { screen.recycle(); }
    }
    private static View find(View view,String label) {
        Rect visible=new Rect();
        if(!view.isShown() || !view.isLaidOut() || view.getWidth()==0 || view.getHeight()==0 || !view.getLocalVisibleRect(visible) || visible.isEmpty()) return null;
        if(view instanceof TextView && label.contentEquals(((TextView)view).getText()) || label.contentEquals(view.getContentDescription()==null?"":view.getContentDescription())) return view;
        if(view instanceof ViewGroup) for(int n=0;n<((ViewGroup)view).getChildCount();n++) { View found=find(((ViewGroup)view).getChildAt(n),label);if(found!=null)return found; }
        return null;
    }
    private void tap(View view) throws Exception {
        runner.waitForIdleSync();runner.getUiAutomation().waitForIdle(100,3000);
        Rect previous=null,current=new Rect();int stable=0;long deadline=SystemClock.uptimeMillis()+3000;
        while(SystemClock.uptimeMillis()<deadline) {
            main(() -> {
                if(!view.isShown() || !view.isEnabled() || !view.isLaidOut() || !view.hasWindowFocus() || !view.getLocalVisibleRect(current) || current.isEmpty())throw new AssertionError("Control is not actionable");
                int[] screen=new int[2];view.getLocationOnScreen(screen);current.offset(screen[0],screen[1]);
            });
            stable=current.equals(previous)?stable+1:0;
            if(stable>=2) {tap(current.centerX(),current.centerY());return;}
            previous=new Rect(current);Thread.sleep(40);runner.waitForIdleSync();
        }
        throw new AssertionError("Control screen bounds did not settle");
    }
    private void tap(int x,int y) {
        long now=SystemClock.uptimeMillis();MotionEvent down=MotionEvent.obtain(now,now,MotionEvent.ACTION_DOWN,x,y,0),up=MotionEvent.obtain(now,now+50,MotionEvent.ACTION_UP,x,y,0);
        down.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);up.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
        try { if(!runner.getUiAutomation().injectInputEvent(down,true) || !runner.getUiAutomation().injectInputEvent(up,true)) throw new AssertionError("Control pointer injection failed"); } finally { down.recycle();up.recycle(); }
        SystemClock.sleep(android.view.ViewConfiguration.getPressedStateDuration()+50);runner.waitForIdleSync();
    }
    private static Object get(Object owner,String name) { try { Field field=owner.getClass().getDeclaredField(name);field.setAccessible(true);return field.get(owner); }catch(Exception error) { throw new AssertionError(error); } }
    private void main(Runnable action) {
        Throwable[] failure={null};runner.runOnMainSync(() -> { try { action.run(); }catch(Throwable error) { failure[0]=error; } });
        if(failure[0]!=null) throw new AssertionError(failure[0]);
    }
    private void check(boolean condition,String message) { if(!condition) throw new AssertionError(message);checks++; }
}
