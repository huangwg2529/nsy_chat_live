package local.replive.replay;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import java.io.File;
import java.io.IOException;

/** 只读解码，按方向显示并限制长边；头像保留独立的填充尺寸规则。 */
final class ReplayImageDecoder {
    static final String MISSING_MESSAGE = "图片不存在！";
    private ReplayImageDecoder() { }
    static Bitmap decode(File file,int maximum) throws IOException {
        requireSize(maximum);
        return android.os.Build.VERSION.SDK_INT>=28?Api28.decode(file,maximum):decodeLegacy(file,maximum);
    }
    static Bitmap decodeLegacy(File file,int maximum) throws IOException {
        requireSize(maximum);BitmapFactory.Options options=new BitmapFactory.Options();options.inJustDecodeBounds=true;
        BitmapFactory.decodeFile(file.getAbsolutePath(),options);
        if(options.outWidth<1 || options.outHeight<1)throw new IOException("Invalid image dimensions");
        options.inSampleSize=1;while(options.outWidth/options.inSampleSize>maximum || options.outHeight/options.inSampleSize>maximum)options.inSampleSize*=2;
        options.inJustDecodeBounds=false;options.inScaled=false;
        Bitmap image=BitmapFactory.decodeFile(file.getAbsolutePath(),options);
        if(image==null)throw new IOException("Cannot decode image");
        if(image.getWidth()>maximum || image.getHeight()>maximum) {
            double scale=Math.min(maximum/(double)image.getWidth(),maximum/(double)image.getHeight());
            Bitmap fitted=Bitmap.createScaledBitmap(image,Math.max(1,(int)Math.round(image.getWidth()*scale)),Math.max(1,(int)Math.round(image.getHeight()*scale)),true);
            if(fitted!=image)image.recycle();image=fitted;
        }
        return orient(image,orientation(file));
    }
    static int orientation(File file) {
        try{return new ExifInterface(file.getAbsolutePath()).getAttributeInt(ExifInterface.TAG_ORIENTATION,ExifInterface.ORIENTATION_NORMAL);}
        catch(IOException ignored){return ExifInterface.ORIENTATION_NORMAL;}
    }
    static Bitmap orient(Bitmap decoded,int orientation) {
        Matrix transform=new Matrix();
        switch(orientation) {
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:transform.setScale(-1,1);break;
            case ExifInterface.ORIENTATION_ROTATE_180:transform.setRotate(180);break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL:transform.setScale(1,-1);break;
            case ExifInterface.ORIENTATION_TRANSPOSE:transform.setRotate(90);transform.postScale(-1,1);break;
            case ExifInterface.ORIENTATION_ROTATE_90:transform.setRotate(90);break;
            case ExifInterface.ORIENTATION_TRANSVERSE:transform.setRotate(270);transform.postScale(-1,1);break;
            case ExifInterface.ORIENTATION_ROTATE_270:transform.setRotate(270);break;
            default:return decoded;
        }
        Bitmap rotated=Bitmap.createBitmap(decoded,0,0,decoded.getWidth(),decoded.getHeight(),transform,true);
        if(rotated!=decoded)decoded.recycle();return rotated;
    }
    private static void requireSize(int maximum){if(maximum<1 || maximum>8192)throw new IllegalArgumentException("Invalid image size limit");}
    private static final class Api28 {
        static Bitmap decode(File file,int maximum) throws IOException {
            return android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(file),(decoder,info,source) -> {
                int width=info.getSize().getWidth(),height=info.getSize().getHeight();
                double scale=Math.min(1d,maximum/(double)Math.max(width,height));
                if(scale<1d)decoder.setTargetSize(Math.max(1,(int)Math.round(width*scale)),Math.max(1,(int)Math.round(height*scale)));
                decoder.setAllocator(android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE);
                decoder.setOnPartialImageListener(error -> false);
            });
        }
    }
}
