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
import ps.reso.instaeclipse.analyzer.AnalyzerStore;
import ps.reso.instaeclipse.ui.glass.Appearance;
import ps.reso.instaeclipse.ui.glass.GlassDialogs;
import ps.reso.instaeclipse.ui.kit.Row;
import ps.reso.instaeclipse.ui.kit.RowGroup;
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
    static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    private String account;
    private int days = 7;
    private Snapshot snap;
    private ActivityResultLauncher<String> export;

    /** Everything the screen shows, read at once off the main thread. */
    static final class Snapshot {
        Map<String, String[]> accounts;
        AnalyzerLogic.ListState followers, following;
        List<AnalyzerLogic.Event> events;
        List<long[]> counts;
    }

    @Override
    protected void onCreate(@Nullable Bundle state) {
        export = registerForActivityResult(new ActivityResultContracts.CreateDocument("text/csv"), this::writeCsv);
        String from = getIntent().getStringExtra(EXTRA_ACCOUNT);
        if (from != null && from.matches("\\d{1,32}")) account = from;
        if (state != null) {
            account = state.getString(EXTRA_ACCOUNT, account);
            days = state.getInt("days", 7);
        }
        super.onCreate(state);
    }

    @Override
    protected void onResume() {
        super.onResume();
        load();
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
                s.counts = store.counts(a);
            }
            String chosen = a;
            main.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                account = chosen;
                snap = s;
                rebuild();
            });
        });
    }

    @Override
    protected void build(@NonNull LinearLayout screen, @Nullable Bundle state) {
        if (snap == null) return;
        boolean on = CommonUtils.companionCache(this).getBoolean("ownAnalyzer", false);
        if (account == null) {
            RowGroup g = Ui.section(screen, null);
            g.addView(new Row(this).icon(R.drawable.ic_ui_chart_analyzer).title(R.string.an_no_data_title)
                    .support(on ? R.string.an_no_data : R.string.an_off), Ui.matchWrap());
            Ui.note(g, getString(R.string.an_note));
            return;
        }
        if (!on) {
            RowGroup g = Ui.section(screen, null);
            g.addView(new Row(this).icon(R.drawable.ic_ui_info).title(R.string.an_off), Ui.matchWrap());
        }
        if (snap.accounts.size() > 1) screen.addView(accountChips(), Ui.matchWrap());

        NumberFormat nf = NumberFormat.getIntegerInstance();
        String[] who = snap.accounts.get(account);
        String name = who != null && who[0] != null ? "@" + who[0] : getString(R.string.an_account, account);
        RowGroup head = Ui.section(screen, null);
        Row top = new Row(this).icon(R.drawable.m3_user).title(name);
        if (!snap.counts.isEmpty()) {
            long[] last = snap.counts.get(snap.counts.size() - 1);
            top.support(getString(R.string.an_counts, nf.format(last[1]), nf.format(last[2])) + "\n"
                    + getString(R.string.an_counts_from, ago(last[0])));
        } else top.support(R.string.an_no_data);
        head.addView(top, Ui.matchWrap());

        screen.addView(rangeChips(), Ui.matchWrap());

        long now = System.currentTimeMillis();
        List<AnalyzerLogic.Event> inRange = AnalyzerLogic.inRange(snap.events, AnalyzerLogic.rangeStart(now, days), now);
        RowGroup changes = Ui.section(screen, null);
        stat(changes, R.string.an_new, R.string.an_sub_noticed, AnalyzerLogic.count(inRange, AnalyzerLogic.NEW_FOLLOWER), AnalyzerLogic.NEW_FOLLOWER, nf);
        stat(changes, R.string.an_lost, R.string.an_sub_whole, AnalyzerLogic.count(inRange, AnalyzerLogic.LOST_FOLLOWER), AnalyzerLogic.LOST_FOLLOWER, nf);
        stat(changes, R.string.an_followed, R.string.an_sub_exact, AnalyzerLogic.count(inRange, AnalyzerLogic.YOU_FOLLOWED), AnalyzerLogic.YOU_FOLLOWED, nf);
        stat(changes, R.string.an_unfollowed, R.string.an_sub_exact, AnalyzerLogic.count(inRange, AnalyzerLogic.YOU_UNFOLLOWED), AnalyzerLogic.YOU_UNFOLLOWED, nf);
        stat(changes, R.string.an_changes, R.string.an_sub_changes, AnalyzerLogic.count(inRange, AnalyzerLogic.PROFILE_CHANGE), AnalyzerLogic.PROFILE_CHANGE, nf);

        RowGroup rel = Ui.section(screen, null);
        stat(rel, R.string.an_not_back, R.string.an_sub_lists, AnalyzerLogic.notFollowingBack(snap.followers, snap.following).size(), AnalyzerListActivity.NOT_BACK, nf);
        stat(rel, R.string.an_you_not_back, R.string.an_sub_lists, AnalyzerLogic.youDontFollowBack(snap.followers, snap.following).size(), AnalyzerListActivity.YOU_NOT_BACK, nf);
        stat(rel, R.string.an_mutual, R.string.an_sub_lists, AnalyzerLogic.mutual(snap.followers, snap.following).size(), AnalyzerListActivity.MUTUAL, nf);
        Ui.note(rel, getString(R.string.an_last_whole, whenText(snap.followers.lastFull), whenText(snap.following.lastFull)));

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

        RowGroup recent = Ui.section(screen, getString(R.string.an_recent));
        if (snap.events.isEmpty()) Ui.note(recent, getString(R.string.an_no_changes));
        for (int i = 0; i < Math.min(8, snap.events.size()); i++) recent.addView(eventRow(this, snap.events.get(i)), Ui.matchWrap());
        if (snap.events.size() > 8)
            recent.addView(new Row(this).title(R.string.an_see_all).opens(() -> openList(AnalyzerListActivity.ALL_EVENTS)), Ui.matchWrap());

        RowGroup tools = Ui.section(screen, null);
        tools.addView(new Row(this).icon(R.drawable.ic_ui_download).title(R.string.an_export).opens(() ->
                export.launch("instaeclipse-analyzer-" + (who != null && who[0] != null ? who[0] : account) + "-"
                        + new SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(new Date()) + ".csv")), Ui.matchWrap());
        tools.addView(new Row(this).icon(R.drawable.ic_ui_delete).title(R.string.an_forget).opens(this::askForget), Ui.matchWrap());
        Ui.note(tools, getString(R.string.an_note));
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

    private void stat(RowGroup g, int title, int sub, int count, String kind, NumberFormat nf) {
        g.addView(new Row(this).title(title).support(sub).end(nf.format(count)).opens(() -> openList(kind)), Ui.matchWrap());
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

    static Row eventRow(Context ctx, AnalyzerLogic.Event e) {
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
        int icon = AnalyzerLogic.LOST_FOLLOWER.equals(e.type) || AnalyzerLogic.YOU_UNFOLLOWED.equals(e.type) ? R.drawable.m3_close
                : AnalyzerLogic.PROFILE_CHANGE.equals(e.type) ? R.drawable.ic_ui_edit : R.drawable.m3_check;
        Row r = new Row(ctx).icon(icon).title(text)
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

    private void askForget() {
        String[] who = snap.accounts.get(account);
        String name = who != null && who[0] != null ? who[0] : account;
        String target = account;
        GlassDialogs.builder(this)
                .setTitle(R.string.an_forget)
                .setMessage(getString(R.string.an_forget_text, name))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.mc_delete, (d, w) -> IO.execute(() -> {
                    AnalyzerStore.get(this).clear(target);
                    main.post(() -> { account = null; load(); });
                }))
                .show();
    }

    private void writeCsv(@Nullable Uri uri) {
        if (uri == null || snap == null || snap.events == null) return;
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
