package ps.reso.instaeclipse.mods.ui;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.WindowInsetsController;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.WeakHashMap;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.utils.feature.FeatureCatalog;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Full screen Home: hides the status bar and the navigation bar while the Home feed is what is in
 * front. A swipe from the edge shows them for a moment (Android's transient bars; immersive
 * sticky on Android 9 and 10). They come back on any other tab, a screen opened over Home (a
 * profile, a story, comments), with the keyboard, in split screen, or when a dialog takes focus.
 *
 * <p>Android APIs and view ids only: the main activity is followed through
 * {@code Instrumentation.callActivityOnResume/Pause}; Home is "in front" when the view under the
 * middle of the screen belongs to the feed list ({@code MainFeedRecyclerView}, a named class, or
 * the {@code android.R.id.list} next to {@code main_feed_action_bar}) and no bottom sheet is open.
 * Checked after drawing, at most a few times a second. The idea is from MyInsta's FullscreenBars.
 */
public final class FullScreenHomeHook {
    static final String KEY = "full_screen_home";
    private static final String TAG = "(InstaEclipse | FullScreenHome): ";
    private static final String MAIN_CLASS = "com.instagram.mainactivity.InstagramMainActivity";
    private static final String MAIN_ALIAS = "com.instagram.android.activity.MainTabActivity";
    /** IMMERSIVE_STICKY | FULLSCREEN | HIDE_NAVIGATION, for Android 9 and 10. */
    @SuppressWarnings("deprecation")
    private static final int LEGACY_FLAGS = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION;

    private static final Map<Activity, Binding> bindings = new WeakHashMap<>();

