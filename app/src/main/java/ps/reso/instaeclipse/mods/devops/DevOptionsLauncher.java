package ps.reso.instaeclipse.mods.devops;

import android.app.Activity;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import ps.reso.instaeclipse.Xposed.Module;
import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.utils.core.DexKitCache;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;
import ps.reso.instaeclipse.utils.core.StringTables;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Opens Instagram's own Developer options screen the way Instagram does.
 *
 * <p>On IG 459 every entry point ends in one launcher, {@code X.0XPD.A02(Context, FragmentActivity,
 * UserSession)}: it loads the on-demand "devoptions" app module (not shipped in the APK, Instagram
 * downloads it), then pushes {@code DeveloperOptionsPluginImpl.getDeveloperOptionsFragment()} with
 * its fragment navigator. The {@code settings_devoptions} deep link reaches it through
 * {@code UserSessionUrlHandlerActivity} (SettingsUrlHandlerActivity branch) only when the gate
 * {@code X.02zj.A00(UserSession)} passes; otherwise the activity just finishes, which is the
 * "nothing happens" seen on 459. That gate reads its own MobileConfig id (36310778801815811 on
 * 459) or a user flag, so the employee gate hook does not reach it.
 *
 * <p>Both are found from {@code X.0ZlU.Et3}, the only method with the literal
 * "internal_settings_access_fail": it calls the gate and then the launcher. Fallback anchor: the
 * Callable that calls the non-obfuscated {@code getDeveloperOptionsFragment} is created only by
 * the launcher.
 */
public final class DevOptionsLauncher {

    private static final String TAG = "(InstaEclipse | DevOptionsLaunch): ";
    private static final String SESSION = "com.instagram.common.session.UserSession";
    private static final String CONTEXT = "android.content.Context";
    private static final String FRAGMENT_ACTIVITY = "androidx.fragment.app.FragmentActivity";
    private static final String PLUGIN = "instagram.features.devoptions.plugins.DeveloperOptionsPluginImpl";
    private static final String KEY_LAUNCHER = "DevOptionsLauncher";
    private static final String KEY_GATE = "DevOptionsLaunchGate";

    private static volatile Method launcher;
    private static volatile Method gate;
    private static volatile Object lastSession;
    private static boolean gateLogged;

    private DevOptionsLauncher() { }

    /** Finds the launcher and its gate; hooks the gate while Developer options are on. */
    public static void install(DexKitBridge bridge) {
        try {
            resolve(bridge);
        } catch (Throwable t) {
            ModuleLog.line(TAG + "resolve failed: " + t);
        }
        ModuleLog.line(TAG + "launcher=" + describe(launcher) + ", gate=" + describe(gate));
        if (gate != null && FeatureFlags.isDevEnabled) hookGate(gate);
    }

    private static void resolve(DexKitBridge bridge) {
        ClassLoader cl = Module.hostClassLoader;
        if (DexKitCache.isCacheValid()) {
            launcher = DexKitCache.loadMethod(KEY_LAUNCHER, cl);
            gate = DexKitCache.loadMethod(KEY_GATE, cl);
            if (launcher != null && gate != null) return;
        }
        if (bridge == null) return;

        MethodData launcherData = null;

        // Anchor 1: the "Internal Settings are only accessible to employees" handler.
        List<MethodData> owners = StringTables.findMethodUsingStrings(bridge, null, "internal_settings_access_fail");
        ModuleLog.line(TAG + "anchor 'internal_settings_access_fail' methods: " + owners.size());
        for (MethodData owner : owners) {
            for (MethodData inv : owner.getInvokes()) {
                if (!inv.isMethod()) continue;
                if (launcher == null && isLauncherShape(inv)) {
                    launcher = bind(inv);
                    if (launcher != null) launcherData = inv;
                }
                else if (gate == null && isGateShape(inv)) gate = bind(inv);
            }
            if (launcher != null && gate != null) break;
        }

        // Anchor 2: the Callable that asks the plugin for the fragment is built only by the launcher.
        if (launcher == null) {
            List<MethodData> callables = DexKitQueryCache.findMethod(bridge, FindMethod.create()
                    .matcher(MethodMatcher.create().addInvoke(MethodMatcher.create()
                            .declaredClass(PLUGIN).name("getDeveloperOptionsFragment"))));
            ModuleLog.line(TAG + "getDeveloperOptionsFragment callers: " + callables.size());
            for (MethodData callable : callables) {
                List<MethodData> builders = DexKitQueryCache.findMethod(bridge, FindMethod.create()
                        .matcher(MethodMatcher.create()
                                .paramTypes(CONTEXT, FRAGMENT_ACTIVITY, SESSION)
                                .returnType("void")
                                .addInvoke(MethodMatcher.create()
                                        .declaredClass(callable.getClassName()).name("<init>"))));
                for (MethodData b : builders) {
                    launcher = bind(b);
                    if (launcher != null) { launcherData = b; break; }
                }
                if (launcher != null) break;
            }
        }

        // Gate fallback: the static (UserSession)->boolean that most launcher callers check first.
        if (launcherData != null && gate == null) {
            try {
                MethodData ld = launcherData;
                Map<String, Integer> votes = new HashMap<>();
                Map<String, MethodData> byKey = new HashMap<>();
                if (ld != null) {
                    for (MethodData caller : DexKitQueryCache.callers(bridge, ld)) {
                        Set<String> seen = new HashSet<>();
                        for (MethodData inv : caller.getInvokes()) {
                            if (!inv.isMethod() || !isGateShape(inv) || !seen.add(inv.getDescriptor())) continue;
                            votes.merge(inv.getDescriptor(), 1, Integer::sum);
                            byKey.put(inv.getDescriptor(), inv);
                        }
                    }
                }
                String best = null; int bestVotes = 1;
                for (Map.Entry<String, Integer> e : votes.entrySet()) {
                    if (e.getValue() > bestVotes) { best = e.getKey(); bestVotes = e.getValue(); }
                }
                if (best != null) gate = bind(byKey.get(best));
            } catch (Throwable t) {
                ModuleLog.line(TAG + "gate fallback failed: " + t);
            }
        }

        if (launcher != null) DexKitCache.saveMethod(KEY_LAUNCHER, launcher);
        if (gate != null) DexKitCache.saveMethod(KEY_GATE, gate);
    }

