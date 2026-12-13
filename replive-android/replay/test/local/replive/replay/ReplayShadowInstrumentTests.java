package local.replive.replay;

import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import java.lang.reflect.Proxy;

final class ReplayShadowInstrumentTests {
    private final Instrumentation runner;
    private int checks;
    ReplayShadowInstrumentTests(Instrumentation runner) { this.runner = runner; }

    int run() {
        for (float density : new float[]{1,1.5f,2.75f,4}) for (int width : new int[]{70,130}) {
            int w = Math.round(width * density), h = Math.round(32 * density), pad = ReplayDayShadow.padding(density);
            Bitmap image = ReplayDayShadow.render(w,h,density);
            try {
                check(image.getWidth() == w + pad * 2 && image.getHeight() == h + pad * 2, "shadow cache has room outside the unchanged pill bounds");
                check(Color.alpha(image.getPixel(0,pad+h/2)) == 0 && Color.alpha(image.getPixel(image.getWidth()-1,pad+h/2)) == 0, "shadow fades to transparent before cache edges");
                check(Color.alpha(image.getPixel(pad-1,pad+h/2)) > 0, "shadow is present outside the pill");
            } finally { image.recycle(); }
        }
        main(() -> frameTests(null));
        try { ReplayDayShadow.render(0,32,1); throw new AssertionError("Invalid size accepted"); } catch (IllegalArgumentException expected) { checks++; }
        return checks;
    }

    int reference(ClassLoader loader) throws Exception {
        for (float density : new float[]{1,1.5f,2.75f,4}) {
            Paint paint = originalPaint(loader,density);
            if (android.os.Build.VERSION.SDK_INT >= 29) check(paint.getColor() == Color.TRANSPARENT && paint.getShadowLayerRadius() == 20*density && paint.getShadowLayerDx() == 0 && paint.getShadowLayerDy() == 0 && paint.getShadowLayerColor() == 0x14000000, "original shadow factory has exact radius/color/offset");
            for (int width : new int[]{70,130}) {
                int w = Math.round(width*density), h = Math.round(32*density);
                Bitmap actual = ReplayDayShadow.render(w,h,density), expected = referenceImage(w,h,density,paint);
                try { check(actual.sameAs(expected), "shadow pixels equal original APK Paint factory output"); }
                finally { actual.recycle(); expected.recycle(); }
            }
        }
        Paint paint = originalPaint(loader,runner.getTargetContext().getResources().getDisplayMetrics().density);
        main(() -> frameTests(paint));
        return checks;
    }

