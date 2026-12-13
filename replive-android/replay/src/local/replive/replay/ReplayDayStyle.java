package local.replive.replay;

import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.TimeInterpolator;
import android.animation.ValueAnimator;
import android.graphics.Path;
import android.view.View;
import android.view.animation.PathInterpolator;

final class ReplayDayStyle {
    private static final TimeInterpolator EASING = easingPath();
    private ReplayDayStyle() { }
    static int color(int day) { return day < 30 ? 0xff333333 : day < 100 ? 0xff6028ee : day < 200 ? 0xff388af1 : day < 300 ? 0xff5fc83e : day < 400 ? 0xfff3b03e : day < 500 ? 0xffea642b : 0xffe23122; }
    static int heartSize(int day) { return day < 30 ? 16 : day < 100 ? 20 : day < 200 ? 24 : day < 400 ? 28 : 32; }
    static TimeInterpolator easing() { return EASING; }
    static void icon(android.widget.ImageView heart, int size) {
        int pixels=Math.round(size*heart.getResources().getDisplayMetrics().density);
        android.graphics.Bitmap image=android.graphics.Bitmap.createBitmap(pixels,pixels,android.graphics.Bitmap.Config.ALPHA_8);
        image.setDensity(heart.getResources().getDisplayMetrics().densityDpi);
        String ns="http://schemas.android.com/apk/res/android";
        try (android.content.res.XmlResourceParser xml=heart.getResources().getXml(heart.getResources().getIdentifier("ic_heart_filled","drawable",heart.getContext().getPackageName()))) {
            android.graphics.Canvas canvas=new android.graphics.Canvas(image); android.graphics.Paint paint=new android.graphics.Paint(7); paint.setColor(android.graphics.Color.BLACK);
            int count=0;
            for(int event=xml.getEventType();event!=org.xmlpull.v1.XmlPullParser.END_DOCUMENT;event=xml.next()) if(event==org.xmlpull.v1.XmlPullParser.START_TAG) {
                if("vector".equals(xml.getName())) canvas.scale(pixels/Float.parseFloat(xml.getAttributeValue(ns,"viewportWidth")),pixels/Float.parseFloat(xml.getAttributeValue(ns,"viewportHeight")));
                else if("path".equals(xml.getName())) {
                    android.graphics.Path path=androidx.core.graphics.PathParser.createPathFromPathData(xml.getAttributeValue(ns,"pathData"));
                    path.setFillType("evenOdd".equals(xml.getAttributeValue(ns,"fillType"))?android.graphics.Path.FillType.EVEN_ODD:android.graphics.Path.FillType.WINDING);
                    canvas.drawPath(path,paint);count++;
                } else throw new IllegalStateException("Unsupported Day heart resource");
            }
            if(count!=1) throw new IllegalStateException("Day heart requires one opaque path");
        } catch(java.io.IOException | org.xmlpull.v1.XmlPullParserException error) { throw new IllegalStateException("Cannot read Day heart",error); }
        android.graphics.drawable.BitmapDrawable drawable=new android.graphics.drawable.BitmapDrawable(heart.getResources(),image);
        drawable.setAntiAlias(true); drawable.setFilterBitmap(true); drawable.setDither(true); heart.setImageDrawable(drawable);
    }
    private static TimeInterpolator easingPath() {
        // 固定精度的曲线路径，时间到曲线位置的插值仍由Android负责。
        Path path = new Path(); path.moveTo(0, 0);
        for (int step = 1; step <= 1000; step++) {
            float t = step / 1000f, t2 = t * t, t3 = t2 * t;
            path.lineTo(3 * (1 - t) * t2 * .58f + t3, 3 * (1 - t) * t2 + t3);
        }
        return new PathInterpolator(path);
    }
    static ObjectAnimator pulse(View heart, int size) {
        float maximum = (size + 2f) / size;
        ObjectAnimator animation = ObjectAnimator.ofPropertyValuesHolder(heart,
                PropertyValuesHolder.ofFloat(View.SCALE_X, 1, maximum), PropertyValuesHolder.ofFloat(View.SCALE_Y, 1, maximum));
        animation.setDuration(400); animation.setInterpolator(EASING);
        animation.setRepeatCount(ValueAnimator.INFINITE); animation.setRepeatMode(ValueAnimator.REVERSE); animation.start(); return animation;
    }
}
