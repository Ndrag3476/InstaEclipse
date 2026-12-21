package ps.reso.instaeclipse.mods.media;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.utils.core.SafeReflect;
import ps.reso.instaeclipse.utils.dialog.IeDialog;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.LogRedact;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Download a profile's posts, all of them or the newest N (profile ⋮ menu). The profile page is
 * scrolled with a finger drag, so Instagram fetches each page of the grid itself; the posts' Media
 * models are read from the grid adapter (android:id/list) as they arrive. Then each post goes
 * through the normal downloader (carousels as all their slides), one at a time so the download
 * queue is never flooded.
 */
public final class ProfileDownloadAll {

    private static final String TAG = "(InstaEclipse | ProfileDL) ";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    /** Single thread: gathers/captures never overlap, so {@code known} stays confined to it. */
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static final long TICK_MS = 600, IDLE_MS = 6000, SPACING_MS = 700;
    /** Confirm button alpha while the post-collect guard delay runs. */
    private static final float CONFIRM_GUARD_ALPHA = 0.4f;
    private static boolean busy;

    private ProfileDownloadAll() {}

    private static final int[] LATEST = {12, 30, 50, 100};
    /** Pinned posts sit first in the grid but may be old, so a few extra are read before sorting. */
    private static final int PINNED_SLACK = 3;

    /** Asks how many posts first: the latest N, all of them, or a number typed in. */
    public static void start(Activity a, String username) {
        start(a, username, -1);
    }

    /**
     * Same, with the profile's post count from its User model ({@code -1} when unknown). A profile
     * with no posts only gets a toast: the grid search below can find another profile's grid
     * that is still loaded behind this one.
     */
    public static void start(Activity a, String username, int mediaCount) {
        if (a == null || busy) return;
        if (mediaCount == 0) {
            toast(a, I18n.t(a, R.string.ig_profile_dl_none));
            return;
        }
        View decor = a.getWindow().getDecorView();
        View grid = findGrid(decor);
        if (grid == null) {
            toast(a, I18n.t(a, R.string.ig_profile_dl_none));
            return;
        }
        if (ProfileSelect.hasSelectableMedia(grid)
                && (username == null || username.isEmpty())) {
            showCountChooser(a, username);
            return;
        }
        // Snapshot the visible grid adapter once off the UI thread before opening the chooser,
        // so empty profiles, private accounts, empty tabs, and non-owned tabs show a toast
        // instead of opening the chooser.
        Object adapter = adapterOf(grid);
        List<Object> roots = snapshotRoots(adapter);
        busy = true;
        WORKER.execute(() -> {
            boolean any = false;
            try {
                List<Object> fresh = new ArrayList<>();
                Set<Object> known = Collections.newSetFromMap(new IdentityHashMap<>());
                gatherRoots(roots, adapter, known, fresh);
                for (Object media : fresh) {
                    try {
                        SelectedMediaDownloads.Captured c = SelectedMediaDownloads.capture(a, media, "post");
                        if (username == null || username.isEmpty() || username.equalsIgnoreCase(c.media.owner)) {
                            any = true;
                            break;
                        }
                    } catch (Throwable ignored) { }
                }
            } catch (Throwable ignored) { }
            final boolean hasPosts = any;
            MAIN.post(() -> {
                busy = false;
                if (a.isFinishing() || a.isDestroyed() || !grid.isAttachedToWindow() || !grid.isShown()) return;
                if (!hasPosts) {
                    toast(a, I18n.t(a, R.string.ig_profile_dl_none));
                    return;
                }
                showCountChooser(a, username);
            });
        });
    }

    private static void showCountChooser(Activity a, String username) {
        CharSequence[] labels = new CharSequence[LATEST.length + 2];
        for (int i = 0; i < LATEST.length; i++) labels[i] = I18n.t(a, R.string.ig_profile_dl_latest, LATEST[i]);
        labels[LATEST.length] = I18n.t(a, R.string.ig_profile_dl_all);
        labels[LATEST.length + 1] = I18n.t(a, R.string.ig_profile_dl_custom);
        new IeDialog(a).title(I18n.t(a, R.string.ig_profile_dl_how_many)).choices(labels, -1, i -> {
            if (i < LATEST.length) collect(a, username, LATEST[i]);
            else if (i == LATEST.length) collect(a, username, 0);
            else askNumber(a, username);
        }).show();
    }

