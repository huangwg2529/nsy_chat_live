package local.replive.replay;

import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;

/** 对照实际屏幕合成，包含组件外侧的阴影区域。 */
final class ReplayOriginalDayComparison {
    static String run(Instrumentation runner, int[] bounds, int day, int phase, float scale, Bitmap originalHeart) throws Exception {
        android.content.SharedPreferences prefs = runner.getTargetContext().getSharedPreferences("offline_replay",0), reads=runner.getTargetContext().getSharedPreferences("offline_replay.read",0);
        java.util.Map<String,?> saved=new java.util.HashMap<>(prefs.getAll()), savedReads=new java.util.HashMap<>(reads.getAll());
        ReplayActivity activity = (ReplayActivity)runner.startActivitySync(new Intent(runner.getTargetContext(), ReplayActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        View[] pill = {null}; Throwable[] failure = {null};
        try {
            long deadline=android.os.SystemClock.uptimeMillis()+15000;
            while ((get(activity,"data")==null || (Boolean)get(activity,"importing")) && android.os.SystemClock.uptimeMillis()<deadline) Thread.sleep(100);
            if (get(activity,"data")==null || (Boolean)get(activity,"importing")) throw new AssertionError("Imported archive is not ready");
            runner.runOnMainSync(() -> {
                try {
                    java.lang.reflect.Method update = ReplayActivity.class.getDeclaredMethod("updateDay", int.class); update.setAccessible(true); update.invoke(activity, day);
                    java.lang.reflect.Method stop = ReplayActivity.class.getDeclaredMethod("stopHeart"); stop.setAccessible(true); stop.invoke(activity);
                    android.widget.ImageView heart = (android.widget.ImageView)get(activity, "dayHeart");
                    ((android.animation.ObjectAnimator)get(activity,"heartPulse")).setCurrentPlayTime(phase);
                    if(Float.floatToIntBits(heart.getScaleX())!=Float.floatToIntBits(scale) || Float.floatToIntBits(heart.getScaleY())!=Float.floatToIntBits(scale)) throw new AssertionError("Original/native animation phase differs: "+scale+"/"+heart.getScaleX());
                    Bitmap nativeHeart=((android.graphics.drawable.BitmapDrawable)heart.getDrawable()).getBitmap();
                    if(nativeHeart.getWidth()!=originalHeart.getWidth() || nativeHeart.getHeight()!=originalHeart.getHeight() || nativeHeart.getConfig()!=originalHeart.getConfig()) throw new AssertionError("Original/native heart cache differs");
                    int alphaDiff=0;for(int y=0;y<nativeHeart.getHeight();y++)for(int x=0;x<nativeHeart.getWidth();x++)if(Color.alpha(nativeHeart.getPixel(x,y))!=Color.alpha(originalHeart.getPixel(x,y)))alphaDiff++;
                    if(alphaDiff!=0) throw new AssertionError("Original/native heart alpha differs: "+alphaDiff);
                    pill[0] = (View)((View)get(activity, "dayPill")).getParent();
                    ((ViewGroup)pill[0].getParent()).removeView(pill[0]);
                    FrameLayout root = new FrameLayout(activity); root.setBackgroundColor(Color.rgb(243,243,243));
                    root.addView(pill[0], new FrameLayout.LayoutParams(-2, Math.round(32 * activity.getResources().getDisplayMetrics().density), Gravity.CENTER));
                    activity.setContentView(root);
                } catch (Throwable error) { failure[0] = error; }
            });
            if (failure[0] != null) throw new AssertionError(failure[0]);
            runner.waitForIdleSync(); Thread.sleep(1000);
            Bitmap actual = runner.getUiAutomation().takeScreenshot();
            Bitmap original = BitmapFactory.decodeFile(new File(activity.getCacheDir(), "original-compose-day.png").getAbsolutePath());
            if (actual == null || original == null) throw new AssertionError("Missing Day screen capture");
            try {
                try (FileOutputStream out = new FileOutputStream(new File(activity.getCacheDir(), "native-compose-day-comparison.png"))) { actual.compress(Bitmap.CompressFormat.PNG,100,out); }
                int[] location = new int[2]; runner.runOnMainSync(() -> pill[0].getLocationOnScreen(location));
                int margin = Math.round(40 * activity.getResources().getDisplayMetrics().density);
                int width = bounds[2] + margin*2, height = bounds[3] + margin*2;
                if (pill[0].getWidth() != bounds[2] || pill[0].getHeight() != bounds[3]) throw new AssertionError("Day bounds differ: " + pill[0].getWidth() + "x" + pill[0].getHeight() + "/" + bounds[2] + "x" + bounds[3]);
                int count=0, minX=width, minY=height, maxX=-1,maxY=-1;
                for (int y=0;y<height;y++) for(int x=0;x<width;x++) if (original.getPixel(bounds[0]-margin+x,bounds[1]-margin+y) != actual.getPixel(location[0]-margin+x,location[1]-margin+y)) {
                    count++; minX=Math.min(minX,x-margin);minY=Math.min(minY,y-margin);maxX=Math.max(maxX,x-margin);maxY=Math.max(maxY,y-margin);
                }
                if(count != 0) throw new AssertionError("Day pixels differ: " + count + "; bounds=" + java.util.Arrays.toString(new int[]{minX,minY,maxX,maxY}));
                return "Replay Day comparison: day="+day+"; phase="+phase+"; scale="+scale+"; pixels=" + width*height + "; different pixels=0; bounds=" + java.util.Arrays.toString(bounds);
            } finally { actual.recycle(); original.recycle(); }
        } finally {
            runner.runOnMainSync(activity::finish); runner.waitForIdleSync();
            ReplayOriginalMessageComparison.restore(prefs,saved); ReplayOriginalMessageComparison.restore(reads,savedReads);
            if(!saved.equals(prefs.getAll()) || !savedReads.equals(reads.getAll())) throw new AssertionError("Day comparison changed replay preferences");
            ReplayAlarm.reschedule(runner.getTargetContext());
        }
    }
    private static Object get(Object owner, String name) throws Exception { Field field=owner.getClass().getDeclaredField(name);field.setAccessible(true);return field.get(owner); }
}
