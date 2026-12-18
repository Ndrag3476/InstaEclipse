package ps.reso.instaeclipse.compat;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import io.github.libxposed.api.XposedInterface;

/**
 * Callback contract of the API-102-backed {@link XposedBridge} (Callback tests).
 *
 * <p>A fake framework (built from {@link Proxy}) records what the adapter registers and then
 * runs registered interceptors the way libxposed nests them: higher priority outermost, the
 * original executable innermost. Level: unit (JVM). This proves adapter semantics only; it is
 * not evidence about the real LSPosed implementation (that needs a device).
 */
public class XposedBridgeContractTest {

    // ---- targets -------------------------------------------------------------------------
    public static class Target {
        public final List<String> log = new ArrayList<>();
        public int ctorArg;
        public Target() {}
        public Target(int v) { ctorArg = v; log.add("ctor:" + v); }
        public String greet(String who) { log.add("greet:" + who); return "hi " + who; }
        public String boom() { throw new IllegalStateException("original"); }
        public static int twice(int x) { return x * 2; }
    }

    // ---- fake framework ------------------------------------------------------------------
    static final class Registered {
        final Executable target; int priority = XposedInterface.PRIORITY_DEFAULT;
        XposedInterface.ExceptionMode mode = XposedInterface.ExceptionMode.DEFAULT;
        XposedInterface.Hooker hooker; boolean unhooked;
        Registered(Executable t) { target = t; }
    }

    private final List<Registered> hooks = new ArrayList<>();
    private final List<Object> invokerTypes = new ArrayList<>();
    private final List<Executable> deoptimized = new ArrayList<>();

    @Before public void attach() { XposedBridge.attach(fakeFramework()); }
    @After public void detach() { XposedBridge.attach(null); }

