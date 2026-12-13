package local.replive.replay;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

public final class ReplayApplication extends Application implements Application.ActivityLifecycleCallbacks {
    private final Set<Activity> visible = Collections.newSetFromMap(new IdentityHashMap<Activity, Boolean>());
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable background = () -> { if (visible.isEmpty()) ReplayAlarm.foreground = false; };

    @Override public void onCreate() { super.onCreate(); registerActivityLifecycleCallbacks(this); }
    @Override public void onActivityStarted(Activity activity) {
        visible.add(activity); handler.removeCallbacks(background); ReplayAlarm.foreground = true;
    }
    @Override public void onActivityStopped(Activity activity) {
        visible.remove(activity); scheduleBackground();
    }
    private void scheduleBackground() {
        if (!visible.isEmpty()) return;
        // 跨页面与配置重建保留短暂宽限，不把应用内切换当作退后台。
        handler.removeCallbacks(background); handler.postDelayed(background, 700);
    }
    @Override public void onActivityDestroyed(Activity activity) { if (visible.remove(activity)) scheduleBackground(); }
    @Override public void onActivityCreated(Activity activity, Bundle state) { }
    @Override public void onActivityResumed(Activity activity) { }
    @Override public void onActivityPaused(Activity activity) { }
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
}
