package local.replive.replay;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.widget.LinearLayout;

final class ReplayDayPill extends LinearLayout {
    private Bitmap shadow;
    private final android.graphics.Paint shadowPaint;
    private int shadowWidth, shadowHeight;
    ReplayDayPill(Context context) { super(context); setWillNotDraw(false); setClipChildren(false); shadowPaint=ReplayDayShadow.paint(getResources().getDisplayMetrics().density); }
    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (getWidth() <= 0 || getHeight() <= 0) return;
        if (canvas.isHardwareAccelerated() && android.os.Build.VERSION.SDK_INT >= 28) {
            int save=canvas.save(); canvas.clipRect(0,0,getWidth(),getHeight());
            canvas.drawRect(0,0,getWidth(),getHeight(),shadowPaint); canvas.restoreToCount(save); return;
        }
        float density = getResources().getDisplayMetrics().density;
        if (shadow == null || shadowWidth != getWidth() || shadowHeight != getHeight()) {
            shadowWidth = getWidth(); shadowHeight = getHeight();
            shadow = ReplayDayShadow.render(shadowWidth,shadowHeight,density);
        }
        int padding = ReplayDayShadow.padding(density), save = canvas.save();
        // 原组件先画白底，再画矩形阴影，最后画文字与心形。
        canvas.clipRect(0,0,getWidth(),getHeight());
        canvas.drawBitmap(shadow,-padding,-padding,null);
        canvas.restoreToCount(save);
    }
    @Override protected void onDetachedFromWindow() { shadow=null; super.onDetachedFromWindow(); }
}
