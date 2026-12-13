package local.replive.replay;

import android.graphics.Typeface;
import android.widget.TextView;

final class ReplayStyle {
    private ReplayStyle() { }

    static void text(TextView view, int size, boolean bold) {
        view.setTextSize(size);
        view.setTypeface(font(view, bold ? "noto_sans_jp_bold" : "noto_sans_jp_regular"));
        view.setLetterSpacing(0);
        view.setIncludeFontPadding(false);
        setParagraphHeight(view, size * 1.55f);
    }

    static void bold(TextView view) {
        view.setTypeface(font(view, "noto_sans_jp_bold"));
        setParagraphHeight(view, view.getTextSize() / view.getResources().getDisplayMetrics().scaledDensity * 1.55f);
    }

    static void day(TextView view) {
        if (view instanceof ReplayTextView) ((ReplayTextView)view).paragraphHeight(0);
        view.setTextSize(14);
        Typeface base = font(view, "rubik_medium_italic");
        view.setTypeface(android.os.Build.VERSION.SDK_INT >= 28 ? Typeface.create(base, 600, true) : Typeface.create(base, Typeface.BOLD));
        view.setLetterSpacing(0);
        view.setIncludeFontPadding(false);
        view.setSpannableFactory(android.text.Spannable.Factory.getInstance());
        android.text.SpannableString label = new android.text.SpannableString(view.getText());
        for (ReplayLineHeight previous : label.getSpans(0, label.length(), ReplayLineHeight.class)) label.removeSpan(previous);
        view.setText(label);
        setLineHeight(view, 14);
    }

    private static Typeface font(TextView view, String name) {
        int id = view.getResources().getIdentifier(name, "font", view.getContext().getPackageName());
        if (id == 0) throw new IllegalStateException("Missing original font " + name);
        return view.getResources().getFont(id);
    }

    private static void setLineHeight(TextView view, float sp) {
        int pixels = Math.round(sp * view.getResources().getDisplayMetrics().scaledDensity);
        android.graphics.Paint.FontMetricsInt metrics = view.getPaint().getFontMetricsInt();
        view.setLineSpacing(pixels - (metrics.descent - metrics.ascent), 1);
    }

    private static void setParagraphHeight(TextView view, float sp) {
        if (view instanceof ReplayTextView) ((ReplayTextView)view).paragraphHeight(sp * view.getResources().getDisplayMetrics().scaledDensity);
        view.setLineSpacing(0, 1);
        view.setSpannableFactory(ReplayLineHeight.factory(sp * view.getResources().getDisplayMetrics().scaledDensity));
        view.setText(view.getText(), TextView.BufferType.SPANNABLE);
    }
}