    private void frameTests(Paint reference) {
        final int background = 0xfff0f0f0;
        FrameLayout frame = new FrameLayout(runner.getTargetContext());
        View messages = new View(runner.getTargetContext()); messages.setBackgroundColor(background); frame.addView(messages,new FrameLayout.LayoutParams(-1,-1));
        ReplayDayPill pill = new ReplayDayPill(runner.getTargetContext()); GradientDrawable shape = new GradientDrawable(); shape.setColor(Color.WHITE); shape.setCornerRadius(128); pill.setBackground(shape);
        FrameLayout.LayoutParams position = new FrameLayout.LayoutParams(220,128,Gravity.TOP|Gravity.RIGHT); position.topMargin=32; position.rightMargin=16; frame.addView(pill,position);
        measure(frame);
        Bitmap image = draw(frame);
        try {
            check(Color.red(image.getPixel(pill.getLeft()+110,pill.getTop()+64)) < 255, "shadow is drawn above the white background");
            check(image.getPixel(pill.getLeft()-4,pill.getTop()+64) == background, "shadow is clipped to the component bounds");
            if (reference != null) compareFrame(frame,pill,image,reference);
        } finally { image.recycle(); }
        Object cached = cache(pill); Bitmap repeated = draw(frame); repeated.recycle(); check(cache(pill) == cached, "unchanged frames reuse shadow cache");
        position.width = 260; pill.setLayoutParams(position); measure(frame);
        image = draw(frame);
        try { check(cache(pill) != cached && pill.getWidth() == 260 && pill.getTop() == 32 && frame.getWidth()-pill.getRight() == 16, "size changes refresh cache without changing anchors"); if (reference != null) compareFrame(frame,pill,image,reference); }
        finally { image.recycle(); }
        int[] touches = {0}; messages.setOnTouchListener((v,event) -> { touches[0]++; return true; });
        long now = android.os.SystemClock.uptimeMillis(); MotionEvent down = MotionEvent.obtain(now,now,MotionEvent.ACTION_DOWN,pill.getLeft()-10,pill.getTop()+64,0), up = MotionEvent.obtain(now,now+1,MotionEvent.ACTION_UP,pill.getLeft()-10,pill.getTop()+64,0);
        try { check(frame.dispatchTouchEvent(down) && frame.dispatchTouchEvent(up) && touches[0] == 2, "shadow area forwards pointer events to messages"); } finally { down.recycle(); up.recycle(); }
        pill.setVisibility(View.GONE); image = draw(frame);
        try { check(image.getPixel(300,96) == background, "hidden Day does not leave a shadow"); } finally { image.recycle(); }
    }
    private void compareFrame(FrameLayout frame, View pill, Bitmap actual, Paint paint) {
        Bitmap expected = Bitmap.createBitmap(frame.getWidth(),frame.getHeight(),Bitmap.Config.ARGB_8888); Canvas canvas = new Canvas(expected); canvas.drawColor(0xfff0f0f0);
        float density = frame.getResources().getDisplayMetrics().density; Bitmap shadow = referenceImage(pill.getWidth(),pill.getHeight(),density,paint);
        try {
            canvas.save(); canvas.translate(pill.getLeft(),pill.getTop()); pill.getBackground().setBounds(0,0,pill.getWidth(),pill.getHeight()); pill.getBackground().draw(canvas);
            canvas.clipRect(0,0,pill.getWidth(),pill.getHeight());
            canvas.drawBitmap(shadow,-ReplayDayShadow.padding(density),-ReplayDayShadow.padding(density),null); canvas.restore();
            check(actual.sameAs(expected), "frame composition matches the clipped shadow above the white background");
        } finally { shadow.recycle(); expected.recycle(); }
    }
    private static Paint originalPaint(ClassLoader loader, float density) throws Exception {
        Class<?> densityType=loader.loadClass("q3.c"), providerType=loader.loadClass("w1.b"), scopeType=loader.loadClass("w1.e"), shadowType=loader.loadClass("ao.h");
        Object scale=Proxy.newProxyInstance(loader,new Class<?>[]{densityType},(proxy,method,args) -> { if (method.getName().equals("a")) return density; if (method.getName().equals("X")) return 1f; throw new UnsupportedOperationException(method.getName()); });
        Object provider=Proxy.newProxyInstance(loader,new Class<?>[]{providerType},(proxy,method,args) -> { if (method.getName().equals("a")) return scale; throw new UnsupportedOperationException(method.getName()); });
        Object scope=scopeType.getConstructor().newInstance(); scopeType.getField("a").set(scope,provider);
        long color=((Number)loader.loadClass("z1.z").getMethod("c",int.class).invoke(null,0x14000000)).longValue();
        Object metadata=shadowType.getConstructor(long.class,long.class,float.class).newInstance(color,0L,20f);
        Object result=loader.loadClass("ld.c").getMethod("x",shadowType,scopeType).invoke(null,metadata,scope);
        return (Paint)result.getClass().getField("b").get(result);
    }
    private static Bitmap referenceImage(int width,int height,float density,Paint paint) { int pad=ReplayDayShadow.padding(density); Bitmap image=Bitmap.createBitmap(width+2*pad,height+2*pad,Bitmap.Config.ARGB_8888); new Canvas(image).drawRect(pad,pad,pad+width,pad+height,paint); return image; }
    private static void measure(View view) { view.measure(View.MeasureSpec.makeMeasureSpec(600,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(400,View.MeasureSpec.EXACTLY)); view.layout(0,0,600,400); }
    private static Bitmap draw(View view) { Bitmap result=Bitmap.createBitmap(view.getWidth(),view.getHeight(),Bitmap.Config.ARGB_8888); view.draw(new Canvas(result)); return result; }
    private static Object cache(ReplayDayPill pill) { try { java.lang.reflect.Field field=ReplayDayPill.class.getDeclaredField("shadow"); field.setAccessible(true); return field.get(pill); } catch (Exception e) { throw new AssertionError(e); } }
    private void main(Runnable action) { Throwable[] failure={null}; runner.runOnMainSync(() -> { try { action.run(); } catch (Throwable error) { failure[0]=error; } }); if (failure[0] != null) throw new AssertionError(failure[0]); }
    private void check(boolean value,String message) { if (!value) throw new AssertionError(message); checks++; }
}
