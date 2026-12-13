package local.replive.replay;

import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ListView;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;

final class ReplayOriginalRoomInstrumentTests {
    private final Instrumentation runner;
    private long pointerDown;
    private float pointerX,pointerY;
    ReplayOriginalRoomInstrumentTests(Instrumentation runner) {this.runner=runner;}
    String run(android.os.Bundle options) throws Exception {
        boolean empty="true".equals(options.getString("empty_room")),early="true".equals(options.getString("early_room")),read="true".equals(options.getString("read_room"));
        boolean pressed="true".equals(options.getString("pressed_room"));
        int rank=Integer.parseInt(options.getString("room_rank","0")),hold=Integer.parseInt(options.getString("reference_hold","0")),previewType=Integer.parseInt(options.getString("preview_type","0"));
        if(hold<0 || hold>120)throw new IllegalArgumentException("Invalid reference hold time");
        SharedPreferences prefs=runner.getTargetContext().getSharedPreferences("offline_replay",0),reads=runner.getTargetContext().getSharedPreferences("offline_replay.read",0);
        Map<String,?> saved=new HashMap<>(prefs.getAll()),savedReads=new HashMap<>(reads.getAll());
        ReplayRoomTestState roomStates=new ReplayRoomTestState(runner.getTargetContext());
        ReplayOriginalReferenceActivity original=null;ReplayActivity nativeApp=null;Bitmap expected=null;
        try {
            runner.getUiAutomation();
            original=(ReplayOriginalReferenceActivity)runner.startActivitySync(new Intent(runner.getTargetContext(),ReplayOriginalReferenceActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("room_reference",true).putExtra("empty_room",empty).putExtra("room_rank",rank).putExtra("early_room",early).putExtra("read_room",read).putExtra("preview_type",previewType));
            ReplayOriginalReferenceActivity host=original;
            long deadline=android.os.SystemClock.uptimeMillis()+20000;Bitmap[] avatar={null};
            while(android.os.SystemClock.uptimeMillis()<deadline) {
                if(host.failure!=null)throw new AssertionError("Original room composition failed",host.failure);
                if(host.compositions>0 && host.compose.getWidth()>0) {
                    main(() -> {try {avatar[0]=host.roomReference.avatar();}catch(Exception ignored) { }});
                    if(avatar[0]!=null)break;
                }
                Thread.sleep(50);
            }
            if(avatar[0]==null)throw new AssertionError("Original room avatar did not load");
            runner.waitForIdleSync();Thread.sleep(1000);
            ReplayOriginalRoomReference reference=host.roomReference;
            int[] bounds=new int[4];String[] semantics={null};
            main(() -> {
                int[] xy=new int[2];host.compose.getLocationOnScreen(xy);bounds[0]=xy[0];bounds[1]=xy[1];bounds[2]=host.compose.getWidth();bounds[3]=host.compose.getHeight();
                try {semantics[0]=host.semantics();}catch(Exception error){throw new AssertionError(error);}
            });
            if(!semantics[0].contains(reference.room.name) || reference.time!=null && !semantics[0].contains(reference.time))throw new AssertionError("Original room semantics do not match mapped inputs: expected time="+reference.time+"; actual="+semantics[0]);
            if(pressed) {
                main(() -> ((View)host.compose.getParent()).setBackgroundColor(Color.WHITE));
                down(bounds[0]+bounds[2]-Math.round(4*host.getResources().getDisplayMetrics().density),bounds[1]+bounds[3]/2f);
                Thread.sleep(450);runner.waitForIdleSync();
            }
            expected=runner.getUiAutomation().takeScreenshot();save(expected,pressed?"original-compose-room-pressed.png":"original-compose-room.png");
            if(pressed) {
                if(expected.getPixel(bounds[0]+bounds[2]-2,bounds[1]+bounds[3]/2)!=0xfff0f0f0)throw new AssertionError("Original room hold does not match observed source pressed background");
                cancel();if(reference.clicks!=0)throw new AssertionError("Original DOWN/CANCEL triggered a click");
            }
            int dark=0;for(int y=bounds[1];y<bounds[1]+bounds[3];y++)for(int x=bounds[0];x<bounds[0]+bounds[2];x++){int color=expected.getPixel(x,y);if(Color.red(color)<120 && Color.green(color)<120 && Color.blue(color)<120)dark++;}
            if(dark<100)throw new AssertionError("Original room GPU frame is blank");
            if(hold>0)Thread.sleep(hold*1000L);
            tap(bounds[0]+bounds[2]/2f,bounds[1]+bounds[3]/2f);
            deadline=android.os.SystemClock.uptimeMillis()+3000;
            while(reference.clicks==0 && android.os.SystemClock.uptimeMillis()<deadline)Thread.sleep(25);
            if(reference.clicks!=1)throw new AssertionError("Original room click callback count="+reference.clicks);
            main(host::finish);runner.waitForIdleSync();
            prefs.edit().putLong("anchor_day",ReplayClock.japanDay(System.currentTimeMillis())).putLong("offset_days",reference.frame.day).putBoolean("loop",true)
                    .putLong("timeline_revision",prefs.getLong("timeline_revision",0)+1).remove("notice_day").remove("notice_second").remove("notice_cycle").commit();
            reads.edit().clear().commit();
            try(ReplayData data=new ReplayData(runner.getTargetContext())) {
                new ReplayState(runner.getTargetContext()).forRoom(data,reference.room.id);
                String name=ReplayState.roomPreferences("offline_replay",reference.room.id);
                runner.getTargetContext().getSharedPreferences(name,0).edit().putLong("anchor_day",ReplayClock.japanDay(System.currentTimeMillis())).putLong("offset_days",reference.frame.day).putBoolean("loop",true).commit();
                runner.getTargetContext().getSharedPreferences(name+".read",0).edit().clear().commit();
                if(read && !empty)new ReplayReadState(runner.getTargetContext(),name+".read").mark(reference.room.id,data.messages(reference.room.id,reference.frame,null,1).get(0),reference.frame);
            }
            nativeApp=(ReplayActivity)runner.startActivitySync(new Intent(runner.getTargetContext(),ReplayActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            ReplayActivity app=nativeApp;deadline=android.os.SystemClock.uptimeMillis()+20000;
            while((get(app,"data")==null || (Boolean)get(app,"importing")) && android.os.SystemClock.uptimeMillis()<deadline)Thread.sleep(50);
            if(get(app,"data")==null || (Boolean)get(app,"importing"))throw new AssertionError("Native archive did not become ready");
            View[] row={null};
            if(pressed) {
                int[] position={-1};main(() -> {ListView list=(ListView)get(app,"roomList");for(int n=0;n<list.getCount();n++)if(reference.room.id.equals(((ReplayData.Room)list.getAdapter().getItem(n)).id))position[0]=n;if(position[0]<0)throw new AssertionError("Pressed room is missing");list.setSelection(position[0]);});
                deadline=android.os.SystemClock.uptimeMillis()+10000;
                while(android.os.SystemClock.uptimeMillis()<deadline) {main(() -> {ListView list=(ListView)get(app,"roomList");row[0]=list.getChildAt(position[0]-list.getFirstVisiblePosition());});if(row[0]!=null && row[0].isLaidOut())break;Thread.sleep(30);}
                if(row[0]==null)throw new AssertionError("Actual room row is not visible");
            } else main(() -> {
                ListView list=(ListView)get(app,"roomList");BaseAdapter adapter=(BaseAdapter)list.getAdapter();int position=-1;
                for(int n=0;n<adapter.getCount();n++)if(reference.room.id.equals(((ReplayData.Room)adapter.getItem(n)).id))position=n;
                if(position<0)throw new AssertionError("Native adapter does not contain the reference room");
                FrameLayout root=new FrameLayout(app);root.setBackgroundColor(Color.rgb(243,243,243));
                FrameLayout container=new FrameLayout(app);container.setBackgroundColor(Color.WHITE);container.layout(0,0,app.getResources().getDisplayMetrics().widthPixels,1);
                row[0]=adapter.getView(position,null,container);container.addView(row[0],new FrameLayout.LayoutParams(-1,-2));root.addView(container,new FrameLayout.LayoutParams(-1,-2,Gravity.CENTER));app.setContentView(root);
            });
            deadline=android.os.SystemClock.uptimeMillis()+10000;
            while(android.os.SystemClock.uptimeMillis()<deadline) {
                boolean[] ready={false};main(() -> ready[0]=row[0].getWidth()>0 && image(row[0])!=null && image(row[0]).getDrawable() instanceof android.graphics.drawable.BitmapDrawable);
                if(ready[0])break;Thread.sleep(50);
            }
            runner.waitForIdleSync();Thread.sleep(1200);
            if(pressed) {
                int[] location=new int[2];main(() -> row[0].getLocationOnScreen(location));
                down(location[0]+row[0].getWidth()-Math.round(4*app.getResources().getDisplayMetrics().density),location[1]+row[0].getHeight()/2f);
                Thread.sleep(450);runner.waitForIdleSync();
                if(!row[0].isPressed())throw new AssertionError("Actual ListView did not press its child row");
                if((Boolean)get(app,"inChat"))throw new AssertionError("DOWN entered the room before release");
            }
            Bitmap actual=runner.getUiAutomation().takeScreenshot();
            try {
                save(actual,pressed?"native-compose-room-pressed.png":"native-compose-room-comparison.png");
                int[] xy=new int[2];main(() -> row[0].getLocationOnScreen(xy));
                int w=row[0].getWidth(),h=row[0].getHeight();
                if(w!=bounds[2] || h!=bounds[3])throw new AssertionError("Room bounds differ: original="+bounds[2]+"x"+bounds[3]+"; native="+w+"x"+h+"; empty="+empty+"; unread="+reference.unread);
                int count=0,minX=w,minY=h,maxX=-1,maxY=-1;
                for(int y=0;y<h;y++)for(int x=0;x<w;x++)if(expected.getPixel(bounds[0]+x,bounds[1]+y)!=actual.getPixel(xy[0]+x,xy[1]+y)) {count++;minX=Math.min(minX,x);minY=Math.min(minY,y);maxX=Math.max(maxX,x);maxY=Math.max(maxY,y);}
                if(count!=0)throw new AssertionError("Room pixels differ: "+count+"; bounds="+java.util.Arrays.toString(new int[]{minX,minY,maxX,maxY})+"; empty="+empty+"; unread="+reference.unread+"; original avatar="+avatar[0].getWidth()+"x"+avatar[0].getHeight()+"/"+avatar[0].getConfig()+"; preview="+previewReport(row[0],reference.preview));
                if(pressed) {
                    cancel();Thread.sleep(150);runner.waitForIdleSync();
                    if(row[0].isPressed() || (Boolean)get(app,"inChat"))throw new AssertionError("CANCEL did not restore the room list without navigation");
                    Bitmap restored=runner.getUiAutomation().takeScreenshot();try {save(restored,"native-compose-room-cancelled.png");if(restored.getPixel(xy[0]+w-2,xy[1]+h/2)!=Color.WHITE)throw new AssertionError("Cancelled actual row did not return to white");}finally{restored.recycle();}
                    verifyDragCancellation(app,reference.room.id);
                    verifyRefreshAnchor(app);
                }
                String navigation="not requested";
                if(rank==0 && !early && !read && previewType==0) {
                    main(app::finish);runner.waitForIdleSync();
                    nativeApp=(ReplayActivity)runner.startActivitySync(new Intent(runner.getTargetContext(),ReplayActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    verifyNavigation(nativeApp,reference);navigation="room tap/chat/header return passed";
                }
                return "Replay room comparison: passed; pressed="+pressed+"; empty="+empty+"; rank="+rank+"; early="+early+"; read="+read+"; type="+previewType+"; unread="+reference.unread+"; size="+w+"x"+h+"; avatar="+avatar[0].getWidth()+"x"+avatar[0].getHeight()+"/"+avatar[0].getConfig()+"; pixels="+w*h+"; different pixels=0; original click=1; navigation="+navigation+"; preferences restored";
            }finally {if(actual!=null)actual.recycle();}
        }finally {
            cancel();
            try {if(original!=null){ReplayOriginalReferenceActivity app=original;main(app::finish);}if(nativeApp!=null){ReplayActivity app=nativeApp;main(app::finish);}runner.waitForIdleSync();}
            finally {if(expected!=null)expected.recycle();ReplayOriginalMessageComparison.restore(prefs,saved);ReplayOriginalMessageComparison.restore(reads,savedReads);roomStates.close();if(!saved.equals(prefs.getAll()) || !savedReads.equals(reads.getAll()))throw new AssertionError("Room comparison changed preferences");ReplayAlarm.reschedule(runner.getTargetContext());}
        }
    }
    private void verifyDragCancellation(ReplayActivity app,String id) throws Exception {
        ListView list=(ListView)get(app,"roomList");View[] row={null};
        main(() -> {for(int n=0;n<list.getChildCount();n++)if(id.equals(((ReplayData.Room)list.getAdapter().getItem(list.getFirstVisiblePosition()+n)).id))row[0]=list.getChildAt(n);});
        if(row[0]==null)throw new AssertionError("Row disappeared before actual drag");
        int[] point=new int[2];main(() -> row[0].getLocationOnScreen(point));
        down(point[0]+row[0].getWidth()/2f,point[1]+row[0].getHeight()/2f);Thread.sleep(220);
        android.graphics.Rect area=new android.graphics.Rect();main(() -> list.getGlobalVisibleRect(area));
        float distance=Math.max(android.view.ViewConfiguration.get(app).getScaledTouchSlop()*4,app.getResources().getDisplayMetrics().density*36);
        float target=pointerY+(pointerY+distance<area.bottom?distance:-distance);
        for(int step=1;step<=6;step++){pointer(android.view.MotionEvent.ACTION_MOVE,pointerX,pointerY+(target-pointerY)*step/6f);Thread.sleep(20);}
        pointer(android.view.MotionEvent.ACTION_UP,pointerX,target);pointerDown=0;runner.waitForIdleSync();Thread.sleep(250);
        if((Boolean)get(app,"inChat"))throw new AssertionError("A vertical drag incorrectly opened the room");
        main(() -> {for(int n=0;n<list.getChildCount();n++)if(list.getChildAt(n).isPressed())throw new AssertionError("Drag left a pressed row behind");if(list.isVerticalScrollBarEnabled() || list.isHorizontalScrollBarEnabled())throw new AssertionError("Native scrollbars remain enabled in the room list");});
    }
    private void verifyRefreshAnchor(ReplayActivity app) throws Exception {
        ListView list=(ListView)get(app,"roomList");android.widget.LinearLayout.LayoutParams params=(android.widget.LinearLayout.LayoutParams)list.getLayoutParams();
        int height=params.height;float weight=params.weight;
        try {
            main(() -> {params.height=Math.round(150*app.getResources().getDisplayMetrics().density);params.weight=0;list.setLayoutParams(params);});
            runner.waitForIdleSync();Thread.sleep(100);
            main(() -> list.setSelectionFromTop(2,-Math.round(17*app.getResources().getDisplayMetrics().density)));runner.waitForIdleSync();Thread.sleep(100);
            int first=list.getFirstVisiblePosition();View child=list.getChildAt(0);
            if(first<=0 || child==null)throw new AssertionError("Compact actual viewport did not scroll the real room list");
            String id=((ReplayData.Room)list.getAdapter().getItem(first)).id;int top=child.getTop();
            main(() -> {try{java.lang.reflect.Method draw=ReplayActivity.class.getDeclaredMethod("drawRoomList");draw.setAccessible(true);draw.invoke(app);}catch(Exception error){throw new AssertionError(error);}});
            runner.waitForIdleSync();Thread.sleep(100);
            View restored=list.getChildAt(0);String restoredId=((ReplayData.Room)list.getAdapter().getItem(list.getFirstVisiblePosition())).id;
            if(restored==null || !id.equals(restoredId) || restored.getTop()!=top)throw new AssertionError("Room refresh lost the visible room ID or pixel offset");
        } finally {main(() -> {params.height=height;params.weight=weight;list.setLayoutParams(params);});runner.waitForIdleSync();}
    }
    private void down(float x,float y){if(pointerDown!=0)throw new AssertionError("Unreleased test pointer");pointerDown=android.os.SystemClock.uptimeMillis();pointerX=x;pointerY=y;pointer(android.view.MotionEvent.ACTION_DOWN,x,y);}
    private void cancel(){if(pointerDown!=0){try{pointer(android.view.MotionEvent.ACTION_CANCEL,pointerX,pointerY);}finally{pointerDown=0;}}}
    private void pointer(int action,float x,float y){android.view.MotionEvent event=android.view.MotionEvent.obtain(pointerDown,android.os.SystemClock.uptimeMillis(),action,x,y,0);try{event.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);if(!runner.getUiAutomation().injectInputEvent(event,true))throw new AssertionError("Room pointer was rejected");}finally{event.recycle();}}
    private void save(Bitmap bitmap,String name) throws Exception {if(bitmap==null)throw new AssertionError("Missing actual room capture");try(FileOutputStream output=new FileOutputStream(new File(runner.getTargetContext().getCacheDir(),name))) {if(!bitmap.compress(Bitmap.CompressFormat.PNG,100,output))throw new AssertionError("Cannot save room capture");}}
    private static ImageView image(View view){if(view instanceof ImageView)return (ImageView)view;if(view instanceof ViewGroup)for(int n=0;n<((ViewGroup)view).getChildCount();n++){ImageView image=image(((ViewGroup)view).getChildAt(n));if(image!=null)return image;}return null;}
    private static String previewReport(View view,String expected){if(view instanceof android.widget.TextView && expected!=null && expected.equals(((android.widget.TextView)view).getText().toString())){android.widget.TextView text=(android.widget.TextView)view;android.text.Layout layout=text.getLayout();return "length="+expected.length()+"; newline="+expected.indexOf('\n')+"; width="+text.getWidth()+"; lines="+layout.getLineCount()+"; ellipsis="+layout.getEllipsisStart(0)+"/"+layout.getEllipsisCount(0)+"; end="+layout.getLineEnd(0)+"; break="+text.getBreakStrategy();}if(view instanceof ViewGroup)for(int n=0;n<((ViewGroup)view).getChildCount();n++){String found=previewReport(((ViewGroup)view).getChildAt(n),expected);if(found!=null)return found;}return null;}
    private void verifyNavigation(ReplayActivity app,ReplayOriginalRoomReference reference) throws Exception {
        long deadline=android.os.SystemClock.uptimeMillis()+20000;
        while((get(app,"data")==null || (Boolean)get(app,"importing")) && android.os.SystemClock.uptimeMillis()<deadline)Thread.sleep(50);
        if(get(app,"data")==null || (Boolean)get(app,"importing"))throw new AssertionError("Navigation archive did not become ready");
        int[] position={-1};
        main(() -> {ListView list=(ListView)get(app,"roomList");for(int n=0;n<list.getAdapter().getCount();n++)if(reference.room.id.equals(((ReplayData.Room)list.getAdapter().getItem(n)).id))position[0]=n;if(position[0]<0)throw new AssertionError("Navigation room missing");list.setSelection(position[0]);});
        View[] target={null};deadline=android.os.SystemClock.uptimeMillis()+5000;
        while(target[0]==null && android.os.SystemClock.uptimeMillis()<deadline) {main(() -> {ListView list=(ListView)get(app,"roomList");View row=list.getChildAt(position[0]-list.getFirstVisiblePosition());if(row!=null && row.isLaidOut() && row.getGlobalVisibleRect(new android.graphics.Rect()))target[0]=row;});if(target[0]==null)Thread.sleep(25);}
        if(target[0]==null)throw new AssertionError("Room row not visible for actual tap");
        main(() -> {ListView list=(ListView)get(app,"roomList");for(int n=0;n<list.getChildCount();n++)assertTimeFits(list.getChildAt(n));});
        runner.waitForIdleSync();Thread.sleep(600);tap(target[0]);
        deadline=android.os.SystemClock.uptimeMillis()+5000;
        while(!(Boolean)get(app,"inChat") && android.os.SystemClock.uptimeMillis()<deadline)Thread.sleep(25);
        main(() -> {
            if(!(Boolean)get(app,"inChat") || !reference.room.id.equals(((ReplayData.Room)get(app,"room")).id) || !reference.room.name.contentEquals(((android.widget.TextView)get(app,"title")).getText()))throw new AssertionError("Room tap did not enter its conversation");
            ListView messages=(ListView)get(app,"list");if(messages.isVerticalScrollBarEnabled() || messages.isHorizontalScrollBarEnabled())throw new AssertionError("Chat still displays an extra native scrollbar");
            ReplayClock.Frame frame=((ReplayState)get(app,"state")).roomFrame((ReplayData)get(app,"data"),reference.room.id);
            try(android.database.sqlite.SQLiteDatabase db=android.database.sqlite.SQLiteDatabase.openDatabase(new File(app.getFilesDir(),"replay/replay.db").getAbsolutePath(),null,android.database.sqlite.SQLiteDatabase.OPEN_READONLY)) {
                for(ReplayData.Message message:(java.util.List<ReplayData.Message>)get(app,"visible")) {
                    if(!reference.room.id.equals(message.roomId) || !frame.includes(message.day,message.second))throw new AssertionError("Conversation exposed a wrong room or future message");
                    try(android.database.Cursor cursor=db.rawQuery("SELECT 1 FROM messages WHERE id=? AND room_id=? AND sender_id=?",new String[]{""+message.id,reference.room.id,reference.room.sender})) {if(!cursor.moveToFirst())throw new AssertionError("Conversation exposed a non-owner message");}
                }
            }
        });
        tap((View)get(app,"backButton"));runner.waitForIdleSync();
        main(() -> {if((Boolean)get(app,"inChat") || ((View)get(app,"roomList")).getVisibility()!=View.VISIBLE || !"CHATS".contentEquals(((android.widget.TextView)get(app,"title")).getText()))throw new AssertionError("Header return did not restore the room list");});
    }
    private void tap(View view) {int[] location=new int[2];main(() -> view.getLocationOnScreen(location));tap(location[0]+view.getWidth()/2f,location[1]+view.getHeight()/2f);}
    private static void assertTimeFits(View view) {
        if(view instanceof android.widget.TextView) {
            android.widget.TextView text=(android.widget.TextView)view;
            float sp=text.getTextSize()/text.getResources().getDisplayMetrics().scaledDensity;
            if(sp==10 && text.getText().length()>0 && text.getWidth()<Math.ceil(text.getPaint().measureText(text.getText().toString())))throw new AssertionError("Actual ListView clipped a room time/date: width="+text.getWidth()+"; desired="+text.getPaint().measureText(text.getText().toString())+"; parent="+((View)text.getParent()).getWidth()+"; parent LP="+((View)text.getParent()).getLayoutParams().width+"; text length="+text.getText().length()+"; laidOut="+text.isLaidOut());
        }
        if(view instanceof ViewGroup)for(int n=0;n<((ViewGroup)view).getChildCount();n++)assertTimeFits(((ViewGroup)view).getChildAt(n));
    }
    private void tap(float x,float y) {long down=android.os.SystemClock.uptimeMillis();android.view.MotionEvent press=android.view.MotionEvent.obtain(down,down,android.view.MotionEvent.ACTION_DOWN,x,y,0),release=android.view.MotionEvent.obtain(down,down+50,android.view.MotionEvent.ACTION_UP,x,y,0);try {press.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);release.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);if(!runner.getUiAutomation().injectInputEvent(press,true) || !runner.getUiAutomation().injectInputEvent(release,true))throw new AssertionError("Room touch injection failed");runner.waitForIdleSync();android.os.SystemClock.sleep(android.view.ViewConfiguration.getPressedStateDuration()+50);}finally {press.recycle();release.recycle();}}
    private static Object get(Object owner,String name){try{Field field=owner.getClass().getDeclaredField(name);field.setAccessible(true);return field.get(owner);}catch(Exception error){throw new AssertionError(error);}}
    private void main(Runnable action){Throwable[] failure={null};runner.runOnMainSync(() -> {try{action.run();}catch(Throwable error){failure[0]=error;}});if(failure[0]!=null)throw new AssertionError(failure[0]);}
}
