package ps.reso.instaeclipse.mods.feed;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.utils.core.DexKitCache;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;
import ps.reso.instaeclipse.utils.feature.FeatureCatalog;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Open Home on Following: at a normal app start Home opens Instagram's own Following feed (the
 * chronological one from the feed switcher) instead of For You.
 *
 * <p>Instagram picks the first feed of the switcher in one static resolver (IG 459:
 * {@code X.03da.A01(String saved, String argument, String lastSelected, String preferred,
 * boolean following)}, returning the feed type enum whose constants are FOLLOWING, FAVORITES,
 * BLENDED_FOR_YOU...). Saved state and an argument (a link or notification that names a feed) win
 * first; then {@code following == true} or {@code preferred == "FOLLOWING"} gives FOLLOWING. Found
 * by its "FOLLOWING" string and (String, String, String, String, boolean) shape.
 *
 * <p>Only the resolves right after a launcher start are touched, and only when the first two
 * arguments are empty: a recreated screen keeps the feed the user switched to, a link keeps its
 * own feed. Idea from MyInsta's FollowingHome; this hooks the resolver instead of patching it.
 */
public final class FollowingHomeHook {
    static final String KEY = "open_home_following";
    private static final String TAG = "(InstaEclipse | FollowingHome): ";
    private static final String CACHE = "FollowingHome_resolver";
    private static final String MAIN_CLASS = "com.instagram.mainactivity.InstagramMainActivity";
    private static final String MAIN_ALIAS = "com.instagram.android.activity.MainTabActivity";
    /** How long after the first forced resolve the startup may still ask again. */
    private static final long WINDOW_MS = 5000;

    /** Extras that send a launch somewhere (notifications, shortcuts, links): not a normal start. */
    private static final Set<String> ROUTING = new HashSet<>(Arrays.asList(
            "is_cold_start_reel_tab", "thread_id", "media_id", "capture_flow",
            "was_app_backgrounded_at_notification_click", "notification_id", "from_notification_id",
            "from_notification_category", "notification_type", "push_notification", "push_category",
            "entry_point_push", "landing_path", "sender_id", "recipient_id", "fnc", "app_shortcut", "deep_link"));

    private static volatile boolean armed;
    private static volatile long firstForce;
    private static volatile boolean logged;
    /** Armed with {@link #armed} on a launcher start; cleared after the first Home fragment. */
    private static volatile boolean homeArmed;

