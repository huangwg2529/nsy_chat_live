package local.replive.replay;

import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ListView;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 原完整短列表与实际聊天视口对照；偏好临时调整后恢复。 */
final class ReplayViewportInstrumentTests {
    private final Instrumentation runner;
    private int checks;
    private ReplayActivity activity;
    ReplayViewportInstrumentTests(Instrumentation runner){this.runner=runner;}
    String run(android.os.Bundle options) throws Exception {
        SharedPreferences prefs=preferences("offline_replay"),reads=preferences("offline_replay.read"),source=preferences("offline_source");
        Map<String,?> saved=new HashMap<>(prefs.getAll()),savedReads=new HashMap<>(reads.getAll()),savedSource=new HashMap<>(source.getAll());
        ReplayRoomTestState roomStates=new ReplayRoomTestState(runner.getTargetContext());ReplayOriginalReferenceActivity original=null;Bitmap expected=null,actual=null;
        try(ReplayData data=new ReplayData(runner.getTargetContext())) {
            if("true".equals(options.getString("viewport_rules"))) {
                runner.getUiAutomation();original=(ReplayOriginalReferenceActivity)runner.startActivitySync(new Intent(runner.getTargetContext(),ReplayOriginalReferenceActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("empty_chat_reference",true));
                ReplayOriginalReferenceActivity host=original;await(() -> {if(host.failure!=null)throw new AssertionError("Original reference failed",host.failure);return host.compositions>0 && host.compose.getWidth()>0;},20000,"original reference is mounted");
                predicateTests(host.compose.getContext().getClassLoader());
                return "Replay viewport rules: "+checks+" checks passed; actual original predicate and accumulator at six densities; preferences restored";
            }
            if("true".equals(options.getString("viewport_controls"))) {
                runner.getUiAutomation();start();verifyButtons(data);
                return "Replay viewport controls: "+checks+" checks passed; actual long room, strict 86dp boundary, history drag, return taps and empty-adapter binding; preferences restored";
            }
            runner.getUiAutomation();start();openRoom(data.rooms().get(0).id);
            int height=((View)list().getParent()).getHeight();check(height>0,"actual chat viewport has a stable height");finish();
            original=(ReplayOriginalReferenceActivity)runner.startActivitySync(new Intent(runner.getTargetContext(),ReplayOriginalReferenceActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra("short_chat_reference",true).putExtra("short_rank",Integer.parseInt(options.getString("short_rank","0"))).putExtra("viewport_height",height));
            ReplayOriginalReferenceActivity host=original;long deadline=SystemClock.uptimeMillis()+20000;
            while(SystemClock.uptimeMillis()<deadline) {
                if(host.failure!=null)throw new AssertionError("Original short chat failed",host.failure);
                if(host.compositions>0 && host.compose.getHeight()==height)break;
                Thread.sleep(40);
            }
            check(host.failure==null && host.compositions>0 && host.compose.getHeight()==height,"original list has the actual chat height");
            runner.waitForIdleSync();Thread.sleep(1300);
            ReplayOriginalShortChatReference reference=host.shortChat;predicateTests(host.compose.getContext().getClassLoader());
            Rect[] body={null};int[] origin=new int[2];
            main(() -> {try {body[0]=host.textBounds(reference.messages.get(0).content);host.compose.getLocationOnScreen(origin);}catch(Exception error){throw new AssertionError(error);}});
            check(body[0]!=null && !body[0].isEmpty(),"original latest message exposes its real text bounds");
            expected=runner.getUiAutomation().takeScreenshot();save(expected,"original-short-chat.png");
            main(host::finish);runner.waitForIdleSync();
            ReplayState own=new ReplayState(runner.getTargetContext()).forRoom(data,reference.room.id);own.seek(data,0);
            own.markRead(reference.room.id,reference.messages.get(0),own.frame(reference.room.duration));
            start();openRoom(reference.room.id);await(() -> ((List<?>)get(activity,"visible")).size()==reference.messages.size(),5000,"native has the exact real owner-message prefix");
            runner.waitForIdleSync();Thread.sleep(1200);
            actual=runner.getUiAutomation().takeScreenshot();save(actual,"native-short-chat.png");Rect[] nativeBody={null};
            main(() -> {TextView text=text(list(),reference.messages.get(0).content);if(text==null)throw new AssertionError("Actual latest text is missing");int[] xy=new int[2],viewport=new int[2];text.getLocationOnScreen(xy);((View)list().getParent()).getLocationOnScreen(viewport);nativeBody[0]=new Rect(xy[0],xy[1]-viewport[1],xy[0]+text.getWidth(),xy[1]-viewport[1]+text.getHeight());});
            check(body[0].equals(nativeBody[0]),"original/native latest text bounds differ: original="+body[0]+"; native="+nativeBody[0]+"; viewport="+height);
            check(((View)get(activity,"toLatest")).getVisibility()==View.GONE,"latest short conversation hides the return button");
            int[] rowBounds=new int[4];main(() -> {ViewGroup wrapper=(ViewGroup)list().getChildAt(list().getChildCount()-1);View row=wrapper.getChildAt(wrapper.getChildCount()-1);int[] xy=new int[2],viewport=new int[2];row.getLocationOnScreen(xy);((View)list().getParent()).getLocationOnScreen(viewport);rowBounds[0]=xy[0];rowBounds[1]=xy[1];rowBounds[2]=row.getWidth();rowBounds[3]=row.getHeight();rowBounds[1]-=viewport[1];});
            int[] viewport=new int[2];main(() -> ((View)list().getParent()).getLocationOnScreen(viewport));int different=0;
            for(int y=0;y<rowBounds[3];y++)for(int x=0;x<rowBounds[2];x++)if(expected.getPixel(origin[0]+rowBounds[0]+x,origin[1]+rowBounds[1]+y)!=actual.getPixel(rowBounds[0]+x,viewport[1]+rowBounds[1]+y))different++;
            check(different==0,"actual latest message row differs from the original full list: pixels="+different);
            verifyButtons(data);
            return "Replay viewport: "+checks+" checks passed; real short room messages="+reference.messages.size()+"; latest text bounds="+body[0]+"; viewport="+height+"; message row pixels="+rowBounds[2]*rowBounds[3]+"; different pixels=0; original predicate and accumulator; preferences restored";
        } finally {
            try{if(original!=null){ReplayOriginalReferenceActivity host=original;main(host::finish);}finish();}
            finally{if(expected!=null)expected.recycle();if(actual!=null)actual.recycle();ReplayOriginalMessageComparison.restore(prefs,saved);ReplayOriginalMessageComparison.restore(reads,savedReads);roomStates.close();if(!saved.equals(prefs.getAll()) || !savedReads.equals(reads.getAll()) || !savedSource.equals(source.getAll()))throw new AssertionError("Viewport test changed active preferences");ReplayAlarm.reschedule(runner.getTargetContext());}
        }
    }
    private void verifyButtons(ReplayData data) throws Exception {
        ReplayData.Room longRoom=null;ReplayData.Message latest=null;int chosenDay=-1,now=(int)(Math.floorMod(System.currentTimeMillis()+ReplayClock.JST_MS,ReplayClock.DAY_MS)/1000);
        for(ReplayData.Room room:data.rooms()) {
            for(int day=0;day<room.duration && longRoom==null;day++) {
                List<ReplayData.Message> due=data.messages(room.id,new ReplayClock.Frame(day,now,0,false),null,1);
                if(!due.isEmpty() && due.get(0).type==1 && due.get(0).content.length()>400){longRoom=room;latest=due.get(0);chosenDay=day;}
            }
            if(longRoom!=null)break;
        }
        check(longRoom!=null,"real archive has a scrollable long latest text at the actual JST time");
        ReplayState root=new ReplayState(runner.getTargetContext()),own=root.forRoom(data,longRoom.id);own.seek(data,chosenDay);own.markRead(longRoom.id,latest,own.frame(longRoom.duration));
        if((Boolean)get(activity,"inChat"))back();openRoom(longRoom.id);latestReady();check(((View)get(activity,"toLatest")).getVisibility()==View.GONE,"long latest frame hides the return button");
        main(() -> {try{Field field=ReplayActivity.class.getDeclaredField("followLatest");field.setAccessible(true);field.setBoolean(activity,false);}catch(Exception error){throw new AssertionError(error);}});
        for(int dp:new int[]{10,86,87}) {
            final int offset=Math.round(dp*activity.getResources().getDisplayMetrics().density);
            main(() -> {int last=list().getCount()-1;View row=list().getChildAt(last-list().getFirstVisiblePosition());if(row==null || row.getHeight()<=offset)throw new AssertionError("Real last message is not tall enough for the boundary check");list().setSelectionFromTop(last,list().getHeight()-list().getPaddingBottom()-row.getHeight()+offset-list().getPaddingTop());});
            await(() -> {int last=list().getCount()-1;View row=list().getChildAt(last-list().getFirstVisiblePosition());return row!=null && row.getBottom()-(list().getHeight()-list().getPaddingBottom())==offset;},5000,"actual latest row reaches the requested pixel offset");
            await(() -> ((View)get(activity,"toLatest")).getVisibility()==(dp>86?View.VISIBLE:View.GONE),5000,"actual button respects the strict original 86dp threshold at "+dp+"dp");
            runner.waitForIdleSync();Thread.sleep(200);Bitmap capture=runner.getUiAutomation().takeScreenshot();try{save(capture,"viewport-offset-"+dp+".png");}finally{if(capture!=null)capture.recycle();}
        }
        tap((View)get(activity,"toLatest"));latestReady();check(((View)get(activity,"toLatest")).getVisibility()==View.GONE,"actual return-button tap restores latest and hides itself");
        Rect[] viewport={null};main(() -> {viewport[0]=new Rect();list().getGlobalVisibleRect(viewport[0]);});Rect area=viewport[0];
        long down=SystemClock.uptimeMillis();pointer(down,android.view.MotionEvent.ACTION_DOWN,area.left+area.width()/3f,area.top+area.height()*.25f);
        for(int n=1;n<=12;n++){Thread.sleep(30);pointer(down,android.view.MotionEvent.ACTION_MOVE,area.left+area.width()/3f,area.top+area.height()*(.25f+.5f*n/12));}
        pointer(down,android.view.MotionEvent.ACTION_UP,area.left+area.width()/3f,area.top+area.height()*.75f);
        await(() -> ((View)get(activity,"toLatest")).getVisibility()==View.VISIBLE,5000,"actual history drag exposes the return button");
        tap((View)get(activity,"toLatest"));latestReady();
        // 空窗口机制只清空实际Adapter的显示集合，不清空源数据或规范库。
        main(() -> {((List<?>)get(activity,"visible")).clear();((android.widget.BaseAdapter)get(activity,"adapter")).notifyDataSetChanged();});
        await(() -> ((List<?>)get(activity,"visible")).isEmpty() && ((View)get(activity,"empty")).isShown(),5000,"actual adapter switches to its empty window");
        check(((View)get(activity,"toLatest")).getVisibility()==View.GONE,"empty window does not retain the old return button");
        runner.waitForIdleSync();Thread.sleep(200);Bitmap capture=runner.getUiAutomation().takeScreenshot();try{save(capture,"viewport-empty-window.png");}finally{if(capture!=null)capture.recycle();}
    }
    private void latestReady() throws Exception {await(() -> {int last=list().getCount()-1;View row=list().getChildAt(last-list().getFirstVisiblePosition());return row!=null && row.getBottom()==list().getHeight()-list().getPaddingBottom() && ((View)get(activity,"toLatest")).getVisibility()==View.GONE;},10000,"actual newest row aligns with the original bottom padding");}
    private void back() throws Exception {tap((View)get(activity,"backButton"));await(() -> !(Boolean)get(activity,"inChat"),5000,"actual header returns to rooms");}
    private void tap(View view) throws Exception {Rect[] rect={null};main(() -> {rect[0]=new Rect();if(!view.isShown() || !view.getGlobalVisibleRect(rect[0]))throw new AssertionError("Button is not visible");});long down=SystemClock.uptimeMillis();pointer(down,android.view.MotionEvent.ACTION_DOWN,rect[0].centerX(),rect[0].centerY());Thread.sleep(50);pointer(down,android.view.MotionEvent.ACTION_UP,rect[0].centerX(),rect[0].centerY());Thread.sleep(120);runner.waitForIdleSync();}
    private void pointer(long down,int action,float x,float y){android.view.MotionEvent event=android.view.MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,y,0);event.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);try{if(!runner.getUiAutomation().injectInputEvent(event,true))throw new AssertionError("Viewport pointer failed");}finally{event.recycle();}}
    private void predicateTests(ClassLoader loader) throws Exception {
        Class<?> stateType=loader.loadClass("f0.z"),densityType=loader.loadClass("q3.d"),intState=loader.loadClass("androidx.compose.runtime.v2"),value=loader.loadClass("androidx.compose.runtime.i3");
        Method create=loader.loadClass("androidx.compose.runtime.u").getMethod("E",int.class),read=intState.getMethod("j");
        java.lang.reflect.Constructor<?> gate=loader.loadClass("a10.k").getConstructor(Object.class,Object.class,Object.class,int.class);
        Method call=loader.loadClass("a10.k").getMethod("d"),update=loader.loadClass("ba0.w").getMethod("D",Object.class);
        java.lang.reflect.Constructor<?> tracker=loader.loadClass("ba0.w").getConstructor(Object.class,Object.class,Object.class,value,Object.class,loader.loadClass("ck0.d"),int.class);
        Object unit=loader.loadClass("kotlin.a0").getField("a").get(null);
        for(float density:new float[]{.75f,1,1.5f,2,3,4}) {
            Object dpi=densityType.getConstructor(float.class,float.class).newInstance(density,1f);
            for(int index=0;index<=3;index++)for(int pixels:new int[]{0,Math.max(0,(int)(86*density)-1),(int)(86*density),(int)(86*density)+1,1000}) {
                Object state=stateType.getConstructor(int.class,int.class).newInstance(index,0),accum=create.invoke(null,pixels);
                ReplayLatestPosition nativePosition=new ReplayLatestPosition();nativePosition.update(index,pixels);
                check(nativePosition.visible(density)==(Boolean)call.invoke(gate.newInstance(state,dpi,accum,27)),"native gate matches the actual original predicate at index/dp boundaries");
            }
            ReplayLatestPosition nativePosition=new ReplayLatestPosition();Object accum=create.invoke(null,0);Integer previousIndex=null,previousOffset=null;
            for(int[] position:new int[][]{{0,0},{0,100},{0,345},{0,344},{1,0},{1,360},{2,0},{3,10},{2,2},{1,30},{0,15},{0,0}}) {
                Object index=create.invoke(null,position[0]),offset=create.invoke(null,position[1]);
                update.invoke(tracker.newInstance(previousIndex,index,accum,offset,previousOffset,null,1),unit);
                nativePosition.update(position[0],position[1]);
                check(nativePosition.accumulated()==((Number)read.invoke(accum)).intValue(),"cross-item accumulated offset matches the actual original coroutine");
                Object state=stateType.getConstructor(int.class,int.class).newInstance(position[0],position[1]);
                check(nativePosition.visible(density)==(Boolean)call.invoke(gate.newInstance(state,dpi,accum,27)),"tracked visibility matches the actual original predicate");
                previousIndex=position[0];previousOffset=position[1];
            }
        }
    }
    private void start() throws Exception {activity=(ReplayActivity)runner.startActivitySync(new Intent(runner.getTargetContext(),ReplayActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));await(() -> get(activity,"data")!=null && !(Boolean)get(activity,"importing") && activity.hasWindowFocus(),20000,"actual chat activity is ready");}
    private void finish(){if(activity!=null){ReplayActivity app=activity;main(app::finish);activity=null;runner.waitForIdleSync();}}
    private void openRoom(String id) throws Exception {
        int[] index={-1};main(() -> {ListView rooms=(ListView)get(activity,"roomList");for(int n=0;n<rooms.getCount();n++)if(id.equals(((ReplayData.Room)rooms.getAdapter().getItem(n)).id))index[0]=n;if(index[0]>=0)rooms.setSelection(index[0]);});
        Rect[] area={null};await(() -> {ListView rooms=(ListView)get(activity,"roomList");View row=rooms.getChildAt(index[0]-rooms.getFirstVisiblePosition());if(row==null || !row.isLaidOut())return false;area[0]=new Rect();return row.getGlobalVisibleRect(area[0]);},5000,"actual room row is visible");
        long down=SystemClock.uptimeMillis();for(int action:new int[]{android.view.MotionEvent.ACTION_DOWN,android.view.MotionEvent.ACTION_UP}){android.view.MotionEvent event=android.view.MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,area[0].centerX(),area[0].centerY(),0);event.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);try{if(!runner.getUiAutomation().injectInputEvent(event,true))throw new AssertionError("Room touch failed");}finally{event.recycle();}Thread.sleep(50);}
        await(() -> (Boolean)get(activity,"inChat") && id.equals(((ReplayData.Room)get(activity,"room")).id) && ((View)list().getParent()).getHeight()>0,5000,"actual touch enters the expected room");
    }
    private ListView list(){return (ListView)get(activity,"list");}
    private static TextView text(View root,String body){if(root instanceof TextView && body.contentEquals(((TextView)root).getText()))return (TextView)root;if(root instanceof ViewGroup)for(int n=0;n<((ViewGroup)root).getChildCount();n++){TextView found=text(((ViewGroup)root).getChildAt(n),body);if(found!=null)return found;}return null;}
    private interface Ready{boolean get();}
    private void await(Ready ready,long timeout,String message) throws Exception {long end=SystemClock.uptimeMillis()+timeout;while(SystemClock.uptimeMillis()<end){boolean[] ok={false};main(() -> ok[0]=ready.get());if(ok[0]){checks++;return;}Thread.sleep(25);}throw new AssertionError(message);}
    private void check(boolean ok,String message){if(!ok)throw new AssertionError(message);checks++;}
    private void main(Runnable task){Throwable[] error={null};runner.runOnMainSync(() -> {try{task.run();}catch(Throwable failure){error[0]=failure;}});if(error[0]!=null)throw new AssertionError(error[0]);}
    private static Object get(Object owner,String name){try{Field field=owner.getClass().getDeclaredField(name);field.setAccessible(true);return field.get(owner);}catch(Exception error){throw new AssertionError(error);}}
    private SharedPreferences preferences(String name){return runner.getTargetContext().getSharedPreferences(name,0);}
    private void save(Bitmap bitmap,String name) throws Exception {check(bitmap!=null,"actual screenshot exists");try(FileOutputStream out=new FileOutputStream(new File(runner.getTargetContext().getCacheDir(),name))){if(!bitmap.compress(Bitmap.CompressFormat.PNG,100,out))throw new AssertionError("Cannot save viewport capture");}}
}
