package local.replive.replay;

import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.View;
import android.widget.ListView;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;

/** 原空列表GPU参考与实际空视图组件对照，不改写消息或重放日期。 */
final class ReplayEmptyChatInstrumentTests {
    private final Instrumentation runner;
    private int checks;
    ReplayEmptyChatInstrumentTests(Instrumentation runner){this.runner=runner;}
    String run() throws Exception {
        SharedPreferences prefs=runner.getTargetContext().getSharedPreferences("offline_replay",0),reads=runner.getTargetContext().getSharedPreferences("offline_replay.read",0);
        Map<String,?> saved=new HashMap<>(prefs.getAll()),savedReads=new HashMap<>(reads.getAll());
        ReplayRoomTestState roomStates=new ReplayRoomTestState(runner.getTargetContext());
        ReplayOriginalReferenceActivity original=null;ReplayActivity nativeApp=null;Bitmap capture=null,actual=null;
        try {
            runner.getUiAutomation();
            original=(ReplayOriginalReferenceActivity)runner.startActivitySync(new Intent(runner.getTargetContext(),ReplayOriginalReferenceActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("empty_chat_reference",true));
            ReplayOriginalReferenceActivity host=original;long deadline=android.os.SystemClock.uptimeMillis()+20000;
            while(android.os.SystemClock.uptimeMillis()<deadline) {
                if(host.failure!=null)throw new AssertionError("Original empty chat composition failed",host.failure);
                if(host.compositions>0 && host.compose.getWidth()>0 && host.compose.getHeight()>0)break;
                Thread.sleep(50);
            }
            check(host.compositions>0 && host.compose.getWidth()>0 && host.compose.getHeight()>0,"original empty list was composed");
            runner.waitForIdleSync();Thread.sleep(800);
            int[] bounds=new int[4];String[] semantics={null};
            main(() -> {int[] xy=new int[2];host.compose.getLocationOnScreen(xy);bounds[0]=xy[0];bounds[1]=xy[1];bounds[2]=host.compose.getWidth();bounds[3]=host.compose.getHeight();try{semantics[0]=host.semantics();}catch(Exception error){throw new AssertionError(error);}});
            check(semantics[0].trim().isEmpty(),"original empty list contains no text semantics");
            capture=runner.getUiAutomation().takeScreenshot();check(capture!=null,"original GPU screenshot exists");save(capture,"original-empty-chat.png");
            int width=bounds[2],height=bounds[3];
            check(bounds[0]>=0 && bounds[1]>=0 && bounds[0]+width<=capture.getWidth() && bounds[1]+height<=capture.getHeight(),"original body is entirely visible");
            for(int y=0;y<height;y++)for(int x=0;x<width;x++)if(capture.getPixel(bounds[0]+x,bounds[1]+y)!=0xfff0f0f0)throw new AssertionError("Original empty body draws non-background pixels");
            checks++;
            main(host::finish);runner.waitForIdleSync();
            nativeApp=(ReplayActivity)runner.startActivitySync(new Intent(runner.getTargetContext(),ReplayActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            ReplayActivity app=nativeApp;deadline=android.os.SystemClock.uptimeMillis()+20000;
            while((get(app,"data")==null || (Boolean)get(app,"importing")) && android.os.SystemClock.uptimeMillis()<deadline)Thread.sleep(50);
            check(get(app,"data")!=null && !(Boolean)get(app,"importing"),"native real archive became ready");
            actual=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);Bitmap result=actual;result.eraseColor(0xfff0f0f0);
            main(() -> {
                TextView empty=(TextView)get(app,"empty");ListView list=(ListView)get(app,"list");
                check(empty.getText().length()==0,"native empty view contains no added text");
                check(list.getEmptyView()==empty,"actual message list uses this empty view");
                check(!list.isVerticalScrollBarEnabled() && !list.isHorizontalScrollBarEnabled(),"chat has no extra native scrollbars");
                empty.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY));empty.layout(0,0,width,height);empty.draw(new Canvas(result));
            });
            save(actual,"native-empty-chat-component.png");
            for(int y=0;y<height;y++)for(int x=0;x<width;x++)if(capture.getPixel(bounds[0]+x,bounds[1]+y)!=actual.getPixel(x,y))throw new AssertionError("Native empty component differs from original empty body");
            checks++;
            return "Replay empty chat: "+checks+" checks passed; original GPU body vs native empty-view component; pixels="+width*height+"; different pixels=0; preferences restored";
        } finally {
            try {if(original!=null){ReplayOriginalReferenceActivity app=original;main(app::finish);}if(nativeApp!=null){ReplayActivity app=nativeApp;main(app::finish);}runner.waitForIdleSync();}
            finally {if(capture!=null)capture.recycle();if(actual!=null)actual.recycle();ReplayOriginalMessageComparison.restore(prefs,saved);ReplayOriginalMessageComparison.restore(reads,savedReads);roomStates.close();ReplayAlarm.reschedule(runner.getTargetContext());}
        }
    }
    private void check(boolean value,String message){if(!value)throw new AssertionError(message);checks++;}
    private void main(Runnable action){Throwable[] error={null};runner.runOnMainSync(() -> {try{action.run();}catch(Throwable failure){error[0]=failure;}});if(error[0]!=null)throw new AssertionError(error[0]);}
    private static Object get(Object owner,String name){try{Field field=owner.getClass().getDeclaredField(name);field.setAccessible(true);return field.get(owner);}catch(Exception error){throw new AssertionError(error);}}
    private void save(Bitmap bitmap,String name) throws Exception {try(FileOutputStream out=new FileOutputStream(new File(runner.getTargetContext().getCacheDir(),name))){if(!bitmap.compress(Bitmap.CompressFormat.PNG,100,out))throw new AssertionError("Cannot save empty chat component");}}
}
