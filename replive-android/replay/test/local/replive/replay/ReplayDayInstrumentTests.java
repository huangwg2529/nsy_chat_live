package local.replive.replay;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Typeface;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;
import java.lang.reflect.Method;

final class ReplayDayInstrumentTests {
    private final Instrumentation runner;
    private int checks;
    private float maximumError;
    ReplayDayInstrumentTests(Instrumentation runner) { this.runner = runner; }
    float maximumError() { return maximumError; }

    int run() throws Exception {
        main(() -> {
            int[][] ranges = {{1,29,0xff333333,16}, {30,99,0xff6028ee,20}, {100,199,0xff388af1,24}, {200,299,0xff5fc83e,28}, {300,399,0xfff3b03e,28}, {400,499,0xffea642b,32}, {500,36500,0xffe23122,32}};
            for (int[] range : ranges) for (int day : new int[]{range[0], range[1]}) {
                check(ReplayDayStyle.color(day) == range[2], "Day color boundary matches original");
                check(ReplayDayStyle.heartSize(day) == range[3], "heart size boundary matches original");
            }
            TextView day = new TextView(runner.getTargetContext()); ReplayStyle.day(day);
            if (android.os.Build.VERSION.SDK_INT >= 28) check(day.getTypeface().getWeight() == 600 && day.getTypeface().isItalic(), "Day uses synthesized semibold italic");
            for (int size : new int[]{16,20,24,28,32}) {
                ImageView icon=new ImageView(runner.getTargetContext()); ReplayDayStyle.icon(icon,size);
                Bitmap mask=((android.graphics.drawable.BitmapDrawable)icon.getDrawable()).getBitmap();
                int pixels=Math.round(size*icon.getResources().getDisplayMetrics().density);
                check(mask.getWidth()==pixels && mask.getHeight()==pixels && mask.getConfig()==Bitmap.Config.ALPHA_8,"heart is cached at its actual target size as an alpha mask");
                check(android.graphics.Color.alpha(mask.getPixel(pixels/2,pixels/2))>0 && android.graphics.Color.alpha(mask.getPixel(0,0))==0,"heart alpha mask has content and transparent bounds");
                View heart = new View(runner.getTargetContext()); ObjectAnimator pulse = ReplayDayStyle.pulse(heart, size);
                try {
                    pulse.pause();
                    check(pulse.getDuration() == 400 && pulse.getRepeatCount() == ValueAnimator.INFINITE && pulse.getRepeatMode() == ValueAnimator.REVERSE && pulse.getInterpolator() == ReplayDayStyle.easing(), "pulse uses one original timing specification for both axes");
                    for (long time : new long[]{0,100,200,300,400,500,600,700,800,1200,1600}) {
                        pulse.setCurrentPlayTime(time); float fraction = fraction(time);
                        float expected = 1 + 2f / size * ReplayDayStyle.easing().getInterpolation(fraction);
                        check(Math.abs(heart.getScaleX() - expected) < .00001f && heart.getScaleX() == heart.getScaleY(), "seeked pulse has matching axes and reverse phase");
                    }
                } finally { pulse.cancel(); }
            }
        });
        Activity activity = runner.startActivitySync(new Intent(runner.getTargetContext(), ReplayTextTestActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        ObjectAnimator[] pulse = {null}; ImageView heart = new ImageView(activity);
        try {
            main(() -> {
                if (!ValueAnimator.areAnimatorsEnabled()) throw new AssertionError("Motion validation requires enabled system animations");
                ReplayDayStyle.icon(heart,32);
                activity.setContentView(heart); pulse[0] = ReplayDayStyle.pulse(heart, 32);
            });
            long until = android.os.SystemClock.uptimeMillis() + 3000; boolean[] moved = {false};
            while (android.os.SystemClock.uptimeMillis() < until && !moved[0]) { main(() -> moved[0] = heart.hasWindowFocus() && heart.getScaleX() > 1.005f && heart.getScaleX() == heart.getScaleY()); Thread.sleep(25); }
            check(moved[0], "visible heart advances on actual animation frames");
            float[] stopped = {0}; main(() -> { pulse[0].cancel(); stopped[0] = heart.getScaleX(); check(!pulse[0].isRunning(), "pulse cancellation stops animator"); });
            Thread.sleep(150); main(() -> check(heart.getScaleX() == stopped[0] && heart.getScaleY() == stopped[0], "cancelled heart stays stationary"));
            return checks;
        } finally { main(() -> { if (pulse[0] != null) pulse[0].cancel(); activity.finish(); }); runner.waitForIdleSync(); }
    }

    int reference(ClassLoader loader) throws Exception {
        Object original = loader.loadClass("v.w").getField("a").get(null);
        Method easing = original.getClass().getMethod("a", float.class);
        for (int sample = 0; sample <= 200; sample++) {
            float fraction = sample / 200f;
            float expected = ((Number)easing.invoke(original, fraction)).floatValue();
            float actual = ReplayDayStyle.easing().getInterpolation(fraction);
            maximumError = Math.max(maximumError, Math.abs(actual - expected));
            check(Math.abs(actual - expected) < .00001f, "easing sample=" + fraction + ", actual=" + actual + ", original=" + expected + ", curve=" + original);
        }
        Class<?> weight = loader.loadClass("h3.s"), font = loader.loadClass("h3.y");
        Object medium = weight.getField("g").get(null), semibold = weight.getField("h").get(null);
        Object selected = font.getConstructor(int.class, weight, int.class, loader.loadClass("h3.r")).newInstance(0, medium, 1, null);
        Method synthesize = loader.loadClass("com.google.android.gms.internal.measurement.b4").getMethod("J", int.class, Object.class, font, weight, int.class);
        int resource = runner.getTargetContext().getResources().getIdentifier("rubik_medium_italic", "font", runner.getTargetContext().getPackageName());
        Typeface base = runner.getTargetContext().getResources().getFont(resource);
        Typeface expected = (Typeface)synthesize.invoke(null, 65535, base, selected, semibold, 1);
        main(() -> {
            TextView actual = new TextView(runner.getTargetContext()); ReplayStyle.day(actual);
            check(actual.getTypeface().equals(expected), "Day Typeface equals original APK synthesis result");
            for (String label : new String[]{"Day 1", "Day 30", "Day 100", "Day 299", "Day 400", "Day 545", "Day 36500"}) {
                actual.setText(label); TextView reference = new TextView(runner.getTargetContext()); ReplayStyle.day(reference); reference.setTypeface(expected); reference.setText(label);
                measure(actual); measure(reference); check(actual.getMeasuredWidth() == reference.getMeasuredWidth() && actual.getBaseline() == reference.getBaseline(), "Day text metrics equal original synthesized face");
                Bitmap a = Bitmap.createBitmap(actual.getWidth(), actual.getHeight(), Bitmap.Config.ARGB_8888), b = Bitmap.createBitmap(reference.getWidth(), reference.getHeight(), Bitmap.Config.ARGB_8888);
                try { actual.draw(new Canvas(a)); reference.draw(new Canvas(b)); check(a.sameAs(b), "Day text pixels equal original synthesized face"); } finally { a.recycle(); b.recycle(); }
            }
        });
        return checks;
    }
    private static float fraction(long time) { float value = (time % 400) / 400f; return time / 400 % 2 == 0 ? value : 1 - value; }
    private static void measure(TextView view) { if (view.getLayoutParams() == null) view.setLayoutParams(new android.view.ViewGroup.LayoutParams(-2, -2)); view.measure(View.MeasureSpec.makeMeasureSpec(2000, View.MeasureSpec.AT_MOST), View.MeasureSpec.makeMeasureSpec(500, View.MeasureSpec.AT_MOST)); view.layout(0,0,view.getMeasuredWidth(),view.getMeasuredHeight()); }
    private void main(Runnable action) { Throwable[] failure = {null}; runner.runOnMainSync(() -> { try { action.run(); } catch (Throwable error) { failure[0] = error; } }); if (failure[0] != null) throw new AssertionError(failure[0]); }
    private void check(boolean value, String message) { if (!value) throw new AssertionError(message); checks++; }
}
