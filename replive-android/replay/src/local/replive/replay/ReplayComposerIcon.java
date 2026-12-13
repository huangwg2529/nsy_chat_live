package local.replive.replay;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.BitmapDrawable;
import android.widget.ImageView;

/** 原Compose单色向量使用alpha缓存，保持染色后的抗锯齿。 */
final class ReplayComposerIcon {
    private ReplayComposerIcon() { }
    static void apply(ImageView view) {
        int pixels=Math.round(32*view.getResources().getDisplayMetrics().density);
        Bitmap image=Bitmap.createBitmap(pixels,pixels,Bitmap.Config.ALPHA_8);
        image.setDensity(view.getResources().getDisplayMetrics().densityDpi);
        String ns="http://schemas.android.com/apk/res/android";
        try(android.content.res.XmlResourceParser xml=view.getResources().getXml(view.getResources().getIdentifier("ic_sparkles","drawable",view.getContext().getPackageName()))) {
            Canvas canvas=new Canvas(image);Paint paint=new Paint(7);paint.setColor(Color.BLACK);paint.setStyle(Paint.Style.STROKE);paint.setStrokeJoin(Paint.Join.ROUND);
            int paths=0;
            for(int event=xml.getEventType();event!=org.xmlpull.v1.XmlPullParser.END_DOCUMENT;event=xml.next())if(event==org.xmlpull.v1.XmlPullParser.START_TAG) {
                if("vector".equals(xml.getName()))canvas.scale(pixels/Float.parseFloat(xml.getAttributeValue(ns,"viewportWidth")),pixels/Float.parseFloat(xml.getAttributeValue(ns,"viewportHeight")));
                else if("path".equals(xml.getName())) {
                    if(xml.getAttributeIntValue(ns,"fillColor",-1)!=Color.TRANSPARENT || xml.getAttributeIntValue(ns,"strokeColor",0)!=Color.BLACK || xml.getAttributeIntValue(ns,"strokeLineJoin",-1)!=1)throw new IllegalStateException("Unsupported composer icon path");
                    Path path=androidx.core.graphics.PathParser.createPathFromPathData(xml.getAttributeValue(ns,"pathData"));
                    path.setFillType(xml.getAttributeIntValue(ns,"fillType",0)==1?Path.FillType.EVEN_ODD:Path.FillType.WINDING);
                    paint.setStrokeWidth(Float.parseFloat(xml.getAttributeValue(ns,"strokeWidth")));canvas.drawPath(path,paint);paths++;
                } else throw new IllegalStateException("Unsupported composer icon element");
            }
            if(paths!=2)throw new IllegalStateException("Composer icon requires two original stroke paths");
        }catch(java.io.IOException | org.xmlpull.v1.XmlPullParserException error){throw new IllegalStateException("Cannot read original composer icon",error);}
        BitmapDrawable drawable=new BitmapDrawable(view.getResources(),image);drawable.setAntiAlias(true);drawable.setFilterBitmap(true);drawable.setDither(true);view.setImageDrawable(drawable);
    }
}
