package ps.reso.instaeclipse.mods.extras;

import android.annotation.SuppressLint;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.ClassMatcher;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.mods.feed.FeedRefreshConfirmHook;
import ps.reso.instaeclipse.utils.core.DexKitCache;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;
import ps.reso.instaeclipse.utils.core.JitGuard;
import ps.reso.instaeclipse.utils.feature.FeatureCatalog;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Feed gesture switches. Each part is found and hooked on its own, so one that is missing in an
 * Instagram version only turns that switch off.
 * <ul>
 *   <li>Pull to refresh: Home and Explore refresh through RefreshableNestedScrollingParent (a named
 *   class) that starts a pull in onStartNestedScroll; Reels through ClipsSwipeRefreshLayout (named,
 *   an androidx SwipeRefreshLayout) via onInterceptTouchEvent and onStartNestedScroll. On those
 *   screens the pull is refused, so the list just scrolls.</li>
 *   <li>Swipes between tabs: the main tab pager's inner RecyclerView (id
 *   swipeable_nav_view_pager_inner_recycler_view, parent swipeable_tab_view_pager) gets no touches
 *   from RecyclerView.onInterceptTouchEvent/onTouchEvent. The swipe to Direct handled by
 *   SwipeNavigationContainer is held in {@link SwipeToCameraHook}.</li>
 *   <li>Pinch to zoom: the feed post gesture listener (a GestureDetector listener that logs
 *   "video_placeholder_click") starts the zoom from its scale callbacks; they answer false.</li>
 *   <li>Hold to preview: the grid peek controllers (PeekMediaControllerImpl and
 *   GridQuickPreviewControllerImpl) get every grid touch through one
 *   boolean (MotionEvent, View, ?, String mediaId, int position) method; it is skipped, so the
 *   long press never opens the preview while the grid's own tap still opens the post.</li>
 *   <li>Home re-tap: MainFeedFragment.scrollToTopWithReason(reason) (found by its trace string) is
 *   skipped for the HOME_PRESS reason.</li>
 * </ul>
 * MyInsta's gesture controls showed which spots to use; the hooks here are written for IG 459.
 */
public final class FeedGesturesHook {

    private static final String TAG = "(InstaEclipse | FeedGestures): ";

    static final String K_PULL = "disable_pull_to_refresh";
    static final String K_TABS = "disable_swipe_to_navigate";
    static final String K_PINCH = "disable_pinch_zoom";
    static final String K_PEEK = "disable_long_press_preview";
    static final String K_RETAP = "disable_home_retap_refresh";

    private static final String RNSP = "com.instagram.ui.widget.refresh.RefreshableNestedScrollingParent";
    private static final String CLIPS_REFRESH = "instagram.features.clips.viewer.ui.ClipsSwipeRefreshLayout";
    private static final String RECYCLER = "androidx.recyclerview.widget.RecyclerView";

    private static final Map<String, Integer> ids = new ConcurrentHashMap<>();

    public void install(DexKitBridge bridge, ClassLoader cl) {
        try { installPullRefresh(cl); } catch (Throwable t) { fail("PullToRefresh", t); }
        try { installTabSwipe(cl); } catch (Throwable t) { fail("SwipeNavigate", t); }
        try { installPinch(bridge, cl); } catch (Throwable t) { fail("PinchZoom", t); }
        try { installPeek(bridge, cl); } catch (Throwable t) { fail("HoldPreview", t); }
        try { installHomeRetap(bridge, cl); } catch (Throwable t) { fail("HomeRetap", t); }
    }

    private static void fail(String status, Throwable t) {
        FeatureStatusTracker.setMissing(status);
        ModuleLog.line(TAG + "❌ " + status + ": " + t);
    }

    // ---- 1. pull to refresh ----