    public void install(DexKitBridge bridge, ClassLoader cl) {
        if (!FeatureCatalog.on(KEY) && !DexKitCache.isCacheValid()) return;
        Method resolver = null;
        if (DexKitCache.isCacheValid()) {
            if ("missing".equals(DexKitCache.loadString(CACHE))) {
                ModuleLog.line(TAG + "not available on this version (cached)");
                FeatureStatusTracker.setMissing("FollowingHome");
                return;
            }
            resolver = DexKitCache.loadMethod(CACHE, cl);
        }
        if (resolver == null) {
            resolver = find(bridge, cl);
            if (resolver == null) {
                DexKitCache.saveMissing(CACHE);
                ModuleLog.line(TAG + "❌ feed resolver not found");
                FeatureStatusTracker.setMissing("FollowingHome");
                return;
            }
            DexKitCache.saveMethod(CACHE, resolver);
        }

        // Arm on a launcher start of the main activity (no saved state, nothing that routes it).
        XC_MethodHook onCreate = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                if (!(param.args[0] instanceof Activity a) || !isMain(a)) return;
                Bundle saved = param.args.length > 1 && param.args[1] instanceof Bundle b ? b : null;
                boolean normal = FeatureCatalog.on(KEY) && saved == null && a.isTaskRoot() && normalLaunch(a);
                armed = normal;
                homeArmed = normal;
                firstForce = 0;
                if (normal) ModuleLog.line(TAG + "launcher start: Home opens on Following");
            }
        };
        int hooked = 0;
        for (Method m : android.app.Instrumentation.class.getDeclaredMethods()) {
            if (m.getName().equals("callActivityOnCreate")) {
                XposedBridge.hookMethod(m, onCreate);
                hooked++;
            }
        }
        if (hooked == 0) {
            ModuleLog.line(TAG + "❌ callActivityOnCreate not found");
            FeatureStatusTracker.setMissing("FollowingHome");
            return;
        }

        XposedBridge.hookMethod(resolver, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                if (!armed || param.args[0] != null || param.args[1] != null) return;
                if (!FeatureCatalog.on(KEY)) { armed = false; return; }
                long now = SystemClock.uptimeMillis();
                if (firstForce == 0) firstForce = now;
                else if (now - firstForce > WINDOW_MS) { armed = false; return; }
                param.args[4] = true;
            }

            @Override
            protected void afterHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                if (!armed || logged || !(param.getResult() instanceof Enum<?> e)) return;
                logged = true;
                ModuleLog.line(TAG + "first feed = " + e.name());
            }
        });
        installFragment(bridge, cl, resolver.getReturnType());
        FeatureStatusTracker.setHooked("FollowingHome");
        ModuleLog.line(TAG + "✅ hooked " + resolver.getDeclaringClass().getName() + "." + resolver.getName());
    }

    /**
     * Most accounts have no in-place feed switcher: Home is a standalone MainFeedFragment that
     * reads its feed type from its arguments ("main_feed_feed_switcher_feed_type", the key IG uses
     * when it opens Home on a chosen feed). On a launcher start, before the fragment's onCreate,
     * that key is set to FOLLOWING, so its feed session, module name and request
     * (pagination_source=Following_Feed) all follow IG's own Following path. Found by the
     * "MainFeedFragment.onCreate:SessionIdProvider" trace string (IG 459: X.0022.onCreate).
     */
    private static final String FEED_TYPE_ARG = "main_feed_feed_switcher_feed_type";

    private static void installFragment(DexKitBridge bridge, ClassLoader cl, Class<?> feedEnum) {
        Method onCreate = null;
        try {
            for (MethodData md : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                    .name("onCreate").paramTypes("android.os.Bundle")
                    .usingStrings("MainFeedFragment.onCreate:SessionIdProvider")))) {
                if (md.isMethod()) { onCreate = md.getMethodInstance(cl); break; }
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "fragment lookup: " + t);
        }
        if (onCreate == null) {
            ModuleLog.line(TAG + "⚠️ MainFeedFragment not found, switcher accounts only");
            return;
        }
        XposedBridge.hookMethod(onCreate, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                if (!homeArmed || !FeatureCatalog.on(KEY)) return;
                if (param.args.length > 0 && param.args[0] != null) return; // recreated: keep its feed
                try {
                    // androidx Fragment keeps its field name (mArguments); its methods may be renamed.
                    java.lang.reflect.Field argsField = fieldUp(param.thisObject.getClass(), "mArguments");
                    if (argsField == null) return;
                    Bundle args = (Bundle) argsField.get(param.thisObject);
                    if (args != null && (args.getBoolean("extra_is_hosted", false) || args.containsKey(FEED_TYPE_ARG))) return;
                    if (args == null) {
                        args = new Bundle();
                        argsField.set(param.thisObject, args);
                    }
                    args.putString(FEED_TYPE_ARG, "FOLLOWING");
                    homeArmed = false;
                    ModuleLog.line(TAG + "Home opens on Following");
                } catch (Throwable t) {
                    ModuleLog.line(TAG + "fragment switch: " + t);
                }
            }
        });
        ModuleLog.line(TAG + "✅ Home fragment " + onCreate.getDeclaringClass().getName());
    }

    private static java.lang.reflect.Field fieldUp(Class<?> c, String name) {
        for (; c != null; c = c.getSuperclass()) {
            try {
                java.lang.reflect.Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
            }
        }
        return null;
    }

    private static Method find(DexKitBridge bridge, ClassLoader cl) {
        try {
            for (MethodData md : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                    .modifiers(Modifier.STATIC)
                    .usingStrings("FOLLOWING")
                    .paramTypes("java.lang.String", "java.lang.String", "java.lang.String", "java.lang.String", "boolean")))) {
                Method m = md.getMethodInstance(cl);
                if (isFeedTypeEnum(m.getReturnType())) return m;
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + t);
            FeatureStatusTracker.lookupFailed();
        }
        return null;
    }

    /** The feed type enum: has FOLLOWING and BLENDED_FOR_YOU (For You). */
    private static boolean isFeedTypeEnum(Class<?> c) {
        if (c == null || !c.isEnum()) return false;
        boolean following = false, forYou = false;
        for (Object o : c.getEnumConstants()) {
            String n = ((Enum<?>) o).name();
            if (n.equals("FOLLOWING")) following = true;
            if (n.startsWith("BLENDED")) forYou = true;
        }
        return following && forYou;
    }

    private static boolean isMain(Activity a) {
        String cls = a.getClass().getName();
        if (MAIN_CLASS.equals(cls) || MAIN_ALIAS.equals(cls)) return true;
        android.content.ComponentName cn = a.getComponentName();
        return cn != null && MAIN_ALIAS.equals(cn.getClassName());
    }

    /** Started from the launcher icon, not from history, a link, a share or a notification. */
    private static boolean normalLaunch(Activity a) {
        Intent i = a.getIntent();
        if (i == null || !Intent.ACTION_MAIN.equals(i.getAction())) return false;
        Set<String> cats = i.getCategories();
        if (cats == null || !cats.contains(Intent.CATEGORY_LAUNCHER)) return false;
        if (i.getData() != null || i.getType() != null || i.getClipData() != null) return false;
        if ((i.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return false;
        Bundle extras = i.getExtras();
        if (extras != null) {
            for (String k : extras.keySet()) {
                if (k == null || k.startsWith("ie_")) continue; // ours (startup tab)
                if (ROUTING.contains(k) || k.startsWith("push") || k.contains("notification")) return false;
            }
        }
        return true;
    }
}
