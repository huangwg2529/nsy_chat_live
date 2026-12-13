package local.replive.replay;

import android.app.Instrumentation;
import android.graphics.Paint;
import android.text.Layout;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.LineHeightSpan;
import android.view.View;
import android.widget.TextView;
import java.io.File;
import java.io.FileInputStream;
import java.lang.reflect.Constructor;
import java.security.MessageDigest;

final class ReplayTypographyInstrumentTests {
    private static final String ORIGINAL_SHA = "c54179067c94e39a2c4f857a3ecaf47426b496b15b01d512cb1149cb48ff90cd";
    private final Instrumentation runner;
    private int checks;
    String dayReferenceReport;
    String shadowReferenceReport;
    ReplayTypographyInstrumentTests(Instrumentation runner) { this.runner = runner; }

    int run(String referenceName) throws Exception {
        File reference = null;
        try {
            Constructor<?> original = null;
            ClassLoader referenceLoader = null;
            if (referenceName != null) {
                if (!referenceName.matches("typography-reference-[0-9a-f]{32}\\.apk")) throw new IllegalArgumentException("Invalid reference cache name");
                reference = new File(runner.getTargetContext().getCacheDir(), referenceName);
                check(ORIGINAL_SHA.equals(sha256(reference)), "original APK digest matches 4.8.1 target");
                dalvik.system.DexClassLoader loader = new dalvik.system.DexClassLoader(reference.getAbsolutePath(), runner.getTargetContext().getCodeCacheDir().getAbsolutePath(), null, runner.getTargetContext().getClassLoader());
                original = loader.loadClass("g3.h").getConstructor(float.class, int.class, boolean.class, boolean.class, float.class, int.class);
                referenceLoader = loader;
                check(LineHeightSpan.class.isAssignableFrom(original.getDeclaringClass()), "original span implements Android LineHeightSpan");
                compareMetrics(original);
            }
            Constructor<?> oracle = original;
            main(() -> {
                String[] bodies = {"こんにちは。", "長い文章の折り返しと文字サイズを確認するためのメッセージです。何行になっても最後の行まで同じ高さです。", "一行目\n二行目", "改行\n", "emoji ☕ 🌸 @fan https://example.org/a"};
                for (int size : new int[]{10, 12, 14, 16}) for (boolean bold : new boolean[]{false, true}) for (String body : bodies) for (int width : new int[]{460, 880}) {
                    TextView actual = new ReplayTextView(runner.getTargetContext()); actual.setText(body); ReplayStyle.text(actual, size, bold); measure(actual, width);
                    int target = (int)Math.ceil(size * 1.55f * actual.getResources().getDisplayMetrics().scaledDensity);
                    check(actual.getMeasuredHeight() == actual.getLineCount() * target, "full paragraph height: size=" + size + ", bold=" + bold + ", sample=" + java.util.Arrays.asList(bodies).indexOf(body) + ", width=" + width + ", actual=" + actual.getMeasuredHeight() + ", lines=" + actual.getLineCount() + ", target=" + target);
                    check(body.contentEquals(actual.getText()), "paragraph styling preserves exact text");
                    if (oracle != null) {
                        TextView expected = new TextView(runner.getTargetContext()); expected.setTextSize(size); expected.setTypeface(actual.getTypeface()); expected.setIncludeFontPadding(false); expected.setLetterSpacing(0);
                        SpannableString content = new SpannableString(body); content.setSpan(span(oracle, size * 1.55f * actual.getResources().getDisplayMetrics().scaledDensity, body.length()), 0, body.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        expected.setText(content); measure(expected, width);
                        if (body.endsWith("\n")) {
                            TextView tail = new TextView(runner.getTargetContext()); tail.setTextSize(size); tail.setTypeface(actual.getTypeface()); tail.setIncludeFontPadding(false);
                            SpannableString blank = new SpannableString("\u200b"); blank.setSpan(span(oracle, size * 1.55f * actual.getResources().getDisplayMetrics().scaledDensity, 1), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); tail.setText(blank); measure(tail, width);
                            int last = expected.getLineCount() - 1; Layout layout = expected.getLayout(); expected.setPadding(0, 0, 0, tail.getMeasuredHeight() - (layout.getLineBottom(last) - layout.getLineTop(last))); measure(expected, width);
                        }
                        compareLayouts(actual, expected);
                    }
                }
                TextView dynamic = new TextView(runner.getTargetContext()); ReplayStyle.text(dynamic, 14, false); dynamic.setText("更新前"); measure(dynamic, 600);
                dynamic.setText(ReplayMessageText.annotated("更新後\nhttps://example.org @fan", ignored -> { })); measure(dynamic, 600);
                Spanned text = (Spanned)dynamic.getText();
                check(text.getSpans(0, text.length(), ReplayLineHeight.class).length == 1, "setText retains exactly one fresh line-height span");
                check(text.getSpans(0, text.length(), android.text.style.ClickableSpan.class).length == 1, "dynamic paragraph styling preserves link spans");
                ReplayStyle.bold(dynamic); measure(dynamic, 600);
                check(((Spanned)dynamic.getText()).getSpans(0, dynamic.length(), ReplayLineHeight.class).length == 1, "weight changes replace line-height span instead of accumulating it");
                ReplayStyle.day(dynamic);
                check(((Spanned)dynamic.getText()).getSpans(0, dynamic.length(), ReplayLineHeight.class).length == 0, "Rubik Day does not inherit normal paragraph line height");
            });
            if (referenceLoader != null) {
                ReplayDayInstrumentTests day = new ReplayDayInstrumentTests(runner);
                int count = day.reference(referenceLoader);
                dayReferenceReport = "Replay Day reference: " + count + " checks passed; maximum easing error=" + day.maximumError();
                shadowReferenceReport = "Replay shadow reference: " + new ReplayShadowInstrumentTests(runner).reference(referenceLoader) + " checks passed";
            }
            return checks;
        } finally { if (reference != null && reference.exists() && !reference.delete()) throw new IllegalStateException("Cannot remove debug reference APK"); }
    }
    private void compareMetrics(Constructor<?> original) {
        for (float height : new float[]{12.2f, 20f, 31f, 52.4f}) for (int[] bounds : new int[][]{{-20, 5}, {-17, 4}, {-60, 15}, {0, 0}, {-9, -2}}) {
            LineHeightSpan expected = span(original, height, 3), actual = new ReplayLineHeight(height);
            for (int[] line : new int[][]{{0, 2}, {2, 3}}) {
                Paint.FontMetricsInt a = metrics(bounds), b = metrics(bounds);
                actual.chooseHeight("a\nb", line[0], line[1], 0, 0, a); expected.chooseHeight("a\nb", line[0], line[1], 0, 0, b);
                check(a.ascent == b.ascent && a.descent == b.descent && a.top == b.top && a.bottom == b.bottom, "metrics equal the original APK span");
            }
        }
    }
    private static Paint.FontMetricsInt metrics(int[] bounds) { Paint.FontMetricsInt m = new Paint.FontMetricsInt(); m.ascent = bounds[0]; m.descent = bounds[1]; m.top = bounds[0] - 2; m.bottom = bounds[1] + 3; return m; }
    private static LineHeightSpan span(Constructor<?> source, float height, int length) { try { return (LineHeightSpan)source.newInstance(height, length, false, false, 0f, 0); } catch (Exception e) { throw new AssertionError(e); } }
    private void compareLayouts(TextView actual, TextView expected) {
        Layout a = actual.getLayout(), b = expected.getLayout();
        check(actual.getMeasuredHeight() == expected.getMeasuredHeight() && a.getLineCount() == b.getLineCount(), "measured height and line count equal original span layout");
        for (int line = 0; line < a.getLineCount(); line++) check(a.getLineBaseline(line) == b.getLineBaseline(line) && a.getLineTop(line) == b.getLineTop(line) && a.getLineBottom(line) == b.getLineBottom(line) && a.getLineStart(line) == b.getLineStart(line) && a.getLineEnd(line) == b.getLineEnd(line), "line bounds, baselines and wrapping equal original span layout");
        android.graphics.Bitmap left = android.graphics.Bitmap.createBitmap(actual.getWidth(), actual.getHeight(), android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.Bitmap right = android.graphics.Bitmap.createBitmap(expected.getWidth(), expected.getHeight(), android.graphics.Bitmap.Config.ARGB_8888);
        try { actual.draw(new android.graphics.Canvas(left)); expected.draw(new android.graphics.Canvas(right)); check(left.sameAs(right), "rendered text pixels equal the original span reference view"); }
        finally { left.recycle(); right.recycle(); }
    }
    private static void measure(TextView view, int width) { if (view.getLayoutParams() == null) view.setLayoutParams(new android.view.ViewGroup.LayoutParams(width, -2)); view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(20000, View.MeasureSpec.AT_MOST)); view.layout(0, 0, view.getMeasuredWidth(), view.getMeasuredHeight()); }
    private void main(Runnable action) { Throwable[] failure = {null}; runner.runOnMainSync(() -> { try { action.run(); } catch (Throwable e) { failure[0] = e; } }); if (failure[0] != null) throw new AssertionError(failure[0]); }
    private void check(boolean value, String message) { if (!value) throw new AssertionError(message); checks++; }
    private static String sha256(File file) throws Exception {
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        try (FileInputStream input = new FileInputStream(file)) { byte[] bytes = new byte[65536]; int n; while ((n = input.read(bytes)) != -1) hash.update(bytes, 0, n); }
        StringBuilder result = new StringBuilder(); for (byte value : hash.digest()) result.append(String.format(java.util.Locale.ROOT, "%02x", value & 255)); return result.toString();
    }
}
