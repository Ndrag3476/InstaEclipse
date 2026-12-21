package ps.reso.instaeclipse.mods.misc;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.widget.Toast;

import java.util.LinkedHashMap;
import java.util.Map;

import ps.reso.instaeclipse.BuildConfig;
import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.mediacenter.MediaIndex;
import ps.reso.instaeclipse.mods.ui.ProfileSpoofHook;
import ps.reso.instaeclipse.mods.ui.UIHookManager;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.ModuleLog;
import ps.reso.instaeclipse.utils.toast.IeToast;

/**
 * The Analyzer's updates of your own lists, run inside Instagram on screen, the way you would do
 * them yourself: your profile, then the Followers list, then the Following tab.
 * <ul>
 *   <li>Quick check: the top of your Followers list as Instagram loads it (one page, no scrolling),
 *   at most {@link #QUICK_PER_DAY} times a day. Finds new followers; never says anyone left.</li>
 *   <li>Full update (opt-in): both lists read to the end with Instagram's own pager, a page every
 *   few seconds plus longer breaks ({@link FollowListExportHook#loadAllPaced}), once a day at most
 *   and within a daily page budget. It stops at the first page that doesn't come or the first
 *   check Instagram shows, and then pauses for a day (two after a second stop within a week).</li>
 * </ul>
 * Asked for by the Analyzer screen ({@link #ACTION}) or by the Full update pill on your own list.
 * Every run ends with a line in the update log (MediaIndexProvider "an_log").
 */
public final class OwnUpdate {

    private static final String TAG = "(InstaEclipse | Analyzer) ";
    public static final String ACTION = BuildConfig.APPLICATION_ID + ".ACTION_ANALYZER_UPDATE";
    public static final String QUICK = "quick", FULL = "full";
    static final int QUICK_PER_DAY = 3;
    static final long FULL_EVERY_MS = 24 * 3_600_000L;
    private static final Handler H = new Handler(Looper.getMainLooper());
    private static final String PREFS = "ie_own_analyzer";

    private static final class Run {
        final String kind, self, id;
        final long started = SystemClock.uptimeMillis();
        Context ctx;
        boolean busy, followersDone, seen;
        int taps, pages, tabTries, people;
        long lastTap, nextTabAt, warmSince, lastSeen;

        Run(String kind, String self, String id) { this.kind = kind; this.self = self; this.id = id; }
    }

    private static volatile Run run;
    private static volatile String lastId;

    private OwnUpdate() {}

    // ---- entry points ----

    /** The Analyzer screen asked for an update (companion-only receiver). */
    public static void onCommand(Context ctx, Intent intent) {
        String kind = intent.getStringExtra("kind");
        String id = intent.getStringExtra("id");
        if (id == null || !id.matches("[0-9a-z]{4,32}") || id.equals(lastId)) return; // the same ask is sent a few times
        lastId = id;
        String account = intent.getStringExtra("account"), self = ProfileSpoofHook.selfId();
        if (account != null && self != null && !account.equals(self)) {
            H.post(() -> toast(ctx, I18n.t(ctx, R.string.an_up_other_account)));
            return;
        }
        H.post(() -> start(ctx, kind, id));
    }

    /** The Full update pill on your own list, after its warning was accepted. */
    static void startFromList(Context ctx) {
        start(ctx, FULL, Long.toString(System.nanoTime(), 36));
    }

    public static boolean running() { return run != null; }

    private static void start(Context ctx, String kind, String id) {
        if (!FeatureFlags.ownAnalyzer || !(QUICK.equals(kind) || FULL.equals(kind))) return;
        if (run != null) { toast(ctx, I18n.t(ctx, R.string.an_up_busy)); return; }
        String self = ProfileSpoofHook.selfId();
        if (self == null) { toast(ctx, I18n.t(ctx, R.string.an_up_cant_open)); return; }
        String refused = refusal(ctx, kind, self);
        if (refused != null) {
            toast(ctx, refused);
            log(ctx, self, kind, null, 0, 0, "limit");
            return;
        }
        Run r = new Run(kind, self, id);
        r.ctx = ctx;
        run = r;
        ModuleLog.line(TAG + kind + " update started");
        if (QUICK.equals(kind)) {
            SharedPreferences p = prefs(ctx);
            String k = "quick_" + self + "_" + (System.currentTimeMillis() / 86_400_000L);
            p.edit().putInt(k, p.getInt(k, 0) + 1).apply();
        }
        H.postDelayed(() -> drive(r), 900);
    }

