package ps.reso.instaeclipse.mods.extras;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import java.lang.ref.WeakReference;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.utils.dialog.IeDialog;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FocusLock;
import ps.reso.instaeclipse.utils.feature.ReelsLimit;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.ModuleLog;
import ps.reso.instaeclipse.utils.toast.IeToast;

/**
 * Looks for the Reels player on screen, counts what comes up and leaves Reels when the limit is reached.
 * Leaving, instead of covering the player, is what stops the sound. A single reel opened from a chat or
 * a profile still plays during a break; swiping on from it does not. Needs no hook, only view ids.
 */
public final class ReelsLimiter {
    private static final String TAG = "(InstaEclipse | ReelsLimit) ";
    private static final long TICK = 500;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ReelsLimit STATE = new ReelsLimit();

    private static WeakReference<View> pager = new WeakReference<>(null);
    private static WeakReference<View> onScreen = new WeakReference<>(null);
    private static SharedPreferences store;
    private static WeakReference<Activity> screen = new WeakReference<>(null);
    private static boolean ticking, failed;
    private static int playerId;
    private static long lastTick, leftAt;
    private static int swiped;

    private ReelsLimiter() { }

    /** On every resume of an Instagram screen. Runs only while a limit is on and the screen is in front. */
    public static void watchActivity(Activity a) {
        if (a == null) return;
        screen = new WeakReference<>(a);
        start();
    }

    /** The settings can arrive after the first screen, or change while Instagram is open. */
    public static void settingsLoaded() {
        MAIN.post(ReelsLimiter::start);
    }

    /** Also when a limit is switched on in the menu, without leaving the screen. */
    public static void start() {
        if (ticking || !ReelsLimit.isOn() || screen.get() == null) return;
        ticking = true;
        lastTick = SystemClock.elapsedRealtime();
        MAIN.postDelayed(ReelsLimiter::tick, TICK);
    }

    private static void tick() {
        Activity a = screen.get();
        View decor = a == null || a.isFinishing() || a.isDestroyed() || a.getWindow() == null ? null : a.getWindow().peekDecorView();
        if (decor == null || decor.getWindowVisibility() != View.VISIBLE || !ReelsLimit.isOn()) {
            ticking = false; // the next resume starts it again
            return;
        }
        long t = SystemClock.elapsedRealtime(), passed = Math.min(t - lastTick, 2 * TICK);
        lastTick = t;
        View vp = null;
        try {
            vp = player(a, decor);
            if (vp != null) {
                if (pager.get() != vp) {
                    pager = new WeakReference<>(vp);
                    onScreen = new WeakReference<>(null);
                    swiped = -1; // the first one is opened, not swiped to
                }
                watch(a, vp, passed);
            }
        } catch (Throwable e) {
            if (!failed) ModuleLog.line(TAG + "⚠️ " + e);
            failed = true;
        }
        MAIN.postDelayed(ReelsLimiter::tick, vp != null ? TICK : 2 * TICK);
    }

    /** The Reels player in front: the last visible one, as a player opened later lies on top. */
    @android.annotation.SuppressLint("DiscouragedApi")
    private static View player(Activity a, View root) {
        if (playerId == 0) playerId = a.getResources().getIdentifier("clips_viewer_view_pager", "id", a.getPackageName());
        if (playerId == 0) return null;
        View found = null;
        java.util.ArrayDeque<View> todo = new java.util.ArrayDeque<>();
        todo.add(root);
        android.graphics.Rect r = new android.graphics.Rect();
        while (!todo.isEmpty()) {
            View v = todo.poll();
            if (v.getVisibility() != View.VISIBLE) continue;
            if (v.getId() == playerId) {
                if (v.getGlobalVisibleRect(r) && r.width() > v.getWidth() / 2) found = v;
            } else if (v instanceof ViewGroup g) {
                for (int i = 0; i < g.getChildCount(); i++) todo.add(g.getChildAt(i));
            }
        }
        return found;
    }

    private static void watch(Activity a, View vp, long passed) {
        View page = settledPage(vp);
        boolean another = page != null && page != onScreen.get();
        if (another) {
            onScreen = new WeakReference<>(page);
            swiped++;
        }
        load(a);
        long now = System.currentTimeMillis();
        int rest = Math.max(1, FeatureFlags.reelsBreakMinutes);
        if (STATE.onBreak(now, rest)) {
            if (SystemClock.elapsedRealtime() - leftAt < 1500 || !(inReelsTab(a) || swiped > 0)) return;
            leave(a);
            IeToast.makeText(a, I18n.t(a, R.string.ig_reels_break_back, FocusLock.format(STATE.breakUntil - now + 59_999)), Toast.LENGTH_SHORT).show();
            return;
        }
        boolean over = STATE.watched(FeatureFlags.reelsLimitByCount ? Math.max(1, FeatureFlags.reelsLimitCount) : 0,
                FeatureFlags.reelsLimitByTime ? Math.max(1, FeatureFlags.reelsLimitMinutes) : 0, rest, now, passed, another);
        if (another || over) save();
        if (!over) return;
        ModuleLog.line(TAG + "limit reached, break of " + rest + " min");
        leave(a);
        IeDialog d = new IeDialog(a).title(I18n.t(a, R.string.ig_reels_break_title))
                .message(I18n.t(a, R.string.ig_reels_break_message, FocusLock.format(rest * 60_000L)));
        d.primary(a.getString(android.R.string.ok), null);
        d.show();
    }

    /** The page that fills the pager, or null while it is moving. */
    private static View settledPage(View vp) {
        if (!(vp instanceof ViewGroup g) || g.getChildCount() == 0 || !(g.getChildAt(0) instanceof ViewGroup list)) return null;
        for (int i = 0; i < list.getChildCount(); i++) {
            View c = list.getChildAt(i);
            if (c.getHeight() > 0 && Math.abs(c.getTop() + c.getTranslationY()) <= 2) return c;
        }
        return null;
    }

    private static boolean inReelsTab(Activity a) {
        View tab = tab(a, "clips_tab");
        return tab != null && tab.isSelected() && tab.isShown();
    }

    private static void leave(Activity a) {
        leftAt = SystemClock.elapsedRealtime();
        View home = inReelsTab(a) ? tab(a, "feed_tab") : null;
        if (home != null && home.isShown()) home.performClick();
        else a.onBackPressed();
    }

    @android.annotation.SuppressLint("DiscouragedApi")
    private static View tab(Activity a, String name) {
        int id = a.getResources().getIdentifier(name, "id", a.getPackageName());
        return id == 0 ? null : a.findViewById(id);
    }

    /** Kept over a restart, so closing Instagram doesn't end the break. */
    private static void load(Context c) {
        if (store != null) return;
        store = c.getSharedPreferences("ie_reels_limit", Context.MODE_PRIVATE);
        STATE.count = store.getInt("count", 0);
        STATE.watchedMs = store.getLong("watched", 0);
        STATE.lastSeen = store.getLong("seen", 0);
        STATE.breakUntil = store.getLong("break", 0);
    }

    private static void save() {
        store.edit().putInt("count", STATE.count).putLong("watched", STATE.watchedMs)
                .putLong("seen", STATE.lastSeen).putLong("break", STATE.breakUntil).apply();
    }
}
