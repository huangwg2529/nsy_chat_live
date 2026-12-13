package local.replive.replay;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.ApplicationInfo;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import java.io.File;
import java.io.FileInputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.security.MessageDigest;

/** 原 APK 的隔离渲染宿主，仅编入调试包。 */
public final class ReplayOriginalReferenceActivity extends Activity {
    private static final String PACKAGE = "com.replive.replive.kmm.android";
    private static final String SHA = "c54179067c94e39a2c4f857a3ecaf47426b496b15b01d512cb1149cb48ff90cd";
    View compose;
    volatile Throwable failure;
    volatile int compositions;
    ReplayOriginalMessageReference message;
    ReplayOriginalRoomReference roomReference;
    ReplayOriginalChatListReference emptyChat;
    ReplayOriginalShortChatReference shortChat;
    ReplayOriginalHeaderReference header;
    ReplayOriginalComposerReference composerReference;
    ReplayOriginalMenuReference menuReference;
    android.graphics.Bitmap originalHeart;
    private ClassLoader loader;
    private Object lifecycle;
    private Object registry;
    private Method event;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        try { mount(); } catch (Throwable error) { failure = error; }
    }

    private void mount() throws Exception {
        ApplicationInfo original = getPackageManager().getApplicationInfo(PACKAGE, 0);
        if (!SHA.equals(sha256(new File(original.sourceDir)))) throw new SecurityException("Installed reference is not analyzed 4.8.1 APK");
        loader = new dalvik.system.DexClassLoader(original.sourceDir, getCodeCacheDir().getAbsolutePath(), null, getClassLoader());
        Context resources = createPackageContext(PACKAGE, 0);
        Context context = new ContextWrapper(resources) {
            @Override public Context getApplicationContext() { return this; }
            @Override public ClassLoader getClassLoader() { return loader; }
            @Override public Object getSystemService(String name) {
                // 系统通知查询使用宿主UID，资源和组件仍来自原包。
                return Context.NOTIFICATION_SERVICE.equals(name)?ReplayOriginalReferenceActivity.this.getSystemService(name):super.getSystemService(name);
            }
            @Override public void registerComponentCallbacks(android.content.ComponentCallbacks callback) { ReplayOriginalReferenceActivity.this.getApplication().registerComponentCallbacks(callback); }
            @Override public void unregisterComponentCallbacks(android.content.ComponentCallbacks callback) { ReplayOriginalReferenceActivity.this.getApplication().unregisterComponentCallbacks(callback); }
        };
        Class<?> ownerType = type("r9.f");
        Object owner = Proxy.newProxyInstance(loader, new Class<?>[]{ownerType}, (proxy, method, args) -> {
            switch (method.getName()) {
                case "getLifecycle": return lifecycle;
                case "getSavedStateRegistry": return registry;
                case "hashCode": return System.identityHashCode(proxy);
                case "equals": return proxy == args[0];
                case "toString": return "OfflineOriginalReferenceOwner";
                default: throw new UnsupportedOperationException(method.toString());
            }
        });
        lifecycle = type("androidx.lifecycle.b0").getConstructor(type("androidx.lifecycle.z"), boolean.class).newInstance(owner, true);
        event = lifecycle.getClass().getMethod("f", type("androidx.lifecycle.r"));
        Object attach = type("q0.d").getConstructor(int.class, Object.class).newInstance(7, owner);
        Object delegate = type("t9.a").getConstructor(ownerType, type("q0.d")).newInstance(owner, attach);
        Object controller = type("r9.e").getConstructor(type("t9.a")).newInstance(delegate);
        registry = controller.getClass().getField("b").get(controller);
        controller.getClass().getMethod("a", Bundle.class).invoke(controller, (Object)null);
        signal("ON_CREATE");
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(243, 243, 243));
        if(getIntent().getBooleanExtra("empty_chat_reference",false)) {emptyChat=new ReplayOriginalChatListReference(loader);root.setBackgroundColor(0xfff0f0f0);}
        if(getIntent().getBooleanExtra("short_chat_reference",false)) {shortChat=new ReplayOriginalShortChatReference(this,loader,getIntent());root.setBackgroundColor(0xfff0f0f0);}
        if(getIntent().getBooleanExtra("header_reference",false))header=new ReplayOriginalHeaderReference(this,loader,getIntent().getIntExtra("header_rank",0),getIntent().getBooleanExtra("header_notifications",false));
        if(getIntent().getBooleanExtra("composer_reference",false))composerReference=new ReplayOriginalComposerReference(loader);
        if(getIntent().getBooleanExtra("menu_reference",false)){menuReference=new ReplayOriginalMenuReference(this,loader,getIntent().getBooleanExtra("menu_header",false));root.setBackgroundColor(Color.WHITE);}
        for (String tag : new String[]{"view_tree_lifecycle_owner", "view_tree_saved_state_registry_owner"}) {
            int id = resources.getResources().getIdentifier(tag, "id", PACKAGE);
            if (id == 0) throw new IllegalStateException("Missing original owner tag: " + tag);
            root.setTag(id, owner);
            getWindow().getDecorView().setTag(id, owner);
        }
        compose = (View)type("t2.h1").getConstructor(Context.class).newInstance(context);
        if (getIntent().getBooleanExtra("message_reference", false)) message = new ReplayOriginalMessageReference(this, loader, getIntent().getIntExtra("message_rank", 0));
        if (getIntent().getBooleanExtra("room_reference", false)) roomReference = new ReplayOriginalRoomReference(this, loader, getIntent());
        Method day = type("xo.l").getMethod("m", int.class, int.class, long.class, type("androidx.compose.runtime.t"), type("s1.p"));
        Object unit = type("kotlin.a0").getField("a").get(null);
        Object content = Proxy.newProxyInstance(loader, new Class<?>[]{type("nk0.o")}, (proxy, method, args) -> {
            if (!"u".equals(method.getName())) throw new UnsupportedOperationException(method.toString());
            try { if(menuReference!=null)menuReference.render(args[0]);else if(composerReference!=null)composerReference.render(args[0]);else if(header!=null)header.render(args[0]);else if(shortChat!=null)shortChat.render(args[0]);else if(emptyChat!=null)emptyChat.render(args[0]);else if(roomReference!=null) roomReference.render(args[0]); else if (message == null) day.invoke(null, 0, 2, getIntent().getLongExtra("reference_day",545), args[0], null); else message.render(args[0]); compositions++; }
            catch (Throwable error) { failure = error; throw error; }
            return unit;
        });
        compose.getClass().getMethod("setContent", type("nk0.o")).invoke(compose, content);
        if (message != null) { int padding = Math.round(8 * getResources().getDisplayMetrics().density); compose.setPadding(padding, 0, padding, 0); }
        root.addView(compose, new FrameLayout.LayoutParams(message == null && roomReference==null && emptyChat==null && shortChat==null && header==null && composerReference==null && menuReference==null ? -2 : -1, shortChat!=null?getIntent().getIntExtra("viewport_height",-1):emptyChat==null?-2:-1, composerReference!=null?Gravity.BOTTOM:menuReference!=null || header!=null?Gravity.TOP:Gravity.CENTER));
        setContentView(root);
    }

    private Class<?> type(String name) throws ClassNotFoundException { return loader.loadClass(name); }
    float dayPhase(int milliseconds) throws Exception {
        Object wrapper=type("t2.a").getField("c").get(compose);
        Object composition=wrapper.getClass().getField("b").get(wrapper);
        Object table=composition.getClass().getField("f").get(composition);
        Object[] slots=(Object[])table.getClass().getField("c").get(table);
        Object animation=null;
        for(Object slot:slots) if(slot != null) {
            if(slot.getClass()==type("v.f0")) { if(animation != null && animation != slot) throw new IllegalStateException("Ambiguous Day animation"); animation=slot; }
            if(slot.getClass()==type("f2.i0")) {
                Object vector=slot.getClass().getField("h").get(slot), cache=vector.getClass().getField("e").get(vector), image=cache.getClass().getField("a").get(cache);
                if(image != null) originalHeart=(android.graphics.Bitmap)image.getClass().getField("a").get(image);
            }
        }
        if(animation==null || originalHeart==null) throw new IllegalStateException("Original Day animation/vector cache not found");
        Object spec=animation.getClass().getField("e").get(animation);
        float value=((Number)spec.getClass().getMethod("f",long.class).invoke(spec,milliseconds*1000000L)).floatValue();
        Object state=animation.getClass().getField("d").get(animation);
        state.getClass().getMethod("setValue",Object.class).invoke(state,Float.valueOf(value));
        return value;
    }
    String semantics() throws Exception {
        Object androidComposeView = ((android.view.ViewGroup)compose).getChildAt(0);
        Object owner = androidComposeView.getClass().getMethod("getSemanticsOwner").invoke(androidComposeView);
        return semanticsNode(owner.getClass().getMethod("a").invoke(owner));
    }
    android.graphics.Rect textBounds(String text) throws Exception {
        Object view=((android.view.ViewGroup)compose).getChildAt(0),owner=view.getClass().getMethod("getSemanticsOwner").invoke(view);
        return textBounds(owner.getClass().getMethod("a").invoke(owner),text);
    }
    private android.graphics.Rect textBounds(Object node,String text) throws Exception {
        Object config=node.getClass().getMethod("m").invoke(node),properties=config.getClass().getField("a").get(config);
        Object value=properties.getClass().getMethod("g",Object.class).invoke(properties,type("a3.v").getField("B").get(null));
        android.graphics.Rect result=null;
        if(value!=null && value.toString().contains(text)) {
            Object bounds=node.getClass().getMethod("g").invoke(node);Class<?> rect=bounds.getClass();
            result=new android.graphics.Rect(Math.round(rect.getField("a").getFloat(bounds)),Math.round(rect.getField("b").getFloat(bounds)),Math.round(rect.getField("c").getFloat(bounds)),Math.round(rect.getField("d").getFloat(bounds)));
        }
        for(Object child:(java.util.List<?>)node.getClass().getMethod("i",boolean.class,boolean.class).invoke(node,false,true)) {
            android.graphics.Rect candidate=textBounds(child,text);
            if(candidate!=null && (result==null || (long)candidate.width()*candidate.height()<(long)result.width()*result.height()))result=candidate;
        }
        return result;
    }
    private String semanticsNode(Object node) throws Exception {
        Object config = node.getClass().getMethod("m").invoke(node);
        Object properties = config.getClass().getField("a").get(config);
        Object value = properties.getClass().getMethod("g", Object.class).invoke(properties, type("a3.v").getField("B").get(null));
        if (message != null) message.inspectText(properties, value);
        StringBuilder text = new StringBuilder(value == null ? "" : value.toString()).append('\n');
        for (Object child : (java.util.List<?>)node.getClass().getMethod("i", boolean.class, boolean.class).invoke(node, false, true)) text.append(semanticsNode(child));
        return text.toString();
    }
    private void signal(String name) {
        if (event == null) return;
        try { event.invoke(lifecycle, type("androidx.lifecycle.r").getField(name).get(null)); }
        catch (Throwable error) { failure = error; }
    }
    @Override protected void onStart() { super.onStart(); signal("ON_START"); }
    @Override protected void onResume() { super.onResume(); signal("ON_RESUME"); }
    @Override protected void onPause() { signal("ON_PAUSE"); super.onPause(); }
    @Override protected void onStop() { signal("ON_STOP"); super.onStop(); }
    @Override protected void onDestroy() {
        try { if (compose != null) compose.getClass().getMethod("d").invoke(compose); }
        catch (Throwable error) { failure = error; }
        signal("ON_DESTROY");
        super.onDestroy();
    }
    private static String sha256(File file) throws Exception {
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        try (FileInputStream input = new FileInputStream(file)) { byte[] bytes = new byte[65536]; int n; while ((n = input.read(bytes)) != -1) hash.update(bytes, 0, n); }
        StringBuilder result = new StringBuilder(); for (byte value : hash.digest()) result.append(String.format(java.util.Locale.ROOT, "%02x", value & 255)); return result.toString();
    }
}