    private static boolean isLauncherShape(MethodData m) {
        List<String> p = m.getParamTypeNames();
        return "void".equals(m.getReturnTypeName()) && p.size() == 3
                && CONTEXT.equals(p.get(0)) && FRAGMENT_ACTIVITY.equals(p.get(1)) && SESSION.equals(p.get(2));
    }

    private static boolean isGateShape(MethodData m) {
        List<String> p = m.getParamTypeNames();
        return Modifier.isStatic(m.getModifiers()) && "boolean".equals(m.getReturnTypeName())
                && p.size() == 1 && SESSION.equals(p.get(0));
    }

    private static Method bind(MethodData m) {
        try {
            Method r = m.getMethodInstance(Module.hostClassLoader);
            r.setAccessible(true);
            return r;
        } catch (Throwable t) {
            ModuleLog.line(TAG + "bind failed for " + m.getDescriptor() + ": " + t);
            return null;
        }
    }

    private static void hookGate(Method m) {
        try {
            XposedBridge.hookMethod(m, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.args.length > 0 && param.args[0] != null) lastSession = param.args[0];
                    if (!FeatureFlags.isDevEnabled || param.hasThrowable()) return;
                    if (!Boolean.TRUE.equals(param.getResult())) param.setResult(true);
                    if (!gateLogged) {
                        gateLogged = true;
                        ModuleLog.line(TAG + "developer options gate passed (forced true)");
                    }
                }
            });
            ModuleLog.line(TAG + "gate hooked: " + describe(m));
        } catch (Throwable t) {
            ModuleLog.line(TAG + "gate hook failed: " + t);
        }
    }

    /**
     * Calls Instagram's launcher on {@code activity}. Returns false (with the reason logged) when
     * it cannot, so the caller can fall back to the deep link. Must run on the main thread.
     */
    public static boolean open(Activity activity) {
        Method m = launcher;
        if (m == null) {
            ModuleLog.line(TAG + "direct launch skipped: launcher not resolved on this build");
            return false;
        }
        try {
            ClassLoader cl = Module.hostClassLoader;
            Class<?> fa = Class.forName(FRAGMENT_ACTIVITY, false, cl);
            if (!fa.isInstance(activity)) {
                ModuleLog.line(TAG + "direct launch skipped: " + activity.getClass().getName() + " is not a FragmentActivity");
                return false;
            }
            Object session = sessionOf(activity);
            if (session == null) {
                ModuleLog.line(TAG + "direct launch skipped: no UserSession on " + activity.getClass().getName());
                return false;
            }
            Object receiver = null;
            if (!Modifier.isStatic(m.getModifiers())) {
                receiver = singletonOf(m.getDeclaringClass());
                if (receiver == null) {
                    ModuleLog.line(TAG + "direct launch skipped: no instance of " + m.getDeclaringClass().getName());
                    return false;
                }
            }
            ModuleLog.line(TAG + "calling " + describe(m) + " on " + activity.getClass().getName());
            m.invoke(receiver, activity, activity, session);
            ModuleLog.line(TAG + "launcher returned; Instagram now loads the devoptions module and opens the screen");
            return true;
        } catch (Throwable t) {
            Throwable cause = t instanceof java.lang.reflect.InvocationTargetException && t.getCause() != null ? t.getCause() : t;
            ModuleLog.line(TAG + "direct launch failed: " + cause);
            return false;
        }
    }

    private static Object sessionOf(Activity activity) {
        for (Class<?> c = activity.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Method g : c.getDeclaredMethods()) {
                if (g.getParameterCount() != 0 || Modifier.isStatic(g.getModifiers())) continue;
                if (!"getSession".equals(g.getName()) && !g.getReturnType().getName().equals(SESSION)) continue;
                try {
                    g.setAccessible(true);
                    Object s = g.invoke(activity);
                    if (s != null && s.getClass().getName().equals(SESSION)) return s;
                } catch (Throwable ignored) { }
            }
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || !f.getType().getName().equals(SESSION)) continue;
                try {
                    f.setAccessible(true);
                    Object s = f.get(activity);
                    if (s != null) return s;
                } catch (Throwable ignored) { }
            }
        }
        Object s = lastSession;
        if (s != null) ModuleLog.line(TAG + "using the UserSession last seen by the gate");
        return s;
    }

    private static Object singletonOf(Class<?> c) {
        for (Field f : c.getDeclaredFields()) {
            if (!Modifier.isStatic(f.getModifiers()) || f.getType() != c) continue;
            try {
                f.setAccessible(true);
                Object v = f.get(null);
                if (v != null) return v;
            } catch (Throwable ignored) { }
        }
        try {
            java.lang.reflect.Constructor<?> k = c.getDeclaredConstructor();
            k.setAccessible(true);
            return k.newInstance();
        } catch (Throwable t) {
            return null;
        }
    }

    private static String describe(Method m) {
        return m == null ? "none" : m.getDeclaringClass().getName() + "." + m.getName();
    }
}
