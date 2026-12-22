package ps.reso.instaeclipse.mods.ui;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import ps.reso.instaeclipse.utils.feature.FeatureFlags;

/**
 * Live change bus for the Liquid Glass system inside Instagram.
 *
 * <p>Every active glass surface hook registers a weak refresh callback here. When settings change
 * from the Liquid Glass Studio, companion app, or in-Instagram menu, {@link #notifyChanged()}
 * invalidates {@link GlassConfig} and triggers immediate visual and layout updates on the main
 * thread without requiring an Instagram restart.
 */
public final class GlassLive {
    private static volatile Handler mainHandler;
    private static final Map<Object, Runnable> listeners = new WeakHashMap<>();

    private GlassLive() {}

    /** True for any preference key that affects the Liquid Glass system. */
    public static boolean isGlassKey(String key) {
        if (key == null) return false;
        return "glassConfigJson".equals(key)
                || "liquidGlass".equals(key)
                || "glassTabBar".equals(key)
                || "floatingTabBar".equals(key)
                || "glassReelsBehind".equals(key)
                || "glassSheets".equals(key)
                || "glassTopBar".equals(key)
                || "glassChats".equals(key)
                || "glassReelsButtons".equals(key)
                || "glassExploreBar".equals(key)
                || "glassProfileBar".equals(key)
                || "glassStoryBar".equals(key)
                || "glassMenus".equals(key);
    }

    /** Registers a listener tied weakly to {@code owner} (typically a View or hook state object). */
    public static void register(Object owner, Runnable onChange) {
        if (owner == null || onChange == null) return;
        synchronized (listeners) {
            listeners.put(owner, onChange);
        }
    }

    /** Invalidates the cached config and schedules a live refresh of all attached glass surfaces. */
    public static void notifyChanged() {
        GlassConfig.invalidate();
        Looper main = Looper.getMainLooper();
        if (main == null) return;
        Runnable task = () -> {
            Activity mainAct = UIHookManager.getCurrentActivity();
            Activity topAct = UIHookManager.getLastResumedActivity();
            Activity[] targets = (topAct != null && topAct != mainAct)
                    ? new Activity[]{mainAct, topAct} : new Activity[]{mainAct};
            for (Activity a : targets) {
                if (a != null && !a.isFinishing() && !a.isDestroyed()) {
                    try {
                        if (FeatureFlags.glassSheets) GlassSheetHook.watchActivity(a);
                        if (FeatureFlags.glassTopBar || FeatureFlags.glassExploreBar || FeatureFlags.glassProfileBar) GlassTopBarHook.watchActivity(a);
                        if (FeatureFlags.glassStoryBar) GlassStoryBarHook.watchActivity(a);
                        if (FeatureFlags.glassMenus) GlassMenuHook.watchActivity(a);
                        if (FeatureFlags.glassChats) GlassChatHook.watchActivity(a);
                        if (FeatureFlags.glassTabBar) GlassTabBarHook.watchActivity(a);
                        if (FeatureFlags.glassReelsButtons) GlassReelsButtonsHook.watchActivity(a);
                    } catch (Throwable ignored) {}
                }
            }
            List<Runnable> snapshot;
            synchronized (listeners) {
                snapshot = new ArrayList<>(listeners.values());
            }
            for (Runnable r : snapshot) {
                try { r.run(); } catch (Throwable ignored) {}
            }
        };
        if (Looper.myLooper() == main) {
            task.run();
        } else {
            Handler h = mainHandler;
            if (h == null) {
                h = new Handler(main);
                mainHandler = h;
            }
            h.post(task);
        }
    }
}
