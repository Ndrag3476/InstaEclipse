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
import ps.reso.instaeclipse.analyzer.AnalyzerStore;
import ps.reso.instaeclipse.ui.kit.Row;
import ps.reso.instaeclipse.ui.kit.RowGroup;
import ps.reso.instaeclipse.ui.kit.SubScreenActivity;
import ps.reso.instaeclipse.ui.kit.Ui;

/** One of the Analyzer's lists: changes of one kind in the chosen range, or people (who doesn't follow back...). */
public final class AnalyzerListActivity extends SubScreenActivity {

    static final String EXTRA_KIND = "kind", EXTRA_DAYS = "days";
    static final String NOT_BACK = "not_back", YOU_NOT_BACK = "you_not_back", MUTUAL = "mutual", ALL_EVENTS = "all";
    private static final int SHOW = 500;

    private final Handler main = new Handler(Looper.getMainLooper());
    private String account, kind;
    private int days;
    private List<AnalyzerLogic.Event> events;
    private List<AnalyzerLogic.Person> people;
    private ActivityResultLauncher<String> export;

    @Override
    protected void onCreate(@Nullable Bundle state) {
        account = getIntent().getStringExtra(AnalyzerActivity.EXTRA_ACCOUNT);
        kind = getIntent().getStringExtra(EXTRA_KIND);
        days = getIntent().getIntExtra(EXTRA_DAYS, 7);
        if (account == null || kind == null) { super.onCreate(state); finish(); return; }
        export = registerForActivityResult(new ActivityResultContracts.CreateDocument("text/csv"), this::writeCsv);
        super.onCreate(state);
        AnalyzerActivity.IO.execute(() -> {
            AnalyzerStore store = AnalyzerStore.get(this);
            List<AnalyzerLogic.Event> ev = null;
            List<AnalyzerLogic.Person> pp = null;
            if (isPeople()) {
                AnalyzerLogic.ListState f = store.state(account, AnalyzerLogic.FOLLOWERS), g = store.state(account, AnalyzerLogic.FOLLOWING);
                pp = NOT_BACK.equals(kind) ? AnalyzerLogic.notFollowingBack(f, g)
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
            main.post(() -> { if (!isFinishing()) { events = e2; people = p2; rebuild(); } });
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
        if (events == null && people == null) return;
        int n = events != null ? events.size() : people.size();
        RowGroup g = Ui.section(screen, getString(R.string.an_people, n));
        if (n == 0) { Ui.note(g, getString(R.string.an_list_empty)); return; }
        if (events != null) {
            for (int i = 0; i < Math.min(SHOW, n); i++) g.addView(AnalyzerActivity.eventRow(this, events.get(i)), Ui.matchWrap());
        } else {
            for (int i = 0; i < Math.min(SHOW, n); i++) {
                AnalyzerLogic.Person p = people.get(i);
                Row r = new Row(this).icon(R.drawable.m3_user).title(p.username != null ? "@" + p.username : p.id).support(p.fullName);
                if (p.username != null) r.tap(() -> AnalyzerActivity.openProfile(this, p.username));
                g.addView(r, Ui.matchWrap());
            }
        }
        RowGroup tools = Ui.section(screen, null);
        tools.addView(new Row(this).icon(R.drawable.ic_ui_download).title(R.string.an_export).opens(() ->
                export.launch("instaeclipse-" + kind + "-" + new SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(new Date()) + ".csv")),
                Ui.matchWrap());
    }

    private void writeCsv(@Nullable Uri uri) {
        if (uri == null) return;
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
