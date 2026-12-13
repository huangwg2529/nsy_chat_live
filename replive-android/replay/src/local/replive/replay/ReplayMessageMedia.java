package local.replive.replay;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Path;
import android.graphics.RectF;
import android.widget.FrameLayout;

final class ReplayMessageMedia extends FrameLayout {
    private final Path clip = new Path();
    private final float radius;

    ReplayMessageMedia(Context context) {
        super(context);
        radius = 12 * getResources().getDisplayMetrics().density;
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        clip.reset();
        clip.addRoundRect(new RectF(0, 0, width, height),
                new float[]{0, 0, radius, radius, radius, radius, radius, radius}, Path.Direction.CW);
    }

    @Override public void draw(Canvas canvas) {
        int checkpoint = canvas.save();
        canvas.clipPath(clip);
        super.draw(canvas);
        canvas.restoreToCount(checkpoint);
    }
}
