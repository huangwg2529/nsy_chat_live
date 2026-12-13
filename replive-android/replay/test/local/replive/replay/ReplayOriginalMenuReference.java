package local.replive.replay;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.File;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Collections;

/** 使用真实无媒体首日前缀，直接运行原菜单标题或相册入口。 */
final class ReplayOriginalMenuReference {
    final ReplayData.Room room;
    final boolean header;
    private final Object callback;
    private final Method render;
    ReplayOriginalMenuReference(Context context,ClassLoader loader,boolean header) throws Exception {
        this.header=header;ReplayData.Room selected=null;int second=(int)(Math.floorMod(System.currentTimeMillis()+ReplayClock.JST_MS,ReplayClock.DAY_MS)/1000);
        try(ReplayData data=new ReplayData(context);SQLiteDatabase db=SQLiteDatabase.openDatabase(new File(context.getFilesDir(),"replay/replay.db").getAbsolutePath(),null,SQLiteDatabase.OPEN_READONLY)) {
            for(ReplayData.Room candidate:data.rooms())try(Cursor found=db.rawQuery("SELECT 1 FROM messages WHERE room_id=? AND sender_id=? AND type IN(2,3) AND(day<? OR(day=? AND second<=?)) LIMIT 1",new String[]{candidate.id,candidate.sender,""+candidate.firstDay,""+candidate.firstDay,""+second})) {if(!found.moveToFirst()){selected=candidate;break;}}
        }
        if(selected==null)throw new IllegalStateException("Archive has no naturally empty first-day media prefix at the actual JST time");room=selected;
        Class<?> action=loader.loadClass(header?"nk0.a":"nk0.l");Object unit=loader.loadClass("kotlin.a0").getField("a").get(null);
        callback=Proxy.newProxyInstance(loader,new Class<?>[]{action},(proxy,method,args) -> {if(method.getDeclaringClass()==Object.class){if("hashCode".equals(method.getName()))return System.identityHashCode(proxy);if("equals".equals(method.getName()))return proxy==args[0];return "OriginalMenuCallback";}return unit;});
        render=loader.loadClass("cw.d").getMethod(header?"e":"a",header?String.class:java.util.List.class,action,loader.loadClass("androidx.compose.runtime.t"),int.class);
    }
    void render(Object composer) throws Exception {render.invoke(null,header?room.name:Collections.emptyList(),callback,composer,0);}
}
