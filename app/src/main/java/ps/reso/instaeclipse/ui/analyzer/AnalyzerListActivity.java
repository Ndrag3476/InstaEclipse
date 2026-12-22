package ps.reso.instaeclipse.ui.analyzer;

import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import android.widget.LinearLayout;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.analyzer.AnalyzerLogic;
import ps.reso.instaeclipse.analyzer.AnalyzerSettings;
import ps.reso.instaeclipse.analyzer.AnalyzerStore;
import ps.reso.instaeclipse.ui.kit.Row;
import ps.reso.instaeclipse.ui.kit.StatTiles;
import ps.reso.instaeclipse.ui.kit.RowGroup;
import ps.reso.instaeclipse.ui.kit.SubScreenActivity;
import ps.reso.instaeclipse.ui.kit.Ui;

/** One of the Analyzer's lists: changes of one kind in the chosen range, or people (who doesn't follow back...). */
public final class AnalyzerListActivity extends SubScreenActivity {

    static final String EXTRA_KIND = "kind", EXTRA_DAYS = "days";
    static final String NOT_BACK = "not_back", YOU_NOT_BACK = "you_not_back", MUTUAL = "mutual", ALL_EVENTS = "all",
            LOG = "log", KEEP = "keep", PERSON = "person";
    private static final int SHOW = 500;

    private final Handler main = new Handler(Looper.getMainLooper());
    private String account, kind;
    private int days;
    private List<AnalyzerLogic.Event> events;
    private List<AnalyzerLogic.Person> people;
    private List<AnalyzerStore.LogEntry> log;
    private long lastFull;
    private int quickToday;
    private java.util.Map<String, String> keep;
    private java.util.Map<String, String> pictures;
    /** PERSON: who, and what your lists know about them (null = the list was never read). */
    private volatile String personId, personName;
    private Boolean followsYou, youFollow;
    private ActivityResultLauncher<String> export;
    /** A file picked before the list was loaded again (the phone was turned in the picker). */
    private Uri pendingCsv;

    @Override
    protected void onCreate(@Nullable Bundle state) {
        account = getIntent().getStringExtra(AnalyzerActivity.EXTRA_ACCOUNT);
        kind = getIntent().getStringExtra(EXTRA_KIND);
        days = getIntent().getIntExtra(EXTRA_DAYS, 7);
        if (PERSON.equals(kind)) {
            personId = getIntent().getStringExtra(AnalyzerActivity.EXTRA_PERSON);
            personName = getIntent().getStringExtra(AnalyzerActivity.EXTRA_PERSON_NAME);
            if (personId == null && personName == null) kind = null;
        }
        if (account == null || kind == null) { super.onCreate(state); finish(); return; }
        export = registerForActivityResult(new ActivityResultContracts.CreateDocument("text/csv"), this::writeCsv);
        super.onCreate(state);
        AnalyzerActivity.IO.execute(() -> {
            AnalyzerStore store = AnalyzerStore.get(this);
            List<AnalyzerLogic.Event> ev = null;
            List<AnalyzerLogic.Person> pp = null;
            java.util.Map<String, String> kp = store.keep(account);
            java.util.Map<String, String> pics = store.picturesByName();
            List<AnalyzerStore.LogEntry> lg = LOG.equals(kind) ? store.log(account) : null;
            long lf = LOG.equals(kind) ? store.lastFullUpdate(account) : 0;
            int qt = LOG.equals(kind) ? store.quickChecks(account, AnalyzerActivity.startOfToday()) : 0;
            Boolean[] rel = new Boolean[2];
            if (PERSON.equals(kind)) {
                AnalyzerLogic.ListState f = store.state(account, AnalyzerLogic.FOLLOWERS), g = store.state(account, AnalyzerLogic.FOLLOWING);
                if (personId == null) personId = idByName(personName, f, g, store.events(account));
                rel[0] = f.baselined ? personId != null && f.presentIds().contains(personId) : null;
                rel[1] = g.baselined ? personId != null && g.presentIds().contains(personId) : null;
                ev = new ArrayList<>();
                for (AnalyzerLogic.Event e : store.events(account))
                    if (personId != null && personId.equals(e.id) || e.id == null && personName != null && personName.equalsIgnoreCase(e.username)) ev.add(e);
            } else if (KEEP.equals(kind)) {
                pp = new ArrayList<>();
                for (java.util.Map.Entry<String, String> e : kp.entrySet()) pp.add(new AnalyzerLogic.Person(e.getKey(), e.getValue(), null, null));
            } else if (LOG.equals(kind)) {
                ev = null;
            } else if (isPeople()) {
                AnalyzerLogic.ListState f = store.state(account, AnalyzerLogic.FOLLOWERS), g = store.state(account, AnalyzerLogic.FOLLOWING);
                pp = NOT_BACK.equals(kind) ? AnalyzerLogic.notFollowingBack(f, g, kp.keySet())
                        : YOU_NOT_BACK.equals(kind) ? AnalyzerLogic.youDontFollowBack(f, g) : AnalyzerLogic.mutual(f, g);
            } else {
                long now = System.currentTimeMillis();
                ev = new ArrayList<>();
                List<AnalyzerLogic.Event> all = store.events(account);
                for (AnalyzerLogic.Event e : ALL_EVENTS.equals(kind) ? all : AnalyzerLogic.inRange(all, AnalyzerLogic.rangeStart(now, days), now))
                    if (ALL_EVENTS.equals(kind) || kind.equals(e.type)) ev.add(e);
            }
            List<AnalyzerLogic.Event> e2 = ev;
            List<AnalyzerLogic.Person> p2 = pp;
            main.post(() -> { if (!isFinishing()) { followsYou = rel[0]; youFollow = rel[1]; events = e2; people = p2; log = lg; lastFull = lf; quickToday = qt; keep = kp; pictures = pics; rebuild();
                Uri csv = pendingCsv; pendingCsv = null; writeCsv(csv); } });
        });
    }

