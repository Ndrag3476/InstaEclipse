package ps.reso.instaeclipse.ui.analyzer;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.format.DateUtils;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.NumberFormat;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.analyzer.AnalyzerLogic;
import ps.reso.instaeclipse.analyzer.AnalyzerSettings;
import ps.reso.instaeclipse.analyzer.AnalyzerStore;
import ps.reso.instaeclipse.ui.glass.Appearance;
import ps.reso.instaeclipse.ui.kit.Avatar;
import ps.reso.instaeclipse.ui.kit.Row;
import ps.reso.instaeclipse.ui.kit.StatTiles;
import ps.reso.instaeclipse.ui.kit.RowGroup;
import ps.reso.instaeclipse.ui.kit.ScreenHeader;
import ps.reso.instaeclipse.ui.kit.SubScreenActivity;
import ps.reso.instaeclipse.ui.kit.Ui;
import ps.reso.instaeclipse.utils.core.CommonUtils;

/**
 * Analyzer: the user's own followers and following over time, from what Instagram showed on this
 * phone (AnalyzerStore). Counts, new and lost followers, own follows, who doesn't follow back,
 * profile changes, two small charts, recent changes and a CSV export.
 */
public final class AnalyzerActivity extends SubScreenActivity {

    public static final String EXTRA_ACCOUNT = "account";
    /** From Instagram's profile menu: open this person's page once the Analyzer is loaded (and unlocked). */
    public static final String EXTRA_PERSON = "person", EXTRA_PERSON_NAME = "person_name";
    private String person, personName;
    static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    private String account;
    private int days = 7;
    private Snapshot snap;
    private ActivityResultLauncher<String> export;
    /** A file picked before the screen was loaded again (the phone was turned in the picker). */
    private Uri pendingCsv;

    /** Everything the screen shows, read at once off the main thread. */
    static final class Snapshot {
        Map<String, String[]> accounts;
        AnalyzerLogic.ListState followers, following;
        List<AnalyzerLogic.Event> events;
        List<long[]> counts;
        java.util.Set<String> keep;
        java.util.Map<String, String> pictures;
        long lastFull;
        int quickToday;
    }

