package local.replive.replay;

import android.app.Dialog;
import android.app.Instrumentation;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.ClickableSpan;
import android.text.style.StyleSpan;
import android.text.style.UnderlineSpan;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

final class ReplayTextInstrumentTests {
    private final Instrumentation runner;
    private int checks;
    ReplayTextInstrumentTests(Instrumentation runner) { this.runner = runner; }

    int run() throws Exception {
        ReplayTextTestActivity activity = (ReplayTextTestActivity)runner.startActivitySync(new android.content.Intent(runner.getTargetContext(), ReplayTextTestActivity.class).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        ClipboardManager clipboard = (ClipboardManager)activity.getSystemService(Context.CLIPBOARD_SERVICE);
        ClipData[] previous = new ClipData[1]; ReplayMessageText actions = new ReplayMessageText(activity);
        String body = "文章\nhttps://example.com/a?x=1&y=2\nhttp://example.org/b\nexample.net user@example.net ftp://example.net @fan\nemoji ☕";
        List<String> opened = new ArrayList<>(); TextView text = new TextView(activity); LinearLayout bubble = new LinearLayout(activity);
        Drawable[] original = new Drawable[1];
        try {
            await(activity::hasWindowFocus, "test activity receives focus before clipboard access");
            main(() -> {
                previous[0] = clipboard.getPrimaryClip();
                LinearLayout root = new LinearLayout(activity); root.setPadding(32, 32, 32, 32);
                GradientDrawable background = new GradientDrawable(); background.setColor(Color.WHITE); background.setCornerRadius(12); original[0] = background; bubble.setBackground(background);
                ReplayStyle.text(text, 14, false); text.setTextColor(0xff141414); bubble.addView(text, new LinearLayout.LayoutParams(-2, -2)); root.addView(bubble); activity.setContentView(root);
                actions.bind(text, bubble, body, opened::add);
                check(text.getBreakStrategy() == android.text.Layout.BREAK_STRATEGY_SIMPLE, "received text uses original simple line breaking");
                check(text.getHyphenationFrequency() == android.text.Layout.HYPHENATION_FREQUENCY_NONE, "received text does not add hyphenation");
                Spanned annotated = (Spanned)text.getText();
                check(body.contentEquals(annotated), "annotation preserves original text, Unicode and line breaks");
                check(!text.isTextSelectable(), "text does not use the system selection toolbar");
                ClickableSpan[] links = annotated.getSpans(0, annotated.length(), ClickableSpan.class);
                check(links.length == 2, "only explicit HTTP links are clickable, not bare domains/email/ftp");
                for (ClickableSpan link : links) {
                    String url = body.substring(annotated.getSpanStart(link), annotated.getSpanEnd(link));
                    check(url.equals("https://example.com/a?x=1&y=2") || url.equals("http://example.org/b"), "link range preserves complete URL");
                    TextPaint paint = new TextPaint(); link.updateDrawState(paint);
                    check(paint.getColor() == ReplayMessageText.LINK_COLOR && paint.isUnderlineText(), "links use original purple and underline");
                }
                StyleSpan[] mentions = annotated.getSpans(0, annotated.length(), StyleSpan.class);
                check(mentions.length == 1 && mentions[0].getStyle() == Typeface.ITALIC, "literal fan mention uses italic");
                check("@fan".equals(body.substring(annotated.getSpanStart(mentions[0]), annotated.getSpanEnd(mentions[0]))), "mention spelling is not replaced");
                UnderlineSpan[] underlines = annotated.getSpans(0, annotated.length(), UnderlineSpan.class);
                check(underlines.length == 1 && "@fan".equals(body.substring(annotated.getSpanStart(underlines[0]), annotated.getSpanEnd(underlines[0]))), "literal fan mention uses underline");
            });
            runner.waitForIdleSync();
            touchLink(text, false);
            main(() -> check(opened.size() == 1 && opened.get(0).equals("https://example.com/a?x=1&y=2"), "touching a link invokes its exact target without fetching it in the app"));
            touchLink(text, true);
            await(() -> dialog(actions) != null && dialog(actions).getWindow().getDecorView().hasWindowFocus(), "copy sheet is visible and focused");
            main(() -> {
                Dialog dialog = dialog(actions); check(dialog != null && dialog.isShowing(), "holding text opens copy sheet");
                check(Math.abs(dialog.getWindow().getAttributes().dimAmount - .48f) < .0001f, "copy sheet uses original scrim alpha");
                check(opened.size() == 1, "holding a link does not also open it");
                check(((GradientDrawable)bubble.getBackground()).getColor().getDefaultColor() == 0xffd6d6d6, "selected bubble has original gray highlight");
                TextView copy = find(dialog.getWindow().getDecorView(), "コピー"); check(copy != null, "copy action uses exact Japanese label");
                check(copy.getHeight() == Math.round(50 * activity.getResources().getDisplayMetrics().density), "copy action has original 50dp height");
                check(find(dialog.getWindow().getDecorView(), "キャンセル") != null, "cancel action uses exact Japanese label");
                check(copy.performClick(), "copy button is clickable");
                ClipData result = clipboard.getPrimaryClip(); check(result != null && body.contentEquals(result.getItemAt(0).getText()), "copy puts the entire unmodified body on clipboard");
                check(dialog(actions) == null && bubble.getBackground() == original[0], "copy closes sheet and restores original bubble");
                check(text.performLongClick(), "text can open another copy sheet");
                Dialog cancel = dialog(actions); check(find(cancel.getWindow().getDecorView(), "キャンセル").performClick(), "cancel button closes sheet");
                check(dialog(actions) == null && bubble.getBackground() == original[0], "cancel restores bubble background");
                check(bubble.performLongClick(), "bubble padding supports long press too");
            });
            await(() -> dialog(actions) != null && dialog(actions).getWindow().getDecorView().hasWindowFocus(), "copy sheet receives input focus");
            runner.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
            await(() -> dialog(actions) == null, "back dismisses the focused copy sheet");
            runner.waitForIdleSync();
            main(() -> {
                check(dialog(actions) == null && bubble.getBackground() == original[0] && !activity.isFinishing(), "back dismisses sheet without leaving conversation");
                text.performLongClick(); actions.dismiss(); check(dialog(actions) == null && bubble.getBackground() == original[0], "lifecycle dismissal clears highlight");
            });
            return checks;
        } finally {
            main(() -> { actions.dismiss(); if (previous[0] != null) clipboard.setPrimaryClip(previous[0]); else if (android.os.Build.VERSION.SDK_INT >= 28) clipboard.clearPrimaryClip(); else clipboard.setPrimaryClip(ClipData.newPlainText("", "")); activity.finish(); });
            runner.waitForIdleSync();
        }
    }
    private void touchLink(TextView text, boolean hold) throws Exception {
        float[] point = new float[2];
        main(() -> {
            Spanned content = (Spanned)text.getText(); int offset = content.getSpanStart(content.getSpans(0, content.length(), ClickableSpan.class)[0]);
            android.text.Layout layout = text.getLayout(); int line = layout.getLineForOffset(offset); int[] origin = new int[2]; text.getLocationOnScreen(origin);
            point[0] = origin[0] + text.getTotalPaddingLeft() + layout.getPrimaryHorizontal(offset) + 2;
            point[1] = origin[1] + text.getTotalPaddingTop() + (layout.getLineTop(line) + layout.getLineBottom(line)) / 2f;
        });
        long start = android.os.SystemClock.uptimeMillis(); MotionEvent down = MotionEvent.obtain(start, start, MotionEvent.ACTION_DOWN, point[0], point[1], 0);
        try { runner.sendPointerSync(down); } finally { down.recycle(); }
        if (hold) Thread.sleep(android.view.ViewConfiguration.getLongPressTimeout() + 100);
        MotionEvent up = MotionEvent.obtain(start, android.os.SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, point[0], point[1], 0);
        try { runner.sendPointerSync(up); } finally { up.recycle(); }
        runner.waitForIdleSync();
    }
    private void main(Runnable action) { Throwable[] failure = {null}; runner.runOnMainSync(() -> { try { action.run(); } catch (Throwable error) { failure[0] = error; } }); if (failure[0] != null) throw new AssertionError(failure[0]); }
    private void await(java.util.function.BooleanSupplier ready, String message) throws Exception {
        long until = android.os.SystemClock.uptimeMillis() + 10000;
        while (android.os.SystemClock.uptimeMillis() < until) { boolean[] result = {false}; main(() -> result[0] = ready.getAsBoolean()); if (result[0]) return; Thread.sleep(25); }
        throw new AssertionError(message);
    }
    private void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); checks++; }
    private static Dialog dialog(ReplayMessageText actions) { try { java.lang.reflect.Field f = ReplayMessageText.class.getDeclaredField("dialog"); f.setAccessible(true); return (Dialog)f.get(actions); } catch (Exception e) { throw new AssertionError(e); } }
    private static TextView find(View view, String label) { if (view instanceof TextView && label.contentEquals(((TextView)view).getText())) return (TextView)view; if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup)view).getChildCount(); i++) { TextView found = find(((ViewGroup)view).getChildAt(i), label); if (found != null) return found; } return null; }
}
