package local.replive.replay;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.File;
import java.io.IOException;

/** 按原头像目标尺寸解码，API29起采用原ImageDecoder路径。 */
final class ReplayAvatarDecoder {
    private ReplayAvatarDecoder() { }

    static Bitmap decode(File file, int target) throws IOException {
        if (target < 1 || target > 8192) throw new IllegalArgumentException("Invalid avatar target size");
        if (android.os.Build.VERSION.SDK_INT >= 29) return Api29.decode(file, target);
        return decodeLegacy(file, target);
    }

    static Bitmap decodeLegacy(File file, int target) throws IOException {
        if (target < 1 || target > 8192) throw new IllegalArgumentException("Invalid avatar target size");
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), options);
        if (options.outWidth <= 0 || options.outHeight <= 0) throw new IOException("Cannot read avatar dimensions");
        int orientation = ReplayImageDecoder.orientation(file);
        configure(options, target);
        options.inJustDecodeBounds = false;
        Bitmap decoded = BitmapFactory.decodeFile(file.getAbsolutePath(), options);
        if (decoded == null) throw new IOException("Cannot decode avatar");
        return ReplayImageDecoder.orient(decoded, orientation);
    }

    static void configure(BitmapFactory.Options options, int target) {
        if (target < 1 || target > 8192 || options.outWidth <= 0 || options.outHeight <= 0) throw new IllegalArgumentException("Invalid avatar dimensions");
        options.inSampleSize = Math.max(1, Math.min(Integer.highestOneBit(options.outWidth / target), Integer.highestOneBit(options.outHeight / target)));
        double scale = Math.min(1d, Math.max(target / (options.outWidth / (double)options.inSampleSize), target / (options.outHeight / (double)options.inSampleSize)));
        options.inScaled = scale != 1d;
        options.inDensity = options.inScaled ? Integer.MAX_VALUE : 0;
        options.inTargetDensity = options.inScaled ? (int)Math.round(Integer.MAX_VALUE * scale) : 0;
        options.inPreferredConfig = options.outConfig == Bitmap.Config.RGBA_F16 ? Bitmap.Config.RGBA_F16 : Bitmap.Config.ARGB_8888;
    }

    private static final class Api29 {
        static Bitmap decode(File file, int target) throws IOException {
            return android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(file), (decoder, info, source) -> {
                int width = info.getSize().getWidth(), height = info.getSize().getHeight();
                double scale = Math.min(1d, Math.max(target / (double)width, target / (double)height));
                if (scale < 1d) decoder.setTargetSize(Math.max(1, (int)Math.round(width * scale)), Math.max(1, (int)Math.round(height * scale)));
                decoder.setAllocator(android.graphics.ImageDecoder.ALLOCATOR_HARDWARE);
                decoder.setMemorySizePolicy(android.graphics.ImageDecoder.MEMORY_POLICY_DEFAULT);
                decoder.setUnpremultipliedRequired(false);
                decoder.setOnPartialImageListener(error -> false);
            });
        }
    }
}
