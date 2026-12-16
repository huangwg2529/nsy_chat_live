package local.replive.replay;

import android.app.Activity;
import android.content.Intent;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.MediaMetadataRetriever;
import android.os.Build;
import android.os.Bundle;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ReplayGalleryActivity extends Activity {
    private final ExecutorService workers = Executors.newFixedThreadPool(2);
    private final List<ReplayData.Message> items = new ArrayList<>();
    private final Set<String> failed = new HashSet<>();
    private final Map<String, List<Tile>> pending = new HashMap<>();
    private final LruCache<String, Thumbnail> cache = new LruCache<String, Thumbnail>(12 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Thumbnail image) { return image.bitmap.getAllocationByteCount(); }
    };
    private GridView grid;
    private GalleryAdapter adapter;
    private TextView empty;
    private String roomId, roomName;
    private int restoredPosition, restoredTop, duration;
    private volatile int thumbnailGeneration;
    private boolean loading;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        roomId = getIntent().getStringExtra("room_id"); roomName = getIntent().getStringExtra("name");
        if (state != null) { restoredPosition = state.getInt("position"); restoredTop = state.getInt("top"); }
        getWindow().setStatusBarColor(Color.WHITE); getWindow().setNavigationBarColor(Color.WHITE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setBackgroundColor(Color.WHITE);
        if (Build.VERSION.SDK_INT >= 35) root.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom); return insets;
        });
        FrameLayout header = new FrameLayout(this);
        TextView title = label("アルバム", 16, 0xff141414); ReplayStyle.bold(title);
        header.addView(title, new FrameLayout.LayoutParams(-1, -1));
        ImageButton back = new ImageButton(this); int backIcon = getResources().getIdentifier("ic_chevron_left", "drawable", getPackageName());
        back.setImageResource(backIcon == 0 ? android.R.drawable.ic_media_previous : backIcon); back.setColorFilter(0xff141414); back.setBackgroundColor(Color.TRANSPARENT); back.setPadding(dp(12), dp(10), dp(12), dp(10)); back.setContentDescription("戻る"); back.setOnClickListener(v -> finish());
        header.addView(back, new FrameLayout.LayoutParams(dp(48), -1, Gravity.LEFT)); root.addView(header, new LinearLayout.LayoutParams(-1, dp(44)));
        FrameLayout body = new FrameLayout(this); body.setBackgroundColor(0xffebebeb);
        grid = new GridView(this); grid.setNumColumns(3); grid.setHorizontalSpacing(dp(1)); grid.setVerticalSpacing(dp(1)); grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setPadding(0, 0, 0, 0); grid.setClipToPadding(false); grid.setBackgroundColor(0xffebebeb);
        adapter = new GalleryAdapter(); grid.setAdapter(adapter);
        grid.setOnItemClickListener((parent, view, position, id) -> {
            Intent intent = new Intent(this, ReplayMediaActivity.class); mediaExtras(intent, roomId, roomName, items.get(position));
            intent.putExtra("from_gallery", true); startActivity(intent);
        });
        body.addView(grid, new FrameLayout.LayoutParams(-1, -1));
        empty = label("", 14, 0xffa3a3a3); body.addView(empty, new FrameLayout.LayoutParams(-1, -1));
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1)); setContentView(root);
        loadGallery();
    }
    private void loadGallery() {
        if (loading || isDestroyed()) return; loading = true;
        int firstPosition = grid.getFirstVisiblePosition(); long firstId = firstPosition < items.size() ? items.get(firstPosition).id : -1;
        View firstView = grid.getChildAt(0); int firstTop = firstView == null ? restoredTop : firstView.getTop();
        workers.execute(() -> {
            try (ReplayData data = new ReplayData(this)) {
                duration = data.room(roomId).duration; roomState = new ReplayState(this).forRoom(data,roomId);
                List<ReplayData.Message> loaded = mediaList(data, roomId, roomState.displayFrame(duration));
                runOnUiThread(() -> {
                    if (isDestroyed()) return; loading = false; items.clear(); items.addAll(loaded); pruneFuture(); adapter.notifyDataSetChanged();
                    empty.setText(items.isEmpty() ? "写真・動画がありません" : ""); empty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
                    int restore = Math.min(restoredPosition, Math.max(0, items.size() - 1));
                    if (firstId >= 0) for (int i = 0; i < items.size(); i++) if (items.get(i).id == firstId) { restore = i; break; }
                    if (firstId >= 0 || restoredPosition > 0 || firstTop != 0) grid.setSelectionFromTop(restore, firstTop);
                });
            } catch (Exception e) { runOnUiThread(() -> { if (!isDestroyed()) { loading = false; empty.setText("画像の読み込みに失敗しました"); empty.setVisibility(View.VISIBLE); } }); }
        });
    }

    static List<ReplayData.Message> mediaList(ReplayData data, String room, ReplayClock.Frame frame) {
        List<ReplayData.Message> result = new ArrayList<>(); if (room == null || room.isEmpty()) return result;
        ReplayData.Message before = null;
        while (!Thread.currentThread().isInterrupted()) {
            List<ReplayData.Message> page = data.messages(room, frame, before, 80);
            for (ReplayData.Message message : page) if (message.type == 2 || message.type == 3) result.add(message);
            if (page.size() < 80) break; before = page.get(page.size() - 1);
        }
        return result;
    }
    static void mediaExtras(Intent intent, String room, String name, ReplayData.Message message) {
        intent.putExtra("room_id", room); intent.putExtra("message_id", message.id); intent.putExtra("path", message.media);
        intent.putExtra("type", message.type); intent.putExtra("name", name); intent.putExtra("day", message.day); intent.putExtra("second", message.second);
    }
    static Bitmap image(File file, int maximum) throws IOException {
        return ReplayImageDecoder.decode(file, maximum);
    }
    static Thumbnail thumbnail(Context context, ReplayData.Message message, int size) throws Exception {
        try (ReplayData data = new ReplayData(context)) {
            File file = data.media(message.media); if (message.type == 2) return new Thumbnail(image(file, size), "");
            MediaMetadataRetriever retriever = new MediaMetadataRetriever();
            try {
                retriever.setDataSource(file.getAbsolutePath()); String duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                long seconds = duration == null ? 0 : Long.parseLong(duration) / 1000;
                Bitmap frame = Build.VERSION.SDK_INT >= 27 ? retriever.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, size, size) : retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                if (frame == null) throw new IOException("No video frame");
                if (frame.getWidth() > size || frame.getHeight() > size) {
                    float scale = Math.min((float) size / frame.getWidth(), (float) size / frame.getHeight());
                    Bitmap smaller = Bitmap.createScaledBitmap(frame, Math.max(1, (int) (frame.getWidth() * scale)), Math.max(1, (int) (frame.getHeight() * scale)), true);
                    if (smaller != frame) frame.recycle(); frame = smaller;
                }
                return new Thumbnail(frame, String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60));
            } finally { retriever.release(); }
        }
    }
    private final class GalleryAdapter extends BaseAdapter {
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int position) { return items.get(position); }
        @Override public long getItemId(int position) { return position >= 0 && position < items.size() ? items.get(position).id : android.widget.AdapterView.INVALID_ROW_ID; }
        @Override public View getView(int position, View old, ViewGroup parent) {
            Tile tile = old instanceof Tile ? (Tile) old : new Tile(); ReplayData.Message message = items.get(position);
            int side = grid.getColumnWidth();
            if (side < 1) side = Math.max(1, ((grid.getWidth() > 0 ? grid.getWidth() : getResources().getDisplayMetrics().widthPixels) - dp(2)) / 3);
            final int thumbnailSize = Math.min(side, 512);
            tile.setLayoutParams(new android.widget.AbsListView.LayoutParams(side, side)); String key = message.type + ":" + message.media;
            tile.setTag(key); tile.setContentDescription(message.type == 3 ? "動画" : "写真"); tile.picture.setImageDrawable(null); tile.duration.setText(""); tile.duration.setVisibility(View.GONE);
            Thumbnail ready = cache.get(key);
            if (ready != null) tile.show(ready);
            else if (failed.contains(key)) tile.failure(message.type);
            else {
                List<Tile> waiting = pending.get(key);
                if (waiting != null) { if (!waiting.contains(tile)) waiting.add(tile); return tile; }
                waiting = new ArrayList<>(); waiting.add(tile); pending.put(key, waiting);
                final int generation = thumbnailGeneration;
                workers.execute(() -> {
                if (isDestroyed() || generation != thumbnailGeneration) return;
                try {
                    Thumbnail result = thumbnail(getApplicationContext(), message, thumbnailSize);
                    runOnUiThread(() -> {
                        if (isDestroyed() || generation != thumbnailGeneration) { result.bitmap.recycle(); return; } cache.put(key, result);
                        List<Tile> readyTiles = pending.remove(key);
                        if (readyTiles != null) for (Tile target : readyTiles) if (key.equals(target.getTag())) target.show(result);
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        if (isDestroyed() || generation != thumbnailGeneration) return; failed.add(key); List<Tile> failedTiles = pending.remove(key);
                        if (failedTiles != null) for (Tile target : failedTiles) if (key.equals(target.getTag())) target.failure(message.type);
                    });
                }
                });
            }
            return tile;
        }
    }
    private final class Tile extends FrameLayout {
        final ImageView picture; final TextView duration;
        Tile() {
            super(ReplayGalleryActivity.this); setBackgroundColor(0xffebebeb); picture = new ImageView(getContext()); picture.setScaleType(ImageView.ScaleType.CENTER_CROP); addView(picture, new FrameLayout.LayoutParams(-1, -1));
            duration = label("", 12, Color.WHITE); duration.setPadding(dp(6), 0, dp(6), 0); android.graphics.drawable.GradientDrawable badgeShape = new android.graphics.drawable.GradientDrawable(); badgeShape.setColor(0x3d000000); badgeShape.setCornerRadius(dp(999)); duration.setBackground(badgeShape);
            FrameLayout.LayoutParams badge = new FrameLayout.LayoutParams(-2, -2, Gravity.LEFT | Gravity.BOTTOM); badge.setMargins(dp(4), 0, 0, dp(4)); addView(duration, badge);
        }
        void show(Thumbnail thumbnail) { picture.setImageBitmap(thumbnail.bitmap); duration.setText(thumbnail.duration); duration.setVisibility(thumbnail.duration.isEmpty() ? View.GONE : View.VISIBLE); }
        void failure(int type) { duration.setText(type == 3 ? "動画の読み込みに失敗しました" : "画像の読み込みに失敗しました"); duration.setVisibility(View.VISIBLE); }
    }
    static final class Thumbnail { final Bitmap bitmap; final String duration; Thumbnail(Bitmap bitmap, String duration) { this.bitmap = bitmap; this.duration = duration; } }
    private TextView label(String text, int size, int color) { TextView view = new TextView(this); view.setText(text); ReplayStyle.text(view, size, false); view.setTextColor(color); view.setGravity(Gravity.CENTER); return view; }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private void pruneFuture() {
        if (duration < 1 || roomState == null) return; ReplayClock.Frame frame = roomState.displayFrame(duration);
        for (int i = items.size() - 1; i >= 0; i--) if (!frame.includes(items.get(i).day, items.get(i).second)) items.remove(i);
    }
    private volatile ReplayState roomState;
    @Override protected void onResume() { super.onResume(); thumbnailGeneration++; pending.clear(); failed.clear(); if (adapter != null && !items.isEmpty()) { pruneFuture(); adapter.notifyDataSetChanged(); empty.setText(items.isEmpty() ? "写真・動画がありません" : ""); empty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE); } if (grid != null) loadGallery(); }
    @Override protected void onSaveInstanceState(Bundle out) { super.onSaveInstanceState(out); out.putInt("position", grid.getFirstVisiblePosition()); View first = grid.getChildAt(0); out.putInt("top", first == null ? 0 : first.getTop()); }
    @Override protected void onDestroy() { workers.shutdownNow(); pending.clear(); cache.evictAll(); super.onDestroy(); }
}
