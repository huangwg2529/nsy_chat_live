package local.replive.replay;

import android.content.Context;
import android.text.Layout;
import android.widget.TextView;

final class ReplayTextView extends TextView {
    private float paragraphHeight;
    private int tailPadding;
    ReplayTextView(Context context) { super(context); }
    void paragraphHeight(float pixels) { paragraphHeight = pixels; requestLayout(); }
    @Override public int getCompoundPaddingBottom() { return super.getCompoundPaddingBottom() + tailPadding; }
    @Override protected void onMeasure(int width, int height) {
        tailPadding = 0;
        super.onMeasure(width, height);
        Layout layout = getLayout(); CharSequence text = getText();
        if (paragraphHeight <= 0 || text.length() == 0 || text.charAt(text.length() - 1) != '\n' || layout == null) return;
        // Android不会把段落span应用到结尾空行；原Compose也为该空行单独补齐高度。
        int last = layout.getLineCount() - 1;
        tailPadding = Math.max(0, (int)Math.ceil(paragraphHeight) - (layout.getLineBottom(last) - layout.getLineTop(last)));
        if (tailPadding != 0) super.onMeasure(width, height);
    }
}
