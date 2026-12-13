package local.replive.replay;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.ExifInterface;
import java.io.File;
import java.io.FileOutputStream;

/** 方向夹具只在私有缓存生成，不修改使用者图片。 */
final class ReplayImageInstrumentTests {
    private int checks;
    static int run(Context context) throws Exception {return new ReplayImageInstrumentTests().fixtures(context);}
    private int fixtures(Context context) throws Exception {
        File file=new File(context.getCacheDir(),"image-direction-"+System.nanoTime()+".jpg");
        Bitmap source=Bitmap.createBitmap(80,40,Bitmap.Config.ARGB_8888);
        int[] colors={Color.RED,Color.GREEN,Color.BLUE,Color.YELLOW};
        for(int y=0;y<40;y++)for(int x=0;x<80;x++)source.setPixel(x,y,colors[(y<20?0:2)+(x<40?0:1)]);
        try {
            try(FileOutputStream output=new FileOutputStream(file)){check(source.compress(Bitmap.CompressFormat.JPEG,100,output),"direction fixture is encoded");}
            int[][] corners={{0,1,2,3},{1,0,3,2},{3,2,1,0},{2,3,0,1},{0,2,1,3},{2,0,3,1},{3,1,2,0},{1,3,0,2}};
            for(int orientation=1;orientation<=8;orientation++) {
                ExifInterface exif=new ExifInterface(file.getAbsolutePath());exif.setAttribute(ExifInterface.TAG_ORIENTATION,""+orientation);exif.saveAttributes();
                verify(ReplayGalleryActivity.image(file,20),orientation,corners[orientation-1],20,10);
                verify(ReplayImageDecoder.decodeLegacy(file,20),orientation,corners[orientation-1],20,10);
                verify(ReplayImageDecoder.decode(file,160),orientation,corners[orientation-1],80,40);
                verify(ReplayImageDecoder.decodeLegacy(file,160),orientation,corners[orientation-1],80,40);
            }
            for(int invalid:new int[]{0,-1,8193}) {
                try{ReplayImageDecoder.decode(file,invalid);throw new AssertionError("Invalid image limit accepted");}catch(IllegalArgumentException expected){checks++;}
                try{ReplayImageDecoder.decodeLegacy(file,invalid);throw new AssertionError("Invalid legacy image limit accepted");}catch(IllegalArgumentException expected){checks++;}
            }
            File missing=new File(context.getCacheDir(),"missing-image-"+System.nanoTime());
            try{ReplayImageDecoder.decode(missing,20);throw new AssertionError("Missing image accepted");}catch(java.io.IOException expected){checks++;}
            try{ReplayImageDecoder.decodeLegacy(missing,20);throw new AssertionError("Missing legacy image accepted");}catch(java.io.IOException expected){checks++;}
            try(FileOutputStream output=new FileOutputStream(file)){output.write(new byte[128]);}
            try{ReplayImageDecoder.decode(file,20);throw new AssertionError("Invalid image bytes accepted");}catch(java.io.IOException expected){checks++;}
            try{ReplayImageDecoder.decodeLegacy(file,20);throw new AssertionError("Invalid legacy image bytes accepted");}catch(java.io.IOException expected){checks++;}
            Bitmap odd=Bitmap.createBitmap(81,41,Bitmap.Config.ARGB_8888);
            try(FileOutputStream output=new FileOutputStream(file)){check(odd.compress(Bitmap.CompressFormat.JPEG,100,output),"odd image fixture is encoded");}finally{odd.recycle();}
            Bitmap fitted=ReplayImageDecoder.decodeLegacy(file,20);try{check(Math.max(fitted.getWidth(),fitted.getHeight())<=20,"legacy JPEG rounding never exceeds the size limit");}finally{fitted.recycle();}
        } finally {source.recycle();if(file.exists() && !file.delete())throw new IllegalStateException("Cannot remove owned image fixture");}
        return checks;
    }
    private void verify(Bitmap image,int orientation,int[] expected,int width,int height) {
        try {
            check(image.getWidth()==(orientation>=5?height:width) && image.getHeight()==(orientation>=5?width:height),"display dimensions honor image orientation="+orientation);
            int[] colors={Color.RED,Color.GREEN,Color.BLUE,Color.YELLOW};
            for(int n=0;n<4;n++){int actual=image.getPixel((n%2==0?1:3)*image.getWidth()/4,(n<2?1:3)*image.getHeight()/4),color=colors[expected[n]];check(Math.abs(Color.red(actual)-Color.red(color))<40 && Math.abs(Color.green(actual)-Color.green(color))<40 && Math.abs(Color.blue(actual)-Color.blue(color))<40,"oriented image quadrant="+n+"; orientation="+orientation);}
        } finally {image.recycle();}
    }
    private void check(boolean value,String message){if(!value)throw new AssertionError(message);checks++;}
}
