package local.replive.replay;

import android.content.Context;
import android.view.View;
import android.widget.LinearLayout;

final class ReplayRoomRow extends LinearLayout {
    ReplayRoomRow(Context context) {
        super(context);
        android.graphics.drawable.StateListDrawable background = new android.graphics.drawable.StateListDrawable();
        background.addState(new int[]{android.R.attr.state_pressed}, new android.graphics.drawable.ColorDrawable(0xfff0f0f0));
        background.addState(new int[0], new android.graphics.drawable.ColorDrawable(android.graphics.Color.WHITE));
        setBackground(background);
    }

    @Override protected void onMeasure(int width, int height) {
        int[] heights = new int[getChildCount()];
        try {
            // 原行先按内容求最小高度，再让右栏铺满该高度。
            for (int n = 0; n < getChildCount(); n++) {
                LayoutParams params = (LayoutParams)getChildAt(n).getLayoutParams();
                heights[n] = params.height;
                if (params.height == LayoutParams.MATCH_PARENT) params.height = LayoutParams.WRAP_CONTENT;
            }
            super.onMeasure(width, height);
        } finally {
            for (int n = 0; n < getChildCount(); n++) getChildAt(n).getLayoutParams().height = heights[n];
        }
        for (int n = 0; n < getChildCount(); n++) {
            View child = getChildAt(n);
            if (child.getVisibility() == GONE || heights[n] != LayoutParams.MATCH_PARENT) continue;
            LayoutParams params = (LayoutParams)child.getLayoutParams();
            int available = Math.max(0, getMeasuredHeight() - getPaddingTop() - getPaddingBottom() - params.topMargin - params.bottomMargin);
            child.measure(MeasureSpec.makeMeasureSpec(child.getMeasuredWidth(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(available, MeasureSpec.EXACTLY));
        }
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        // Compose 的垂直居中对半像素向上取整，LinearLayout 默认向下取整。
        int available = getHeight() - getPaddingTop() - getPaddingBottom();
        for (int n = 0; n < getChildCount(); n++) {
            View child = getChildAt(n);
            if (child.getVisibility() != GONE) child.offsetTopAndBottom(getPaddingTop()
                    + Math.round((available - child.getMeasuredHeight()) / 2f) - child.getTop());
        }
    }
}
