package local.replive.replay;

import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import java.io.File;
import java.io.FileOutputStream;

final class ReplayOriginalUiInstrumentTests {
    static String run(Instrumentation runner, int holdSeconds) throws Exception {
        return run(runner, holdSeconds, false);
    }
    static String run(Instrumentation runner, int holdSeconds, boolean message) throws Exception {
        return run(runner, holdSeconds, message, 0);
    }
    static String run(Instrumentation runner, int holdSeconds, boolean message, int rank) throws Exception {
        return run(runner, holdSeconds, message, rank, false);
    }
    static String run(Instrumentation runner, int holdSeconds, boolean message, int rank, boolean dayComparison) throws Exception {
        return run(runner,holdSeconds,message,rank,dayComparison,545,400);
    }
    static String run(Instrumentation runner, int holdSeconds, boolean message, int rank, boolean dayComparison, int day, int phase) throws Exception {
        if (holdSeconds < 0 || holdSeconds > 120) throw new IllegalArgumentException("Invalid reference hold time");
        if(day<1 || day>36500 || phase<0 || phase>1600) throw new IllegalArgumentException("Invalid Day reference parameters");
        runner.getUiAutomation();
        Intent intent = new Intent(runner.getTargetContext(), ReplayOriginalReferenceActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.putExtra("message_reference", message);
        intent.putExtra("message_rank", rank);
        intent.putExtra("reference_day", (long)day);
        ReplayOriginalReferenceActivity activity = (ReplayOriginalReferenceActivity)runner.startActivitySync(intent);
        try {
            long deadline = android.os.SystemClock.uptimeMillis() + 15000;
            while (activity.failure == null && (activity.compositions == 0 || activity.compose.getWidth() == 0) && android.os.SystemClock.uptimeMillis() < deadline) Thread.sleep(100);
            if (activity.failure != null) throw new AssertionError("Original Compose reference failed", activity.failure);
            if (activity.compositions == 0 || activity.compose.getWidth() == 0) throw new AssertionError("Original Compose did not produce a layout");
            runner.waitForIdleSync(); Thread.sleep(1000);
            float[] scale={0}; Throwable[] phaseFailure={null};
            if(dayComparison) {
                if(android.provider.Settings.Global.getFloat(activity.getContentResolver(),"animator_duration_scale",1) != 0) throw new AssertionError("Day comparison requires the reference animation disabled before launch");
                runner.runOnMainSync(() -> { try { scale[0]=activity.dayPhase(phase); } catch(Throwable error) { phaseFailure[0]=error; } });
                if(phaseFailure[0] != null) throw new AssertionError("Cannot control original Day phase",phaseFailure[0]);
                runner.waitForIdleSync();Thread.sleep(200);
            }
            int[] bounds = new int[4];
            runner.runOnMainSync(() -> { int[] xy = new int[2]; activity.compose.getLocationOnScreen(xy); bounds[0] = xy[0]; bounds[1] = xy[1]; bounds[2] = activity.compose.getWidth(); bounds[3] = activity.compose.getHeight(); });
            Bitmap screen = runner.getUiAutomation().takeScreenshot();
            if (screen == null) throw new AssertionError("No actual screen capture");
            File output = new File(runner.getTargetContext().getCacheDir(), message ? "original-compose-message.png" : "original-compose-day.png");
            int dark = 0, colored = 0, outside = 0;
            try {
                for (int y = bounds[1]; y < bounds[1] + bounds[3]; y++) for (int x = bounds[0]; x < bounds[0] + bounds[2]; x++) {
                    int color = screen.getPixel(x, y), r = android.graphics.Color.red(color), g = android.graphics.Color.green(color), b = android.graphics.Color.blue(color);
                    if (r < 180 && g < 180 && b < 180) dark++;
                    if (Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b)) > 30) colored++;
                }
                int background = android.graphics.Color.rgb(243, 243, 243);
                for (int y = Math.max(0, bounds[1] - 1); y <= Math.min(screen.getHeight() - 1, bounds[1] + bounds[3]); y++) for (int x = Math.max(0, bounds[0] - 1); x <= Math.min(screen.getWidth() - 1, bounds[0] + bounds[2]); x++) {
                    if ((x < bounds[0] || x == bounds[0] + bounds[2] || y < bounds[1] || y == bounds[1] + bounds[3]) && screen.getPixel(x, y) != background) outside++;
                }
                try (FileOutputStream stream = new FileOutputStream(output)) { if (!screen.compress(Bitmap.CompressFormat.PNG, 100, stream)) throw new AssertionError("Cannot write reference frame"); }
            } finally { screen.recycle(); }
            if (message ? dark < 50 : Math.max(dark,colored) < 500) throw new AssertionError("Original component frame is blank");
            if (!message && outside != 0) throw new AssertionError("Original component draws outside the measured bounds: " + outside);
            if (!message && Math.abs(bounds[3] - 32 * activity.getResources().getDisplayMetrics().density) > 1) throw new AssertionError("Original Day height is not 32dp: " + bounds[3]);
            String[] semantics = {null}; Throwable[] semanticsFailure = {null};
            runner.runOnMainSync(() -> { try { semantics[0] = activity.semantics(); if (message) activity.message.inspectAvatar(); } catch (Throwable error) { semanticsFailure[0] = error; } });
            if (semanticsFailure[0] != null) throw new AssertionError("Cannot inspect original Compose semantics", semanticsFailure[0]);
            String expected = message ? activity.message.body : "Day " + day;
            if (!semantics[0].contains(expected)) throw new AssertionError("Original Compose semantics do not expose the exact expected text");
            if (holdSeconds > 0) Thread.sleep(holdSeconds * 1000L);
            String comparison = "";
            if (message) { runner.runOnMainSync(activity::finish); runner.waitForIdleSync(); comparison = "\n" + ReplayOriginalMessageComparison.run(runner, activity.message, bounds); }
            else if (dayComparison) {
                runner.runOnMainSync(activity::finish); runner.waitForIdleSync(); comparison = "\n" + ReplayOriginalDayComparison.run(runner, bounds,day,phase,scale[0],activity.originalHeart);
            }
            return "Replay original UI: rendered; SHA-256 verified; kind=" + (message ? "message" : "day") + "; compositions=" + activity.compositions + "; bounds=" + java.util.Arrays.toString(bounds) + "; dark=" + dark + "; colored=" + colored + "; outside=" + outside + "; frame=" + output + comparison;
        } finally { runner.runOnMainSync(activity::finish); runner.waitForIdleSync(); }
    }
}
