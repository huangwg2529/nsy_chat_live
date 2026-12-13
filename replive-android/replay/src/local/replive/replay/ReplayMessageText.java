package local.replive.replay;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.text.style.StyleSpan;
import android.text.style.UnderlineSpan;
import android.util.Patterns;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ReplayMessageText {
    static final int LINK_COLOR = 0xff4000f7;
    private static final Pattern LINKS = Pattern.compile("(" + Patterns.WEB_URL.pattern() + "+|@fan)");
    private final Activity activity;
    private Dialog dialog;
    private Runnable restoreSelection;

    ReplayMessageText(Activity activity) { this.activity = activity; }

    static SpannableString annotated(String body, Consumer<String> openLink) {
        SpannableString result = new SpannableString(body);
        Matcher matcher = LINKS.matcher(body);
        while (matcher.find()) {
            String found = matcher.group();
            if (found.startsWith("http")) {
                result.setSpan(new ClickableSpan() {
                    @Override public void onClick(View view) { openLink.accept(found); }
                    @Override public void updateDrawState(TextPaint paint) { paint.setColor(LINK_COLOR); paint.setUnderlineText(true); }
                }, matcher.start(), matcher.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if ("@fan".equals(found)) {
                result.setSpan(new StyleSpan(Typeface.ITALIC), matcher.start(), matcher.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                result.setSpan(new UnderlineSpan(), matcher.start(), matcher.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        return result;
    }

    void bind(TextView text, View bubble, String body, Consumer<String> openLink) {
        text.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE);
        text.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
        text.setTextIsSelectable(false);
        text.setText(annotated(body, url -> { if (dialog == null) openLink.accept(url); }));
        text.setMovementMethod(LinkMovementMethod.getInstance());
        View.OnLongClickListener show = view -> { show(bubble, body); return true; };
        text.setOnLongClickListener(show); bubble.setOnLongClickListener(show);
    }

    private void show(View bubble, String body) {
        dismiss();
        bubble.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        Drawable original = bubble.getBackground();
        GradientDrawable highlight = original instanceof GradientDrawable && original.getConstantState() != null
                ? (GradientDrawable)original.getConstantState().newDrawable().mutate() : rounded(0xffd6d6d6);
        highlight.setColor(0xffd6d6d6); bubble.setBackground(highlight);
        Dialog sheet = new Dialog(activity); sheet.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = new LinearLayout(activity); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(dp(16), 0, dp(16), dp(20));
        TextView copy = action("コピー", LINK_COLOR), cancel = action("キャンセル", 0xff141414);
        root.addView(copy, new LinearLayout.LayoutParams(-1, dp(50)));
        LinearLayout.LayoutParams cancelLayout = new LinearLayout.LayoutParams(-1, dp(50)); cancelLayout.topMargin = dp(10); root.addView(cancel, cancelLayout);
        copy.setOnClickListener(view -> {
            ClipboardManager clipboard = (ClipboardManager)activity.getSystemService(Context.CLIPBOARD_SERVICE);
            clipboard.setPrimaryClip(ClipData.newPlainText("", body));
            Toast.makeText(activity, "コピーしました", Toast.LENGTH_SHORT).show(); dismiss();
        });
        cancel.setOnClickListener(view -> dismiss()); sheet.setContentView(root); sheet.setCanceledOnTouchOutside(true);
        Runnable restore = () -> { if (dialog == sheet) { bubble.setBackground(original); dialog = null; restoreSelection = null; } };
        sheet.setOnDismissListener(ignored -> restore.run());
        dialog = sheet;
        restoreSelection = restore;
        Window window = sheet.getWindow(); window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT)); window.setGravity(Gravity.BOTTOM);
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND); window.setDimAmount(.48f);
        sheet.show(); window.setLayout(-1, -2);
    }

    void dismiss() { if (dialog != null) { Dialog previous = dialog; Runnable restore = restoreSelection; previous.dismiss(); restore.run(); } }
    private TextView action(String label, int color) {
        TextView view = new TextView(activity); view.setText(label); ReplayStyle.text(view, 14, false); view.setTextColor(color); view.setGravity(Gravity.CENTER); view.setBackground(rounded(Color.WHITE)); return view;
    }
    private GradientDrawable rounded(int color) { GradientDrawable shape = new GradientDrawable(); shape.setColor(color); shape.setCornerRadius(dp(10)); return shape; }
    private int dp(int value) { return Math.round(value * activity.getResources().getDisplayMetrics().density); }
}
