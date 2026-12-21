package ps.reso.instaeclipse.mods.ghost;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.ClassDataList;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.Xposed.Module;
import ps.reso.instaeclipse.utils.core.DexKitCache;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.ghost.GhostSeenBypass;
import ps.reso.instaeclipse.utils.ghost.ReadReceiptWhitelist;
import ps.reso.instaeclipse.utils.log.ModuleLog;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;
import ps.reso.instaeclipse.utils.core.StringTables;

/**
 * Handles Ghost Mode for Direct Messages (DM) in Instagram.
 *
 * Opening a chat calls the "mark_thread_seen-" sender, which only queues a mark-seen mutation.
 * The queue then applies the seen state locally (optimistic observer, committed when the
 * mutation reports "uploaded") and runs the mutation's executor, which sends
 * IGDirectItemSeenMutation ("xig_direct_item_seen") to the server.
 *
 * When the executor is found, the sender is left alone and only the executor is stopped: it
 * reports success to the queue without sending anything, so the chat is marked read on this
 * phone (blue dot and "new messages" cleared) while the other person never gets "Seen" (#299).
 * If the executor is not found, the old behaviour is kept: the sender is blocked, so nothing is
 * queued and nothing is sent (the chat then stays unread locally).
 *
 * Whether a queued mutation may reach the server is decided when it is queued (per thread, the
 * latest call wins, like Instagram's own de-duplication): allowed when Hide DM Seen is off at that
 * moment (this also covers the Mark as Read buttons, which open a GhostSeenBypass) or the chat is on
 * the read receipt whitelist.
 *
 * "Mark chats read on this device" (FeatureFlags.markSeenReadLocally, on by default) picks between
 * the two paths: on = let Instagram queue the mark-seen so the chat reads locally (executor still
 * stops the send); off = block the sender outright, so nothing is queued and the chat stays unread
 * locally. A receipt is never sent either way.
 */
public class GhostDMSeenHook {

    private static final String EXEC_KEY = "GhostSeenExec";
    private static final String DTK = "com.instagram.model.direct.DirectThreadKey";

    /** Thread id -> whether its latest queued mark-seen may be sent to the server. */
    private static final Map<String, Boolean> sendAllowed = new ConcurrentHashMap<>();
    /** True once the executor is hooked: the sender then records decisions instead of blocking. */
    private static volatile boolean localSeenMode = false;

    private static final Map<Class<?>, Method> threadKeyGetters = new ConcurrentHashMap<>();

    /** Thread id -> args of its latest held-back sender call, replayed by the Mark as Read buttons. */
    private static final Map<String, Object[]> heldBack = new ConcurrentHashMap<>();
    private static volatile Method sender;
    private static volatile Method markUnreadMethod;
    private static final ThreadLocal<Boolean> FORCE_SEND = new ThreadLocal<>();

    /**
     * Thread id -> {executor instance, args} of its latest mark-seen mutation that the executor
     * kept local. Replaying it through the original executor sends the real
     * IGDirectItemSeenMutation, whatever the local read state says: once a chat is read on this
     * phone, Instagram drops a new mark-seen for it before it reaches the executor, so replaying
     * the sender alone never sent anything (the other person never got "Seen").
     */
    private static final Map<String, Object[]> heldExec = new ConcurrentHashMap<>();
    private static volatile Method executor;
    private static volatile int executorCallbackIndex = -1;