    private static void askNumber(Activity a, String username) {
        IeDialog dlg = new IeDialog(a).title(I18n.t(a, R.string.ig_profile_dl_how_many));
        android.widget.EditText in = dlg.input(I18n.t(a, R.string.ig_profile_dl_number_hint));
        in.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        dlg.secondary(a.getString(android.R.string.cancel), () -> { });
        dlg.primary(a.getString(android.R.string.ok), () -> {
            int n;
            try { n = Integer.parseInt(in.getText().toString().trim()); } catch (Throwable t) { n = 0; }
            if (n > 0) collect(a, username, n);
        });
        dlg.show();
        in.requestFocus();
        in.postDelayed(() -> {
            android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager)
                    a.getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(in, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        }, 150);
    }

    /** {@code limit}: how many of the newest posts, 0 for all. */
    private static void collect(Activity a, String username, int limit) {
        if (busy) return;
        View grid = findGrid(a.getWindow().getDecorView());
        if (grid == null) {
            toast(a, I18n.t(a, R.string.ig_profile_dl_none));
            return;
        }
        busy = true;
        List<SelectedMediaDownloads.Captured> found = new ArrayList<>();
        Set<Object> known = Collections.newSetFromMap(new IdentityHashMap<>());
        IeDialog dlg = new IeDialog(a).title(I18n.t(a, R.string.ig_profile_download_all))
                .message(I18n.t(a, R.string.ig_profile_dl_collecting, 0));
        final boolean[] stopped = {false};
        dlg.secondary(I18n.t(a, R.string.ig_comment_search_stop), () -> stopped[0] = true);
        dlg.cancelable(false);
        dlg.show();
        final long[] lastChange = {System.currentTimeMillis()};
        final boolean[] gathering = {false};
        Runnable tick = new Runnable() {
            @Override public void run() {
                try {
                    if (a.isFinishing() || a.isDestroyed() || !grid.isAttachedToWindow()) { busy = false; dlg.dismiss(); return; }
                    if (gathering[0]) { MAIN.postDelayed(this, TICK_MS); return; }
                    // Snapshot on the UI thread (adapter + shallow copies of its immediate
                    // container fields); the walk and captures run on WORKER below.
                    Object adapter = adapterOf(grid);
                    List<Object> roots = snapshotRoots(adapter);
                    gathering[0] = true;
                    WORKER.execute(() -> {
                        List<SelectedMediaDownloads.Captured> captured = new ArrayList<>();
                        Throwable failure = null;
                        try {
                            List<Object> fresh = new ArrayList<>();
                            gatherRoots(roots, adapter, known, fresh);
                            // The adapter can also reach media from elsewhere in the app; keep this profile's own.
                            for (Object media : fresh) {
                                try {
                                    SelectedMediaDownloads.Captured c = SelectedMediaDownloads.capture(a, media, "post");
                                    if (username == null || username.isEmpty() || username.equalsIgnoreCase(c.media.owner)) {
                                        captured.add(c);
                                    }
                                } catch (Throwable ignored) { }
                            }
                        } catch (Throwable t) {
                            failure = t;
                        }
                        final Throwable tickFailure = failure;
                        MAIN.post(() -> {
                            gathering[0] = false;
                            try {
                                if (tickFailure != null) {
                                    busy = false;
                                    try { dlg.dismiss(); } catch (Throwable ignored) { }
                                    ModuleLog.line(TAG + "tick failed: " + tickFailure);
                                    return;
                                }
                                if (a.isFinishing() || a.isDestroyed() || !grid.isAttachedToWindow()) { busy = false; dlg.dismiss(); return; }
                                int before = found.size();
                                found.addAll(captured);
                                if (found.size() != before) lastChange[0] = System.currentTimeMillis();
                                dlg.message(I18n.t(a, R.string.ig_profile_dl_collecting, found.size()));
                                boolean end = System.currentTimeMillis() - lastChange[0] > IDLE_MS
                                        || (limit > 0 && found.size() >= limit + PINNED_SLACK);
                                if (stopped[0] || end) {
                                    dlg.dismiss();
                                    newestFirst(found);
                                    if (limit > 0 && found.size() > limit) found.subList(limit, found.size()).clear();
                                    ModuleLog.line(TAG + LogRedact.id(username) + ": " + found.size() + " posts" + (stopped[0] ? " (stopped)" : ""));
                                    confirm(a, found);
                                    return;
                                }
                                swipeUp(a, grid);
                                MAIN.postDelayed(this, TICK_MS);
                            } catch (Throwable t) {
                                // Never crash the main looper, and never leave the collector stuck on.
                                busy = false;
                                try { dlg.dismiss(); } catch (Throwable ignored) { }
                                ModuleLog.line(TAG + "tick failed: " + t);
                            }
                        });
                    });
                } catch (Throwable t) {
                    // Never crash the main looper, and never leave the collector stuck on.
                    busy = false;
                    try { dlg.dismiss(); } catch (Throwable ignored) { }
                    ModuleLog.line(TAG + "tick failed: " + t);
                }
            }
        };
        MAIN.post(tick);
    }

