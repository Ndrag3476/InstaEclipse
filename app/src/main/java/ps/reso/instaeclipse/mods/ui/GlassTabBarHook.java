package ps.reso.instaeclipse.mods.ui;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RecordingCanvas;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.os.Build;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowInsets;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine;
import ps.reso.instaeclipse.mods.ui.theme.IgThemeEngine;
import ps.reso.instaeclipse.utils.core.DexKitCache;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;
import ps.reso.instaeclipse.utils.core.JitGuard;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Glass navigation bar (#281): a customizable floating/docked Liquid Glass navigation bar driven
 * by the global {@link GlassConfig} and {@link GlassLook} system.
 *
 * <p>Supports all four glass materials (Liquid, Frosted, Clear, Solid), adaptive navigation modes
 * (Adaptive scroll-compact, Always Expanded, Always Compact, Classic docked), Top and Bottom
 * positioning, full optical controls (blur, refraction, depth, chromatic aberration, vibrancy,
 * tint, edge highlights, glass glow, floating shadows), and spring-animated liquid selection
 * lenses — all updating in real time.
 */
public final class GlassTabBarHook {
    private static final String TAG = "(InstaEclipse | GlassTabBar) ";
    private static final String MAIN_ACTIVITY = "com.instagram.mainactivity.InstagramMainActivity";
    private static final String SESSION = "com.instagram.common.session.UserSession";
    private static final String CACHE_GATE = "GlassTabBarGate";
    private static final String CACHE_APPLY = "GlassTabBarApply";

    private static int tabBarId = 0;
    private static int tabBarShadowId = 0;
    private static int homeActionBarOuterId = 0;
    private static int homeActionBarTitleId = 0;
    private static int sharedActionBarId = 0;
    private static int exploreActionBarId = 0;
    private static int profileActionBarId = 0;
    private static int clipsActionBarId = 0;
    private static boolean idsResolved;
    private static volatile boolean pillHooked;
    private static Class<?> pillClass;
    private static List<Field> pillPaints;

    private static final Set<View> watchedBars = Collections.newSetFromMap(new WeakHashMap<>());
    private static final Map<View, Glass> glassByBar = new WeakHashMap<>();
    private static final Map<View, NavController> navByBar = new WeakHashMap<>();

    // ---------------------------------------------------------------------------------------------
    // 1) The floating tab bar gate
    // ---------------------------------------------------------------------------------------------

    private static boolean gateHooked;

    /** Edge to edge needs the floating bar too: only then do pages run under it. */
    private static boolean floating() { return FeatureFlags.glassTabBar || FeatureFlags.edgeToEdge; }

    public static void installEarly(ClassLoader cl) {
        hookTextureVideo(cl);
        if (!floating() || !DexKitCache.isCacheValid()) return;
        try {
            Method gate = DexKitCache.loadMethod(CACHE_GATE, cl);
            if (gate != null) hookGate(gate);
            Method apply = DexKitCache.loadMethod(CACHE_APPLY, cl);
            if (apply != null) hookApply(apply);
        } catch (Throwable t) {
            ModuleLog.line(TAG + "early: " + t);
        }
    }

    private static boolean textureHooked;

    /**
     * On real phones Instagram plays Reels in a SurfaceView, which no view can blur: the glass bar
     * over a reel could only draw a flat frost. Instagram has its own switch to use a TextureView
     * instead (what it does on emulators); turn it on while the glass bar floats over Reels so the
     * bar's blur sees the video. Android 12+ only, where the blur exists.
     */
    private static synchronized void hookTextureVideo(ClassLoader cl) {
        if (textureHooked || Build.VERSION.SDK_INT < 31) return;
        if (!FeatureFlags.glassTabBar || !FeatureFlags.glassReelsBehind) return;
        textureHooked = true;
        int n = 0;
        for (String name : new String[]{"com.instagram.ui.simplevideolayout.SimpleVideoLayout",
                "com.instagram.ui.widget.framelayout.MediaFrameLayout"}) {
            try {
                Method m = Class.forName(name, false, cl).getDeclaredMethod("getEnforceTextureView");
                if (m.getReturnType() != boolean.class) continue;
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!FeatureFlags.glassTabBar || !FeatureFlags.glassReelsBehind) return;
                        param.setResult(true);
                        if (!loggedTextureAsk) {
                            loggedTextureAsk = true;
                            ModuleLog.line(TAG + "texture video asked by " + param.thisObject.getClass().getSimpleName());
                        }
                    }
                });
                n++;
            } catch (Throwable t) {
                ModuleLog.line(TAG + "texture video: " + name + " " + t.getClass().getSimpleName());
            }
        }
        if (n > 0) ModuleLog.line(TAG + "✅ videos play in a TextureView so the glass bar can blur them (" + n + " hooks)");
    }

    private static boolean loggedTextureAsk;

    private static synchronized void hookGate(Method gate) {
        if (gateHooked) return;
        gateHooked = true;
        XposedBridge.hookMethod(gate, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                JitGuard.tick(param.method);
                if (floating()) param.setResult(true);
            }
        });
        for (Method m : gate.getDeclaringClass().getDeclaredMethods()) {
            Class<?>[] p = m.getParameterTypes();
            if (!Modifier.isStatic(m.getModifiers()) || m.getReturnType() != int.class
                    || p.length != 2 || p[0] != Context.class || p[1] != gate.getParameterTypes()[0]) continue;
            XposedBridge.hookMethod(m, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    JitGuard.tick(param.method);
                    if (param.getResult() instanceof Integer i && i > 0)
                        param.setResult(i + EdgeToEdgeHook.navigationHeight());
                }
            });
        }
        ModuleLog.line(TAG + "✅ floating gate " + gate.getDeclaringClass().getName() + "." + gate.getName());
    }

    public void install(DexKitBridge bridge, ClassLoader cl) {
        if (!floating() && !DexKitCache.isCacheValid()) return;
        try {
            Method gate = null;
            if (DexKitCache.isCacheValid()) gate = DexKitCache.loadMethod(CACHE_GATE, cl);
            if (gate == null) {
                gate = findGate(bridge, cl);
                if (gate != null) DexKitCache.saveMethod(CACHE_GATE, gate);
            }
            if (gate == null) {
                FeatureStatusTracker.setMissing("GlassTabBar", "Floating tab bar switch not found");
                return;
            }
            if (!floating()) return;
            hookGate(gate);
            Method apply = DexKitCache.loadMethod(CACHE_APPLY, cl);
            if (apply == null) {
                apply = findApply(bridge, cl);
                if (apply != null) DexKitCache.saveMethod(CACHE_APPLY, apply);
            }
            if (apply != null) hookApply(apply);
            if (FeatureFlags.glassTabBar) FeatureStatusTracker.setHooked("GlassTabBar");
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ " + t);
        }
    }

    private static Method findApply(DexKitBridge bridge, ClassLoader cl) {
        for (MethodData md : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                .usingStrings("MainTabUtil.applyTabBarStyle")))) {
            Method m;
            try { m = md.getMethodInstance(cl); } catch (Throwable t) { continue; }
            Class<?>[] p = m.getParameterTypes();
            if (p.length == 3 && Activity.class.isAssignableFrom(p[0]) && p[2].isEnum()) return m;
        }
        return null;
    }

    private static boolean applyHooked;
    private static final Set<String> stylesSeen = Collections.synchronizedSet(new java.util.HashSet<>());

    private static synchronized void hookApply(Method apply) {
        if (applyHooked) return;
        Class<?> style = apply.getParameterTypes()[2];
        Field current = null;
        for (Field f : apply.getDeclaringClass().getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers()) && !Modifier.isFinal(f.getModifiers()) && f.getType() == style) {
                current = f;
                break;
            }
        }
        if (current == null) {
            ModuleLog.line(TAG + "⚠️ apply: style field not found");
            return;
        }
        applyHooked = true;
        current.setAccessible(true);
        final Field styleField = current;
        XposedBridge.hookMethod(apply, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                JitGuard.tick(param.method);
                try {
                    Object asked = param.args[2], app = styleField.get(null);
                    if (!(asked instanceof Enum<?> a) || !(app instanceof Enum<?> g)) return;
                    String pair = a.name() + ">" + g.name();
                    if (stylesSeen.add(pair)) ModuleLog.line(TAG + "style asked " + pair);
                    if (!behind()) {
                        if ("FLOATING".equals(a.name())) {
                            Object fixed = fixedInFloating(a.getDeclaringClass());
                            if (fixed != null) param.args[2] = fixed;
                        }
                        return;
                    }
                    if (!FeatureFlags.glassReelsBehind) return;
                    if (a.name().startsWith("FIXED") && "FLOATING".equals(g.name())) param.args[2] = app;
                } catch (Throwable ignored) {}
            }
        });
        ModuleLog.line(TAG + "✅ floating on Reels " + apply.getDeclaringClass().getName() + "." + apply.getName());
    }

    static boolean behind() { return FeatureFlags.glassTabBar && FeatureFlags.floatingTabBar; }

    static boolean isTopPosition() {
        return FeatureFlags.glassTabBar && GlassConfig.current().navPosition == GlassConfig.NavPosition.TOP;
    }

    private static Object fixedStyle;
    private static boolean fixedStyleLooked;

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object fixedInFloating(Class<?> style) {
        if (fixedStyleLooked) return fixedStyle;
        fixedStyleLooked = true;
        for (String name : new String[]{"FIXED_IN_FLOATING_POSITION", "FIXED"}) {
            try {
                fixedStyle = Enum.valueOf((Class) style, name);
                ModuleLog.line(TAG + "pages end above the bar: " + name);
                return fixedStyle;
            } catch (Throwable ignored) {}
        }
        return null;
    }

    private static Method findGate(DexKitBridge bridge, ClassLoader cl) throws Throwable {
        Method apply = findApply(bridge, cl);
        if (apply == null) {
            ModuleLog.line(TAG + "❌ MainTabUtil.applyTabBarStyle not found");
            return null;
        }
        Class<?> util = apply.getDeclaringClass();
        Class<?> style = apply.getParameterTypes()[2];
        Field styleField = null;
        for (Field f : util.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers()) && !Modifier.isFinal(f.getModifiers()) && f.getType() == style) {
                styleField = f;
                break;
            }
        }
        if (styleField == null) {
            ModuleLog.line(TAG + "❌ style field not found in " + util.getName());
            return null;
        }
        String fieldDesc = "L" + util.getName().replace('.', '/') + ";->" + styleField.getName()
                + ":L" + style.getName().replace('.', '/') + ";";
        Class<?> session = cl.loadClass(SESSION);
        Set<Method> gates = new LinkedHashSet<>();
        java.util.Map<String, MethodData> callers = new java.util.LinkedHashMap<>();
        for (MethodData md : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                .declaredClass(MAIN_ACTIVITY).addUsingField(fieldDesc)))) callers.put(md.getDescriptor(), md);
        if (callers.isEmpty()) {
            for (Method setter : util.getDeclaredMethods()) {
                Class<?>[] p = setter.getParameterTypes();
                if (!Modifier.isStatic(setter.getModifiers()) || p.length != 3 || p[2] != style
                        || !Activity.class.isAssignableFrom(p[0]) || p[1] != session) continue;
                for (MethodData md : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                        .declaredClass(MAIN_ACTIVITY).addInvoke(MethodMatcher.create().declaredClass(util.getName())
                                .name(setter.getName()).paramTypes(p))))) callers.put(md.getDescriptor(), md);
            }
        }
        for (MethodData caller : callers.values()) {
            for (MethodData inv : caller.getInvokes()) {
                if (!inv.isMethod()) continue;
                Method m;
                try { m = inv.getMethodInstance(cl); } catch (Throwable t) { continue; }
                Class<?>[] p = m.getParameterTypes();
                if (!Modifier.isStatic(m.getModifiers()) || m.getReturnType() != boolean.class
                        || p.length != 1 || p[0] != session) continue;
                if (hasInsetSibling(m.getDeclaringClass(), session)) gates.add(m);
            }
        }
        if (gates.size() != 1) {
            ModuleLog.line(TAG + "❌ floating gate candidates: " + gates);
            if (!gates.isEmpty()) FeatureStatusTracker.setBroken("GlassTabBar", "more than one match in this Instagram version");
            return null;
        }
        return gates.iterator().next();
    }

    private static boolean hasInsetSibling(Class<?> c, Class<?> session) {
        for (Method m : c.getDeclaredMethods()) {
            Class<?>[] p = m.getParameterTypes();
            if (Modifier.isStatic(m.getModifiers()) && m.getReturnType() == int.class
                    && p.length == 2 && p[0] == Context.class && p[1] == session) return true;
        }
        return false;
    }

    // ---------------------------------------------------------------------------------------------
    // 2) Live Navigation Layout Controller (Adaptive / Expanded / Compact / Classic + Top / Bottom)
    // ---------------------------------------------------------------------------------------------

    private static final class NavController {
        private final WeakReference<View> barRef;
        private final float density;
        private float compactProgress;
        private boolean adaptiveCompact;
        private float scrollAccum;
        private WeakReference<View> scrollAnchor = new WeakReference<>(null);
        private int anchorTop;
        private WeakReference<ViewGroup> activeList = new WeakReference<>(null);
        private long listSearchedAt;
        private long lastStepMs;
        private float savedZ = Float.NaN;
        private boolean appliedTopZ;
        private boolean hidShadow;
        private float savedShadowAlpha = 1f;
        private WeakReference<View> shiftedTopBar = new WeakReference<>(null);
        private float shiftedTopBarDelta;
        private float shiftedTopBarSetTo;
        private final int[] loc = new int[2];
        // applyNow() runs on every frame of the window: keep what it looks up between frames.
        private WeakReference<View> shadowRef = new WeakReference<>(null);
        private long shadowSearchedAt;
        private WeakReference<View> topBarRef = new WeakReference<>(null);
        private long topBarSearchedAt;

        NavController(View bar) {
            this.barRef = new WeakReference<>(bar);
            this.density = bar.getResources().getDisplayMetrics().density;
        }

        void onTabChanged() {
            adaptiveCompact = false;
            scrollAccum = 0f;
            activeList = new WeakReference<>(null);
            scrollAnchor = new WeakReference<>(null);
            listSearchedAt = 0;
            topBarSearchedAt = 0;
            applyNow();
        }

        private boolean adaptiveOn(View bar) {
            return bar != null && FeatureFlags.glassTabBar && bar.isShown()
                    && GlassConfig.current().navMode == GlassConfig.NavMode.ADAPTIVE;
        }

        // Finger drags drive Adaptive on every page: Compose lists (DM inbox on 459+), the Reels
        // pager and Litho pages don't report View scrolls, and a finger works the same on all of
        // them. View scrolls only take over after the finger lifts, to follow a fling.
        private boolean touching, gestureIgnored, gestureVertical;
        private float downX, downY, lastY;
        private int touchSlop;

        void onTouch(Activity a, MotionEvent ev) {
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                View bar = barRef.get();
                touching = adaptiveOn(bar) && a.getWindow() != null && bar.getRootView() == a.getWindow().peekDecorView();
                if (!touching) return;
                if (touchSlop == 0) touchSlop = ViewConfiguration.get(bar.getContext()).getScaledTouchSlop();
                downX = ev.getRawX();
                downY = lastY = ev.getRawY();
                gestureVertical = false;
                bar.getLocationOnScreen(loc);
                // A touch on the bar itself is a tab tap, not a scroll.
                gestureIgnored = downY >= loc[1] && downY <= loc[1] + bar.getHeight() * bar.getScaleY();
                if (!gestureIgnored) notePage(bar);
                return;
            }
            if (!touching) return;
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                touching = false;
                return;
            }
            if (action == MotionEvent.ACTION_POINTER_DOWN) { gestureIgnored = true; return; }
            if (action != MotionEvent.ACTION_MOVE || gestureIgnored) return;
            float x = ev.getRawX(), y = ev.getRawY();
            if (!gestureVertical) {
                float ax = Math.abs(x - downX), ay = Math.abs(y - downY);
                if (ax < touchSlop && ay < touchSlop) return;
                if (ax > ay) { gestureIgnored = true; return; } // sideways: story tray, pager, swipe to DMs
                gestureVertical = true;
                lastY = y;
                return;
            }
            float dy = lastY - y; // finger up = content scrolls down
            lastY = y;
            accumulate(barRef.get(), dy);
        }

        void onScroll() {
            View bar = barRef.get();
            if (!adaptiveOn(bar)) return;

            ViewGroup list = findActiveList(bar);
            if (list == null || list.getChildCount() == 0) return;

            View anchor = scrollAnchor.get();
            if (anchor == null || anchor.getParent() != list || !anchor.isShown()) {
                anchor = list.getChildAt(list.getChildCount() / 2);
                scrollAnchor = new WeakReference<>(anchor);
                anchorTop = anchor != null ? anchor.getTop() : 0;
                return;
            }
            int nowTop = anchor.getTop();
            int dy = anchorTop - nowTop; // >0 = scrolling down, <0 = scrolling up
            anchorTop = nowTop;
            if (touching) return; // the finger already counted this move
            if (dy == 0 || Math.abs(dy) > Math.round(280f * density)) return;
            accumulate(bar, dy);
        }

        private void accumulate(View bar, float dy) {
            if (bar == null || dy == 0f) return;
            if ((scrollAccum > 0 && dy < 0) || (scrollAccum < 0 && dy > 0)) {
                scrollAccum = dy;
            } else {
                scrollAccum += dy;
            }
            float downThreshold = 20f * density;
            float upThreshold = -14f * density;
            if (!adaptiveCompact && scrollAccum > downThreshold) {
                adaptiveCompact = true;
                scrollAccum = 0f;
                bar.postInvalidateOnAnimation();
            } else if (adaptiveCompact && scrollAccum < upThreshold) {
                adaptiveCompact = false;
                scrollAccum = 0f;
                bar.postInvalidateOnAnimation();
            }
        }

        private int loggedTab = Integer.MIN_VALUE;
        private Class<?> loggedList;

        /** One log line per page the bar follows: the tab and which list (or touch only). */
        private void notePage(View bar) {
            int tab = bar instanceof ViewGroup g ? g.indexOfChild(selectedTab(g)) : -1;
            ViewGroup list = findActiveList(bar);
            Class<?> kind = list == null ? null : list.getClass();
            if (tab == loggedTab && kind == loggedList) return;
            loggedTab = tab;
            loggedList = kind;
            ModuleLog.line(TAG + "adaptive nav on tab " + tab + " via touch"
                    + (kind == null ? "" : " + list " + kind.getSimpleName()));
        }

        private static int recyclerViewId = -1;

        private ViewGroup findActiveList(View bar) {
            ViewGroup cached = activeList.get();
            if (cached != null && cached.isAttachedToWindow() && cached.isShown() && cached.getChildCount() > 0) {
                return cached;
            }
            long now = SystemClock.uptimeMillis();
            if (now - listSearchedAt < 250) return null;
            listSearchedAt = now;
            View root = bar.getRootView();
            if (root == null) return null;
            if (recyclerViewId == -1) {
                recyclerViewId = bar.getResources().getIdentifier("recycler_view", "id", bar.getContext().getPackageName());
            }
            // findViewById stops at the first match, which is often Home's feed kept behind the
            // current tab: walk to the list that is actually on screen instead.
            int rootW = root.getWidth();
            View list = findOnScreenList(root, android.R.id.list, rootW);
            if (list == null && recyclerViewId != 0) list = findOnScreenList(root, recyclerViewId, rootW);
            if (list == null && reelPagerId != 0) {
                View pager = findOnScreenById(root, reelPagerId, rootW);
                if (pager instanceof ViewGroup vp && vp.getChildCount() > 0) list = vp.getChildAt(0);
            }
            if (list instanceof ViewGroup g && g.getChildCount() > 0) {
                activeList = new WeakReference<>(g);
                scrollAnchor = new WeakReference<>(null);
                return g;
            }
            activeList = new WeakReference<>(null);
            return null;
        }

        private View findOnScreenList(View root, int id, int rootW) {
            View v = findOnScreenById(root, id, rootW);
            return v instanceof ViewGroup g && g.getChildCount() > 0 ? v : null;
        }

        void applyNow() {
            View bar = barRef.get();
            if (bar == null || !bar.isLaidOut() || bar.getWidth() == 0 || bar.getHeight() == 0) return;

            if (!FeatureFlags.glassTabBar) {
                restore(bar);
                return;
            }

            GlassConfig.Snapshot snap = GlassConfig.current();
            float targetCompact;
            switch (snap.navMode) {
                case COMPACT:
                    targetCompact = 1f;
                    break;
                case ADAPTIVE:
                    targetCompact = adaptiveCompact ? 1f : 0f;
                    break;
                case EXPANDED:
                case CLASSIC:
                default:
                    targetCompact = 0f;
                    break;
            }

            long now = SystemClock.uptimeMillis();
            if (lastStepMs == 0 || now - lastStepMs > 500) {
                compactProgress = targetCompact;
            } else {
                float dt = Math.min(0.032f, Math.max(0.001f, (now - lastStepMs) / 1000f));
                float alpha = 1f - (float) Math.exp(-14f * dt);
                compactProgress += (targetCompact - compactProgress) * alpha;
                if (Math.abs(targetCompact - compactProgress) < 0.004f) compactProgress = targetCompact;
            }
            lastStepMs = now;

            boolean topPos = snap.navPosition == GlassConfig.NavPosition.TOP;
            float scale = 1f - 0.14f * compactProgress; // 1.0 -> 0.86 sleek compact pill
            bar.setPivotX(bar.getWidth() / 2f);
            bar.setPivotY(topPos ? 0f : bar.getHeight());
            if (Math.abs(bar.getScaleX() - scale) > 0.001f) bar.setScaleX(scale);
            if (Math.abs(bar.getScaleY() - scale) > 0.001f) bar.setScaleY(scale);

            float tuck = 3f * density * compactProgress;
            float wantTy;
            if (topPos) {
                int statusTop = statusBarTop(bar);
                int parentWinY = 0;
                if (bar.getParent() instanceof View p) {
                    p.getLocationInWindow(loc);
                    parentWinY = loc[1];
                }
                float topMargin = snap.navMode == GlassConfig.NavMode.CLASSIC ? 0f : 4f * density;
                float wantTopInParent = Math.max(0, statusTop - parentWinY) + topMargin;
                wantTy = (wantTopInParent - bar.getTop()) - tuck;
                if (!appliedTopZ) {
                    savedZ = bar.getTranslationZ();
                    appliedTopZ = true;
                }
                float targetZ = Math.max(savedZ, 12f * density);
                if (bar.getTranslationZ() < targetZ) bar.setTranslationZ(targetZ);
                setShadowVisible(bar, false);
                shiftHomeTopBar(bar, Math.round(bar.getHeight() + 4f * density));
            } else {
                wantTy = tuck;
                if (appliedTopZ) {
                    bar.setTranslationZ(Float.isNaN(savedZ) ? 0f : savedZ);
                    appliedTopZ = false;
                }
                boolean floatingGlass = bar.getBackground() instanceof InsetDrawable;
                setShadowVisible(bar, !floatingGlass);
                shiftHomeTopBar(bar, 0);
            }

            if (Math.abs(bar.getTranslationY() - wantTy) > 0.5f) {
                bar.setTranslationY(wantTy);
                bar.invalidate();
            }

            if (Math.abs(targetCompact - compactProgress) >= 0.004f) {
                bar.postInvalidateOnAnimation();
            }
        }

        private void restore(View bar) {
            if (bar.getScaleX() != 1f) bar.setScaleX(1f);
            if (bar.getScaleY() != 1f) bar.setScaleY(1f);
            if (bar.getTranslationY() != 0f) bar.setTranslationY(0f);
            if (appliedTopZ) {
                bar.setTranslationZ(Float.isNaN(savedZ) ? 0f : savedZ);
                appliedTopZ = false;
            }
            setShadowVisible(bar, true);
            shiftHomeTopBar(bar, 0);
        }

        private void setShadowVisible(View bar, boolean visible) {
            if (tabBarShadowId == 0 || !(bar.getParent() instanceof ViewGroup p)) return;
            View shadow = shadowRef.get();
            if (shadow == null || !shadow.isAttachedToWindow() || shadow.getRootView() != bar.getRootView()) {
                // A findViewById from the bar's parent walks the whole page: only now and then.
                long now = SystemClock.uptimeMillis();
                if (shadow == null && now - shadowSearchedAt < 1000) return;
                shadowSearchedAt = now;
                shadow = p.findViewById(tabBarShadowId);
                shadowRef = new WeakReference<>(shadow);
                if (shadow == null) return;
            }
            if (!visible) {
                if (!hidShadow) {
                    savedShadowAlpha = shadow.getAlpha();
                    hidShadow = true;
                }
                if (shadow.getAlpha() != 0f) shadow.setAlpha(0f);
            } else if (hidShadow) {
                hidShadow = false;
                if (shadow.getAlpha() == 0f) shadow.setAlpha(savedShadowAlpha);
            }
        }

        /** Shifts the active page's top action bar down below the top-positioned nav bar so icons never overlap. */
        private void shiftHomeTopBar(View bar, int shiftPx) {
            View prev = shiftedTopBar.get();
            if (shiftPx <= 0) {
                restoreShiftedTopBar(prev);
                return;
            }
            View root = bar.getRootView();
            if (root == null) return;
            View target = findVisibleTopBar(root);
            if (target == null) {
                restoreShiftedTopBar(prev);
                return;
            }
            if (prev != target) restoreShiftedTopBar(prev);
            float curTy = target.getTranslationY();
            boolean stillOurs = shiftedTopBarDelta != 0f && Math.abs(curTy - shiftedTopBarSetTo) <= 0.5f;
            float base = stillOurs ? (curTy - shiftedTopBarDelta) : curTy;
            if (!stillOurs || shiftedTopBarDelta != shiftPx) {
                float nextTy = base + shiftPx;
                target.setTranslationY(nextTy);
                shiftedTopBar = new WeakReference<>(target);
                shiftedTopBarDelta = shiftPx;
                shiftedTopBarSetTo = nextTy;
            }
        }

        private void restoreShiftedTopBar(View prev) {
            if (prev != null && shiftedTopBarDelta != 0f
                    && Math.abs(prev.getTranslationY() - shiftedTopBarSetTo) <= 0.5f) {
                prev.setTranslationY(prev.getTranslationY() - shiftedTopBarDelta);
            }
            shiftedTopBar = new WeakReference<>(null);
            shiftedTopBarDelta = 0f;
            shiftedTopBarSetTo = 0f;
        }

        private View findVisibleTopBar(View root) {
            int rootW = root.getWidth();
            // The search walks the whole window for six ids: reuse the last bar while it's still
            // on screen, look again twice a second (and right after a tab change).
            long now = SystemClock.uptimeMillis();
            View cached = topBarRef.get();
            boolean cachedOk = cached != null && cached.isAttachedToWindow() && cached.getRootView() == root
                    && onScreen(cached, rootW);
            if (now - topBarSearchedAt < (cachedOk ? 500 : 150)) return cachedOk ? cached : null;
            topBarSearchedAt = now;
            View found = searchVisibleTopBar(root, rootW);
            topBarRef = new WeakReference<>(found);
            return found;
        }

        private boolean onScreen(View v, int rootW) {
            if (v.getVisibility() != View.VISIBLE || !v.isShown() || v.getHeight() <= 0 || v.getWidth() <= 0) return false;
            v.getLocationInWindow(loc);
            return rootW <= 0 || (loc[0] > -rootW / 2 && loc[0] < rootW / 2);
        }

        private View searchVisibleTopBar(View root, int rootW) {
            int[] ids = {homeActionBarOuterId, homeActionBarTitleId, sharedActionBarId,
                    exploreActionBarId, profileActionBarId, clipsActionBarId};
            for (int id : ids) {
                if (id == 0) continue;
                View v = findOnScreenById(root, id, rootW);
                if (v != null) return v;
            }
            return null;
        }

        private View findOnScreenById(View v, int id, int rootW) {
            if (v == null || v.getVisibility() != View.VISIBLE) return null;
            if (v.getId() == id && v.isShown() && v.getHeight() > 0 && v.getWidth() > 0) {
                v.getLocationInWindow(loc);
                if (rootW <= 0 || (loc[0] > -rootW / 2 && loc[0] < rootW / 2)) return v;
            }
            if (v instanceof ViewGroup g) {
                for (int i = 0; i < g.getChildCount(); i++) {
                    View found = findOnScreenById(g.getChildAt(i), id, rootW);
                    if (found != null) return found;
                }
            }
            return null;
        }

        private int statusBarTop(View bar) {
            try {
                WindowInsets in = bar.getRootWindowInsets();
                if (in != null) {
                    if (Build.VERSION.SDK_INT >= 30) {
                        android.graphics.Insets sb = in.getInsets(WindowInsets.Type.statusBars() | WindowInsets.Type.displayCutout());
                        if (sb.top > 0) return sb.top;
                    }
                    int st = in.getStableInsetTop();
                    if (st > 0) return st;
                }
            } catch (Throwable ignored) {}
            return Math.round(28f * density);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 3) Watching the bar & Reels handling
    // ---------------------------------------------------------------------------------------------

    public static void watchActivity(Activity a) {
        if (a == null || (!FeatureFlags.glassTabBar && !FeatureFlags.forceReelScrubber)) return;
        try {
            ensureIds(a);
            if (tabBarId == 0) return;
            View bar = a.findViewById(tabBarId);
            if (bar == null) return;
            if (FeatureFlags.glassTabBar) hookPill(bar);
            NavController nav = navByBar.get(bar);
            if (nav == null) {
                nav = new NavController(bar);
                navByBar.put(bar, nav);
            }
            final NavController controller = nav;
            touchNav = new WeakReference<>(controller);
            hookTouch(a);
            if (!watchedBars.add(bar)) {
                controller.applyNow();
                refresh(bar);
                return;
            }
            GlassLive.register(bar, () -> {
                Glass g;
                synchronized (glassByBar) { g = glassByBar.get(bar); }
                if (g != null) g.invalidateEffect();
                controller.applyNow();
                liftReels(bar);
                bar.invalidate();
            });
            bar.getViewTreeObserver().addOnScrollChangedListener(() -> {
                controller.onScroll();
                refresh(bar);
            });
            bar.getViewTreeObserver().addOnPreDrawListener(() -> {
                if (!lifted.isEmpty() || (behind() && FeatureFlags.glassReelsBehind && reelOnScreen(bar))) liftReels(bar);
                bubbleTabs(bar);
                if (noticeTabs(bar)) controller.onTabChanged();
                controller.applyNow();
                return true;
            });
            bar.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
                if (FeatureFlags.glassTabBar) hookPill(bar);
                applyFixedGlass(bar);
                controller.applyNow();
                liftReels(bar);
                refresh(bar);
            });
            applyFixedGlass(bar);
            controller.applyNow();
            liftReels(bar);
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ watch: " + t);
        }
    }

    private static WeakReference<NavController> touchNav = new WeakReference<>(null);
    private static boolean touchHooked;

    /** Feeds finger drags to Adaptive nav; a field read and a few float ops per event, nothing when off. */
    private static synchronized void hookTouch(Activity a) {
        if (touchHooked || !FeatureFlags.glassTabBar) return;
        touchHooked = true;
        try {
            // IG's activities route touches through IgFragmentActivity; one hook only, so a super
            // call can't count a move twice.
            Method dispatch;
            try {
                dispatch = a.getClassLoader().loadClass("com.instagram.base.activity.IgFragmentActivity")
                        .getDeclaredMethod("dispatchTouchEvent", MotionEvent.class);
            } catch (Throwable notThere) {
                dispatch = Activity.class.getDeclaredMethod("dispatchTouchEvent", MotionEvent.class);
            }
            XposedBridge.hookMethod(dispatch, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    JitGuard.tick(param.method);
                    NavController c = touchNav.get();
                    if (c == null || !(param.args[0] instanceof MotionEvent ev)) return;
                    try { c.onTouch((Activity) param.thisObject, ev); } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ adaptive touch: " + t);
        }
    }

    @SuppressLint("DiscouragedApi")
    private static void ensureIds(Activity a) {
        if (idsResolved) return;
        String pkg = a.getPackageName();
        tabBarId = a.getResources().getIdentifier("tab_bar", "id", pkg);
        tabBarShadowId = a.getResources().getIdentifier("tab_bar_shadow", "id", pkg);
        homeActionBarOuterId = a.getResources().getIdentifier("action_bar_LinearLayout", "id", pkg);
        homeActionBarTitleId = a.getResources().getIdentifier("main_feed_action_bar", "id", pkg);
        sharedActionBarId = a.getResources().getIdentifier("action_bar_container", "id", pkg);
        exploreActionBarId = a.getResources().getIdentifier("explore_action_bar", "id", pkg);
        profileActionBarId = a.getResources().getIdentifier("profile_action_bar", "id", pkg);
        clipsActionBarId = a.getResources().getIdentifier("clips_viewer_action_bar", "id", pkg);
        reelPagerId = a.getResources().getIdentifier("clips_viewer_view_pager", "id", pkg);
        String[] names = {"clips_media_info_component", "clips_ufi_component",
                "clips_audio_attribution_container", "clips_attribution_container", "clips_music_button_container"};
        reelShadeId = a.getResources().getIdentifier("clips_bottom_legibility_gradient_component", "id", pkg);
        reelVideoId = a.getResources().getIdentifier("clips_viewer_video_layout", "id", pkg);
        reelVideoBoxId = a.getResources().getIdentifier("clips_video_container", "id", pkg);
        reelScrubberId = a.getResources().getIdentifier("scrubber", "id", pkg);
        reelFooterId = a.getResources().getIdentifier("clips_footer_mask_container", "id", pkg);
        reelLiftIds = new int[names.length];
        for (int i = 0; i < names.length; i++) reelLiftIds[i] = a.getResources().getIdentifier(names[i], "id", pkg);
        idsResolved = true;
    }

    private static int lastSolidGap = Integer.MIN_VALUE;
    private static int reelPagerId, reelVideoId, reelVideoBoxId, reelShadeId, reelScrubberId, reelFooterId;
    private static final Map<View, Float> stretched = new WeakHashMap<>();
    private static final Map<View, Float> filled = new WeakHashMap<>();
    private static int[] reelLiftIds = new int[0];
    private static final Map<View, Float> lifted = new WeakHashMap<>();

    private static int restingBarTop(View bar, int[] at) {
        bar.getLocationInWindow(at);
        int scaleDrop = Math.round(bar.getHeight() * Math.max(0f, 1f - bar.getScaleY()));
        return at[1] - Math.round(bar.getTranslationY()) - scaleDrop;
    }

    private static boolean hasAncestorIn(View v, View stopAt, Set<View> set) {
        for (Object p = v.getParent(); p instanceof View pv && pv != stopAt; p = pv.getParent()) {
            if (set.contains(pv)) return true;
        }
        return false;
    }

    // liftReels() runs on every frame while a reel is on screen: scratch reused, main thread only.
    private static final Set<View> liftSeen = Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    private static final ArrayList<View> liftScratch = new ArrayList<>();
    private static final int[] liftAt = new int[2], stillAt = new int[2], footerAt = new int[2];

    private static void unsetMissing(Map<View, Float> map, Set<View> seen, int kind) {
        if (map.isEmpty()) return;
        liftScratch.clear();
        liftScratch.addAll(map.keySet());
        for (View v : liftScratch) {
            if (v == null || seen.contains(v)) continue;
            if (kind == 0) lift(v, 0); else if (kind == 1) scale(v, 1f); else stretch(v, 1f);
        }
        liftScratch.clear();
    }

    private static void liftReels(View bar) {
        Set<View> seen = liftSeen;
        seen.clear();
        try {
            boolean topPos = isTopPosition();
            boolean floating = !topPos && behind() && FeatureFlags.glassReelsBehind && bar.isShown() && bar.getHeight() > 0
                    && bar.getBackground() instanceof InsetDrawable;
            boolean solid = !topPos && !floating && FeatureFlags.forceReelScrubber && bar.isShown() && bar.getHeight() > 0;
            if (!floating && !solid && lifted.isEmpty() && filled.isEmpty() && stretched.isEmpty()) return;
            View pager = reelPager(bar);
            if (solid && pager instanceof ViewGroup vp && vp.isShown() && vp.getChildCount() > 0
                    && vp.getChildAt(0) instanceof ViewGroup list) {
                int[] at = liftAt;
                int barTop = restingBarTop(bar, at);
                for (int i = 0; i < list.getChildCount(); i++) {
                    View item = list.getChildAt(i);
                    View host = scrubberHost(item);
                    View sb = host == null ? null : item.findViewById(reelScrubberId);
                    if (sb == null || !sb.isShown() || sb.getHeight() <= 0) continue;
                    sb.getLocationInWindow(at);
                    int gap = at[1] + sb.getHeight() - Math.round(host.getTranslationY() - own(host)) - barTop;
                    if (gap != lastSolidGap && Math.abs(gap) < bar.getHeight() * 2) {
                        lastSolidGap = gap;
                        ModuleLog.line(TAG + "reel seek bar bottom vs solid tab bar: " + gap + " px");
                    }
                    if (gap <= 0 || gap > bar.getHeight()) continue;
                    seen.add(host);
                    lift(host, -gap);
                }
            }
            if (floating && pager instanceof ViewGroup vp && vp.isShown() && vp.getChildCount() > 0
                    && vp.getChildAt(0) instanceof ViewGroup list) {
                int[] at = liftAt;
                int barTop = restingBarTop(bar, at);
                vp.getLocationInWindow(at);
                int vpWinY = at[1];
                float d = bar.getResources().getDisplayMetrics().density;
                int maxGap = Math.max(bar.getHeight() * 3, Math.round(240f * d));
                int gap = vpWinY + vp.getHeight() - barTop;
                if (gap <= 0 || gap > maxGap) gap = 0;
                for (int i = 0; i < list.getChildCount(); i++) {
                    View item = list.getChildAt(i);
                    item.getLocationInWindow(at);
                    int itemOffsetY = at[1] - vpWinY;
                    if (gap > 0) fill(item, seen);
                    View shade = reelShadeId == 0 ? null : item.findViewById(reelShadeId);
                    if (shade != null && shade.getHeight() > 0) {
                        seen.add(shade);
                        stretch(shade, (shade.getHeight() + gap) / (float) shade.getHeight());
                    }
                    for (int id : reelLiftIds) {
                        if (id == 0) continue;
                        View v = item.findViewById(id);
                        if (v == null || hasAncestorIn(v, item, seen)) continue;
                        seen.add(v);
                        lift(v, -still(v, gap, barTop, itemOffsetY, d));
                    }
                    View host = scrubberHost(item);
                    if (host != null && !hasAncestorIn(host, item, seen)) {
                        seen.add(host);
                        lift(host, -still(host, gap, barTop, itemOffsetY, d));
                    }
                    liftBottomRows(item, seen, gap, barTop, itemOffsetY, d);
                }
            }
            if (floating) liftFooter(bar, pager, seen);
            unsetMissing(lifted, seen, 0);
            unsetMissing(filled, seen, 1);
            unsetMissing(stretched, seen, 2);
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ reels lift: " + t);
        } finally {
            seen.clear();
            liftScratch.clear();
        }
    }

    private static boolean loggedBottomRow;

    /**
     * Rows Instagram adds at the bottom of a reel without an id (the "Not interested /
     * Interested" pair) sit next to the buttons, under the glass bar: lift them with the rest.
     */
    private static void liftBottomRows(View item, Set<View> seen, int gap, int barTop, int itemOffsetY, float d) {
        if (gap <= 0 || reelLiftIds.length < 2 || reelLiftIds[1] == 0) return;
        View ufi = item.findViewById(reelLiftIds[1]);
        if (ufi == null || !(ufi.getParent() instanceof ViewGroup parent) || parent == item) return;
        int pw = parent.getWidth(), ph = parent.getHeight();
        if (pw <= 0 || ph <= 0) return;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View c = parent.getChildAt(i);
            if (c.getId() != View.NO_ID || seen.contains(c) || c.getVisibility() != View.VISIBLE) continue;
            int h = c.getHeight();
            if (h < 32f * d || h > 160f * d || c.getWidth() < pw * 0.8f || c.getTop() < ph * 0.75f) continue;
            seen.add(c);
            int up = still(c, gap, barTop, itemOffsetY, d);
            lift(c, -up);
            keepAbove(parent, c, up, d, seen);
            if (!loggedBottomRow) {
                loggedBottomRow = true;
                ModuleLog.line(TAG + "row under a reel lifted above the bar: " + c.getClass().getSimpleName() + " " + h + "px");
            }
        }
    }

    /**
     * The caption and author row sit right above the "Not interested" row and are not lifted on
     * their own (they already clear the bar), so the lifted row would cover them: move every
     * sibling that ends above the row up by at least as much as the row.
     */
    private static void keepAbove(ViewGroup parent, View row, int up, float d, Set<View> seen) {
        if (up <= 0) return;
        int slack = Math.round(8f * d);
        for (int j = 0; j < parent.getChildCount(); j++) {
            View s = parent.getChildAt(j);
            if (s == row || s.getVisibility() != View.VISIBLE || s.getHeight() <= 0) continue;
            if (s.getBottom() > row.getTop() + slack || s.getTop() < parent.getHeight() / 3) continue;
            seen.add(s);
            Float ours = lifted.get(s);
            if (ours != null && ours <= -up) continue;
            lift(s, -up);
        }
    }

    private static boolean ownLiftSeen;

    /**
     * How far a reel's caption or buttons still have to go up to clear the bar. Some Instagram
     * builds already move them up via translationY or bottom margin/padding for the floating bar;
     * normalizing out {@code itemOffsetY} keeps vertical Reel swipes smooth without pinning.
     */
    private static int still(View v, int gap, int barTop, int itemOffsetY, float density) {
        if (gap <= 0) return 0;
        float own = own(v);
        int byOwn = gap;
        if (own < -1f) {
            if (!ownLiftSeen) {
                ownLiftSeen = true;
                ModuleLog.line(TAG + "reel overlay already lifted by Instagram: " + Math.round(-own) + " of " + gap + " px");
            }
            byOwn = Math.max(0, gap + Math.round(own));
        }
        if (v.isShown() && v.getHeight() > 0) {
            int[] at = stillAt;
            v.getLocationInWindow(at);
            int naturalBottom = at[1] - itemOffsetY + v.getHeight() - Math.round(v.getTranslationY() - own);
            int pad = Math.round(4f * density);
            int overlap = naturalBottom + pad - barTop;
            if (overlap >= 0 && overlap < byOwn) return overlap;
            if (overlap < 0 && naturalBottom > barTop - Math.round(120f * density)) return 0;
        }
        return byOwn;
    }

    private static int lastFooterOver = Integer.MIN_VALUE, lastFooterState = Integer.MIN_VALUE;

    /**
     * Rows Instagram shows under a reel (Not interested / Interested, follow requests, the pause
     * and long-press controls) live in one footer at the bottom of the Reels page. With the reel
     * running behind the floating bar that footer sits under the glass, so it goes up to end
     * right above the bar.
     */
    private static void liftFooter(View bar, View pager, Set<View> seen) {
        if (reelFooterId == 0 || pager == null || !pager.isShown()) return;
        View footer = reelFooter(bar);
        if (footer == null || !footer.isShown() || footer.getHeight() <= 0) {
            int state = footer == null ? -1 : footer.isShown() ? footer.getHeight() : -2;
            if (state != lastFooterState) {
                lastFooterState = state;
                ModuleLog.line(TAG + "reel footer " + (footer == null ? "not found"
                        : footer.isShown() ? "empty" : "hidden") + " (row under a reel can't be lifted)");
            }
            return;
        }
        lastFooterState = 0;
        int[] at = footerAt;
        int barTop = restingBarTop(bar, at);
        footer.getLocationInWindow(at);
        int bottom = at[1] + footer.getHeight() - Math.round(footer.getTranslationY() - own(footer));
        int over = bottom - barTop;
        if (over != lastFooterOver) {
            lastFooterOver = over;
            ModuleLog.line(TAG + "reel footer " + footer.getHeight() + "px, under the bar by " + over + " px");
        }
        if (over <= 0 || over > Math.max(bar.getHeight() * 3, Math.round(240f * bar.getResources().getDisplayMetrics().density))) return;
        seen.add(footer);
        lift(footer, -over);
    }

    private static WeakReference<View> reelFooter = new WeakReference<>(null);
    private static long reelFooterLookedAt;

    /** The Reels footer, kept between frames: finding it walks the whole window. */
    private static View reelFooter(View bar) {
        View root = bar.getRootView();
        if (root == null) return null;
        View f = reelFooter.get();
        boolean ok = f != null && f.isAttachedToWindow() && f.getRootView() == root;
        if (ok && f.isShown()) return f;
        long now = SystemClock.uptimeMillis();
        if (now - reelFooterLookedAt < 150) return ok ? f : null;
        reelFooterLookedAt = now;
        f = root.findViewById(reelFooterId);
        reelFooter = new WeakReference<>(f);
        return f;
    }

    private static View scrubberHost(View item) {
        if (reelScrubberId == 0) return null;
        View sb = item.findViewById(reelScrubberId);
        if (sb == null || !(sb.getParent() instanceof View frame) || !(frame.getParent() instanceof View host)
                || host == item) return null;
        return host;
    }

    private static WeakReference<View> reelPager = new WeakReference<>(null);
    private static long reelPagerLookedAt;

    private static boolean reelOnScreen(View bar) {
        View p = reelPager.get();
        return p != null && p.isShown();
    }

    private static View reelPager(View bar) {
        View p = reelPager.get();
        if (p != null && p.isShown()) return p;
        long now = SystemClock.uptimeMillis();
        if (reelPagerId == 0 || now - reelPagerLookedAt < 150) return p;
        reelPagerLookedAt = now;
        p = bar.getRootView().findViewById(reelPagerId);
        reelPager = new WeakReference<>(p);
        return p;
    }

    private static void fill(View item, Set<View> seen) {
        if (reelVideoId == 0 || reelVideoBoxId == 0) return;
        View layout = item.findViewById(reelVideoId);
        View box = layout == null ? null : layout.findViewById(reelVideoBoxId);
        if (box == null || box.getHeight() <= 0 || layout.getHeight() <= 0) return;
        if (box.getWidth() < layout.getWidth() - 2) return;
        float s = layout.getHeight() / (float) box.getHeight();
        if (s <= 1.01f || s > 1.35f) return;
        int mid = box.getTop() + box.getHeight() / 2;
        if (Math.abs(mid - layout.getHeight() / 2) > 4) return;
        seen.add(layout);
        scale(layout, s);
    }

    private static void scale(View v, float to) {
        Float ours = filled.get(v);
        if (ours != null && ours == to) return;
        v.setScaleX(to);
        v.setScaleY(to);
        if (to == 1f) filled.remove(v); else filled.put(v, to);
    }

    private static void stretch(View v, float to) {
        Float ours = stretched.get(v);
        if (ours != null && ours == to && v.getPivotY() == v.getHeight()) return;
        v.setPivotY(v.getHeight());
        v.setScaleY(to);
        if (to == 1f) stretched.remove(v); else stretched.put(v, to);
    }

    private static final Map<View, Float> liftedTo = new WeakHashMap<>();

    /** The view's own translation without ours; Instagram may have moved it since we set it. */
    private static float own(View v) {
        float cur = v.getTranslationY();
        Float ours = lifted.get(v), set = liftedTo.get(v);
        if (ours == null || set == null || Math.abs(cur - set) > 0.5f) return cur;
        return cur - ours;
    }

    private static void lift(View v, float to) {
        float cur = v.getTranslationY();
        Float ours = lifted.get(v), set = liftedTo.get(v);
        boolean still = ours != null && set != null && Math.abs(cur - set) <= 0.5f;
        if (still && ours == to) return;
        if (!still && ours == null && to == 0f) return;
        float base = own(v);
        v.setTranslationY(base + to);
        if (to == 0f) { lifted.remove(v); liftedTo.remove(v); }
        else { lifted.put(v, to); liftedTo.put(v, base + to); }
    }

    // ---------------------------------------------------------------------------------------------
    // 4) Selection Lens & Motion
    // ---------------------------------------------------------------------------------------------

    private static void bubbleTabs(View bar) {
        if (!FeatureFlags.glassTabBar || !(bar instanceof ViewGroup g)) return;
        for (int i = 0; i < g.getChildCount(); i++) {
            View tab = g.getChildAt(i);
            Drawable bg = tab.getBackground();
            if (bg == null || bg instanceof BubbleDrawable) continue;
            try {
                tab.setBackground(new BubbleDrawable(bg, tab.getResources().getDisplayMetrics().density));
            } catch (Throwable t) {
                ModuleLog.line(TAG + "⚠️ bubble: " + t);
                return;
            }
        }
    }

    static boolean darkMode(View v) {
        int night = (v != null ? v.getResources() : Resources.getSystem()).getConfiguration().uiMode;
        return (night & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    private static volatile long barBubbleAt;
    private static final Map<View, int[]> tabState = new WeakHashMap<>();
    private static final Map<View, LiquidMotion> motions = new WeakHashMap<>();
    private static final RectF tabRect = new RectF();

    private static View selectedTab(ViewGroup g) {
        for (int i = 0; i < g.getChildCount(); i++) {
            View t = g.getChildAt(i);
            if (t.getVisibility() != View.VISIBLE || t.getWidth() == 0) continue;
            if (t.isSelected()) return t;
            Drawable bg = t.getBackground();
            if (bg != null) for (int st : bg.getState()) if (st == android.R.attr.state_selected) return t;
        }
        return null;
    }

    /** Returns true when the selected tab index changed. */
    private static boolean noticeTabs(View bar) {
        if (!FeatureFlags.glassTabBar || !(bar instanceof ViewGroup g)) return false;
        View sel = selectedTab(g);
        int idx = sel == null ? -1 : g.indexOfChild(sel);
        int pressed = 0;
        for (int i = 0; i < g.getChildCount(); i++) if (g.getChildAt(i).isPressed()) pressed = i + 1;
        int[] was = tabState.get(bar);
        if (was == null) { tabState.put(bar, new int[]{idx, pressed}); return false; }
        boolean tabChanged = was[0] != idx;
        if (tabChanged || was[1] != pressed) {
            was[0] = idx;
            was[1] = pressed;
            bar.invalidate();
        }
        return tabChanged;
    }

    static void drawBubble(Canvas c, View bar, float density, boolean dark, GlassConfig.Params p) {
        if (!(bar instanceof ViewGroup g)) return;
        View sel = selectedTab(g);
        if (sel == null) return;
        float v = 4f * density, h = 2f * density;
        tabRect.set(sel.getLeft() + h, sel.getTop() + v, sel.getRight() - h, sel.getBottom() - v);
        boolean pressed = false;
        for (int i = 0; i < g.getChildCount(); i++) if (g.getChildAt(i).isPressed()) { pressed = true; break; }
        LiquidMotion m = motions.get(bar);
        if (m == null) { m = new LiquidMotion(); motions.put(bar, m); }
        boolean moving = m.step(tabRect, pressed, density, p.lensAnimation, p.lensElasticity);
        GlassLook.selectionLens(c, m.out, density, dark, m.pressAmount(), m.velocityNorm(), p);
        barBubbleAt = SystemClock.uptimeMillis();
        if (moving) bar.postInvalidateOnAnimation();
    }

    /** Draws volumetric glass glow + interactive press light bloom under the pressed tab. */
    static void drawGlow(Canvas c, View bar, RectF pill, float radius, float density, boolean dark, GlassConfig.Params p) {
        if (p.glassGlow <= 0) return;
        float cx = pill.centerX(), cy = pill.centerY(), press = 0f;
        if (bar instanceof ViewGroup g) {
            LiquidMotion m = motions.get(bar);
            press = m == null ? 0f : m.pressAmount();
            if (press > 0.01f) {
                View at = null;
                for (int i = 0; i < g.getChildCount(); i++) if (g.getChildAt(i).isPressed()) { at = g.getChildAt(i); break; }
                if (at == null) at = selectedTab(g);
                if (at != null) {
                    cx = (at.getLeft() + at.getRight()) / 2f;
                    cy = (at.getTop() + at.getBottom()) / 2f;
                }
            }
        }
        GlassLook.glow(c, pill, radius, density, dark, p, cx, cy, press);
    }

    static final class BubbleDrawable extends android.graphics.drawable.DrawableWrapper {
        private final float density;
        private final RectF r = new RectF();

        BubbleDrawable(Drawable original, float density) {
            super(original);
            this.density = density;
        }

        @Override
        public void draw(Canvas canvas) {
            if (!FeatureFlags.glassTabBar) {
                super.draw(canvas);
                return;
            }
            Rect b = getBounds();
            if (b.isEmpty() || !selected()) return;
            // The bar draws the animated selection lens; fallback only if the bar wasn't hooked.
            if (SystemClock.uptimeMillis() - barBubbleAt < 1500) return;
            float v = 4f * density, h = 2f * density;
            r.set(b.left + h, b.top + v, b.right - h, b.bottom - v);
            View host = getCallback() instanceof View cv ? cv : null;
            GlassLook.selectionLens(canvas, r, density, darkMode(host), 0f, 0f,
                    GlassConfig.resolve(GlassConfig.Surface.NAV_BAR));
        }

        private boolean selected() {
            for (int s : getState()) if (s == android.R.attr.state_selected) return true;
            return getCallback() instanceof View v && v.isSelected();
        }

        @Override
        protected boolean onStateChange(int[] state) {
            super.onStateChange(state);
            return true;
        }
    }

    private static void refresh(View bar) {
        if (!FeatureFlags.glassTabBar || Build.VERSION.SDK_INT < 31) return;
        if (bar.getBackground() instanceof GlassDrawable && bar.isShown()) { bar.invalidate(); return; }
        if (!(bar.getBackground() instanceof InsetDrawable bg) || pillClass == null) return;
        Drawable inner = bg.getDrawable();
        if (inner != null && inner.getClass() == pillClass && bar.isShown()) bar.invalidate();
    }

    private static void applyFixedGlass(View bar) {
        if (!FeatureFlags.glassTabBar || Build.VERSION.SDK_INT < 31) return;
        Drawable bg = bar.getBackground();
        if (bg == null || bg instanceof GlassDrawable || bg instanceof InsetDrawable) return;
        if (!(bg instanceof android.graphics.drawable.ColorDrawable cd)) return;
        if (Color.alpha(cd.getColor()) == 0) return;
        try {
            float density = bar.getResources().getDisplayMetrics().density;
            bar.setBackground(new GlassDrawable(bar, cd.getColor(), density));
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ fixed glass: " + t);
        }
    }

    /** Translucent / styled glass background for the fixed Reels tab bar. */
    static final class GlassDrawable extends Drawable {
        final int color;
        private final float density;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final WeakReference<View> host;

        GlassDrawable(View host, int color, float density) {
            this.host = new WeakReference<>(host);
            this.color = color;
            this.density = density;
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            if (!FeatureFlags.glassTabBar) {
                fill.setColor(color);
                canvas.drawRect(b, fill);
                return;
            }
            try {
                GlassConfig.Snapshot snap = GlassConfig.current();
                GlassConfig.Params p = snap.forSurface(GlassConfig.Surface.NAV_BAR);
                int base = color | 0xFF000000;
                int opaqueColor = base;
                if (IgThemeEngine.isActive()) {
                    try { opaqueColor = IgColorRemapEngine.remap(base) | 0xFF000000; } catch (Throwable ignored) {}
                }
                boolean dark = GlassLook.luminance(opaqueColor) < 0.5f;
                int tintRgb = GlassLook.resolveTintColor(opaqueColor, dark, p);
                boolean classic = snap.navMode == GlassConfig.NavMode.CLASSIC;
                float side = classic ? 0f : density * 10f;
                float radius = classic ? 0f : density * 26f;
                r.set(b.left + side, b.top, b.right - side, contentBottom(b));

                if (p.shadow > 0 && !classic) GlassLook.shadow(canvas, r, radius, density, dark, p);

                float alpha = p.style == GlassConfig.Style.SOLID
                        ? p.tintAlpha(dark, false)
                        : Math.max(0.10f, Math.min(0.88f, p.tintAlpha(dark, true) * 0.85f));
                fill.setColor((tintRgb & 0x00FFFFFF) | (Math.round(255 * alpha) << 24));
                canvas.drawRoundRect(r, radius, radius, fill);

                View bar = host.get();
                if (p.glassGlow > 0 && p.style != GlassConfig.Style.SOLID) {
                    drawGlow(canvas, bar, r, radius, density, dark, p);
                }
                if (p.edgeHighlight > 0) {
                    GlassLook.rim(canvas, r, Math.max(radius, 1f), density, dark, p);
                }
                if (bar != null) drawBubble(canvas, bar, density, dark, p);
            } catch (Throwable ignored) {}
        }

        private float contentBottom(Rect b) {
            View v = host.get();
            if (!(v instanceof ViewGroup g) || g.getChildCount() == 0) return b.bottom;
            int end = 0;
            for (int i = 0; i < g.getChildCount(); i++) {
                View c = g.getChildAt(i);
                if (c.getVisibility() == View.VISIBLE && c.getHeight() > 0) end = Math.max(end, c.getBottom());
            }
            end = Math.min(end, g.getHeight() - g.getPaddingBottom());
            return end > b.top ? b.top + end : b.bottom;
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(android.graphics.ColorFilter colorFilter) {}
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    // ---------------------------------------------------------------------------------------------
    // 5) Floating Pill Drawable Hook
    // ---------------------------------------------------------------------------------------------

    private static synchronized void hookPill(View bar) {
        if (pillHooked) return;
        if (!(bar.getBackground() instanceof InsetDrawable bg)) return;
        Drawable inner = bg.getDrawable();
        if (inner == null) return;
        Class<?> c = inner.getClass();
        if (c.getName().startsWith("android.")) return;
        List<Field> paints = new ArrayList<>();
        for (Field f : c.getDeclaredFields()) {
            if (f.getType() == Paint.class && !Modifier.isStatic(f.getModifiers())) {
                f.setAccessible(true);
                paints.add(f);
            }
        }
        Method draw;
        try {
            draw = c.getDeclaredMethod("draw", Canvas.class);
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ pill draw(): " + t);
            pillHooked = true;
            return;
        }
        pillPaints = paints;
        pillClass = c;
        pillHooked = true;
        XposedBridge.hookMethod(draw, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                JitGuard.tick(param.method);
                if (!FeatureFlags.glassTabBar) return;
                try {
                    Drawable d = (Drawable) param.thisObject;
                    View host = hostBar(d);
                    if (host == null) return;
                    Rect b = d.getBounds();
                    if (b.isEmpty()) return;
                    Glass g;
                    synchronized (glassByBar) {
                        g = glassByBar.get(host);
                        if (g == null) {
                            g = new Glass(host.getResources().getDisplayMetrics().density);
                            glassByBar.put(host, g);
                        }
                    }
                    g.draw((Canvas) param.args[0], b, host, fillColor(d));
                    param.setResult(null);
                } catch (Throwable ignored) {}
            }
        });
        ModuleLog.line(TAG + "✅ pill drawable " + c.getName() + " (" + paints.size() + " paints)");
    }

    private static View hostBar(Drawable d) {
        Drawable.Callback cb = d.getCallback();
        if (cb instanceof Drawable wrapper) cb = wrapper.getCallback();
        if (cb instanceof View v && v.getId() == tabBarId && tabBarId != 0) return v;
        return null;
    }

    private static int fillColor(Drawable d) {
        int color = Color.BLACK;
        boolean found = false;
        List<Field> paints = pillPaints;
        if (paints != null) {
            for (Field f : paints) {
                try {
                    Paint p = (Paint) f.get(d);
                    if (p == null) continue;
                    int c = p.getColor();
                    if (!found || (c | 0xFF000000) != Color.BLACK) {
                        color = c;
                        found = true;
                    }
                    if ((c | 0xFF000000) != Color.BLACK) break;
                } catch (Throwable ignored) {}
            }
        }
        if (IgThemeEngine.isActive()) {
            try { color = IgColorRemapEngine.remap(color); } catch (Throwable ignored) {}
        }
        return color;
    }

    /** Draws one tab bar's glass surface using global/override {@link GlassConfig.Params}. */
    private static boolean loggedVideoFrost;

    private static final class Glass {
        private final float density;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Rect drawBounds = new Rect();
        private final RectF rect = new RectF();
        private final int[] loc = new int[2];
        private final int[] scratch = new int[2];
        private Object clipNode, blurNode, lensShader;
        private int effectKey = Integer.MIN_VALUE;
        private boolean drawing;

        Glass(float density) {
            this.density = density;
        }

        void invalidateEffect() {
            effectKey = Integer.MIN_VALUE;
        }

        void draw(Canvas c, Rect b, View bar, int color) {
            GlassConfig.Snapshot snap = GlassConfig.current();
            GlassConfig.Params p = snap.forSurface(GlassConfig.Surface.NAV_BAR);
            boolean classic = snap.navMode == GlassConfig.NavMode.CLASSIC;

            if (classic && bar.getWidth() > 0 && bar.getHeight() > 0) {
                drawBounds.set(0, 0, bar.getWidth(), bar.getHeight());
            } else {
                drawBounds.set(b);
            }
            rect.set(drawBounds);
            float radius = classic ? 0f : rect.height() / 2f;
            boolean dark = GlassLook.luminance(color) < 0.5f;
            int tintRgb = GlassLook.resolveTintColor(color, dark, p);
            boolean solidStyle = p.style == GlassConfig.Style.SOLID;

            if (p.shadow > 0 && !classic) {
                GlassLook.shadow(c, rect, radius, density, dark, p);
            }

            // When a hardware SurfaceView video (e.g. Reels) sits behind the bar, drawing an
            // opaque RenderNode backdrop would cover the video with solid black. Keep the bar
            // genuinely translucent over SurfaceView video so the reel shines through the glass.
            boolean videoBehind = false;
            if (!solidStyle) {
                bar.getLocationInWindow(loc);
                float sx = Math.abs(bar.getScaleX());
                float sy = Math.abs(bar.getScaleY());
                videoBehind = GlassLook.hasSurfaceVideoBehind(bar,
                        loc[0] + drawBounds.left * sx, loc[1] + drawBounds.top * sy,
                        loc[0] + drawBounds.right * sx, loc[1] + drawBounds.bottom * sy, scratch);
            }

            boolean blurred = false;
            if (!solidStyle && !videoBehind && GlassLook.needsBackdrop(p) && Build.VERSION.SDK_INT >= 31
                    && c.isHardwareAccelerated() && !drawing) {
                drawing = true;
                try {
                    blurred = drawBlur(c, drawBounds, bar, color | 0xFF000000, radius, p);
                } catch (Throwable t) {
                    blurred = false;
                } finally {
                    drawing = false;
                }
            }

            // Over a reel the video can't be sampled: Liquid and Frosted draw their material as a
            // dark frost instead of a near-empty veil (only Clear stays clear there).
            boolean frosted = videoBehind && GlassLook.videoFrost(c, rect, radius, density, p);
            if (frosted) {
                dark = true;
                if (!loggedVideoFrost) {
                    loggedVideoFrost = true;
                    ModuleLog.line(TAG + "reel video behind the bar: " + p.style.id + " frost, no sampling");
                }
            } else {
                float alpha = p.tintAlpha(dark, !solidStyle && (blurred || videoBehind || !GlassLook.needsBackdrop(p)));
                int a = Math.round(Color.alpha(color) * alpha);
                fill.setColor((tintRgb & 0x00FFFFFF) | (a << 24));
                c.drawRoundRect(rect, radius, radius, fill);
            }

            if (p.glassGlow > 0 && !solidStyle) {
                drawGlow(c, bar, rect, radius, density, dark, p);
            }
            if (p.edgeHighlight > 0) {
                GlassLook.rim(c, rect, Math.max(radius, 1f), density, dark, p);
            }
            drawBubble(c, bar, density, dark, p);
        }

        /**
         * Captures siblings behind the bar into a hardware RenderNode with inverse scale/pivot
         * alignment so the backdrop matches pixel-for-pixel at any Adaptive/Compact scale or
         * Top/Bottom position.
         */
        @android.annotation.TargetApi(31)
        private boolean drawBlur(Canvas c, Rect b, View bar, int opaque, float radius, GlassConfig.Params p) {
            if (!(bar.getParent() instanceof ViewGroup parent)) return false;
            int w = b.width(), h = b.height();
            if (w <= 0 || h <= 0) return false;
            if (clipNode == null) {
                clipNode = new RenderNode("ie_glass_clip");
                blurNode = new RenderNode("ie_glass_blur");
            }
            RenderNode clip = (RenderNode) clipNode;
            RenderNode blur = (RenderNode) blurNode;
            boolean lens = GlassLook.usesLens(p);
            int m = (lens || p.blur > 0) ? Math.round(GlassLook.MARGIN_DP * density) : 0;
            int key = (p.effectFingerprint() * 31) ^ (lens ? 1 : 0);
            boolean moved = false;
            if (lens) {
                try {
                    if (lensShader == null) lensShader = GlassLook.newLens();
                    moved = GlassLook.setUniforms(lensShader, m, w, h, radius, density, p);
                } catch (Throwable t) {
                    GlassLook.broken = true;
                    ModuleLog.line(TAG + "⚠️ lens: " + t);
                    return false;
                }
            }
            if (key != effectKey || moved) {
                RenderEffect fx;
                try {
                    fx = GlassLook.effect(p, density, lens ? lensShader : null);
                } catch (Throwable t) {
                    GlassLook.broken = true;
                    ModuleLog.line(TAG + "⚠️ lens: " + t);
                    return false;
                }
                blur.setRenderEffect(fx);
                effectKey = key;
            }
            int bw = w + 2 * m, bh = h + 2 * m;

            float sx = Math.max(0.2f, bar.getScaleX());
            float sy = Math.max(0.2f, bar.getScaleY());
            float px = bar.getPivotX();
            float py = bar.getPivotY();
            float barParentX = bar.getLeft() + bar.getTranslationX();
            float barParentY = bar.getTop() + bar.getTranslationY();

            // Parent-space AABB of the recorded region for fast sibling culling.
            float visLeft = barParentX + px + ((b.left - m) - px) * sx;
            float visTop = barParentY + py + ((b.top - m) - py) * sy;
            float visRight = barParentX + px + ((b.right + m) - px) * sx;
            float visBottom = barParentY + py + ((b.bottom + m) - py) * sy;

            blur.setPosition(0, 0, bw, bh);
            GlassLook.sawTextureVideo = false;
            RecordingCanvas rc = blur.beginRecording(bw, bh);
            try {
                rc.drawColor(opaque);
                rc.translate(px - (b.left - m), py - (b.top - m));
                if (sx != 1f || sy != 1f) rc.scale(1f / sx, 1f / sy);
                rc.translate(-(barParentX + px), -(barParentY + py));
                int idx = parent.indexOfChild(bar);
                for (int i = 0; i < idx; i++) {
                    View v = parent.getChildAt(i);
                    if (v.getVisibility() != View.VISIBLE || v.getAlpha() <= 0f) continue;
                    if (v.getId() == tabBarShadowId && tabBarShadowId != 0) continue;
                    float vx = v.getLeft() + v.getTranslationX();
                    float vy = v.getTop() + v.getTranslationY();
                    if (vx >= visRight || vy >= visBottom || vx + v.getWidth() <= visLeft || vy + v.getHeight() <= visTop) continue;
                    int save = rc.save();
                    rc.translate(vx - v.getScrollX(), vy - v.getScrollY());
                    GlassLook.drawSkippingVideo(rc, v);
                    rc.restoreToCount(save);
                }
            } finally {
                blur.endRecording();
            }

            clip.setPosition(b.left, b.top, b.right, b.bottom);
            Outline o = new Outline();
            o.setRoundRect(0, 0, w, h, radius);
            clip.setOutline(o);
            clip.setClipToOutline(true);
            RecordingCanvas cc = clip.beginRecording(w, h);
            try {
                if (m != 0) cc.translate(-m, -m);
                cc.drawRenderNode(blur);
            } finally {
                clip.endRecording();
            }
            c.drawRenderNode(clip);
            // A reel playing in a TextureView behind the bar: the blur only repaints when the bar
            // redraws, so keep redrawing while the video is there or the bar shows a frozen frame.
            if (GlassLook.sawTextureVideo) {
                GlassLook.sawTextureVideo = false;
                bar.postInvalidateOnAnimation();
                if (!loggedLiveVideo) {
                    loggedLiveVideo = true;
                    ModuleLog.line(TAG + "reel video behind the bar: redrawing the blur every frame");
                }
            }
            return true;
        }
    }

    private static boolean loggedLiveVideo;
}
