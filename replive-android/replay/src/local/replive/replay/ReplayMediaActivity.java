package local.replive.replay;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.os.Bundle;
import android.os.Build;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.MediaController;
import android.widget.TextView;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ReplayMediaActivity extends Activity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final List<ReplayData.Message> items = new ArrayList<>();
    private FrameLayout content;
    private TextView title, detail, indexLabel;
    private ReplayVideoView video;
    private String roomId, roomName;
    private int current, generation, videoPosition, duration;
    private volatile ReplayState roomState;
    private boolean startPlayback = true;
    private boolean resumeVideo, resumed, videoPrepared;
    private long selectedId;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        roomId = getIntent().getStringExtra("room_id"); roomName = getIntent().getStringExtra("name");
        selectedId = saved == null ? getIntent().getLongExtra("message_id", -1) : saved.getLong("message_id", -1);
        videoPosition = saved == null ? 0 : saved.getInt("video_position");
        startPlayback = saved == null || saved.getBoolean("video_playing", true);
        getWindow().setStatusBarColor(Color.BLACK); getWindow().setNavigationBarColor(Color.BLACK); getWindow().getDecorView().setSystemUiVisibility(0);
        FrameLayout root = new FrameLayout(this); root.setBackgroundColor(Color.BLACK);
        if (Build.VERSION.SDK_INT >= 35) root.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom); return insets;
        });
        content = new FrameLayout(this); root.addView(content, new FrameLayout.LayoutParams(-1, -1));
        FrameLayout header = new FrameLayout(this); header.setBackgroundColor(0x7a000000); header.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout information = new LinearLayout(this); information.setOrientation(LinearLayout.VERTICAL); information.setGravity(Gravity.CENTER); information.setPadding(dp(40), 0, dp(40), 0);
        title = label("", 12); information.addView(title, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout dateLine = new LinearLayout(this); dateLine.setGravity(Gravity.CENTER); detail = label("", 10); dateLine.addView(detail, new LinearLayout.LayoutParams(-2, -2)); ImageView chevron = new ImageView(this); chevron.setImageResource(getResources().getIdentifier("ic_chevron_right_white", "drawable", getPackageName())); LinearLayout.LayoutParams chevronLayout = new LinearLayout.LayoutParams(dp(10), dp(10)); chevronLayout.leftMargin = dp(4); dateLine.addView(chevron, chevronLayout); information.addView(dateLine, new LinearLayout.LayoutParams(-1, -2)); header.addView(information, new FrameLayout.LayoutParams(-1, -2));
        ImageButton close = icon("ic_cross", android.R.drawable.ic_menu_close_clear_cancel, "閉じる"); close.setOnClickListener(v -> finish()); header.addView(close, new FrameLayout.LayoutParams(dp(52), -1, Gravity.LEFT));
        root.addView(header, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        FrameLayout footer = new FrameLayout(this); footer.setBackgroundColor(0x7a000000); LinearLayout albumButton = new LinearLayout(this); albumButton.setGravity(Gravity.CENTER_VERTICAL); albumButton.setPadding(0, 0, dp(12), 0);
        ImageButton gridIcon = icon("ic_window", android.R.drawable.ic_dialog_dialer, "アルバム"); gridIcon.setOnClickListener(v -> album()); albumButton.addView(gridIcon, new LinearLayout.LayoutParams(dp(40), dp(40)));
        indexLabel = label("", 14); indexLabel.setPadding(dp(4), 0, 0, 0); indexLabel.setContentDescription("アルバム"); indexLabel.setOnClickListener(v -> album()); albumButton.addView(indexLabel, new LinearLayout.LayoutParams(-2, -1)); footer.addView(albumButton, new FrameLayout.LayoutParams(-2, -1, Gravity.RIGHT));
        root.addView(footer, new FrameLayout.LayoutParams(-1, dp(48), Gravity.BOTTOM)); setContentView(root);
        worker.execute(() -> {
            try (ReplayData data = new ReplayData(this)) {
                ReplayState state = new ReplayState(this);
                List<ReplayData.Message> loaded;
                if (roomId != null && !roomId.isEmpty()) {
                    loaded = ReplayGalleryActivity.mediaList(data, roomId, state.displayFrame(data,roomId));
                    if (roomName == null) for (ReplayData.Room room : data.rooms()) if (roomId.equals(room.id)) { roomName = room.name; break; }
                } else {
                    loaded = new ArrayList<>(); String requestedPath = getIntent().getStringExtra("path");
                    for (ReplayData.Room room : data.rooms()) {
                        List<ReplayData.Message> candidates = ReplayGalleryActivity.mediaList(data, room.id, state.displayFrame(data,room.id)); boolean found = false;
                        for (ReplayData.Message candidate : candidates) if ((selectedId >= 0 && candidate.id == selectedId) || (selectedId < 0 && requestedPath != null && requestedPath.equals(candidate.media))) { found = true; break; }
                        if (found) { loaded = candidates; roomId = room.id; roomName = room.name; break; }
                    }
                }
                if(roomId == null || roomId.isEmpty()) throw new IOException("Media room is unavailable");
                duration = data.room(roomId).duration; roomState = state.forRoom(data,roomId);
                sourceStart = data.room(roomId).sourceStart;
                normalDates = state.normalDates();
                int selected = -1; String path = getIntent().getStringExtra("path");
                for (int i = 0; i < loaded.size(); i++) if ((selectedId >= 0 && loaded.get(i).id == selectedId) || (selectedId < 0 && path != null && path.equals(loaded.get(i).media))) { selected = i; break; }
                if (selected < 0) throw new IOException("Media is not available at replay time");
                final List<ReplayData.Message> available = loaded; final long wanted = loaded.get(selected).id;
                runOnUiThread(() -> {
                    if (isDestroyed()) return; ReplayClock.Frame currentFrame = roomState.displayFrame(duration); int start = -1;
                    for (ReplayData.Message message : available) if (currentFrame.includes(message.day, message.second)) { if (message.id == wanted) start = items.size(); items.add(message); }
                    if (start < 0) error(getIntent().getIntExtra("type", 0)); else show(start, true);
                });
            } catch (Exception e) { runOnUiThread(() -> { if (!isDestroyed()) error(getIntent().getIntExtra("type", 0)); }); }
        });
    }

    private void show(int position, boolean initial) {
        show(position, initial, false);
    }
    private void show(int position, boolean initial, boolean reload) {
        if (position < 0 || position >= items.size()) return;
        ReplayData.Message target = items.get(position);
        if (duration > 0 && !roomState.displayFrame(duration).includes(target.day, target.second)) { error(target.type); return; }
        current = position; ReplayData.Message message = items.get(current); selectedId = message.id;
        if (video != null) { video.stopPlayback(); video = null; } videoPrepared = false;
        if (!initial) { videoPosition = 0; startPlayback = true; }
        int token = ++generation; content.removeAllViews();
        title.setText(roomName == null ? "" : roomName); detail.setText(date(message.day) + " " + String.format(Locale.ROOT, "%d:%02d", message.second / 3600, message.second / 60 % 60));
        indexLabel.setText((current + 1) + " / " + items.size());
        worker.execute(() -> {
            Bitmap bitmap = null;
            try (ReplayData data = new ReplayData(this)) {
                if (reload) SAFSource.invalidateMedia(this, message.media);
                File file = data.media(message.media);
                if (message.type == 2) bitmap = ReplayGalleryActivity.image(file, Math.min(2400, Math.max(getResources().getDisplayMetrics().widthPixels, getResources().getDisplayMetrics().heightPixels)));
                final Bitmap ready = bitmap;
                runOnUiThread(() -> {
                    if (isDestroyed() || token != generation) { if (ready != null) ready.recycle(); return; }
                    if (message.type == 2) { ZoomImage image = new ZoomImage(); image.setImageBitmap(ready); content.addView(image, new FrameLayout.LayoutParams(-1, -1)); }
                    else {
                        video = new ReplayVideoView(this); content.addView(video, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
                        MediaController controls = new MediaController(this); controls.setAnchorView(video); video.setMediaController(controls); video.setVideoPath(file.getAbsolutePath());
                        ReplayVideoView playerView = video;
                        video.setOnPreparedListener(player -> {
                            if (isDestroyed() || token != generation) return;
                            videoPrepared = true;
                            if (videoPosition > 0) playerView.seekTo(videoPosition);
                            if (resumed && startPlayback) playerView.start(); else resumeVideo = startPlayback;
                        });
                        video.setOnErrorListener((player, what, extra) -> { if (!isDestroyed() && token == generation) error(3); return true; });
                    }
                });
            } catch (Exception e) { if (bitmap != null) bitmap.recycle(); runOnUiThread(() -> { if (!isDestroyed() && token == generation) error(message.type); }); }
        });
    }

    private void album() {
        if (getIntent().getBooleanExtra("from_gallery", false)) { finish(); return; }
        if (roomId != null && !roomId.isEmpty()) { Intent intent = new Intent(this, ReplayGalleryActivity.class); intent.putExtra("room_id", roomId); intent.putExtra("name", roomName); startActivity(intent); }
        finish();
    }
    private void error(int type) {
        generation++; if (video != null) { video.stopPlayback(); video = null; } videoPrepared = false;
        content.removeAllViews(); LinearLayout failure = new LinearLayout(this); failure.setOrientation(LinearLayout.VERTICAL); failure.setGravity(Gravity.CENTER);
        TextView error = label(type == 3 ? "動画の読み込みに失敗しました" : "画像の読み込みに失敗しました", 14);
        error.setPadding(dp(20), 0, dp(20), dp(12)); failure.addView(error, new LinearLayout.LayoutParams(-1, -2));
        if (current >= 0 && current < items.size() && items.get(current).id == selectedId) {
            ImageButton retry = icon("ic_refresh", android.R.drawable.ic_popup_sync, "再読み込み"); retry.setTooltipText("再読み込み");
            retry.setOnClickListener(v -> { retry.setEnabled(false); show(current, false, true); }); failure.addView(retry, new LinearLayout.LayoutParams(dp(52), dp(52)));
        }
        content.addView(failure, new FrameLayout.LayoutParams(-1, -1));
    }
    private String sourceStart;
    private boolean normalDates;
    private String date(int day) { return ReplayDates.display(day, sourceStart, normalDates); }
    private TextView label(String text, int size) { TextView view = new TextView(this); view.setText(text); ReplayStyle.text(view, size, false); view.setTextColor(Color.WHITE); view.setGravity(Gravity.CENTER); return view; }
    private ImageButton icon(String name, int fallback, String description) { ImageButton button = new ImageButton(this); int resource = getResources().getIdentifier(name, "drawable", getPackageName()); button.setImageResource(resource == 0 ? fallback : resource); button.setColorFilter(Color.WHITE); button.setBackgroundColor(Color.TRANSPARENT); button.setPadding(dp(12), dp(12), dp(12), dp(12)); button.setContentDescription(description); return button; }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private final class ZoomImage extends ImageView {
        private final Matrix matrix = new Matrix();
        private float zoom = 1, translationX, translationY, base = 1;
        private int imageWidth, imageHeight;
        private boolean multiTouch;
        private final ScaleGestureDetector scaling;
        private final GestureDetector gestures;
        ZoomImage() {
            super(ReplayMediaActivity.this); setScaleType(ScaleType.MATRIX);
            scaling = new ScaleGestureDetector(getContext(), new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector detector) {
                    float previous = zoom; zoom = Math.max(1, Math.min(5, zoom * detector.getScaleFactor()));
                    float ratio = zoom / previous; translationX = detector.getFocusX() - (detector.getFocusX() - translationX) * ratio; translationY = detector.getFocusY() - (detector.getFocusY() - translationY) * ratio;
                    update(); return true;
                }
            });
            gestures = new GestureDetector(getContext(), new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent event) { return true; }
                @Override public boolean onDoubleTap(MotionEvent event) { zoom = zoom > 1 ? 1 : 2.5f; translationX = event.getX() - imageWidth * base * zoom / 2; translationY = event.getY() - imageHeight * base * zoom / 2; update(); return true; }
                @Override public boolean onScroll(MotionEvent first, MotionEvent last, float dx, float dy) { if (zoom > 1 && !scaling.isInProgress()) { translationX -= dx; translationY -= dy; update(); } return true; }
                @Override public boolean onFling(MotionEvent first, MotionEvent last, float vx, float vy) {
                    if (first != null && !multiTouch && zoom == 1 && !scaling.isInProgress() && Math.abs(last.getX() - first.getX()) > dp(60) && Math.abs(vx) > Math.abs(vy)) { show(current + (vx < 0 ? 1 : -1), false); return true; } return false;
                }
            });
        }
        @Override public void setImageBitmap(Bitmap bitmap) { imageWidth = bitmap.getWidth(); imageHeight = bitmap.getHeight(); super.setImageBitmap(bitmap); update(); }
        @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) { super.onSizeChanged(w, h, oldw, oldh); zoom = 1; update(); }
        private void update() {
            if (imageWidth == 0 || imageHeight == 0 || getWidth() == 0 || getHeight() == 0) return;
            base = Math.min((float) getWidth() / imageWidth, (float) getHeight() / imageHeight); float width = imageWidth * base * zoom, height = imageHeight * base * zoom;
            translationX = width <= getWidth() ? (getWidth() - width) / 2 : Math.max(getWidth() - width, Math.min(0, translationX));
            translationY = height <= getHeight() ? (getHeight() - height) / 2 : Math.max(getHeight() - height, Math.min(0, translationY));
            matrix.setScale(base * zoom, base * zoom); matrix.postTranslate(translationX, translationY); setImageMatrix(matrix);
        }
        @Override public boolean onTouchEvent(MotionEvent event) { if (event.getActionMasked() == MotionEvent.ACTION_DOWN) multiTouch = false; if (event.getPointerCount() > 1) multiTouch = true; scaling.onTouchEvent(event); gestures.onTouchEvent(event); return true; }
    }
    @Override protected void onSaveInstanceState(Bundle out) { super.onSaveInstanceState(out); out.putLong("message_id", selectedId); out.putInt("video_position", video == null ? videoPosition : video.getCurrentPosition()); out.putBoolean("video_playing", video == null || !videoPrepared ? startPlayback : (resumed ? video.isPlaying() : resumeVideo)); }
    @Override protected void onPause() { resumed = false; if (video != null) { videoPosition = video.getCurrentPosition(); resumeVideo = videoPrepared ? video.isPlaying() : startPlayback; startPlayback = resumeVideo; video.pause(); } super.onPause(); }
    @Override protected void onResume() {
        super.onResume(); resumed = true;
        if (!items.isEmpty() && duration > 0) {
            ReplayClock.Frame frame = roomState.displayFrame(duration); int position = -1;
            for (int i = items.size() - 1; i >= 0; i--) if (!frame.includes(items.get(i).day, items.get(i).second)) items.remove(i);
            for (int i = 0; i < items.size(); i++) if (items.get(i).id == selectedId) position = i;
            if (position < 0) { generation++; indexLabel.setText(""); error(getIntent().getIntExtra("type", 0)); return; }
            current = position; indexLabel.setText((current + 1) + " / " + items.size());
        }
        if (video != null && resumeVideo) video.start();
    }
    @Override protected void onDestroy() { generation++; worker.shutdownNow(); if (video != null) video.stopPlayback(); super.onDestroy(); }
}
