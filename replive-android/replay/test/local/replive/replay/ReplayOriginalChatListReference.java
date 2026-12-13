package local.replive.replay;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Collections;

/** 直接渲染原消息列表，不启动业务状态或原Application。 */
final class ReplayOriginalChatListReference {
    private final Object callback,pairedCallback;
    private final Method render,state;
    private final Object room;
    private final java.util.List<?> items;
    ReplayOriginalChatListReference(ClassLoader loader) throws Exception {this(loader,null,Collections.emptyList());}
    ReplayOriginalChatListReference(ClassLoader loader,Object room,java.util.List<?> items) throws Exception {
        this.room=room;this.items=items;
        Class<?> composer=loader.loadClass("androidx.compose.runtime.t"),one=loader.loadClass("nk0.l"),two=loader.loadClass("nk0.o");
        Object unit=loader.loadClass("kotlin.a0").getField("a").get(null);
        java.lang.reflect.InvocationHandler handler=(proxy,method,args) -> {
            if(method.getDeclaringClass()==Object.class) {
                if(method.getName().equals("hashCode"))return System.identityHashCode(proxy);
                if(method.getName().equals("equals"))return proxy==args[0];
                return "OriginalChatCallback";
            }
            return unit;
        };
        callback=Proxy.newProxyInstance(loader,new Class<?>[]{one},handler);pairedCallback=Proxy.newProxyInstance(loader,new Class<?>[]{two},handler);
        state=loader.loadClass("f0.c0").getMethod("a",int.class,composer,int.class);
        render=loader.loadClass("ew.j1").getMethod("b",loader.loadClass("com.replive.replive.kmm.feature.chat.data.model.ChatRoomModel"),java.util.List.class,
                loader.loadClass("un0.p"),one,one,two,two,two,one,one,one,one,one,one,loader.loadClass("s1.p"),loader.loadClass("f0.z"),composer,int.class);
    }
    void render(Object composer) throws Exception {
        Object listState=state.invoke(null,0,composer,3);
        render.invoke(null,room,items,null,callback,callback,pairedCallback,pairedCallback,pairedCallback,
                callback,callback,callback,callback,callback,callback,null,listState,composer,0);
    }
}
