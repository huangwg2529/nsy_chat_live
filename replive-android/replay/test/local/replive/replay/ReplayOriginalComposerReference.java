package local.replive.replay;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/** 原普通聊天的空输入区域；所有业务回调隔离，不发送消息。 */
final class ReplayOriginalComposerReference {
    private final Method state,render;
    private final Object action,send;
    ReplayOriginalComposerReference(ClassLoader loader) throws Exception {
        Class<?> zero=loader.loadClass("nk0.a"),one=loader.loadClass("nk0.l"),composer=loader.loadClass("androidx.compose.runtime.t");
        Object unit=loader.loadClass("kotlin.a0").getField("a").get(null);
        java.lang.reflect.InvocationHandler handler=(proxy,method,args) -> {
            if(method.getDeclaringClass()==Object.class){if("hashCode".equals(method.getName()))return System.identityHashCode(proxy);if("equals".equals(method.getName()))return proxy==args[0];return "OriginalComposerCallback";}
            return unit;
        };
        action=Proxy.newProxyInstance(loader,new Class<?>[]{zero},handler);send=Proxy.newProxyInstance(loader,new Class<?>[]{one},handler);
        state=loader.loadClass("android.support.v4.media.session.b").getMethod("G",int.class,String.class,boolean.class,zero,composer,int.class,int.class);
        render=loader.loadClass("yo.g").getMethod("d",loader.loadClass("ko.e"),boolean.class,boolean.class,one,zero,loader.loadClass("s1.p"),String.class,
                loader.loadClass("s1.f"),zero,boolean.class,zero,zero,composer,int.class,int.class);
    }
    void render(Object composer) throws Exception {
        Object empty=state.invoke(null,100,null,true,action,composer,384,2);
        render.invoke(null,empty,false,true,send,action,null,null,null,null,true,action,null,composer,0,3040);
    }
}
