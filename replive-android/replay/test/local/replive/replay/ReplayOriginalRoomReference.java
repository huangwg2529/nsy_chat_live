package local.replive.replay;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.File;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/** 原房间行与离线行共享真实输入；日期使用用户确认的重放映射。 */
final class ReplayOriginalRoomReference {
    final ReplayData.Room room;
    final ReplayClock.Frame frame;
    final String preview,time;
    final long unread;
    final boolean empty,read;
    private final ClassLoader loader;
    private final Object click,right,modifier;
    private final String image;
    private final Method render,wrap;
    volatile int clicks;
    ReplayOriginalRoomReference(Context context,ClassLoader loader,android.content.Intent options) throws Exception {
        boolean empty=options.getBooleanExtra("empty_room",false),early=options.getBooleanExtra("early_room",false);
        int rank=options.getIntExtra("room_rank",0),previewType=options.getIntExtra("preview_type",0);
        if(rank<0 || rank>99) throw new IllegalArgumentException("Invalid room rank");
        if(previewType<0 || previewType>3)throw new IllegalArgumentException("Invalid preview type");
        this.loader=loader;this.empty=empty;read=options.getBooleanExtra("read_room",false);
        long now=System.currentTimeMillis();int second=(int)(Math.floorMod(now+ReplayClock.JST_MS,ReplayClock.DAY_MS)/1000),messageSecond;
        if(second>86340)throw new IllegalStateException("Room comparison must not cross the JST date boundary");
        try(ReplayData data=new ReplayData(context)) {
            if(empty) {
                frame=new ReplayClock.Frame(0,second,0,false);ReplayData.Room chosen=null;int position=0;
                for(ReplayData.Room candidate:data.rooms()) if(!candidate.avatar.isEmpty() && data.messages(candidate.id,new ReplayClock.Frame(0,second+30,0,false),null,1).isEmpty()) { if(position++==rank) {chosen=candidate;break;} }
                if(chosen==null) throw new IllegalStateException("No empty real room at this first-day cutoff");
                room=chosen;preview=null;time=null;unread=0;messageSecond=0;
            } else {
                try(SQLiteDatabase db=SQLiteDatabase.openDatabase(new File(context.getFilesDir(),"replay/replay.db").getAbsolutePath(),null,SQLiteDatabase.OPEN_READONLY);
                    Cursor c=db.rawQuery("SELECT m.room_id,m.day FROM messages m JOIN rooms r ON r.id=m.room_id WHERE m.sender_id=r.sender_id AND r.avatar_path<>'' AND (CAST(? AS INTEGER)=0 OR m.type=?) AND m.second<=? AND NOT EXISTS(SELECT 1 FROM messages n WHERE n.room_id=m.room_id AND n.day=m.day AND n.sender_id=r.sender_id AND n.second<=? AND (n.second>m.second OR(n.second=m.second AND n.id>m.id))) AND NOT EXISTS(SELECT 1 FROM messages n WHERE n.room_id=m.room_id AND n.day=m.day AND n.sender_id=r.sender_id AND n.second>? AND n.second<=?) ORDER BY m.day "+(early?"ASC":"DESC")+",m.second DESC,m.id DESC LIMIT 1 OFFSET ?",new String[]{""+previewType,""+previewType,""+second,""+second,""+second,""+Math.min(86399,second+30),""+rank})) {
                    if(!c.moveToFirst()) throw new IllegalStateException("No stable real room candidate before the current JST time");
                    String id=c.getString(0);ReplayData.Room chosen=null;for(ReplayData.Room candidate:data.rooms())if(id.equals(candidate.id))chosen=candidate;
                    if(chosen==null)throw new IllegalStateException("Room metadata missing");room=chosen;frame=new ReplayClock.Frame(c.getInt(1)-room.firstDay,second,0,false);
                }
                ReplayData.Message last=data.messages(room.id,frame,null,1).get(0);
                if(last.day!=frame.day)throw new AssertionError("Room reference must use a message on the current mapped date");
                preview=last.content!=null && !last.content.isEmpty()?last.content:last.type==2?"写真を送信しました":last.type==3?"動画を送信しました":"";
                time=String.format(java.util.Locale.ROOT,"%d:%02d",last.second/3600,last.second/60%60);
                messageSecond=last.second;
                unread=read?0:data.unread(room.id,frame,null).count;
            }
            image=android.net.Uri.fromFile(data.media(room.avatar)).toString();
        }
        Object instant=time==null?null:type("un0.p").getConstructor(java.time.Instant.class).newInstance(java.time.Instant.ofEpochMilli(ReplayClock.japanDay(now)*ReplayClock.DAY_MS-ReplayClock.JST_MS+messageSecond*1000L));
        Class<?> modelType=type("com.replive.replive.kmm.feature.chat.data.model.ChatRoomListItemModel");
        Object model=modelType.getConstructor(String.class,String.class,String.class,String.class,boolean.class,type("un0.p"),long.class,boolean.class,boolean.class).newInstance(room.id,room.sender,room.name,image,false,null,(long)frame.day+1,true,false);
        right=type("ew.w").getConstructor(type("un0.p"),modelType,long.class).newInstance(instant,model,unread);
        Object unit=type("kotlin.a0").getField("a").get(null);
        click=Proxy.newProxyInstance(loader,new Class<?>[]{type("nk0.a")},(proxy,method,args) -> {
            if(method.getDeclaringClass()==Object.class) { if("hashCode".equals(method.getName()))return System.identityHashCode(proxy);if("equals".equals(method.getName()))return proxy==args[0];return "OriginalRoomClick"; }
            clicks++;return unit;
        });
        modifier=type("s1.m").getField("a").get(null);
        render=type("cp.a").getMethod("e",String.class,String.class,String.class,type("nk0.a"),type("s1.p"),type("nk0.p"),type("androidx.compose.runtime.t"),int.class,int.class);
        wrap=type("l1.i").getMethod("e",int.class,type("androidx.compose.runtime.t"),type("kotlin.e"));
    }
    void render(Object composer) throws Exception { render.invoke(null,image,room.name,preview,click,modifier,wrap.invoke(null,1351791070,composer,right),composer,221184,0); }
    android.graphics.Bitmap avatar() throws Exception { return ReplayOriginalMessageReference.cachedAvatar(loader); }
    private Class<?> type(String name) throws ClassNotFoundException { return loader.loadClass(name); }
}
