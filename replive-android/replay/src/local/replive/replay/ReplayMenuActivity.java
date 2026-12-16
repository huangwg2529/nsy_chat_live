package local.replive.replay;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import java.io.File;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ReplayMenuActivity extends Activity {
    static final int REQUEST_HISTORY = 52;
    static final String HISTORY_MESSAGE = "history_message";
    private ReplayData data;
    private ReplayState state;
    private String roomId, name;
    private LinearLayout previews;
    private TextView emptyPreview;
    private final ExecutorService workers = Executors.newFixedThreadPool(2);
    private volatile boolean destroyed;
    private volatile int previewGeneration;
    private int searchGeneration;
    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setStatusBarColor(Color.WHITE); getWindow().setNavigationBarColor(Color.WHITE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        state = new ReplayState(this); roomId = getIntent().getStringExtra("room_id"); name = getIntent().getStringExtra("name");
        LinearLayout root = column(); root.setBackgroundColor(Color.WHITE);
        root.setOnApplyWindowInsetsListener((v, insets) -> { v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(), insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom()); return insets; });
        LinearLayout header = new LinearLayout(this); header.setGravity(Gravity.CENTER_VERTICAL); header.setPadding(dp(12), 0, dp(12), 0);
        ImageButton back = new ImageButton(this); back.setImageResource(getResources().getIdentifier("ic_chevron_left", "drawable", getPackageName())); back.setColorFilter(Color.rgb(20, 20, 20)); back.setPadding(dp(8), dp(8), dp(8), dp(8)); back.setBackgroundColor(Color.TRANSPARENT); back.setContentDescription("戻る"); back.setOnClickListener(v -> finish()); header.addView(back, new LinearLayout.LayoutParams(dp(44), dp(44)));
        TextView title = text(name, 16); ReplayStyle.bold(title); title.setGravity(Gravity.CENTER); header.addView(title, new LinearLayout.LayoutParams(0, dp(44), 1)); header.addView(new View(this), new LinearLayout.LayoutParams(dp(44), dp(44))); root.addView(header);
        ScrollView scroll = new ScrollView(this); LinearLayout body = column(); body.setPadding(dp(20), dp(12), dp(20), dp(20)); scroll.addView(body); root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        Button album = button("アルバム"); rowIcons(album, "ic_window"); album.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL); album.setOnClickListener(v -> openAlbum()); body.addView(album, new LinearLayout.LayoutParams(-1, dp(48)));
        previews = new LinearLayout(this); previews.setOrientation(LinearLayout.HORIZONTAL);
        FrameLayout previewArea = new FrameLayout(this);
        android.graphics.drawable.GradientDrawable previewShape = new android.graphics.drawable.GradientDrawable(); previewShape.setColor(Color.rgb(240, 240, 240)); previewShape.setCornerRadius(dp(8)); previewArea.setBackground(previewShape); previewArea.setClipToOutline(true);
        previewArea.addView(previews, new FrameLayout.LayoutParams(-1, -1));
        emptyPreview = text("写真・動画がありません", 12); emptyPreview.setTextColor(Color.rgb(163, 163, 163)); emptyPreview.setGravity(Gravity.CENTER); emptyPreview.setVisibility(View.GONE); emptyPreview.setOnClickListener(v -> openAlbum()); previewArea.addView(emptyPreview, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout.LayoutParams previewLayout = new LinearLayout.LayoutParams(-1, Math.max(1, (getResources().getDisplayMetrics().widthPixels - dp(40)) / 4)); previewLayout.bottomMargin = dp(12); body.addView(previewArea, previewLayout);
        previewArea.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> { int height = Math.max(1, (r - l - dp(3)) / 4); if (v.getLayoutParams().height != height) { v.getLayoutParams().height = height; v.requestLayout(); } });
        Button cards = button("カードボックス"); rowIcons(cards, "ic_card_add"); cards.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL); cards.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("カードボックス").setMessage("データがありません").setPositiveButton("閉じる", null).show()); body.addView(cards, new LinearLayout.LayoutParams(-1, dp(64)));
        Button settings = button("重放设置"); settings.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL); body.addView(settings, new LinearLayout.LayoutParams(-1, dp(48))); settings.setOnClickListener(v -> showSettings());
        root.setFocusableInTouchMode(true);
        root.requestFocus();
        LinearLayout searchRow = new LinearLayout(this);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        EditText keyword = new EditText(this);
        keyword.setSingleLine(true);
        keyword.setHint("搜索聊天记录");
        keyword.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        searchRow.addView(keyword, new LinearLayout.LayoutParams(0, -2, 1));
        Button search = button("搜索");
        search.setOnClickListener(v -> searchHistory(keyword));
        keyword.setOnEditorActionListener((view, action, event) -> {
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) return false;
            searchHistory(keyword);
            return true;
        });
        searchRow.addView(search);
        body.addView(searchRow, new LinearLayout.LayoutParams(-1, -2));
        Button historyDate = button("按日期跳转");
        historyDate.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        historyDate.setOnClickListener(v -> chooseHistoryDate());
        body.addView(historyDate, new LinearLayout.LayoutParams(-1, dp(48)));
        setContentView(root);
        try { data = new ReplayData(this); } catch (Exception ignored) { return; }
        loadPreviews();
    }
    private void searchHistory(EditText field) {
        if (data == null) return;
        int generation = ++searchGeneration;
        String keyword = field.getText().toString().trim();
        if (keyword.isEmpty()) { field.setError("请输入关键词"); return; }
        ((android.view.inputmethod.InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(field.getWindowToken(), 0);
        ReplayClock.Frame frame = state.displayFrame(data, roomId);
        workers.execute(() -> {
            try {
                List<ReplayData.Message> matches = data.searchHistory(roomId, frame, keyword);
                runOnUiThread(() -> {
                    if (destroyed || isFinishing() || generation != searchGeneration) return;
                    if (matches.isEmpty()) { historyNotice("没有匹配的消息"); return; }
                    String[] labels = new String[matches.size()];
                    for (int i = 0; i < labels.length; i++) {
                        ReplayData.Message message = matches.get(i);
                        String date = ReplayDates.display(message.day, data.room(roomId).sourceStart, state.normalDates());
                        String preview = message.content.replace('\n', ' ').replace('\r', ' ');
                        if (preview.length() > 160) preview = preview.substring(0, 160) + "…";
                        labels[i] = ReplayDates.time(date, message.second) + "\n" + preview;
                    }
                    new AlertDialog.Builder(this).setTitle("搜索结果")
                            .setItems(labels, (dialog, index) -> returnToMessage(matches.get(index)))
                            .setNegativeButton("关闭", null).show();
                });
            } catch (RuntimeException error) {
                runOnUiThread(() -> {
                    if (generation == searchGeneration) historyNotice("无法读取聊天记录");
                });
            }
        });
    }
    private void chooseHistoryDate() {
        if (data == null) return;
        ReplayData.Room room = data.room(roomId);
        if (room.sourceStart == null) { historyNotice("没有可查阅的日期"); return; }
        ReplayClock.Frame frame = state.displayFrame(data, roomId);
        LocalDate first = LocalDate.parse(room.sourceStart);
        LocalDate current = first.plusDays(frame.day);
        DatePickerDialog picker = new DatePickerDialog(this, (view, year, month, day) -> {
            int offset = ReplayDates.day(room.sourceStart, LocalDate.of(year, month + 1, day), room.duration);
            ReplayData.Message target = data.firstOnDay(roomId, frame, offset);
            if (target == null) historyNotice("所选日期没有可查阅的消息");
            else returnToMessage(target);
        }, current.getYear(), current.getMonthValue() - 1, current.getDayOfMonth());
        picker.setTitle("按日期跳转");
        picker.getDatePicker().setMinDate(ReplayDatePicker.pickerMillis(first));
        picker.getDatePicker().setMaxDate(ReplayDatePicker.pickerMillis(current));
        picker.show();
    }
    private void historyNotice(String message) {
        if (!destroyed && !isFinishing()) android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show();
    }
    private void returnToMessage(ReplayData.Message target) {
        setResult(RESULT_OK, new Intent().putExtra("room_id", roomId).putExtra(HISTORY_MESSAGE, target.id));
        finish();
    }
    private void loadPreviews() {
        if (destroyed || data == null) return;
        final int generation = ++previewGeneration; previews.removeAllViews(); emptyPreview.setVisibility(View.GONE);
        workers.execute(() -> {
            List<ReplayData.Message> media = new ArrayList<>(); ReplayData.Message before = null; ReplayClock.Frame frame = state.displayFrame(data,roomId);
            try {
                while (media.size() < 4 && !destroyed && generation == previewGeneration && !Thread.currentThread().isInterrupted()) {
                    List<ReplayData.Message> page = data.messages(roomId, frame, before, 80); if (page.isEmpty()) break;
                    for (ReplayData.Message m : page) if (m.type == 2 || m.type == 3) { media.add(m); if (media.size() == 4) break; }
                    before = page.get(page.size() - 1);
                }
                runOnUiThread(() -> { if (!destroyed && !isDestroyed() && generation == previewGeneration) drawPreviews(media); });
            } catch (Exception error) { runOnUiThread(() -> { if (!destroyed && !isDestroyed() && generation == previewGeneration) { emptyPreview.setText("画像の読み込みに失敗しました"); emptyPreview.setVisibility(View.VISIBLE); } }); }
        });
    }
    private void drawPreviews(List<ReplayData.Message> media) {
        final int generation = previewGeneration;
        emptyPreview.setText("写真・動画がありません"); emptyPreview.setVisibility(media.isEmpty() ? View.VISIBLE : View.GONE);
        for (int i = 0; i < 4; i++) {
            android.widget.FrameLayout tile = new android.widget.FrameLayout(this); tile.setBackgroundColor(Color.rgb(240, 240, 240));
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(0, -1, 1); layout.rightMargin = i < 3 ? dp(1) : 0; previews.addView(tile, layout); tile.setOnClickListener(v -> openAlbum());
            if (i >= media.size()) continue;
            ReplayData.Message m = media.get(i);
            tile.setOnClickListener(v -> { Intent intent = new Intent(this, ReplayMediaActivity.class); ReplayGalleryActivity.mediaExtras(intent, roomId, name, m); startActivity(intent); });
            ImageView image = new ImageView(this); image.setScaleType(ImageView.ScaleType.CENTER_CROP); tile.addView(image, new android.widget.FrameLayout.LayoutParams(-1, -1));
            TextView duration = text("", 10); duration.setTextColor(Color.WHITE); duration.setBackgroundColor(0x77000000); duration.setPadding(dp(4), 0, dp(4), 0); duration.setVisibility(View.GONE); tile.addView(duration, new android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.LEFT | Gravity.BOTTOM));
            final android.content.Context application = getApplicationContext();
            workers.execute(() -> {
                if (destroyed || generation != previewGeneration) return;
                try { ReplayGalleryActivity.Thumbnail thumbnail = ReplayGalleryActivity.thumbnail(application, m, 240);
                    runOnUiThread(() -> { if (!destroyed && !isDestroyed() && generation == previewGeneration) { image.setImageBitmap(thumbnail.bitmap); if (!thumbnail.duration.isEmpty()) { duration.setText(thumbnail.duration); duration.setVisibility(View.VISIBLE); } } else thumbnail.bitmap.recycle(); });
                } catch (Exception ignored) { }
            });
        }
    }
    private void openAlbum() { Intent intent = new Intent(this, ReplayGalleryActivity.class); intent.putExtra("room_id", roomId); intent.putExtra("name", name); startActivity(intent); }
    private void showSettings() {
        if (data == null) return;
        LinearLayout layout = column(); layout.setPadding(dp(20), dp(12), dp(20), dp(12));
        ReplayState own = state.forRoom(data,roomId);
        ReplayClock.Frame frame = own.frame(data.room(roomId).duration);
        String dateLabel = ReplayDates.display(frame.day, data.room(roomId).sourceStart, state.normalDates());
        TextView time = text(ReplayDates.time(dateLabel, frame.second), 14); layout.addView(time);
        Switch looping = new Switch(this); looping.setText("结束后自动循环"); looping.setChecked(own.loop()); looping.setOnCheckedChangeListener((v, checked) -> { own.setLoop(checked); loadPreviews(); ReplayAlarm.reschedule(this); }); layout.addView(looping);
        Switch showOwn = new Switch(this);
        showOwn.setText("显示自己的发言");
        showOwn.setChecked(state.showOwnMessages(roomId));
        showOwn.setOnCheckedChangeListener((view, checked) -> state.showOwnMessages(roomId, checked));
        layout.addView(showOwn);
        Button advance = button("快进一天"); advance.setOnClickListener(v -> { own.advance(); ReplayAlarm.reschedule(this); finish(); }); layout.addView(advance);
        Button date = button("推进到指定日期"); date.setOnClickListener(v -> ReplayDatePicker.show(this, data, state, roomId, this::finish)); layout.addView(date);
        Button reset = button("回到 day1"); reset.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("回到第一天？").setMessage("重放进度将从今天的 day1 重新开始。")
                .setNegativeButton("取消", null).setPositiveButton("重新开始", (dialog, which) -> { own.reset(); ReplayAlarm.reschedule(this); finish(); }).show()); layout.addView(reset);
        new AlertDialog.Builder(this).setTitle("重放设置").setView(layout).setPositiveButton("关闭", null).show();
    }
    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private void rowIcons(Button row, String leftName) {
        android.graphics.drawable.Drawable left = getDrawable(getResources().getIdentifier(leftName, "drawable", getPackageName())).mutate();
        android.graphics.drawable.Drawable right = getDrawable(getResources().getIdentifier("ic_chevron_right_gray_400", "drawable", getPackageName())).mutate();
        left.setTint(Color.rgb(20, 20, 20)); right.setTint(Color.rgb(163, 163, 163));
        left.setBounds(0, 0, dp(24), dp(24)); right.setBounds(0, 0, dp(16), dp(16));
        row.setCompoundDrawables(left, null, right, null); row.setCompoundDrawablePadding(dp(6));
    }
    private LinearLayout column() { LinearLayout v = new LinearLayout(this); v.setOrientation(LinearLayout.VERTICAL); return v; }
    private TextView text(String value, int size) { TextView v = new TextView(this); v.setText(value); ReplayStyle.text(v, size, false); v.setTextColor(Color.rgb(20, 20, 20)); return v; }
    private Button button(String value) { Button v = new Button(this); v.setText(value); ReplayStyle.text(v, 14, true); v.setAllCaps(false); v.setPadding(0, dp(12), 0, dp(12)); v.setTextColor(Color.rgb(20, 20, 20)); v.setBackgroundColor(Color.TRANSPARENT); return v; }
    @Override protected void onResume() { super.onResume(); if (data != null) loadPreviews(); }
    @Override protected void onDestroy() { destroyed = true; workers.shutdownNow(); if (data != null) data.close(); super.onDestroy(); }
}
