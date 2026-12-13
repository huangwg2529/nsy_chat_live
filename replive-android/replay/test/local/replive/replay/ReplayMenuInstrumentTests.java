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
import android.widget.ListView;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;

/** 实际聊天菜单与原组件比较，偏好恢复；源存档只读。 */
final class ReplayMenuInstrumentTests {
    private final Instrumentation runner;
    private ReplayActivity chat;
    private ReplayMenuActivity menu;
    private ReplayGalleryActivity gallery;
    private ReplayMediaActivity viewer;
    private ReplayOriginalReferenceActivity original;
    private int checks;
    ReplayMenuInstrumentTests(Instrumentation runner){this.runner=runner;}
    String run(boolean header) throws Exception {
        SharedPreferences prefs=runner.getTargetContext().getSharedPreferences("offline_replay",0),reads=runner.getTargetContext().getSharedPreferences("offline_replay.read",0);
        Map<String,?> saved=new HashMap<>(prefs.getAll()),savedReads=new HashMap<>(reads.getAll());ReplayRoomTestState rooms=new ReplayRoomTestState(runner.getTargetContext());Bitmap expected=null,actual=null;
        Instrumentation.ActivityMonitor menuMonitor=runner.addMonitor(ReplayMenuActivity.class.getName(),null,false),galleryMonitor=runner.addMonitor(ReplayGalleryActivity.class.getName(),null,false);
        try(ReplayData data=new ReplayData(runner.getTargetContext())) {
            runner.getUiAutomation();original=(ReplayOriginalReferenceActivity)runner.startActivitySync(new Intent(runner.getTargetContext(),ReplayOriginalReferenceActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("menu_reference",true).putExtra("menu_header",header));
            await(() -> {if(original.failure!=null)throw new AssertionError("Original menu failed",original.failure);return original.compositions>0 && original.compose.getHeight()>0;},20000,"original menu component is mounted");
            runner.waitForIdleSync();Thread.sleep(650);Rect[] reference={null};main(() -> {reference[0]=bounds(original.compose);try{String semantics=original.semantics();check(semantics.contains(header?original.menuReference.room.name:"アルバム"),"original component exposes the correct title");if(!header)check(semantics.contains("写真・動画がありません"),"original empty media label is present");}catch(Exception error){throw new AssertionError(error);}});
            String roomId=original.menuReference.room.id;new ReplayState(runner.getTargetContext()).forRoom(data,roomId).seek(data,0);
            expected=runner.getUiAutomation().takeScreenshot();save(expected,"original-menu-"+header+".png");main(original::finish);runner.waitForIdleSync();
            chat=(ReplayActivity)runner.startActivitySync(new Intent(runner.getTargetContext(),ReplayActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));await(() -> get(chat,"data")!=null && !(Boolean)get(chat,"importing") && (Boolean)get(chat,"resumed"),20000,"real archive is ready");
            int[] index={-1};main(() -> {ListView list=(ListView)get(chat,"roomList");for(int n=0;n<list.getCount();n++)if(roomId.equals(((ReplayData.Room)list.getAdapter().getItem(n)).id))index[0]=n;check(index[0]>=0,"real reference room exists");list.setSelection(index[0]);});await(() -> roomRow(index[0])!=null && roomRow(index[0]).isLaidOut(),5000,"actual room row is visible");tap(() -> roomRow(index[0]));await(() -> (Boolean)get(chat,"inChat") && roomId.equals(((ReplayData.Room)get(chat,"room")).id),5000,"actual room touch enters chat");
            tap(() -> (View)get(chat,"menuButton"));menu=(ReplayMenuActivity)runner.waitForMonitorWithTimeout(menuMonitor,10000);check(menu!=null,"actual header opens the independent menu");await(menu::hasWindowFocus,5000,"menu has focus");await(() -> ((ViewGroup)get(menu,"previews")).getChildCount()>0,10000,"actual media preview has loaded");runner.waitForIdleSync();Thread.sleep(500);
            Rect[] nativeBounds={null},nativeHeader={null},album={null};main(() -> {ViewGroup content=menu.findViewById(android.R.id.content),root=(ViewGroup)content.getChildAt(0);nativeHeader[0]=bounds(root.getChildAt(0));View title=find(root,"アルバム");album[0]=bounds(title);if(header)nativeBounds[0]=nativeHeader[0];else {Rect preview=bounds((View)get(menu,"previews"));nativeBounds[0]=new Rect(0,album[0].top,menu.getResources().getDisplayMetrics().widthPixels,preview.bottom+dp(12));}});
            actual=runner.getUiAutomation().takeScreenshot();save(actual,"native-menu-"+header+".png");
            main(() -> {check(find(menu.getWindow().getDecorView(),original.menuReference.room.name)!=null,"actual menu preserves the room title");View empty=find(menu.getWindow().getDecorView(),"写真・動画がありません");check(empty!=null && empty.isShown(),"actual empty media label is visible");});
            int width=Math.min(reference[0].width(),nativeBounds[0].width()),height=Math.min(reference[0].height(),nativeBounds[0].height());
            int different=0;for(int y=0;y<height;y++)for(int x=0;x<width;x++)if(expected.getPixel(reference[0].left+x,reference[0].top+y)!=actual.getPixel(nativeBounds[0].left+x,nativeBounds[0].top+y))different++;
            tap(() -> find(menu.getWindow().getDecorView(),"写真・動画がありません"));gallery=(ReplayGalleryActivity)runner.waitForMonitorWithTimeout(galleryMonitor,10000);check(gallery!=null,"actual empty preview opens the local gallery");await(gallery::hasWindowFocus,5000,"empty preview gallery is visible");checkEmptyGallery(roomId);
            tap(() -> find(gallery.getWindow().getDecorView(),"戻る"));await(menu::hasWindowFocus,10000,"empty preview back returns to menu");
            galleryMonitor=runner.addMonitor(ReplayGalleryActivity.class.getName(),null,false);
            tap(() -> find(menu.getWindow().getDecorView(),"アルバム"));gallery=(ReplayGalleryActivity)runner.waitForMonitorWithTimeout(galleryMonitor,10000);check(gallery!=null,"actual album row opens the local gallery");await(gallery::hasWindowFocus,5000,"empty local gallery is visible");
            checkEmptyGallery(roomId);
            tap(() -> find(gallery.getWindow().getDecorView(),"戻る"));await(menu::hasWindowFocus,10000,"gallery back returns to the menu");tap(() -> find(menu.getWindow().getDecorView(),"戻る"));await(() -> chat.hasWindowFocus() && (Boolean)get(chat,"inChat"),10000,"menu back returns to the same conversation");
            check(roomId.equals(((ReplayData.Room)get(chat,"room")).id),"return preserves the same room");
            filledPreview(data,roomId);
            return "Replay menu: "+checks+" checks passed; header="+header+"; visual diagnostics only: overlap pixels="+width*height+", different="+different+", original="+reference[0]+", native="+nativeBounds[0]+"; real empty/filled media; actual chat/menu/album/viewer/back; preferences restored";
        } finally {
            try{if(original!=null)main(original::finish);if(viewer!=null)main(viewer::finish);if(gallery!=null)main(gallery::finish);if(menu!=null)main(menu::finish);if(chat!=null)main(chat::finish);runner.waitForIdleSync();runner.removeMonitor(menuMonitor);runner.removeMonitor(galleryMonitor);}
            finally{if(expected!=null)expected.recycle();if(actual!=null)actual.recycle();ReplayOriginalMessageComparison.restore(prefs,saved);ReplayOriginalMessageComparison.restore(reads,savedReads);rooms.close();if(!saved.equals(prefs.getAll()) || !savedReads.equals(reads.getAll()))throw new AssertionError("Menu test changed preferences");ReplayAlarm.reschedule(runner.getTargetContext());}
        }
    }
    private void filledPreview(ReplayData data,String roomId) throws Exception {
        ReplayState own=new ReplayState(runner.getTargetContext()).forRoom(data,roomId);own.seek(data,data.room(roomId).duration-1);
        ReplayClock.Frame frame=own.frame(data.room(roomId).duration);ReplayData.Message selected=null,before=null;
        while(selected==null){java.util.List<ReplayData.Message> page=data.messages(roomId,frame,before,80);if(page.isEmpty())break;for(ReplayData.Message message:page)if(message.type==2 || message.type==3){selected=message;break;}before=page.get(page.size()-1);}
        check(selected!=null,"real reference room has due media on its last day");final ReplayData.Message expected=selected;
        Instrumentation.ActivityMonitor menus=runner.addMonitor(ReplayMenuActivity.class.getName(),null,false),viewers=runner.addMonitor(ReplayMediaActivity.class.getName(),null,false);
        try {
            tap(() -> (View)get(chat,"menuButton"));menu=(ReplayMenuActivity)runner.waitForMonitorWithTimeout(menus,10000);check(menu!=null,"chat reopens filled menu");await(menu::hasWindowFocus,5000,"filled menu has focus");
            await(() -> {ViewGroup previews=(ViewGroup)get(menu,"previews");return previews.getChildCount()==4 && ((ViewGroup)previews.getChildAt(0)).getChildCount()>0;},10000,"actual filled preview is loaded");
            await(() -> {ViewGroup previews=(ViewGroup)get(menu,"previews");android.widget.ImageView image=(android.widget.ImageView)((ViewGroup)previews.getChildAt(0)).getChildAt(0);return image.getDrawable() instanceof android.graphics.drawable.BitmapDrawable;},15000,"local media thumbnail is decoded");
            main(() -> check(!((View)get(menu,"emptyPreview")).isShown(),"empty label does not cover actual media"));
            tap(() -> ((ViewGroup)get(menu,"previews")).getChildAt(0));viewer=(ReplayMediaActivity)runner.waitForMonitorWithTimeout(viewers,10000);check(viewer!=null,"actual preview opens local viewer");await(viewer::hasWindowFocus,5000,"preview viewer has focus");
            check(viewer.getIntent().getLongExtra("message_id",-1)==expected.id && expected.media.equals(viewer.getIntent().getStringExtra("path")),"preview opens the newest due media, not a hardcoded resource");
            await(() -> {if(expected.type==3){ReplayVideoView video=(ReplayVideoView)get(viewer,"video");return video!=null && video.isPlaying() && video.getCurrentPosition()>100;}ViewGroup content=(ViewGroup)get(viewer,"content");for(int n=0;n<content.getChildCount();n++)if(content.getChildAt(n) instanceof android.widget.ImageView && ((android.widget.ImageView)content.getChildAt(n)).getDrawable() instanceof android.graphics.drawable.BitmapDrawable)return true;return false;},15000,"menu media is displayed or playing");
            tap(() -> find(viewer.getWindow().getDecorView(),"閉じる"));await(menu::hasWindowFocus,10000,"viewer back returns to filled menu");tap(() -> find(menu.getWindow().getDecorView(),"戻る"));await(() -> chat.hasWindowFocus() && (Boolean)get(chat,"inChat"),10000,"filled menu returns to conversation");
        } finally {runner.removeMonitor(menus);runner.removeMonitor(viewers);}
    }
    private void checkEmptyGallery(String roomId) throws Exception {
        await(() -> !(Boolean)get(gallery,"loading"),10000,"gallery query is complete");
        main(() -> {check(roomId.equals(get(gallery,"roomId")),"gallery belongs to the selected room");check(((java.util.List<?>)get(gallery,"items")).isEmpty(),"gallery does not expose future media");TextView empty=(TextView)get(gallery,"empty");check(empty.isShown() && "写真・動画がありません".contentEquals(empty.getText()),"gallery shows the original empty-media text");});
    }
    private int dp(int value){return Math.round(value*menu.getResources().getDisplayMetrics().density);}
    private View roomRow(int index){ListView list=(ListView)get(chat,"roomList");return list.getChildAt(index-list.getFirstVisiblePosition());}
    private interface Target{View get();}
    private void tap(Target target) throws Exception {runner.waitForIdleSync();Rect[] rect={null};await(() -> {View view=target.get();if(view==null || !view.isShown() || !view.isLaidOut())return false;rect[0]=bounds(view);return !rect[0].isEmpty();},5000,"actual touch target is visible");long down=SystemClock.uptimeMillis();for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}){MotionEvent event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,rect[0].centerX(),rect[0].centerY(),0);try{event.setSource(InputDevice.SOURCE_TOUCHSCREEN);if(!runner.getUiAutomation().injectInputEvent(event,true))throw new AssertionError("Menu pointer injection failed");}finally{event.recycle();}SystemClock.sleep(80);}runner.waitForIdleSync();}
    private static View find(View view,String label){if(view.getContentDescription()!=null && label.contentEquals(view.getContentDescription()))return view;if(view instanceof TextView && label.contentEquals(((TextView)view).getText()))return view;if(view instanceof ViewGroup)for(int n=0;n<((ViewGroup)view).getChildCount();n++){View found=find(((ViewGroup)view).getChildAt(n),label);if(found!=null)return found;}return null;}
    private static Rect bounds(View view){int[] xy=new int[2];view.getLocationOnScreen(xy);return new Rect(xy[0],xy[1],xy[0]+view.getWidth(),xy[1]+view.getHeight());}
    private interface Ready{boolean get();}
    private void await(Ready ready,long timeout,String message) throws Exception{long end=SystemClock.uptimeMillis()+timeout;while(SystemClock.uptimeMillis()<end){boolean[] value={false};main(() -> value[0]=ready.get());if(value[0]){checks++;return;}Thread.sleep(25);}throw new AssertionError(message);}
    private void main(Runnable action){Throwable[] error={null};runner.runOnMainSync(() -> {try{action.run();}catch(Throwable failure){error[0]=failure;}});if(error[0]!=null)throw new AssertionError(error[0]);}
    private void check(boolean value,String message){if(!value)throw new AssertionError(message);checks++;}
    private static Object get(Object owner,String name){try{Field field=owner.getClass().getDeclaredField(name);field.setAccessible(true);return field.get(owner);}catch(Exception error){throw new AssertionError(error);}}
    private void save(Bitmap bitmap,String name) throws Exception {if(bitmap==null)throw new AssertionError("Menu screenshot unavailable");try(FileOutputStream output=new FileOutputStream(new File(runner.getTargetContext().getCacheDir(),name))){if(!bitmap.compress(Bitmap.CompressFormat.PNG,100,output))throw new AssertionError("Cannot save menu screenshot");}}
}