    private boolean isPeople() {
        return NOT_BACK.equals(kind) || YOU_NOT_BACK.equals(kind) || MUTUAL.equals(kind);
    }

    @NonNull @Override
    protected CharSequence title() {
        String k = getIntent().getStringExtra(EXTRA_KIND);
        if (k == null) return getString(R.string.an_title);
        switch (k) {
            case NOT_BACK: return getString(R.string.an_not_back);
            case YOU_NOT_BACK: return getString(R.string.an_you_not_back);
            case MUTUAL: return getString(R.string.an_mutual);
            case LOG: return getString(R.string.an_set_log);
            case KEEP: return getString(R.string.an_set_keep);
            case PERSON: {
                String n = getIntent().getStringExtra(AnalyzerActivity.EXTRA_PERSON_NAME);
                return n != null ? "@" + n : getString(R.string.an_title);
            }
            case AnalyzerLogic.NEW_FOLLOWER: return getString(R.string.an_new);
            case AnalyzerLogic.LOST_FOLLOWER: return getString(R.string.an_lost);
            case AnalyzerLogic.YOU_FOLLOWED: return getString(R.string.an_followed);
            case AnalyzerLogic.YOU_UNFOLLOWED: return getString(R.string.an_unfollowed);
            case AnalyzerLogic.PROFILE_CHANGE: return getString(R.string.an_changes);
            default: return getString(R.string.an_recent);
        }
    }

    @Override
    protected void build(@NonNull LinearLayout screen, @Nullable Bundle state) {
        if (LOG.equals(kind)) { buildLog(screen); return; }
        if (PERSON.equals(kind)) { buildPerson(screen); return; }
        if (events == null && people == null) return;
        int n = events != null ? events.size() : people.size();
        RowGroup g = Ui.section(screen, getString(R.string.an_people, n));
        if (n == 0) { Ui.note(g, getString(KEEP.equals(kind) ? R.string.an_keep_empty : R.string.an_list_empty)); return; }
        if (events != null) {
            for (int i = 0; i < Math.min(SHOW, n); i++) g.addView(AnalyzerActivity.eventRow(this, events.get(i), pictures), Ui.matchWrap());
        } else {
            for (int i = 0; i < Math.min(SHOW, n); i++) {
                AnalyzerLogic.Person p = people.get(i);
                Row r = new Row(this).title(p.username != null ? "@" + p.username : p.id).support(p.fullName);
                String pic = p.pic != null ? p.pic : AnalyzerActivity.pictureOf(pictures, p.username);
                r.person(p.username != null ? p.username : p.id, pic);
                r.tap(() -> personMenu(p));
                g.addView(r, Ui.matchWrap());
            }
        }
        if (KEEP.equals(kind)) return;
        RowGroup tools = Ui.section(screen, null);
        tools.addView(new Row(this).icon(R.drawable.ic_ui_download).title(R.string.an_export).opens(() ->
                export.launch("instaeclipse-" + kind + "-" + new SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(new Date()) + ".csv")),
                Ui.matchWrap());
    }

