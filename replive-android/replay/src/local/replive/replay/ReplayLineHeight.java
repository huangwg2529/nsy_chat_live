package local.replive.replay;

import android.graphics.Paint;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.LineHeightSpan;

final class ReplayLineHeight implements LineHeightSpan {
    private final int height;
    private int ascent = Integer.MIN_VALUE, descent;
    ReplayLineHeight(float pixels) { height = (int)Math.ceil(pixels); }

    @Override public void chooseHeight(CharSequence text, int start, int end, int spanStart, int lineTop, Paint.FontMetricsInt metrics) {
        int natural = metrics.descent - metrics.ascent;
        if (natural <= 0) return;
        if (ascent == Integer.MIN_VALUE) {
            // 原普通字体样式为Top/None/Fixed：增加的行高全部放在基线下方。
            descent = metrics.descent + Math.max(0, height - natural);
            ascent = descent - height;
        }
        metrics.ascent = ascent; metrics.descent = descent;
    }

    static Spannable.Factory factory(float pixels) {
        return new Spannable.Factory() {
            @Override public Spannable newSpannable(CharSequence source) {
                SpannableString text = new SpannableString(source);
                for (ReplayLineHeight previous : text.getSpans(0, text.length(), ReplayLineHeight.class)) text.removeSpan(previous);
                if (text.length() > 0) text.setSpan(new ReplayLineHeight(pixels), 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                return text;
            }
        };
    }
}
