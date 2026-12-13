package local.replive.replay;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;

final class ReplayDayShadow {
    private ReplayDayShadow() { }
    static Paint paint(float density) {
        Paint paint = new Paint(7); paint.setColor(Color.TRANSPARENT); paint.setShadowLayer(20 * density,0,0,0x14000000); return paint;
    }
    static int padding(float density) { return (int)Math.ceil(40 * density); }
    static Bitmap render(int width, int height, float density) {
        if (width <= 0 || height <= 0 || density <= 0) throw new IllegalArgumentException("Shadow dimensions");
        int padding = padding(density);
        Bitmap image = Bitmap.createBitmap(width + 2 * padding, height + 2 * padding, Bitmap.Config.ARGB_8888);
        new Canvas(image).drawRect(padding, padding, padding + width, padding + height, paint(density));
        return image;
    }
}
