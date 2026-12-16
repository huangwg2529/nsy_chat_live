package local.replive.replay;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.PopupMenu;
import android.widget.ImageButton;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ReplayActivity extends Activity {
    private static final int PINK = Color.rgb(220, 65, 116);
    private static final int INK = Color.rgb(20, 20, 20);
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService mediaPool = Executors.newFixedThreadPool(2);
    private final List<ReplayData.Message> visible = new ArrayList<>();
    private final LruCache<String, Bitmap> bitmaps = new LruCache<String, Bitmap>(16 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap bitmap) { return bitmap.getByteCount(); }
    };
    private final LruCache<String, String> videoDurations = new LruCache<>(128);
    private final List<FailedMedia> failedMedia = new ArrayList<>();
    private static final class FailedMedia {
        final java.lang.ref.WeakReference<ImageView> image;
        final java.lang.ref.WeakReference<TextView> label;
        final String key, path;
        final ReplayData.Message message;
        FailedMedia(ImageView image, TextView label, String path, ReplayData.Message message) {
            this.image = new java.lang.ref.WeakReference<>(image); this.label = new java.lang.ref.WeakReference<>(label);
            key = String.valueOf(image.getTag()); this.path = path; this.message = message;
        }
    }
    private ReplayData data;
    private ReplayState state;
    private ReplayMessageText messageText;
    private ReplayData.Room room;
    private List<ReplayData.Room> rooms;
    private ListView list;
    private TextView status, empty;
    private TextView title;
    private LinearLayout sourcePrompt;
    private LinearLayout homePanel, chatPanel;
    private ListView roomList;
    private FrameLayout primePanel;
    private ListView primeRooms;
    private TextView primeEmpty, recentLabel;
    private ImageButton menuButton;
    private ImageButton backButton, bellButton, calendarButton;
    private View headerSpacer;
    private LinearLayout homeTabs;
    private TextView fandomTab, primeTab;
    private View fandomUnderline, primeUnderline;
    private boolean primeSelected;
    private LinearLayout tabs, controls;
    private MessageAdapter adapter;
    private boolean showingOwnMessages;
    private long pendingHistoryMessage = -1;
    private Button earlier, latest;
    private ImageButton toLatest;
    private String signature = "";
    private String homeSignature = "";
    private TextView dayPill;
    private TextView navigationUnread;
    private ImageView dayHeart;
    private android.animation.ObjectAnimator heartPulse;
    private int shownHeartSize;
    private boolean importing, resumed;
    private boolean autoRefreshing;
    private long shownCycle = -1;
    private boolean inChat;
    private boolean viewPinnedHistory;
    private boolean followLatest;
    private final ReplayLatestPosition latestPosition=new ReplayLatestPosition();
    private boolean userScrolling, loadingHistory;
    private boolean moreLater;
    private long firstUnreadId = -1;
    private final Runnable readExposure = () -> recordReadExposure();
    private volatile boolean destroyed;
    private volatile int mediaGeneration;
    private Thread sourceWorker;
    private ReplayClock.Frame shownFrame;
    private long shownRevision = -1;
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (!resumed || importing || data == null) return;
            tick(); handler.postDelayed(this, 1000);
        }
    };

    @Override public void onCreate(Bundle bundle) {
        super.onCreate(bundle);
        getWindow().setStatusBarColor(Color.WHITE);
        getWindow().setNavigationBarColor(Color.WHITE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        state = new ReplayState(this);
        messageText = new ReplayMessageText(this);
        try { data = new ReplayData(this); state.ensureData(data.version, data.duration, data.epoch); }
        catch (Exception e) { data = null; }
        buildUi();
        if (data != null) reloadRooms(); else showSourcePrompt();
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 41);
        }
    }
    private void buildUi() {
        LinearLayout root = column(); root.setBackgroundColor(Color.WHITE);
        root.setPadding(0, 0, 0, 0);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(), insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        LinearLayout heading = new LinearLayout(this); heading.setGravity(Gravity.CENTER_VERTICAL); heading.setPadding(dp(12), 0, dp(12), 0);
        backButton = iconButton("ic_people_add", android.R.drawable.ic_input_add, "追加"); backButton.setPadding(0, dp(10), 0, dp(10)); backButton.setOnClickListener(v -> { if (inChat) onBackPressed(); else chooseSource(); }); heading.addView(backButton, new LinearLayout.LayoutParams(dp(24), dp(44)));
        headerSpacer = new View(this); headerSpacer.setVisibility(View.GONE); LinearLayout.LayoutParams spacerLayout = new LinearLayout.LayoutParams(dp(24), -1); spacerLayout.leftMargin = dp(12); heading.addView(headerSpacer, spacerLayout);
        title = text("CHATS", 16, INK); title.setSingleLine(); title.setEllipsize(android.text.TextUtils.TruncateAt.END); title.setGravity(Gravity.CENTER); ReplayStyle.bold(title); LinearLayout.LayoutParams titleLayout = new LinearLayout.LayoutParams(0, dp(44), 1); titleLayout.leftMargin = dp(12); titleLayout.rightMargin = dp(12); heading.addView(title, titleLayout);
        bellButton = iconButton("ic_notification_on", android.R.drawable.ic_lock_silent_mode_off, "通知"); bellButton.setPadding(0, dp(10), 0, dp(10)); bellButton.setVisibility(View.GONE); bellButton.setOnClickListener(v -> openNotificationSettings()); heading.addView(bellButton, new LinearLayout.LayoutParams(dp(24), dp(44)));
        calendarButton = iconButton("ic_calendar_month", android.R.drawable.ic_menu_month, "カレンダー"); calendarButton.setPadding(0, dp(10), 0, dp(10)); calendarButton.setVisibility(View.GONE); calendarButton.setOnClickListener(v -> chooseHistoryDay()); LinearLayout.LayoutParams calendarLayout = new LinearLayout.LayoutParams(dp(24), dp(44)); calendarLayout.leftMargin = dp(12); heading.addView(calendarButton, calendarLayout);
        menuButton = iconButton("ic_help", android.R.drawable.ic_menu_help, "設定");
        for(ImageButton button:new ImageButton[]{backButton,bellButton,calendarButton,menuButton})button.setColorFilter(Color.BLACK);
        menuButton.setPadding(0, dp(10), 0, dp(10)); menuButton.setOnClickListener(v -> { if (inChat && room != null) { Intent menu = new Intent(this, ReplayMenuActivity.class); menu.putExtra("room_id", room.id); menu.putExtra("name", room.name); startActivityForResult(menu, ReplayMenuActivity.REQUEST_HISTORY); } else showReplayMenu(); }); heading.addView(menuButton, new LinearLayout.LayoutParams(dp(24), dp(44))); root.addView(heading);
        status = text("", 12, Color.DKGRAY); status.setPadding(dp(12), dp(4), dp(12), dp(8)); status.setVisibility(View.GONE); root.addView(status);
        controls = new LinearLayout(this); controls.setOrientation(LinearLayout.HORIZONTAL);
        Button advance = button("快进一天"); advance.setOnClickListener(v -> { state.advanceAll(data); resetView(); });
        Button restart = button("回到 day1"); restart.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("回到第一天？")
                .setMessage("重放进度将从今天的 day1 重新开始。")
                .setNegativeButton("取消", null).setPositiveButton("重新开始", (d, w) -> { state.resetAll(data); resetView(); }).show());
        Button importButton = button("选择数据目录"); importButton.setOnClickListener(v -> chooseSource());
        controls.addView(advance, new LinearLayout.LayoutParams(0, dp(44), 1));
        controls.addView(restart, new LinearLayout.LayoutParams(0, dp(44), 1));
        controls.addView(importButton, new LinearLayout.LayoutParams(0, dp(44), 1));
        HorizontalScrollView scroller = new HorizontalScrollView(this); scroller.setHorizontalScrollBarEnabled(false);
        tabs = new LinearLayout(this); tabs.setOrientation(LinearLayout.HORIZONTAL); scroller.addView(tabs);
        homePanel = column(); roomList = new ListView(this); roomList.setDivider(null);
        roomList.setSelector(android.R.color.transparent); roomList.setVerticalScrollBarEnabled(false); roomList.setHorizontalScrollBarEnabled(false);
        homeTabs = new LinearLayout(this); fandomTab = text("Fandom", 14, INK); primeTab = text("Prime Chat", 14, Color.GRAY); ReplayStyle.bold(fandomTab); ReplayStyle.bold(primeTab);
        fandomUnderline = new View(this); primeUnderline = new View(this);
        homeTabs.addView(tab(fandomTab, "ic_fandom", fandomUnderline), new LinearLayout.LayoutParams(0, dp(48), 1)); homeTabs.addView(tab(primeTab, "ic_sparkles", primeUnderline), new LinearLayout.LayoutParams(0, dp(48), 1)); homePanel.addView(homeTabs);
        homeTabs.getChildAt(0).setOnClickListener(v -> setPrime(false)); homeTabs.getChildAt(1).setOnClickListener(v -> setPrime(true));
        recentLabel = text("最近のチャットルーム", 12, 0xffa3a3a3); ReplayStyle.bold(recentLabel); recentLabel.setGravity(Gravity.CENTER_VERTICAL); recentLabel.setPadding(dp(16), 0, dp(16), 0); homePanel.addView(recentLabel, new LinearLayout.LayoutParams(-1, dp(34)));
        sourcePrompt = column(); sourcePrompt.setGravity(Gravity.CENTER); sourcePrompt.setVisibility(View.GONE);
        TextView explanation = text("选择包含 sqlite.db 和 media 的数据目录", 16, INK); explanation.setGravity(Gravity.CENTER); sourcePrompt.addView(explanation);
        Button sourceButton = button("选择数据目录"); sourceButton.setOnClickListener(v -> chooseSource()); sourcePrompt.addView(sourceButton);
        homePanel.addView(sourcePrompt, new LinearLayout.LayoutParams(-1, 0, 1));
        homePanel.addView(roomList, new LinearLayout.LayoutParams(-1, 0, 1));
        primePanel = new FrameLayout(this);
        primeRooms = new ListView(this);
        primeEmpty = text("Prime Chat の履歴はありません", 14, 0xff465754);
        primeEmpty.setGravity(Gravity.CENTER);
        primePanel.addView(primeRooms, new FrameLayout.LayoutParams(-1, -1));
        primePanel.addView(primeEmpty, new FrameLayout.LayoutParams(-1, -1));
        primeRooms.setEmptyView(primeEmpty);
        homePanel.addView(primePanel, new LinearLayout.LayoutParams(-1, 0, 1));
        setPrime(false);
        LinearLayout navigation = new LinearLayout(this); navigation.setGravity(Gravity.CENTER_VERTICAL);
        String[] navIcons = {"ic_home", "ic_chat_selected", "ic_calendar_month", "ic_notification_on", "ic_person"}; String[] navLabels = {"HOME", "CHATS", "カレンダー", "通知", "アカウント"};
        for (int n = 0; n < navIcons.length; n++) {
            LinearLayout item = column(); item.setGravity(Gravity.CENTER); ImageView icon = new ImageView(this); int resource = icon(navIcons[n]); if (resource != 0) icon.setImageResource(resource);
            icon.setContentDescription(navLabels[n]); icon.setEnabled(n == 1); icon.setColorFilter(n == 1 ? INK : 0xffa3a3a3);
            if (n == 1) { android.widget.FrameLayout badgeArea = new android.widget.FrameLayout(this); badgeArea.addView(icon, new android.widget.FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER)); navigationUnread = text("", 10, Color.WHITE); navigationUnread.setGravity(Gravity.CENTER); navigationUnread.setPadding(dp(5), 0, dp(5), 0); navigationUnread.setMinWidth(dp(20)); navigationUnread.setBackground(shape(0xff4000f7, 20)); navigationUnread.setVisibility(View.GONE); badgeArea.addView(navigationUnread, new android.widget.FrameLayout.LayoutParams(-2, dp(20), Gravity.TOP | Gravity.RIGHT)); item.addView(badgeArea, new LinearLayout.LayoutParams(dp(48), dp(40))); }
            else item.addView(icon, new LinearLayout.LayoutParams(dp(28), dp(28)));
            navigation.addView(item, new LinearLayout.LayoutParams(0, dp(58), 1));
        }
        homePanel.addView(navigation); root.addView(homePanel, new LinearLayout.LayoutParams(-1, 0, 1));
        chatPanel = column(); chatPanel.setBackgroundColor(Color.rgb(240, 240, 240)); chatPanel.setVisibility(View.GONE); root.addView(chatPanel, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout history = new LinearLayout(this);
        earlier = button("更早消息"); earlier.setOnClickListener(v -> loadEarlier());
        latest = button("最新消息 ↓"); latest.setOnClickListener(v -> { reloadLatest(); list.setSelection(Math.max(0, visible.size() - 1)); });
        history.addView(earlier, new LinearLayout.LayoutParams(0, dp(42), 1)); history.addView(latest, new LinearLayout.LayoutParams(0, dp(42), 1));
        android.widget.FrameLayout frame = new android.widget.FrameLayout(this); frame.setPadding(dp(8), 0, dp(8), 0);
        list = new ListView(this); list.setDivider(null); list.setTranscriptMode(ListView.TRANSCRIPT_MODE_DISABLED);
        list.setSelector(android.R.color.transparent); list.setVerticalScrollBarEnabled(false); list.setHorizontalScrollBarEnabled(false);
        list.setCacheColorHint(Color.TRANSPARENT); list.setPadding(0, 0, 0, dp(20)); list.setClipToPadding(false); list.setStackFromBottom(true);
        adapter = new MessageAdapter(); list.setAdapter(adapter); frame.addView(list);
        list.getViewTreeObserver().addOnGlobalLayoutListener(this::alignLatest);
        list.setOnTouchListener((view,event) -> {
            if (event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) followLatest = false;
            if (event.getActionMasked() == android.view.MotionEvent.ACTION_MOVE) { userScrolling = true; scheduleReadExposure(); }
            if (event.getActionMasked() == android.view.MotionEvent.ACTION_UP || event.getActionMasked() == android.view.MotionEvent.ACTION_CANCEL) {
                // 边界效果可能不回报IDLE；后续FLING回调仍会暂停已读推进。
                userScrolling = false; scheduleReadExposure();
            }
            return false;
        });
        list.setOnScrollListener(new android.widget.AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(android.widget.AbsListView view, int scrollState) { userScrolling = scrollState != SCROLL_STATE_IDLE; scheduleReadExposure(); }
            @Override public void onScroll(android.widget.AbsListView view, int first, int count, int total) {
                if (toLatest != null) {
                    View bottom = count == 0 ? null : view.getChildAt(count - 1);
                    boolean atBottom = !moreLater && (total == 0 || (first + count >= total && bottom != null && bottom.getBottom() <= view.getHeight() - view.getPaddingBottom()));
                    if (userScrolling) followLatest = atBottom;
                    updateLatestButton();
                }
                if (userScrolling && first == 0 && total > 0 && !loadingHistory && earlier.isEnabled()) {
                    loadingHistory = true; handler.post(() -> { loadEarlier(); loadingHistory = false; });
                } else if (userScrolling && first + count >= total - 3 && total > 0 && moreLater && !loadingHistory) {
                    loadingHistory = true; handler.post(() -> { loadLater(); loadingHistory = false; });
                }
                scheduleReadExposure();
            }
        });
        empty = text("", 15, Color.GRAY); empty.setGravity(Gravity.CENTER); frame.addView(empty, new android.widget.FrameLayout.LayoutParams(-1, -1));
        LinearLayout day = new ReplayDayPill(this); day.setGravity(Gravity.CENTER_VERTICAL); day.setPadding(dp(12), 0, dp(8), 0); day.setBackground(shape(Color.WHITE, 32));
        dayPill = text("", 14, INK); ReplayStyle.day(dayPill); day.addView(dayPill, new LinearLayout.LayoutParams(-2, -2));
        dayHeart = new ImageView(this); dayHeart.setImageResource(icon("ic_heart_filled")); LinearLayout.LayoutParams heart = new LinearLayout.LayoutParams(dp(16), dp(16)); heart.leftMargin = dp(4); day.addView(dayHeart, heart);
        android.widget.FrameLayout.LayoutParams pillParams = new android.widget.FrameLayout.LayoutParams(-2, dp(32), Gravity.TOP | Gravity.RIGHT); pillParams.topMargin = dp(8); pillParams.rightMargin = dp(4); frame.addView(day, pillParams);
        toLatest = iconButton("ic_arrow_up", android.R.drawable.arrow_down_float, "最新のメッセージ"); toLatest.setVisibility(View.GONE); toLatest.setRotation(180); toLatest.setBackground(shape(Color.WHITE, 4)); toLatest.setElevation(dp(2)); toLatest.setOnClickListener(v -> reloadLatest());
        android.widget.FrameLayout.LayoutParams latestParams = new android.widget.FrameLayout.LayoutParams(dp(44), dp(44), Gravity.BOTTOM | Gravity.RIGHT); latestParams.bottomMargin = dp(8); latestParams.rightMargin = dp(4); frame.addView(toLatest, latestParams);
        list.setEmptyView(empty); chatPanel.addView(frame, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout composer = new LinearLayout(this); composer.setGravity(Gravity.CENTER_VERTICAL); composer.setBackgroundColor(Color.WHITE); composer.setPadding(dp(12), dp(8), dp(12), dp(8));
        ImageView sparkle = new ImageView(this); ReplayComposerIcon.apply(sparkle); sparkle.setColorFilter(INK); sparkle.setPadding(dp(4), 0, 0, 0); composer.addView(sparkle, new LinearLayout.LayoutParams(dp(36), dp(32)));
        sparkle.addOnLayoutChangeListener((view,l,t,r,b,ol,ot,or,ob) -> view.setTranslationY(composer.getPaddingTop()+Math.round((composer.getHeight()-composer.getPaddingTop()-composer.getPaddingBottom()-view.getHeight())/2f)-view.getTop()));
        TextView placeholder = text("メッセージを入力...", 14, 0xffc2c2c2); placeholder.setSingleLine(); placeholder.setFocusable(false); placeholder.setFocusableInTouchMode(false); placeholder.setBackground(shape(Color.rgb(240, 240, 240), 18)); placeholder.setPadding(dp(14), dp(8), dp(12), dp(8)); LinearLayout.LayoutParams placeholderLayout=new LinearLayout.LayoutParams(0, -2, 1); placeholderLayout.leftMargin=dp(12); composer.addView(placeholder, placeholderLayout); chatPanel.addView(composer); setContentView(root);
    }
    private void showReplayMenu() {
        PopupMenu menu = new PopupMenu(this, menuButton);
        menu.getMenu().add(0, 1, 0, "所有房间快进一天").setEnabled(data != null); menu.getMenu().add(0, 2, 1, "所有房间回到 day1").setEnabled(data != null); menu.getMenu().add(0, 3, 2, "选择数据目录");
        menu.getMenu().add(0, 4, 3, "所有房间自动循环").setCheckable(true).setChecked(data!=null ? state.allLoop(data) : state.loop()).setEnabled(data!=null);
        menu.getMenu().add(0, 7, 6, "更新数据").setEnabled(SAFSource.selected(this) != null);
        menu.getMenu().add(0, 8, 7, "推进到指定日期").setEnabled(data != null);
        menu.getMenu().add(0, 9, 8, state.normalDates() ? "改为噶比虚构历的显示" : "改为正常日期的显示");
        menu.getMenu().add(0, 10, 9, "显示所有消息").setCheckable(true).setChecked(state.showAllMessages());
        if (inChat) { menu.getMenu().add(0, 5, 4, "更早消息"); menu.getMenu().add(0, 6, 5, "最新消息"); }
        menu.setOnMenuItemClickListener(item -> {
            if (importing) return true;
            switch (item.getItemId()) {
                case 1: state.advanceAll(data); resetView(); break;
                case 2: controls.getChildAt(1).performClick(); break;
                case 3: chooseSource(); break;
                case 4: state.setLoopAll(data,!state.allLoop(data)); resetView(); break;
                case 5: loadEarlier(); break;
                case 6: reloadLatest(); break;
                case 7: refreshSource(SAFSource.selected(this), true, false); break;
                case 8: ReplayDatePicker.chooseRoom(this, data, state, this::resetView); break;
                case 9: state.normalDates(!state.normalDates()); if (data != null) drawRoomList(); break;
                case 10: state.showAllMessages(!item.isChecked()); homeSignature = ""; resetView(); break;
                default: return false;
            }
            return true;
        }); menu.show();
    }
    @Override public void onBackPressed() {
        if (importing) { toast("正在导入数据，请等待完成"); return; }
        if (inChat) { inChat = false; stopHeart(); homePanel.setVisibility(View.VISIBLE); chatPanel.setVisibility(View.GONE); title.setText("CHATS"); updateHeader(); drawRoomList(); }
        else super.onBackPressed();
    }
    private void drawRoomList() {
        if (data == null || rooms == null) return;
        int previousPosition=roomList.getFirstVisiblePosition(); View first=roomList.getChildAt(0);
        int previousTop=first==null?0:first.getTop(); String anchor=null;
        android.widget.ListAdapter previous=roomList.getAdapter();
        if(first!=null && previous!=null && previousPosition<previous.getCount() && (previousPosition>0 || previousTop<roomList.getPaddingTop()))
            anchor=((ReplayData.Room)previous.getItem(previousPosition)).id;
        final java.util.Map<String, ReplayClock.Frame> frames = new java.util.HashMap<>();
        final List<ReplayData.Room> displayedRooms = new ArrayList<>(rooms);
        final java.util.Map<String, List<ReplayData.Message>> lastMessages = new java.util.HashMap<>();
        final java.util.Map<String, Long> unreadCounts = new java.util.HashMap<>();
        StringBuilder observed=new StringBuilder();
        boolean showAll = state.showAllMessages();
        for (ReplayData.Room r : displayedRooms) { ReplayState own=state.forRoom(data,r.id); ReplayClock.Frame frame=own.displayFrame(r.duration); frames.put(r.id,frame); lastMessages.put(r.id, data.messages(r.id, frame, null, 1)); unreadCounts.put(r.id, showAll ? 0L : data.unread(r.id, frame, own.readCursor(r.id, frame)).count); observed.append(r.id).append(':').append(data.latestSignature(r.id,frame)).append('|'); }
        homeSignature=observed.toString();
        long totalUnread = 0; for (long count : unreadCounts.values()) totalUnread += count; navigationUnread.setText(Long.toString(totalUnread)); navigationUnread.setVisibility(totalUnread == 0 ? View.GONE : View.VISIBLE);
        displayedRooms.sort((a, b) -> { List<ReplayData.Message> aa = lastMessages.get(a.id), bb = lastMessages.get(b.id); if (aa.isEmpty() || bb.isEmpty()) return aa.isEmpty() == bb.isEmpty() ? a.id.compareTo(b.id) : aa.isEmpty() ? 1 : -1; ReplayData.Message x = aa.get(0), y = bb.get(0); int days = Integer.compare(frames.get(a.id).day-x.day, frames.get(b.id).day-y.day); if (days != 0) return days; int seconds = Integer.compare(y.second, x.second); return seconds != 0 ? seconds : Long.compare(y.id, x.id); });
        roomList.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return displayedRooms.size(); }
            @Override public Object getItem(int position) { return displayedRooms.get(position); }
            @Override public long getItemId(int position) { return position; }
            @Override public View getView(int position, View reused, ViewGroup parent) {
                ReplayData.Room selected = displayedRooms.get(position);
                ReplayClock.Frame frame = frames.get(selected.id);
                LinearLayout row = new ReplayRoomRow(ReplayActivity.this); row.setBaselineAligned(false); row.setGravity(Gravity.CENTER_VERTICAL); row.setPadding(dp(16), dp(12), dp(16), dp(12));
                android.widget.FrameLayout portrait = new android.widget.FrameLayout(ReplayActivity.this); portrait.setBackground(shape(0x14000000,24));
                // 原头像先画外层和内层灰底，再单独裁切图片；不能把内层底色一起裁切。
                android.widget.FrameLayout inset = new android.widget.FrameLayout(ReplayActivity.this); inset.setBackground(shape(0x14000000,23));
                ImageView avatar = new ImageView(ReplayActivity.this); avatar.setScaleType(ImageView.ScaleType.CENTER_CROP); avatar.setBackground(shape(Color.TRANSPARENT,23)); avatar.setClipToOutline(true);
                inset.addView(avatar,new android.widget.FrameLayout.LayoutParams(-1,-1)); portrait.addView(inset,new android.widget.FrameLayout.LayoutParams(dp(46),dp(46),Gravity.CENTER));
                row.addView(portrait, new LinearLayout.LayoutParams(dp(48), dp(48))); loadImage(avatar, null, selected.avatar, dp(46));
                LinearLayout body = column(); LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1); params.leftMargin = dp(12); row.addView(body, params);
                TextView name = text(selected.name, 14, Color.BLACK); name.setSingleLine(); name.setEllipsize(android.text.TextUtils.TruncateAt.END); ReplayStyle.bold(name); body.addView(name);
                List<ReplayData.Message> latestMessages = lastMessages.get(selected.id);
                String preview = "";
                if (!latestMessages.isEmpty()) { ReplayData.Message last = latestMessages.get(0); preview = last.content == null ? "" : last.content;
                    if (preview.isEmpty()) preview = last.type == 2 ? "写真を送信しました" : last.type == 3 ? "動画を送信しました" : ""; }
                // 不可变 span 让 TextView 使用支持 maxLines 省略的 StaticLayout，摘要原文保持不变。
                if(!preview.isEmpty()) { TextView snippet = text(preview, 12, 0xffc2c2c2); snippet.setText(new android.text.SpannedString(snippet.getText()),TextView.BufferType.NORMAL); snippet.setMaxLines(1); snippet.setEllipsize(android.text.TextUtils.TruncateAt.END); snippet.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE); snippet.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE); LinearLayout.LayoutParams snippetLayout = new LinearLayout.LayoutParams(-1, -2); snippetLayout.topMargin = dp(4); body.addView(snippet, snippetLayout); }
                LinearLayout right = column(); right.setGravity(Gravity.RIGHT); right.setPadding(0,dp(2),0,dp(2)); LinearLayout.LayoutParams rightLayout = new LinearLayout.LayoutParams(-2, -1); rightLayout.leftMargin = dp(10); row.addView(right, rightLayout);
                if (!latestMessages.isEmpty()) { ReplayData.Message last = latestMessages.get(0);
                    TextView time = text(last.day == frame.day ? String.format(Locale.ROOT, "%d:%02d", last.second / 3600, last.second / 60 % 60) : displayDate(selected, last.day), 10, Color.rgb(163, 163, 163)); time.setMaxLines(2); time.setGravity(Gravity.RIGHT); time.setMaxWidth(dp(140)); right.addView(time,new LinearLayout.LayoutParams(Math.min(dp(140),(int)Math.ceil(time.getPaint().measureText(time.getText().toString()))),-2)); }
                long unread = unreadCounts.get(selected.id);
                if (unread > 0) { ReplayBadge badge = new ReplayBadge(ReplayActivity.this); badge.setMinimumWidth(dp(24)); badge.setPadding(dp(8), 0, dp(8), 0); badge.setBackgroundColor(0xff4000f7); TextView count = text(Long.toString(unread), 12, Color.WHITE); ReplayStyle.bold(count); badge.addView(count,new android.widget.FrameLayout.LayoutParams(-2,-2)); LinearLayout.LayoutParams badgeLayout = new LinearLayout.LayoutParams(-2, dp(24)); badgeLayout.topMargin = latestMessages.isEmpty()?0:dp(8); right.addView(badge, badgeLayout); }
                // ListView 会先用未约束宽度探测行高；固定右栏的完整固有宽度，避免单行日期随后被压窄。
                right.measure(View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED),View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED));
                rightLayout.width=right.getMeasuredWidth(); right.setLayoutParams(rightLayout);
                return row;
            }
        });
        if(anchor!=null) {
            int position=-1;for(int n=0;n<displayedRooms.size();n++)if(anchor.equals(displayedRooms.get(n).id)){position=n;break;}
            if(position>=0)roomList.setSelectionFromTop(position,previousTop-roomList.getPaddingTop());
            else if(!displayedRooms.isEmpty())roomList.setSelection(Math.min(previousPosition,displayedRooms.size()-1));
        }
        roomList.setOnItemClickListener((parent, view, position, id) -> {
            if (importing) return;
            room = displayedRooms.get(position); state.room(room.id); inChat = true;
            homePanel.setVisibility(View.GONE); chatPanel.setVisibility(View.VISIBLE); title.setText(room.name); updateHeader(); openUnread();
        });
    }
    private View tab(TextView label, String iconName, View underline) {
        LinearLayout area = column(); LinearLayout content = new LinearLayout(this); content.setGravity(Gravity.CENTER);
        ImageView image = new ImageView(this); image.setImageResource(icon(iconName)); image.setColorFilter(INK); content.addView(image, new LinearLayout.LayoutParams(dp(20), dp(20)));
        LinearLayout.LayoutParams textLayout = new LinearLayout.LayoutParams(-2, -2); textLayout.leftMargin = dp(8); content.addView(label, textLayout);
        area.addView(content, new LinearLayout.LayoutParams(-1, 0, 1)); underline.setBackgroundColor(INK); area.addView(underline, new LinearLayout.LayoutParams(-1, dp(2))); return area;
    }
    private void setPrime(boolean selected) {
        primeSelected = selected; fandomTab.setTextColor(selected ? 0xffa3a3a3 : INK); primeTab.setTextColor(selected ? INK : 0xffa3a3a3);
        ImageView fandomIcon = (ImageView)((LinearLayout)((LinearLayout)homeTabs.getChildAt(0)).getChildAt(0)).getChildAt(0);
        ImageView primeIcon = (ImageView)((LinearLayout)((LinearLayout)homeTabs.getChildAt(1)).getChildAt(0)).getChildAt(0);
        fandomIcon.setColorFilter(selected ? 0xffa3a3a3 : INK); primeIcon.setColorFilter(selected ? INK : 0xffa3a3a3);
        primeIcon.setImageResource(icon(selected ? "ic_sparkles_filled" : "ic_sparkles"));
        fandomUnderline.setVisibility(selected ? View.INVISIBLE : View.VISIBLE); primeUnderline.setVisibility(selected ? View.VISIBLE : View.INVISIBLE);
        updateHomeTab();
    }
    private void updateHomeTab() {
        boolean ready = data != null;
        roomList.setVisibility(ready && !primeSelected ? View.VISIBLE : View.GONE);
        primePanel.setVisibility(primeSelected ? View.VISIBLE : View.GONE);
        recentLabel.setText(primeSelected ? "Prime Chat" : "最近のチャットルーム");
    }
    private void loadPrimeRooms() {
        final List<ReplayPrimeArchive.Room> items = data.primeRooms();
        primeRooms.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return items.size(); }
            @Override public Object getItem(int position) { return items.get(position); }
            @Override public long getItemId(int position) { return position; }
            @Override public View getView(int position, View reused, ViewGroup parent) {
                ReplayPrimeArchive.Room item = items.get(position);
                LinearLayout row = column();
                row.setPadding(dp(20), dp(12), dp(20), dp(12));
                TextView name = text(item.name.isEmpty() ? "Prime Chat" : item.name, 16, 0xff164840);
                ReplayStyle.bold(name);
                row.addView(name);
                if (!item.preview.isEmpty()) {
                    TextView summary = text(item.preview, 13, 0xff465754);
                    summary.setSingleLine();
                    summary.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    row.addView(summary);
                }
                return row;
            }
        });
        primeRooms.setOnItemClickListener((parent, view, position, id) -> {
            if (importing) return;
            ReplayPrimeArchive.Room item = items.get(position);
            Intent intent = new Intent(this, ReplayPrimeActivity.class);
            intent.putExtra("talent_id", item.talentId);
            intent.putExtra("member_id", item.memberId);
            startActivity(intent);
        });
    }
    private void updateHeader() { headerSpacer.setVisibility(inChat ? View.VISIBLE : View.GONE); ((LinearLayout.LayoutParams)menuButton.getLayoutParams()).leftMargin = inChat ? dp(12) : 0; menuButton.requestLayout(); backButton.setImageResource(icon(inChat ? "ic_chevron_left" : "ic_people_add")); backButton.setContentDescription(inChat ? "戻る" : "追加"); menuButton.setImageResource(icon(inChat ? "ic_menu" : "ic_help")); menuButton.setContentDescription(inChat ? "メニュー" : "設定"); bellButton.setVisibility(inChat ? View.VISIBLE : View.GONE); updateNotificationIcon(); calendarButton.setVisibility(inChat ? View.VISIBLE : View.GONE); }
    private void updateNotificationIcon() {
        if(room==null || state==null || bellButton==null)return;
        android.app.NotificationManager manager=(android.app.NotificationManager)getSystemService(NOTIFICATION_SERVICE);
        bellButton.setImageResource(icon(state.notifications(room.id) && manager.areNotificationsEnabled()?"ic_notification_on":"ic_notification_off"));
    }
    private void openNotificationSettings() {
        if (room == null) return;
        android.app.NotificationManager manager = (android.app.NotificationManager)getSystemService(NOTIFICATION_SERVICE);
        if (!manager.areNotificationsEnabled()) { Intent intent = new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS); intent.putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName()); startActivity(intent); return; }
        boolean enabled = !state.notifications(room.id); state.notifications(room.id, enabled); bellButton.setImageResource(icon(enabled ? "ic_notification_on" : "ic_notification_off")); toast(enabled ? "通知がオンになりました" : "通知がオフになりました"); ReplayAlarm.reschedule(this);
    }
    private void chooseHistoryDay() {
        if (data == null || room == null) return;
        ReplayClock.Frame current = currentFrame(); String[] dates = new String[current.day + 1];
        for (int d = 0; d < dates.length; d++) dates[d] = displayDate(room, current.day - d);
        new AlertDialog.Builder(this).setTitle("カレンダー").setItems(dates, (dialog, selected) -> {
            int day = current.day - selected; ReplayClock.Frame cutoff = new ReplayClock.Frame(day, day == current.day ? current.second : 86399, current.cycle, false);
            followLatest = false;
            visible.clear(); visible.addAll(data.messages(room.id, cutoff, null, 80)); Collections.reverse(visible);
            moreLater = hasLater(current); viewPinnedHistory = moreLater; list.setAdapter(adapter); earlier.setEnabled(!visible.isEmpty()); list.setSelection(Math.max(0, visible.size() - 1)); toLatest.setVisibility(moreLater ? View.VISIBLE : View.GONE);
        }).show();
    }
    private void reloadRooms() {
        rooms = data.rooms(); room = null;
        for (ReplayData.Room r : rooms) if (r.id.equals(state.room())) room = r;
        if (room == null && !rooms.isEmpty()) room = rooms.get(0);
        drawTabs(); drawRoomList(); loadPrimeRooms(); updateHomeTab(); reloadLatest(); if (inChat && room != null) title.setText(room.name);
    }
    private void showSourcePrompt() { sourcePrompt.setVisibility(View.VISIBLE); updateHomeTab(); chatPanel.setVisibility(View.GONE); homePanel.setVisibility(View.VISIBLE); status.setText(""); }
    private void drawTabs() {
        tabs.removeAllViews();
        for (ReplayData.Room r : rooms) {
            Button b = button(r.name); b.setTextColor(room != null && room.id.equals(r.id) ? PINK : Color.GRAY);
            if (room != null && room.id.equals(r.id)) ReplayStyle.bold(b);
            b.setOnClickListener(v -> { room = r; state.room(r.id); drawTabs(); reloadLatest(); });
            tabs.addView(b, new LinearLayout.LayoutParams(-2, -1));
        }
    }
    private void resetView() {
        messageText.dismiss();
        if (data == null) return;
        signature = ""; shownCycle = -1; firstUnreadId = -1; if (inChat) openUnread(); else reloadLatest(); tick(); ReplayAlarm.reschedule(this);
    }
    private void tick() {
        if(room==null)return;
        ReplayClock.Frame frame = currentFrame();
        if (shownRevision != roomState().revision() || frame.requiresRebuild(shownFrame)) { firstUnreadId = -1; if (inChat) openUnread(); else reloadLatest(); }
        if (inChat) updateDay(frame.day + 1);
        if (!visible.isEmpty()) {
            ReplayData.Message lastShown = visible.get(visible.size() - 1);
            if (!frame.includes(lastShown.day, lastShown.second)) reloadLatest();
        }
        if (room != null) {
            String next = data.latestSignature(room.id, frame);
            if (!next.equals(signature)) {
                if (shownCycle != frame.cycle) reloadLatest(); else if (!viewPinnedHistory) { if (visible.isEmpty()) reloadLatest(); else appendDue(frame); }
                else { moreLater = hasLater(frame); if (moreLater) toLatest.setVisibility(View.VISIBLE); }
                signature = next; shownCycle = frame.cycle; if (!inChat) drawRoomList();
            }
        }
        if (!inChat && rooms != null) {
            StringBuilder all = new StringBuilder(); for (ReplayData.Room r : rooms) all.append(r.id).append(':').append(data.latestSignature(r.id, state.displayFrame(data,r.id))).append('|');
            if (!all.toString().equals(homeSignature)) { homeSignature = all.toString(); drawRoomList(); }
        }
        state.saveRoomNotices(data);
        shownFrame = frame; shownRevision = roomState().revision();
        scheduleReadExposure();
    }
    private void reloadLatest() {
        latestPosition.reset();if(toLatest!=null)toLatest.setVisibility(View.GONE);
        followLatest = true;
        viewPinnedHistory = false;
        moreLater = false;
        visible.clear();
        if (data != null && room != null) {
            ReplayClock.Frame frame = currentFrame();
            showingOwnMessages = state.showOwnMessages(room.id);
            visible.addAll(data.messages(room.id, frame, null, 80)); Collections.reverse(visible);
            signature = data.latestSignature(room.id, frame); shownCycle = frame.cycle;
            shownFrame = frame; shownRevision = roomState().revision();
        }
        list.setAdapter(adapter); earlier.setEnabled(!visible.isEmpty());
        list.setSelection(Math.max(0, visible.size() - 1));
    }
    private void openUnread() {
        if (data == null || room == null) return;
        ReplayClock.Frame frame = currentFrame();
        if (inChat) updateDay(frame.day + 1);
        if (state.showAllMessages()) { firstUnreadId = -1; reloadLatest(); return; }
        showingOwnMessages = state.showOwnMessages(room.id);
        followLatest = false;
        latestPosition.reset();
        ReplayData.Unread unread = data.unread(room.id, frame, roomState().readCursor(room.id, frame)); firstUnreadId = unread.first == null ? -1 : unread.first.id;
        if (unread.first == null) { reloadLatest(); return; }
        visible.clear(); visible.addAll(data.messages(room.id, frame, unread.first, 20)); Collections.reverse(visible); int position = visible.size();
        visible.addAll(data.messagesStartingAt(room.id, frame, unread.first, 80));
        moreLater = !data.messagesAfter(room.id, frame, visible.get(visible.size() - 1), 1).isEmpty(); viewPinnedHistory = moreLater;
        signature = data.latestSignature(room.id, frame); shownCycle = frame.cycle; shownFrame = frame; shownRevision = roomState().revision();
        list.setAdapter(adapter); earlier.setEnabled(!visible.isEmpty()); list.setSelectionFromTop(position, 0); scheduleReadExposure();
    }
    private void loadLater() {
        if (importing || data == null || visible.isEmpty() || room == null) return;
        ReplayClock.Frame frame = currentFrame(); List<ReplayData.Message> page = data.messagesAfter(room.id, frame, visible.get(visible.size() - 1), 80);
        visible.addAll(page); moreLater = !visible.isEmpty() && !data.messagesAfter(room.id, frame, visible.get(visible.size() - 1), 1).isEmpty(); if (!moreLater) viewPinnedHistory = false; adapter.notifyDataSetChanged();
    }
    private void scheduleReadExposure() { handler.removeCallbacks(readExposure); if (resumed && inChat && !userScrolling && !importing) handler.postDelayed(readExposure, 500); }
    private void recordReadExposure() {
        if (!resumed || !inChat || importing || userScrolling || data == null || room == null || state.showAllMessages()) return;
        int first = list.getFirstVisiblePosition();
        for (int i = list.getChildCount() - 1; i >= 0; i--) {
            View item = list.getChildAt(i); int index = first + i;
            if (index >= 0 && index < visible.size() && item.getBottom() <= list.getHeight() - list.getPaddingBottom() && item.getBottom() > list.getPaddingTop()) {
                ReplayData.Message exposed = visible.get(index);
                if (exposed.own) continue;
                if (roomState().markRead(room.id, exposed, currentFrame())) homeSignature = "";
                break;
            }
        }
    }
    private void appendDue(ReplayClock.Frame frame) {
        View bottom = list.getChildCount() == 0 ? null : list.getChildAt(list.getChildCount() - 1);
        boolean atBottom = !moreLater && list.getLastVisiblePosition() == visible.size() - 1 && bottom != null && bottom.getBottom() <= list.getHeight() - list.getPaddingBottom();
        List<ReplayData.Message> recent = data.messages(room.id, frame, null, 80);
        long lastId = visible.get(visible.size() - 1).id;
        int match = -1;
        for (int i = 0; i < recent.size(); i++) if (recent.get(i).id == lastId) { match = i; break; }
        if (match < 0) { if (atBottom) reloadLatest(); else { moreLater = true; viewPinnedHistory = true; toLatest.setVisibility(View.VISIBLE); } return; }
        for (int i = match - 1; i >= 0; i--) visible.add(recent.get(i));
        adapter.notifyDataSetChanged();
        if (atBottom) { followLatest = true; list.setSelection(Math.max(0, visible.size() - 1)); }
    }
    private void alignLatest() {
        updateLatestButton();
        if (!followLatest || !inChat || userScrolling || importing || moreLater || visible.isEmpty() || list.getHeight() == 0) return;
        int last = visible.size() - 1;
        if (list.getLastVisiblePosition() != last) { list.setSelection(last); return; }
        View child = list.getChildAt(last - list.getFirstVisiblePosition());
        int bottom = list.getHeight() - list.getPaddingBottom();
        if (child != null && child.getBottom() > bottom) {
            // 媒体尺寸异步改变后仍跟随末尾；触摸历史时立即退出跟随。
            list.setSelectionFromTop(last, bottom - child.getHeight() - list.getPaddingTop());
        }
    }
    private void updateLatestButton() {
        if(toLatest==null)return;
        if(visible.isEmpty()){latestPosition.reset();toLatest.setVisibility(View.GONE);return;}
        if(moreLater){toLatest.setVisibility(View.VISIBLE);return;}
        if(list.getChildCount()==0 || list.getHeight()==0){toLatest.setVisibility(View.GONE);return;}
        int last=list.getLastVisiblePosition(),index=0,bottom=list.getHeight()-list.getPaddingBottom();
        if(last<0 || last>=visible.size()){toLatest.setVisibility(View.GONE);return;}
        // Adapter把日期、未读标记和消息放在同一行；还原原反向LazyColumn的独立项位置。
        for(int n=visible.size()-1;n>last;n--)index+=1+(n==0 || visible.get(n-1).day!=visible.get(n).day?1:0)+(visible.get(n).id==firstUnreadId?1:0);
        ViewGroup row=(ViewGroup)list.getChildAt(last-list.getFirstVisiblePosition());
        if(row==null){toLatest.setVisibility(View.GONE);return;}
        for(int n=row.getChildCount()-1;n>=0;n--) {
            View item=row.getChildAt(n);int top=row.getTop()+item.getTop(),end=row.getTop()+item.getBottom();
            if(top>=bottom){index++;continue;}
            latestPosition.update(index,Math.max(0,end-bottom));
            toLatest.setVisibility(latestPosition.visible(getResources().getDisplayMetrics().density)?View.VISIBLE:View.GONE);return;
        }
        toLatest.setVisibility(View.GONE);
    }
    private boolean hasLater(ReplayClock.Frame frame) {
        return visible.isEmpty() ? !data.messages(room.id, frame, null, 1).isEmpty()
                : !data.messagesAfter(room.id, frame, visible.get(visible.size() - 1), 1).isEmpty();
    }
    private void loadEarlier() {
        if (importing || data == null || visible.isEmpty() || room == null) return;
        followLatest = false;
        List<ReplayData.Message> page = data.messages(room.id, currentFrame(), visible.get(0), 80);
        if (page.isEmpty()) { earlier.setEnabled(false); return; }
        int position = list.getFirstVisiblePosition(); View child = list.getChildAt(0); int top = child == null ? 0 : child.getTop();
        Collections.reverse(page); visible.addAll(0, page); adapter.notifyDataSetChanged(); list.setSelectionFromTop(position + page.size(), top - list.getPaddingTop());
    }
    private static String fictionalTime(int day, int second) {
        return ReplayDates.time(day, second);
    }
    private String displayDate(ReplayData.Room source, int day) {
        return ReplayDates.display(day, source == null ? null : source.sourceStart, state.normalDates());
    }
    private ReplayState roomState() { return state.forRoom(data,room.id); }
    private ReplayClock.Frame currentFrame() { return roomState().displayFrame(room.duration); }
    private void chooseSource() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE); intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(intent, 51);
    }
    @Override protected void onActivityResult(int request, int result, Intent intent) {
        super.onActivityResult(request, result, intent);
        if (request == ReplayMenuActivity.REQUEST_HISTORY && result == RESULT_OK && intent != null && inChat
                && room != null && room.id.equals(intent.getStringExtra("room_id"))) {
            pendingHistoryMessage = intent.getLongExtra(ReplayMenuActivity.HISTORY_MESSAGE, -1);
            return;
        }
        if (request != 51 || result != RESULT_OK || intent == null || intent.getData() == null || importing) return;
        try { getContentResolver().takePersistableUriPermission(intent.getData(), Intent.FLAG_GRANT_READ_URI_PERMISSION); }
        catch (SecurityException e) { toast("无法保存目录授权，请重新选择支持长期访问的目录"); return; }
        refreshSource(intent.getData(), true, false);
    }
    private void refreshSource(android.net.Uri tree, boolean force, boolean automatic) {
        if (tree == null || importing) return;
        final boolean forceRefresh = force || data == null;
        final android.content.Context application = getApplicationContext();
        int originalPosition = list.getFirstVisiblePosition(); View originalChild = list.getChildAt(0); final int originalTop = originalChild == null ? 0 : originalChild.getTop();
        final long anchorMessage = originalPosition >= 0 && originalPosition < visible.size() ? visible.get(originalPosition).id : -1;
        importing = true; autoRefreshing = automatic; ReplayAlarm.importing = true; handler.removeCallbacks(ticker); status.setText("正在读取原 SQLite 数据…");
        mediaGeneration++;
        status.setVisibility(View.VISIBLE);
        menuButton.setEnabled(false);
        for (int i = 0; i < controls.getChildCount(); i++) controls.getChildAt(i).setEnabled(false);
        tabs.setEnabled(false); earlier.setEnabled(false); latest.setEnabled(false);
        if (data != null) { data.close(); data = null; }
        sourceWorker = new Thread(() -> {
            String error = null; SAFSource.Result result = null; ReplayData reopened = null;
            try { result = SAFSource.refresh(application, tree, forceRefresh); reopened = new ReplayData(application); boolean reset = state.ensureData(reopened.version, reopened.duration, reopened.epoch); if (result.resetRequired && !reset) state.reset(); }
            catch (Exception e) { error = e.getMessage(); }
            if (reopened == null && !destroyed) try { reopened = new ReplayData(application); } catch (Exception ignored) { }
            final String failure = error; final SAFSource.Result update = result;
            final ReplayData ready = reopened;
            if (destroyed) { if (ready != null) ready.close(); ReplayAlarm.importing = false; ReplayAlarm.reschedule(application); return; }
            handler.post(() -> {
                importing = false; ReplayAlarm.importing = false;
                sourceWorker = null;
                if (destroyed || isDestroyed()) { if (ready != null) ready.close(); ReplayAlarm.reschedule(application); return; }
                data = ready;
                for (int i = 0; i < controls.getChildCount(); i++) controls.getChildAt(i).setEnabled(true);
                tabs.setEnabled(true); latest.setEnabled(true); bitmaps.evictAll();
                menuButton.setEnabled(true);
                status.setVisibility(View.GONE);
                if (data != null) {
                    sourcePrompt.setVisibility(View.GONE); updateHomeTab();
                    if (rooms == null || update == null || update.changed) {
                        reloadRooms();
                        if (inChat && update != null && !update.resetRequired && anchorMessage >= 0) restoreHistory(anchorMessage, originalTop);
                    }
                }
                else showSourcePrompt();
                if (failure == null) { if (update != null && (update.changed || !automatic)) toast(update.changed ? update.message : "数据没有变化"); }
                else new AlertDialog.Builder(this).setTitle("无法更新数据").setMessage(failure).setPositiveButton("确定", null).show();
                if (data != null) { tick(); openPendingHistory(); if (resumed) retryFailedMedia(); }
                ReplayAlarm.reschedule(this); if (resumed && data != null) handler.post(ticker);
            });
        }, "replay-source"); sourceWorker.start();
    }
    private void openPendingHistory() {
        if (pendingHistoryMessage < 0 || importing || data == null || room == null || !inChat) return;
        ReplayClock.Frame frame = currentFrame();
        ReplayData.Message target = data.historyMessage(room.id, frame, pendingHistoryMessage);
        pendingHistoryMessage = -1;
        if (target == null) { toast("这条消息已不可查阅"); return; }
        List<ReplayData.Message> earlierMessages = data.messages(room.id, frame, target, 20);
        Collections.reverse(earlierMessages);
        visible.clear();
        visible.addAll(earlierMessages);
        visible.addAll(data.messagesStartingAt(room.id, frame, target, 80));
        followLatest = false;
        moreLater = hasLater(frame);
        viewPinnedHistory = moreLater;
        list.setAdapter(adapter);
        earlier.setEnabled(!earlierMessages.isEmpty());
        int dayBadgeBottom = ((View)dayPill.getParent()).getBottom();
        int top = Math.max(0, dayBadgeBottom - list.getTop() - list.getPaddingTop()) + dp(4);
        list.setSelectionFromTop(earlierMessages.size(), top);
        updateLatestButton();
    }
    private void restoreHistory(long targetId, int top) {
        if (room == null || data == null) return;
        ReplayClock.Frame frame = currentFrame(); List<ReplayData.Message> rebuilt = new ArrayList<>(); ReplayData.Message before = null;
        boolean found = false;
        while (!found) {
            List<ReplayData.Message> page = data.messages(room.id, frame, before, 80); if (page.isEmpty()) break;
            for (ReplayData.Message m : page) { rebuilt.add(m); if (m.id == targetId) found = true; }
            before = page.get(page.size() - 1);
        }
        if (!found) return;
        followLatest = false;
        Collections.reverse(rebuilt); visible.clear(); visible.addAll(rebuilt); adapter.notifyDataSetChanged();
        for (int i = 0; i < visible.size(); i++) if (visible.get(i).id == targetId) { list.setSelectionFromTop(i, top - list.getPaddingTop()); break; }
    }
    private void failureScreen(Exception error) {
        TextView view = text("无法打开离线数据\n" + error.getMessage(), 16, INK); view.setPadding(dp(20), dp(30), dp(20), dp(20)); setContentView(view);
    }
    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        updateNotificationIcon();
        if (data != null && !importing) {
            if (inChat && room != null && showingOwnMessages != state.showOwnMessages(room.id)) openUnread();
            tick();
            openPendingHistory();
        }
        if (!importing && SAFSource.selected(this) != null) refreshSource(SAFSource.selected(this), false, true);
        else if (data != null && !importing) { handler.removeCallbacks(ticker); handler.post(ticker); ReplayAlarm.reschedule(this); }
    }
    @Override protected void onPause() { resumed = false; messageText.dismiss(); handler.removeCallbacks(ticker); handler.removeCallbacks(readExposure); stopHeart(); if (data != null && !importing) ReplayAlarm.reschedule(this); super.onPause(); }
    @Override protected void onDestroy() { destroyed = true; mediaGeneration++; handler.removeCallbacks(ticker); stopHeart(); if (sourceWorker != null) sourceWorker.interrupt(); mediaPool.shutdownNow(); if (data != null) { data.close(); data = null; } super.onDestroy(); }
    private void updateDay(int day) {
        String label = "Day " + day; if (!label.contentEquals(dayPill.getText())) dayPill.setText(label);
        int color = ReplayDayStyle.color(day);
        dayPill.setTextColor(color); dayHeart.setColorFilter(color, android.graphics.PorterDuff.Mode.SRC_IN);
        int size = ReplayDayStyle.heartSize(day);
        if (size != shownHeartSize) {
            stopHeart(); shownHeartSize = size; dayHeart.getLayoutParams().width = dp(size); dayHeart.getLayoutParams().height = dp(size); dayHeart.requestLayout();
            ReplayDayStyle.icon(dayHeart,size);
            heartPulse = ReplayDayStyle.pulse(dayHeart, size);
        }
    }
    private void stopHeart() { if (heartPulse != null) heartPulse.cancel(); shownHeartSize = 0; }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private void toast(String text) { Toast.makeText(this, text, Toast.LENGTH_LONG).show(); }
    private LinearLayout column() { LinearLayout v = new LinearLayout(this); v.setOrientation(LinearLayout.VERTICAL); return v; }
    private TextView text(String content, int size, int color) { TextView v = new ReplayTextView(this); v.setText(content); ReplayStyle.text(v, size, false); v.setTextColor(color); return v; }
    private Button button(String content) { Button b = new Button(this); b.setText(content); ReplayStyle.text(b, 12, false); b.setAllCaps(false); b.setMinWidth(0); b.setMinimumWidth(0); b.setTextColor(PINK); b.setPadding(dp(8), 0, dp(8), 0); b.setBackgroundColor(Color.TRANSPARENT); return b; }
    private int icon(String name) { return getResources().getIdentifier(name, "drawable", getPackageName()); }
    private ImageButton iconButton(String name, int fallback, String description) { ImageButton button = new ImageButton(this); int resource = icon(name); button.setImageResource(resource == 0 ? fallback : resource); button.setColorFilter(Color.rgb(20, 20, 20)); button.setBackgroundColor(Color.TRANSPARENT); button.setContentDescription(description); button.setPadding(dp(8), dp(8), dp(8), dp(8)); return button; }
    private GradientDrawable shape(int color, int radius) { GradientDrawable d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(radius)); return d; }
    private void loadImage(ImageView image, TextView missing, String path) {
        loadImage(image, missing, path, 0);
    }
    private void loadImage(ImageView image, TextView missing, String path, int avatarSize) {
        if (destroyed) return;
        String cacheKey = avatarSize > 0 ? "avatar:" + avatarSize + ":" + path : path;
        image.setTag(cacheKey); Bitmap known = path == null ? null : bitmaps.get(cacheKey);
        if (known != null) { if (avatarSize > 0 && image.getBackground() instanceof GradientDrawable) ((GradientDrawable)image.getBackground()).setColor(Color.TRANSPARENT); image.setImageBitmap(known); image.setVisibility(View.VISIBLE); if (missing != null) { image.setMinimumHeight(0); missing.setVisibility(View.GONE); } return; }
        if (path == null || path.isEmpty()) { if (missing != null) { image.setVisibility(View.GONE); missing.setText(ReplayImageDecoder.MISSING_MESSAGE); missing.setVisibility(View.VISIBLE); missing.setClickable(false); } return; }
        final android.content.Context application = getApplicationContext(); final int generation = mediaGeneration;
        try { mediaPool.execute(() -> {
            if (destroyed || generation != mediaGeneration) return;
            Bitmap result = null;
            boolean absent = false;
            try {
                File file = SAFSource.media(application, path);
                if (avatarSize > 0) result = ReplayAvatarDecoder.decode(file, avatarSize);
                else result = ReplayImageDecoder.decode(file, 900);
                if (result != null && !destroyed && generation == mediaGeneration) bitmaps.put(cacheKey, result);
            } catch (java.io.FileNotFoundException ignored) { absent = true; }
            catch (Exception ignored) { }
            final Bitmap bitmap = result;
            final boolean fileMissing = absent;
            handler.post(() -> { if (destroyed || generation != mediaGeneration || !cacheKey.equals(image.getTag())) return; if (bitmap != null) { if (avatarSize > 0 && image.getBackground() instanceof GradientDrawable) ((GradientDrawable)image.getBackground()).setColor(Color.TRANSPARENT); image.setImageBitmap(bitmap); image.setVisibility(View.VISIBLE); if (missing != null) { image.setMinimumHeight(0); missing.setVisibility(View.GONE); } }
                else if (missing != null) { image.setVisibility(fileMissing ? View.GONE : View.VISIBLE); missing.setText(fileMissing ? ReplayImageDecoder.MISSING_MESSAGE : "画像の読み込みに失敗しました"); missing.setVisibility(View.VISIBLE); missing.setClickable(!fileMissing); rememberFailedMedia(image, missing, path, null); } });
        }); } catch (java.util.concurrent.RejectedExecutionException ignored) { }
    }
    private void rememberFailedMedia(ImageView image, TextView label, String path, ReplayData.Message message) {
        failedMedia.removeIf(failed -> failed.image.get() == null || failed.image.get() == image);
        failedMedia.add(new FailedMedia(image, label, path, message));
    }
    private void retryFailedMedia() {
        List<FailedMedia> retry = new ArrayList<>(failedMedia); failedMedia.clear();
        for (FailedMedia failed : retry) {
            ImageView image = failed.image.get(); TextView label = failed.label.get();
            if (image == null || label == null || !image.isAttachedToWindow() || !failed.key.equals(image.getTag())) continue;
            if (failed.message == null) loadImage(image, label, failed.path); else loadVideo(image, label, failed.message);
        }
    }
    private final class MessageAdapter extends BaseAdapter {
        @Override public int getCount() { return visible.size(); }
        @Override public Object getItem(int position) { return visible.get(position); }
        @Override public long getItemId(int position) { return position >= 0 && position < visible.size() ? visible.get(position).id : android.widget.AdapterView.INVALID_ROW_ID; }
        @Override public View getView(int position, View converted, ViewGroup parent) {
            ReplayData.Message message = visible.get(position);
            LinearLayout wrapper = column();
            if (position == 0 || visible.get(position - 1).day != message.day) {
                LinearLayout dateArea = column(); dateArea.setPadding(0, dp(20), 0, dp(20)); View divider = new View(ReplayActivity.this); divider.setBackgroundColor(0x0f000000); dateArea.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
                TextView date = text(displayDate(room, message.day), 10, Color.rgb(163, 163, 163)); date.setGravity(Gravity.CENTER); LinearLayout.LayoutParams dateLayout = new LinearLayout.LayoutParams(-1, -2); dateLayout.topMargin = dp(8); dateArea.addView(date, dateLayout); wrapper.addView(dateArea, new LinearLayout.LayoutParams(-1, -2));
            }
            if (message.id == firstUnreadId) {
                LinearLayout unreadArea = new LinearLayout(ReplayActivity.this); unreadArea.setGravity(Gravity.CENTER); unreadArea.setPadding(0, dp(12), 0, 0);
                LinearLayout pill = new LinearLayout(ReplayActivity.this); pill.setGravity(Gravity.CENTER_VERTICAL); pill.setPadding(dp(14), dp(10), dp(14), dp(10)); pill.setBackground(shape(0x3d000000, 999));
                int bookmark = icon("ic_bookmark"); if (bookmark != 0) { ImageView image = new ImageView(ReplayActivity.this); image.setImageResource(bookmark); image.setColorFilter(Color.WHITE); pill.addView(image, new LinearLayout.LayoutParams(dp(16), dp(16))); }
                TextView unread = text("ここから未読メッセージ", 10, Color.WHITE); LinearLayout.LayoutParams unreadLabel = new LinearLayout.LayoutParams(-2, -2); unreadLabel.leftMargin = dp(4); pill.addView(unread, unreadLabel); unreadArea.addView(pill); wrapper.addView(unreadArea);
            }
            LinearLayout row = new LinearLayout(ReplayActivity.this); row.setPadding(0, dp(20), 0, 0);
            wrapper.addView(row);
            LinearLayout body = column();
            LinearLayout.LayoutParams bodyParams = new LinearLayout.LayoutParams(0, -2, 1);
            if (!message.own) {
                ImageView avatar = new ImageView(ReplayActivity.this); avatar.setScaleType(ImageView.ScaleType.CENTER_CROP); avatar.setBackground(shape(Color.rgb(248, 228, 236), 20)); avatar.setClipToOutline(true);
                row.addView(avatar, new LinearLayout.LayoutParams(dp(32), dp(32))); if (room != null) loadImage(avatar, null, room.avatar, dp(32));
                bodyParams.leftMargin = dp(6);
                TextView name = text(room == null ? "" : room.name, 12, Color.rgb(20, 20, 20)); ReplayStyle.bold(name); name.setPadding(0, 0, 0, dp(3)); body.addView(name);
            }
            row.addView(body, bodyParams);
            LinearLayout contentLine = new LinearLayout(ReplayActivity.this); contentLine.setGravity(Gravity.BOTTOM); body.addView(contentLine, new LinearLayout.LayoutParams(-1, -2));
            if (message.own) contentLine.setGravity(Gravity.RIGHT | Gravity.BOTTOM);
            LinearLayout bubble = column();
            GradientDrawable bubbleShape = shape(message.own ? 0xff5426d9 : Color.WHITE, 12);
            bubbleShape.setCornerRadii(message.own ? new float[]{dp(12), dp(12), dp(12), dp(12), 0, 0, dp(12), dp(12)}
                    : new float[]{0, 0, dp(12), dp(12), dp(12), dp(12), dp(12), dp(12)});
            if (message.type == 1) {
                bubble.setBackground(bubbleShape);
                bubble.setPadding(dp(12), dp(8), dp(12), dp(8));
            }
            int availableWidth = parent.getWidth() > 0 ? parent.getWidth() : getResources().getDisplayMetrics().widthPixels - dp(16);
            int mediaWidth = Math.round(availableWidth * .6178f);
            String timeText = String.format(Locale.ROOT, "%d:%02d", message.second / 3600, message.second / 60 % 60);
            TextView timestamp = text(timeText, 10, Color.rgb(163, 163, 163)); timestamp.setPadding(dp(6), 0, 0, dp(3)); timestamp.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
            if (message.own) {
                LinearLayout receipt = column();
                receipt.setGravity(Gravity.RIGHT);
                receipt.setPadding(0, 0, dp(6), dp(3));
                TextView read = text("既読", 10, timestamp.getCurrentTextColor());
                receipt.addView(read);
                timestamp.setPadding(0, 0, 0, 0);
                receipt.addView(timestamp);
                contentLine.addView(receipt, new LinearLayout.LayoutParams(-2, -2));
            }
            contentLine.addView(bubble, new LinearLayout.LayoutParams(-2, -2));
            int textWidth = Math.max(dp(48), availableWidth - dp(38) - timestamp.getMeasuredWidth() - dp(70) - dp(24));
            if (message.content != null && !message.content.isEmpty()) {
                TextView content = text(message.content, 14, message.own && message.type == 1 ? Color.WHITE : Color.rgb(20, 20, 20)); content.setMaxWidth(textWidth); bubble.addView(content);
                if (message.type == 1) messageText.bind(content, bubble, message.content, ReplayActivity.this::openLink);
            }
            if (message.type == 2) {
                ReplayMessageMedia media = new ReplayMessageMedia(ReplayActivity.this); bubble.addView(media, new LinearLayout.LayoutParams(mediaWidth, -2));
                ImageView image = new ImageView(ReplayActivity.this); image.setScaleType(ImageView.ScaleType.FIT_CENTER); image.setAdjustViewBounds(true); image.setMaxWidth(mediaWidth); image.setMinimumHeight(dp(96)); media.addView(image, new android.widget.FrameLayout.LayoutParams(-1, -2));
                TextView missing = text("", 12, Color.GRAY); missing.setVisibility(View.GONE); missing.setOnClickListener(v -> openMedia(message)); bubble.addView(missing); loadImage(image, missing, message.media);
                image.setOnClickListener(v -> openMedia(message));
            } else if (message.type == 3) {
                ReplayMessageMedia video = new ReplayMessageMedia(ReplayActivity.this); video.setBackgroundColor(Color.rgb(224, 224, 224));
                bubble.addView(video, new LinearLayout.LayoutParams(mediaWidth, mediaWidth));
                ImageView preview = new ImageView(ReplayActivity.this); preview.setScaleType(ImageView.ScaleType.CENTER_CROP); video.addView(preview, new android.widget.FrameLayout.LayoutParams(-1, -1));
                ImageView play = new ImageView(ReplayActivity.this); play.setImageResource(android.R.drawable.ic_media_play); play.setColorFilter(Color.WHITE); video.addView(play, new android.widget.FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER));
                TextView duration = text("", 10, Color.WHITE); duration.setBackgroundColor(0x77000000); duration.setPadding(dp(4), 0, dp(4), 0); video.addView(duration, new android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.LEFT | Gravity.BOTTOM));
                loadVideo(preview, duration, message); video.setContentDescription("動画"); video.setOnClickListener(v -> openMedia(message));
            }
            if (!message.own) contentLine.addView(timestamp, new LinearLayout.LayoutParams(-2, -2));
            return wrapper;
        }
    }
    private void openMedia(ReplayData.Message message) {
        if (importing) return;
        Intent intent = new Intent(this, ReplayMediaActivity.class); intent.putExtra("path", message.media); intent.putExtra("type", message.type);
        intent.putExtra("room_id", room.id); intent.putExtra("message_id", message.id); intent.putExtra("name", room.name); intent.putExtra("day", message.day); intent.putExtra("second", message.second); startActivity(intent);
    }
    private void openLink(String url) {
        if (importing) return;
        android.net.Uri uri = android.net.Uri.parse(url);
        if (!"http".equals(uri.getScheme()) && !"https".equals(uri.getScheme())) return;
        try { startActivity(new Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)); }
        catch (android.content.ActivityNotFoundException e) { toast("リンクを開けません"); }
    }
    private void loadVideo(ImageView image, TextView duration, ReplayData.Message message) {
        if (destroyed) return;
        String key = "video:" + message.media; image.setTag(key);
        Bitmap known = bitmaps.get(key);
        if (known != null) { videoFrame(image, known); duration.setText(videoDurations.get(key)); return; }
        final int generation = mediaGeneration; final android.content.Context application = getApplicationContext();
        try { mediaPool.execute(() -> {
            if (destroyed || generation != mediaGeneration) return;
            try {
                ReplayGalleryActivity.Thumbnail thumbnail = ReplayGalleryActivity.thumbnail(application, message, 900);
                if (destroyed || generation != mediaGeneration) { thumbnail.bitmap.recycle(); return; }
                bitmaps.put(key, thumbnail.bitmap); videoDurations.put(key, thumbnail.duration);
                handler.post(() -> { if (!destroyed && generation == mediaGeneration && key.equals(image.getTag())) { videoFrame(image, thumbnail.bitmap); duration.setText(thumbnail.duration); } });
            } catch (Exception e) { handler.post(() -> { if (!destroyed && generation == mediaGeneration && key.equals(image.getTag())) { duration.setText("動画の読み込みに失敗しました"); rememberFailedMedia(image, duration, message.media, message); } }); }
        }); } catch (java.util.concurrent.RejectedExecutionException ignored) { }
    }
    private void videoFrame(ImageView image, Bitmap bitmap) {
        image.setImageBitmap(bitmap); View container = (View)image.getParent(); ViewGroup.LayoutParams layout = container.getLayoutParams(); layout.height = Math.max(1, Math.round(layout.width * (float)bitmap.getHeight() / bitmap.getWidth())); container.setLayoutParams(layout);
    }
}
