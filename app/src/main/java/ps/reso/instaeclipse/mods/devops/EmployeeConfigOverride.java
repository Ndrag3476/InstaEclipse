package ps.reso.instaeclipse.mods.devops;

import org.luckypray.dexkit.DexKitBridge;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import ps.reso.instaeclipse.Xposed.Module;
import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.utils.core.DexKitCache;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Answers "true" for the employee MobileConfig flag wherever Instagram reads it.
 *
 * <p>Hooking the shared employee gate ({@code X.06ka.A00} on 457) is not enough: R8 inlines the
 * same read into other gates. On 457.0.0.55.73 the Developer options deep link
 * ({@code UserSessionUrlHandlerActivity}, path {@code settings_devoptions}) checks
 * {@code X.02ua.A00(UserSession)}, which calls {@code MobileConfigUnsafeContext.BNi(J)} with the
 * employee id 36310778801815814 itself, so the screen never opened.
 *
 * <p>The id changes per build and DexKit cannot report a method's number constants, so it is
 * learned at runtime: the first time the resolved gate runs, its single MobileConfig read is
 * recorded (thread-local, only inside that call) and cached per build. From then on every
 * boolean MobileConfig read of that id returns true while Developer options are on.
 */
public final class EmployeeConfigOverride {

    private static final String TAG = "(InstaEclipse | DevOptionsConfig): ";
    static final String MC_CLASS = "com.facebook.mobileconfig.factory.MobileConfigUnsafeContext";
    static final String CACHE_KEY = "DevOptionsEmployeeConfigId";

    private static final ThreadLocal<Boolean> CAPTURE = new ThreadLocal<>();
    private static volatile long employeeId;
    private static volatile boolean installed;

    private EmployeeConfigOverride() { }

    /** The learned id, or 0. */
    public static long employeeId() { return employeeId; }

    /** Before the original gate runs: record its MobileConfig id if it is still unknown. */
    static boolean beginCapture() {
        if (employeeId != 0 || !installed) return false;
        CAPTURE.set(Boolean.TRUE);
        return true;
    }

    static void endCapture() { CAPTURE.remove(); }

    /** Pure decision, unit-tested: should a boolean MobileConfig read of {@code id} be forced on? */
    static boolean force(boolean devEnabled, long id, long known) {
        return devEnabled && known != 0 && id == known;
    }

    /** Hooks the (long)->boolean getters of every MobileConfigUnsafeContext implementation. */
    public static void install(DexKitBridge bridge) {
        if (installed) return;
        try {
            String cached = DexKitCache.isCacheValid() ? DexKitCache.loadString(CACHE_KEY) : null;
            if (cached != null) {
                try { employeeId = Long.parseLong(cached); } catch (NumberFormatException ignored) { }
            }
            Class<?> mc = Class.forName(MC_CLASS, false, Module.hostClassLoader);
            Set<String> names = new LinkedHashSet<>();
            for (Method m : mc.getMethods()) {
                if (m.getReturnType() == boolean.class && m.getParameterCount() == 1
                        && m.getParameterTypes()[0] == long.class) names.add(m.getName());
            }
            if (names.isEmpty()) {
                ModuleLog.line(TAG + "❌ no (long)->boolean getter on " + MC_CLASS);
                return;
            }
            List<Method> targets = new ArrayList<>();
            for (String name : names) {
                for (MethodData md : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                        .name(name).returnType("boolean").paramTypes("long")))) {
                    try {
                        Method m = md.getMethodInstance(Module.hostClassLoader);
                        Class<?> owner = m.getDeclaringClass();
                        if (owner.isInterface() || Modifier.isAbstract(m.getModifiers())) continue;
                        if (!mc.isAssignableFrom(owner)) continue; // same obfuscated name, other API
                        targets.add(m);
                    } catch (Throwable ignored) { }
                }
            }
            XC_MethodHook hook = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (!FeatureFlags.isDevEnabled) return;
                    Object a = param.args.length == 1 ? param.args[0] : null;
                    if (!(a instanceof Long)) return;
                    long id = (Long) a;
                    if (CAPTURE.get() == Boolean.TRUE) {
                        CAPTURE.remove(); // the gate's first read is the employee flag
                        employeeId = id;
                        DexKitCache.saveString(CACHE_KEY, Long.toString(id));
                        ModuleLog.line(TAG + "learned employee config id " + id);
                    }
                    if (force(true, id, employeeId)) param.setResult(true);
                }
            };
            for (Method m : targets) XposedBridge.hookMethod(m, hook);
            installed = !targets.isEmpty();
            ModuleLog.line(TAG + (installed ? "✅ " : "❌ ") + "hooked " + targets.size()
                    + " MobileConfig getter(s); id " + (employeeId == 0 ? "learned on first gate call" : employeeId));
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ " + t);
        }
    }
}
