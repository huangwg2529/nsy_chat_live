package local.replive.replay;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.media.ExifInterface;
import java.io.File;
import java.io.FileOutputStream;

final class ReplayAvatarInstrumentTests {
    private int checks;
    static int run(Context context) throws Exception { return new ReplayAvatarInstrumentTests().test(context); }

    private int test(Context context) throws Exception {
        for (int[] size : new int[][]{{512, 512, 128, 4}, {1000, 500, 128, 2}, {64, 32, 128, 1}}) {
            BitmapFactory.Options options = new BitmapFactory.Options(); options.outWidth = size[0]; options.outHeight = size[1];
            ReplayAvatarDecoder.configure(options, size[2]);
            check(options.inSampleSize == size[3], "power-of-two avatar sampling follows fill constraints");
            check(options.inScaled == (size[0] == 1000), "only residual downscaling uses decoder density scaling");
            check(options.inTargetDensity <= options.inDensity, "avatars never upscale during decoding");
        }
        for (int invalid : new int[]{0, -1, 8193}) {
            try { ReplayAvatarDecoder.decode(new File(context.getCacheDir(), "unused-avatar"), invalid); throw new AssertionError("Invalid size accepted"); }
            catch (IllegalArgumentException expected) { checks++; }
        }
        File file = new File(context.getCacheDir(), "avatar-decode-test-" + System.nanoTime() + ".jpg");
        Bitmap source = Bitmap.createBitmap(80, 40, Bitmap.Config.ARGB_8888);
        for (int y = 0; y < 40; y++) for (int x = 0; x < 80; x++) source.setPixel(x, y, y < 20 ? (x < 40 ? Color.RED : Color.GREEN) : (x < 40 ? Color.BLUE : Color.YELLOW));
        try {
            try (FileOutputStream out = new FileOutputStream(file)) { if (!source.compress(Bitmap.CompressFormat.JPEG, 100, out)) throw new AssertionError("Cannot create decoder fixture"); }
            int[][] corners = {{0, 1, 2, 3}, {1, 0, 3, 2}, {3, 2, 1, 0}, {2, 3, 0, 1}, {0, 2, 1, 3}, {2, 0, 3, 1}, {3, 1, 2, 0}, {1, 3, 0, 2}};
            for (int orientation = 1; orientation <= 8; orientation++) {
                ExifInterface exif = new ExifInterface(file.getAbsolutePath()); exif.setAttribute(ExifInterface.TAG_ORIENTATION, Integer.toString(orientation)); exif.saveAttributes();
                verify(ReplayAvatarDecoder.decodeLegacy(file, 20), orientation, corners[orientation - 1]);
                verify(ReplayAvatarDecoder.decode(file, 20), orientation, corners[orientation - 1]);
            }
            File missing = new File(context.getCacheDir(), "missing-avatar-" + System.nanoTime());
            try { ReplayAvatarDecoder.decode(missing, 32); throw new AssertionError("Missing avatar accepted"); }
            catch (java.io.IOException expected) { checks++; }
        } finally { source.recycle(); if (file.exists() && !file.delete()) throw new IllegalStateException("Cannot remove decoder fixture"); }
        return checks;
    }
    private void verify(Bitmap decoded, int orientation, int[] expected) {
        Bitmap readable = decoded.getConfig() == Bitmap.Config.HARDWARE ? decoded.copy(Bitmap.Config.ARGB_8888, false) : decoded;
        try {
            boolean swapped = orientation >= 5;
            check(readable.getWidth() == (swapped ? 20 : 40) && readable.getHeight() == (swapped ? 40 : 20), "decoded dimensions preserve crop aspect and EXIF rotation");
            int[] colors = {Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW};
            for (int i = 0; i < 4; i++) {
                int x = (i % 2 == 0 ? 1 : 3) * readable.getWidth() / 4, y = (i < 2 ? 1 : 3) * readable.getHeight() / 4;
                int actual = readable.getPixel(x, y), color = colors[expected[i]];
                check(Math.abs(Color.red(actual) - Color.red(color)) < 40 && Math.abs(Color.green(actual) - Color.green(color)) < 40 && Math.abs(Color.blue(actual) - Color.blue(color)) < 40, "EXIF orientation preserves the expected quadrant");
            }
        } finally { if (readable != decoded) readable.recycle(); decoded.recycle(); }
    }
    private void check(boolean value, String message) { if (!value) throw new AssertionError(message); checks++; }
}
