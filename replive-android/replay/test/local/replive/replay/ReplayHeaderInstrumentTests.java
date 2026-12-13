package local.replive.replay;

import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ListView;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;

/** 原完整标题栏与实际触摸进入的聊天标题栏比较，不裁除图标或文字边缘。 */
final class ReplayHeaderInstrumentTests {
    private final Instrumentation runner;
    private int checks;
    private ReplayActivity activity;
    private ReplayOriginalReferenceActivity original;
    ReplayHeaderInstrumentTests(Instrumentation runner){this.runner=runner;}
    String run(int rank,boolean notifications,boolean systemDisabled) throws Exception {
        SharedPreferences prefs=runner.getTargetContext().getSharedPreferences("offline_replay",0),reads=runner.getTargetContext().getSharedPreferences("offline_replay.read",0);
        Map<String,?> saved=new HashMap<>(prefs.getAll()),savedReads=new HashMap<>(reads.getAll());
        ReplayRoomTestState roomStates=new ReplayRoomTestState(runner.getTargetContext());Bitmap expected=null,actual=null;
        boolean savedNotifications=systemNotificationsEnabled();
        try {
            runner.getUiAutomation();
            if(systemDisabled && savedNotifications)throw new IllegalStateException("Disable actual system notifications for the debug app before running this comparison");
            if(!systemDisabled && notifications && !savedNotifications)throw new IllegalStateException("Notification-on comparison requires actual host system notification permission");
            original=(ReplayOriginalReferenceActivity)runner.startActivitySync(new Intent(runner.getTargetContext(),ReplayOriginalReferenceActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("header_reference",true).putExtra("header_rank",rank).putExtra("header_notifications",notifications));
            await(() -> {if(original.failure!=null)throw new AssertionError("Original header failed",original.failure);return original.compositions>0 && original.compose.getWidth()>0;},20000,"original header is mounted");
            if(systemDisabled)check(!systemNotificationsEnabled(),"actual Android notification permission is disabled");
            runner.waitForIdleSync();Thread.sleep(600);Rect[] originalBounds={null};
            main(() -> {originalBounds[0]=bounds(original.compose);try{check(original.semantics().contains(original.header.room.name),"original header uses the actual room name");}catch(Exception error){throw new AssertionError(error);}});
            check(originalBounds[0].height()==Math.round(44*original.getResources().getDisplayMetrics().density),"original header is exactly 44dp high");
            String suffix=rank+"-"+notifications+"-"+systemDisabled+".png";
            expected=runner.getUiAutomation().takeScreenshot();save(expected,"original-header-"+suffix);
            String roomId=original.header.room.id;new ReplayState(runner.getTargetContext()).notifications(roomId,notifications);
            main(original::finish);runner.waitForIdleSync();
            activity=(ReplayActivity)runner.startActivitySync(new Intent(runner.getTargetContext(),ReplayActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            await(() -> get(activity,"data")!=null && !(Boolean)get(activity,"importing") && (Boolean)get(activity,"resumed"),20000,"actual archive is ready");
            final int[] index={-1};main(() -> {ListView list=(ListView)get(activity,"roomList");for(int n=0;n<list.getCount();n++)if(roomId.equals(((ReplayData.Room)list.getAdapter().getItem(n)).id))index[0]=n;check(index[0]>=0,"reference room exists in the actual list");list.setSelection(index[0]);});
            await(() -> roomRow(index[0])!=null && roomRow(index[0]).isLaidOut(),5000,"actual room row is ready");
            Rect[] touch={null};main(() -> touch[0]=bounds(roomRow(index[0])));tap(touch[0]);
            await(() -> (Boolean)get(activity,"inChat") && roomId.equals(((ReplayData.Room)get(activity,"room")).id),5000,"actual room touch enters the reference conversation");
            runner.waitForIdleSync();Thread.sleep(600);Rect[] nativeBounds={null};main(() -> nativeBounds[0]=bounds((View)((View)get(activity,"title")).getParent()));
            check(originalBounds[0].width()==nativeBounds[0].width() && originalBounds[0].height()==nativeBounds[0].height(),"original and actual header dimensions match");
            actual=runner.getUiAutomation().takeScreenshot();save(actual,"native-header-"+suffix);
            int different=0;Rect delta=new Rect();
            for(int y=0;y<originalBounds[0].height();y++)for(int x=0;x<originalBounds[0].width();x++)if(expected.getPixel(originalBounds[0].left+x,originalBounds[0].top+y)!=actual.getPixel(nativeBounds[0].left+x,nativeBounds[0].top+y)){different++;delta.union(x,y,x+1,y+1);}
            check(different==0,"complete original/actual header differs: pixels="+different+"; bounds="+delta);
            return "Replay header: "+checks+" checks passed; room rank="+rank+"; notifications="+notifications+"; system disabled="+systemDisabled+"; full header pixels="+originalBounds[0].width()*originalBounds[0].height()+"; different pixels=0; original 4.8.1 sv.p.f; actual room touch; preferences restored; system permission unchanged";
        } finally {
            try{if(original!=null)main(original::finish);if(activity!=null)main(activity::finish);runner.waitForIdleSync();}
            finally{if(expected!=null)expected.recycle();if(actual!=null)actual.recycle();ReplayOriginalMessageComparison.restore(prefs,saved);ReplayOriginalMessageComparison.restore(reads,savedReads);roomStates.close();if(!saved.equals(prefs.getAll()) || !savedReads.equals(reads.getAll()) || systemNotificationsEnabled()!=savedNotifications)throw new AssertionError("Header comparison changed preferences or permission");ReplayAlarm.reschedule(runner.getTargetContext());}
        }
    }
    private boolean systemNotificationsEnabled(){return ((android.app.NotificationManager)runner.getTargetContext().getSystemService(android.content.Context.NOTIFICATION_SERVICE)).areNotificationsEnabled();}
    private View roomRow(int index){ListView list=(ListView)get(activity,"roomList");return list.getChildAt(index-list.getFirstVisiblePosition());}
    private void tap(Rect rect){long down=SystemClock.uptimeMillis();for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}){MotionEvent event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,rect.centerX(),rect.centerY(),0);try{event.setSource(InputDevice.SOURCE_TOUCHSCREEN);if(!runner.getUiAutomation().injectInputEvent(event,true))throw new AssertionError("Header room touch failed");}finally{event.recycle();}SystemClock.sleep(80);}}
    private static Rect bounds(View view){int[] xy=new int[2];view.getLocationOnScreen(xy);return new Rect(xy[0],xy[1],xy[0]+view.getWidth(),xy[1]+view.getHeight());}
    private interface Ready{boolean get();}
    private void await(Ready ready,long timeout,String message) throws Exception{long end=SystemClock.uptimeMillis()+timeout;while(SystemClock.uptimeMillis()<end){boolean[] value={false};main(() -> value[0]=ready.get());if(value[0]){checks++;return;}Thread.sleep(25);}throw new AssertionError(message);}
    private void main(Runnable action){Throwable[] error={null};runner.runOnMainSync(() -> {try{action.run();}catch(Throwable failure){error[0]=failure;}});if(error[0]!=null)throw new AssertionError(error[0]);}
    private void check(boolean value,String message){if(!value)throw new AssertionError(message);checks++;}
    private static Object get(Object owner,String name){try{Field field=owner.getClass().getDeclaredField(name);field.setAccessible(true);return field.get(owner);}catch(Exception error){throw new AssertionError(error);}}
    private void save(Bitmap bitmap,String name) throws Exception {if(bitmap==null)throw new AssertionError("Header screenshot is unavailable");try(FileOutputStream output=new FileOutputStream(new File(runner.getTargetContext().getCacheDir(),name))){if(!bitmap.compress(Bitmap.CompressFormat.PNG,100,output))throw new AssertionError("Cannot save header screenshot");}}
}
