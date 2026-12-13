package local.replive.replay;

import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 使用实际 MessageAdapter 输出，与原消息组件共用输入和布局约束。 */
final class ReplayOriginalMessageComparison {
    static String run(Instrumentation runner, ReplayOriginalMessageReference reference, int[] originalBounds) throws Exception {
        int originalHeight = originalBounds[3];
        SharedPreferences prefs = runner.getTargetContext().getSharedPreferences("offline_replay", 0);
        SharedPreferences reads = runner.getTargetContext().getSharedPreferences("offline_replay.read", 0);
        Map<String, ?> saved = new HashMap<>(prefs.getAll()), savedReads = new HashMap<>(reads.getAll());
        ReplayRoomTestState roomStates=new ReplayRoomTestState(runner.getTargetContext());
        ReplayActivity activity = (ReplayActivity)runner.startActivitySync(new Intent(runner.getTargetContext(), ReplayActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            long deadline = android.os.SystemClock.uptimeMillis() + 15000;
            while ((get(activity, "data") == null || (Boolean)get(activity, "importing")) && android.os.SystemClock.uptimeMillis() < deadline) Thread.sleep(100);
            if (get(activity, "data") == null || (Boolean)get(activity, "importing")) throw new AssertionError("Native imported archive is not ready");
            View[] row = {null}; Throwable[] failure = {null};
            runner.runOnMainSync(() -> {
                try {
                    set(activity, "room", reference.nativeRoom); set(activity, "firstUnreadId", -1L);
                    List<ReplayData.Message> visible = (List<ReplayData.Message>)get(activity, "visible");
                    visible.clear(); visible.add(reference.nativeMessage); visible.add(reference.nativeMessage);
                    FrameLayout root = new FrameLayout(activity); root.setBackgroundColor(Color.rgb(243, 243, 243));
                    int padding = Math.round(8 * activity.getResources().getDisplayMetrics().density);
                    root.setPadding(padding, 0, padding, 0);
                    int available = activity.getResources().getDisplayMetrics().widthPixels - 2 * padding;
                    FrameLayout constraints = new FrameLayout(activity); constraints.layout(0, 0, available, 1);
                    ViewGroup wrapper = (ViewGroup)((BaseAdapter)get(activity, "adapter")).getView(1, null, constraints);
                    row[0] = wrapper.getChildAt(0);
                    row[0].setPadding(0, 0, 0, 0);
                    root.addView(wrapper, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
                    activity.setContentView(root);
                } catch (Throwable error) { failure[0] = error; }
            });
            if (failure[0] != null) throw new AssertionError(failure[0]);
            runner.waitForIdleSync(); Thread.sleep(1200);
            Bitmap screen = runner.getUiAutomation().takeScreenshot();
            if (screen == null) throw new AssertionError("Cannot capture native reference row");
            String pixels;
            try {
                try (FileOutputStream output = new FileOutputStream(new File(runner.getTargetContext().getCacheDir(), "native-compose-message-comparison.png"))) { if (!screen.compress(Bitmap.CompressFormat.PNG, 100, output)) throw new AssertionError("Cannot save native frame"); }
                int[] location = new int[2]; runner.runOnMainSync(() -> row[0].getLocationOnScreen(location));
                pixels = compareScreens(runner, screen, location, row[0].getWidth(), row[0].getHeight(), originalBounds);
            }
            finally { screen.recycle(); }
            android.widget.TextView body = body(row[0], reference.body);
            if (body == null || reference.paragraphs.isEmpty()) throw new AssertionError("Missing native or original text layout");
            java.util.List<Integer> originalEnds = new java.util.ArrayList<>(), nativeEnds = new java.util.ArrayList<>();
            for (int p = 0; p < reference.paragraphs.size(); p++) { android.text.Layout paragraph = reference.paragraphs.get(p); for (int l = 0; l < paragraph.getLineCount(); l++) originalEnds.add(reference.paragraphStarts.get(p) + paragraph.getLineEnd(l)); }
            for (int l = 0; l < body.getLineCount(); l++) nativeEnds.add(body.getLayout().getLineEnd(l));
            android.text.Layout original = reference.paragraphs.get(0);
            if (original.getWidth() != body.getLayout().getWidth()) throw new AssertionError("Original/native text widths differ: " + original.getWidth() + "/" + body.getLayout().getWidth());
            if (!originalEnds.equals(nativeEnds)) throw new AssertionError("Original/native wrapping differs");
            if (originalHeight != row[0].getHeight()) throw new AssertionError("Original/native row heights differ");
            if (original.getLineBaseline(0) != body.getLayout().getLineBaseline(0)) throw new AssertionError("Original/native first baselines differ");
            int line = 0;
            for (int p = 0; p < reference.paragraphs.size(); p++) for (int l = 0; l < reference.paragraphs.get(p).getLineCount(); l++) {
                int baseline = Math.round(reference.paragraphTops.get(p) + reference.paragraphs.get(p).getLineBaseline(l));
                if (baseline != body.getLayout().getLineBaseline(line++)) throw new AssertionError("Original/native paragraph baselines differ");
            }
            StringBuilder strategies = new StringBuilder();
            for (int strategy = 0; strategy <= 2; strategy++) {
                android.text.StaticLayout candidate = android.text.StaticLayout.Builder.obtain(body.getText(), 0, body.length(), body.getPaint(), original.getWidth()).setIncludePad(false).setBreakStrategy(strategy).setHyphenationFrequency(0).build();
                java.util.List<Integer> ends = new java.util.ArrayList<>(); for (int l = 0; l < candidate.getLineCount(); l++) ends.add(candidate.getLineEnd(l));
                strategies.append(strategy).append(':').append(ends.equals(originalEnds)).append(' ');
            }
            return "Replay message comparison: original height=" + originalHeight + "; native height=" + row[0].getHeight() + "; width=" + row[0].getWidth() + "; identical height=" + (originalHeight == row[0].getHeight())
                    + "; text widths=" + original.getWidth() + "/" + body.getLayout().getWidth() + "; text sizes=" + original.getPaint().getTextSize() + "/" + body.getPaint().getTextSize() + "; line ends=" + originalEnds + "/" + nativeEnds
                    + "; break strategies=" + strategies + "; first baselines=" + original.getLineBaseline(0) + "/" + body.getLayout().getLineBaseline(0) + "; paint flags=" + original.getPaint().getFlags() + "/" + body.getPaint().getFlags() + "; original avatar=" + reference.originalAvatar.getWidth() + "x" + reference.originalAvatar.getHeight() + "/" + reference.originalAvatar.getConfig() + "; " + pixels;
        } finally {
            runner.runOnMainSync(activity::finish); runner.waitForIdleSync(); restore(prefs, saved); restore(reads, savedReads); roomStates.close();
            if (!saved.equals(prefs.getAll()) || !savedReads.equals(reads.getAll())) throw new AssertionError("Comparison changed replay preferences");
            ReplayAlarm.reschedule(runner.getTargetContext());
        }
    }
    private static String compareScreens(Instrumentation runner, Bitmap actual, int[] location, int width, int height, int[] bounds) {
        Bitmap original = android.graphics.BitmapFactory.decodeFile(new File(runner.getTargetContext().getCacheDir(), "original-compose-message.png").getAbsolutePath());
        if (original == null) throw new AssertionError("Original row capture is missing");
        try {
            int padding = Math.round(8 * runner.getTargetContext().getResources().getDisplayMetrics().density);
            if (width != bounds[2] - 2 * padding || height != bounds[3]) throw new AssertionError("Different row capture constraints");
            int[] left = new int[width * height], right = new int[left.length];
            original.getPixels(left, 0, width, bounds[0] + padding, bounds[1], width, height);
            actual.getPixels(right, 0, width, location[0], location[1], width, height);
            int count = 0, minX = width, minY = height, maxX = -1, maxY = -1;
            for (int i = 0; i < left.length; i++) if (left[i] != right[i]) {
                count++; int x = i % width, y = i / width;
                minX = Math.min(minX, x); minY = Math.min(minY, y); maxX = Math.max(maxX, x); maxY = Math.max(maxY, y);
            }
            if (count != 0) throw new AssertionError("Original/native full row pixels differ: " + count + "; bounds=" + java.util.Arrays.toString(new int[]{minX, minY, maxX, maxY}));
            return "row pixels=" + left.length + "; different pixels=" + count + "; differing bounds=" + (count == 0 ? "[]" : java.util.Arrays.toString(new int[]{minX, minY, maxX, maxY}));
        } finally { original.recycle(); }
    }
    private static android.widget.TextView body(View view, String text) {
        if (view instanceof android.widget.TextView && text.contentEquals(((android.widget.TextView)view).getText())) return (android.widget.TextView)view;
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup)view).getChildCount(); i++) { android.widget.TextView found = body(((ViewGroup)view).getChildAt(i), text); if (found != null) return found; }
        return null;
    }
    private static Object get(Object owner, String name) throws Exception { Field field = owner.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(owner); }
    private static void set(Object owner, String name, Object value) throws Exception { Field field = owner.getClass().getDeclaredField(name); field.setAccessible(true); field.set(owner, value); }
    static void restore(SharedPreferences prefs, Map<String, ?> values) {
        SharedPreferences.Editor edit = prefs.edit().clear();
        for (Map.Entry<String, ?> entry : values.entrySet()) {
            Object value = entry.getValue(); String key = entry.getKey();
            if (value instanceof String) edit.putString(key, (String)value);
            else if (value instanceof Long) edit.putLong(key, (Long)value);
            else if (value instanceof Integer) edit.putInt(key, (Integer)value);
            else if (value instanceof Boolean) edit.putBoolean(key, (Boolean)value);
            else if (value instanceof Float) edit.putFloat(key, (Float)value);
            else if (value instanceof java.util.Set) edit.putStringSet(key, (java.util.Set<String>)value);
            else throw new IllegalStateException("Unsupported preference type");
        }
        if (!edit.commit()) throw new IllegalStateException("Cannot restore preferences");
    }
}
