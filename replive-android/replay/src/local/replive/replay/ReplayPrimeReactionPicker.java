package local.replive.replay;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.GridView;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

final class ReplayPrimeReactionPicker {
    private static final class Emoji {
        final String glyph, name;

        Emoji(String glyph, String name) {
            this.glyph = glyph;
            this.name = name;
        }
    }

    private final Activity activity;
    private final Typeface typeface;
    private final List<String> categories = new ArrayList<>();
    private final List<List<Emoji>> groups = new ArrayList<>();

    ReplayPrimeReactionPicker(Activity activity, Typeface typeface) throws IOException {
        this.activity = activity;
        this.typeface = typeface;
        int resource = activity.getResources().getIdentifier("prime_emoji_test", "raw", activity.getPackageName());
        try (BufferedReader input = new BufferedReader(new InputStreamReader(
                activity.getResources().openRawResource(resource), StandardCharsets.UTF_8))) {
            List<Emoji> group = null;
            for (String line; (line = input.readLine()) != null;) {
                if (line.startsWith("# group: ")) {
                    String name = line.substring("# group: ".length());
                    group = null;
                    if (!"Component".equals(name)) {
                        group = new ArrayList<>();
                        groups.add(group);
                        categories.add(categoryLabel(name));
                    }
                } else if (group != null && line.contains("; fully-qualified")) {
                    String[] fields = line.substring(line.indexOf('#') + 1).trim().split(" ", 3);
                    if (fields.length == 3) group.add(new Emoji(fields[0], fields[2]));
                }
            }
        }
        if (groups.isEmpty() || groups.get(0).isEmpty()) throw new IOException("Empty emoji catalogue");
    }

    void show(String current, boolean overridden, Consumer<String> change) {
        LinearLayout panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(16), dp(4), dp(16), 0);
        Spinner category = new Spinner(activity);
        category.setContentDescription("絵文字カテゴリ");
        ArrayAdapter<String> labels = new ArrayAdapter<>(activity, android.R.layout.simple_spinner_item, categories);
        labels.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        category.setAdapter(labels);
        panel.addView(category, new LinearLayout.LayoutParams(-1, dp(48)));

        GridView grid = new GridView(activity);
        grid.setNumColumns(GridView.AUTO_FIT);
        grid.setColumnWidth(dp(44));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        int gridHeight = Math.min(dp(318), (int)(activity.getResources().getDisplayMetrics().heightPixels * .42f));
        panel.addView(grid, new LinearLayout.LayoutParams(-1, gridHeight));
        EmojiAdapter emojis = new EmojiAdapter();
        grid.setAdapter(emojis);
        category.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View item, int position, long id) {
                emojis.group = groups.get(position);
                emojis.notifyDataSetChanged();
                grid.setSelection(0);
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });

        AlertDialog.Builder builder = new AlertDialog.Builder(activity).setTitle("リアクション").setView(panel)
                .setPositiveButton("閉じる", null);
        if (!current.isEmpty()) builder.setNegativeButton("外す", (dialog, index) -> change.accept(""));
        if (overridden) builder.setNeutralButton("元に戻す", (dialog, index) -> change.accept(null));
        AlertDialog dialog = builder.create();
        grid.setOnItemClickListener((parent, item, position, id) -> {
            change.accept(emojis.getItem(position).glyph);
            dialog.dismiss();
        });
        dialog.show();
    }

    private final class EmojiAdapter extends BaseAdapter {
        private List<Emoji> group = groups.get(0);
        @Override public int getCount() { return group.size(); }
        @Override public Emoji getItem(int position) { return group.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View recycled, ViewGroup parent) {
            TextView cell = (TextView) recycled;
            if (cell == null) {
                cell = new TextView(activity);
                cell.setGravity(Gravity.CENTER);
                cell.setTypeface(typeface);
                cell.setTextSize(24);
                cell.setIncludeFontPadding(false);
                cell.setLayoutParams(new AbsListView.LayoutParams(-1, dp(48)));
            }
            Emoji emoji = getItem(position);
            cell.setText(emoji.glyph);
            cell.setContentDescription(emoji.name);
            return cell;
        }
    }

    private static String categoryLabel(String category) {
        switch (category) {
            case "Smileys & Emotion": return "顔・気持ち";
            case "People & Body": return "人物・ジェスチャー";
            case "Animals & Nature": return "動物・自然";
            case "Food & Drink": return "食べ物・飲み物";
            case "Travel & Places": return "旅行・場所";
            case "Activities": return "イベント・活動";
            case "Objects": return "物";
            case "Symbols": return "記号";
            case "Flags": return "旗";
            default: return category;
        }
    }

    private int dp(int value) { return Math.round(value * activity.getResources().getDisplayMetrics().density); }
}
