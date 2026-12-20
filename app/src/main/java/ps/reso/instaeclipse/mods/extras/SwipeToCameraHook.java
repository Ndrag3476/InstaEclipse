package ps.reso.instaeclipse.mods.extras;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.compat.XposedHelpers;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Stops a sideways swipe on the home feed from opening the camera. {@code SwipeNavigationContainer}
 * settles every swipe through {@code setInternalPosition(PositionConfig)}; a swipe-sourced config
 * ("swipe") with a negative target position means "go to the camera panel". Its target is reset
 * to 0 so the container springs back to the feed. The camera button still works.
 *
 * <p>"Disable swipes between tabs" uses the same spot for the other side: a swipe toward Direct
 * (a positive target) is held at the feed, and while Direct is open a swipe keeps it where it is.
 * Taps (other sources, e.g. the Direct button) still move the container. The main tab pager is
 * handled in {@link FeedGesturesHook}.
 */
public class SwipeToCameraHook {

    private static final String TAG = "(InstaEclipse | SwipeCamera): ";
    private static final String PKG = "com.instagram.ui.swipenavigation.container.";

    public void install(ClassLoader cl) {
        Class<?> container = XposedHelpers.findClass(PKG + "SwipeNavigationContainer", cl);
        Class<?> config = XposedHelpers.findClass(PKG + "PositionConfig", cl);

        Field position = null;
        List<Field> strings = new ArrayList<>();
        for (Field f : config.getDeclaredFields()) {
            if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
            if (f.getType() == float.class) {
                if (position != null) {
                    ModuleLog.line(TAG + "❌ PositionConfig shape changed");
                    return;
                }
                position = f;
            } else if (f.getType() == String.class) {
                strings.add(f);
            }
        }
        if (position == null) return;
        position.setAccessible(true);
        for (Field f : strings) f.setAccessible(true);

        Method clamped;
        try {
            clamped = container.getDeclaredMethod("getClampedPosition");
            clamped.setAccessible(true);
        } catch (NoSuchMethodException e) {
            clamped = null;
        }

        final Field target = position;
        final Method current = clamped;
        Method setInternalPos = findSetInternalPosition(container, config);
        if (setInternalPos == null) {
            ModuleLog.line(TAG + "❌ setInternalPosition not found");
            FeatureStatusTracker.setMissing("disableSwipeToCamera");
            return;
        }
        setInternalPos.setAccessible(true);
        XposedBridge.hookMethod(setInternalPos, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) throws Throwable { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                if (ps.reso.instaeclipse.utils.feature.FeatureCatalog.on(FeedGesturesHook.K_TABS)) holdDirect(param, target, current, strings);
                if (!FeatureFlags.disableSwipeToCamera) return;
                Object cfg = param.args[0];
                if (cfg == null || target.getFloat(cfg) >= 0f || !fromSwipe(cfg, strings)) return;
                // Only a swipe that starts on the feed; leaving an already-open camera still works.
                if (current != null && (float) current.invoke(param.thisObject) < 0f) return;
                target.setFloat(cfg, 0f);
            }
        });
        FeatureStatusTracker.setHooked("disableSwipeToCamera");
        FeatureStatusTracker.setHooked("SwipeNavigate");
        ModuleLog.line(TAG + "✅ hooked " + setInternalPos.getName());
    }

    /**
     * Pre-460: {@code setInternalPosition(PositionConfig)}.
     * 460+:    gained a default boolean parameter, obfuscated to {@code A03(PositionConfig, boolean)}.
     */
    private static Method findSetInternalPosition(Class<?> container, Class<?> config) {
        try {
            return container.getDeclaredMethod("setInternalPosition", config);
        } catch (NoSuchMethodException ignored) {
        }
        try {
            return container.getDeclaredMethod("setInternalPosition", config, boolean.class);
        } catch (NoSuchMethodException ignored) {
        }
        Method match = null;
        int hits = 0;
        for (Method m : container.getDeclaredMethods()) {
            if (Modifier.isStatic(m.getModifiers()) || m.getReturnType() != void.class) continue;
            Class<?>[] p = m.getParameterTypes();
            if (p.length == 2 && p[0] == config && p[1] == boolean.class) {
                match = m;
                hits++;
            }
        }
        return hits == 1 ? match : null;
    }

    /** Swipes don't open Direct, and don't leave it once open (back and the buttons still do). */
    private static void holdDirect(XC_MethodHook.MethodHookParam param, Field target, Method current, List<Field> strings) throws Throwable {
        Object cfg = param.args[0];
        if (cfg == null || !fromSwipe(cfg, strings)) return;
        float now = current != null ? (float) current.invoke(param.thisObject) : 0f;
        float to = target.getFloat(cfg);
        if (now > 0f) {
            float stay = Math.round(now);
            if (to != stay) target.setFloat(cfg, stay);
        } else if (to > 0f) {
            target.setFloat(cfg, 0f);
        } else {
            return;
        }
        FeedGesturesHook.logOnce("swipe to Direct held");
    }

    private static boolean fromSwipe(Object cfg, List<Field> strings) throws IllegalAccessException {
        for (Field f : strings) {
            if ("swipe".equals(f.get(cfg))) return true;
        }
        return false;
    }
}