    /** One person: do they follow you, do you follow them, and every change the Analyzer noted about them. */
    private void buildPerson(LinearLayout screen) {
        if (events == null) return;
        RowGroup with = Ui.section(screen, getString(R.string.an_person_with_you));
        with.addView(new Row(this).icon(R.drawable.m3_user_in).title(R.string.an_person_follows_you)
                .support(answer(followsYou)), Ui.matchWrap());
        with.addView(new Row(this).icon(R.drawable.m3_user_out).title(R.string.an_person_you_follow)
                .support(answer(youFollow)), Ui.matchWrap());
        if (keep != null && personId != null && keep.containsKey(personId))
            with.addView(new Row(this).icon(R.drawable.ic_ui_star).title(R.string.an_set_keep)
                    .support(R.string.an_person_kept), Ui.matchWrap());
        if (personName != null)
            with.addView(new Row(this).icon(R.drawable.m3_open).title(R.string.an_open_profile)
                    .opens(() -> AnalyzerActivity.openProfile(this, personName)), Ui.matchWrap());
        RowGroup g = Ui.section(screen, getString(R.string.an_person_history));
        if (events.isEmpty()) { Ui.note(g, getString(R.string.an_person_none)); return; }
        for (int i = 0; i < Math.min(SHOW, events.size()); i++)
            g.addView(AnalyzerActivity.eventRow(this, events.get(i), pictures), Ui.matchWrap());
    }

    /** Someone opened by name only: their id from your lists or the change log, if the Analyzer ever saw them. */
    private static String idByName(String name, AnalyzerLogic.ListState f, AnalyzerLogic.ListState g, List<AnalyzerLogic.Event> events) {
        if (name == null) return null;
        for (AnalyzerLogic.ListState s : new AnalyzerLogic.ListState[] {f, g})
            for (AnalyzerLogic.Person p : s.people.values())
                if (p.id != null && name.equalsIgnoreCase(p.username)) return p.id;
        for (AnalyzerLogic.Event e : events) if (e.id != null && name.equalsIgnoreCase(e.username)) return e.id;
        return null;
    }

    private String answer(Boolean yes) {
        return getString(yes == null ? R.string.an_person_unknown : yes ? R.string.an_person_yes : R.string.an_person_no);
    }

    /** A person: open in Instagram, or add to / remove from the keep list (people you follow on purpose). */
    private void personMenu(AnalyzerLogic.Person p) {
        boolean kept = keep != null && keep.containsKey(p.id);
        boolean canKeep = kept || NOT_BACK.equals(kind) || MUTUAL.equals(kind);
        java.util.List<String> labels = new ArrayList<>();
        if (p.username != null) labels.add(getString(R.string.an_open_profile));
        if (canKeep) labels.add(getString(kept ? R.string.an_keep_remove : R.string.an_keep_add));
        if (labels.isEmpty()) return;
        if (labels.size() == 1 && p.username != null) { AnalyzerActivity.openProfile(this, p.username); return; }
        ps.reso.instaeclipse.ui.glass.GlassDialogs.builder(this)
                .setTitle(p.username != null ? "@" + p.username : p.id)
                .setItems(labels.toArray(new String[0]), (d, w) -> {
                    if (p.username != null && w == 0) { AnalyzerActivity.openProfile(this, p.username); return; }
                    AnalyzerActivity.IO.execute(() -> {
                        AnalyzerStore.get(this).setKeep(account, p.id, p.username, !kept);
                        main.post(() -> {
                            if (!kept) ps.reso.instaeclipse.utils.toast.IeToast.makeText(this, getString(R.string.an_keep_added,
                                    p.username != null ? p.username : p.id), android.widget.Toast.LENGTH_SHORT).show();
                            if (!kept && NOT_BACK.equals(kind) || kept && KEEP.equals(kind)) people.remove(p);
                            if (kept) keep.remove(p.id); else keep.put(p.id, p.username);
                            rebuild();
                        });
                    });
                }).show();
    }