    /** Why this update may not run now (a message), or null when it may. */
    private static String refusal(Context ctx, String kind, String self) {
        SharedPreferences p = prefs(ctx);
        long now = System.currentTimeMillis();
        if (QUICK.equals(kind)) {
            return p.getInt("quick_" + self + "_" + (now / 86_400_000L), 0) >= QUICK_PER_DAY
                    ? I18n.t(ctx, R.string.an_up_quick_cap, QUICK_PER_DAY) : null;
        }
        if (!FeatureFlags.ownAnalyzerFullUpdate) return I18n.t(ctx, R.string.an_up_full_off);
        if (now < p.getLong("locked_" + self, 0)) return I18n.t(ctx, R.string.an_full_update_locked);
        if (FeatureFlags.ownAnalyzerRerun) { // run again the same day: an hour apart, a few a day
            if (now - p.getLong("full_" + self, 0) < ps.reso.instaeclipse.analyzer.AnalyzerSettings.RERUN_GAP_MS)
                return I18n.t(ctx, R.string.an_up_rerun_wait);
            if (p.getInt(fullCountKey(self), 0) >= ps.reso.instaeclipse.analyzer.AnalyzerSettings.RERUN_PER_DAY)
                return I18n.t(ctx, R.string.an_up_rerun_cap, ps.reso.instaeclipse.analyzer.AnalyzerSettings.RERUN_PER_DAY);
        } else if (now - p.getLong("full_" + self, 0) < FULL_EVERY_MS) return I18n.t(ctx, R.string.an_up_full_once);
        if (pagesLeft(ctx, self) <= 0) return I18n.t(ctx, R.string.an_full_update_cap);
        return null;
    }

    static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String pagesKey(String self) {
        return "pages_" + self + "_" + (System.currentTimeMillis() / 86_400_000L);
    }

    private static String fullCountKey(String self) {
        return "fullcount_" + self + "_" + (System.currentTimeMillis() / 86_400_000L);
    }

    static int pagesLeft(Context ctx, String self) {
        // each full update a day may read the usual pages, so a second one isn't cut short
        int perDay = OwnAnalyzer.PAGES_PER_DAY * (FeatureFlags.ownAnalyzerRerun ? ps.reso.instaeclipse.analyzer.AnalyzerSettings.RERUN_PER_DAY : 1);
        return perDay - prefs(ctx).getInt(pagesKey(self), 0);
    }

    // ---- the driver ----

