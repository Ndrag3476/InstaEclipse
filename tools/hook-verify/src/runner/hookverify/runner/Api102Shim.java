package hookverify.runner;

import hookverify.Recorder;

import java.lang.reflect.Executable;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;

/**
 * Offline stand-in for the libxposed API 102 framework ("adapt the harness so it
 * tests the new abstraction rather than legacy Xposed stubs").
 *
 * <p>Attached to the module's {@code compat.XposedBridge} before any step runs. A hook request
 * goes through the module's real adapter ({@code compat.XposedBridge.hookMethod} ->
 * {@code XposedInterface.hook(...).setPriority(...).setExceptionMode(...).intercept(...)}) and is
 * recorded here with the same validity rules ART/LSPosed apply (no interfaces, no abstract
 * methods). Nothing is executed. Remote preferences are reported unavailable
 * ({@code getFrameworkProperties() == 0}) so the fallback paths run, as on a framework without
 * PROP_CAP_REMOTE.
 *
 * <p>Built with reflection and {@link Proxy} so the harness compiles without the API jar; the
 * classes come from the module class loader. No-op when the module has no compat bridge (legacy
 * {@code main}), so the same harness still reproduces the legacy baseline.
 */
final class Api102Shim {
    private Api102Shim() {}

    static boolean attach(ClassLoader moduleLoader) {
        final Class<?> api, builder, handle, bridge;
        try {
            api = Class.forName("io.github.libxposed.api.XposedInterface", false, moduleLoader);
            builder = Class.forName("io.github.libxposed.api.XposedInterface$HookBuilder", false, moduleLoader);
            handle = Class.forName("io.github.libxposed.api.XposedInterface$HookHandle", false, moduleLoader);
            bridge = Class.forName("ps.reso.instaeclipse.compat.XposedBridge", true, moduleLoader);
        } catch (ClassNotFoundException e) {
            System.out.println("[hook-verify] API 102 shim: not attached (" + e.getMessage() + " missing; legacy module)");
            return false;
        }
        Object fw = Proxy.newProxyInstance(moduleLoader, new Class<?>[]{api}, (proxy, m, a) -> {
            switch (m.getName()) {
                case "hook": return newBuilder(moduleLoader, builder, handle, (Executable) a[0]);
                case "getFrameworkProperties": return 0L;
                case "getApiVersion": return 102;
                case "getFrameworkName": return "hook-verify";
                case "getFrameworkVersion": return "offline";
                case "getFrameworkVersionCode": return 0L;
                case "deoptimize": return true;
                case "log": Recorder.log("XposedInterface.log: " + java.util.Arrays.toString(a)); return null;
                case "hashCode": return System.identityHashCode(proxy);
                case "equals": return proxy == a[0];
                case "toString": return "hook-verify XposedInterface";
                default:
                    throw new UnsupportedOperationException("hook-verify shim: XposedInterface." + m.getName());
            }
        });
        try {
            Method attach = bridge.getMethod("attach", api);
            attach.invoke(null, fw);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("cannot attach API 102 shim", e);
        }
        System.out.println("[hook-verify] API 102 shim attached to compat.XposedBridge");
        return true;
    }

    private static Object newBuilder(ClassLoader cl, Class<?> builder, Class<?> handle, Executable target) {
        final Object[] self = new Object[1];
        self[0] = Proxy.newProxyInstance(cl, new Class<?>[]{builder}, (proxy, m, a) -> {
            switch (m.getName()) {
                case "setPriority": case "setExceptionMode": return proxy;
                case "intercept": case "replaceHook": return install(cl, handle, target);
                case "hashCode": return System.identityHashCode(proxy);
                case "equals": return proxy == a[0];
                case "toString": return "HookBuilder(" + target + ")";
                default: throw new UnsupportedOperationException("hook-verify shim: HookBuilder." + m.getName());
            }
        });
        return self[0];
    }

    private static Object install(ClassLoader cl, Class<?> handle, Executable target) {
        Member m = target;
        if (m.getDeclaringClass().isInterface())
            throw new IllegalArgumentException("Cannot hook interfaces: " + m);
        if (Modifier.isAbstract(m.getModifiers()))
            throw new IllegalArgumentException("Cannot hook abstract methods: " + m);
        Recorder.hook(m);
        return Proxy.newProxyInstance(cl, new Class<?>[]{handle}, (proxy, hm, a) -> {
            switch (hm.getName()) {
                case "unhook": return null;
                case "getExecutable": return target;
                case "hashCode": return System.identityHashCode(proxy);
                case "equals": return proxy == a[0];
                default: return "HookHandle(" + target + ")";
            }
        });
    }
}
