package ps.reso.instaeclipse.mods.ghost;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.utils.core.DexKitCache;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Don't report Blend visits: forces the silent/skip-visit boolean parameter on Instagram's
 * {@code clips/get_blend_medias/} request builder to {@code true} while
 * {@link FeatureFlags#hideBlendVisits} is on. The Blend feed and its Reels open as usual,
 * without telling the chat it belongs to that you visited it.
 */
public final class GhostBlendVisitsHook {

    private static final String TAG = "(InstaEclipse | BlendVisits) ";
    private static final String CACHE_KEY = "GhostBlendVisits";

    public void install(DexKitBridge bridge, ClassLoader classLoader) {
        try {
            Method target = null;
            if (DexKitCache.isCacheValid()) {
                Method cached = DexKitCache.loadMethod(CACHE_KEY, classLoader);
                if (cached != null && findBooleanParamIndex(cached) >= 0) target = cached;
            }
            if (target == null && bridge != null) {
                List<MethodData> hits = DexKitQueryCache.findMethod(bridge, FindMethod.create()
                        .matcher(MethodMatcher.create()
                                .usingStrings("clips/get_blend_medias/", "blend_id")));
                for (MethodData md : hits) {
                    if (!md.isMethod()) continue;
                    try {
                        Method m = md.getMethodInstance(classLoader);
                        if (Modifier.isStatic(m.getModifiers())
                                && m.getReturnType() != void.class
                                && findBooleanParamIndex(m) >= 0) {
                            target = m;
                            break;
                        }
                    } catch (Throwable ignored) {}
                }
                if (target != null) DexKitCache.saveMethod(CACHE_KEY, target);
            }
            if (target == null) {
                ModuleLog.line(TAG + "❌ clips/get_blend_medias/ builder not found");
                FeatureStatusTracker.setMissing("HideBlendVisits");
                return;
            }
            final int boolIndex = findBooleanParamIndex(target);
            XposedBridge.hookMethod(target, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                    if (FeatureFlags.hideBlendVisits && param.args != null && boolIndex < param.args.length) {
                        param.args[boolIndex] = Boolean.TRUE;
                    }
                }
            });
            FeatureStatusTracker.setHooked("HideBlendVisits");
            ModuleLog.line(TAG + "✅ Hooked " + target.getDeclaringClass().getName() + "." + target.getName()
                    + " (boolArg=" + boolIndex + ")");
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ " + t.getMessage());
            FeatureStatusTracker.setBroken("HideBlendVisits", String.valueOf(t));
        }
    }

    /** Last primitive boolean parameter index (the silent/no-visit flag on get_blend_medias). */
    static int findBooleanParamIndex(Method m) {
        Class<?>[] p = m.getParameterTypes();
        for (int i = p.length - 1; i >= 0; i--) {
            if (p[i] == boolean.class) return i;
        }
        return -1;
    }
}
