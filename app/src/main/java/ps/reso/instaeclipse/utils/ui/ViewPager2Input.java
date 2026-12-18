package ps.reso.instaeclipse.utils.ui;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;
import ps.reso.instaeclipse.utils.core.LazyScanGuard;

import android.view.View;
import android.view.ViewGroup;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;

import ps.reso.instaeclipse.utils.core.DexKitCache;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * ViewPager2's user-input ("swipe enabled") flag, resolved without hardcoded obfuscated names.
 * IG's R8 build keeps the androidx.viewpager2.widget.ViewPager2 class name, but some builds drop
 * setUserInputEnabled() and the backing {@code mUserInputEnabled} field is renamed (A09 on 452).
 * Shared by DistractionFreeUIHook (main tab pager) and ReelsControlsHook (Reels pager).
 *
 * <p>The DexKit scan behind the field lookup is lazy: it runs from hook callbacks on the
 * main thread (page bind, tab-pager traversal). A cache miss there must never scan
 * inline - {@link LazyScanGuard} turns a main-thread miss into one deduped background
 * resolve (see {@link #spawnBgResolve}) and a graceful null for that call; a
 * background-thread miss resolves inline as before. Only a definitive outcome (field
 * found, or the scan completed empty) marks the lookup tried for this process, so a
 * skipped or failed attempt retries on a later call instead of poisoning the process.
 * The scan needs a live pager only to name the inner RecyclerView class
 * ({@link #innerClass}); that name is captured on the calling thread before any kick,
 * so the sweep cannot pre-resolve this query - the runtime kick is the warm-up path.
 */
public final class ViewPager2Input {

    private ViewPager2Input() {}

    private static final String VIEWPAGER2 = "androidx.viewpager2.widget.ViewPager2";
    private static final String CACHE_PAGER_INPUT = "ViewPager2_userInputEnabled";

    private static volatile Field userInputField;
    /** Definitive miss only: a completed scan that found nothing. Skips do not set this. */
    private static volatile boolean userInputFieldTried;
    /** At most one background resolve in flight; cleared by it when it finishes. */
    private static final AtomicBoolean BG_RESOLVE_SCHEDULED = new AtomicBoolean();
    private static Method setter;
    private static boolean setterTried;

    /**
     * ViewPager2's {@code mUserInputEnabled}. Its inner RecyclerView reads it in
     * onInterceptTouchEvent, so DexKit gives the exact boolean field that method reads.
     * Needs a live pager (the inner RecyclerView class is taken from its children).
     * Cheap paths (direct name, persisted cache) run on any thread; the DexKit scan
     * itself is guarded by {@link LazyScanGuard} - on the main thread a miss kicks a
     * background resolve and returns null for this call.
     */
    public static Field field(View pager) {
        Field found = userInputField;
        if (found != null) return found;
        if (userInputFieldTried) return null;
        Class<?> vp = viewPager2Class(pager);
        if (vp == null) return null;
        try {
            Field f = vp.getDeclaredField("mUserInputEnabled"); // unminified builds
            f.setAccessible(true);
            userInputField = f;
            return f;
        } catch (NoSuchFieldException ignored) {}
        String cached = DexKitCache.isCacheValid() ? DexKitCache.loadString(CACHE_PAGER_INPUT) : null;
        if (cached != null) {
            try {
                Field f = vp.getDeclaredField(cached);
                f.setAccessible(true);
                userInputField = f;
                return f;
            } catch (NoSuchFieldException ignored) {} // stale cache: rediscover below
        }
        Class<?> inner = innerClass(pager, vp);
        org.luckypray.dexkit.DexKitBridge bridge = ps.reso.instaeclipse.Xposed.Module.dexKitBridge;
        if (inner == null || bridge == null) return null; // nothing to scan with yet; retry next call
        boolean enabled = FeatureFlags.reelsLockScroll || ps.reso.instaeclipse.utils.feature.FocusSchedule.reels();
        LazyScanGuard.Decision decision = LazyScanGuard.gate(enabled, LazyScanGuard.isMainThread(),
                BG_RESOLVE_SCHEDULED, () -> spawnBgResolve(vp, inner, bridge));
        if (decision == LazyScanGuard.Decision.RUN_INLINE) {
            return resolveField(vp, inner, bridge);
        }
        return null; // kicked (or feature off): degrade this call, cache is warm next time
    }

    /** The pager's inner RecyclerView class: the child class declaring a ViewPager2-typed field. */
    private static Class<?> innerClass(View pager, Class<?> vp) {
        if (!(pager instanceof ViewGroup g)) return null;
        for (int i = 0; i < g.getChildCount(); i++) {
            Class<?> c = g.getChildAt(i).getClass();
            for (Field f : c.getDeclaredFields()) if (f.getType() == vp) return c;
        }
        return null;
    }

    /**
     * One-shot background resolve, following the sweep's own one-shot thread pattern
     * (Module's "InstaEclipse-Init"): no pool is kept for this, the thread ends with
     * the scan. Deduped by {@link #BG_RESOLVE_SCHEDULED}; only the class objects
     * captured on the calling thread cross over, no View is touched off-thread.
     */
    private static void spawnBgResolve(Class<?> vp, Class<?> inner,
                                       org.luckypray.dexkit.DexKitBridge bridge) {
        Thread t = new Thread(() -> {
            try {
                resolveField(vp, inner, bridge);
            } finally {
                BG_RESOLVE_SCHEDULED.set(false);
            }
        }, "InstaEclipse-ViewPager2Resolve");
        t.setDaemon(true);
        t.start();
    }

    /**
     * The DexKit scan itself. Runs only off the main thread (inline background call or
     * {@link #spawnBgResolve}). A completed scan is definitive (marks tried); a throw
     * is not, so the next call retries instead of losing the feature for the process.
     */
    private static Field resolveField(Class<?> vp, Class<?> inner,
                                      org.luckypray.dexkit.DexKitBridge bridge) {
        try {
            for (org.luckypray.dexkit.result.MethodData md : DexKitQueryCache.findMethod(bridge, org.luckypray.dexkit.query.FindMethod.create()
                    .matcher(org.luckypray.dexkit.query.matchers.MethodMatcher.create()
                            .declaredClass(inner.getName()).name("onInterceptTouchEvent")))) {
                for (org.luckypray.dexkit.result.UsingFieldData uf : md.getUsingFields()) {
                    org.luckypray.dexkit.result.FieldData fd = uf.getField();
                    if (fd.getDeclaredClassName().equals(vp.getName()) && fd.getTypeName().equals("boolean")) {
                        Field f = vp.getDeclaredField(fd.getFieldName());
                        f.setAccessible(true);
                        DexKitCache.saveString(CACHE_PAGER_INPUT, f.getName());
                        ModuleLog.line("(InstaEclipse | ViewPager2) user-input field = " + f.getName());
                        userInputField = f;
                        userInputFieldTried = true;
                        return f;
                    }
                }
            }
            ModuleLog.line("(InstaEclipse | ViewPager2) user-input field not found");
            userInputFieldTried = true;
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | ViewPager2) user-input field: " + t);
        }
        return null;
    }

    /**
     * Sets the pager's user-input flag. Prefers the public setUserInputEnabled() when the build
     * kept it (it also refreshes accessibility state); otherwise writes the resolved field.
     * Returns false when neither could be found. The setter lookup is plain reflection
     * (no scan, any thread); the field path is guarded as in {@link #field(View)}.
     */
    public static boolean setEnabled(View pager, boolean enabled) {
        try {
            Method m = setter(pager);
            if (m != null) {
                m.invoke(pager, enabled);
                return true;
            }
            Field f = field(pager);
            if (f == null) return false;
            if (f.getBoolean(pager) != enabled) f.setBoolean(pager, enabled);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static synchronized Method setter(View pager) {
        if (setterTried) return setter;
        setterTried = true;
        Class<?> vp = viewPager2Class(pager);
        if (vp == null) return null;
        try {
            Method m = vp.getDeclaredMethod("setUserInputEnabled", boolean.class);
            m.setAccessible(true);
            return setter = m;
        } catch (NoSuchMethodException e) {
            ModuleLog.line("(InstaEclipse | ViewPager2) setUserInputEnabled missing: using the field");
            return null;
        }
    }

    private static Class<?> viewPager2Class(View pager) {
        Class<?> vp = pager == null ? null : pager.getClass();
        while (vp != null && !vp.getName().equals(VIEWPAGER2)) vp = vp.getSuperclass();
        return vp;
    }
}
