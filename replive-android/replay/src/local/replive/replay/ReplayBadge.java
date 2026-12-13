package local.replive.replay;

import android.content.Context;
import android.view.View;
import android.widget.FrameLayout;

final class ReplayBadge extends FrameLayout {
    ReplayBadge(Context context) {
        super(context);
        setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0,0,view.getWidth(),view.getHeight(),Math.min(view.getWidth(),view.getHeight())/2f);
            }
        });
        setClipToOutline(true);
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        for (int n = 0; n < getChildCount(); n++) {
            View child = getChildAt(n);
            if (child.getVisibility() == GONE) continue;
            int x = getPaddingLeft() + Math.round((getWidth() - getPaddingLeft() - getPaddingRight() - child.getMeasuredWidth()) / 2f);
            int y = getPaddingTop() + Math.round((getHeight() - getPaddingTop() - getPaddingBottom() - child.getMeasuredHeight()) / 2f);
            child.layout(x, y, x + child.getMeasuredWidth(), y + child.getMeasuredHeight());
        }
    }
}
