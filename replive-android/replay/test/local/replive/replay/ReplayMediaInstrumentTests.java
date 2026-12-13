package local.replive.replay;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.ListView;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

/** Uses only the debug app's imported archive; no private media is packaged with tests. */
final class ReplayMediaInstrumentTests {
    private final Instrumentation runner;
    private final List<Activity> activities = new ArrayList<>();
    private int checks;
    private ReplayMediaInstrumentTests(Instrumentation runner) { this.runner = runner; }
    static String run(Instrumentation runner) throws Exception { return new ReplayMediaInstrumentTests(runner).run(); }

    private String run() throws Exception {
        SharedPreferences prefs = runner.getTargetContext().getSharedPreferences("offline_replay", 0);
        SharedPreferences reads = runner.getTargetContext().getSharedPreferences("offline_replay.read", 0);
        Map<String, ?> saved = new HashMap<>(prefs.getAll()), savedReads = new HashMap<>(reads.getAll());
        ReplayRoomTestState roomStates = new ReplayRoomTestState(runner.getTargetContext());
        try {
            ReplayActivity chat = (ReplayActivity)start(ReplayActivity.class, null);
            await(() -> (Boolean)get(chat, "resumed") && !(Boolean)get(chat, "importing") && get(chat, "data") != null, "imported archive is ready");
            int duration = ((ReplayData)get(chat, "data")).duration;
            require(ReplayAlarm.foreground, "chat counts as visible app");
            ReplayMenuActivity menu = (ReplayMenuActivity)start(ReplayMenuActivity.class, new Intent().putExtra("room_id", ((ReplayData)get(chat, "data")).rooms().get(0).id));
            await(menu::hasWindowFocus, "chat menu is visible"); Thread.sleep(850);
            require(ReplayAlarm.foreground, "chat menu suppresses background notifications");
            main(menu::finish); await(chat::hasWindowFocus, "closing menu returns to chat");
            prefs.edit().putLong("anchor_day", ReplayClock.japanDay(System.currentTimeMillis())).putLong("offset_days", duration)
                    .putBoolean("loop", false).putLong("timeline_revision", prefs.getLong("timeline_revision", 0) + 1).commit();
            roomStates.finishAll((ReplayData)get(chat,"data"));
            for (int type : new int[]{2, 3}) {
                ReplayData.Message message = select(type);
                await(() -> (Boolean)get(chat, "resumed") && !(Boolean)get(chat, "importing") && get(chat, "data") != null, "chat archive is ready");
                main(() -> {
                    ReplayData data = (ReplayData)get(chat, "data"); ReplayData.Room selected = null;
                    for (ReplayData.Room r : data.rooms()) if (message.roomId.equals(r.id)) selected = r;
                    require(selected != null, "media room exists"); set(chat, "room", selected); set(chat, "inChat", true);
                    ((View)get(chat, "homePanel")).setVisibility(View.GONE); ((View)get(chat, "chatPanel")).setVisibility(View.VISIBLE);
                    invoke(chat, "updateHeader"); invoke(chat, "openUnread");
                    List<ReplayData.Message> visible = (List<ReplayData.Message>)get(chat, "visible");
                    visible.clear(); visible.addAll(data.messages(message.roomId, new ReplayClock.Frame(message.day, message.second, 0, false), null, 4)); Collections.reverse(visible);
                    set(chat, "viewPinnedHistory", true); set(chat, "moreLater", true); ((BaseAdapter)get(chat, "adapter")).notifyDataSetChanged();
                    for (int n = 0; n < visible.size(); n++) if (visible.get(n).id == message.id) ((ListView)get(chat, "list")).setSelectionFromTop(n, 0);
                });
                await(() -> mediaButton(chat, message) != null, "actual chat media row is visible");
                int[] anchor = new int[2]; main(() -> { ListView list = (ListView)get(chat, "list"); anchor[0] = list.getFirstVisiblePosition(); anchor[1] = list.getChildAt(0).getTop(); });
                Instrumentation.ActivityMonitor monitor = runner.addMonitor(ReplayMediaActivity.class.getName(), null, false);
                ReplayMediaActivity viewer;
                try {
                    main(() -> require(mediaButton(chat, message).performClick(), "chat media click is handled"));
                    viewer = (ReplayMediaActivity)monitor.waitForActivityWithTimeout(10000); require(viewer != null, "chat click opens local viewer"); activities.add(viewer);
                } finally { runner.removeMonitor(monitor); }
                if (type == 2) { await(() -> displayedImage(viewer) != null, "local image decoded and displayed"); capture("local-media-image.png"); }
                else playback(viewer);
                Thread.sleep(850); require(ReplayAlarm.foreground, "local image/video viewer counts as visible app");
                main(viewer::onBackPressed);
                await(() -> (Boolean)get(chat, "resumed") && !(Boolean)get(chat, "importing"), "return resumes chat");
                main(() -> { ListView list = (ListView)get(chat, "list"); require(list.getFirstVisiblePosition() == anchor[0] && list.getChildAt(0).getTop() == anchor[1], "media return preserves chat scroll position"); });
                gallery(message);
            }
            return "Replay local media: " + checks + " checks passed; real archive, preferences restored";
        } finally {
            for (int n = activities.size() - 1; n >= 0; n--) { Activity activity = activities.get(n); main(() -> { if (!activity.isDestroyed()) activity.finish(); }); }
            runner.waitForIdleSync(); restore(prefs, saved); restore(reads, savedReads);roomStates.close();
            if (!saved.equals(prefs.getAll()) || !savedReads.equals(reads.getAll())) throw new AssertionError("Test preferences were not restored");
            ReplayAlarm.reschedule(runner.getTargetContext());
        }
    }
    private ReplayData.Message select(int type) {
        File file = new File(runner.getTargetContext().getFilesDir(), "replay/replay.db");
        try (SQLiteDatabase db = SQLiteDatabase.openDatabase(file.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
             Cursor c = db.rawQuery("SELECT id,room_id,media_path,day,second FROM messages WHERE type=? AND media_path<>'' ORDER BY day,second,id LIMIT 1", new String[]{Integer.toString(type)})) {
            require(c.moveToFirst(), "imported archive contains requested media type"); ReplayData.Message m = new ReplayData.Message();
            m.id = c.getLong(0); m.roomId = c.getString(1); m.media = c.getString(2); m.day = c.getInt(3); m.second = c.getInt(4); m.type = type;
            try(ReplayData data=new ReplayData(runner.getTargetContext())){m.day-=data.room(m.roomId).firstDay;}catch(Exception error){throw new AssertionError(error);}return m;
        }
    }
    private void playback(ReplayMediaActivity viewer) throws Exception {
        await(() -> get(viewer, "video") != null && ((ReplayVideoView)get(viewer, "video")).isPlaying(), "local video starts playback");
        ReplayVideoView video = (ReplayVideoView)get(viewer, "video");
        await(() -> video.getCurrentPosition() > 200 && varied(video.getBitmap(48, 48)), "video has a real rendered frame and advancing playhead");
        capture("local-media-video.png");
        View[] pauseButton = new View[1];
        main(() -> {
            long now = android.os.SystemClock.uptimeMillis();
            android.view.MotionEvent down = android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_DOWN, video.getWidth() / 2f, video.getHeight() / 2f, 0);
            android.view.MotionEvent up = android.view.MotionEvent.obtain(now, now + 1, android.view.MotionEvent.ACTION_UP, video.getWidth() / 2f, video.getHeight() / 2f, 0);
            try { video.dispatchTouchEvent(down); video.dispatchTouchEvent(up); } finally { down.recycle(); up.recycle(); }
            android.widget.MediaController controls = (android.widget.MediaController)get(video, "controls");
            require(controls.isShowing(), "tapping video opens actual playback controls");
            int id = viewer.getResources().getIdentifier("pause", "id", "android"); pauseButton[0] = controls.findViewById(id);
            require(pauseButton[0] != null && pauseButton[0].isShown(), "native play/pause button is visible");
        });
        int[] position = new int[1]; main(() -> { require(pauseButton[0].performClick(), "native pause button handles click"); position[0] = video.getCurrentPosition(); });
        Thread.sleep(400);
        main(() -> require(!video.isPlaying() && Math.abs(video.getCurrentPosition() - position[0]) < 150, "pause stops playback"));
        int[] target = new int[1]; main(() -> { target[0] = video.getDuration() / 2; video.seekTo(target[0]); });
        await(() -> Math.abs(video.getCurrentPosition() - target[0]) < 1200, "local video supports seeking");
        main(() -> require(pauseButton[0].performClick(), "native play button handles click")); await(video::isPlaying, "video resumes after pause and seek");
        Activity cover = start(ReplayGalleryActivity.class, new Intent().putExtra("room_id", viewer.getIntent().getStringExtra("room_id")));
        await(() -> !(Boolean)get(viewer, "resumed") && !video.isPlaying(), "covering viewer pauses video");
        Thread.sleep(850); require(ReplayAlarm.foreground, "gallery covering a video remains foreground");
        main(cover::finish); await(() -> (Boolean)get(viewer, "resumed") && video.isPlaying(), "returning to viewer resumes video");
        main(() -> video.seekTo(Math.max(0, video.getDuration() - 1000)));
        await(() -> !video.isPlaying(), "video can reach end without crashing");
        main(video::start); await(() -> video.isPlaying() && video.getCurrentPosition() < 1500, "completed video can play again");
    }
    private void gallery(ReplayData.Message message) throws Exception {
        ReplayGalleryActivity gallery = (ReplayGalleryActivity)start(ReplayGalleryActivity.class, new Intent().putExtra("room_id", message.roomId));
        await(() -> !(Boolean)get(gallery, "loading") && !((List<?>)get(gallery, "items")).isEmpty(), "gallery lists local archive media");
        Thread.sleep(850); require(ReplayAlarm.foreground, "gallery counts as visible app");
        int[] index = {-1}; main(() -> {
            List<ReplayData.Message> items = (List<ReplayData.Message>)get(gallery, "items");
            for (int n = 0; n < items.size(); n++) if (items.get(n).id == message.id) index[0] = n;
            require(index[0] >= 0, "gallery contains selected real media"); ((GridView)get(gallery, "grid")).setSelection(index[0]);
        });
        await(() -> { GridView grid = (GridView)get(gallery, "grid"); return index[0] >= grid.getFirstVisiblePosition() && index[0] <= grid.getLastVisiblePosition(); }, "gallery media tile is visible");
        Instrumentation.ActivityMonitor monitor = runner.addMonitor(ReplayMediaActivity.class.getName(), null, false);
        ReplayMediaActivity viewer;
        try {
            main(() -> { GridView grid = (GridView)get(gallery, "grid"); require(grid.performItemClick(grid.getChildAt(index[0] - grid.getFirstVisiblePosition()), index[0], message.id), "gallery tile click is handled"); });
            viewer = (ReplayMediaActivity)monitor.waitForActivityWithTimeout(10000); require(viewer != null, "gallery click opens local viewer"); activities.add(viewer);
        } finally { runner.removeMonitor(monitor); }
        if (message.type == 2) await(() -> displayedImage(viewer) != null, "gallery image is displayed");
        else await(() -> get(viewer, "video") != null && ((ReplayVideoView)get(viewer, "video")).isPlaying(), "gallery video plays locally");
        main(viewer::onBackPressed); await(() -> !gallery.isFinishing() && gallery.hasWindowFocus(), "closing media returns to gallery");
        main(gallery::finish);
    }
    private Activity start(Class<? extends Activity> type, Intent extras) {
        Intent intent = new Intent(runner.getTargetContext(), type).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (extras != null) intent.putExtras(extras); Activity activity = runner.startActivitySync(intent); activities.add(activity); return activity;
    }
    private void await(BooleanSupplier predicate, String message) throws Exception {
        long until = System.currentTimeMillis() + 15000;
        while (System.currentTimeMillis() < until) {
            boolean[] result = {false}; main(() -> result[0] = predicate.getAsBoolean());
            if (result[0]) { checks++; return; } Thread.sleep(50);
        }
        throw new AssertionError(message);
    }
    private void main(Runnable action) {
        Throwable[] failure = {null};
        runner.runOnMainSync(() -> { try { action.run(); } catch (Throwable error) { failure[0] = error; } });
        if (failure[0] != null) throw new AssertionError(failure[0]);
    }
    private void capture(String name) throws Exception {
        runner.waitForIdleSync();
        Bitmap screenshot = runner.getUiAutomation().takeScreenshot();
        require(screenshot != null, "device screenshot is available");
        try (java.io.FileOutputStream output = new java.io.FileOutputStream(new File(runner.getTargetContext().getCacheDir(), name))) {
            if (!screenshot.compress(Bitmap.CompressFormat.PNG, 100, output)) throw new AssertionError("Cannot capture media evidence");
        } finally { screenshot.recycle(); }
    }
    private View mediaButton(ReplayActivity chat, ReplayData.Message message) {
        View root = (View)get(chat, "list"); View image = tag(root, message.type == 3 ? "video:" + message.media : message.media);
        return image == null ? null : message.type == 3 ? (View)image.getParent() : image;
    }
    private View tag(View root, String wanted) {
        if (wanted.equals(root.getTag())) return root;
        if (root instanceof ViewGroup) for (int n = 0; n < ((ViewGroup)root).getChildCount(); n++) { View found = tag(((ViewGroup)root).getChildAt(n), wanted); if (found != null) return found; }
        return null;
    }
    private Bitmap displayedImage(ReplayMediaActivity viewer) {
        ViewGroup content = (ViewGroup)get(viewer, "content");
        if (content.getChildCount() == 1 && content.getChildAt(0) instanceof ImageView) {
            ImageView image = (ImageView)content.getChildAt(0);
            if (image.getDrawable() instanceof BitmapDrawable && image.getWidth() > 0 && image.getHeight() > 0) return ((BitmapDrawable)image.getDrawable()).getBitmap();
        }
        return null;
    }
    private boolean varied(Bitmap bitmap) {
        if (bitmap == null) return false;
        try {
            Set<Integer> colors = new java.util.HashSet<>();
            for (int y = bitmap.getHeight() / 4; y < bitmap.getHeight() * 3 / 4; y++) for (int x = bitmap.getWidth() / 4; x < bitmap.getWidth() * 3 / 4; x++) colors.add(bitmap.getPixel(x, y) & 0x00f0f0f0);
            return colors.size() > 12;
        }
        finally { bitmap.recycle(); }
    }
    private void require(boolean value, String message) { if (!value) throw new AssertionError(message); checks++; }
    private static Object get(Object object, String name) { try { Field f = object.getClass().getDeclaredField(name); f.setAccessible(true); return f.get(object); } catch (Exception e) { throw new AssertionError(e); } }
    private static void set(Object object, String name, Object value) { try { Field f = object.getClass().getDeclaredField(name); f.setAccessible(true); f.set(object, value); } catch (Exception e) { throw new AssertionError(e); } }
    private static void invoke(Object object, String name) { try { Method m = object.getClass().getDeclaredMethod(name); m.setAccessible(true); m.invoke(object); } catch (Exception e) { throw new AssertionError(e); } }
    private static void restore(SharedPreferences prefs, Map<String, ?> saved) {
        SharedPreferences.Editor edit = prefs.edit().clear();
        for (Map.Entry<String, ?> item : saved.entrySet()) {
            String key = item.getKey(); Object value = item.getValue();
            if (value instanceof String) edit.putString(key, (String)value); else if (value instanceof Long) edit.putLong(key, (Long)value);
            else if (value instanceof Integer) edit.putInt(key, (Integer)value); else if (value instanceof Boolean) edit.putBoolean(key, (Boolean)value);
            else if (value instanceof Float) edit.putFloat(key, (Float)value); else if (value instanceof Set) edit.putStringSet(key, (Set<String>)value);
            else throw new AssertionError("Unsupported preference type");
        }
        if (!edit.commit()) throw new AssertionError("Cannot restore test preferences");
    }
}
