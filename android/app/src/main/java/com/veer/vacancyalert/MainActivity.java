package com.veer.vacancyalert;

import android.Manifest;
import android.app.Activity;
import android.app.DatePickerDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.app.AlertDialog;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.widget.EditText;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private static final int BLUE = 0xFF1E4D8C;
    private static final int GREEN = 0xFF2E7D32;
    private static final int ORANGE = 0xFFE65100;
    private static final int GREY = 0xFF616161;
    private static final int LIGHT = 0xFFE3E8F0;
    private static final int RED = 0xFFC62828;
    private static final DateTimeFormatter SHOW_DATE =
            DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

    private Store store;
    private List<Post> all = new ArrayList<>();
    private boolean savedTab = false;
    private String filter = "all";       // all | permanent | contractual
    private boolean updating = false;
    private boolean showUnsure = false;  // posts whose subject (English?) isn't known
    private String query = "";

    private TextView status;
    private TextView empty;
    private Button tabAll, tabSaved, fAll, fPerm, fCon, unsureBtn;
    private PostAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new Store(this);
        Notifier.channels(this);
        askNotificationPermission();
        CheckJobService.schedule(this);
        buildUi();
        loadCache();
        refresh();
    }

    // ---------------- layout ----------------

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private Button button(String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp =
                new LinearLayout.LayoutParams(0, dp(42), 1f);
        lp.setMargins(dp(3), dp(3), dp(3), dp(3));
        b.setLayoutParams(lp);
        b.setPadding(dp(4), 0, dp(4), 0);
        return b;
    }

    private void toggleStyle(Button b, boolean on) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(8));
        g.setColor(on ? BLUE : LIGHT);
        b.setBackground(g);
        b.setTextColor(on ? Color.WHITE : Color.BLACK);
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setPadding(dp(6), 0, dp(6), 0);
        return r;
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFFF5F7FA);

        status = new TextView(this);
        status.setTextSize(13);
        status.setTextColor(GREY);
        status.setPadding(dp(12), dp(8), dp(12), dp(4));
        root.addView(status);

        LinearLayout tabs = row();
        tabAll = button("All posts", v -> { savedTab = false; render(); });
        tabSaved = button("★ Saved", v -> { savedTab = true; render(); });
        Button refreshBtn = button("↻ Refresh", v -> refresh(true));
        toggleStyle(refreshBtn, false);
        tabs.addView(tabAll);
        tabs.addView(tabSaved);
        tabs.addView(refreshBtn);
        root.addView(tabs);

        LinearLayout filters = row();
        fAll = button("All", v -> { filter = "all"; render(); });
        fPerm = button("Permanent", v -> { filter = "permanent"; render(); });
        fCon = button("Contractual", v -> { filter = "contractual"; render(); });
        filters.addView(fAll);
        filters.addView(fPerm);
        filters.addView(fCon);
        root.addView(filters);

        LinearLayout searchRow = row();
        EditText search = new EditText(this);
        search.setHint("🔍 Search title, source…");
        search.setSingleLine(true);
        search.setTextSize(15);
        GradientDrawable sb = new GradientDrawable();
        sb.setCornerRadius(dp(8));
        sb.setColor(Color.WHITE);
        sb.setStroke(dp(1), 0xFFC9D1DB);
        search.setBackground(sb);
        search.setPadding(dp(10), 0, dp(10), 0);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, dp(42), 2f);
        slp.setMargins(dp(3), dp(3), dp(3), dp(3));
        searchRow.addView(search, slp);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence c, int a, int b, int d) { }
            @Override public void onTextChanged(CharSequence c, int a, int b, int d) { }
            @Override public void afterTextChanged(Editable e) {
                query = e.toString().trim().toLowerCase(Locale.ROOT);
                render();
            }
        });
        unsureBtn = button("Unsure: hidden", v -> { showUnsure = !showUnsure; render(); });
        unsureBtn.setTextSize(12);
        searchRow.addView(unsureBtn);
        root.addView(searchRow);

        FrameLayout frame = new FrameLayout(this);
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setPadding(dp(8), dp(4), dp(8), dp(16));
        list.setClipToPadding(false);
        adapter = new PostAdapter();
        list.setAdapter(adapter);
        empty = new TextView(this);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(32), dp(32), dp(32), dp(32));
        empty.setTextColor(GREY);
        empty.setTextSize(15);
        frame.addView(list, new FrameLayout.LayoutParams(-1, -1));
        frame.addView(empty, new FrameLayout.LayoutParams(-1, -1));
        list.setEmptyView(empty);
        root.addView(frame, new LinearLayout.LayoutParams(-1, 0, 1f));

        setContentView(root);
    }

    // ---------------- data ----------------

    private void loadCache() {
        all = Sync.merged(this);
        render();
    }

    private void refresh() {
        refresh(false);
    }

    /** Gets GitHub's list, then (if due, or forced) checks the blocked sites from the phone. */
    private void refresh(boolean forcePhone) {
        if (updating) return;
        updating = true;
        status.setText("Checking for new posts…");
        new Thread(() -> {
            boolean ok = true;
            try {
                List<Post> fresh = Sync.run(getApplicationContext(), false);
                runOnUiThread(() -> { all = fresh; render(); status.setText("Checking government sites from your phone…"); });
            } catch (Exception e) {
                ok = false;
            }
            if (forcePhone || Sync.phoneDue(getApplicationContext())) {
                runOnUiThread(() -> status.setText("Checking government sites from your phone… (up to 2 min)"));
                List<Post> fresh = Sync.phoneCheck(getApplicationContext(), false);
                runOnUiThread(() -> { all = fresh; });
            }
            final boolean serverOk = ok;
            runOnUiThread(() -> {
                updating = false;
                render();
                if (!serverOk) {
                    status.setText("Couldn't reach GitHub (check your internet). Showing the last saved list.");
                }
            });
        }).start();
    }

    private String updatedText() {
        String u = store.cache() == null ? null : Post.updatedOf(store.cache());
        if (u == null) return "not yet";
        try {
            return OffsetDateTime.parse(u)
                    .format(DateTimeFormatter.ofPattern("d MMM, h:mm a", Locale.ENGLISH));
        } catch (Exception e) {
            return u;
        }
    }

    private LocalDate parse(String d) {
        if (d == null) return null;
        try {
            return LocalDate.parse(d);
        } catch (Exception e) {
            return null;
        }
    }

    private void render() {
        Set<String> saved = store.set("saved");
        List<Post> shown = new ArrayList<>();
        int unsure = 0;
        for (Post p : all) {
            if (!p.englishKnown()) unsure++;
            if (!p.englishKnown() && !showUnsure && !saved.contains(p.id)) continue;
            if (!query.isEmpty()) {
                String hay = (p.title + " " + p.source + " " + (p.qualification == null ? "" : p.qualification)
                        + " " + (p.selection == null ? "" : p.selection)).toLowerCase(Locale.ROOT);
                if (!hay.contains(query)) continue;
            }
            if (savedTab && !saved.contains(p.id)) continue;
            if (filter.equals("permanent") && p.contractual()) continue;
            if (filter.equals("contractual") && !p.contractual()) continue;
            shown.add(p);
        }
        if (savedTab) {   // soonest last date first; unknown dates at the end
            shown.sort((a, b) -> {
                LocalDate da = parse(store.effectiveDate(a));
                LocalDate db = parse(store.effectiveDate(b));
                if (da == null && db == null) return 0;
                if (da == null) return 1;
                if (db == null) return -1;
                return da.compareTo(db);
            });
        }
        adapter.items = shown;
        adapter.notifyDataSetChanged();

        toggleStyle(tabAll, !savedTab);
        toggleStyle(tabSaved, savedTab);
        toggleStyle(fAll, filter.equals("all"));
        toggleStyle(fPerm, filter.equals("permanent"));
        toggleStyle(fCon, filter.equals("contractual"));
        unsureBtn.setText(showUnsure ? "Unsure: shown (" + unsure + ")" : "Unsure: hidden (" + unsure + ")");
        toggleStyle(unsureBtn, showUnsure);

        if (!updating) {
            String phone = store.phoneStatus();
            status.setText("Updated: " + updatedText() + "  ·  " + shown.size() + " post"
                    + (shown.size() == 1 ? "" : "s") + (phone == null ? "" : "\n" + phone));
        }
        if (savedTab) {
            empty.setText("No saved posts yet.\nTap ☆ Save on a post to get last-date reminders.");
        } else if (all.isEmpty()) {
            empty.setText("No posts yet.\nThe list is checked twice a day. Tap Refresh later.");
        } else {
            empty.setText(query.isEmpty() ? "No posts match this filter." : "No posts match \"" + query + "\".");
        }
    }

    // ---------------- sources menu ----------------

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        MenuItem item = menu.add(0, 1, 0, "Sources");
        item.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == 1) {
            showSources();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void showSources() {
        JSONArray arr = store.cache() == null ? null : Post.allSourcesOf(store.cache());
        if (arr == null || arr.length() == 0) {
            Toast.makeText(this, "Source list not downloaded yet. Tap Refresh first.", Toast.LENGTH_LONG).show();
            return;
        }
        final String[] names = new String[arr.length()];
        final String[] urls = new String[arr.length()];
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) { names[i] = "?"; urls[i] = ""; continue; }
            String where = o.optString("where", "server");
            String mark;
            if ("phone".equals(where)) mark = "📱 checked by your phone";
            else if (o.isNull("ok")) mark = "";
            else mark = o.optBoolean("ok") ? "✅ working" : "⚠️ not reached last time";
            names[i] = o.optString("name") + (mark.isEmpty() ? "" : "\n      " + mark);
            urls[i] = o.optString("url");
        }
        new AlertDialog.Builder(this)
                .setTitle("Sources (tap to open the website)")
                .setItems(names, (d, which) -> {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(urls[which])));
                    } catch (Exception e) {
                        Toast.makeText(this, "Couldn't open this link", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Close", null)
                .show();
    }

    // ---------------- actions ----------------

    private void askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    private void open(Post p) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(p.url)));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "No app found to open this link", Toast.LENGTH_SHORT).show();
        }
    }

    private void toggleSave(Post p) {
        boolean now = store.toggleSaved(p.id);
        Toast.makeText(this, now ? "Saved. You'll get last-date reminders." : "Removed from Saved",
                Toast.LENGTH_SHORT).show();
        if (now) Notifier.reminders(this, all, store);
        render();
    }

    private void pickDate(Post p) {
        LocalDate start = parse(store.effectiveDate(p));
        if (start == null) start = LocalDate.now();
        new DatePickerDialog(this, (view, y, m, d) -> {
            store.setCustomDate(p.id, LocalDate.of(y, m + 1, d).toString());
            Notifier.reminders(this, all, store);
            render();
        }, start.getYear(), start.getMonthValue() - 1, start.getDayOfMonth()).show();
    }

    // ---------------- list rows ----------------

    private TextView pill(String text, int color) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(Color.WHITE);
        t.setTextSize(12);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(dp(8), dp(2), dp(8), dp(2));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(10));
        g.setColor(color);
        t.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMargins(0, 0, dp(6), 0);
        t.setLayoutParams(lp);
        return t;
    }

    private TextView line(String text, int color, int size) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(color);
        t.setTextSize(size);
        t.setPadding(0, dp(3), 0, 0);
        return t;
    }

    private Button small(String text, View.OnClickListener l) {
        Button b = button(text, l);
        b.setTextSize(13);
        toggleStyle(b, false);
        return b;
    }

    private class PostAdapter extends BaseAdapter {
        List<Post> items = new ArrayList<>();

        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override
        public View getView(int i, View convert, ViewGroup parent) {
            Post p = items.get(i);
            LinearLayout card = new LinearLayout(MainActivity.this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(14), dp(12), dp(14), dp(8));
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(12));
            bg.setColor(Color.WHITE);
            bg.setStroke(dp(1), 0xFFDDE3EA);
            card.setBackground(bg);

            // Tags
            LinearLayout tags = new LinearLayout(MainActivity.this);
            tags.setOrientation(LinearLayout.HORIZONTAL);
            tags.addView(p.contractual() ? pill("Contractual", ORANGE) : pill("Permanent", GREEN));
            LocalDate seen = parse(p.firstSeen);
            if ("yes".equals(p.english)) tags.addView(pill("English ✓", BLUE));
            else if (!p.englishKnown()) tags.addView(pill("Subject unsure", GREY));
            if (seen != null && ChronoUnit.DAYS.between(seen, LocalDate.now()) <= 2) {
                tags.addView(pill("NEW", RED));
            }
            card.addView(tags);

            TextView title = line(p.title, Color.BLACK, 16);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            title.setPadding(0, dp(6), 0, 0);
            card.addView(title);

            String seenText = seen == null ? "" : "  ·  found " + seen.format(SHOW_DATE);
            card.addView(line(p.source + seenText, GREY, 13));

            if (p.unconfirmed && p.fromPhone) {
                card.addView(line("Subject not shown in the title. Open the notice to check for English.", GREY, 13));
            } else if (p.unconfirmed) {
                card.addView(line("Couldn't read this notice. It may include English, please check.", GREY, 13));
            } else if (p.multi) {
                card.addView(line("Multiple subjects – English included", GREY, 13));
            }

            TextView qual = line("🎓 Qualification: " + (p.qualification != null ? p.qualification
                    : "not read – usually Master's (55%) + NET/SET, or PhD (UGC rules)"), 0xFF37474F, 13);
            card.addView(qual);
            card.addView(line("📝 Selection: " + (p.selection != null ? p.selection
                    : "not stated – check the notice"), 0xFF37474F, 13));

            // Last date
            String custom = store.customDate(p.id);
            LocalDate last = parse(store.effectiveDate(p));
            String lastText;
            int lastColor = Color.BLACK;
            if (last == null) {
                lastText = "Last date: check notice";
                lastColor = GREY;
            } else {
                long left = ChronoUnit.DAYS.between(LocalDate.now(), last);
                String extra;
                if (left < 0) { extra = " (closed)"; lastColor = GREY; }
                else if (left == 0) { extra = " (today!)"; lastColor = RED; }
                else { extra = " (" + left + " day" + (left == 1 ? "" : "s") + " left)";
                       if (left <= 7) lastColor = RED; }
                lastText = "Last date: " + last.format(SHOW_DATE) + extra
                        + (custom != null ? "  · set by you" : "");
            }
            TextView lastView = line(lastText, lastColor, 14);
            lastView.setPadding(0, dp(6), 0, dp(2));
            card.addView(lastView);

            // Buttons
            LinearLayout actions = new LinearLayout(MainActivity.this);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            boolean isSaved = store.isSaved(p.id);
            actions.addView(small(isSaved ? "★ Saved" : "☆ Save", v -> toggleSave(p)));
            actions.addView(small("Open notice", v -> open(p)));
            actions.addView(small("Set last date", v -> pickDate(p)));
            card.addView(actions);

            // Spacing between cards
            LinearLayout wrap = new LinearLayout(MainActivity.this);
            wrap.setPadding(0, dp(5), 0, dp(5));
            wrap.addView(card, new LinearLayout.LayoutParams(-1, -2));
            return wrap;
        }
    }
}