    /** Media ids grow with time ("<id>_<owner>"), so sorting by id puts the newest first. */
    private static void newestFirst(List<SelectedMediaDownloads.Captured> posts) {
        posts.sort((x, y) -> Long.compare(idOf(y), idOf(x)));
    }

    private static long idOf(SelectedMediaDownloads.Captured c) {
        try {
            String id = c.media.id;
            int cut = id.indexOf('_');
            return Long.parseLong(cut > 0 ? id.substring(0, cut) : id);
        } catch (Throwable t) {
            return 0;
        }
    }

    private static void confirm(Activity a, List<SelectedMediaDownloads.Captured> posts) {
        if (posts.isEmpty()) {
            busy = false;
            toast(a, I18n.t(a, R.string.ig_profile_dl_none));
            return;
        }
        IeDialog dlg = new IeDialog(a).title(I18n.t(a, R.string.ig_profile_download_all))
                .message(I18n.t(a, R.string.ig_profile_dl_found, posts.size()));
        dlg.secondary(a.getString(android.R.string.cancel), () -> busy = false);
        View go = dlg.primary(I18n.t(a, R.string.ig_dl_title), () -> download(a, posts));
        dlg.onDismiss(() -> { if (!downloading) busy = false; });
        dlg.show();
        // This dialog opens where the Stop button was: a late tap on Stop must not start downloads.
        go.setEnabled(false);
        go.setAlpha(CONFIRM_GUARD_ALPHA);
        MAIN.postDelayed(() -> { go.setEnabled(true); go.setAlpha(1f); }, 800);
    }

    private static boolean downloading;

    /** One post every SPACING_MS, so the download queue is never flooded. */
    private static void download(Activity a, List<SelectedMediaDownloads.Captured> posts) {
        downloading = true;
        toast(a, I18n.t(a, R.string.ig_profile_dl_started, posts.size()));
        for (int i = 0; i < posts.size(); i++) {
            final SelectedMediaDownloads.Captured c = posts.get(i);
            final boolean last = i == posts.size() - 1;
            MAIN.postDelayed(() -> {
                try {
                    if (c.children.isEmpty()) SelectedMediaDownloads.start(a, c, c.video != null, true);
                    else for (SelectedMediaDownloads.Captured child : c.children)
                        SelectedMediaDownloads.start(a, child, child.video != null, true);
                } catch (Throwable t) {
                    ModuleLog.line(TAG + "skip: " + t.getClass().getSimpleName());
                }
                if (last) { downloading = false; busy = false; }
            }, i * SPACING_MS);
        }
    }

    /**
     * The grid doesn't scroll on its own: it is laid out at full height inside the profile page,
     * which scrolls (header first, then the grid). So a finger drag over the grid is played into the
     * activity's window, one move per frame like a real finger, and Instagram pages in more posts as
     * it would for the user. Our dialog is a separate window and isn't touched.
     */
    private static void swipeUp(Activity a, View grid) {
        View root = a.getWindow().getDecorView();
        android.graphics.Rect shown = new android.graphics.Rect();
        if (!grid.getGlobalVisibleRect(shown)) return; // the part of the grid on screen, above the nav bar
        float x = shown.centerX();
        float y0 = shown.bottom - 60, y1 = Math.max(shown.top + 60, y0 - root.getHeight() * 0.45f);
        if (y0 - y1 < 200) y1 = Math.max(60, y0 - root.getHeight() * 0.45f);
        long t = android.os.SystemClock.uptimeMillis();
        int steps = 12;
        dispatch(root, t, t, android.view.MotionEvent.ACTION_DOWN, x, y0);
        for (int i = 1; i <= steps; i++) {
            float y = y0 + (y1 - y0) * i / steps;
            boolean last = i == steps;
            MAIN.postDelayed(() -> {
                long now = android.os.SystemClock.uptimeMillis();
                dispatch(root, t, now, android.view.MotionEvent.ACTION_MOVE, x, y);
                if (last) dispatch(root, t, now + 10, android.view.MotionEvent.ACTION_UP, x, y);
            }, i * 16L);
        }
    }

    private static void dispatch(View root, long down, long at, int action, float x, float y) {
        android.view.MotionEvent e = android.view.MotionEvent.obtain(down, at, action, x, y, 0);
        e.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
        try { root.dispatchTouchEvent(e); } finally { e.recycle(); }
    }

