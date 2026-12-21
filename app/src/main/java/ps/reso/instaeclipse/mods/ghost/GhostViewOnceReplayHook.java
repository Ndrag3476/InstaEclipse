package ps.reso.instaeclipse.mods.ghost;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.utils.core.DexKitCache;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;
import ps.reso.instaeclipse.utils.core.SafeReflect;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.ghost.GhostPolicy;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Prevents Instagram's View Once viewer ({@code DirectVisualMessageViewerController}) from
 * locally consuming view-once/replayable items or sending replay/seen updates when Ghost Mode's
 * view-once protections are active:
 * <ul>
 *   <li>{@link FeatureFlags#unlimitedViewOnceReplays}: keeps replayable ("allow replay") media
 *       unconsumed locally (paired with {@code /item_replayed/} blocking in
 *       {@link ps.reso.instaeclipse.mods.network.IGNetworkInterceptor})</li>
 *   <li>{@link FeatureFlags#isGhostViewOnce} / {@link FeatureFlags#permanentViewMode}: suppresses
 *       consumption for unconsumed view-once/replayable media</li>
 * </ul>
 */
public final class GhostViewOnceReplayHook {

    private static final String TAG = "(InstaEclipse | ViewOnceReplay) ";
    private static final String CONTROLLER_CLASS =
            "instagram.features.direct.visual.internal.DirectVisualMessageViewerController";
    private static final String ANCHOR = "Visual message is missing from thread entry";
    private static final String CACHE_KEY = "GhostVisualUpdate";

    private static final Map<Class<?>, Field> SEEN_COUNT_FIELD = new ConcurrentHashMap<>();
    private static final Field NO_FIELD;
    static {
        try {
            NO_FIELD = GhostViewOnceReplayHook.class.getDeclaredField("CACHE_KEY");
        } catch (NoSuchFieldException e) {
            throw new AssertionError(e);
        }
    }

    public void install(DexKitBridge bridge, ClassLoader classLoader) {
        try {
            Method target = null;
            if (DexKitCache.isCacheValid()) {
                Method cached = DexKitCache.loadMethod(CACHE_KEY, classLoader);
                if (cached != null && CONTROLLER_CLASS.equals(cached.getDeclaringClass().getName())
                        && cached.getParameterCount() == 2) {
                    target = cached;
                }
            }
            if (target == null && bridge != null) {
                List<MethodData> hits = DexKitQueryCache.findMethod(bridge, FindMethod.create()
                        .matcher(MethodMatcher.create()
                                .declaredClass(CONTROLLER_CLASS)
                                .usingStrings(ANCHOR)
                                .paramCount(2)
                                .returnType("void")));
                for (MethodData md : hits) {
                    if (!md.isMethod()) continue;
                    try {
                        Method m = md.getMethodInstance(classLoader);
                        if (Modifier.isStatic(m.getModifiers()) && m.getParameterCount() == 2) {
                            target = m;
                            break;
                        }
                    } catch (Throwable ignored) {}
                }
                if (target != null) DexKitCache.saveMethod(CACHE_KEY, target);
            }
            if (target == null) {
                ModuleLog.line(TAG + "❌ visual-update method not found");
                FeatureStatusTracker.setMissing("UnlimitedViewOnceReplays");
                return;
            }
            XposedBridge.hookMethod(target, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                    if (!FeatureFlags.isGhostViewOnce
                            && !FeatureFlags.unlimitedViewOnceReplays
                            && !FeatureFlags.permanentViewMode) {
                        return;
                    }
                    if (param.args == null || param.args.length < 1 || param.args[0] == null) return;
                    Object item = param.args[0];
                    String viewMode = readViewMode(item);
                    int seenCount = readSeenCount(item);
                    if (GhostPolicy.shouldSuppressVisualUpdate(
                            viewMode, seenCount,
                            FeatureFlags.isGhostViewOnce,
                            FeatureFlags.unlimitedViewOnceReplays,
                            FeatureFlags.permanentViewMode)) {
                        param.setResult(null);
                    }
                }
            });
            FeatureStatusTracker.setHooked("UnlimitedViewOnceReplays");
            ModuleLog.line(TAG + "✅ Hooked " + target.getDeclaringClass().getSimpleName() + "." + target.getName());
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ " + t.getMessage());
            FeatureStatusTracker.setBroken("UnlimitedViewOnceReplays", String.valueOf(t));
        }
    }

    /** Reads the unique instance int field (seenCount) of the visual item model, or -1 if unresolved. */
    static int readSeenCount(Object item) {
        if (item == null) return -1;
        Class<?> cls = item.getClass();
        Field f = SEEN_COUNT_FIELD.get(cls);
        if (f == null) {
            Field found = null;
            int count = 0;
            for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field cand : SafeReflect.fields(c)) {
                    if (Modifier.isStatic(cand.getModifiers()) || cand.getType() != int.class) continue;
                    found = cand;
                    count++;
                }
            }
            f = (count == 1 && found != null) ? found : NO_FIELD;
            if (f != NO_FIELD) f.setAccessible(true);
            SEEN_COUNT_FIELD.put(cls, f);
        }
        if (f == NO_FIELD) return -1;
        try {
            return f.getInt(item);
        } catch (Throwable ignored) {
            return -1;
        }
    }

    /** Scans instance String fields of {@code item} for a known Instagram view_mode value. */
    static String readViewMode(Object item) {
        if (item == null) return null;
        for (Class<?> c = item.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : SafeReflect.fields(c)) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType() != String.class) continue;
                try {
                    f.setAccessible(true);
                    Object v = f.get(item);
                    if (v instanceof String s && ("once".equals(s)
                            || "replayable".equals(s)
                            || "allow_replay".equals(s)
                            || "permanent".equals(s))) {
                        return s;
                    }
                } catch (Throwable ignored) {}
            }
        }
        return null;
    }
}
