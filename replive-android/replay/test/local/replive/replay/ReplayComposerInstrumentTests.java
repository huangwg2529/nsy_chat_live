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
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.ListView;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;

/** 原完整空输入区与真实房间底部对照，保留所有图标和文字边缘。 */
final class ReplayComposerInstrumentTests {
    private final Instrumentation runner;
    private ReplayActivity activity;
    private ReplayOriginalReferenceActivity original;
    private int checks;
    ReplayComposerInstrumentTests(Instrumentation runner){this.runner=runner;}
    String run() throws Exception {
        SharedPreferences prefs=runner.getTargetContext().getSharedPreferences("offline_replay",0),reads=runner.getTargetContext().getSharedPreferences("offline_replay.read",0);
        Map<String,?> saved=new HashMap<>(prefs.getAll()),savedReads=new HashMap<>(reads.getAll());
        ReplayRoomTestState rooms=new ReplayRoomTestState(runner.getTargetContext());Bitmap expected=null,actual=null;
        try {
            runner.getUiAutomation();original=(ReplayOriginalReferenceActivity)runner.startActivitySync(new Intent(runner.getTargetContext(),ReplayOriginalReferenceActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("composer_reference",true));
            await(() -> {if(original.failure!=null)throw new AssertionError("Original composer failed",original.failure);return original.compositions>0 && original.compose.getHeight()>0;},20000,"original composer is mounted");
            runner.waitForIdleSync();Thread.sleep(650);Rect[] reference={null};main(() -> {reference[0]=bounds(original.compose);try{check(original.semantics().contains("メッセージを入力..."),"original placeholder is present");}catch(Exception error){throw new AssertionError(error);}});
            expected=runner.getUiAutomation().takeScreenshot();save(expected,"original-composer.png");main(original::finish);runner.waitForIdleSync();
            activity=(ReplayActivity)runner.startActivitySync(new Intent(runner.getTargetContext(),ReplayActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            await(() -> get(activity,"data")!=null && !(Boolean)get(activity,"importing") && (Boolean)get(activity,"resumed"),20000,"actual real archive is ready");
            await(() -> ((ListView)get(activity,"roomList")).getChildCount()>0,5000,"actual room is visible");Rect[] touch={null};main(() -> touch[0]=bounds(((ListView)get(activity,"roomList")).getChildAt(0)));tap(touch[0]);await(() -> (Boolean)get(activity,"inChat"),5000,"actual room touch enters chat");
            runner.waitForIdleSync();Thread.sleep(650);Rect[] nativeBounds={null};main(() -> {ViewGroup panel=(ViewGroup)get(activity,"chatPanel"),composer=(ViewGroup)panel.getChildAt(panel.getChildCount()-1);nativeBounds[0]=bounds(composer);TextView field=(TextView)composer.getChildAt(1);check("メッセージを入力...".contentEquals(field.getText()),"actual placeholder matches the original text");check(!field.isFocusable() && !field.onCheckIsTextEditor(),"offline composer cannot create a reply or keyboard draft");});
            actual=runner.getUiAutomation().takeScreenshot();save(actual,"native-composer.png");
            check(reference[0].width()==nativeBounds[0].width() && reference[0].height()==nativeBounds[0].height(),"composer dimensions differ: original="+reference[0]+"; native="+nativeBounds[0]);
            int different=0;Rect delta=new Rect();for(int y=0;y<reference[0].height();y++)for(int x=0;x<reference[0].width();x++)if(expected.getPixel(reference[0].left+x,reference[0].top+y)!=actual.getPixel(nativeBounds[0].left+x,nativeBounds[0].top+y)){different++;delta.union(x,y,x+1,y+1);}
            check(different==0,"complete composer differs: pixels="+different+"; bounds="+delta);
            Rect[] placeholder={null};main(() -> {ViewGroup panel=(ViewGroup)get(activity,"chatPanel"),composer=(ViewGroup)panel.getChildAt(panel.getChildCount()-1);placeholder[0]=bounds(composer.getChildAt(1));Rect messages=bounds((View)get(activity,"list"));int inset=Math.round(8*activity.getResources().getDisplayMetrics().density);check(messages.left==inset && messages.right==activity.getResources().getDisplayMetrics().widthPixels-inset,"full-width composer preserves the actual message-list horizontal bounds");});
            tap(placeholder[0]);runner.waitForIdleSync();Thread.sleep(250);
            main(() -> {check((Boolean)get(activity,"inChat") && activity.hasWindowFocus(),"actual placeholder touch keeps the same conversation focused");check(!activity.getWindow().getDecorView().getRootWindowInsets().isVisible(android.view.WindowInsets.Type.ime()),"actual placeholder touch does not open the keyboard");});
            return "Replay composer: "+checks+" checks passed; full pixels="+reference[0].width()*reference[0].height()+"; different pixels=0; original yo.g.d; actual room touch; preferences restored";
        } finally {
            try{if(original!=null)main(original::finish);if(activity!=null)main(activity::finish);runner.waitForIdleSync();}
            finally{if(expected!=null)expected.recycle();if(actual!=null)actual.recycle();ReplayOriginalMessageComparison.restore(prefs,saved);ReplayOriginalMessageComparison.restore(reads,savedReads);rooms.close();if(!saved.equals(prefs.getAll()) || !savedReads.equals(reads.getAll()))throw new AssertionError("Composer comparison changed preferences");ReplayAlarm.reschedule(runner.getTargetContext());}
        }
    }
    private void tap(Rect rect){long down=SystemClock.uptimeMillis();for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}){MotionEvent event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,rect.centerX(),rect.centerY(),0);try{event.setSource(InputDevice.SOURCE_TOUCHSCREEN);if(!runner.getUiAutomation().injectInputEvent(event,true))throw new AssertionError("Composer room touch failed");}finally{event.recycle();}SystemClock.sleep(80);}}
    private static Rect bounds(View view){int[] xy=new int[2];view.getLocationOnScreen(xy);return new Rect(xy[0],xy[1],xy[0]+view.getWidth(),xy[1]+view.getHeight());}
    private interface Ready{boolean get();}
    private void await(Ready ready,long timeout,String message) throws Exception {long end=SystemClock.uptimeMillis()+timeout;while(SystemClock.uptimeMillis()<end){boolean[] value={false};main(() -> value[0]=ready.get());if(value[0]){checks++;return;}Thread.sleep(25);}throw new AssertionError(message);}
    private void main(Runnable action){Throwable[] error={null};runner.runOnMainSync(() -> {try{action.run();}catch(Throwable failure){error[0]=failure;}});if(error[0]!=null)throw new AssertionError(error[0]);}
    private void check(boolean value,String message){if(!value)throw new AssertionError(message);checks++;}
    private static Object get(Object owner,String name){try{Field field=owner.getClass().getDeclaredField(name);field.setAccessible(true);return field.get(owner);}catch(Exception error){throw new AssertionError(error);}}
    private void save(Bitmap bitmap,String name) throws Exception {if(bitmap==null)throw new AssertionError("Composer screenshot unavailable");try(FileOutputStream output=new FileOutputStream(new File(runner.getTargetContext().getCacheDir(),name))){if(!bitmap.compress(Bitmap.CompressFormat.PNG,100,output))throw new AssertionError("Cannot save composer screenshot");}}
}