    private static void drive(Run r) {
        if (run != r || r.busy) return;
        long now = SystemClock.uptimeMillis();
        if (now - r.started > 20 * 60_000L) { end(r, "failed", null); return; }
        Object[] vis = FollowListExportHook.visibleList();
        FollowListExportHook.ListInfo info = vis != null ? FollowListExportHook.listInfo(vis[0]) : null;
        if (info == null) {
            if (r.seen && now - r.lastSeen > 20_000) { end(r, "stopped", I18n.t(r.ctx, R.string.ig_pa_left)); return; }
            if (!r.seen) {
                if (now - r.started > 25_000) { end(r, "failed", I18n.t(r.ctx, R.string.an_up_cant_open)); return; }
                // go to your own profile (the profile tab), then open its Followers list
                Activity a = UIHookManager.getCurrentActivity();
                if (a != null && r.taps < 6 && now - r.lastTap > 3500) {
                    View decor = a.getWindow() != null ? a.getWindow().peekDecorView() : null;
                    boolean own = decor != null && ProfileSpoofHook.ownProfileOnScreen(decor);
                    if (own ? ProfileAnalyzer.openFollowers(a) : profileTab(a)) {
                        r.taps++;
                        r.lastTap = now;
                    }
                }
            }
            H.postDelayed(() -> drive(r), 700);
            return;
        }
        if (!r.self.equals(info.self) || !r.self.equals(info.owner)) {
            // someone else's list: never read it for the Analyzer
            end(r, "failed", I18n.t(r.ctx, R.string.an_up_not_yours));
            return;
        }
        View root = (View) vis[1];
        Object frag = vis[0];
        r.ctx = root.getContext();
        r.seen = true;
        r.lastSeen = now;
        String want = QUICK.equals(r.kind) || !r.followersDone ? FollowListExportHook.FOLLOWERS : FollowListExportHook.FOLLOWING;
        if (!want.equals(info.type)) {
            if (now >= r.nextTabAt) {
                if (r.tabTries < 3 && FollowListExportHook.showTab(frag, want)) {
                    r.tabTries++;
                    r.nextTabAt = now + 2000;
                } else if (r.tabTries >= 3) {
                    end(r, r.followersDone ? "partial" : "failed", I18n.t(r.ctx, R.string.ig_pa_switch_tab,
                            I18n.t(r.ctx, FollowListExportHook.FOLLOWERS.equals(want) ? R.string.ig_pa_followers : R.string.ig_pa_following)));
                    return;
                }
            }
            H.postDelayed(() -> drive(r), 700);
            return;
        }
        // the tab may still be fetching its first page
        if (FollowListExportHook.rowCount(root) == 0) {
            if (r.warmSince == 0) r.warmSince = now;
            if (now - r.warmSince < 12_000) { H.postDelayed(() -> drive(r), 700); return; }
        }
        r.warmSince = 0;
        String list = FollowListExportHook.FOLLOWERS.equals(want) ? "followers" : "following";
        if (QUICK.equals(r.kind)) {
            // a moment more, so Instagram's first page is all in, then read the top as it is
            r.busy = true;
            H.postDelayed(() -> {
                r.busy = false;
                if (run != r) return;
                Map<String, String[]> rows = OwnAnalyzer.ownRows(root, list);
                if (rows == null) { end(r, "failed", I18n.t(r.ctx, R.string.an_up_cant_read)); return; }
                boolean whole = FollowListExportHook.atEnd(frag) && OwnAnalyzer.looksComplete(list, rows.size());
                OwnAnalyzer.send(r.ctx, r.self, list, rows, whole, "quick check");
                r.people = rows.size();
                end(r, "complete", I18n.t(r.ctx, R.string.an_up_quick_done, rows.size()));
            }, 2500);
            return;
        }
        int left = pagesLeft(r.ctx, r.self);
        if (left <= 0) { end(r, r.followersDone ? "partial" : "limit", I18n.t(r.ctx, R.string.an_full_update_cap)); return; }
        r.busy = true;
        Context ctx = r.ctx;
        String title = I18n.t(ctx, R.string.an_full_update) + " · " + I18n.t(ctx,
                FollowListExportHook.FOLLOWERS.equals(want) ? R.string.ig_pa_followers : R.string.ig_pa_following);
        H.postDelayed(() -> FollowListExportHook.loadAllPaced(root, frag, title, OwnAnalyzer.PAGE_DELAY_MS,
                OwnAnalyzer.PAGE_JITTER_MS, Math.min(OwnAnalyzer.MAX_PAGES, left), complete -> {
                    r.busy = false;
                    int used = FollowListExportHook.lastPacedPages;
                    r.pages += used;
                    SharedPreferences p = prefs(ctx);
                    String pk = pagesKey(r.self);
                    p.edit().putInt(pk, p.getInt(pk, 0) + used).apply();
                    if (FollowListExportHook.lastPacedSafetyStop) {
                        safetyStop(ctx, r.self);
                        end(r, "stopped", I18n.t(ctx, R.string.an_up_stopped));
                        return;
                    }
                    if (run != r) return;
                    Map<String, String[]> found = OwnAnalyzer.ownRows(root, list);
                    Map<String, String[]> users = found != null ? found : new LinkedHashMap<>();
                    boolean whole = found != null && complete && OwnAnalyzer.looksComplete(list, users.size());
                    if (found != null) OwnAnalyzer.send(ctx, r.self, list, users, whole, "full update");
                    r.people += users.size();
                    if (!whole) {
                        end(r, "partial", I18n.t(ctx, R.string.an_full_update_partial, users.size()));
                        return;
                    }
                    if (r.followersDone) {
                        p.edit().putLong("full_" + r.self, System.currentTimeMillis())
                                .putInt(fullCountKey(r.self), p.getInt(fullCountKey(r.self), 0) + 1).apply();
                        end(r, "complete", I18n.t(ctx, R.string.an_up_full_done));
                        return;
                    }
                    r.followersDone = true;
                    r.tabTries = 0;
                    r.nextTabAt = 0;
                    toast(ctx, I18n.t(ctx, R.string.ig_pa_next, users.size(), I18n.t(ctx, R.string.ig_pa_followers),
                            I18n.t(ctx, R.string.ig_pa_following)));
                    // a person's pause before the next list
                    H.postDelayed(() -> drive(r), 6000 + (long) (Math.random() * 4000));
                }), 400);
    }