    private XposedInterface fakeFramework() {
        return (XposedInterface) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{XposedInterface.class}, (proxy, m, a) -> {
                    switch (m.getName()) {
                        case "hook": return builder(new Registered((Executable) a[0]));
                        case "getInvoker": return invoker((Executable) a[0]);
                        case "deoptimize": deoptimized.add((Executable) a[0]); return true;
                        default: throw new UnsupportedOperationException(m.getName());
                    }
                });
    }

    private Object builder(Registered r) {
        return Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{XposedInterface.HookBuilder.class}, (proxy, m, a) -> {
                    switch (m.getName()) {
                        case "setPriority": r.priority = (int) a[0]; return proxy;
                        case "setExceptionMode": r.mode = (XposedInterface.ExceptionMode) a[0]; return proxy;
                        case "intercept":
                            r.hooker = (XposedInterface.Hooker) a[0]; hooks.add(r);
                            return Proxy.newProxyInstance(getClass().getClassLoader(),
                                    new Class<?>[]{XposedInterface.HookHandle.class}, (p2, m2, a2) -> {
                                        if (m2.getName().equals("unhook")) { r.unhooked = true; hooks.remove(r); return null; }
                                        if (m2.getName().equals("getExecutable")) return r.target;
                                        throw new UnsupportedOperationException(m2.getName());
                                    });
                        default: throw new UnsupportedOperationException(m.getName());
                    }
                });
    }

    private Object invoker(Executable e) {
        Class<?> type = e instanceof Constructor ? XposedInterface.CtorInvoker.class : XposedInterface.Invoker.class;
        final Object[] kind = {null};
        return Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{type}, (proxy, m, a) -> {
            switch (m.getName()) {
                case "setType": kind[0] = a[0]; invokerTypes.add(a[0]); return proxy;
                case "invoke": case "invokeSpecial":
                    if (kind[0] != XposedInterface.Invoker.Type.ORIGIN) throw new AssertionError("invoker type not ORIGIN: " + kind[0]);
                    if (e instanceof Constructor) { return null; }
                    return ((Method) e).invoke(a[0], (Object[]) a[1]);
                case "newInstance":
                    if (kind[0] != XposedInterface.Invoker.Type.ORIGIN) throw new AssertionError("invoker type not ORIGIN");
                    return ((Constructor<?>) e).newInstance((Object[]) a[0]);
                default: throw new UnsupportedOperationException(m.getName());
            }
        });
    }

    /** Simulates a call to {@code e} through every registered interceptor. */
    private Object call(Executable e, Object self, Object... args) throws Throwable {
        List<Registered> chain = new ArrayList<>();
        for (Registered r : hooks) if (r.target.equals(e)) chain.add(r);
        chain.sort((x, y) -> Integer.compare(y.priority, x.priority));
        return step(chain, 0, e, self, args);
    }

    private Object step(List<Registered> chain, int i, Executable e, Object self, Object[] args) throws Throwable {
        if (i == chain.size()) {
            try {
                if (e instanceof Method) return ((Method) e).invoke(self, args);
                ((Constructor<?>) e).newInstance(args); return null;
            } catch (InvocationTargetException ite) { throw ite.getCause(); }
        }
        XposedInterface.Hooker h = chain.get(i).hooker;
        return h.intercept((XposedInterface.Chain) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{XposedInterface.Chain.class}, (proxy, m, a) -> {
                    switch (m.getName()) {
                        case "getExecutable": return e;
                        case "getThisObject": return self;
                        case "getArgs": return Collections.unmodifiableList(Arrays.asList(args));
                        case "getArg": return args[(int) a[0]];
                        case "proceed": return step(chain, i + 1, e, self, a == null ? args : (Object[]) a[0]);
                        default: throw new UnsupportedOperationException(m.getName());
                    }
                }));
    }

    private static Method greet() throws Exception { return Target.class.getMethod("greet", String.class); }

    // ---- tests ---------------------------------------------------------------------------

    @Test public void registersPriorityAndExplicitPassthroughMode() throws Exception {
        XposedBridge.hookMethod(greet(), new XC_MethodHook(77) {});
        assertEquals(1, hooks.size());
        assertEquals(77, hooks.get(0).priority);
        assertEquals(XposedInterface.ExceptionMode.PASSTHROUGH, hooks.get(0).mode);
    }

    @Test public void beforeCallbackExceptionDoesNotReachHostAndOriginalRuns() throws Throwable {
        XposedBridge.hookMethod(greet(), new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) { p.setResult("early"); throw new RuntimeException("bug"); }
        });
        Target t = new Target();
        assertEquals("hi bob", call(greet(), t, "bob"));
        assertEquals(Collections.singletonList("greet:bob"), t.log);
    }

    @Test public void afterCallbackExceptionRestoresPriorResult() throws Throwable {
        XposedBridge.hookMethod(greet(), new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) { p.setResult("clobbered"); throw new RuntimeException("bug"); }
        });
        assertEquals("hi bob", call(greet(), new Target(), "bob"));
    }

    @Test public void failingCallbackDoesNotSkipLaterHooks() throws Throwable {
        List<String> seen = new ArrayList<>();
        XposedBridge.hookMethod(greet(), new XC_MethodHook(90) {
            @Override protected void beforeHookedMethod(MethodHookParam p) { seen.add("A.before"); throw new RuntimeException("bug"); }
            @Override protected void afterHookedMethod(MethodHookParam p) { seen.add("A.after"); throw new RuntimeException("bug"); }
        });
        XposedBridge.hookMethod(greet(), new XC_MethodHook(10) {
            @Override protected void beforeHookedMethod(MethodHookParam p) { seen.add("B.before"); }
            @Override protected void afterHookedMethod(MethodHookParam p) { seen.add("B.after"); }
        });
        assertEquals("hi x", call(greet(), new Target(), "x"));
        assertEquals(Arrays.asList("A.before", "B.before", "B.after", "A.after"), seen);
    }

    @Test public void setResultInBeforeSkipsOriginal() throws Throwable {
        XposedBridge.hookMethod(greet(), new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) { p.setResult("blocked"); }
        });
        Target t = new Target();
        assertEquals("blocked", call(greet(), t, "x"));
        assertTrue(t.log.isEmpty());
    }

    @Test public void setThrowableInBeforeIsDeliveredToCaller() throws Throwable {
        IllegalArgumentException mine = new IllegalArgumentException("mine");
        XposedBridge.hookMethod(greet(), new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) { p.setThrowable(mine); }
        });
        Target t = new Target();
        try { call(greet(), t, "x"); fail(); } catch (IllegalArgumentException e) { assertSame(mine, e); }
        assertTrue(t.log.isEmpty());
    }

    @Test public void replacementThatThrowsIsDeliveredNotSwallowed() throws Throwable {
        XposedBridge.hookMethod(greet(), new XC_MethodReplacement() {
            @Override protected Object replaceHookedMethod(MethodHookParam p) { throw new UnsupportedOperationException("r"); }
        });
        try { call(greet(), new Target(), "x"); fail(); } catch (UnsupportedOperationException expected) { }
    }

    @Test public void originalExceptionIsVisibleInAfterAndCanBeReplaced() throws Throwable {
        Method boom = Target.class.getMethod("boom");
        final Throwable[] seen = {null};
        XposedBridge.hookMethod(boom, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) { seen[0] = p.getThrowable(); p.setResult("recovered"); }
        });
        assertEquals("recovered", call(boom, new Target()));
        assertTrue(seen[0] instanceof IllegalStateException);
    }

    @Test public void originalExceptionPropagatesWhenUntouched() throws Throwable {
        Method boom = Target.class.getMethod("boom");
        XposedBridge.hookMethod(boom, new XC_MethodHook() {});
        try { call(boom, new Target()); fail(); } catch (IllegalStateException e) { assertEquals("original", e.getMessage()); }
    }

    @Test public void argumentMutationInBeforeReachesOriginal() throws Throwable {
        XposedBridge.hookMethod(greet(), new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) { p.args[0] = "eve"; }
        });
        assertEquals("hi eve", call(greet(), new Target(), "bob"));
    }

    @Test public void staticMethodHook() throws Throwable {
        Method twice = Target.class.getMethod("twice", int.class);
        XposedBridge.hookMethod(twice, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) { assertNull(p.thisObject); p.args[0] = 5; }
            @Override protected void afterHookedMethod(MethodHookParam p) { p.setResult((int) p.getResult() + 1); }
        });
        assertEquals(11, call(twice, null, 1));
    }

    @Test public void constructorHookSeesArgs() throws Throwable {
        Constructor<Target> c = Target.class.getConstructor(int.class);
        final Object[] got = {null};
        XposedBridge.hookMethod(c, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) { got[0] = p.args[0]; p.args[0] = 9; }
        });
        call(c, null, 3);
        assertEquals(3, got[0]);
    }

    @Test public void unhookRemovesInterceptor() throws Throwable {
        XC_MethodHook.Unhook u = XposedBridge.hookMethod(greet(), new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) { p.setResult("hooked"); }
        });
        assertEquals("hooked", call(greet(), new Target(), "x"));
        u.unhook();
        assertEquals("hi x", call(greet(), new Target(), "x"));
        assertEquals(greet(), u.getHookedMethod());
    }

    /** A10: the legacy unhookMethod path is implemented, not a stub. */
    @Test public void unhookMethodRemovesOnlyThatCallback() throws Throwable {
        XC_MethodHook a = new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) { p.setResult(p.getResult() + "+a"); }
        };
        XC_MethodHook b = new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) { p.setResult(p.getResult() + "+b"); }
        };
        XposedBridge.hookMethod(greet(), a);
        XposedBridge.hookMethod(greet(), b);
        XposedBridge.unhookMethod(greet(), a);
        String r = (String) call(greet(), new Target(), "x");
        assertEquals("hi x+b", r);
        XposedBridge.unhookMethod(greet(), a); // second removal is a no-op
        XposedBridge.unhookMethod(greet(), null);
        XposedBridge.unhookMethod(greet(), b);
        assertEquals("hi x", call(greet(), new Target(), "x"));
    }

    @Test public void invokeOriginalMethodSkipsHooks() throws Throwable {
        XposedBridge.hookMethod(greet(), new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) { p.setResult("hooked"); }
        });
        assertEquals("hi z", XposedBridge.invokeOriginalMethod(greet(), new Target(), new Object[]{"z"}));
        assertEquals(Collections.singletonList(XposedInterface.Invoker.Type.ORIGIN), invokerTypes);
    }

    @Test public void invokeOriginalMethodOnStaticWithNullSelf() throws Throwable {
        Method twice = Target.class.getMethod("twice", int.class);
        assertEquals(8, XposedBridge.invokeOriginalMethod(twice, null, new Object[]{4}));
    }

    @Test public void invokeOriginalConstructorWithoutInstanceCreatesObject() throws Throwable {
        Object o = XposedBridge.invokeOriginalMethod(Target.class.getConstructor(int.class), null, new Object[]{6});
        assertEquals(6, ((Target) o).ctorArg);
    }

    @Test public void deoptimizeMethodDelegatesToFramework() throws Exception {
        assertTrue(XposedBridge.deoptimizeMethod(greet()));
        assertEquals(Collections.singletonList(greet()), deoptimized);
        assertFalse(XposedBridge.deoptimizeMethod(null));
    }

    @Test public void hookAllMethodsCoversOverloads() throws Exception {
        assertEquals(1, XposedBridge.hookAllMethods(Target.class, "greet", new XC_MethodHook() {}).size());
        assertEquals(2, XposedBridge.hookAllConstructors(Target.class, new XC_MethodHook() {}).size());
        assertArrayEquals(new int[]{3}, new int[]{hooks.size()});
    }
}
