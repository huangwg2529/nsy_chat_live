package local.replive.replay;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

final class ReplayVisibilityInstrumentTests {
    private final Instrumentation runner;
    private final List<Activity> activities = new ArrayList<>();
    private int checks;
    ReplayVisibilityInstrumentTests(Instrumentation runner) { this.runner = runner; }

    int run() throws Exception {
        try {
            Activity first = runner.startActivitySync(new Intent(runner.getTargetContext(), ReplayTextTestActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            activities.add(first);
            await(first::hasWindowFocus, "first test page has focus");
            check(ReplayAlarm.foreground, "visible first page suppresses background notifications");
            Instrumentation.ActivityMonitor monitor = runner.addMonitor(ReplayTextTestActivity.class.getName(), null, false);
            Activity second;
            try {
                main(() -> first.startActivity(new Intent(first, ReplayTextTestActivity.class)));
                second = monitor.waitForActivityWithTimeout(10000);
                check(second != null && second != first, "second page is a distinct Activity"); activities.add(second);
            } finally { runner.removeMonitor(monitor); }
            await(second::hasWindowFocus, "covering page has focus"); Thread.sleep(850);
            check(ReplayAlarm.foreground, "covered first page does not clear app visibility");
            main(second::finish); await(first::hasWindowFocus, "return restores first page focus"); Thread.sleep(850);
            check(ReplayAlarm.foreground, "returning between pages keeps app visible");
            try (java.io.InputStream command = new android.os.ParcelFileDescriptor.AutoCloseInputStream(runner.getUiAutomation().executeShellCommand("input keyevent KEYCODE_HOME"))) {
                byte[] buffer = new byte[256]; while (command.read(buffer) != -1) { }
            }
            await(() -> !first.hasWindowFocus() && !ReplayAlarm.foreground, "HOME moves all pages to background");
            check(!first.isFinishing(), "HOME does not finish the page");
            main(() -> runner.getTargetContext().startActivity(new Intent(runner.getTargetContext(), ReplayTextTestActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)));
            await(() -> first.hasWindowFocus() && ReplayAlarm.foreground, "bringing task back restores visibility");
            check(!first.isDestroyed(), "foreground restoration reuses the existing page");
            return checks;
        } finally {
            for (int i = activities.size() - 1; i >= 0; i--) { Activity activity = activities.get(i); main(() -> { if (!activity.isDestroyed()) activity.finish(); }); }
            runner.waitForIdleSync();
        }
    }
    private void main(Runnable action) { Throwable[] failure = {null}; runner.runOnMainSync(() -> { try { action.run(); } catch (Throwable error) { failure[0] = error; } }); if (failure[0] != null) throw new AssertionError(failure[0]); }
    private void await(BooleanSupplier ready, String message) throws Exception {
        long until = android.os.SystemClock.uptimeMillis() + 10000;
        while (android.os.SystemClock.uptimeMillis() < until) { boolean[] value = {false}; main(() -> value[0] = ready.getAsBoolean()); if (value[0]) { checks++; return; } Thread.sleep(25); }
        throw new AssertionError(message);
    }
    private void check(boolean value, String message) { if (!value) throw new AssertionError(message); checks++; }
}