    /** Taps the bottom bar's profile tab (your own profile). */
    @android.annotation.SuppressLint("DiscouragedApi")
    static boolean profileTab(Activity a) {
        try {
            int id = a.getResources().getIdentifier("profile_tab", "id", a.getPackageName());
            View decor = a.getWindow() != null ? a.getWindow().peekDecorView() : null;
            View tab = id != 0 && decor != null ? decor.findViewById(id) : null;
            if (tab == null || !tab.isShown()) return false;
            for (View c = tab; c != null; c = c.getParent() instanceof View p ? p : null)
                if (c.isClickable() && c.isEnabled()) return c.performClick();
        } catch (Throwable t) {
            ModuleLog.line(TAG + "profile tab: " + t.getClass().getSimpleName());
        }
        return false;
    }

    /** A page that didn't come or a check by Instagram: no full update for a day, two after a second stop in a week. */
    static void safetyStop(Context ctx, String self) {
        SharedPreferences p = prefs(ctx);
        long last = p.getLong("stop_" + self, 0);
        long t = System.currentTimeMillis();
        long lock = t - last < 7 * 86_400_000L ? 2 * 86_400_000L : 86_400_000L;
        p.edit().putLong("stop_" + self, t).putLong("locked_" + self, t + lock).apply();
        ModuleLog.line(TAG + "safety stop, full update paused");
    }

    private static void end(Run r, String result, String message) {
        if (run == r) run = null;
        String list = QUICK.equals(r.kind) ? "followers" : r.followersDone ? "both" : "followers";
        log(r.ctx, r.self, r.kind, list, r.pages, r.people, result);
        ModuleLog.line(TAG + r.kind + " update: " + result + ", " + r.pages + " pages, " + r.people + " people");
        if (message != null) toast(r.ctx, message);
    }

    private static void log(Context ctx, String self, String kind, String list, int pages, int people, String result) {
        try {
            Bundle b = new Bundle();
            b.putString("account", self);
            b.putString("kind", kind);
            if (list != null) b.putString("list", list);
            b.putInt("pages", pages);
            b.putInt("people", people);
            b.putString("result", result);
            Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
            MediaIndex.report(app, "an_log", b);
        } catch (Throwable t) {
            ModuleLog.line(TAG + "log: " + t.getClass().getSimpleName());
        }
    }

    private static void toast(Context ctx, String text) {
        try { IeToast.makeText(ctx, text, Toast.LENGTH_LONG).show(); } catch (Throwable ignored) { }
    }
}
