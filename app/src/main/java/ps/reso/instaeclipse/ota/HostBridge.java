package ps.reso.instaeclipse.ota;

import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.util.function.BiFunction;
import java.util.function.Function;

import io.github.libxposed.api.XposedInterface;

/**
 * Loader side of the line between the framework and an update. Frameworks rename the libxposed
 * classes inside the process, so an update can't link to them; everything crosses here as plain
 * Java types. {@link RemoteFramework} is the other end. The operations are a contract:
 * see {@link Ota#LOADER}.
 */
public final class HostBridge implements BiFunction<String, Object[], Object> {
    private final XposedInterface api;

    public HostBridge(XposedInterface api) { this.api = api; }

    @Override public Object apply(String op, Object[] a) {
        try {
            return run(op, a);
        } catch (Throwable t) {
            throw sneaky(t);
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private Object run(String op, Object[] a) throws Throwable {
        switch (op) {
            case "hook": { // executable, priority, exception mode or null, id or null, interceptor -> Runnable that unhooks
                Function<Object[], Object> interceptor = (Function<Object[], Object>) a[4];
                XposedInterface.HookBuilder b = api.hook((Executable) a[0]).setPriority((Integer) a[1]);
                if (a[2] != null) b.setExceptionMode(XposedInterface.ExceptionMode.valueOf((String) a[2]));
                if (a[3] != null && api.getApiVersion() >= 102) b.setId((String) a[3]);
                XposedInterface.HookHandle h = b.intercept(chain -> {
                    BiFunction<Object, Object[], Object> proceed = (self, args) -> {
                        try {
                            return self == null ? chain.proceed(args) : chain.proceedWith(self, args);
                        } catch (Throwable t) {
                            throw sneaky(t);
                        }
                    };
                    return interceptor.apply(new Object[] { chain.getExecutable(), chain.getThisObject(), chain.getArgs(), proceed });
                });
                return (Runnable) h::unhook;
            }
            case "invoke": { // member, "invoke" | "special" | "new", this, args; always the original, without hooks
                Object[] args = (Object[]) a[3];
                if (a[0] instanceof Method) {
                    XposedInterface.Invoker i = api.getInvoker((Method) a[0]);
                    i.setType(XposedInterface.Invoker.Type.ORIGIN);
                    return "special".equals(a[1]) ? i.invokeSpecial(a[2], args) : i.invoke(a[2], args);
                }
                XposedInterface.CtorInvoker i = api.getInvoker((Constructor<?>) a[0]);
                i.setType(XposedInterface.Invoker.Type.ORIGIN);
                return "new".equals(a[1]) ? i.newInstance(args) : "special".equals(a[1]) ? i.invokeSpecial(a[2], args) : i.invoke(a[2], args);
            }
            case "deoptimize": return api.deoptimize((Executable) a[0]);
            case "log":
                if (a[3] == null) api.log((Integer) a[0], (String) a[1], (String) a[2]);
                else api.log((Integer) a[0], (String) a[1], (String) a[2], (Throwable) a[3]);
                return null;
            case "prefs": return api.getRemotePreferences((String) a[0]);
            case "module": return api.getModuleApplicationInfo();
            case "framework": return new Object[] { api.getApiVersion(), api.getFrameworkName(), api.getFrameworkVersion(),
                    api.getFrameworkVersionCode(), api.getFrameworkProperties() };
            default: throw new UnsupportedOperationException(op);
        }
    }

    /** Throws anything as if unchecked: Instagram's own exceptions have to pass through unchanged. */
    @SuppressWarnings("unchecked")
    static <T extends Throwable> RuntimeException sneaky(Throwable t) throws T { throw (T) t; }
}
