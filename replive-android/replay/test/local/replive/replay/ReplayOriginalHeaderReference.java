package local.replive.replay;

import android.content.Context;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/** 直接挂载原聊天标题栏，输入来自当前真实房间。 */
final class ReplayOriginalHeaderReference {
    final ReplayData.Room room;
    private final Method render;
    private final Object back,calendar,menu,notification,settings;
    private final Object modifier;
    private final boolean notifications;
    ReplayOriginalHeaderReference(Context context,ClassLoader loader,int rank,boolean notifications) throws Exception {
        this.notifications=notifications;
        try(ReplayData data=new ReplayData(context)) {
            java.util.List<ReplayData.Room> rooms=data.rooms();
            if(rank<0 || rank>=rooms.size())throw new IllegalArgumentException("Header room rank is outside the actual archive");
            room=rooms.get(rank);
        }
        Class<?> action=loader.loadClass("nk0.a");Object unit=loader.loadClass("kotlin.a0").getField("a").get(null);
        java.lang.reflect.InvocationHandler callback=(proxy,method,args) -> {
            if(method.getDeclaringClass()==Object.class) {
                if("hashCode".equals(method.getName()))return System.identityHashCode(proxy);
                if("equals".equals(method.getName()))return proxy==args[0];
                return "OriginalHeaderCallback";
            }
            if(!"d".equals(method.getName()))throw new UnsupportedOperationException(method.toString());
            return unit;
        };
        back=Proxy.newProxyInstance(loader,new Class<?>[]{action},callback);
        calendar=Proxy.newProxyInstance(loader,new Class<?>[]{action},callback);
        menu=Proxy.newProxyInstance(loader,new Class<?>[]{action},callback);
        notification=Proxy.newProxyInstance(loader,new Class<?>[]{action},callback);
        settings=Proxy.newProxyInstance(loader,new Class<?>[]{action},callback);
        modifier=loader.loadClass("s1.m").getField("a").get(null);
        render=loader.loadClass("sv.p").getMethod("f",String.class,Boolean.class,Boolean.class,boolean.class,
                action,action,action,action,action,loader.loadClass("s1.p"),loader.loadClass("androidx.compose.runtime.t"),int.class);
    }
    void render(Object composer) throws Exception {
        render.invoke(null,room.name,Boolean.valueOf(notifications),Boolean.FALSE,true,back,calendar,menu,notification,settings,modifier,composer,0);
    }
}
