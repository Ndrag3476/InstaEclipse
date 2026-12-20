package ps.reso.instaeclipse.mods.feed;

import android.annotation.SuppressLint;
import android.content.Context;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindClass;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.ClassMatcher;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.ClassData;
import org.luckypray.dexkit.result.FieldData;
import org.luckypray.dexkit.result.MethodData;
import org.luckypray.dexkit.result.UsingFieldData;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.utils.core.DexKitCache;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;
import ps.reso.instaeclipse.utils.feature.FeatureCatalog;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Hides the Repost and Save buttons of the post action bar (like, comment, share, repost, save),
 * separately for Home and for posts anywhere else.
 *
 * <p>On Instagram 452+ that bar is a Litho component, so there is no view to hide. Instead:
 * <ul>
 *   <li><b>Bar component</b>: its render method is the only one using both
 *   {@code "getShareComponent"} and {@code "onUfiVisible"} (X.05Gd.A0p on 459, X.03mI.A0q on
 *   454). It reads a data-class "bar model" (X.05B2 on 459) whose booleans say which buttons to
 *   draw, and holds the analytics module ({@code getModuleName()}, e.g. "feed_timeline").</li>
 *   <li><b>Save</b>: the save button is drawn only when one model boolean is true. In the render
 *   the model is read as "...show save (Z), save count shown (Z), save count (I), offset (J)...",
 *   the same order on 454 and 459, so the save flag is the boolean read 3 before the model's
 *   long. Before each render the flag is set to false on the model when Save is hidden there.</li>
 *   <li><b>Repost</b>: drawn by its own small component, the only render method that uses the
 *   {@code reposts_ufi_icon} id (X.05Jy.A0p on 459). It returns no component when Repost is
 *   hidden there, as MyInsta does on 454 (X.08Ib.A0q).</li>
 * </ul>
 * Home is the main feed and its Following and Favorites views (same module names as MyInsta).
 * A post that is already on screen keeps its buttons until it is drawn again.
 */
public final class FeedUfiButtonsHook {

    private static final String TAG = "(InstaEclipse | FeedButtons) ";

    public static final String REPOST_HOME = "hide_repost_home";
    public static final String REPOST_OTHER = "hide_repost_other";
    public static final String SAVE_HOME = "hide_save_home";
    public static final String SAVE_OTHER = "hide_save_other";

    private static final String CACHE_SAVE_FIELD = "FeedUfi_saveField";

    private static final Set<String> HOME_MODULES = new java.util.HashSet<>(java.util.Arrays.asList(
            "feed_timeline", "feed_timeline_following", "feed_timeline_favorites",
            "feed_timeline_all", "feed_timeline_friends", "main_feed"));

    /** Per component class: the field holding the analytics module (null = none). */
    private static final Map<Class<?>, Field> MODULE_FIELDS = new ConcurrentHashMap<>();
    private static final Map<Class<?>, Field> MODEL_FIELDS = new ConcurrentHashMap<>();
    /** Models we changed, with their original save flag, so turning the option off restores it. */
    private static final Map<Object, Boolean> SAVE_ORIGINAL = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Set<String> LOGGED = ConcurrentHashMap.newKeySet();
    /** Bars whose model function is already wrapped. */
    private static final Map<Object, Boolean> WRAPPED = Collections.synchronizedMap(new WeakHashMap<>());

    private Field saveFlag;
    private Class<?> modelClass;

    public void install(DexKitBridge bridge, ClassLoader cl, Context context) {
        MethodData render = findBarRender(bridge);
        Method renderMethod = null;
        try {
            if (render != null) renderMethod = render.getMethodInstance(cl);
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ bar render: " + t);
        }
        if (renderMethod == null) {
            ModuleLog.line(TAG + "❌ action bar component not found");
            FeatureStatusTracker.setMissing("FeedUfiSave", "the post action bar was not found in this Instagram version");
            FeatureStatusTracker.setMissing("FeedUfiRepost", "the post action bar was not found in this Instagram version");
            return;
        }
        ModuleLog.line(TAG + "bar render " + renderMethod.getDeclaringClass().getName() + "." + renderMethod.getName());

        installSave(bridge, render, renderMethod, cl, context);
        installRepost(bridge, cl, context, renderMethod);
    }

    // ---- discovery ----------------------------------------------------------