    @Override
    protected void onCreate(@Nullable Bundle state) {
        export = registerForActivityResult(new ActivityResultContracts.CreateDocument("text/csv"), this::writeCsv);
        unlock = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), r -> {
            asking = false;
            if (r.getResultCode() == RESULT_OK) { AnalyzerLock.unlocked(); load(); }
            else finish();
        });
        String from = getIntent().getStringExtra(EXTRA_ACCOUNT);
        if (from != null && from.matches("\\d{1,32}")) account = from;
        String who = getIntent().getStringExtra(EXTRA_PERSON);
        String whoName = getIntent().getStringExtra(EXTRA_PERSON_NAME);
        if (whoName != null && !whoName.matches("[A-Za-z0-9._]{1,64}")) whoName = null;
        // The id can be missing when Instagram's profile model hid it: the name is enough to find them.
        if (state == null && (who != null && who.matches("\\d{1,32}") || who == null && whoName != null)) {
            person = who != null ? who : "";
            personName = whoName;
        }
        if (state != null) {
            account = state.getString(EXTRA_ACCOUNT, account);
            days = state.getInt("days", 7);
        }
        super.onCreate(state);
    }

    private ActivityResultLauncher<Intent> unlock;
    private boolean asking;

    @Override
    protected void onResume() {
        super.onResume();
        AnalyzerReminder.schedule(this);
        if (AnalyzerLock.needed(this)) {
            snap = null;
            rebuild();
            if (!asking) {
                Intent ask = AnalyzerLock.ask(this);
                if (ask == null) { AnalyzerLock.unlocked(); load(); return; }
                asking = true;
                unlock.launch(ask);
            }
            return;
        }
        AnalyzerLock.seen();
        load();
    }

    @Override
    protected void onPause() {
        AnalyzerLock.seen();
        super.onPause();
    }

    @Override
    protected void headerActions(@NonNull LinearLayout line) {
        line.addView(ScreenHeader.iconButton(this, R.drawable.m3_log, R.string.an_set_log, () -> openList(AnalyzerListActivity.LOG)),
                new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
        line.addView(ScreenHeader.iconButton(this, R.drawable.m3_sliders, R.string.an_settings, () ->
                        startActivity(new Intent(this, AnalyzerSettingsActivity.class).putExtra(EXTRA_ACCOUNT, account))),
                new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        out.putString(EXTRA_ACCOUNT, account);
        out.putInt("days", days);
    }

    @NonNull @Override protected CharSequence title() { return getString(R.string.an_title); }

    private void load() {
        IO.execute(() -> {
            AnalyzerStore store = AnalyzerStore.get(this);
            Snapshot s = new Snapshot();
            s.accounts = store.accounts();
            String a = account;
            if (a == null || !s.accounts.containsKey(a)) a = s.accounts.isEmpty() ? null : s.accounts.keySet().iterator().next();
            if (a != null) {
                s.followers = store.state(a, AnalyzerLogic.FOLLOWERS);
                s.following = store.state(a, AnalyzerLogic.FOLLOWING);
                s.events = store.events(a);
                s.pictures = new java.util.HashMap<>();
                try { s.pictures.putAll(ps.reso.instaeclipse.mediacenter.MediaIndexDb.get(this).pictures()); } catch (Throwable ignored) { }
                s.pictures.putAll(store.picturesByName());
                s.counts = store.counts(a);
                s.keep = store.keep(a).keySet();
                s.lastFull = store.lastFullUpdate(a);
                s.quickToday = store.quickChecks(a, startOfToday());
            }
            String chosen = a;
            // A person opened from Instagram before the Analyzer has any lists: their page still opens, just empty.
            String forPerson = chosen != null ? chosen : account != null ? account : "0";
            main.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                account = chosen;
                snap = s;
                rebuild();
                Uri csv = pendingCsv;
                pendingCsv = null;
                writeCsv(csv);
                if (person != null) {
                    startActivity(new Intent(this, AnalyzerListActivity.class).putExtra(EXTRA_ACCOUNT, forPerson)
                            .putExtra(AnalyzerListActivity.EXTRA_KIND, AnalyzerListActivity.PERSON)
                            .putExtra(EXTRA_PERSON, person.isEmpty() ? null : person).putExtra(EXTRA_PERSON_NAME, personName));
                }
                person = null;
            });
        });
    }

    @Override
    protected void build(@NonNull LinearLayout screen, @Nullable Bundle state) {
        if (snap == null) {
            if (AnalyzerSettings.on(this, AnalyzerSettings.PROTECT) && !asking) {
                RowGroup g = Ui.section(screen, null);
                g.addView(new Row(this).icon(R.drawable.m3_lock).title(R.string.an_locked)
                        .opens(() -> { asking = true; Intent i = AnalyzerLock.ask(this); if (i != null) unlock.launch(i); }), Ui.matchWrap());
            }
            return;
        }
        boolean on = CommonUtils.companionCache(this).getBoolean("ownAnalyzer", false);
        if (account == null) {
            RowGroup g = Ui.section(screen, null);
            g.addView(new Row(this).icon(R.drawable.ic_ui_chart_analyzer).title(R.string.an_no_data_title)
                    .support(on ? R.string.an_no_data : R.string.an_off), Ui.matchWrap());
            if (!on) turnOn(g);
            else g.addView(new Row(this).icon(R.drawable.ic_ui_sparkle).title(R.string.an_quick_check)
                    .support(R.string.an_update_how).opens(() -> update(null, OwnUpdateKinds.QUICK)), Ui.matchWrap());
            Ui.note(g, getString(R.string.an_note));
            return;
        }
        if (!on) {
            RowGroup g = Ui.section(screen, null);
            g.addView(new Row(this).icon(R.drawable.ic_ui_info).title(R.string.an_off), Ui.matchWrap());
            turnOn(g);
        }
        if (snap.accounts.size() > 1) screen.addView(accountChips(), Ui.matchWrap());

        NumberFormat nf = NumberFormat.getIntegerInstance();
        String[] who = snap.accounts.get(account);
        String username = who != null ? who[0] : null;
        String name = username != null ? "@" + username : getString(R.string.an_account, account);
        String pic = who != null && who[1] != null ? who[1] : pictureOf(snap.pictures, username); // else as another account's lists saw it
        screen.addView(header(name, username, pic, nf), Ui.matchWrap());

        // update: the full one (both lists to the end) and the quick check
        long now = System.currentTimeMillis();
        boolean fullOn = CommonUtils.companionCache(this).getBoolean("ownAnalyzerFullUpdate", false);
        boolean rerun = CommonUtils.companionCache(this).getBoolean("ownAnalyzerRerun", false);
        boolean fullReady = AnalyzerSettings.fullAvailable(snap.lastFull, now, rerun);
        LinearLayout buttons = new LinearLayout(this);
        buttons.setPadding(0, Ui.dp(this, 12), 0, 0);
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        View full = Ui.button(this, getString(R.string.an_update), true, () -> update(account, OwnUpdateKinds.FULL));
        full.setEnabled(on && (!fullOn || fullReady));
        buttons.addView(full, half);
        if (AnalyzerSettings.on(this, AnalyzerSettings.QUICK)) {
            LinearLayout.LayoutParams half2 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            half2.setMarginStart(Ui.dp(this, 8));
            View quick = Ui.button(this, getString(R.string.an_quick_check), false, () -> update(account, OwnUpdateKinds.QUICK));
            quick.setEnabled(on && snap.quickToday < AnalyzerSettings.QUICK_PER_DAY);
            buttons.addView(quick, half2);
        }
        screen.addView(buttons, Ui.matchWrap());
        String status = snap.lastFull > 0 ? getString(R.string.an_update_status, ago(snap.lastFull)) : getString(R.string.an_update_status_never);
        if (snap.lastFull > 0 && !fullReady)
            status += " · " + getString(R.string.an_update_next, DateUtils.getRelativeTimeSpanString(snap.lastFull + (rerun ? AnalyzerSettings.RERUN_GAP_MS : AnalyzerSettings.FULL_EVERY_MS),
                    now, DateUtils.MINUTE_IN_MILLIS));
        TextView st = Ui.text(this, R.style.TextAppearance_IE_M3_Support, status + "\n" + getString(R.string.an_update_how));
        st.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        st.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        st.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 4));
        screen.addView(st, Ui.matchWrap());

        if (on && AnalyzerSettings.reminderDue(AnalyzerSettings.reminderDays(this), snap.lastFull, now) && fullReady) {
            RowGroup rem = Ui.section(screen, null);
            rem.addView(new Row(this).icon(R.drawable.ic_ui_refresh).title(R.string.an_reminder_title)
                    .support(snap.lastFull > 0 ? getString(R.string.an_reminder_old, ago(snap.lastFull)) : getString(R.string.an_reminder_never))
                    .opens(() -> update(account, OwnUpdateKinds.FULL)), Ui.matchWrap());
        }

        RowGroup chart = Ui.section(screen, getString(R.string.an_chart_title));
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0);
        int[] gained = AnalyzerLogic.perDay(snap.events, AnalyzerLogic.NEW_FOLLOWER, cal.getTimeInMillis(), 14);
        int[] lost = AnalyzerLogic.perDay(snap.events, AnalyzerLogic.LOST_FOLLOWER, cal.getTimeInMillis(), 14);
        AnalyzerChart bars = new AnalyzerChart(this);
        bars.bars(gained, lost);
        int g = 0, l = 0;
        for (int i = 0; i < 14; i++) { g += gained[i]; l += lost[i]; }
        bars.setContentDescription(getString(R.string.an_chart_title) + ": " + g + " " + getString(R.string.an_chart_new)
                + ", " + l + " " + getString(R.string.an_chart_lost));
        chart.addView(padded(bars), Ui.matchWrap());
        Ui.note(chart, legend());

        screen.addView(rangeChips(), Ui.matchWrap());
        List<AnalyzerLogic.Event> inRange = AnalyzerLogic.inRange(snap.events, AnalyzerLogic.rangeStart(now, days), now);
        StatTiles tiles = new StatTiles(this);
        tile(tiles, R.drawable.m3_user_add, R.string.an_new, R.string.an_sub_noticed, AnalyzerLogic.count(inRange, AnalyzerLogic.NEW_FOLLOWER), false, AnalyzerLogic.NEW_FOLLOWER, nf);
        tile(tiles, R.drawable.m3_user_remove, R.string.an_lost, R.string.an_sub_whole, AnalyzerLogic.count(inRange, AnalyzerLogic.LOST_FOLLOWER), true, AnalyzerLogic.LOST_FOLLOWER, nf);
        tile(tiles, R.drawable.m3_user_check, R.string.an_followed, R.string.an_sub_exact, AnalyzerLogic.count(inRange, AnalyzerLogic.YOU_FOLLOWED), false, AnalyzerLogic.YOU_FOLLOWED, nf);
        tile(tiles, R.drawable.m3_user_x, R.string.an_unfollowed, R.string.an_sub_exact, AnalyzerLogic.count(inRange, AnalyzerLogic.YOU_UNFOLLOWED), true, AnalyzerLogic.YOU_UNFOLLOWED, nf);
        tile(tiles, R.drawable.m3_user_out, R.string.an_not_back, R.string.an_sub_lists, AnalyzerLogic.notFollowingBack(snap.followers, snap.following, snap.keep).size(), true, AnalyzerListActivity.NOT_BACK, nf);
        tile(tiles, R.drawable.m3_user_in, R.string.an_you_not_back, R.string.an_sub_lists, AnalyzerLogic.youDontFollowBack(snap.followers, snap.following).size(), false, AnalyzerListActivity.YOU_NOT_BACK, nf);
        tile(tiles, R.drawable.m3_users, R.string.an_mutual, R.string.an_sub_lists, AnalyzerLogic.mutual(snap.followers, snap.following).size(), false, AnalyzerListActivity.MUTUAL, nf);
        tile(tiles, R.drawable.ic_ui_edit, R.string.an_changes, R.string.an_sub_changes, AnalyzerLogic.count(inRange, AnalyzerLogic.PROFILE_CHANGE), false, AnalyzerLogic.PROFILE_CHANGE, nf);
        LinearLayout.LayoutParams tlp = Ui.matchWrap();
        tlp.topMargin = Ui.dp(this, 12);
        screen.addView(tiles, tlp);
        RowGroup rel = Ui.section(screen, null);
        Ui.note(rel, getString(R.string.an_last_whole, whenText(snap.followers.lastFull), whenText(snap.following.lastFull)));

        if (snap.counts.size() > 1) {
            RowGroup line = Ui.section(screen, getString(R.string.an_chart_counts));
            long from = AnalyzerLogic.rangeStart(now, days);
            int n = 0;
            for (long[] c : snap.counts) if (c[0] >= from) n++;
            if (n < 2) n = Math.min(2, snap.counts.size());
            long[] t = new long[n], v = new long[n];
            for (int i = 0; i < n; i++) {
                long[] c = snap.counts.get(snap.counts.size() - n + i);
                t[i] = c[0]; v[i] = c[1];
            }
            AnalyzerChart lc = new AnalyzerChart(this);
            lc.line(t, v);
            lc.setContentDescription(getString(R.string.an_chart_counts) + ": " + v[0] + " → " + v[n - 1]);
            line.addView(padded(lc), Ui.matchWrap());
        }

        RowGroup recent = Ui.section(screen, getString(R.string.an_latest));
        if (snap.events.isEmpty()) Ui.note(recent, getString(R.string.an_no_changes));
        for (int i = 0; i < Math.min(5, snap.events.size()); i++) recent.addView(eventRow(this, snap.events.get(i), snap.pictures), Ui.matchWrap());
        if (snap.events.size() > 5)
            recent.addView(new Row(this).title(R.string.an_see_all).opens(() -> openList(AnalyzerListActivity.ALL_EVENTS)), Ui.matchWrap());

        RowGroup tools = Ui.section(screen, null);
        tools.addView(new Row(this).icon(R.drawable.ic_ui_download).title(R.string.an_export).opens(() ->
                export.launch("instaeclipse-analyzer-" + (username != null ? username : account) + "-"
                        + new SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(new Date()) + ".csv")), Ui.matchWrap());
        Ui.note(tools, getString(R.string.an_note));
    }

    private void turnOn(RowGroup g) {
        g.addView(new Row(this).icon(R.drawable.m3_check).title(R.string.an_turn_on).opens(() -> {
            ps.reso.instaeclipse.utils.core.CompanionPrefs.setFeature(this, "ownAnalyzer", true);
            load();
        }), Ui.matchWrap());
    }

    /** Kinds of update the Analyzer asks Instagram for (OwnUpdate's names). */
    static final class OwnUpdateKinds {
        static final String FULL = ps.reso.instaeclipse.mods.misc.OwnUpdate.FULL, QUICK = ps.reso.instaeclipse.mods.misc.OwnUpdate.QUICK;
    }

    static long startOfToday() {
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0);
        return cal.getTimeInMillis();
    }

    /** Update: a full update needs its switch (with the warning first); a quick check runs as is. */
    private void update(String account, String kind) {
        if (OwnUpdateKinds.FULL.equals(kind) && !CommonUtils.companionCache(this).getBoolean("ownAnalyzerFullUpdate", false)) {
            AnalyzerSettingsActivity.askFullUpdate(this, () -> AnalyzerUpdate.ask(this, account, kind));
            return;
        }
        if (!AnalyzerUpdate.ask(this, account, kind)) Ui.toast(this, R.string.an_up_cant_open);
    }

    private View padded(View v) {
        LinearLayout box = new LinearLayout(this);
        box.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 4));
        box.addView(v, Ui.matchWrap());
        return box;
    }

    private String whenText(long t) {
        return t > 0 ? ago(t) : getString(R.string.an_never);
    }

    /** "Just now" for the first minute, where the platform would say "0 minutes ago". */
    private String ago(long t) {
        long now = System.currentTimeMillis();
        if (now - t >= 0 && now - t < DateUtils.MINUTE_IN_MILLIS) return getString(R.string.an_just_now);
        return DateUtils.getRelativeTimeSpanString(t, now, DateUtils.MINUTE_IN_MILLIS).toString();
    }

    /** The chart key, each arrow in the colour of its bars. */
    private CharSequence legend() {
        String gained = "\u25B2 " + getString(R.string.an_chart_new), lost = "\u25BC " + getString(R.string.an_chart_lost);
        SpannableString out = new SpannableString(gained + " \u00B7 " + lost);
        out.setSpan(new ForegroundColorSpan(Appearance.color(this, androidx.appcompat.R.attr.colorPrimary)),
                0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        int at = gained.length() + 3;
        out.setSpan(new ForegroundColorSpan(Appearance.color(this, androidx.appcompat.R.attr.colorError)),
                at, at + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return out;
    }

    private void tile(StatTiles t, int icon, int title, int sub, int count, boolean warn, String kind, NumberFormat nf) {
        t.add(icon, getString(title), getString(sub), nf.format(count), warn, () -> openList(kind));
    }

    /** The account: its round picture, its name, and its two counts large. */
    private View header(String name, String username, String pic, NumberFormat nf) {
        LinearLayout box = new LinearLayout(this);
        box.setGravity(android.view.Gravity.CENTER_VERTICAL);
        int p = Ui.dp(this, 16);
        box.setPadding(p, p, p, p);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(Ui.rowColor(this));
        bg.setCornerRadius(Ui.dp(this, 24));
        box.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Ui.ripple(this)), bg, null));
        int size = Ui.dp(this, 68);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(size, size);
        alp.setMarginEnd(Ui.dp(this, 16));
        box.addView(Avatar.view(this, username != null ? username : name, pic), alp);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView title = Ui.text(this, com.google.android.material.R.style.TextAppearance_Material3_TitleLarge, name);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(title, Ui.matchWrap());
        if (!snap.counts.isEmpty()) {
            long[] last = snap.counts.get(snap.counts.size() - 1);
            LinearLayout nums = new LinearLayout(this);
            nums.addView(count(nf.format(last[1]), getString(R.string.an_head_followers)));
            View c2 = count(nf.format(last[2]), getString(R.string.an_head_following));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMarginStart(Ui.dp(this, 20));
            nums.addView(c2, lp);
            LinearLayout.LayoutParams nlp = Ui.matchWrap();
            nlp.topMargin = Ui.dp(this, 4);
            texts.addView(nums, nlp);
            texts.addView(Ui.text(this, R.style.TextAppearance_IE_M3_Support, getString(R.string.an_counts_from, ago(last[0]))), Ui.matchWrap());
        } else texts.addView(Ui.text(this, R.style.TextAppearance_IE_M3_Support, getString(R.string.an_no_data)), Ui.matchWrap());
        box.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (username != null) box.setOnClickListener(v -> openProfile(this, username));
        return box;
    }

    /** A large number with its label under it. */
    private View count(String number, String label) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.addView(Ui.text(this, com.google.android.material.R.style.TextAppearance_Material3_TitleLarge, number));
        c.addView(Ui.text(this, R.style.TextAppearance_IE_M3_Support, label));
        return c;
    }

    private void openList(String kind) {
        startActivity(new Intent(this, AnalyzerListActivity.class)
                .putExtra(EXTRA_ACCOUNT, account).putExtra(AnalyzerListActivity.EXTRA_KIND, kind)
                .putExtra(AnalyzerListActivity.EXTRA_DAYS, days));
    }

    private View rangeChips() {
        ChipGroup group = new ChipGroup(this);
        group.setSingleSelection(true);
        group.setSelectionRequired(true);
        int[] labels = {R.string.an_range_7, R.string.an_range_30, R.string.an_range_all};
        int[] values = {7, 30, 0};
        for (int i = 0; i < labels.length; i++) {
            Chip c = new Chip(this, null, com.google.android.material.R.attr.chipStyle);
            c.setText(labels[i]);
            c.setCheckable(true);
            c.setCheckedIconVisible(false);
            c.setId(View.generateViewId());
            int d = values[i];
            c.setChecked(d == days);
            c.setOnCheckedChangeListener((b, checked) -> { if (checked && days != d) { days = d; group.post(this::rebuild); } });
            group.addView(c);
        }
        LinearLayout box = new LinearLayout(this);
        box.setPadding(0, Ui.dp(this, 8), 0, 0);
        box.addView(group);
        return box;
    }

    private View accountChips() {
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        ChipGroup group = new ChipGroup(this);
        group.setSingleSelection(true);
        group.setSelectionRequired(true);
        group.setSingleLine(true);
        for (Map.Entry<String, String[]> e : snap.accounts.entrySet()) {
            Chip c = new Chip(this, null, com.google.android.material.R.attr.chipStyle);
            c.setText(e.getValue()[0] != null ? "@" + e.getValue()[0] : getString(R.string.an_account, e.getKey()));
            c.setCheckable(true);
            c.setCheckedIconVisible(false);
            c.setId(View.generateViewId());
            c.setChecked(e.getKey().equals(account));
            String id = e.getKey();
            c.setOnCheckedChangeListener((b, checked) -> { if (checked && !id.equals(account)) { account = id; load(); } });
            group.addView(c);
        }
        scroll.addView(group);
        return scroll;
    }

    /** {@code username}'s picture link from {@code pictures} (user name in lower case -> link), or null. */
    static String pictureOf(Map<String, String> pictures, String username) {
        return pictures == null || username == null ? null : pictures.get(username.toLowerCase(java.util.Locale.ROOT));
    }

    static Row eventRow(Context ctx, AnalyzerLogic.Event e, Map<String, String> pictures) {
        String user = e.username != null ? e.username : e.id;
        String text;
        switch (e.type) {
            case AnalyzerLogic.NEW_FOLLOWER: text = ctx.getString(R.string.an_ev_new, user); break;
            case AnalyzerLogic.LOST_FOLLOWER: text = ctx.getString(R.string.an_ev_lost, user); break;
            case AnalyzerLogic.YOU_FOLLOWED: text = ctx.getString(R.string.an_ev_followed, user); break;
            case AnalyzerLogic.YOU_UNFOLLOWED: text = ctx.getString(R.string.an_ev_unfollowed, user); break;
            default: text = ctx.getString(R.string.an_ev_change, user, e.detail != null ? e.detail : ""); break;
        }
        String when = DateUtils.formatDateTime(ctx, e.ts, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_TIME | DateUtils.FORMAT_ABBREV_ALL);
        Row r = new Row(ctx).person(user, pictureOf(pictures, e.username)).title(text)
                .support(when + " · " + ctx.getString(e.exact ? R.string.an_exact : R.string.an_noticed)
                        + (AnalyzerLogic.unconfirmed(e) ? " · " + ctx.getString(R.string.an_unconfirmed) : ""));
        if (e.username != null) r.tap(() -> openProfile(ctx, e.username));
        return r;
    }

    static void openProfile(Context ctx, String username) {
        if (!username.matches("[A-Za-z0-9._]{1,64}")) return;
        Intent view = new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.instagram.com/" + username + "/"));
        for (String pkg : CommonUtils.SUPPORTED_PACKAGES) {
            try {
                ctx.getPackageManager().getPackageInfo(pkg, 0);
                ctx.startActivity(new Intent(view).setPackage(pkg));
                return;
            } catch (Throwable ignored) { }
        }
        Ui.start(ctx, view);
    }

    private void writeCsv(@Nullable Uri uri) {
        if (uri == null) return;
        if (snap == null) { pendingCsv = uri; return; }
        if (snap.events == null) return;
        long now = System.currentTimeMillis();
        List<AnalyzerLogic.Event> rows = AnalyzerLogic.inRange(snap.events, AnalyzerLogic.rangeStart(now, days), now);
        Context app = getApplicationContext();
        IO.execute(() -> {
            boolean ok;
            try (OutputStream out = app.getContentResolver().openOutputStream(uri, "wt")) {
                out.write(("\uFEFF" + AnalyzerLogic.eventsCsv(rows)).getBytes(StandardCharsets.UTF_8)); // BOM: spreadsheets read UTF-8 names right
                ok = true;
            } catch (Throwable t) {
                ok = false;
            }
            boolean done = ok;
            main.post(() -> {
                if (done) ps.reso.instaeclipse.utils.toast.IeToast.makeText(app, getString(R.string.an_export_done,
                        uri.getLastPathSegment()), android.widget.Toast.LENGTH_SHORT).show();
                else Ui.toast(app, R.string.an_export_failed);
            });
        });
    }
}