    public void install() {
        int hooked = 0;
        for (Method m : android.app.Instrumentation.class.getDeclaredMethods()) {
            if (m.getName().equals("callActivityOnResume")) {
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                        if (!(param.args[0] instanceof Activity a) || !isMain(a)) return;
                        Binding b = bindings.get(a);
                        // Always bound (cheap while off), so turning it on from the menu works at once.
                        if (b == null) bindings.put(a, b = new Binding(a));
                        b.start();
                    }
                });
                hooked++;
            } else if (m.getName().equals("callActivityOnPause")) {
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                        if (!(param.args[0] instanceof Activity a)) return;
                        Binding b = bindings.get(a);
                        if (b != null) b.stop();
                    }
                });
                hooked++;
            }
        }
        if (hooked < 2) {
            ModuleLog.line(TAG + "❌ activity callbacks not found");
            FeatureStatusTracker.setMissing("FullScreenHome");
            return;
        }
        FeatureStatusTracker.setHooked("FullScreenHome");
        ModuleLog.line(TAG + "✅ ready");
    }

    private static boolean isMain(Activity a) {
        String cls = a.getClass().getName();
        if (MAIN_CLASS.equals(cls) || MAIN_ALIAS.equals(cls)) return true;
        android.content.ComponentName cn = a.getComponentName();
        return cn != null && MAIN_ALIAS.equals(cn.getClassName());
    }

    private static final class Binding implements ViewTreeObserver.OnPreDrawListener,
            ViewTreeObserver.OnWindowFocusChangeListener {
        final WeakReference<Activity> owner;
        final Rect rect = new Rect();
        final Runnable check = this::evaluate;
        WeakReference<ViewTreeObserver> observer = new WeakReference<>(null);
        boolean resumed, hidden, loggedOn;
        int savedBehavior = -1, savedFlags;
        long lastCheck, lastHide;
        int feedTitleId = -1, sheetId = -1;

        Binding(Activity a) { owner = new WeakReference<>(a); }

        void start() {
            Activity a = owner.get();
            if (a == null || resumed) return;
            resumed = true;
            View decor = a.getWindow().getDecorView();
            ViewTreeObserver vto = decor.getViewTreeObserver();
            vto.addOnPreDrawListener(this);
            vto.addOnWindowFocusChangeListener(this);
            observer = new WeakReference<>(vto);
            decor.post(check);
        }

        void stop() {
            resumed = false;
            ViewTreeObserver vto = observer.get();
            if (vto != null && vto.isAlive()) {
                vto.removeOnPreDrawListener(this);
                vto.removeOnWindowFocusChangeListener(this);
            }
            observer.clear();
            Activity a = owner.get();
            if (a != null) a.getWindow().getDecorView().removeCallbacks(check);
            restore();
        }

        @Override
        public boolean onPreDraw() {
            Activity a = owner.get();
            if (a == null || (!hidden && !FeatureCatalog.on(KEY))) return true;
            View decor = a.getWindow().getDecorView();
            long now = SystemClock.uptimeMillis();
            decor.removeCallbacks(check);
            // A check now and then while things move, and one once they have settled.
            if (now - lastCheck >= 250) decor.post(check);
            else decor.postDelayed(check, 120);
            return true;
        }

        @Override
        public void onWindowFocusChanged(boolean hasFocus) {
            Activity a = owner.get();
            if (a != null) a.getWindow().getDecorView().post(check);
        }

        void evaluate() {
            lastCheck = SystemClock.uptimeMillis();
            Activity a = owner.get();
            if (a == null) return;
            try {
                View decor = a.getWindow().getDecorView();
                boolean want = resumed && FeatureCatalog.on(KEY) && decor.hasWindowFocus()
                        && !a.isInMultiWindowMode()
                        && !keyboard(decor) && homeInFront(a, decor);
                if (want) {
                    if (!hidden || (barsVisible(decor) && lastCheck - lastHide > 800)) hide(a, decor);
                } else if (hidden) {
                    restore();
                }
            } catch (Throwable t) {
                ModuleLog.line(TAG + "check failed: " + t);
                restore();
            }
        }

        @SuppressWarnings("deprecation")
        void hide(Activity a, View decor) {
            lastHide = SystemClock.uptimeMillis();
            if (Build.VERSION.SDK_INT >= 30) {
                WindowInsetsController c = a.getWindow().getInsetsController();
                if (c == null) return;
                if (!hidden) savedBehavior = c.getSystemBarsBehavior();
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                c.hide(WindowInsets.Type.systemBars());
            } else {
                if (!hidden) savedFlags = decor.getSystemUiVisibility();
                decor.setSystemUiVisibility(decor.getSystemUiVisibility() | LEGACY_FLAGS);
            }
            if (!hidden && !loggedOn) {
                loggedOn = true;
                ModuleLog.line(TAG + "bars hidden on Home");
            }
            hidden = true;
        }

        @SuppressWarnings("deprecation")
        void restore() {
            if (!hidden) return;
            hidden = false;
            Activity a = owner.get();
            if (a == null) return;
            try {
                View decor = a.getWindow().getDecorView();
                if (Build.VERSION.SDK_INT >= 30) {
                    WindowInsetsController c = a.getWindow().getInsetsController();
                    if (c == null) return;
                    c.show(WindowInsets.Type.systemBars());
                    if (savedBehavior >= 0) c.setSystemBarsBehavior(savedBehavior);
                } else {
                    int now = decor.getSystemUiVisibility();
                    decor.setSystemUiVisibility((now & ~LEGACY_FLAGS) | (savedFlags & LEGACY_FLAGS));
                }
            } catch (Throwable t) {
                ModuleLog.line(TAG + "restore failed: " + t);
            }
        }

        /** True when Instagram (or the system) brought the bars back for good while Home is in front. */
        @SuppressWarnings("deprecation")
        boolean barsVisible(View decor) {
            if (Build.VERSION.SDK_INT >= 30) {
                WindowInsets in = decor.getRootWindowInsets();
                return in != null && (in.isVisible(WindowInsets.Type.statusBars())
                        || in.isVisible(WindowInsets.Type.navigationBars()));
            }
            return (decor.getSystemUiVisibility() & LEGACY_FLAGS) != LEGACY_FLAGS;
        }

        boolean keyboard(View decor) {
            if (Build.VERSION.SDK_INT >= 30) {
                WindowInsets in = decor.getRootWindowInsets();
                return in != null && in.isVisible(WindowInsets.Type.ime());
            }
            decor.getWindowVisibleDisplayFrame(rect);
            int covered = decor.getHeight() - rect.bottom;
            return covered > decor.getResources().getDisplayMetrics().density * 120;
        }

        /** The Home feed is the visible tab and nothing is open over it. */
        @SuppressLint("DiscouragedApi")
        boolean homeInFront(Activity a, View decor) {
            if (!(decor instanceof ViewGroup root) || root.getWidth() == 0) return false;
            String pkg = a.getPackageName();
            if (feedTitleId == -1) feedTitleId = a.getResources().getIdentifier("main_feed_action_bar", "id", pkg);
            if (sheetId == -1) sheetId = a.getResources().getIdentifier("bottom_sheet_container_view", "id", pkg);
            if (sheetId != 0 && shown(root, sheetId)) return false;
            View top = BackLeavesHomeHook.topViewAt(root, root.getWidth() / 2, (int) (root.getHeight() * 0.45f));
            for (View v = top; v != null; v = v.getParent() instanceof View p ? p : null) {
                boolean feedList = v.getClass().getName().endsWith("MainFeedRecyclerView")
                        || (v.getId() == android.R.id.list && nearFeedTitle(v));
                if (!feedList) continue;
                // The Home page must be the one on screen, not one sliding out of the tab pager.
                return v.getGlobalVisibleRect(rect) && rect.width() > root.getWidth() * 3 / 4;
            }
            return false;
        }

        /** The list shares a page with the Home title bar. */
        boolean nearFeedTitle(View list) {
            if (feedTitleId == 0) return false;
            View v = list;
            for (int i = 0; i < 4 && v.getParent() instanceof View p; i++) {
                v = p;
                if (v.findViewById(feedTitleId) != null) return true;
            }
            return false;
        }

        static boolean shown(ViewGroup group, int id) {
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                // Nothing under a hidden view can be shown: don't walk those parts of the window.
                if (child.getVisibility() != View.VISIBLE) continue;
                if (child.getId() == id && child.isShown() && child.getHeight() > 0) return true;
                if (child instanceof ViewGroup g && shown(g, id)) return true;
            }
            return false;
        }
    }
}
