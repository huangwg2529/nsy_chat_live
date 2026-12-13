package local.replive.replay;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.lang.reflect.Field;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;

/** 只损坏私有媒体缓存，原目录只读；结束时恢复缓存和重放状态。 */
final class ReplayMediaRecoveryInstrumentTests {
    private final Instrumentation runner;
    private final Context context;
    private final List<Activity> activities=new ArrayList<>();
    private final Map<File,File> backups=new HashMap<>();
    private ReplayActivity chat;
    private ReplayMenuActivity menu;
    private ReplayGalleryActivity gallery;
    private ReplayMediaActivity viewer;
    private int checks;
    ReplayMediaRecoveryInstrumentTests(Instrumentation runner){this.runner=runner;context=runner.getTargetContext();}
    String run() throws Exception {
        SharedPreferences prefs=preferences("offline_replay"),reads=preferences("offline_replay.read"),source=preferences("offline_source");
        Map<String,?> saved=new HashMap<>(prefs.getAll()),savedReads=new HashMap<>(reads.getAll()),savedSource=new HashMap<>(source.getAll());
        ReplayRoomTestState roomStates=new ReplayRoomTestState(context);
        boolean previousImport=ReplayAlarm.importing;check(!previousImport,"media recovery requires an idle importer");
        File root=new File(context.getCacheDir(),"media-recovery-"+UUID.randomUUID());check(root.mkdir(),"owned private backup directory is created");
        File database=new File(context.getFilesDir(),"replay/replay.db");String originalDatabase=hash(database),originalSource=sourceHash("sqlite.db");
        try(ReplayData data=new ReplayData(context);SQLiteDatabase db=SQLiteDatabase.openDatabase(database.getAbsolutePath(),null,SQLiteDatabase.OPEN_READONLY)) {
            check(prefs.edit().putLong("anchor_day",ReplayClock.japanDay(System.currentTimeMillis())).putLong("offset_days",data.duration).putBoolean("loop",false).putLong("timeline_revision",prefs.getLong("timeline_revision",0)+1).commit(),"stable finished replay frame commits");
            roomStates.finishAll(data);ReplayState rootState=new ReplayState(context);
            for(int type:new int[]{2,3}) {
                ReplayData.Message message=select(db,type);message.day-=data.room(message.roomId).firstDay;ReplayState state=rootState.forRoom(data,message.roomId);String expected=sourceHash(message.media);File cached=data.media(message.media);owned(cached);
                SAFSource.Entry entry=SAFSource.find(context,SAFSource.selected(context),message.media);
                check(entry.size==cached.length() && entry.modified>0 && expected.equals(hash(cached)),"source bytes and reliable metadata match the real private media cache");
                File backup=new File(root,"original-"+type);copy(cached,backup);backups.put(cached,backup);
                try(RandomAccessFile shortened=new RandomAccessFile(cached,"rw")){shortened.setLength(7);shortened.getFD().sync();}
                check(expected.equals(hash(data.media(message.media))),"truncated private cache transparently reloads despite unchanged source metadata");
                corrupt(cached);
                check(!expected.equals(hash(data.media(message.media))),"same-length private cache corruption reaches the actual decoder, not a fake source");
                check(preferences(ReplayState.roomPreferences("offline_replay",message.roomId)+".read").edit().clear().commit(),"test read context commits");ReplayClock.Frame frame=state.frame(data.room(message.roomId).duration);List<ReplayData.Message> before=data.messages(message.roomId,frame,message,1);
                if(!before.isEmpty())check(state.markRead(message.roomId,before.get(0),frame),"genuine preceding message arranges the first unread media");
                chat=(ReplayActivity)start(ReplayActivity.class,null);readyChat();openRoom(message.roomId);
                await(() -> chatMedia(message)!=null && rowError(message),15000,"actual chat row reports the corrupt local media");
                long[] anchor=chatAnchor();openViewer(() -> chatMedia(message));recoverViewer(message,type==2?"image-chat":"video-chat");closeViewer(chat);
                await(() -> healthyChatMedia(message) && !rowError(message),15000,"returning chat reloads the failed thumbnail and clears its error");
                await(() -> java.util.Arrays.equals(anchor,chatAnchorNow()),5000,"chat retry return preserves its first message and pixel offset");
                check(expected.equals(hash(cached)),"viewer retry recovered exact original bytes from the read-only source");
                corrupt(cached);
                Instrumentation.ActivityMonitor menuMonitor=runner.addMonitor(ReplayMenuActivity.class.getName(),null,false);
                try{tap(() -> (View)get(chat,"menuButton"));menu=(ReplayMenuActivity)runner.waitForMonitorWithTimeout(menuMonitor,10000);check(menu!=null,"actual chat menu opens");activities.add(menu);}finally{runner.removeMonitor(menuMonitor);}
                await(menu::hasWindowFocus,10000,"menu is visible");Instrumentation.ActivityMonitor albumMonitor=runner.addMonitor(ReplayGalleryActivity.class.getName(),null,false);
                try{tap(() -> text(menu.getWindow().getDecorView(),"アルバム"));gallery=(ReplayGalleryActivity)runner.waitForMonitorWithTimeout(albumMonitor,10000);check(gallery!=null,"actual album entry opens the gallery");activities.add(gallery);}finally{runner.removeMonitor(albumMonitor);}
                await(() -> !(Boolean)get(gallery,"loading") && gallery.hasWindowFocus(),15000,"actual gallery data is ready");
                showTile(message);await(() -> tile(message)!=null && hasText(tile(message),error(type)),15000,"real gallery tile reports cache decoding failure");long[] gridAnchor=gridAnchor();
                int thumbnailGeneration=(Integer)get(gallery,"thumbnailGeneration");
                openViewer(() -> tile(message));recoverViewer(message,type==2?"image-album":"video-album");closeViewer(gallery);
                check((Integer)get(gallery,"thumbnailGeneration")>thumbnailGeneration,"real album resume invalidates older thumbnail task generations");
                await(() -> tile(message)!=null && picture(tile(message))!=null && !hasText(tile(message),error(type)),15000,"gallery return retries its failed tile instead of retaining the old failure");
                await(() -> java.util.Arrays.equals(gridAnchor,gridAnchorNow()),5000,"gallery retry return preserves exact grid position");
                check(expected.equals(hash(cached)),"album retry also restores the original local bytes");
                owned(cached);check(cached.delete(),"only the app-private cache file is removed for the missing-cache case");
                openViewer(() -> tile(message));healthyViewer(message);closeViewer(gallery);
                check(expected.equals(hash(cached)),"a missing private cache transparently reloads the exact original media");
                await(() -> java.util.Arrays.equals(gridAnchor,gridAnchorNow()),5000,"missing-cache return preserves the album grid");
                tap(() -> described(gallery.getWindow().getDecorView(),"戻る"));await(menu::hasWindowFocus,10000,"album back returns to its menu");
                tap(() -> described(menu.getWindow().getDecorView(),"戻る"));readyChat();
                check(expected.equals(sourceHash(message.media)),"all original media bytes remain unchanged");
                finish(chat);chat=null;gallery=null;menu=null;
            }
            check(originalDatabase.equals(hash(database)) && originalSource.equals(sourceHash("sqlite.db")),"canonical and original SQLite bytes remain unchanged");
            check(savedSource.equals(source.getAll()),"source selection and metadata remain unchanged");
            return "Replay media recovery: "+checks+" checks passed; actual image/video chat and album failures, retry, missing cache and return; source bytes unchanged; preferences restored";
        } finally {
            ReplayAlarm.importing=true;
            try {
                for(int n=activities.size()-1;n>=0;n--)finish(activities.get(n));
                for(Map.Entry<File,File> entry:backups.entrySet()){owned(entry.getKey());copy(entry.getValue(),entry.getKey());if(!hash(entry.getValue()).equals(hash(entry.getKey())))throw new AssertionError("Private cache backup restore mismatch");}
                for(File backup:backups.values())if(!backup.delete())throw new AssertionError("Cannot remove owned backup");if(!root.delete())throw new AssertionError("Cannot remove owned backup directory");
            } finally {
                ReplayOriginalMessageComparison.restore(prefs,saved);ReplayOriginalMessageComparison.restore(reads,savedReads);roomStates.close();ReplayAlarm.importing=previousImport;ReplayAlarm.reschedule(context);
                if(!saved.equals(prefs.getAll()) || !savedReads.equals(reads.getAll()) || !savedSource.equals(source.getAll()))throw new AssertionError("Media recovery changed active preferences");
            }
        }
    }
    private void recoverViewer(ReplayData.Message message,String name) throws Exception {
        await(() -> hasText(viewer.getWindow().getDecorView(),error(message.type)),15000,"actual viewer reports the corrupt media without staying black");capture("media-recovery-"+name+"-error.png");
        tap(() -> described(viewer.getWindow().getDecorView(),"再読み込み"));healthyViewer(message);capture("media-recovery-"+name+"-ready.png");
    }
    private void healthyViewer(ReplayData.Message message) throws Exception {
        await(() -> {if(message.type==2){ViewGroup content=(ViewGroup)get(viewer,"content");return content.getChildCount()==1 && content.getChildAt(0) instanceof ImageView && picture(content.getChildAt(0))!=null;}ReplayVideoView video=(ReplayVideoView)get(viewer,"video");return video!=null && video.isPlaying() && video.getCurrentPosition()>100 && varied(video.getBitmap(48,48));},20000,"retried local image is decoded or actual video frame/playhead advances");
        main(() -> check(!hasText(viewer.getWindow().getDecorView(),error(message.type)),"successful media display removes the failure label"));
    }
    private void closeViewer(Activity parent) throws Exception {ReplayMediaActivity closing=viewer;tap(() -> described(closing.getWindow().getDecorView(),"閉じる"));await(() -> closing.isDestroyed() && parent.hasWindowFocus(),15000,"actual close returns to the originating page");if(parent==chat)readyChat();viewer=null;}
    private void openViewer(Target target) throws Exception {Instrumentation.ActivityMonitor monitor=runner.addMonitor(ReplayMediaActivity.class.getName(),null,false);try{tap(target);viewer=(ReplayMediaActivity)runner.waitForMonitorWithTimeout(monitor,10000);check(viewer!=null,"actual media touch opens the local viewer");activities.add(viewer);}finally{runner.removeMonitor(monitor);}await(viewer::hasWindowFocus,10000,"viewer has focus");}
    private void showTile(ReplayData.Message message) throws Exception {int[] position={-1};main(() -> {List<ReplayData.Message> items=(List<ReplayData.Message>)get(gallery,"items");for(int n=0;n<items.size();n++)if(items.get(n).id==message.id)position[0]=n;if(position[0]>=0)((GridView)get(gallery,"grid")).setSelection(position[0]);});check(position[0]>=0,"actual gallery contains the original media message");await(() -> tile(message)!=null && tile(message).isLaidOut(),10000,"requested real tile is in the viewport");}
    private View tile(ReplayData.Message message){List<ReplayData.Message> items=(List<ReplayData.Message>)get(gallery,"items");GridView grid=(GridView)get(gallery,"grid");for(int n=0;n<items.size();n++)if(items.get(n).id==message.id)return grid.getChildAt(n-grid.getFirstVisiblePosition());return null;}
    private View chatMedia(ReplayData.Message message){ImageView image=tagged((View)get(chat,"list"),message.type==2?message.media:"video:"+message.media);return image==null?null:message.type==2?image:(View)image.getParent();}
    private boolean healthyChatMedia(ReplayData.Message message){ImageView image=tagged((View)get(chat,"list"),message.type==2?message.media:"video:"+message.media);return image!=null && picture(image)!=null;}
    private boolean rowError(ReplayData.Message message){List<ReplayData.Message> messages=(List<ReplayData.Message>)get(chat,"visible");ListView list=(ListView)get(chat,"list");for(int n=0;n<messages.size();n++)if(messages.get(n).id==message.id){View row=list.getChildAt(n-list.getFirstVisiblePosition());return row!=null && hasText(row,error(message.type));}return false;}
    private void openRoom(String room) throws Exception {int[] position={-1};main(() -> {ListView list=(ListView)get(chat,"roomList");for(int n=0;n<list.getCount();n++)if(room.equals(((ReplayData.Room)list.getAdapter().getItem(n)).id))position[0]=n;if(position[0]>=0)list.setSelection(position[0]);});check(position[0]>=0,"source room exists");await(() -> {ListView list=(ListView)get(chat,"roomList");View row=list.getChildAt(position[0]-list.getFirstVisiblePosition());return row!=null && row.isLaidOut();},5000,"source room is laid out");tap(() -> {ListView list=(ListView)get(chat,"roomList");return list.getChildAt(position[0]-list.getFirstVisiblePosition());});await(() -> (Boolean)get(chat,"inChat") && room.equals(((ReplayData.Room)get(chat,"room")).id),5000,"actual room touch opens the source conversation");}
    private ReplayData.Message select(SQLiteDatabase db,int type){try(Cursor c=db.rawQuery("SELECT m.id,m.room_id,m.media_path,m.day,m.second FROM messages m JOIN rooms r ON r.id=m.room_id WHERE m.sender_id=r.sender_id AND m.type=? AND m.media_path<>'' ORDER BY m.day,m.second,m.id LIMIT 1",new String[]{""+type})){check(c.moveToFirst(),"real archive has requested owner media");ReplayData.Message message=new ReplayData.Message();message.id=c.getLong(0);message.roomId=c.getString(1);message.media=c.getString(2);message.day=c.getInt(3);message.second=c.getInt(4);message.type=type;return message;}}
    private void readyChat() throws Exception {await(() -> (Boolean)get(chat,"resumed") && !(Boolean)get(chat,"importing") && get(chat,"data")!=null && chat.hasWindowFocus(),20000,"chat source refresh has completed");}
    private long[] chatAnchor(){long[][] value={null};main(() -> value[0]=chatAnchorNow());return value[0];}
    private long[] chatAnchorNow(){ListView list=(ListView)get(chat,"list");List<ReplayData.Message> items=(List<ReplayData.Message>)get(chat,"visible");return new long[]{items.get(list.getFirstVisiblePosition()).id,list.getChildAt(0).getTop()};}
    private long[] gridAnchor(){long[][] value={null};main(() -> value[0]=gridAnchorNow());return value[0];}
    private long[] gridAnchorNow(){GridView grid=(GridView)get(gallery,"grid");return new long[]{grid.getFirstVisiblePosition(),grid.getChildAt(0).getTop()};}
    private Activity start(Class<? extends Activity> type,Intent extras){Intent intent=new Intent(context,type).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);if(extras!=null)intent.putExtras(extras);Activity activity=runner.startActivitySync(intent);activities.add(activity);return activity;}
    private void finish(Activity activity) throws Exception {if(!activity.isDestroyed())main(activity::finish);await(activity::isDestroyed,10000,"test page is destroyed");String executor=activity instanceof ReplayActivity?"mediaPool":activity instanceof ReplayMediaActivity?"worker":"workers";ExecutorService workers=(ExecutorService)get(activity,executor);await(workers::isTerminated,15000,"media workers terminate before private cache restoration");}
    private void owned(File file) throws Exception {File base=new File(context.getCacheDir(),"source-media").getCanonicalFile();if(!file.getCanonicalPath().startsWith(base.getPath()+File.separator))throw new AssertionError("Fault injection escaped app-private media cache");}
    private void corrupt(File file) throws Exception {owned(file);long size=file.length();check(size>256,"real media cache is nonempty");try(RandomAccessFile output=new RandomAccessFile(file,"rw")){output.setLength(0);output.write(new byte[256]);output.setLength(size);output.getFD().sync();}}
    private String sourceHash(String path) throws Exception {SAFSource.Entry entry=SAFSource.find(context,SAFSource.selected(context),path);try(InputStream input=context.getContentResolver().openInputStream(entry.uri)){if(input==null)throw new AssertionError("Original source unavailable");return digest(input,null);}}
    private static String hash(File file) throws Exception {try(InputStream input=new FileInputStream(file)){return digest(input,null);}}
    private static void copy(File from,File to) throws Exception {if(!to.getParentFile().isDirectory() && !to.getParentFile().mkdirs())throw new AssertionError("Cannot create owned cache parent");try(InputStream input=new FileInputStream(from)){digest(input,to);}}
    private static String digest(InputStream input,File target) throws Exception {MessageDigest digest=MessageDigest.getInstance("SHA-256");try(FileOutputStream output=target==null?null:new FileOutputStream(target)){byte[] buffer=new byte[65536];int count;while((count=input.read(buffer))!=-1){digest.update(buffer,0,count);if(output!=null)output.write(buffer,0,count);}if(output!=null)output.getFD().sync();}StringBuilder value=new StringBuilder();for(byte b:digest.digest())value.append(String.format(java.util.Locale.ROOT,"%02x",b&255));return value.toString();}
    private static String error(int type){return type==3?"動画の読み込みに失敗しました":"画像の読み込みに失敗しました";}
    private static ImageView tagged(View view,String tag){if(view instanceof ImageView && tag.equals(view.getTag()))return (ImageView)view;if(view instanceof ViewGroup)for(int n=0;n<((ViewGroup)view).getChildCount();n++){ImageView found=tagged(((ViewGroup)view).getChildAt(n),tag);if(found!=null)return found;}return null;}
    private static Bitmap picture(View view){if(view instanceof ImageView && ((ImageView)view).getDrawable() instanceof BitmapDrawable)return ((BitmapDrawable)((ImageView)view).getDrawable()).getBitmap();if(view instanceof ViewGroup)for(int n=0;n<((ViewGroup)view).getChildCount();n++){Bitmap bitmap=picture(((ViewGroup)view).getChildAt(n));if(bitmap!=null)return bitmap;}return null;}
    private static boolean varied(Bitmap bitmap){if(bitmap==null)return false;try{java.util.HashSet<Integer> colors=new java.util.HashSet<>();for(int y=0;y<bitmap.getHeight();y+=4)for(int x=0;x<bitmap.getWidth();x+=4)colors.add(bitmap.getPixel(x,y));return colors.size()>8;}finally{bitmap.recycle();}}
    private static View described(View root,String name){if(name.contentEquals(root.getContentDescription()==null?"":root.getContentDescription()))return root;if(root instanceof ViewGroup)for(int n=0;n<((ViewGroup)root).getChildCount();n++){View found=described(((ViewGroup)root).getChildAt(n),name);if(found!=null)return found;}return null;}
    private static View text(View root,String name){if(root instanceof TextView && name.contentEquals(((TextView)root).getText()))return root;if(root instanceof ViewGroup)for(int n=0;n<((ViewGroup)root).getChildCount();n++){View found=text(((ViewGroup)root).getChildAt(n),name);if(found!=null)return found;}return null;}
    private static boolean hasText(View root,String name){View found=text(root,name);return found!=null && found.isShown();}
    private interface Target{View get();}
    private void tap(Target target) throws Exception {Rect[] rect={null};main(() -> {View view=target.get();rect[0]=new Rect();if(view==null || !view.isShown() || !view.getLocalVisibleRect(rect[0]) || rect[0].isEmpty())throw new AssertionError("Media recovery control has no visible touch area");int[] xy=new int[2];view.getLocationOnScreen(xy);rect[0].offset(xy[0],xy[1]);});long down=SystemClock.uptimeMillis();for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}){MotionEvent event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,rect[0].centerX(),rect[0].centerY(),0);event.setSource(InputDevice.SOURCE_TOUCHSCREEN);try{if(!runner.getUiAutomation().injectInputEvent(event,true))throw new AssertionError("Media touch injection failed");}finally{event.recycle();}SystemClock.sleep(45);}SystemClock.sleep(android.view.ViewConfiguration.getPressedStateDuration()+60);runner.waitForIdleSync();}
    private void capture(String name) throws Exception {SystemClock.sleep(300);Bitmap bitmap=runner.getUiAutomation().takeScreenshot();check(bitmap!=null,"real media recovery screenshot exists");try(FileOutputStream output=new FileOutputStream(new File(context.getCacheDir(),name))){if(!bitmap.compress(Bitmap.CompressFormat.PNG,100,output))throw new AssertionError("Cannot save media recovery screen");}finally{bitmap.recycle();}}
    private SharedPreferences preferences(String name){return context.getSharedPreferences(name,0);}
    private static Object get(Object owner,String name){try{Field field=owner.getClass().getDeclaredField(name);field.setAccessible(true);return field.get(owner);}catch(Exception error){throw new AssertionError(error);}}
    private interface Ready{boolean get();}
    private void await(Ready ready,long timeout,String message) throws Exception {long end=SystemClock.elapsedRealtime()+timeout;while(SystemClock.elapsedRealtime()<end){boolean[] result={false};main(() -> result[0]=ready.get());if(result[0]){checks++;return;}Thread.sleep(30);}throw new AssertionError(message);}
    private void main(Runnable action){Throwable[] error={null};runner.runOnMainSync(() -> {try{action.run();}catch(Throwable failure){error[0]=failure;}});if(error[0]!=null)throw new AssertionError(error[0]);}
    private void check(boolean value,String message){if(!value)throw new AssertionError(message);checks++;}
}
