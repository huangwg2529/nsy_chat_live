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
import android.widget.ListView;
import android.widget.TextView;
import java.io.File;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/** 只读真实存档，实际触摸触发分页；测试结束恢复重放与已读配置。 */
final class ReplayReadingInstrumentTests {
    private final Instrumentation runner;
    private ReplayActivity activity;
    private ReplayMenuActivity menu;
    private int checks;
    private final Map<String,ReplayData.Message> observedExposure=new HashMap<>();
    private int retainedExposure;
    ReplayReadingInstrumentTests(Instrumentation runner) { this.runner=runner; }

    String run() throws Exception {
        SharedPreferences prefs=preferences("offline_replay"),reads=preferences("offline_replay.read");
        Map<String,?> saved=new HashMap<>(prefs.getAll()),savedReads=new HashMap<>(reads.getAll());
        ReplayRoomTestState roomStates=new ReplayRoomTestState(runner.getTargetContext());
        Instrumentation.ActivityMonitor monitor=runner.addMonitor(ReplayMenuActivity.class.getName(),null,false);
        try(ReplayData data=new ReplayData(runner.getTargetContext());SQLiteDatabase db=SQLiteDatabase.openDatabase(new File(runner.getTargetContext().getFilesDir(),"replay/replay.db").getAbsolutePath(),null,SQLiteDatabase.OPEN_READONLY)) {
            check(prefs.edit().putLong("anchor_day",ReplayClock.japanDay(System.currentTimeMillis())).putLong("offset_days",data.duration).putBoolean("loop",false)
                    .putLong("timeline_revision",prefs.getLong("timeline_revision",0)+1).remove("notice_day").remove("notice_second").remove("notice_cycle").commit(),"stable finished frame commits");
            check(reads.edit().clear().commit(),"clean test read state commits");
            ReplayData.Room selected=null,other=null;List<ReplayData.Message> expected=null;
            for(ReplayData.Room room:data.rooms()) {
                List<ReplayData.Message> messages=query(db,room);
                if(selected==null && messages.size()>=400) {selected=room;expected=messages;}
                else if(other==null && !messages.isEmpty())other=room;
            }
            check(selected!=null && other!=null,"archive has a large real conversation and another room");
            roomStates.finishAll(data);
            ReplayState state=new ReplayState(runner.getTargetContext()).forRoom(data,selected.id);ReplayClock.Frame frame=state.frame(selected.duration);
            check(frame.finished,"pagination uses the finished archive, not a changing wall-clock cutoff");
            check(state.markRead(selected.id,expected.get(180),frame),"real middle read cursor persists");
            long unreadId=expected.get(181).id;
            activity=(ReplayActivity)runner.startActivitySync(new Intent(runner.getTargetContext(),ReplayActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            main(() -> list().getViewTreeObserver().addOnPreDrawListener(() -> {observeExposure();return true;}));
            await(() -> get(activity,"data")!=null && !(Boolean)get(activity,"importing") && (Boolean)get(activity,"resumed"),20000,"archive is ready");
            openRoom(selected.id);
            await(() -> !visible().isEmpty() && (Long)get(activity,"firstUnreadId")==unreadId,5000,"first unread is loaded");
            assertWindow(expected,161,261,"initial unread window");
            await(() -> list().getFirstVisiblePosition()==20,5000,"first unread is positioned after twenty context messages");
            main(() -> check(hasText(list().getChildAt(0),"ここから未読メッセージ"),"first unread row has the original unread label"));
            await(() -> {ReplayReadState.Cursor cursor=state.readCursor(((ReplayData.Room)get(activity,"room")).id,frame);return cursor!=null && cursor.id!=expectedId(180);},6000,"fully exposed rows advance the read cursor");
            assertExposure(state,selected.id,frame);
            long marker=(Long)get(activity,"firstUnreadId");
            // 只把视口安排到边界附近，分页必须由接下来的真实触摸触发。
            position(1,0);swipe(false);
            await(() -> visible().get(0).id==expectedId(81),5000,"downward drag triggers the first history page");
            assertWindow(expected,81,261,"first history page");
            check((Long)get(activity,"firstUnreadId")==marker,"history loading preserves this visit's unread divider");
            position(1,0);swipe(false);
            await(() -> visible().get(0).id==expectedId(1),5000,"downward drag triggers the second history page");
            assertWindow(expected,1,261,"second history page");
            position(1,0);swipe(false);
            await(() -> visible().get(0).id==expectedId(0),5000,"history reaches the actual first source message");
            assertWindow(expected,0,261,"first source boundary");
            position(0,0);swipe(false);
            await(() -> !((View)get(activity,"earlier")).isEnabled(),5000,"empty history page disables further loading");
            assertWindow(expected,0,261,"empty history page has no duplicates");
            ReplayReadState.Cursor before=state.readCursor(selected.id,frame);
            position(259,0);swipe(true);
            await(() -> visible().size()>=341,5000,"upward drag triggers the next forward page");
            assertWindow(expected,0,341,"forward page has no gaps or duplicate boundary");
            assertExposure(state,selected.id,frame);
            check(state.readCursor(other.id,frame)==null,"reading this room does not mark another room read");
            position(120,-17);await(() -> list().getChildCount()>0,3000,"middle history is laid out");
            long[] anchor=anchor();
            tap((View)get(activity,"menuButton"));menu=(ReplayMenuActivity)runner.waitForMonitorWithTimeout(monitor,10000);
            check(menu!=null,"actual chat header opens the independent menu");
            await(() -> menu.hasWindowFocus() && menu.getWindow().getDecorView().isLaidOut() && !(Boolean)get(activity,"resumed"),5000,"independent menu is visible and covers chat");
            ReplayReadState.Cursor paused=state.readCursor(selected.id,frame);Thread.sleep(650);
            check(same(paused,state.readCursor(selected.id,frame)),"covered conversation does not advance read exposure");
            View[] menuBack={null};main(() -> menuBack[0]=find(menu.getWindow().getDecorView(),"戻る"));tap(menuBack[0]);
            await(() -> (Boolean)get(activity,"resumed") && !(Boolean)get(activity,"importing") && activity.hasWindowFocus(),10000,"menu returns to the same conversation");
            await(() -> equal(anchor,anchorNow()),5000,"menu return preserves first message and pixel offset");
            check((Long)get(activity,"firstUnreadId")==marker,"menu return preserves the unread divider");
            tap((View)get(activity,"toLatest"));
            await(() -> visible().size()==80 && visible().get(79).id==expectedId(expectedCount-1),5000,"latest button loads the actual final page");
            assertWindow(expected,expected.size()-80,expected.size(),"latest page");
            await(() -> list().getLastVisiblePosition()==visible().size()-1 && ((View)get(activity,"toLatest")).getVisibility()==View.GONE,5000,"latest button scrolls to the end and hides");
            await(() -> data.unread(((ReplayData.Room)get(activity,"room")).id,frame,state.readCursor(((ReplayData.Room)get(activity,"room")).id,frame)).count==0,6000,"latest exposed row marks all due messages read");
            check(before==null || state.readCursor(selected.id,frame).id!=before.id,"reading forward progresses beyond the old watermark");
            swipe(false);
            check(!(Boolean)get(activity,"followLatest"),"actual drag toward history exits latest following");
            position(20,-17);long[] beforePrepend=anchor();
            main(() -> invoke(activity,"loadEarlier"));
            await(() -> equal(beforePrepend,anchorNow()),5000,"history prepend preserves the same message and exact pixel offset");
            assertWindow(expected,expected.size()-160,expected.size(),"history prepend anchor mechanism");
            main(() -> {try{Field follow=ReplayActivity.class.getDeclaredField("followLatest");follow.setAccessible(true);follow.setBoolean(activity,true);java.lang.reflect.Method restore=ReplayActivity.class.getDeclaredMethod("restoreHistory",long.class,int.class);restore.setAccessible(true);restore.invoke(activity,beforePrepend[0],(int)beforePrepend[1]);}catch(Exception error){throw new AssertionError(error);}});
            runner.waitForIdleSync();await(() -> equal(beforePrepend,anchorNow()),5000,"same-source history rebuild preserves the message and exact pixel offset");
            check(!(Boolean)get(activity,"followLatest"),"history restoration overrides latest following from the room reload");
            tap((View)get(activity,"backButton"));await(() -> !(Boolean)get(activity,"inChat"),5000,"header returns to rooms");
            openRoom(other.id);
            main(() -> {for(ReplayData.Message message:visible())check(((ReplayData.Room)get(activity,"room")).id.equals(message.roomId),"second room never displays the first room's messages");});
            tap((View)get(activity,"backButton"));await(() -> !(Boolean)get(activity,"inChat"),5000,"second room returns to rooms");
            openRoom(selected.id);
            await(() -> (Long)get(activity,"firstUnreadId")==-1L,5000,"read conversation reopens at latest without an old unread divider");
            assertWindow(expected,expected.size()-80,expected.size(),"read conversation reopens at latest");
            return "Replay reading: "+checks+" checks passed; archive messages="+expected.size()+"; retained previously exposed watermarks="+retainedExposure+"; three backward pages, one forward page, latest, unread, menu return and room isolation; preferences restored";
        } catch(Exception | AssertionError error) {
            try {android.graphics.Bitmap screen=runner.getUiAutomation().takeScreenshot();if(screen!=null)try(java.io.FileOutputStream output=new java.io.FileOutputStream(new File(runner.getTargetContext().getCacheDir(),"reading-failure.png"))){screen.compress(android.graphics.Bitmap.CompressFormat.PNG,100,output);}finally{screen.recycle();}}catch(Exception capture){error.addSuppressed(capture);}throw error;
        } finally {
            try {if(menu!=null && !menu.isDestroyed())main(menu::finish);if(activity!=null)main(activity::finish);runner.waitForIdleSync();runner.removeMonitor(monitor);}
            finally {ReplayOriginalMessageComparison.restore(prefs,saved);ReplayOriginalMessageComparison.restore(reads,savedReads);roomStates.close();if(!saved.equals(prefs.getAll()) || !savedReads.equals(reads.getAll()))throw new AssertionError("Reading preferences were not restored");ReplayAlarm.reschedule(runner.getTargetContext());}
        }
    }
    private List<ReplayData.Message> reference;
    private int expectedCount;
    private long expectedId(int index){return reference.get(index).id;}
    private List<ReplayData.Message> query(SQLiteDatabase db,ReplayData.Room room) {
        List<ReplayData.Message> result=new ArrayList<>();
        try(Cursor cursor=db.rawQuery("SELECT id,type,content,media_path,day,second,room_id FROM messages WHERE room_id=? AND sender_id=? ORDER BY day,second,id",new String[]{room.id,room.sender})) {
            while(cursor.moveToNext()){ReplayData.Message m=new ReplayData.Message();m.id=cursor.getLong(0);m.type=cursor.getInt(1);m.content=cursor.getString(2);m.media=cursor.getString(3);m.day=cursor.getInt(4)-room.firstDay;m.second=cursor.getInt(5);m.roomId=cursor.getString(6);result.add(m);}
        }
        return result;
    }
    private void assertWindow(List<ReplayData.Message> expected,int start,int end,String name) {
        reference=expected;expectedCount=expected.size();
        main(() -> {
            List<ReplayData.Message> actual=visible();check(actual.size()==end-start,name+": exact page count: "+actual.size()+" vs "+(end-start));HashSet<Long> ids=new HashSet<>();boolean matches=true;
            for(int n=0;n<actual.size();n++){ReplayData.Message a=actual.get(n),b=expected.get(start+n);matches&=ids.add(a.id) && a.id==b.id && a.type==b.type && a.day==b.day && a.second==b.second && a.roomId.equals(b.roomId) && a.content.equals(b.content) && a.media.equals(b.media);}
            check(matches,name+": every message matches independent owner-only SQL ordering, content and time");check(list().getAdapter().getCount()==actual.size(),name+": actual adapter has the same items");
        });
    }
    private void assertExposure(ReplayState state,String room,ReplayClock.Frame frame) throws Exception {
        Thread.sleep(700);
        await(() -> {ReplayData.Message last=fullyExposed(),seen=observedExposure.get(room);ReplayReadState.Cursor cursor=state.readCursor(room,frame);
            return last!=null && seen!=null && cursor!=null && compare(last,cursor)<=0 && compare(seen,cursor)>=0;},5000,"read cursor covers the current fully exposed row without exceeding the observed exposure watermark");
        main(() -> {ReplayData.Message last=fullyExposed();ReplayReadState.Cursor cursor=state.readCursor(room,frame);if(last!=null && cursor!=null && compare(last,cursor)<0)retainedExposure++;});
    }
    private ReplayData.Message fullyExposed() {
        int first=list().getFirstVisiblePosition();
        for(int n=list().getChildCount()-1;n>=0;n--){View row=list().getChildAt(n);int index=first+n;if(index>=0 && index<visible().size() && row.getBottom()<=list().getHeight()-list().getPaddingBottom() && row.getBottom()>list().getPaddingTop())return visible().get(index);}
        return null;
    }
    private void observeExposure() {
        if(activity==null || !(Boolean)get(activity,"resumed") || !(Boolean)get(activity,"inChat") || (Boolean)get(activity,"userScrolling") || (Boolean)get(activity,"importing"))return;
        ReplayData.Message message=fullyExposed();if(message==null)return;ReplayData.Message before=observedExposure.get(message.roomId);
        if(before==null || compare(message,before)>0)observedExposure.put(message.roomId,message);
    }
    private static int compare(ReplayData.Message a,ReplayData.Message b){int day=Integer.compare(a.day,b.day);if(day!=0)return day;int second=Integer.compare(a.second,b.second);return second!=0?second:Long.compare(a.id,b.id);}
    private static int compare(ReplayData.Message a,ReplayReadState.Cursor b){int day=Integer.compare(a.day,b.day);if(day!=0)return day;int second=Integer.compare(a.second,b.second);return second!=0?second:Long.compare(a.id,b.id);}
    private void openRoom(String room) throws Exception {
        int[] index={-1};View[] row={null};main(() -> {ListView list=(ListView)get(activity,"roomList");for(int n=0;n<list.getCount();n++)if(room.equals(((ReplayData.Room)list.getAdapter().getItem(n)).id))index[0]=n;if(index[0]>=0)list.setSelection(index[0]);});
        check(index[0]>=0,"requested room exists in actual list");await(() -> {ListView list=(ListView)get(activity,"roomList");row[0]=list.getChildAt(index[0]-list.getFirstVisiblePosition());return row[0]!=null && row[0].isLaidOut();},5000,"requested room is laid out");tap(() -> {ListView list=(ListView)get(activity,"roomList");return list.getChildAt(index[0]-list.getFirstVisiblePosition());});await(() -> (Boolean)get(activity,"inChat") && room.equals(((ReplayData.Room)get(activity,"room")).id),5000,"actual room touch opens the requested conversation");
    }
    private void position(int index,int offset) throws Exception {
        main(() -> list().setSelectionFromTop(index,offset));
        await(() -> {int child=index-list().getFirstVisiblePosition();return list().getChildCount()>0 && (index>=visible().size()-3?list().getLastVisiblePosition()>=index:child>=0 && child<list().getChildCount() && Math.abs(list().getChildAt(child).getTop()-list().getPaddingTop()-offset)<=1);},5000,"test viewport reaches the requested message and pixel offset");runner.waitForIdleSync();
    }
    private long[] anchorNow(){int first=list().getFirstVisiblePosition();return new long[]{visible().get(first).id,list().getChildAt(0).getTop()};}
    private long[] anchor() {long[][] result={null};main(() -> result[0]=anchorNow());return result[0];}
    private static boolean equal(long[] a,long[] b){return java.util.Arrays.equals(a,b);}
    private static boolean same(ReplayReadState.Cursor a,ReplayReadState.Cursor b){return a==null?b==null:b!=null && a.id==b.id && a.day==b.day && a.second==b.second && a.cycle==b.cycle;}
    private void swipe(boolean towardLatest) throws Exception {
        runner.waitForIdleSync();Rect[] bounds={null};main(() -> bounds[0]=bounds(list()));Rect rect=bounds[0];int x=rect.left+rect.width()/3;float from=rect.top+rect.height()*(towardLatest?.75f:.25f),to=rect.top+rect.height()*(towardLatest?.25f:.75f);long down=SystemClock.uptimeMillis();
        pointer(down,down,MotionEvent.ACTION_DOWN,x,from);
        for(int n=1;n<=12;n++){SystemClock.sleep(30);pointer(down,SystemClock.uptimeMillis(),MotionEvent.ACTION_MOVE,x,from+(to-from)*n/12);}
        SystemClock.sleep(100);pointer(down,SystemClock.uptimeMillis(),MotionEvent.ACTION_UP,x,to);SystemClock.sleep(250);runner.waitForIdleSync();
        try {await(() -> !(Boolean)get(activity,"userScrolling") && !(Boolean)get(activity,"loadingHistory"),5000,"actual drag and pagination settle");}
        catch(AssertionError error){String[] detail={null};main(() -> detail[0]="scrolling="+get(activity,"userScrolling")+", loading="+get(activity,"loadingHistory")+", first="+list().getFirstVisiblePosition()+", last="+list().getLastVisiblePosition()+", items="+visible().size()+", touch="+list().isInTouchMode()+", pressed="+list().isPressed());throw new AssertionError(error.getMessage()+"; "+detail[0],error);}
    }
    private interface Target {View get();}
    private void tap(View view) throws Exception {tap(() -> view);}
    private void tap(Target target) throws Exception {
        runner.waitForIdleSync();runner.getUiAutomation().waitForIdle(100,3000);Rect[] rect={null};long deadline=SystemClock.uptimeMillis()+5000;
        // 列表刷新会替换子视图；取得当前已布局的目标，不保留失效的行引用。
        while(rect[0]==null && SystemClock.uptimeMillis()<deadline) {
            main(() -> {View view=target.get();if(view!=null && view.isShown() && view.isEnabled() && view.isLaidOut() && view.getGlobalVisibleRect(new Rect()))rect[0]=bounds(view);});
            if(rect[0]==null)Thread.sleep(25);
        }
        if(rect[0]==null)throw new AssertionError("Visible touch target did not become ready");
        long down=SystemClock.uptimeMillis();pointer(down,down,MotionEvent.ACTION_DOWN,rect[0].centerX(),rect[0].centerY());SystemClock.sleep(50);pointer(down,SystemClock.uptimeMillis(),MotionEvent.ACTION_UP,rect[0].centerX(),rect[0].centerY());SystemClock.sleep(android.view.ViewConfiguration.getPressedStateDuration()+50);runner.waitForIdleSync();
    }
    private static Rect bounds(View view){Rect rect=new Rect();if(!view.isShown() || !view.isEnabled() || !view.isLaidOut() || !view.getLocalVisibleRect(rect) || rect.isEmpty())throw new AssertionError("Touch target is not visible");int[] xy=new int[2];view.getLocationOnScreen(xy);rect.offset(xy[0],xy[1]);return rect;}
    private void pointer(long down,long time,int action,float x,float y){MotionEvent event=MotionEvent.obtain(down,time,action,x,y,0);try{event.setSource(InputDevice.SOURCE_TOUCHSCREEN);if(!runner.getUiAutomation().injectInputEvent(event,true))throw new AssertionError("Pointer injection failed");}finally{event.recycle();}}
    private static boolean hasText(View view,String text){if(view instanceof TextView && text.contentEquals(((TextView)view).getText()))return true;if(view instanceof ViewGroup)for(int n=0;n<((ViewGroup)view).getChildCount();n++)if(hasText(((ViewGroup)view).getChildAt(n),text))return true;return false;}
    private static View find(View view,String label){if(view.getContentDescription()!=null && label.contentEquals(view.getContentDescription()))return view;if(view instanceof ViewGroup)for(int n=0;n<((ViewGroup)view).getChildCount();n++){View result=find(((ViewGroup)view).getChildAt(n),label);if(result!=null)return result;}return null;}
    private interface Ready{boolean get();}
    private void await(Ready ready,long timeout,String message) throws Exception {
        long end=SystemClock.uptimeMillis()+timeout;while(SystemClock.uptimeMillis()<end){boolean[] result={false};main(() -> result[0]=ready.get());if(result[0]){checks++;return;}Thread.sleep(25);}
        String[] detail={""};if(activity!=null)main(() -> {ListView view=list();View last=view.getChildCount()==0?null:view.getChildAt(view.getChildCount()-1);detail[0]="; inChat="+get(activity,"inChat")+", room="+((ReplayData.Room)get(activity,"room")).id+"; first="+view.getFirstVisiblePosition()+", last="+view.getLastVisiblePosition()+", count="+visible().size()+", viewport="+view.getHeight()+", bottomPadding="+view.getPaddingBottom()+", lastHeight="+(last==null?-1:last.getHeight())+", lastBottom="+(last==null?-1:last.getBottom())+", latestVisibility="+((View)get(activity,"toLatest")).getVisibility();});throw new AssertionError(message+detail[0]);
    }
    private ListView list(){return (ListView)get(activity,"list");}
    private List<ReplayData.Message> visible(){return (List<ReplayData.Message>)get(activity,"visible");}
    private SharedPreferences preferences(String name){return runner.getTargetContext().getSharedPreferences(name,0);}
    private static Object get(Object owner,String name){try{Field field=owner.getClass().getDeclaredField(name);field.setAccessible(true);return field.get(owner);}catch(Exception error){throw new AssertionError(error);}}
    private static void invoke(Object owner,String name){try{java.lang.reflect.Method method=owner.getClass().getDeclaredMethod(name);method.setAccessible(true);method.invoke(owner);}catch(Exception error){throw new AssertionError(error);}}
    private void check(boolean value,String message){if(!value)throw new AssertionError(message);checks++;}
    private void main(Runnable action){Throwable[] error={null};runner.runOnMainSync(() -> {try{action.run();}catch(Throwable failure){error[0]=failure;}});if(error[0]!=null)throw new AssertionError(error[0]);}
}
