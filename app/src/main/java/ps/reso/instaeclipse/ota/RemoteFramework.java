package ps.reso.instaeclipse.ota;

import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.os.ParcelFileDescriptor;

import java.io.FileNotFoundException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Function;

import io.github.libxposed.api.XposedInterface;

/**
 * Update side of {@link HostBridge}: the libxposed API as the hooks know it, carried over plain
 * Java types. Only what this module uses; the rest says so loudly.
 */
public final class RemoteFramework implements XposedInterface {
    private final BiFunction<String, Object[], Object> host;

    public RemoteFramework(BiFunction<String, Object[], Object> host) { this.host = host; }

    private Object call(String op, Object... args) { return host.apply(op, args); }

    private Object about(int i) { return ((Object[]) call("framework"))[i]; }

    @Override public int getApiVersion() { return (Integer) about(0); }
    @Override public String getFrameworkName() { return (String) about(1); }
    @Override public String getFrameworkVersion() { return (String) about(2); }
    @Override public long getFrameworkVersionCode() { return (Long) about(3); }
    @Override public long getFrameworkProperties() { return (Long) about(4); }
    @Override public boolean deoptimize(Executable e) { return (Boolean) call("deoptimize", e); }
    @Override public void log(int priority, String tag, String text) { call("log", priority, tag, text, null); }
    @Override public void log(int priority, String tag, String text, Throwable t) { call("log", priority, tag, text, t); }
    @Override public SharedPreferences getRemotePreferences(String group) { return (SharedPreferences) call("prefs", group); }
    @Override public ApplicationInfo getModuleApplicationInfo() { return (ApplicationInfo) call("module"); }
    @Override public HookBuilder hook(Executable target) { return new Builder(target); }
    @Override public Invoker<?, Method> getInvoker(Method m) { return new MethodCall(m); }
    @Override public <T> CtorInvoker<T> getInvoker(Constructor<T> c) { return new CtorCall<>(c); }
    @Override public HookBuilder hookClassInitializer(Class<?> c) { throw new UnsupportedOperationException(); }
    @Override public String[] listRemoteFiles() { throw new UnsupportedOperationException(); }
    @Override public ParcelFileDescriptor openRemoteFile(String name) throws FileNotFoundException { throw new UnsupportedOperationException(); }

    private final class Builder implements HookBuilder {
        private final Executable target;
        private int priority = PRIORITY_DEFAULT;
        private String mode, id;

        Builder(Executable target) { this.target = target; }

        @Override public HookBuilder setPriority(int p) { priority = p; return this; }
        @Override public HookBuilder setExceptionMode(ExceptionMode m) { mode = m.name(); return this; }
        @Override public HookBuilder setId(String s) { id = s; return this; }

        @Override public HookHandle intercept(Hooker hooker) {
            Function<Object[], Object> interceptor = call -> {
                try {
                    return hooker.intercept(new Link(call));
                } catch (Throwable t) {
                    throw HostBridge.sneaky(t);
                }
            };
            Runnable unhook = (Runnable) call("hook", target, priority, mode, id, interceptor);
            return new HookHandle() {
                @Override public Executable getExecutable() { return target; }
                @Override public void unhook() { unhook.run(); }
                @Override public String getId() { return id; }
                @Override public HookHandle replaceHook(Hooker h) { throw new UnsupportedOperationException(); }
            };
        }
    }

    /** One call to a hooked method. */
    private static final class Link implements Chain {
        private final Object[] call; // executable, this, args, proceed

        Link(Object[] call) { this.call = call; }

        @SuppressWarnings("unchecked")
        private Object go(Object self, Object[] args) { return ((BiFunction<Object, Object[], Object>) call[3]).apply(self, args); }

        @Override public Executable getExecutable() { return (Executable) call[0]; }
        @Override public Object getThisObject() { return call[1]; }
        @SuppressWarnings("unchecked")
        @Override public List<Object> getArgs() { return (List<Object>) call[2]; }
        @Override public Object getArg(int i) { return getArgs().get(i); }
        @Override public Object proceed() { return go(null, getArgs().toArray()); }
        @Override public Object proceed(Object[] args) { return go(null, args); }
        @Override public Object proceedWith(Object self) { return go(self, getArgs().toArray()); }
        @Override public Object proceedWith(Object self, Object[] args) { return go(self, args); }
    }

    /** Only the original is offered: running the other hooks too is never wanted here. */
    private static void originOnly(Invoker.Type t) {
        if (!(t instanceof Invoker.Type.Origin)) throw new UnsupportedOperationException();
    }

    @SuppressWarnings("rawtypes")
    private final class MethodCall implements Invoker {
        private final Method m;

        MethodCall(Method m) { this.m = m; }

        @Override public Invoker setType(Type t) { originOnly(t); return this; }
        @Override public Object invoke(Object self, Object... args) { return call("invoke", m, "invoke", self, args); }
        @Override public Object invokeSpecial(Object self, Object... args) { return call("invoke", m, "special", self, args); }
    }

    private final class CtorCall<T> implements CtorInvoker<T> {
        private final Constructor<T> c;

        CtorCall(Constructor<T> c) { this.c = c; }

        @Override public CtorInvoker<T> setType(Type t) { originOnly(t); return this; }
        @Override public Object invoke(Object self, Object... args) { return call("invoke", c, "invoke", self, args); }
        @Override public Object invokeSpecial(Object self, Object... args) { return call("invoke", c, "special", self, args); }
        @SuppressWarnings("unchecked")
        @Override public T newInstance(Object... args) { return (T) call("invoke", c, "new", null, args); }
        @Override public <U> U newInstanceSpecial(Class<U> sub, Object... args) { throw new UnsupportedOperationException(); }
    }
}
