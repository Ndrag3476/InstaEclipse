package ps.reso.instaeclipse.mods.ghost;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.utils.core.DexKitCache;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.log.LogRedact;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Story "Mark as seen after interaction" (likes): tracks outgoing {@code story_interactions/}
 * {@code send_story_like} HTTP tasks and marks that story seen via
 * {@link GhostStorySeenHook#markSeenOrAllow} only after the server confirms success.
 * Unliking ({@code unsend_story_like}) and failed requests never mark the story seen.
 *
 * <p>Story replies and emoji reactions go through Direct mutations and are handled alongside this
 * in {@link DirectMutationGhostHook}.
 */
public final class GhostStoryInteractionHook {

    private static final String TAG = "(InstaEclipse | StoryInteraction) ";
    private static final String CACHE_BUILD = "StoryLike.build";
    private static final String ACTION_SEND_LIKE = "send_story_like";

    private static final Map<Object, String> TASK_MEDIA =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Object, String> CALLBACK_MEDIA =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Set<Method> HOOKED_SETTERS = ConcurrentHashMap.newKeySet();
    private static final Set<Method> HOOKED_SUCCESS_METHODS = ConcurrentHashMap.newKeySet();
    private static volatile Class<?> callbackBaseClass;

    public void install(DexKitBridge bridge, ClassLoader classLoader) {
        try {
            Method builder = null;
            if (DexKitCache.isCacheValid()) {
                Method cached = DexKitCache.loadMethod(CACHE_BUILD, classLoader);
                if (cached != null && isBuilderShape(cached)) builder = cached;
            }
            if (builder == null && bridge != null) {
                List<MethodData> hits = DexKitQueryCache.findMethod(bridge, FindMethod.create()
                        .matcher(MethodMatcher.create()
                                .usingStrings("story_interactions/", "media_id", "tray_session_id")));
                for (MethodData md : hits) {
                    if (!md.isMethod()) continue;
                    try {
                        Method m = md.getMethodInstance(classLoader);
                        if (isBuilderShape(m)) {
                            builder = m;
                            break;
                        }
                    } catch (Throwable ignored) {}
                }
                if (builder != null) DexKitCache.saveMethod(CACHE_BUILD, builder);
            }
            if (builder == null) {
                ModuleLog.line(TAG + "❌ story_interactions/ builder not found");
                FeatureStatusTracker.setMissing("StorySeenAfterInteraction");
                return;
            }

            Method setter = findCallbackSetter(builder.getReturnType());
            if (setter == null) {
                ModuleLog.line(TAG + "❌ task callback setter not found on " + builder.getReturnType().getName());
                FeatureStatusTracker.setMissing("StorySeenAfterInteraction");
                return;
            }
            callbackBaseClass = setter.getParameterTypes()[0];
            hookCallbackSetter(setter);

            XposedBridge.hookMethod(builder, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                    if (!FeatureFlags.isGhostStory || !FeatureFlags.storySeenAfterInteraction) return;
                    Object task = param.getResult();
                    if (task == null || param.args == null) return;
                    String mediaId = extractSendLikeMediaId(param.args);
                    if (mediaId == null) return;
                    TASK_MEDIA.put(task, mediaId);
                    Method runtimeSetter = findCallbackSetter(task.getClass());
                    if (runtimeSetter != null) hookCallbackSetter(runtimeSetter);
                }
            });

            FeatureStatusTracker.setHooked("StorySeenAfterInteraction");
            ModuleLog.line(TAG + "✅ Hooked " + builder.getDeclaringClass().getName() + "." + builder.getName()
                    + " + setter " + setter.getDeclaringClass().getName() + "." + setter.getName());
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ " + t.getMessage());
            FeatureStatusTracker.setBroken("StorySeenAfterInteraction", String.valueOf(t));
        }
    }

    private static boolean isBuilderShape(Method m) {
        if (!Modifier.isStatic(m.getModifiers()) || m.getReturnType() == void.class) return false;
        int strings = 0;
        for (Class<?> p : m.getParameterTypes()) {
            if (p == String.class) strings++;
        }
        return strings >= 2;
    }

    /**
     * Finds the unique 1-arg instance {@code void} callback setter on {@code taskClass} (or its
     * superclass, e.g. {@code X.04iW.A0D(X.0Kt2)}) whose parameter is an abstract callback base
     * declaring {@code void(Object)} success methods.
     */
    static Method findCallbackSetter(Class<?> taskClass) {
        for (Class<?> c = taskClass; c != null && c != Object.class; c = c.getSuperclass()) {
            Method match = null;
            int count = 0;
            for (Method m : c.getDeclaredMethods()) {
                if (Modifier.isStatic(m.getModifiers()) || m.getReturnType() != void.class) continue;
                Class<?>[] p = m.getParameterTypes();
                if (p.length != 1) continue;
                Class<?> pt = p[0];
                if (pt.isPrimitive() || pt.isInterface() || pt == String.class || pt == Object.class) continue;
                if (!hasObjectSuccessCallback(pt)) continue;
                match = m;
                count++;
            }
            if (count == 1 && match != null) return match;
        }
        return null;
    }

    private static boolean hasObjectSuccessCallback(Class<?> cbClass) {
        boolean hasObjSuccess = false;
        boolean hasTypedOther = false;
        for (Method m : cbClass.getDeclaredMethods()) {
            if (Modifier.isStatic(m.getModifiers()) || m.getReturnType() != void.class) continue;
            Class<?>[] p = m.getParameterTypes();
            if (p.length != 1) continue;
            if (p[0] == Object.class) hasObjSuccess = true;
            else if (!p[0].isPrimitive() && p[0] != String.class) hasTypedOther = true;
        }
        return hasObjSuccess && hasTypedOther;
    }

    private static void hookCallbackSetter(Method setter) {
        if (!HOOKED_SETTERS.add(setter)) return;
        XposedBridge.hookMethod(setter, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                if (param.thisObject == null || param.args == null || param.args.length < 1) return;
                String mediaId = TASK_MEDIA.remove(param.thisObject);
                if (mediaId == null) return;
                Object cb = param.args[0];
                if (cb == null) return;
                CALLBACK_MEDIA.put(cb, mediaId);
                hookCallbackSuccessMethods(cb.getClass());
            }
        });
    }

    private static void hookCallbackSuccessMethods(Class<?> cbClass) {
        Class<?> base = callbackBaseClass;
        for (Class<?> c = cbClass; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                if (Modifier.isStatic(m.getModifiers()) || Modifier.isAbstract(m.getModifiers())) continue;
                if (m.getReturnType() != void.class) continue;
                Class<?>[] p = m.getParameterTypes();
                if (p.length != 1 || p[0] != Object.class) continue;
                if (!HOOKED_SUCCESS_METHODS.add(m)) continue;
                try {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                            if (param.thisObject == null) return;
                            String mediaId = CALLBACK_MEDIA.remove(param.thisObject);
                            if (mediaId == null) return;
                            if (!FeatureFlags.isGhostStory || !FeatureFlags.storySeenAfterInteraction) return;
                            int n = GhostStorySeenHook.markSeenOrAllow(mediaId);
                            ModuleLog.line(TAG + "story seen after like media="
                                    + LogRedact.id(mediaId) + " replayed=" + n);
                        }
                    });
                } catch (Throwable ignored) {}
            }
            if (c == base) break;
        }
    }

    /** Extracts the media id argument right before {@code "send_story_like"}, or null otherwise. */
    static String extractSendLikeMediaId(Object[] args) {
        int actionIdx = -1;
        for (int i = 0; i < args.length; i++) {
            if (ACTION_SEND_LIKE.equals(args[i])) {
                actionIdx = i;
                break;
            }
        }
        if (actionIdx <= 0) return null;
        for (int i = actionIdx - 1; i >= 0; i--) {
            if (args[i] instanceof String s && !s.isEmpty()) return s;
        }
        return null;
    }
}