    public void handleSeenBlock(DexKitBridge bridge) {
        try {
            localSeenMode = hookExecutor(bridge);
        } catch (Throwable t) {
            localSeenMode = false;
            ModuleLog.line("(InstaEclipse | GhostModeSeen): ⚠️ executor lookup failed: " + t);
        }
        if (!localSeenMode) {
            ModuleLog.line("(InstaEclipse | GhostModeSeen): ⚠️ seen executor not found, blocking the sender (chats stay unread locally)");
        }

        XC_MethodHook hook = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                // Per-chat whitelist (#227): the sender's first String arg is the thread id
                // ("mark_thread_seen-" + thread_id on 447/451/452) - let whitelisted chats through.
                String threadId = null;
                for (Object a : param.args) {
                    if (a instanceof String s) { threadId = s; break; }
                }
                boolean allow = FORCE_SEND.get() == Boolean.TRUE
                        || !GhostSeenBypass.blocksSeen()
                        || (threadId != null && ReadReceiptWhitelist.isAllowed(threadId));
                if (localSeenMode && FeatureFlags.markSeenReadLocally) {
                    // Let Instagram queue it (local read state); the executor hook stops the send.
                    if (threadId != null) {
                        remember(threadId, allow);
                        if (allow) {
                            heldBack.remove(threadId);
                        } else if (param.method instanceof Method m) {
                            sender = m;
                            if (heldBack.size() > 512) heldBack.clear();
                            heldBack.put(threadId, param.args.clone());
                        }
                    }
                    return;
                }
                if (!allow) {
                    if (threadId != null && param.method instanceof Method m) {
                        sender = m;
                        if (heldBack.size() > 512) heldBack.clear();
                        heldBack.put(threadId, param.args.clone());
                    }
                    param.setResult(null);
                }
            }
        };

        // Cache hit - skip DexKit
        if (DexKitCache.isCacheValid()) {
            Method cached = DexKitCache.loadMethod("GhostSeen", Module.hostClassLoader);
            if (cached != null) {
                registerSender(cached);
                XposedBridge.hookMethod(cached, hook);
                ModuleLog.line("(InstaEclipse | GhostModeSeen): ✅ Hooked: " + cached.getDeclaringClass().getName() + "." + cached.getName());
                FeatureStatusTracker.setHooked("GhostSeen");
                return;
            }
        }

        try {
            // find all methods using "mark_thread_seen-"
            List<MethodData> methods = DexKitQueryCache.findMethod(bridge, FindMethod.create()
                    .matcher(MethodMatcher.create().usingStrings("mark_thread_seen-")));

            if (methods.isEmpty()) {
                ModuleLog.line("(InstaEclipse | GhostModeSeen): ❌ No methods found using 'mark_thread_seen-'");
                // The executor alone already stops the receipt.
                if (!localSeenMode) FeatureStatusTracker.setMissing("GhostSeen");
                return;
            }

            for (MethodData method : methods) {
                Method reflectMethod;
                try {
                    reflectMethod = method.getMethodInstance(Module.hostClassLoader);
                } catch (Throwable e) {
                    continue; // Skip methods that can't be resolved
                }

                int modifiers = reflectMethod.getModifiers();
                String returnType = String.valueOf(method.getReturnType());
                ClassDataList paramTypes = method.getParamTypes();

                // match: static final void method(?, ?, ?, ...)
                if (Modifier.isStatic(modifiers)
                        && Modifier.isFinal(modifiers)
                        && returnType.contains("void")
                        && paramTypes.size() >= 3) {

                    try {
                        DexKitCache.saveMethod("GhostSeen", reflectMethod);
                        registerSender(reflectMethod);
                        XposedBridge.hookMethod(reflectMethod, hook);

                        ModuleLog.line("(InstaEclipse | GhostModeSeen): ✅ Hooked: " +
                                method.getClassName() + "." + method.getName());
                        FeatureStatusTracker.setHooked("GhostSeen");
                        return;

                    } catch (Throwable e) {
                        ModuleLog.line("(InstaEclipse | GhostModeSeen): ❌ Hook error: " + e.getMessage());
                    }
                }
            }

        } catch (Throwable e) {
            ModuleLog.line("(InstaEclipse | GhostModeSeen): ❌ DexKit exception: " + e.getMessage());
        }
    }

    private static void registerSender(Method m) {
        if (m == null) return;
        m.setAccessible(true);
        sender = m;
        // Resolve the sibling static (UserSession, DirectThreadKey, boolean) -> void mark-unread helper.
        Method found = null;
        int count = 0;
        for (Method cand : m.getDeclaringClass().getDeclaredMethods()) {
            if (!Modifier.isStatic(cand.getModifiers()) || cand.getReturnType() != void.class) continue;
            Class<?>[] p = cand.getParameterTypes();
            if (p.length == 3
                    && "com.instagram.common.session.UserSession".equals(p[0].getName())
                    && DTK.equals(p[1].getName())
                    && p[2] == boolean.class) {
                found = cand;
                count++;
            }
        }
        if (count == 1 && found != null) {
            found.setAccessible(true);
            markUnreadMethod = found;
        }
    }

    /** Declaring class of the {@code mark_thread_seen-} sender helper, if resolved. */
    static Class<?> senderDeclaringClass() {
        Method m = sender;
        return m != null ? m.getDeclaringClass() : null;
    }

    /** Registers the static {@code (UserSession, DirectThreadKey, boolean) -> void} mark-unread helper. */
    static void registerMarkUnreadMethod(Method m) {
        if (m == null) return;
        m.setAccessible(true);
        markUnreadMethod = m;
    }

    /**
     * Mark as Read buttons, Seen after reply/reacting, and Inbox Mark as read: replays the latest
     * held-back seen execution or sender call for {@code threadId} with sending allowed.
     *
     * @return true when a held-back call was replayed.
     */
    public static boolean sendHeldBackSeen(String threadId) {
        if (threadId == null || threadId.isEmpty()) return false;
        if (localSeenMode && sendHeldExecution(threadId)) {
            heldBack.remove(threadId);
            return true;
        }
        Object[] args = heldBack.get(threadId);
        Method m = sender;
        if (args == null || m == null) return false;
        remember(threadId, true);
        FORCE_SEND.set(Boolean.TRUE);
        try (GhostSeenBypass.Window ignored = GhostSeenBypass.begin()) {
            m.setAccessible(true);
            m.invoke(null, args);
            heldBack.remove(threadId);
            ModuleLog.line("(InstaEclipse | GhostModeSeen): sent held-back seen for thread " + ps.reso.instaeclipse.utils.log.LogRedact.id(threadId));
            return true;
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | GhostModeSeen): ⚠️ replay failed: " + t);
            return false;
        } finally {
            FORCE_SEND.remove();
        }
    }

    /**
     * Dispatches a fresh DM seen receipt for {@code threadId} using Instagram's own
     * {@code mark_thread_seen-} sender, falling back to held-back calls if already queued.
     */
    public static boolean sendSeenForThread(Object userSession, Object threadKey, String threadId) {
        String tid = threadId != null && !threadId.isEmpty() ? threadId : threadIdOfKey(threadKey);
        if (tid == null || tid.isEmpty()) return false;
        // Prefer an explicit message-id dispatch when we have a fresher incoming message in store;
        // otherwise replay whatever Instagram already prepared.
        UnsentMessageResolver resolver = UnsentMessageResolver.current();
        UnsentMessageResolver.LatestIncoming latest =
                (resolver != null && userSession != null && threadKey != null)
                        ? resolver.latestIncoming(userSession, threadKey) : null;
        if (latest != null && dispatchSeen(userSession, tid, latest.itemId, latest.senderId)) {
            heldExec.remove(tid);
            heldBack.remove(tid);
            return true;
        }
        return sendHeldBackSeen(tid);
    }

    /**
     * Invokes Instagram's static {@code mark_thread_seen-} method directly with
     * {@code (UserSession, callback=null, threadId, itemId, senderId)}.
     */
    public static boolean dispatchSeen(Object userSession, String threadId, String itemId, String senderId) {
        Method m = sender;
        if (m == null || userSession == null || threadId == null || threadId.isEmpty()
                || itemId == null || itemId.isEmpty() || senderId == null || senderId.isEmpty()) {
            return false;
        }
        Class<?>[] p = m.getParameterTypes();
        if (p.length != 5 || !p[0].isInstance(userSession)
                || p[2] != String.class || p[3] != String.class || p[4] != String.class) {
            return false;
        }
        remember(threadId, true);
        FORCE_SEND.set(Boolean.TRUE);
        try (GhostSeenBypass.Window ignored = GhostSeenBypass.begin()) {
            m.setAccessible(true);
            m.invoke(null, userSession, null, threadId, itemId, senderId);
            ModuleLog.line("(InstaEclipse | GhostModeSeen): dispatched seen for thread "
                    + ps.reso.instaeclipse.utils.log.LogRedact.id(threadId));
            return true;
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | GhostModeSeen): ⚠️ dispatchSeen failed: " + t);
            return false;
        } finally {
            FORCE_SEND.remove();
        }
    }

    /** Sets or clears a conversation's manual unread flag in Instagram's inbox. */
    public static boolean markThreadUnread(Object userSession, Object threadKey, boolean unread) {
        Method m = markUnreadMethod;
        if (m == null || userSession == null || threadKey == null) return false;
        try {
            m.invoke(null, userSession, threadKey, unread);
            return true;
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | GhostModeSeen): ⚠️ markThreadUnread failed: " + t);
            return false;
        }
    }

    /** Clears held-back seen state for {@code threadId} (e.g. when the user marks it unread). */
    public static void forgetThread(String threadId) {
        if (threadId == null || threadId.isEmpty()) return;
        heldExec.remove(threadId);
        heldBack.remove(threadId);
        sendAllowed.remove(threadId);
    }

    /**
     * Runs the original executor again for the thread's last kept-local mark-seen, with a callback
     * that only logs the result, so the real "Seen" goes out once. The queue already counts that
     * mutation as uploaded, so its own callback is not called a second time.
     */
    private static boolean sendHeldExecution(String threadId) {
        Object[] held = heldExec.get(threadId);
        Method exec = executor;
        int cb = executorCallbackIndex;
        if (held == null || exec == null || cb < 0) return false;
        try {
            Object[] args = ((Object[]) held[1]).clone();
            Class<?> cbType = exec.getParameterTypes()[cb];
            final Method done = callbackMethod(cbType);
            final String id = ps.reso.instaeclipse.utils.log.LogRedact.id(threadId);
            final Object original = args[cb];
            args[cb] = java.lang.reflect.Proxy.newProxyInstance(cbType.getClassLoader(),
                    new Class<?>[] { cbType }, (proxy, method, a) -> {
                        if (method.getDeclaringClass() == Object.class) {
                            switch (method.getName()) {
                                case "hashCode": return System.identityHashCode(proxy);
                                case "equals": return proxy == (a == null ? null : a[0]);
                                default: return "IeSeenCallback";
                            }
                        }
                        if (method.equals(done)) {
                            Object err = a == null ? null : a[0];
                            ModuleLog.line("(InstaEclipse | GhostModeSeen): seen for thread " + id
                                    + (err == null ? " reached the server" : " failed: " + err));
                            return null;
                        }
                        // Everything else (the request's logging context, ...) comes from
                        // Instagram's own callback; only "finished" must not reach it twice.
                        if (original == null) return null;
                        method.setAccessible(true);
                        try {
                            return method.invoke(original, a);
                        } catch (java.lang.reflect.InvocationTargetException ite) {
                            throw ite.getCause() != null ? ite.getCause() : ite;
                        }
                    });
            exec.setAccessible(true);
            XposedBridge.invokeOriginalMethod(exec, held[0], args);
            heldExec.remove(threadId);
            remember(threadId, true);
            ModuleLog.line("(InstaEclipse | GhostModeSeen): sent held-back seen for thread " + id + " (executor)");
            return true;
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | GhostModeSeen): ⚠️ executor replay failed: " + t);
            return false;
        }
    }

    private static void remember(String threadId, boolean allow) {
        if (sendAllowed.size() > 512) sendAllowed.clear();
        sendAllowed.put(threadId, allow);
    }

    // ---------------------------------------------------------------------------------------
    // Executor: the mutation handler's execute(context, callback, mutation) that builds and sends
    // IGDirectItemSeenMutation. On 447/452 it uses "xig_direct_item_seen" itself; on 451 the
    // string sits in a static request builder, so the executor is its caller.
    // ---------------------------------------------------------------------------------------

    private static boolean hookExecutor(DexKitBridge bridge) {
        Method exec = null;
        if (DexKitCache.isCacheValid()) exec = DexKitCache.loadMethod(EXEC_KEY, Module.hostClassLoader);
        if (exec == null || !isExecutorShape(exec)) {
            exec = findExecutor(bridge);
            if (exec == null) return false;
            DexKitCache.saveMethod(EXEC_KEY, exec);
        }
        final int cbIndex = callbackIndex(exec);
        final Method done = cbIndex < 0 ? null : callbackMethod(exec.getParameterTypes()[cbIndex]);
        if (done == null) return false;
        done.setAccessible(true);

        executor = exec;
        executorCallbackIndex = cbIndex;
        XposedBridge.hookMethod(exec, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                try {
                    if (!FeatureFlags.isGhostSeen) return;
                    String threadId = null;
                    for (int i = 0; i < param.args.length && threadId == null; i++) {
                        if (i != cbIndex) threadId = threadIdOfMutation(param.args[i]);
                    }
                    Boolean allow = threadId == null ? null : sendAllowed.get(threadId);
                    if (allow == null) {
                        // Queued before this process started (persisted queue) or untracked.
                        allow = threadId != null && ReadReceiptWhitelist.isAllowed(threadId);
                    }
                    if (allow) {
                        if (threadId != null) heldExec.remove(threadId);
                        return;
                    }
                    Object callback = param.args[cbIndex];
                    if (callback == null) return;
                    if (threadId != null) {
                        if (heldExec.size() > 512) heldExec.clear();
                        heldExec.put(threadId, new Object[] { param.thisObject, param.args.clone() });
                    }
                    // Report success (no error) without sending: the queue marks the mutation
                    // "uploaded" and commits the seen state locally.
                    done.invoke(callback, null, null);
                    param.setResult(null);
                    ModuleLog.line("(InstaEclipse | GhostModeSeen): kept seen local for thread " + ps.reso.instaeclipse.utils.log.LogRedact.id(threadId));
                } catch (Throwable t) {
                    // Never let the receipt go out because of a failure here.
                    param.setResult(null);
                    ModuleLog.line("(InstaEclipse | GhostModeSeen): ⚠️ executor hook: " + t);
                }
            }
        });
        ModuleLog.line("(InstaEclipse | GhostModeSeen): ✅ Hooked executor: "
                + exec.getDeclaringClass().getName() + "." + exec.getName());
        return true;
    }

    private static Method findExecutor(DexKitBridge bridge) {
        if (bridge == null) return null;
        // 457+ may serve the name from a shared string table; findUsers covers both.
        List<MethodData> users = StringTables.findUsers(bridge, "xig_direct_item_seen");
        for (MethodData md : users) {
            Method m = resolve(md);
            if (m != null && isExecutorShape(m)) return m;
        }
        // 451: the string is in a static request builder; the executor calls it.
        for (MethodData md : users) {
            Method m = resolve(md);
            if (m == null || !Modifier.isStatic(m.getModifiers())) continue;
            try {
                for (MethodData caller : md.getCallers()) {
                    Method c = resolve(caller);
                    if (c != null && isExecutorShape(c)) return c;
                }
            } catch (Throwable ignored) {}
        }
        return null;
    }

    private static Method resolve(MethodData md) {
        try {
            if (!md.isMethod()) return null;
            return md.getMethodInstance(Module.hostClassLoader);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Instance void method with 3 params, one of which is a callback interface. */
    private static boolean isExecutorShape(Method m) {
        if (Modifier.isStatic(m.getModifiers()) || m.getReturnType() != void.class) return false;
        if (m.getParameterTypes().length != 3) return false;
        int cb = callbackIndex(m);
        return cb >= 0 && callbackMethod(m.getParameterTypes()[cb]) != null;
    }

    private static int callbackIndex(Method m) {
        Class<?>[] p = m.getParameterTypes();
        for (int i = 0; i < p.length; i++) {
            if (p[i].isInterface() && callbackMethod(p[i]) != null) return i;
        }
        return -1;
    }

    /** The callback's "finished(error, message)" method: abstract void (Object, String). */
    private static Method callbackMethod(Class<?> iface) {
        if (!iface.isInterface()) return null;
        Method found = null;
        for (Method m : iface.getDeclaredMethods()) {
            if (Modifier.isStatic(m.getModifiers()) || m.getReturnType() != void.class) continue;
            Class<?>[] p = m.getParameterTypes();
            if (p.length == 2 && p[1] == String.class && !p[0].isPrimitive() && p[0] != String.class) {
                if (found != null) return null; // ambiguous
                found = m;
            }
        }
        return found;
    }

    /** Thread id of a mark-seen mutation, via its no-arg DirectThreadKey accessor. */
    private static String threadIdOfMutation(Object mutation) {
        if (mutation == null) return null;
        try {
            Class<?> c = mutation.getClass();
            Method getter = threadKeyGetters.get(c);
            if (getter == null) {
                for (Method m : c.getMethods()) {
                    if (m.getParameterTypes().length == 0 && DTK.equals(m.getReturnType().getName())) {
                        getter = m;
                        break;
                    }
                }
                if (getter == null) return null;
                getter.setAccessible(true);
                threadKeyGetters.put(c, getter);
            }
            return threadIdOfKey(getter.invoke(mutation));
        } catch (Throwable t) {
            return null;
        }
    }

    /** First non-empty String instance field of a DirectThreadKey (the thread id). */
    private static String threadIdOfKey(Object dtk) {
        if (dtk == null) return null;
        try {
            for (Class<?> c = dtk.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field f : ps.reso.instaeclipse.utils.core.SafeReflect.fields(c)) {
                    if (f.getType() != String.class || Modifier.isStatic(f.getModifiers())) continue;
                    f.setAccessible(true);
                    Object v = f.get(dtk);
                    if (v instanceof String s && !s.isEmpty()) return s;
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }
}
