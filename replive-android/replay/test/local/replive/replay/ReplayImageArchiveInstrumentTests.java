package local.replive.replay;

import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.BitmapDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.ListView;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/** 主机只读元数据参考绑定真实文件；仅调整调试包时钟并在finally恢复。 */
final class ReplayImageArchiveInstrumentTests {
    private final Instrumentation runner;
    private ReplayActivity chat;
    private ReplayMediaActivity viewer;
    private int checks;
    ReplayImageArchiveInstrumentTests(Instrumentation runner){this.runner=runner;}
    String run(Bundle arguments) throws Exception {
        String name=arguments.getString("image_reference",""),digest=arguments.getString("image_reference_sha256","");
        if(!name.matches("image-reference-[0-9a-f]{32}\\.json") || !digest.matches("[0-9a-f]{64}"))throw new IllegalArgumentException("Invalid image reference identity");
        File reference=new File(runner.getTargetContext().getCacheDir(),name);
        SharedPreferences prefs=preferences("offline_replay"),reads=preferences("offline_replay.read"),source=preferences("offline_source");
        Map<String,?> saved=new HashMap<>(prefs.getAll()),savedReads=new HashMap<>(reads.getAll()),savedSource=new HashMap<>(source.getAll());
        boolean previousImport=ReplayAlarm.importing;check(!previousImport,"image checks require an idle importer");ReplayAlarm.importing=true;
        try(ReplayData data=new ReplayData(runner.getTargetContext());SQLiteDatabase db=SQLiteDatabase.openDatabase(new File(runner.getTargetContext().getFilesDir(),"replay/replay.db").getAbsolutePath(),null,SQLiteDatabase.OPEN_READONLY)) {
            check(reference.isFile() && reference.length()>0 && reference.length()<8*1024*1024 && digest.equals(hash(reference)),"private metadata reference SHA-256 matches the host");
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();try(FileInputStream input=new FileInputStream(reference)){byte[] buffer=new byte[65536];int n;while((n=input.read(buffer))!=-1)bytes.write(buffer,0,n);}
            JSONObject manifest=new JSONObject(bytes.toString("UTF-8"));JSONObject summary=manifest.getJSONObject("summary");JSONArray records=manifest.getJSONArray("records");
            check("replive-image-reference-v1".equals(manifest.getString("schema")) && data.version.equals(manifest.getString("data_version")) && summary.getInt("errors")==0,"metadata reference belongs to the active complete archive");
            check(records.length()>0 && records.length()==summary.getInt("selected"),"reference includes all selected image cases");
            try(Cursor count=db.rawQuery("SELECT COUNT(DISTINCT m.media_path) FROM messages m JOIN rooms r ON r.id=m.room_id WHERE m.type=2 AND m.sender_id=r.sender_id AND m.media_path<>''",null)){check(count.moveToFirst() && count.getInt(0)==summary.getInt("images"),"audited image population matches the real archive");}
            HashSet<String> paths=new HashSet<>();int rotated=0,longImages=0;JSONObject orientedCase=null,wideCase=null;
            for(int n=0;n<records.length();n++) {
                JSONObject record=records.getJSONObject(n);String path=record.getString("path");int width=record.getInt("width"),height=record.getInt("height"),orientation=record.getInt("orientation");
                ReplayData.requireMediaPath(path);check(paths.add(path) && width>0 && height>0 && orientation>=1 && orientation<=8,"image reference fields are valid and unique");
                try(Cursor row=db.rawQuery("SELECT m.id FROM messages m JOIN rooms r ON r.id=m.room_id WHERE m.id=? AND m.type=2 AND m.media_path=? AND m.sender_id=r.sender_id",new String[]{""+record.getLong("message_id"),path})){check(row.moveToFirst(),"referenced image is an actual owner message");}
                File file=data.media(path);String before=hash(file);check(before.equals(record.getString("sha256")),"device media bytes match the independent host reference");
                check(Math.max(1,ReplayImageDecoder.orientation(file))==orientation,"device EXIF matches the independent image metadata");
                for(int maximum:new int[]{512,900,2400}) {
                    Bitmap image=ReplayImageDecoder.decode(file,maximum);
                    try {int[] size=expected(record,maximum);check(image.getWidth()==size[0] && image.getHeight()==size[1] && image.getConfig()!=Bitmap.Config.HARDWARE,"actual decoder honors orientation, fit limit and readable pixels");}finally{image.recycle();}
                }
                Bitmap legacy=ReplayImageDecoder.decodeLegacy(file,64);
                try {int ow=orientation>=5?height:width,oh=orientation>=5?width:height;check(Math.max(legacy.getWidth(),legacy.getHeight())<=64 && Math.abs((long)legacy.getWidth()*oh-(long)legacy.getHeight()*ow)<=2L*Math.max(ow,oh),"legacy decoder keeps oriented aspect and bounded dimensions");}finally{legacy.recycle();}
                check(before.equals(hash(file)),"decoding does not rewrite image content");
                if(orientation!=1){rotated++;if(orientedCase==null && orientation>=5)orientedCase=record;}
                if(Math.max(width,height)/(double)Math.min(width,height)>4){longImages++;if(wideCase==null)wideCase=record;}
            }
            check(rotated==summary.getInt("non_normal") && longImages==summary.getInt("long_images"),"every audited rotation and wide-image case was checked");
            check(orientedCase!=null && wideCase!=null,"archive provides real oriented and wide images for viewer interaction");
            check(prefs.edit().putLong("anchor_day",ReplayClock.japanDay(System.currentTimeMillis())).putLong("offset_days",data.duration).putBoolean("loop",false).putLong("timeline_revision",prefs.getLong("timeline_revision",0)+1).commit(),"stable finished frame is prepared without changing device time");
            ReplayState state=new ReplayState(runner.getTargetContext());state.saveNotice(state.frame(data.duration));ReplayAlarm.importing=false;
            chat=(ReplayActivity)runner.startActivitySync(new Intent(runner.getTargetContext(),ReplayActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            await(() -> get(chat,"data")!=null && !(Boolean)get(chat,"importing") && (Boolean)get(chat,"resumed"),20000,"chat archive is ready");
            int index=0;
            for(JSONObject record:new JSONObject[]{orientedCase,wideCase}) {
                ReplayData.Message message=message(db,record.getLong("message_id"));ReplayClock.Frame frame=state.frame(data.duration);reads.edit().clear().commit();
                List<ReplayData.Message> prior=data.messages(message.roomId,frame,message,1);if(!prior.isEmpty())check(state.markRead(message.roomId,prior.get(0),frame),"read context is arranged before the real target image");
                openRoom(message.roomId);await(() -> chatImage(message.id)!=null && bitmap(chatImage(message.id))!=null,15000,"real oriented image is decoded in the chat row");
                main(() -> {int[] size=expected(record,900);Bitmap image=bitmap(chatImage(message.id));check(image.getWidth()==size[0] && image.getHeight()==size[1],"chat uses the same oriented bounded decoder");});
                long[] anchor=anchor();Instrumentation.ActivityMonitor monitor=runner.addMonitor(ReplayMediaActivity.class.getName(),null,false);
                try{tap(() -> chatImage(message.id));viewer=(ReplayMediaActivity)runner.waitForMonitorWithTimeout(monitor,10000);}finally{runner.removeMonitor(monitor);}
                check(viewer!=null,"actual chat image touch opens the local viewer");
                await(() -> viewerImage()!=null && viewer.hasWindowFocus(),20000,"real local viewer image is visible");
                main(() -> {int[] size=expected(record,Math.min(2400,Math.max(viewer.getResources().getDisplayMetrics().widthPixels,viewer.getResources().getDisplayMetrics().heightPixels)));Bitmap image=bitmap(viewerImage());check(image.getWidth()==size[0] && image.getHeight()==size[1],"viewer preserves oriented dimensions without upscaling");RectF area=picture();check(area.left>=-.5f && area.top>=-.5f && area.right<=viewerImage().getWidth()+.5f && area.bottom<=viewerImage().getHeight()+.5f,"initial image fit keeps the entire photo visible");});
                capture("image-display-viewer-"+index+".png");gestures();
                tap(() -> find(viewer.getWindow().getDecorView(),"閉じる"));
                await(() -> (Boolean)get(chat,"resumed") && !(Boolean)get(chat,"importing") && chat.hasWindowFocus(),15000,"viewer close returns to the same chat");viewer=null;
                await(() -> java.util.Arrays.equals(anchor,anchorNow()),5000,"oriented image return preserves exact chat reading position");
                tap(() -> (View)get(chat,"backButton"));await(() -> !(Boolean)get(chat,"inChat"),5000,"chat header returns to rooms");index++;
            }
            return "Replay image display: "+checks+" checks passed; reference images="+records.length()+"; oriented="+rotated+"; wide="+longImages+"; native decodes="+(records.length()*3)+"; real viewer double-tap, pan, pinch and return; preferences restored";
        } finally {
            try {if(viewer!=null)main(viewer::finish);if(chat!=null)main(chat::finish);runner.waitForIdleSync();}
            finally {ReplayOriginalMessageComparison.restore(prefs,saved);ReplayOriginalMessageComparison.restore(reads,savedReads);ReplayAlarm.importing=previousImport;ReplayAlarm.reschedule(runner.getTargetContext());if(!saved.equals(prefs.getAll()) || !savedReads.equals(reads.getAll()) || !savedSource.equals(source.getAll()))throw new AssertionError("Image tests changed active preferences");if(reference.exists() && !reference.delete())throw new AssertionError("Cannot remove private image reference");}
        }
    }
    private void gestures() throws Exception {
        doubleTap();await(() -> (Float)get(viewerImage(),"zoom")>1,5000,"actual double tap zooms the photo");
        float[] before={0,0};main(() -> {before[0]=(Float)get(viewerImage(),"translationX");before[1]=(Float)get(viewerImage(),"translationY");});
        Rect[] bounds={null};main(() -> bounds[0]=bounds(viewerImage()));Rect rect=bounds[0];float x=rect.centerX(),y=rect.centerY();long down=SystemClock.uptimeMillis();pointer(down,MotionEvent.ACTION_DOWN,x,y);
        for(int n=1;n<=10;n++){SystemClock.sleep(25);pointer(down,MotionEvent.ACTION_MOVE,x+rect.width()*.14f*n/10,y+rect.height()*.13f*n/10);}pointer(down,MotionEvent.ACTION_UP,x+rect.width()*.14f,y+rect.height()*.13f);runner.waitForIdleSync();
        main(() -> {ImageView image=viewerImage();check((Float)get(image,"translationX")!=before[0] || (Float)get(image,"translationY")!=before[1],"actual drag moves the zoomed image");checkBounds();});
        doubleTap();await(() -> (Float)get(viewerImage(),"zoom")==1f,5000,"second double tap resets the photo fit");
        pinch(rect);await(() -> (Float)get(viewerImage(),"zoom")>1,5000,"actual two-finger gesture zooms the photo");main(this::checkBounds);
    }
    private void checkBounds(){ImageView view=viewerImage();RectF area=picture();check((area.width()<=view.getWidth()+1?area.left>=-.5f && area.right<=view.getWidth()+.5f:area.left<=.5f && area.right>=view.getWidth()-.5f) && (area.height()<=view.getHeight()+1?area.top>=-.5f && area.bottom<=view.getHeight()+.5f:area.top<=.5f && area.bottom>=view.getHeight()-.5f),"pan and scale stay inside the image edges");}
    private RectF picture(){ImageView view=viewerImage();Bitmap image=bitmap(view);RectF area=new RectF(0,0,image.getWidth(),image.getHeight());view.getImageMatrix().mapRect(area);return area;}
    private void doubleTap() throws Exception {SystemClock.sleep(android.view.ViewConfiguration.getDoubleTapTimeout()+30);Rect[] rect={null};main(() -> rect[0]=bounds(viewerImage()));for(int n=0;n<2;n++){long down=SystemClock.uptimeMillis();pointer(down,MotionEvent.ACTION_DOWN,rect[0].centerX(),rect[0].centerY());SystemClock.sleep(35);pointer(down,MotionEvent.ACTION_UP,rect[0].centerX(),rect[0].centerY());if(n==0)SystemClock.sleep(60);}runner.waitForIdleSync();}
    private void pinch(Rect rect) {
        float y=rect.centerY(),center=rect.centerX(),half=rect.width()*.10f;long down=SystemClock.uptimeMillis();pointer(down,MotionEvent.ACTION_DOWN,center-half,y);
        multi(down,MotionEvent.ACTION_POINTER_DOWN | 1<<MotionEvent.ACTION_POINTER_INDEX_SHIFT,center-half,center+half,y);
        for(int n=1;n<=10;n++){SystemClock.sleep(30);half=rect.width()*(.10f+.20f*n/10);multi(down,MotionEvent.ACTION_MOVE,center-half,center+half,y);}
        multi(down,MotionEvent.ACTION_POINTER_UP | 1<<MotionEvent.ACTION_POINTER_INDEX_SHIFT,center-half,center+half,y);pointer(down,MotionEvent.ACTION_UP,center-half,y);runner.waitForIdleSync();
    }
    private void multi(long down,int action,float left,float right,float y) {MotionEvent.PointerProperties[] props=new MotionEvent.PointerProperties[2];MotionEvent.PointerCoords[] coords=new MotionEvent.PointerCoords[2];for(int n=0;n<2;n++){props[n]=new MotionEvent.PointerProperties();props[n].id=n;props[n].toolType=MotionEvent.TOOL_TYPE_FINGER;coords[n]=new MotionEvent.PointerCoords();coords[n].x=n==0?left:right;coords[n].y=y;coords[n].pressure=1;coords[n].size=1;}MotionEvent event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,2,props,coords,0,0,1,1,0,0,InputDevice.SOURCE_TOUCHSCREEN,0);inject(event);}
    private void openRoom(String room) throws Exception {int[] target={-1};main(() -> {ListView list=(ListView)get(chat,"roomList");for(int n=0;n<list.getCount();n++)if(room.equals(((ReplayData.Room)list.getAdapter().getItem(n)).id))target[0]=n;if(target[0]>=0)list.setSelection(target[0]);});check(target[0]>=0,"real room exists");await(() -> {ListView list=(ListView)get(chat,"roomList");View row=list.getChildAt(target[0]-list.getFirstVisiblePosition());return row!=null && row.isLaidOut();},5000,"real room is visible");tap(() -> {ListView list=(ListView)get(chat,"roomList");return list.getChildAt(target[0]-list.getFirstVisiblePosition());});await(() -> (Boolean)get(chat,"inChat") && room.equals(((ReplayData.Room)get(chat,"room")).id),5000,"room tap opens the actual conversation");}
    private ImageView chatImage(long id){List<ReplayData.Message> visible=(List<ReplayData.Message>)get(chat,"visible");ListView list=(ListView)get(chat,"list");for(int n=0;n<visible.size();n++)if(visible.get(n).id==id){View row=list.getChildAt(n-list.getFirstVisiblePosition());return row==null?null:taggedImage(row,visible.get(n).media);}return null;}
    private static ImageView taggedImage(View view,String tag){if(view instanceof ImageView && tag.equals(view.getTag()))return (ImageView)view;if(view instanceof ViewGroup)for(int n=0;n<((ViewGroup)view).getChildCount();n++){ImageView found=taggedImage(((ViewGroup)view).getChildAt(n),tag);if(found!=null)return found;}return null;}
    private ImageView viewerImage(){if(viewer==null)return null;ViewGroup content=(ViewGroup)get(viewer,"content");if(content.getChildCount()==1 && content.getChildAt(0) instanceof ImageView){ImageView image=(ImageView)content.getChildAt(0);if(image.getWidth()>0 && image.getHeight()>0 && bitmap(image)!=null)return image;}return null;}
    private static Bitmap bitmap(ImageView image){return image!=null && image.getDrawable() instanceof BitmapDrawable?((BitmapDrawable)image.getDrawable()).getBitmap():null;}
    private static int[] expected(JSONObject record,int maximum){try{int width=record.getInt("width"),height=record.getInt("height");double scale=Math.min(1d,maximum/(double)Math.max(width,height));int w=Math.max(1,(int)Math.round(width*scale)),h=Math.max(1,(int)Math.round(height*scale));return record.getInt("orientation")>=5?new int[]{h,w}:new int[]{w,h};}catch(Exception error){throw new AssertionError(error);}}
    private ReplayData.Message message(SQLiteDatabase db,long id){try(Cursor c=db.rawQuery("SELECT id,room_id,type,content,media_path,day,second FROM messages WHERE id=?",new String[]{""+id})){if(!c.moveToFirst())throw new AssertionError("Reference message missing");ReplayData.Message m=new ReplayData.Message();m.id=c.getLong(0);m.roomId=c.getString(1);m.type=c.getInt(2);m.content=c.getString(3);m.media=c.getString(4);m.day=c.getInt(5);m.second=c.getInt(6);return m;}}
    private long[] anchor(){long[][] value={null};main(() -> value[0]=anchorNow());return value[0];}
    private long[] anchorNow(){ListView list=(ListView)get(chat,"list");List<ReplayData.Message> visible=(List<ReplayData.Message>)get(chat,"visible");return new long[]{visible.get(list.getFirstVisiblePosition()).id,list.getChildAt(0).getTop()};}
    private interface Target{View get();}
    private void tap(Target target) throws Exception {runner.waitForIdleSync();Rect[] rect={null};main(() -> rect[0]=bounds(target.get()));long down=SystemClock.uptimeMillis();pointer(down,MotionEvent.ACTION_DOWN,rect[0].centerX(),rect[0].centerY());SystemClock.sleep(40);pointer(down,MotionEvent.ACTION_UP,rect[0].centerX(),rect[0].centerY());SystemClock.sleep(android.view.ViewConfiguration.getPressedStateDuration()+50);runner.waitForIdleSync();}
    private static Rect bounds(View view){Rect rect=new Rect();if(view==null || !view.isShown() || !view.isLaidOut() || !view.getLocalVisibleRect(rect) || rect.isEmpty())throw new AssertionError("Image control is not visible");int[] xy=new int[2];view.getLocationOnScreen(xy);rect.offset(xy[0],xy[1]);return rect;}
    private static View find(View view,String description){if(view.getContentDescription()!=null && description.contentEquals(view.getContentDescription()))return view;if(view instanceof ViewGroup)for(int n=0;n<((ViewGroup)view).getChildCount();n++){View result=find(((ViewGroup)view).getChildAt(n),description);if(result!=null)return result;}return null;}
    private void pointer(long down,int action,float x,float y){MotionEvent event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,y,0);event.setSource(InputDevice.SOURCE_TOUCHSCREEN);inject(event);}
    private void inject(MotionEvent event){try{if(!runner.getUiAutomation().injectInputEvent(event,true))throw new AssertionError("Image gesture injection failed");}finally{event.recycle();}}
    private interface Ready{boolean get();}
    private void await(Ready ready,long timeout,String message) throws Exception {long end=SystemClock.uptimeMillis()+timeout;while(SystemClock.uptimeMillis()<end){boolean[] result={false};main(() -> result[0]=ready.get());if(result[0]){checks++;return;}Thread.sleep(30);}throw new AssertionError(message);}
    private void capture(String name) throws Exception {
        long end=SystemClock.uptimeMillis()+20000;int consecutive=0;
        while(SystemClock.uptimeMillis()<end) {
            Bitmap screen=runner.getUiAutomation().takeScreenshot();boolean[] matches={false};
            if(screen!=null)try {
                main(() -> {
                    ImageView view=viewerImage();if(view==null)return;Bitmap source=bitmap(view);RectF area=picture();int[] xy=new int[2];view.getLocationOnScreen(xy);int checked=0,similar=0;
                    for(float y:new float[]{.15f,.3f,.5f,.7f,.85f})for(float x:new float[]{.15f,.3f,.5f,.7f,.85f}) {
                        int sx=Math.round(xy[0]+area.left+x*area.width()),sy=Math.round(xy[1]+area.top+y*area.height());
                        if(sx<0 || sy<xy[1]+view.getHeight()*.15f || sx>=screen.getWidth() || sy>=xy[1]+view.getHeight()*.85f || sy>=screen.getHeight())continue;
                        int actual=screen.getPixel(sx,sy),expected=source.getPixel(Math.min(source.getWidth()-1,(int)(source.getWidth()*x)),Math.min(source.getHeight()-1,(int)(source.getHeight()*y)));checked++;
                        if(Math.abs(android.graphics.Color.red(actual)-android.graphics.Color.red(expected))<45 && Math.abs(android.graphics.Color.green(actual)-android.graphics.Color.green(expected))<45 && Math.abs(android.graphics.Color.blue(actual)-android.graphics.Color.blue(expected))<45)similar++;
                    }
                    matches[0]=checked>=10 && similar>=Math.ceil(checked*.8);
                });
                consecutive=matches[0]?consecutive+1:0;
                if(consecutive>=2) {
                    check(true,"two actual screen frames contain the decoded local image");
                    try(FileOutputStream output=new FileOutputStream(new File(runner.getTargetContext().getCacheDir(),name))){if(!screen.compress(Bitmap.CompressFormat.PNG,100,output))throw new AssertionError("Cannot save viewer screenshot");}return;
                }
            }finally{screen.recycle();}
            SystemClock.sleep(80);
        }
        throw new AssertionError("Decoded local image did not appear in actual screen pixels");
    }
    private SharedPreferences preferences(String name){return runner.getTargetContext().getSharedPreferences(name,0);}
    private static String hash(File file) throws Exception {MessageDigest digest=MessageDigest.getInstance("SHA-256");try(FileInputStream input=new FileInputStream(file)){byte[] buffer=new byte[65536];int n;while((n=input.read(buffer))!=-1)digest.update(buffer,0,n);}StringBuilder value=new StringBuilder();for(byte b:digest.digest())value.append(String.format(java.util.Locale.ROOT,"%02x",b&255));return value.toString();}
    private static Object get(Object owner,String name){try{Field field=owner.getClass().getDeclaredField(name);field.setAccessible(true);return field.get(owner);}catch(Exception error){throw new AssertionError(error);}}
    private void check(boolean value,String message){if(!value)throw new AssertionError(message);checks++;}
    private void main(Runnable action){Throwable[] error={null};runner.runOnMainSync(() -> {try{action.run();}catch(Throwable failure){error[0]=failure;}});if(error[0]!=null)throw new AssertionError(error[0]);}
}