    private void buildLog(LinearLayout screen) {
        if (log == null) return;
        // today: what is left, so a skipped update explains itself
        long now = System.currentTimeMillis();
        boolean rerun = ps.reso.instaeclipse.utils.core.CommonUtils.companionCache(this).getBoolean("ownAnalyzerRerun", false);
        boolean fullReady = AnalyzerSettings.fullAvailable(lastFull, now, rerun);
        StatTiles today = new StatTiles(this);
        today.add(R.drawable.ic_ui_sparkle, getString(R.string.an_log_quick_today), getString(R.string.an_log_per_day, AnalyzerSettings.QUICK_PER_DAY),
                getString(R.string.an_log_used, quickToday, AnalyzerSettings.QUICK_PER_DAY), quickToday >= AnalyzerSettings.QUICK_PER_DAY, null);
        today.add(R.drawable.ic_ui_refresh, getString(R.string.an_log_full), getString(R.string.an_log_per_day, rerun ? AnalyzerSettings.RERUN_PER_DAY : 1),
                fullReady ? getString(R.string.an_log_ready) : String.valueOf(android.text.format.DateUtils.getRelativeTimeSpanString(
                        lastFull + (rerun ? AnalyzerSettings.RERUN_GAP_MS : AnalyzerSettings.FULL_EVERY_MS), now, android.text.format.DateUtils.MINUTE_IN_MILLIS)),
                !fullReady, null);
        screen.addView(today, Ui.matchWrap());
        if (log.isEmpty()) { Ui.note(Ui.section(screen, null), getString(R.string.an_set_log_none)); return; }

        // newest first, one group per day; tries stopped by the daily limit in a row become one line
        RowGroup g = null;
        String day = null;
        for (int i = 0; i < log.size(); i++) {
            AnalyzerStore.LogEntry e = log.get(i);
            String d = android.text.format.DateUtils.formatDateTime(this, e.ts, android.text.format.DateUtils.FORMAT_SHOW_DATE
                    | android.text.format.DateUtils.FORMAT_SHOW_WEEKDAY | android.text.format.DateUtils.FORMAT_ABBREV_ALL);
            if (android.text.format.DateUtils.isToday(e.ts)) d = getString(R.string.an_log_today);
            if (g == null || !d.equals(day)) { g = Ui.section(screen, d); day = d; }
            int what = "full".equals(e.kind) ? R.string.an_log_full : "quick".equals(e.kind) ? R.string.an_log_quick : R.string.an_full_update;
            String time = android.text.format.DateUtils.formatDateTime(this, e.ts, android.text.format.DateUtils.FORMAT_SHOW_TIME);
            if ("limit".equals(e.result)) {
                int n = 1;
                while (i + n < log.size() && "limit".equals(log.get(i + n).result) && java.util.Objects.equals(log.get(i + n).kind, e.kind)
                        && android.text.format.DateUtils.formatDateTime(this, log.get(i + n).ts, android.text.format.DateUtils.FORMAT_SHOW_DATE)
                        .equals(android.text.format.DateUtils.formatDateTime(this, e.ts, android.text.format.DateUtils.FORMAT_SHOW_DATE))) n++;
                i += n - 1;
                g.addView(new Row(this).icon(R.drawable.ic_ui_timer).title(getString(what) + " · " + getString(R.string.an_log_skipped))
                        .support(n > 1 ? getString(R.string.an_log_skipped_n, time, n) : getString(R.string.an_log_skipped_one, time)), Ui.matchWrap());
                continue;
            }
            int result;
            switch (e.result) {
                case "complete": result = R.string.an_log_complete; break;
                case "partial": result = R.string.an_log_partial; break;
                case "stopped": result = R.string.an_log_stopped; break;
                default: result = R.string.an_log_failed;
            }
            int icon = "complete".equals(e.result) ? R.drawable.m3_check : "stopped".equals(e.result) ? R.drawable.m3_warn : R.drawable.ic_ui_info;
            g.addView(new Row(this).icon(icon).title(getString(what) + " · " + getString(result))
                    .support(getString(R.string.an_log_detail, time, e.people, e.pages)), Ui.matchWrap());
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (AnalyzerLock.needed(this)) { finish(); return; }
        AnalyzerLock.seen();
    }

    @Override
    protected void onPause() {
        AnalyzerLock.seen();
        super.onPause();
    }

    private void writeCsv(@Nullable Uri uri) {
        if (uri == null) return;
        if (events == null && people == null) { pendingCsv = uri; return; }
        String csv = events != null ? AnalyzerLogic.eventsCsv(events) : AnalyzerLogic.peopleCsv(people);
        AnalyzerActivity.IO.execute(() -> {
            boolean ok;
            try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                out.write(("\uFEFF" + csv).getBytes(StandardCharsets.UTF_8)); // BOM: spreadsheets read UTF-8 names right
                ok = true;
            } catch (Throwable t) { ok = false; }
            boolean done = ok;
            main.post(() -> {
                if (done) ps.reso.instaeclipse.utils.toast.IeToast.makeText(this, getString(R.string.an_export_done,
                        uri.getLastPathSegment()), android.widget.Toast.LENGTH_SHORT).show();
                else Ui.toast(this, R.string.an_export_failed);
            });
        });
    }
}