    private static MethodData findBarRender(DexKitBridge bridge) {
        try {
            // Pre-460: both strings live inside the 1-arg render method itself.
            for (MethodData md : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                    .usingStrings("getShareComponent", "onUfiVisible").paramCount(1)))) {
                if (md.isMethod() && !Modifier.isStatic(md.getModifiers())
                        && !"void".equals(md.getReturnTypeName())) return md;
            }
            // 460+: getShareComponent was split into a private helper on the same component class.
            for (ClassData cd : DexKitQueryCache.findClass(bridge, FindClass.create().matcher(ClassMatcher.create()
                    .usingStrings("getShareComponent", "onUfiVisible")))) {
                for (MethodData md : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                        .declaredClass(cd.getName()).usingStrings("onUfiVisible").paramCount(1)))) {
                    if (md.isMethod() && !Modifier.isStatic(md.getModifiers())
                            && !"void".equals(md.getReturnTypeName())) return md;
                }
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ bar render query: " + t);
        }
        return null;
    }

    /**
     * The save flag: among the bar model's field reads in render order, the boolean read 3
     * before the model's long, with a boolean and an int between them. Exactly one match or none.
     */
    private Field findSaveFlag(MethodData render, ClassLoader cl) {
        try {
            if (DexKitCache.isCacheValid()) {
                String enc = DexKitCache.loadString(CACHE_SAVE_FIELD);
                if (enc != null && !enc.isEmpty()) {
                    Field f = DexKitCache.decodeField(enc, cl);
                    if (f != null) return f;
                }
            }
            List<FieldData> reads = new ArrayList<>();
            Map<String, Integer> boolReads = new HashMap<>();
            for (UsingFieldData uf : render.getUsingFields()) {
                if (!uf.getUsingType().isRead()) continue;
                FieldData fd = uf.getField();
                reads.add(fd);
                if ("boolean".equals(fd.getTypeName())) boolReads.merge(fd.getDeclaredClassName(), 1, Integer::sum);
            }
            String model = null;
            int best = 0;
            for (Map.Entry<String, Integer> e : boolReads.entrySet()) {
                if (e.getValue() > best) { best = e.getValue(); model = e.getKey(); }
            }
            if (model == null || best < 6) {
                return null;
            }
            List<FieldData> m = new ArrayList<>();
            for (FieldData fd : reads) if (model.equals(fd.getDeclaredClassName())) m.add(fd);
            Map<String, FieldData> hits = new HashMap<>();
            for (int i = 3; i < m.size(); i++) {
                if ("long".equals(m.get(i).getTypeName()) && "int".equals(m.get(i - 1).getTypeName())
                        && "boolean".equals(m.get(i - 2).getTypeName()) && "boolean".equals(m.get(i - 3).getTypeName())) {
                    hits.put(m.get(i - 3).getName(), m.get(i - 3));
                }
            }
            if (hits.size() != 1) {
                return null;
            }
            FieldData hit = hits.values().iterator().next();
            Field f = hit.getFieldInstance(cl);
            DexKitCache.saveString(CACHE_SAVE_FIELD, DexKitCache.encodeField(f));
            return f;
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ save flag: " + t);
            return null;
        }
    }

    // ---- save ---------------------------------------------------------------

    private void installSave(DexKitBridge bridge, MethodData render, Method renderMethod, ClassLoader cl, Context context) {
        saveFlag = findSaveFlag(render, cl);
        if (saveFlag == null) {
            if (installSaveHelper(bridge, cl, context, renderMethod)) return;
            ModuleLog.line(TAG + "⚠️ save flag and save helper not found");
            FeatureStatusTracker.setMissing("FeedUfiSave", "the save button switch was not found in this Instagram version");
            return;
        }
        saveFlag.setAccessible(true);
        modelClass = saveFlag.getDeclaringClass();
        try {
            XposedBridge.hookMethod(renderMethod, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                    boolean home = FeatureCatalog.on(SAVE_HOME), other = FeatureCatalog.on(SAVE_OTHER);
                    if (!home && !other && SAVE_ORIGINAL.isEmpty()) return;
                    try {
                        applySave(param.thisObject, home, other);
                    } catch (Throwable ignored) {
                    }
                }
            });
            FeatureStatusTracker.setHooked("FeedUfiSave");
            ModuleLog.line(TAG + "✅ save: " + modelClass.getName() + "." + saveFlag.getName());
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ save hook: " + t);
            FeatureStatusTracker.setMissing("FeedUfiSave", "the save button could not be hooked");
        }
    }

    /**
     * The bar reads its model through a {@code Function0} field (459: {@code A06.invoke()}), not
     * a model field. Wrap that function once per bar so every model it hands out passes through
     * {@link #applySaveTo}. Older versions that keep the model in a field are handled directly.
     */
    private void applySave(Object bar, boolean hideHome, boolean hideOther) throws IllegalAccessException {
        Object model = fieldOfType(bar, modelClass, MODEL_FIELDS);
        if (model != null) {
            applySaveTo(model, moduleName(bar), hideHome, hideOther);
            return;
        }
        if (WRAPPED.containsKey(bar)) return;
        WRAPPED.put(bar, Boolean.TRUE);
        for (Field f : bar.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers()) || !f.getType().isInterface()
                    || !"kotlin.jvm.functions.Function0".equals(f.getType().getName())) continue;
            f.setAccessible(true);
            Object orig = f.get(bar);
            if (orig == null || java.lang.reflect.Proxy.isProxyClass(orig.getClass())) continue;
            Class<?> fn = f.getType();
            Object proxy = java.lang.reflect.Proxy.newProxyInstance(fn.getClassLoader(), new Class<?>[]{fn}, (p, m, a) -> {
                Object r;
                try {
                    r = m.invoke(orig, a);
                } catch (java.lang.reflect.InvocationTargetException e) {
                    throw e.getCause();
                }
                if ("invoke".equals(m.getName()) && r != null && modelClass.isInstance(r)) {
                    try {
                        applySaveTo(r, moduleName(bar), FeatureCatalog.on(SAVE_HOME), FeatureCatalog.on(SAVE_OTHER));
                    } catch (Throwable ignored) {
                    }
                }
                return r;
            });
            f.set(bar, proxy);
        }
    }

    private void applySaveTo(Object model, String module, boolean hideHome, boolean hideOther) throws IllegalAccessException {
        boolean hide = isHome(module) ? hideHome : hideOther;
        if (hide) {
            boolean cur = saveFlag.getBoolean(model);
            if (!SAVE_ORIGINAL.containsKey(model)) SAVE_ORIGINAL.put(model, cur);
            if (cur) {
                saveFlag.setBoolean(model, false);
                logOnce("save hidden on " + module);
            }
        } else {
            Boolean orig = SAVE_ORIGINAL.remove(model);
            if (orig != null && orig) saveFlag.setBoolean(model, true);
        }
    }

    /**
     * 460+: the bar component delegates the save button to a private helper method on itself
     * referencing {@code drawable/ufi_save_icon} that returns {@code null} when hidden.
     */
    @SuppressLint("DiscouragedApi")
    private boolean installSaveHelper(DexKitBridge bridge, ClassLoader cl, Context context, Method barRender) {
        int iconId = 0;
        try {
            if (context != null) {
                iconId = context.getResources().getIdentifier("ufi_save_icon", "drawable", context.getPackageName());
            }
        } catch (Throwable ignored) {
        }
        if (iconId == 0) return false;
        int hooked = 0;
        try {
            for (MethodData md : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                    .declaredClass(barRender.getDeclaringClass().getName()).usingNumbers(iconId)))) {
                try {
                    if (!md.isMethod()) continue;
                    Method m = md.getMethodInstance(cl);
                    if (Modifier.isStatic(m.getModifiers()) || m.getReturnType() == void.class) continue;
                    m.setAccessible(true);
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                            boolean home = FeatureCatalog.on(SAVE_HOME), other = FeatureCatalog.on(SAVE_OTHER);
                            if (!home && !other) return;
                            try {
                                String module = moduleName(param.thisObject);
                                if (isHome(module) ? home : other) {
                                    param.setResult(null);
                                    logOnce("save hidden on " + module);
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    });
                    hooked++;
                    ModuleLog.line(TAG + "✅ save helper: " + m.getDeclaringClass().getName() + "." + m.getName());
                } catch (Throwable t) {
                    ModuleLog.line(TAG + "⚠️ save helper candidate: " + t);
                }
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ save helper query: " + t);
        }
        if (hooked > 0) {
            FeatureStatusTracker.setHooked("FeedUfiSave");
            return true;
        }
        return false;
    }

    // ---- repost -------------------------------------------------------------

    @SuppressLint("DiscouragedApi")
    private void installRepost(DexKitBridge bridge, ClassLoader cl, Context context, Method barRender) {
        int iconId = 0;
        try {
            if (context != null) {
                iconId = context.getResources().getIdentifier("reposts_ufi_icon", "id", context.getPackageName());
            }
        } catch (Throwable ignored) {
        }
        if (iconId == 0) {
            ModuleLog.line(TAG + "❌ reposts_ufi_icon id not found");
            FeatureStatusTracker.setMissing("FeedUfiRepost", "the repost button was not found in this Instagram version");
            return;
        }
        Class<?> ctxType = barRender.getParameterTypes()[0];
        Class<?> outType = barRender.getReturnType();
        int hooked = 0;
        try {
            for (MethodData md : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                    .usingNumbers(iconId).paramCount(1)))) {
                try {
                    if (!md.isMethod()) continue;
                    Method m = md.getMethodInstance(cl);
                    if (Modifier.isStatic(m.getModifiers()) || m.getParameterTypes()[0] != ctxType
                            || m.getReturnType() != outType) continue;
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                            boolean home = FeatureCatalog.on(REPOST_HOME), other = FeatureCatalog.on(REPOST_OTHER);
                            if (!home && !other) return;
                            try {
                                String module = moduleName(param.thisObject);
                                if (isHome(module) ? home : other) {
                                    param.setResult(null);   // no component: nothing is drawn
                                    logOnce("repost hidden on " + module);
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    });
                    hooked++;
                    ModuleLog.line(TAG + "repost component " + m.getDeclaringClass().getName() + "." + m.getName());
                } catch (Throwable t) {
                    ModuleLog.line(TAG + "⚠️ repost candidate: " + t);
                }
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ repost query: " + t);
        }
        if (hooked > 0) {
            FeatureStatusTracker.setHooked("FeedUfiRepost");
            ModuleLog.line(TAG + "✅ repost: " + hooked + " component(s)");
        } else {
            ModuleLog.line(TAG + "❌ repost component not found");
            FeatureStatusTracker.setMissing("FeedUfiRepost", "the repost button was not found in this Instagram version");
        }
    }

    // ---- helpers ------------------------------------------------------------

    private static boolean isHome(String module) {
        return module != null && HOME_MODULES.contains(module);
    }

    /** The component's analytics module name ("feed_timeline", "profile", ...), or null. */
    static String moduleName(Object component) {
        if (component == null) return null;
        Class<?> c = component.getClass();
        Field f = MODULE_FIELDS.get(c);
        if (f == null && !MODULE_FIELDS.containsKey(c)) {
            for (Field cand : c.getDeclaredFields()) {
                if (Modifier.isStatic(cand.getModifiers()) || cand.getType().isPrimitive()) continue;
                if (moduleGetter(cand.getType()) != null) {
                    cand.setAccessible(true);
                    f = cand;
                    break;
                }
            }
            if (f != null) MODULE_FIELDS.put(c, f);
        }
        if (f == null) return null;
        try {
            Object m = f.get(component);
            if (m == null) return null;
            Method g = moduleGetter(m.getClass());
            return g == null ? null : (String) g.invoke(m);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Method moduleGetter(Class<?> type) {
        try {
            Method g = type.getMethod("getModuleName");
            return g.getReturnType() == String.class && g.getParameterTypes().length == 0 ? g : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Object fieldOfType(Object owner, Class<?> type, Map<Class<?>, Field> cache) throws IllegalAccessException {
        Class<?> c = owner.getClass();
        Field f = cache.get(c);
        if (f == null) {
            for (Field cand : c.getDeclaredFields()) {
                if (!Modifier.isStatic(cand.getModifiers()) && cand.getType() == type) {
                    cand.setAccessible(true);
                    f = cand;
                    break;
                }
            }
            if (f == null) return null;
            cache.put(c, f);
        }
        return f.get(owner);
    }

    private static void logOnce(String msg) {
        if (LOGGED.add(msg)) ModuleLog.line(TAG + msg);
    }
}