    /** The profile's post grid: the tallest on-screen RecyclerView with id android:id/list. */
    private static View findGrid(View v) {
        View best = null;
        int screenW = v.getResources().getDisplayMetrics().widthPixels;
        int[] loc = new int[2];
        java.util.ArrayDeque<View> st = new java.util.ArrayDeque<>();
        st.push(v);
        while (!st.isEmpty()) {
            View x = st.pop();
            if (!x.isShown()) continue;
            if (x.getId() == android.R.id.list && isRecyclerView(x.getClass())) {
                x.getLocationOnScreen(loc);
                int w = x.getWidth();
                boolean onScreen = w <= 0 || screenW <= 0 || (loc[0] + w > 0 && loc[0] < screenW);
                if (onScreen && (best == null || x.getHeight() > best.getHeight())) best = x;
            }
            if (x instanceof ViewGroup g) for (int i = 0; i < g.getChildCount(); i++) st.push(g.getChildAt(i));
        }
        return best;
    }

    private static boolean isRecyclerView(Class<?> c) {
        for (; c != null; c = c.getSuperclass()) if (c.getName().equals("androidx.recyclerview.widget.RecyclerView")) return true;
        return false;
    }

    private static Object adapterOf(View rv) {
        try { return rv.getClass().getMethod("getAdapter").invoke(rv); } catch (Throwable t) { return null; }
    }

    /**
     * Main-thread snapshot for the background walk: the adapter's immediate field values,
     * with Collection/Map/Object[] fields shallow-copied here, on the UI thread where the
     * adapter is mutated. The background pass only reads references out of these copies;
     * deeper model lists are iterated under the walk's existing per-branch try/catch, so a
     * list the UI mutates mid-walk aborts that branch for this tick and the next tick
     * re-snapshots. The adapter itself is seeded as seen in {@link #gatherRoots} so a
     * back-reference from a wrapper can never re-expand its live fields off-thread.
     */
    private static List<Object> snapshotRoots(Object adapter) {
        List<Object> roots = new ArrayList<>();
        if (adapter == null) return roots;
        for (Class<?> c = adapter.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : SafeReflect.fields(c)) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive() || f.getType() == String.class) continue;
                Object v;
                try {
                    f.setAccessible(true);
                    v = f.get(adapter);
                } catch (Throwable ignored) {
                    continue;
                }
                if (v == null) continue;
                try {
                    if (v instanceof java.util.Collection<?> col) roots.add(new ArrayList<>(col));
                    else if (v instanceof java.util.Map<?, ?> m) roots.add(new ArrayList<>(m.values()));
                    else if (v instanceof Object[] arr) roots.add(new ArrayList<>(java.util.Arrays.asList(arr)));
                    else roots.add(v);
                } catch (Throwable ignored) { }
            }
        }
        return roots;
    }

    /** Media models reachable from the snapshot roots, nearest first, each once. */
    private static void gatherRoots(List<Object> roots, Object adapter, Set<Object> known, List<Object> out) {
        Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        if (adapter != null) seen.add(adapter);
        java.util.ArrayDeque<Object[]> queue = new java.util.ArrayDeque<>();
        for (Object root : roots) if (root != null) queue.add(new Object[]{root, 1});
        int visited = 0;
        while (!queue.isEmpty() && visited++ < 60_000) {
            Object[] e = queue.poll();
            Object o = e[0];
            int depth = (int) e[1];
            if (o == null || !seen.add(o)) continue;
            String cn = o.getClass().getName();
            if (ps.reso.instaeclipse.utils.core.IgModels.isMedia(o)) { // renamed since 458
                if (known.add(o)) out.add(o);
                continue;
            }
            if (depth >= 7) continue;
            if (o instanceof java.util.Map<?, ?> m) {
                try { for (Object v : m.values()) queue.add(new Object[]{v, depth + 1}); } catch (Throwable ignored) { }
                continue;
            }
            if (o instanceof java.util.Collection<?> col) {
                try { for (Object v : col) queue.add(new Object[]{v, depth + 1}); } catch (Throwable ignored) { }
                continue;
            }
            if (o instanceof Object[] arr) {
                for (Object x : arr) queue.add(new Object[]{x, depth + 1});
                continue;
            }
            if (!(cn.startsWith("X.") || cn.startsWith("com.instagram.") || cn.startsWith("androidx.recyclerview.")
                    || cn.startsWith("kotlinx.coroutines.flow."))) continue;
            for (Class<?> c = o.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field f : SafeReflect.fields(c)) {
                    if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive() || f.getType() == String.class) continue;
                    try {
                        f.setAccessible(true);
                        queue.add(new Object[]{f.get(o), depth + 1});
                    } catch (Throwable ignored) { }
                }
            }
        }
    }

    private static void toast(Activity a, String s) {
        ps.reso.instaeclipse.utils.toast.IeToast.makeText(a, s, Toast.LENGTH_LONG).show();
    }
}
