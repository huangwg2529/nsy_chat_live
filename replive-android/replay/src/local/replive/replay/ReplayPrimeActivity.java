package local.replive.replay;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.MediaController;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ReplayPrimeActivity extends Activity {
    private static final int PAGE_SIZE = 60;
    private static final int INK = 0xff141414;
    private static final int RAIL = 0xff174e45;
    private static final int PAPER = Color.WHITE;
    private static final int ROOM_SURFACE = 0xffededed;
    private static final int WALLPAPER_SCRIM = 0x10000000;
    private static final int REACTION_ROW_HEIGHT = 40;
    private static final int MIN_BUBBLE_OPACITY = 50;
    private static final int DEFAULT_BUBBLE_OPACITY = 65;
    private static final ColorStateList TIMESTAMP_INK = new ColorStateList(
            new int[][]{{android.R.attr.state_activated}, {}}, new int[]{Color.WHITE, INK});
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("H:mm", Locale.ROOT).withZone(ZoneId.of("Asia/Tokyo"));
    private final List<ReplayPrimeArchive.Message> messages = new ArrayList<>();
    private final ExecutorService mediaWorker = Executors.newFixedThreadPool(2);
    private ReplayData archive;
    private ReplayPrimeArchive.Room room;
    private Bitmap senderAvatar;
    private boolean normalDates;
    private Typeface emojiTypeface;
    private SharedPreferences localReactions;
    private SharedPreferences displaySettings;
    private int bubbleOpacity;
    private ReplayPrimeReactionPicker reactionPicker;
    private ListView history;
    private Button earlier;
    private View earlierHeader;
    private MessageAdapter adapter;
    private Long earlierDay;
    private Dialog mediaDialog;
    private ReplayVideoView video;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        localReactions = getSharedPreferences("offline_prime_reactions", MODE_PRIVATE);
        displaySettings = getSharedPreferences("offline_prime_display", MODE_PRIVATE);
        normalDates = new ReplayState(this).normalDates();
        bubbleOpacity = displaySettings.getInt("bubble_opacity", DEFAULT_BUBBLE_OPACITY);
        try {
            archive = new ReplayData(this);
            String talent = getIntent().getStringExtra("talent_id");
            String member = getIntent().getStringExtra("member_id");
            for (ReplayPrimeArchive.Room candidate : archive.primeRooms()) {
                if (candidate.talentId.equals(talent) && candidate.memberId.equals(member)) {
                    room = candidate;
                    break;
                }
            }
        } catch (Exception ignored) { }
        buildContent();
        if (room == null) return;
        loadSenderAvatar();
        appendEarlier(saved == null ? PAGE_SIZE : Math.max(PAGE_SIZE, saved.getInt("size", PAGE_SIZE)));
        if (saved == null) history.setSelection(Math.max(1, messages.size()));
        else history.setSelectionFromTop(saved.getInt("position"), saved.getInt("top"));
    }

    private void loadSenderAvatar() {
        for (ReplayData.Room fandom : archive.rooms()) {
            if (!fandom.sender.equals(room.talentId) || fandom.avatar.isEmpty()) continue;
            mediaWorker.execute(() -> {
                try {
                    Bitmap bitmap = ReplayAvatarDecoder.decode(SAFSource.media(this, fandom.avatar), dp(32));
                    runOnUiThread(() -> {
                        if (isDestroyed()) bitmap.recycle();
                        else {
                            senderAvatar = bitmap;
                            adapter.notifyDataSetChanged();
                        }
                    });
                } catch (IOException ignored) { }
            });
            break;
        }
    }

    private void buildContent() {
        if (android.os.Build.VERSION.SDK_INT < 35) {
            getWindow().setStatusBarColor(PAPER);
            getWindow().setNavigationBarColor(PAPER);
        }
        int emojiFont = getResources().getIdentifier("noto_color_emoji", "font", getPackageName());
        emojiTypeface = getResources().getFont(emojiFont);
        LinearLayout root = column();
        root.setBackgroundColor(PAPER);
        LinearLayout heading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.setPadding(dp(4), 0, dp(8), 0);
        heading.addView(iconButton("←", "戻る", view -> finish()), new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView title = text(room == null || room.name.isEmpty() ? "Prime Chat" : room.name, 16, INK);
        ReplayStyle.bold(title);
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        heading.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(heading, new LinearLayout.LayoutParams(-1, dp(52)));

        FrameLayout chat = new FrameLayout(this);
        chat.setBackgroundColor(ROOM_SURFACE);
        ImageView wallpaper = new ImageView(this);
        wallpaper.setScaleType(ImageView.ScaleType.CENTER_CROP);
        chat.addView(wallpaper, new FrameLayout.LayoutParams(-1, -1));
        View scrim = new View(this);
        scrim.setBackgroundColor(WALLPAPER_SCRIM);
        scrim.setVisibility(View.GONE);
        chat.addView(scrim, new FrameLayout.LayoutParams(-1, -1));
        if (room != null && !room.background.isEmpty()) {
            loadImage(wallpaper, room.background, 1440, () -> updateWallpaperState(wallpaper, scrim), null);
        }

        LinearLayout chatContent = column();
        chat.addView(chatContent, new FrameLayout.LayoutParams(-1, -1));
        FrameLayout body = new FrameLayout(this);
        history = new ListView(this);
        history.setDivider(null);
        history.setStackFromBottom(true);
        history.setCacheColorHint(Color.TRANSPARENT);
        history.setSelector(android.R.color.transparent);
        history.setPadding(dp(10), dp(8), dp(10), dp(12));
        history.setClipToPadding(false);
        earlierHeader = column();
        earlier = new Button(this);
        earlier.setText("以前のメッセージ");
        earlier.setOnClickListener(view -> appendEarlier(PAGE_SIZE));
        ((ViewGroup)earlierHeader).addView(earlier);
        history.addHeaderView(earlierHeader, null, false);
        adapter = new MessageAdapter();
        history.setAdapter(adapter);
        body.addView(history, new FrameLayout.LayoutParams(-1, -1));
        TextView empty = text(room == null ? "チャットを読み込めません" : "メッセージはありません", 14, INK);
        empty.setPadding(dp(14), dp(8), dp(14), dp(8));
        empty.setBackground(shape(PAPER, 8));
        body.addView(empty, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        history.setEmptyView(empty);
        chatContent.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout tools = new LinearLayout(this);
        tools.setBackgroundColor(PAPER);
        tools.setGravity(Gravity.CENTER_VERTICAL);
        tools.setPadding(dp(16), 0, dp(8), 0);
        tools.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        if (room != null && !room.background.isEmpty()) {
            Button opacity = iconButton("透明度", "吹き出しの不透明度", view -> showBubbleOpacity());
            opacity.setTextSize(12);
            tools.addView(opacity, 0, new LinearLayout.LayoutParams(dp(72), dp(44)));
            ImageButton backgroundButton = new ImageButton(this);
            backgroundButton.setBackgroundColor(Color.TRANSPARENT);
            backgroundButton.setImageResource(android.R.drawable.ic_menu_gallery);
            backgroundButton.setColorFilter(RAIL);
            backgroundButton.setContentDescription("背景を切り替え");
            backgroundButton.setTooltipText("背景を切り替え");
            backgroundButton.setOnClickListener(view -> {
                boolean show = wallpaper.getVisibility() != View.VISIBLE;
                wallpaper.setVisibility(show ? View.VISIBLE : View.INVISIBLE);
                updateWallpaperState(wallpaper, scrim);
                view.setSelected(!show);
            });
            tools.addView(backgroundButton, new LinearLayout.LayoutParams(dp(48), dp(44)));
        }
        tools.addView(iconButton("↓", "最新のメッセージ", view -> {
            if (!messages.isEmpty()) history.setSelection(messages.size());
        }), new LinearLayout.LayoutParams(dp(48), dp(44)));
        LinearLayout.LayoutParams toolsLayout = new LinearLayout.LayoutParams(-1, dp(44));
        chatContent.addView(tools, toolsLayout);
        root.addView(chat, new LinearLayout.LayoutParams(-1, 0, 1));
        if (android.os.Build.VERSION.SDK_INT >= 35) root.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            view.setPadding(bars.left, bars.top, bars.right, 0);
            // 壁纸覆盖到底部，工具栏及其安全区遮住背后的壁纸。
            tools.setPadding(dp(16), 0, dp(8), bars.bottom);
            int toolsHeight = dp(44) + bars.bottom;
            if (toolsLayout.height != toolsHeight) {
                toolsLayout.height = toolsHeight;
                tools.setLayoutParams(toolsLayout);
            }
            return insets;
        });
        setContentView(root);
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                int lightBars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(lightBars, lightBars);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
    }

    private void updateWallpaperState(ImageView wallpaper, View scrim) {
        boolean visible = wallpaper.getVisibility() == View.VISIBLE && wallpaper.getDrawable() != null;
        scrim.setVisibility(visible ? View.VISIBLE : View.GONE);
        history.setActivated(visible);
        refreshBubbleOpacity();
    }

    private int bubbleAlpha() {
        return history.isActivated() ? Math.round(bubbleOpacity * 255f / 100) : 255;
    }

    private void refreshBubbleOpacity() {
        int alpha = bubbleAlpha();
        for (int i = 0; i < history.getChildCount(); i++) {
            Object fill = history.getChildAt(i).getTag();
            if (fill instanceof GradientDrawable) ((GradientDrawable)fill).setAlpha(alpha);
        }
    }

    private void showBubbleOpacity() {
        int initialOpacity = bubbleOpacity;
        LinearLayout panel = column();
        panel.setPadding(dp(24), dp(8), dp(24), 0);
        TextView value = text(bubbleOpacity + "%", 16, INK);
        value.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.addView(value);
        SeekBar slider = new SeekBar(this);
        slider.setMin(MIN_BUBBLE_OPACITY);
        slider.setMax(100);
        slider.setProgress(bubbleOpacity);
        slider.setContentDescription("吹き出しの不透明度");
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int opacity, boolean fromUser) {
                bubbleOpacity = opacity;
                value.setText(opacity + "%");
                refreshBubbleOpacity();
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { }
            @Override public void onStopTrackingTouch(SeekBar bar) { }
        });
        panel.addView(slider, new LinearLayout.LayoutParams(-1, dp(48)));
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("吹き出しの不透明度")
                .setView(panel).setNeutralButton("標準に戻す", null).setPositiveButton("閉じる", null).create();
        dialog.setOnDismissListener(ignored -> {
            if (bubbleOpacity != initialOpacity) displaySettings.edit().putInt("bubble_opacity", bubbleOpacity).apply();
        });
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(view -> slider.setProgress(DEFAULT_BUBBLE_OPACITY));
        dialog.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        dialog.getWindow().setGravity(Gravity.BOTTOM);
    }

    private void appendEarlier(int limit) {
        int count = messages.size();
        if (count != 0 && earlierDay == null) return;
        int position = history.getFirstVisiblePosition();
        View first = history.getChildAt(0);
        if (position == 0 && history.getChildCount() > 1) {
            // 列表头是加载按钮，保留它后面的第一条实际消息。
            position = 1;
            first = history.getChildAt(1);
        }
        int top = first == null ? 0 : first.getTop() - history.getPaddingTop();
        List<ReplayPrimeArchive.Message> page = archive.primePage(room, count == 0 ? null : messages.get(0), limit + 1);
        earlierDay = page.size() > limit ? ReplayClock.japanDay(page.remove(page.size() - 1).sentAt) : null;
        Collections.reverse(page);
        messages.addAll(0, page);
        earlier.setVisibility(earlierDay != null ? View.VISIBLE : View.GONE);
        earlierHeader.setVisibility(earlierDay != null ? View.VISIBLE : View.GONE);
        adapter.notifyDataSetChanged();
        if (count > 0) history.setSelectionFromTop(Math.max(1, position) + page.size(), top);
    }

    private final class MessageAdapter extends BaseAdapter {
        @Override public int getCount() { return messages.size(); }
        @Override public Object getItem(int position) { return messages.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View recycled, ViewGroup parent) {
            ReplayPrimeArchive.Message message = messages.get(position);
            boolean mine = message.role != 0 && message.role == room.myRole;
            Instant sent = Instant.ofEpochMilli(message.sentAt);
            LinearLayout row = column();
            row.setPadding(0, dp(6), 0, dp(6));
            long day = ReplayClock.japanDay(message.sentAt);
            boolean startsDay = position == 0
                    ? earlierDay == null || day != earlierDay
                    : day != ReplayClock.japanDay(messages.get(position - 1).sentAt);
            if (startsDay) {
                int replayDay = (int)(day - ReplayClock.japanDay(room.firstSentAt));
                TextView divider = chip(ReplayDates.display(replayDay, day, normalDates));
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
                params.gravity = Gravity.CENTER_HORIZONTAL;
                params.topMargin = dp(8);
                params.bottomMargin = dp(12);
                row.addView(divider, params);
            }
            int edge = mine ? Gravity.END : Gravity.START;
            LinearLayout bubble = column();
            bubble.setPadding(dp(12), dp(8), dp(12), dp(8));
            GradientDrawable fill = shape(PAPER, 10);
            fill.setAlpha(bubbleAlpha());
            bubble.setBackground(fill);
            row.setTag(fill);
            int windowWidth = history.getWidth() > 0 ? history.getWidth() : getResources().getDisplayMetrics().widthPixels;
            int metadataWidth = Math.max(dp(48), Math.round(36 * getResources().getDisplayMetrics().scaledDensity));
            int bubbleLimit = windowWidth * (mine ? 69 : 65) / 100;
            int avatarSpace = mine ? 0 : dp(38);
            int width = Math.max(dp(40), Math.min(bubbleLimit, windowWidth - metadataWidth - dp(26) - avatarSpace) - dp(24));
            if (!message.content.isEmpty()) {
                TextView content = text(message.content, 14, INK);
                content.setMaxWidth(width);
                content.setLineSpacing(dp(4), 1);
                content.setTextIsSelectable(true);
                bubble.addView(content);
            }
            if (message.type == 2 || message.type == 3) {
                LinearLayout attachment = column();
                attachment.setGravity(Gravity.CENTER);
                boolean photo = message.type == 2;
                String preview = photo ? message.image : message.thumbnail;
                ImageView image = new ImageView(ReplayPrimeActivity.this);
                image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                image.setVisibility(View.GONE);
                attachment.addView(image, new LinearLayout.LayoutParams(Math.min(width, dp(180)), dp(94)));
                TextView action = text(photo ? "写真を開く" : "動画を再生", 13, INK);
                action.setPadding(dp(6), dp(7), dp(6), dp(7));
                attachment.addView(action);
                java.util.function.Consumer<Boolean> showUnavailable = absent -> {
                    image.setVisibility(View.GONE);
                    action.setText(absent ? ReplayImageDecoder.MISSING_MESSAGE : "写真を読み込めません");
                    action.setVisibility(View.VISIBLE);
                    attachment.setOnClickListener(null);
                    attachment.setClickable(false);
                };
                if (photo) action.setVisibility(View.GONE);
                else attachment.setOnClickListener(view -> openMedia(message, null));
                if (!preview.isEmpty()) {
                    loadImage(image, preview, 440, () -> {
                        image.setVisibility(View.VISIBLE);
                        action.setVisibility(View.VISIBLE);
                        if (photo) attachment.setOnClickListener(view -> openMedia(message, () -> showUnavailable.accept(true)));
                    }, photo ? showUnavailable : null);
                } else if (photo) {
                    showUnavailable.accept(true);
                }
                bubble.addView(attachment);
            } else if (message.content.isEmpty()) {
                bubble.addView(text("メッセージ", 14, INK));
            }
            LinearLayout bubbleColumn = column();
            if (!mine) {
                TextView sender = text(message.sender.isEmpty() ? room.name : message.sender, 12, INK);
                ReplayStyle.bold(sender);
                sender.setTextColor(TIMESTAMP_INK);
                sender.setMaxWidth(width + dp(24));
                sender.setPadding(0, 0, 0, dp(3));
                bubbleColumn.addView(sender, new LinearLayout.LayoutParams(-2, -2));
            }
            bubbleColumn.addView(bubble, new LinearLayout.LayoutParams(-2, -2));
            int reactionHeight = 0;
            if (room.myRole != 0 && message.role != 0 && !mine) {
                reactionHeight = REACTION_ROW_HEIGHT;
                LinearLayout reactionRow = new LinearLayout(ReplayPrimeActivity.this);
                reactionRow.setGravity(Gravity.CENTER_VERTICAL);
                TextView reaction = reactionBadge();
                bindReaction(reaction, localReactions.getString(reactionKey(message), message.reaction));
                Button add = iconButton("+", "リアクションを追加", view -> showReactionPicker(message, reaction));
                add.setTextSize(17);
                add.setIncludeFontPadding(false);
                add.setBackground(new InsetDrawable(new RippleDrawable(ColorStateList.valueOf(0x33174e45), shape(PAPER, 12), null),
                        dp(12), dp(8), dp(12), dp(8)));
                reactionRow.addView(add,
                        new LinearLayout.LayoutParams(dp(48), dp(reactionHeight)));
                reactionRow.addView(reaction, new LinearLayout.LayoutParams(-2, -1));
                bubbleColumn.addView(reactionRow, new LinearLayout.LayoutParams(-2, dp(reactionHeight)));
            } else if (!message.reaction.isEmpty()) {
                reactionHeight = 32;
                TextView reaction = reactionBadge();
                bindReaction(reaction, message.reaction);
                bubbleColumn.addView(reaction, new LinearLayout.LayoutParams(-2, dp(reactionHeight)));
            }

            TextView metadata = text((mine ? "既読\n" : "") + TIME.format(sent), 10, INK);
            metadata.setTextColor(TIMESTAMP_INK);
            metadata.setGravity(mine ? Gravity.END : Gravity.START);
            metadata.setIncludeFontPadding(false);
            metadata.setLineSpacing(dp(2), 1);
            metadata.setPadding(dp(2), dp(2), dp(2), dp(2));
            metadata.setShadowLayer(dp(2), 0, 0, 0xe6000000);
            LinearLayout.LayoutParams metaLayout = new LinearLayout.LayoutParams(-2, -2);
            metaLayout.gravity = Gravity.BOTTOM;
            metaLayout.bottomMargin = dp(reactionHeight + 1);
            if (mine) metaLayout.setMarginEnd(dp(4)); else metaLayout.setMarginStart(dp(4));
            LinearLayout line = new LinearLayout(ReplayPrimeActivity.this);
            line.setBaselineAligned(false);
            line.setGravity(edge | Gravity.BOTTOM);
            if (mine) line.addView(metadata, metaLayout);
            else {
                ImageView avatar = new ImageView(ReplayPrimeActivity.this);
                avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
                avatar.setBackground(shape(0xffe1e8e6, 16));
                avatar.setClipToOutline(true);
                if (senderAvatar != null) avatar.setImageBitmap(senderAvatar);
                LinearLayout.LayoutParams avatarLayout = new LinearLayout.LayoutParams(dp(32), dp(32));
                avatarLayout.gravity = Gravity.TOP;
                avatarLayout.setMarginEnd(dp(6));
                line.addView(avatar, avatarLayout);
            }
            line.addView(bubbleColumn, new LinearLayout.LayoutParams(-2, -2));
            if (!mine) line.addView(metadata, metaLayout);
            row.addView(line, new LinearLayout.LayoutParams(-1, -2));
            row.setActivated(history.isActivated());
            return row;
        }

        @Override public boolean isEmpty() { return messages.isEmpty(); }
    }

    private TextView reactionBadge() {
        TextView reaction = text("", 15, INK);
        reaction.setTypeface(emojiTypeface);
        reaction.setIncludeFontPadding(false);
        reaction.setPadding(dp(5), 0, dp(5), 0);
        reaction.setGravity(Gravity.CENTER);
        return reaction;
    }

    private void bindReaction(TextView badge, String emoji) {
        badge.setText(emoji);
        badge.setContentDescription(emoji.isEmpty() ? null : "リアクション " + emoji);
        badge.setVisibility(emoji.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private String reactionKey(ReplayPrimeArchive.Message message) {
        String tree = archive.sourceTree == null ? "" : archive.sourceTree;
        return Uri.encode(tree) + "/" + Uri.encode(room.talentId) + "/" + Uri.encode(room.memberId) + "/" + Uri.encode(message.id);
    }

    private void showReactionPicker(ReplayPrimeArchive.Message message, TextView badge) {
        try {
            if (reactionPicker == null) reactionPicker = new ReplayPrimeReactionPicker(this, emojiTypeface);
        } catch (IOException failure) {
            Toast.makeText(this, "絵文字を読み込めません", Toast.LENGTH_SHORT).show();
            return;
        }
        String key = reactionKey(message);
        reactionPicker.show(localReactions.getString(key, message.reaction), localReactions.contains(key), emoji -> {
            SharedPreferences.Editor edit = localReactions.edit();
            if (emoji == null || message.reaction.equals(emoji)) edit.remove(key);
            else edit.putString(key, emoji);
            edit.apply();
            bindReaction(badge, emoji == null ? message.reaction : emoji);
        });
    }

    private void loadImage(ImageView view, String path, int size, Runnable ready, java.util.function.Consumer<Boolean> failed) {
        WeakReference<ImageView> reference = new WeakReference<>(view);
        mediaWorker.execute(() -> {
            if (reference.get() == null) return;
            try {
                Bitmap bitmap = ReplayImageDecoder.decode(SAFSource.media(this, path), size);
                runOnUiThread(() -> {
                    ImageView target = reference.get();
                    if (isDestroyed() || target == null) bitmap.recycle();
                    else {
                        target.setImageBitmap(bitmap);
                        if (ready != null) ready.run();
                    }
                });
            } catch (Exception failure) {
                if (failed != null) runOnUiThread(() -> {
                    if (!isDestroyed() && reference.get() != null) failed.accept(failure instanceof java.io.FileNotFoundException);
                });
            }
        });
    }

    private void openMedia(ReplayPrimeArchive.Message message, Runnable missingPhoto) {
        if (mediaDialog != null) return;
        Dialog dialog = new Dialog(this, android.R.style.Theme_Material_NoActionBar);
        mediaDialog = dialog;
        FrameLayout content = new FrameLayout(this);
        content.setBackgroundColor(Color.BLACK);
        TextView state = text("読み込み中…", 14, Color.WHITE);
        content.addView(state, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        Button close = new Button(this);
        close.setText("閉じる");
        close.setOnClickListener(view -> dialog.dismiss());
        content.addView(close, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END));
        dialog.setContentView(content);
        dialog.setOnDismissListener(ignored -> {
            if (video != null) video.stopPlayback();
            video = null;
            mediaDialog = null;
        });
        dialog.show();
        dialog.getWindow().setLayout(-1, -1);
        boolean movie = message.type == 3;
        mediaWorker.execute(() -> {
            try {
                java.io.File file = SAFSource.media(this, movie ? message.video : message.image);
                Bitmap bitmap = movie ? null : ReplayImageDecoder.decode(file, 2400);
                runOnUiThread(() -> {
                    if (mediaDialog != dialog || isDestroyed()) {
                        if (bitmap != null) bitmap.recycle();
                        return;
                    }
                    state.setVisibility(View.GONE);
                    if (movie) {
                        video = new ReplayVideoView(this);
                        content.addView(video, 0, new FrameLayout.LayoutParams(-1, -1));
                        MediaController controls = new MediaController(this);
                        controls.setAnchorView(video);
                        video.setMediaController(controls);
                        video.setOnErrorListener((player, what, extra) -> {
                            state.setText("動画を再生できません");
                            state.setVisibility(View.VISIBLE);
                            return true;
                        });
                        video.setVideoPath(file.getAbsolutePath());
                        if (hasWindowFocus() || dialog.getWindow().getDecorView().hasWindowFocus()) video.start();
                    } else {
                        ImageView image = new ImageView(this);
                        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                        image.setImageBitmap(bitmap);
                        content.addView(image, 0, new FrameLayout.LayoutParams(-1, -1));
                    }
                });
            } catch (Exception failure) {
                runOnUiThread(() -> {
                    if (mediaDialog != dialog) return;
                    if (missingPhoto != null && failure instanceof java.io.FileNotFoundException) {
                        dialog.dismiss();
                        missingPhoto.run();
                    } else state.setText(movie ? "動画を再生できません" : "写真を読み込めません");
                });
            }
        });
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private TextView chip(String label) {
        TextView view = text(label, 10, INK);
        view.setPadding(dp(9), dp(3), dp(9), dp(3));
        view.setBackground(shape(PAPER, 10));
        return view;
    }

    private TextView text(String label, int size, int color) {
        TextView view = new TextView(this);
        view.setText(label);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }

    private Button iconButton(String glyph, String label, View.OnClickListener action) {
        Button button = new Button(this);
        button.setText(glyph);
        button.setTextSize(22);
        button.setTextColor(RAIL);
        button.setPadding(0, 0, 0, 0);
        button.setMinWidth(0);
        button.setMinHeight(0);
        button.setBackgroundColor(Color.TRANSPARENT);
        button.setContentDescription(label);
        button.setTooltipText(label);
        button.setOnClickListener(action);
        return button;
    }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(radius));
        return background;
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("size", messages.size());
        state.putInt("position", history.getFirstVisiblePosition());
        View first = history.getChildAt(0);
        state.putInt("top", first == null ? 0 : first.getTop() - history.getPaddingTop());
    }

    @Override protected void onPause() {
        if (video != null) video.pause();
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (mediaDialog != null) mediaDialog.dismiss();
        mediaWorker.shutdownNow();
        if (archive != null) archive.close();
        super.onDestroy();
    }
}
