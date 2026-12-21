package ps.reso.instaeclipse.mods.ghost;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.utils.core.DexKitCache;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;
import ps.reso.instaeclipse.utils.core.IgModels;
import ps.reso.instaeclipse.utils.core.SafeReflect;
import ps.reso.instaeclipse.utils.core.StringTables;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.ghost.GhostPolicy;
import ps.reso.instaeclipse.utils.ghost.ReadReceiptWhitelist;
import ps.reso.instaeclipse.utils.log.LogRedact;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Direct-mutation hooks powering three Ghost Mode features from one clean dispatch/completion pipeline:
 * <ol>
 *   <li><b>Listen to voice notes privately</b> ({@link FeatureFlags#secretVoiceNotes}): blocks
 *       {@code send_voice_item_seen_marker} at {@code MutationManager.dispatch} and also blocks its
 *       {@code direct_v2/visual_threads/%s/item_seen/} + {@code voice_media} executor so persisted
 *       voice-played receipts never leave the device.</li>
 *   <li><b>Seen after reply / Seen after reacting</b> ({@link FeatureFlags#markReadAfterReply},
 *       {@link FeatureFlags#seenAfterReacting}): tracks outgoing DM replies and reaction additions
 *       at dispatch and sends the DM seen receipt via {@link GhostDMSeenHook#sendSeenForThread}
 *       only after Instagram reports server success ({@code error == null}). Removing a reaction
 *       never triggers Seen, and view-once protections remain active.</li>
 *   <li><b>Story seen after reply / emoji reaction</b> ({@link FeatureFlags#storySeenAfterInteraction}):
 *       tracks outgoing story reply/reaction mutations and marks the story seen via
 *       {@link GhostStorySeenHook#markSeenOrAllow} once sent.</li>
 * </ol>
 */
public final class DirectMutationGhostHook {

    private static final String TAG = "(InstaEclipse | DirectMutation) ";
    private static final String USER_SESSION = "com.instagram.common.session.UserSession";
    private static final String DTK = "com.instagram.model.direct.DirectThreadKey";

    private static final String CACHE_DISPATCH = "DirectMutation.dispatch";
    private static final String CACHE_SENT = "DirectMutation.sent";
    private static final String CACHE_KIND_NAME = "DirectMutation.kindName";
    private static final String CACHE_VOICE_EXEC = "SecretVoice.exec";

    private enum PendingKind { REPLY, REACTION }

    private static final class PendingSeen {
        final Object session;
        final Object threadKey;
        final String threadId;
        final PendingKind kind;

        PendingSeen(Object session, Object threadKey, String threadId, PendingKind kind) {
            this.session = session;
            this.threadKey = threadKey;
            this.threadId = threadId;
            this.kind = kind;
        }
    }

    private static final Map<Object, PendingSeen> PENDING_SEEN =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Object, String> PENDING_STORY =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Class<?>, Method> KIND_GETTERS = new ConcurrentHashMap<>();
    private static final Map<Class<?>, Method> DTK_GETTERS = new ConcurrentHashMap<>();
    private static final Method NO_METHOD;
    static {
        try {
            NO_METHOD = Object.class.getMethod("toString");
        } catch (NoSuchMethodException e) {
            throw new AssertionError(e);
        }
    }

    public void install(DexKitBridge bridge, ClassLoader classLoader) {
        IgModels.ensure(bridge, classLoader);
        if (UnsentMessageResolver.current() == null && bridge != null) {
            try {
                UnsentMessageResolver.resolve(bridge, classLoader);
            } catch (Throwable ignored) {}
        }

        Method dispatch = resolveDispatch(bridge, classLoader);
        Method sent = resolveSent(bridge, classLoader);
        String kindName = resolveKindMethodName(bridge, classLoader);
        Method voiceExec = resolveVoiceExecutor(bridge, classLoader);

        boolean dispatchHooked = false;
        boolean sentHooked = false;
        boolean voiceExecHooked = false;

        if (dispatch != null && kindName != null) {
            final Field managerSessionField = findTypedField(dispatch.getDeclaringClass(), USER_SESSION);
            final Class<?> mutationBase = dispatch.getParameterTypes()[0];
            try {
                XposedBridge.hookMethod(dispatch, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                        if (param.args == null || param.args.length < 1 || param.args[0] == null) return;
                        Object mutation = param.args[0];
                        String kind = readKind(mutation, kindName);
                        if (kind == null) return;

                        if (FeatureFlags.secretVoiceNotes && GhostPolicy.isVoicePlayedMutationKind(kind)) {
                            param.setResult(Boolean.TRUE);
                            ModuleLog.line(TAG + "blocked voice-note played mutation");
                            return;
                        }

                        if (FeatureFlags.isGhostSeen) {
                            boolean trackReply = FeatureFlags.markReadAfterReply
                                    && GhostPolicy.isReplyMutationKind(kind);
                            boolean trackReaction = !trackReply
                                    && FeatureFlags.seenAfterReacting
                                    && GhostPolicy.isReactionMutationKind(kind)
                                    && isReactionAddition(mutation);
                            if (trackReply || trackReaction) {
                                Object session = readFieldValue(managerSessionField, param.thisObject);
                                Object threadKey = extractThreadKey(mutation);
                                String threadId = threadIdOfKey(threadKey);
                                if (threadId != null && !ReadReceiptWhitelist.isAllowed(threadId)) {
                                    PENDING_SEEN.put(mutation, new PendingSeen(
                                            session, threadKey, threadId,
                                            trackReply ? PendingKind.REPLY : PendingKind.REACTION));
                                }
                            }
                        }

                        if (FeatureFlags.isGhostStory
                                && FeatureFlags.storySeenAfterInteraction
                                && GhostPolicy.isStoryReplyMutationKind(kind)) {
                            String mediaId = extractStoryMediaId(mutation);
                            if (mediaId != null && !mediaId.isEmpty()) {
                                PENDING_STORY.put(mutation, mediaId);
                            }
                        }
                    }
                });
                dispatchHooked = true;
                ModuleLog.line(TAG + "✅ Hooked dispatch "
                        + dispatch.getDeclaringClass().getName() + "." + dispatch.getName()
                        + " (kind=" + kindName + ")");
            } catch (Throwable t) {
                ModuleLog.line(TAG + "❌ dispatch hook error: " + t.getMessage());
            }

            if (sent != null) {
                final Field sentMutationField = findMutationField(sent.getDeclaringClass(), mutationBase);
                if (sentMutationField != null) {
                    try {
                        XposedBridge.hookMethod(sent, new XC_MethodHook() {
                            @Override
                            protected void afterHookedMethod(MethodHookParam param) {
                                ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                                if (param.args == null || param.args.length < 1 || param.args[0] != null) return;
                                Object mutation = readFieldValue(sentMutationField, param.thisObject);
                                if (mutation == null) return;

                                PendingSeen pending = PENDING_SEEN.remove(mutation);
                                if (pending != null && FeatureFlags.isGhostSeen) {
                                    boolean allowed = (pending.kind == PendingKind.REPLY && FeatureFlags.markReadAfterReply)
                                            || (pending.kind == PendingKind.REACTION && FeatureFlags.seenAfterReacting);
                                    if (allowed) {
                                        boolean ok = GhostDMSeenHook.sendSeenForThread(
                                                pending.session, pending.threadKey, pending.threadId);
                                        ModuleLog.line(TAG + "seen after " + pending.kind.name().toLowerCase()
                                                + " thread=" + LogRedact.id(pending.threadId) + " ok=" + ok);
                                    }
                                }

                                String storyMediaId = PENDING_STORY.remove(mutation);
                                if (storyMediaId != null
                                        && FeatureFlags.isGhostStory
                                        && FeatureFlags.storySeenAfterInteraction) {
                                    int n = GhostStorySeenHook.markSeenOrAllow(storyMediaId);
                                    ModuleLog.line(TAG + "story seen after reply media="
                                            + LogRedact.id(storyMediaId) + " replayed=" + n);
                                }
                            }
                        });
                        sentHooked = true;
                        ModuleLog.line(TAG + "✅ Hooked completion "
                                + sent.getDeclaringClass().getName() + "." + sent.getName());
                    } catch (Throwable t) {
                        ModuleLog.line(TAG + "❌ completion hook error: " + t.getMessage());
                    }
                } else {
                    ModuleLog.line(TAG + "⚠️ mutation field not found on " + sent.getDeclaringClass().getName());
                }
            }
        }

        if (voiceExec != null) {
            final int cbIndex = callbackIndex(voiceExec);
            final Method done = cbIndex < 0 ? null : callbackMethod(voiceExec.getParameterTypes()[cbIndex]);
            if (done != null) {
                done.setAccessible(true);
                try {
                    XposedBridge.hookMethod(voiceExec, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                            if (!FeatureFlags.secretVoiceNotes) return;
                            try {
                                Object cb = param.args != null && cbIndex < param.args.length ? param.args[cbIndex] : null;
                                if (cb != null) done.invoke(cb, null, null);
                            } catch (Throwable ignored) {}
                            param.setResult(null);
                            ModuleLog.line(TAG + "blocked voice-note played executor");
                        }
                    });
                    voiceExecHooked = true;
                    ModuleLog.line(TAG + "✅ Hooked voice-played executor "
                            + voiceExec.getDeclaringClass().getName() + "." + voiceExec.getName());
                } catch (Throwable t) {
                    ModuleLog.line(TAG + "❌ voice-played executor hook error: " + t.getMessage());
                }
            }
        }

        if (dispatchHooked || voiceExecHooked) {
            FeatureStatusTracker.setHooked("SecretVoiceNotes");
        } else {
            ModuleLog.line(TAG + "❌ SecretVoiceNotes targets not found");
            FeatureStatusTracker.setMissing("SecretVoiceNotes");
        }

        if (dispatchHooked && sentHooked) {
            FeatureStatusTracker.setHooked("GhostSeenAfterAction");
        } else {
            ModuleLog.line(TAG + "❌ GhostSeenAfterAction targets incomplete (dispatch="
                    + dispatchHooked + ", sent=" + sentHooked + ")");
            FeatureStatusTracker.setMissing("GhostSeenAfterAction");
        }
    }

    // -------------------------------------------------------------------------
    // DexKit resolution
    // -------------------------------------------------------------------------

    private static Method resolveDispatch(DexKitBridge bridge, ClassLoader cl) {
        if (DexKitCache.isCacheValid()) {
            Method cached = DexKitCache.loadMethod(CACHE_DISPATCH, cl);
            if (cached != null && isDispatchShape(cached)) return cached;
        }
        if (bridge == null) return null;
        try {
            List<MethodData> hits = StringTables.findUsers(bridge, "MutationManager.dispatch");
            for (MethodData md : hits) {
                Method m = resolveMethod(md, cl);
                if (m != null && isDispatchShape(m)) {
                    DexKitCache.saveMethod(CACHE_DISPATCH, m);
                    return m;
                }
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ dispatch lookup: " + t.getMessage());
        }
        return null;
    }

    private static boolean isDispatchShape(Method m) {
        return !Modifier.isStatic(m.getModifiers())
                && m.getReturnType() == boolean.class
                && m.getParameterCount() == 1
                && !m.getParameterTypes()[0].isPrimitive();
    }

    private static Method resolveSent(DexKitBridge bridge, ClassLoader cl) {
        if (DexKitCache.isCacheValid()) {
            Method cached = DexKitCache.loadMethod(CACHE_SENT, cl);
            if (cached != null && isSentShape(cached)) return cached;
        }
        if (bridge == null) return null;
        try {
            List<MethodData> hits = DexKitQueryCache.findMethod(bridge, FindMethod.create()
                    .matcher(MethodMatcher.create().usingStrings("sendAfterSuccess", "mutation_success")));
            for (MethodData md : hits) {
                Method m = resolveMethod(md, cl);
                if (m != null && isSentShape(m)) {
                    DexKitCache.saveMethod(CACHE_SENT, m);
                    return m;
                }
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ completion lookup: " + t.getMessage());
        }
        return null;
    }

    private static boolean isSentShape(Method m) {
        if (Modifier.isStatic(m.getModifiers()) || m.getReturnType() != void.class) return false;
        Class<?>[] p = m.getParameterTypes();
        return p.length == 2 && !p[0].isPrimitive() && p[1] == String.class;
    }

    private static String resolveKindMethodName(DexKitBridge bridge, ClassLoader cl) {
        if (DexKitCache.isCacheValid()) {
            String cached = DexKitCache.loadString(CACHE_KIND_NAME);
            if (cached != null && !cached.isEmpty()) return cached;
        }
        if (bridge == null) return null;
        try {
            List<MethodData> hits = StringTables.findUsers(bridge, "send_voice_item_seen_marker");
            for (MethodData md : hits) {
                Method m = resolveMethod(md, cl);
                if (m != null && !Modifier.isStatic(m.getModifiers())
                        && m.getParameterCount() == 0
                        && m.getReturnType() == String.class) {
                    DexKitCache.saveString(CACHE_KIND_NAME, m.getName());
                    return m.getName();
                }
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ kind-name lookup: " + t.getMessage());
        }
        return null;
    }

    private static Method resolveVoiceExecutor(DexKitBridge bridge, ClassLoader cl) {
        if (DexKitCache.isCacheValid()) {
            Method cached = DexKitCache.loadMethod(CACHE_VOICE_EXEC, cl);
            if (cached != null && isVoiceExecShape(cached)) return cached;
        }
        if (bridge == null) return null;
        try {
            List<MethodData> hits = DexKitQueryCache.findMethod(bridge, FindMethod.create()
                    .matcher(MethodMatcher.create()
                            .usingStrings("direct_v2/visual_threads/%s/item_seen/", "voice_media")));
            for (MethodData md : hits) {
                Method m = resolveMethod(md, cl);
                if (m != null && isVoiceExecShape(m)) {
                    DexKitCache.saveMethod(CACHE_VOICE_EXEC, m);
                    return m;
                }
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ voice-executor lookup: " + t.getMessage());
        }
        return null;
    }

    private static boolean isVoiceExecShape(Method m) {
        if (Modifier.isStatic(m.getModifiers()) || m.getReturnType() != void.class) return false;
        if (m.getParameterCount() != 3) return false;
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

    private static Method callbackMethod(Class<?> iface) {
        if (!iface.isInterface()) return null;
        Method found = null;
        for (Method m : iface.getDeclaredMethods()) {
            if (Modifier.isStatic(m.getModifiers()) || m.getReturnType() != void.class) continue;
            Class<?>[] p = m.getParameterTypes();
            if (p.length == 2 && p[1] == String.class && !p[0].isPrimitive() && p[0] != String.class) {
                if (found != null) return null;
                found = m;
            }
        }
        return found;
    }

    private static Method resolveMethod(MethodData md, ClassLoader cl) {
        try {
            return md.isMethod() ? md.getMethodInstance(cl) : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    // -------------------------------------------------------------------------
    // Runtime inspection helpers
    // -------------------------------------------------------------------------

    private static String readKind(Object mutation, String kindName) {
        Class<?> cls = mutation.getClass();
        Method m = KIND_GETTERS.get(cls);
        if (m == null) {
            try {
                m = cls.getMethod(kindName);
                m.setAccessible(true);
            } catch (Throwable ignored) {
                m = NO_METHOD;
            }
            KIND_GETTERS.put(cls, m);
        }
        if (m == NO_METHOD) return null;
        try {
            Object v = m.invoke(mutation);
            return v instanceof String s ? s : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Field findTypedField(Class<?> owner, String typeName) {
        for (Class<?> c = owner; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : SafeReflect.fields(c)) {
                if (!Modifier.isStatic(f.getModifiers()) && typeName.equals(f.getType().getName())) {
                    f.setAccessible(true);
                    return f;
                }
            }
        }
        return null;
    }

    private static Field findMutationField(Class<?> owner, Class<?> mutationBase) {
        for (Class<?> c = owner; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : SafeReflect.fields(c)) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                Class<?> ft = f.getType();
                if (ft == mutationBase || mutationBase.isAssignableFrom(ft)) {
                    f.setAccessible(true);
                    return f;
                }
            }
        }
        return null;
    }

    private static Object readFieldValue(Field f, Object target) {
        if (f == null || target == null) return null;
        try {
            return f.get(target);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * Checks whether a {@code send_reaction} mutation adds or updates a reaction rather than
     * removing one. Scans the reaction payload object's String fields for status {@code "created"},
     * node {@code "item"}, and a non-local target item ID (and rejects {@code "deleted"}).
     */
    static boolean isReactionAddition(Object mutation) {
        if (mutation == null) return false;
        Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        return scanReactionPayload(mutation, 0, visited);
    }

    private static boolean scanReactionPayload(Object obj, int depth, Set<Object> visited) {
        if (obj == null || depth > 2 || !visited.add(obj)) return false;
        String cn = obj.getClass().getName();
        if (!cn.startsWith("X.") && !cn.startsWith("com.instagram.")) return false;

        boolean hasCreated = false;
        boolean hasDeleted = false;
        boolean hasItem = false;
        String itemId = null;

        for (Class<?> c = obj.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : SafeReflect.fields(c)) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                Class<?> ft = f.getType();
                try {
                    f.setAccessible(true);
                    Object v = f.get(obj);
                    if (v == null) continue;
                    if (ft == String.class) {
                        String s = (String) v;
                        if ("created".equals(s)) hasCreated = true;
                        else if ("deleted".equals(s)) hasDeleted = true;
                        else if ("item".equals(s)) hasItem = true;
                        else if (itemId == null && isLikelyServerItemId(s)) itemId = s;
                    } else if (!ft.isPrimitive() && depth < 2) {
                        if (scanReactionPayload(v, depth + 1, visited)) return true;
                    }
                } catch (Throwable ignored) {}
            }
        }
        return !hasDeleted && GhostPolicy.isReactionAddition(
                hasCreated ? "created" : null,
                hasItem ? "item" : null,
                itemId);
    }

    private static boolean isLikelyServerItemId(String s) {
        if (s == null || s.length() < 8 || s.length() > 64 || s.startsWith("local_")) return false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if ((ch < '0' || ch > '9') && ch != '_') return false;
        }
        return true;
    }

    private static Object extractThreadKey(Object mutation) {
        if (mutation == null) return null;
        // 1. DirectThreadKey no-arg getter (cached per mutation class).
        Class<?> cls = mutation.getClass();
        Method getter = DTK_GETTERS.get(cls);
        if (getter == null) {
            Method found = null;
            for (Method m : cls.getMethods()) {
                if (m.getParameterCount() == 0 && DTK.equals(m.getReturnType().getName())) {
                    found = m;
                    break;
                }
            }
            getter = found != null ? found : NO_METHOD;
            if (getter != NO_METHOD) getter.setAccessible(true);
            DTK_GETTERS.put(cls, getter);
        }
        if (getter != NO_METHOD) {
            try {
                Object k = getter.invoke(mutation);
                if (k != null) return k;
            } catch (Throwable ignored) {}
        }
        // 2. Field walk (direct DirectThreadKey field, List<DirectThreadKey>, or 1-level payload).
        return findThreadKeyInFields(mutation, 0, Collections.newSetFromMap(new IdentityHashMap<>()));
    }

    private static Object findThreadKeyInFields(Object obj, int depth, Set<Object> visited) {
        if (obj == null || depth > 2 || !visited.add(obj)) return null;
        if (DTK.equals(obj.getClass().getName())) return obj;
        if (obj instanceof List<?> list) {
            for (Object e : list) {
                if (e != null && DTK.equals(e.getClass().getName())) return e;
            }
            return null;
        }
        String cn = obj.getClass().getName();
        if (!cn.startsWith("X.") && !cn.startsWith("com.instagram.")) return null;
        for (Class<?> c = obj.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : SafeReflect.fields(c)) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
                try {
                    f.setAccessible(true);
                    Object v = f.get(obj);
                    if (v == null) continue;
                    if (DTK.equals(v.getClass().getName())) return v;
                    if (v instanceof List<?> list) {
                        for (Object e : list) {
                            if (e != null && DTK.equals(e.getClass().getName())) return e;
                        }
                    } else if (depth < 2) {
                        Object nested = findThreadKeyInFields(v, depth + 1, visited);
                        if (nested != null) return nested;
                    }
                } catch (Throwable ignored) {}
            }
        }
        return null;
    }

    private static String threadIdOfKey(Object dtk) {
        if (dtk == null) return null;
        for (Class<?> c = dtk.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : SafeReflect.fields(c)) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType() != String.class) continue;
                try {
                    f.setAccessible(true);
                    Object v = f.get(dtk);
                    if (v instanceof String s && !s.isEmpty()) return s;
                } catch (Throwable ignored) {}
            }
        }
        return null;
    }

    private static String extractStoryMediaId(Object mutation) {
        Object media = findMediaInFields(mutation, 0, Collections.newSetFromMap(new IdentityHashMap<>()));
        if (media != null) {
            String id = readMediaId(media);
            if (id != null && !id.isEmpty()) return id;
        }
        return findMediaIdString(mutation, 0, Collections.newSetFromMap(new IdentityHashMap<>()));
    }

    private static Object findMediaInFields(Object obj, int depth, Set<Object> visited) {
        if (obj == null || depth > 3 || !visited.add(obj)) return null;
        if (IgModels.isMedia(obj)) return obj;
        String cn = obj.getClass().getName();
        if (!cn.startsWith("X.") && !cn.startsWith("com.instagram.")) return null;
        for (Class<?> c = obj.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : SafeReflect.fields(c)) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
                try {
                    f.setAccessible(true);
                    Object v = f.get(obj);
                    if (v == null) continue;
                    if (IgModels.isMedia(v)) return v;
                    if (depth < 3) {
                        Object nested = findMediaInFields(v, depth + 1, visited);
                        if (nested != null) return nested;
                    }
                } catch (Throwable ignored) {}
            }
        }
        return null;
    }

    private static String readMediaId(Object media) {
        String id = IgModels.readString(media, "id");
        if (id != null && !id.isEmpty()) return id;
        id = IgModels.readString(media, "pk");
        if (id != null && !id.isEmpty()) return id;
        try {
            Method m = media.getClass().getMethod("getId");
            Object v = m.invoke(media);
            if (v instanceof String s && !s.isEmpty()) return s;
        } catch (Throwable ignored) {}
        return null;
    }

    /** Fallback for text-only story reply mutations carrying {@code "<mediaPk>_<ownerId>"} directly. */
    private static String findMediaIdString(Object obj, int depth, Set<Object> visited) {
        if (obj == null || depth > 2 || !visited.add(obj)) return null;
        String cn = obj.getClass().getName();
        if (!cn.startsWith("X.") && !cn.startsWith("com.instagram.")) return null;
        for (Class<?> c = obj.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : SafeReflect.fields(c)) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                try {
                    f.setAccessible(true);
                    Object v = f.get(obj);
                    if (v instanceof String s && isCompositeMediaId(s)) return s;
                    if (v != null && !f.getType().isPrimitive() && depth < 2) {
                        String nested = findMediaIdString(v, depth + 1, visited);
                        if (nested != null) return nested;
                    }
                } catch (Throwable ignored) {}
            }
        }
        return null;
    }

    private static boolean isCompositeMediaId(String s) {
        int sep = s.indexOf('_');
        if (sep < 10 || sep >= s.length() - 3 || s.indexOf('_', sep + 1) >= 0) return false;
        for (int i = 0; i < s.length(); i++) {
            if (i == sep) continue;
            char ch = s.charAt(i);
            if (ch < '0' || ch > '9') return false;
        }
        return true;
    }
}