    private void installPullRefresh(ClassLoader cl) {
        int n = 0;
        try {
            Class<?> rnsp = cl.loadClass(RNSP);
            XposedBridge.hookMethod(rnsp.getMethod("onStartNestedScroll", View.class, View.class, int.class), new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) { JitGuard.tick(param.method);
                    if (!FeatureCatalog.on(K_PULL)) return;
                    View v = (View) param.thisObject;
                    if (FeedRefreshConfirmHook.isHomeFeed(v) || FeedRefreshConfirmHook.isExplore(v)) {
                        param.setResult(false);
                        logOnce("pull blocked on " + (FeedRefreshConfirmHook.isHomeFeed(v) ? "Home" : "Explore"));
                    }
                }
            });
            n++;
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ Home/Explore refresh: " + t);
        }
        try {
            final Class<?> clips = cl.loadClass(CLIPS_REFRESH);
            XC_MethodHook refuse = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) { JitGuard.tick(param.method);
                    if (FeatureCatalog.on(K_PULL) && clips.isInstance(param.thisObject)) {
                        param.setResult(false);
                        if (!param.method.getName().equals("onTouchEvent")) logOnce("pull blocked on Reels");
                    }
                }
            };
            XposedBridge.hookMethod(clips.getDeclaredMethod("onInterceptTouchEvent", MotionEvent.class), refuse);
            XposedBridge.hookMethod(clips.getDeclaredMethod("onTouchEvent", MotionEvent.class), refuse);
            // The nested pull (the Reels pager overscrolling at the top) starts in the
            // SwipeRefreshLayout superclass: the framework 3-arg onStartNestedScroll and the
            // renamed androidx 4-arg (child, target, axes, type) one.
            XposedBridge.hookMethod(clips.getMethod("onStartNestedScroll", View.class, View.class, int.class), refuse);
            for (Class<?> c = clips.getSuperclass(); c != null && c != android.view.ViewGroup.class; c = c.getSuperclass()) {
                for (Method m : c.getDeclaredMethods()) {
                    Class<?>[] p = m.getParameterTypes();
                    if (m.getReturnType() == boolean.class && p.length == 4 && p[0] == View.class && p[1] == View.class
                            && p[2] == int.class && p[3] == int.class && !Modifier.isAbstract(m.getModifiers())) {
                        XposedBridge.hookMethod(m, refuse);
                    }
                }
            }
            n++;
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ Reels refresh: " + t);
        }
        if (n > 0) {
            FeatureStatusTracker.setHooked("PullToRefresh");
            ModuleLog.line(TAG + "✅ pull to refresh (" + n + "/2)");
        } else {
            FeatureStatusTracker.setMissing("PullToRefresh");
        }
    }

    // ---- 3. swipes between tabs ----

    private void installTabSwipe(ClassLoader cl) throws Throwable {
        Class<?> recycler = cl.loadClass(RECYCLER);
        XC_MethodHook gate = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) { JitGuard.tick(param.method);
                if (!FeatureCatalog.on(K_TABS)) return;
                View self = (View) param.thisObject;
                if (isTabPager(self)) {
                    param.setResult(false);
                    logOnce("tab swipe blocked");
                }
            }
        };
        // ViewPager2's inner RecyclerView overrides both and calls these only while swiping is on.
        XposedBridge.hookMethod(recycler.getDeclaredMethod("onInterceptTouchEvent", MotionEvent.class), gate);
        XposedBridge.hookMethod(recycler.getDeclaredMethod("onTouchEvent", MotionEvent.class), gate);
        FeatureStatusTracker.setHooked("SwipeNavigate");
        ModuleLog.line(TAG + "✅ tab pager swipe gate");
    }

    private static boolean isTabPager(View v) {
        int self = v.getId();
        if (self == View.NO_ID) return false;
        int inner = id(v, "swipeable_nav_view_pager_inner_recycler_view");
        if (inner != 0 && self == inner) return true;
        int pager = id(v, "swipeable_tab_view_pager");
        return pager != 0 && v.getParent() instanceof View p && p.getId() == pager;
    }

    // ---- 5. pinch to zoom ----

    private void installPinch(DexKitBridge bridge, ClassLoader cl) {
        List<Method> scale = DexKitCache.methods("Gest_FeedPinch", cl, () -> {
            List<Method> out = new ArrayList<>();
            for (MethodData md : ExtrasLookup.byStrings(bridge, "video_placeholder_click")) {
                Class<?> owner;
                try {
                    owner = md.getMethodInstance(cl).getDeclaringClass();
                } catch (Throwable ignored) {
                    continue;
                }
                if (owner.getSuperclass() != android.view.GestureDetector.SimpleOnGestureListener.class) continue;
                for (Method m : owner.getDeclaredMethods()) {
                    Class<?>[] p = m.getParameterTypes();
                    if (m.getReturnType() == boolean.class && p.length == 1
                            && ScaleGestureDetector.OnScaleGestureListener.class.isAssignableFrom(p[0])
                            && !out.contains(m)) {
                        out.add(m);
                    }
                }
            }
            return out;
        });
        if (scale.isEmpty()) {
            FeatureStatusTracker.setMissing("PinchZoom");
            ModuleLog.line(TAG + "❌ feed pinch listener not found");
            return;
        }
        XC_MethodHook no = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) { JitGuard.tick(param.method);
                if (FeatureCatalog.on(K_PINCH)) {
                    param.setResult(false);
                    logOnce("feed pinch blocked");
                }
            }
        };
        for (Method m : scale) XposedBridge.hookMethod(m, no);
        FeatureStatusTracker.setHooked("PinchZoom");
        ModuleLog.line(TAG + "✅ pinch zoom: " + describe(scale));
    }

    // ---- 6. hold to preview ----

    private void installPeek(DexKitBridge bridge, ClassLoader cl) {
        List<Method> peek = DexKitCache.methods("Gest_GridPeek", cl, () -> {
            List<Method> out = new ArrayList<>();
            for (MethodData md : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                    .returnType("boolean")
                    .paramTypes("android.view.MotionEvent", "android.view.View", null, "java.lang.String", "int")
                    .declaredClass(ClassMatcher.create().addInterface("android.view.View$OnTouchListener"))))) {
                try {
                    Method m = md.getMethodInstance(cl);
                    if (!Modifier.isAbstract(m.getModifiers())) out.add(m);
                } catch (Throwable ignored) {}
            }
            return out;
        });
        if (peek.isEmpty()) {
            FeatureStatusTracker.setMissing("HoldPreview");
            ModuleLog.line(TAG + "❌ grid peek controller not found");
            return;
        }
        XC_MethodHook skip = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) { JitGuard.tick(param.method);
                if (FeatureCatalog.on(K_PEEK)) {
                    param.setResult(false); // not consumed: the grid cell's own tap still runs
                    if (param.args[0] instanceof MotionEvent ev && ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                        logOnce("grid preview skipped");
                    }
                }
            }
        };
        for (Method m : peek) XposedBridge.hookMethod(m, skip);
        FeatureStatusTracker.setHooked("HoldPreview");
        ModuleLog.line(TAG + "✅ hold to preview: " + describe(peek));
    }

    // ---- 7. Home re-tap ----

    private void installHomeRetap(DexKitBridge bridge, ClassLoader cl) {
        List<Method> scroll = DexKitCache.methods("Gest_HomeRetap", cl, () -> {
            List<Method> out = new ArrayList<>();
            for (MethodData md : ExtrasLookup.byStrings(bridge, "MainFeedFragment.scrollToTopWithReason.")) {
                try {
                    Method m = md.getMethodInstance(cl);
                    Class<?>[] p = m.getParameterTypes();
                    if (p.length == 1 && p[0].isEnum() && !out.contains(m)) out.add(m);
                } catch (Throwable ignored) {}
            }
            return out;
        });
        if (scroll.isEmpty()) {
            FeatureStatusTracker.setMissing("HomeRetap");
            ModuleLog.line(TAG + "❌ Home scroll-to-top not found");
            return;
        }
        XC_MethodHook skip = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) { JitGuard.tick(param.method);
                if (FeatureCatalog.on(K_RETAP) && param.args[0] instanceof Enum<?> reason
                        && "HOME_PRESS".equals(reason.name())) {
                    param.setResult(null);
                    logOnce("Home re-tap kept in place");
                }
            }
        };
        for (Method m : scroll) XposedBridge.hookMethod(m, skip);
        FeatureStatusTracker.setHooked("HomeRetap");
        ModuleLog.line(TAG + "✅ Home re-tap: " + describe(scroll));
    }

    // ---- helpers ----

    @SuppressLint("DiscouragedApi")
    static int id(View v, String name) {
        Integer cached = ids.get(name);
        if (cached != null) return cached;
        int id = v.getResources().getIdentifier(name, "id", v.getContext().getPackageName());
        ids.put(name, id);
        return id;
    }

    private static final java.util.Set<String> logged = ConcurrentHashMap.newKeySet();

    /** One log line per kind per process, so a blocked gesture shows up without flooding the log. */
    static void logOnce(String what) {
        if (logged.add(what)) ModuleLog.line(TAG + what);
    }

    private static String describe(List<Method> methods) {
        StringBuilder sb = new StringBuilder();
        for (Method m : methods) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(m.getDeclaringClass().getName()).append('.').append(m.getName());
        }
        return sb.toString();
    }
}
