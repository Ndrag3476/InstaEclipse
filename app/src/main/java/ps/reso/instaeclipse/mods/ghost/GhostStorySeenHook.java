package ps.reso.instaeclipse.mods.ghost;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Map;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.Xposed.Module;
import ps.reso.instaeclipse.utils.core.DexKitCache;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Hide Story / Reel Views.
 *
 * MODERN (IG 442+/447): seen-reports go through a per-session store (LX/00dS,
 * "PendingReelSeenStateStore") extending the batch base LX/04Qy ("PendingActionStore").
 * Two send paths, both building the "media/seen/" request via the item builder (LX/00dT.A04):
 *   1. Batch: reels inserted into the pending map (base A0D(String,Object)/A0E(Map)) and flushed.
 *   2. Immediate: on story-viewer stop/back, the store's A0O(item)V builds+sends one item
 *      directly (bypasses the pending map - this is the path a normal story view takes).
 * Fix: no-op BOTH the inserts and the immediate sender, scoped to the store, when the feature
 * is on. All are void / result-unused → NPE-safe (unlike nulling the builder A04).
 *
 * LEGACY (IG <=441, e.g. 436): a single {@code final void ()} method that references
 * "media/seen/" directly is the sender; nulling it suppresses the report. Kept as a fallback
 * so older Instagram versions/clones keep working.
 */
public class GhostStorySeenHook {

    private static final String CACHE_KEY        = "GhostStorySeen_v2";     // modern: store class name
    private static final String CACHE_KEY_LEGACY = "GhostStorySeen_legacy"; // legacy: sender method

    public void handleStorySeenBlock(DexKitBridge bridge) {
        // Fast path: whichever path was resolved+cached last (per IG version).
        if (DexKitCache.isCacheValid()) {
            String storeName = DexKitCache.loadString(CACHE_KEY);
            if (storeName != null) {
                try {
                    Class<?> storeClass = Class.forName(storeName, false, Module.hostClassLoader);
                    int n = hookStoreSendersScopedTo(storeClass);
                    ModuleLog.line("(InstaEclipse | StoryBlock): ✅ Hooked (cached) " + n + " sender(s) on " + storeName);
                    FeatureStatusTracker.setHooked("GhostStories");
                    return;
                } catch (Throwable t) {
                    ModuleLog.line("(InstaEclipse | StoryBlock): ⚠️ Cached modern resolve failed: " + t.getMessage());
                }
            }
            Method legacy = DexKitCache.loadMethod(CACHE_KEY_LEGACY, Module.hostClassLoader);
            if (legacy != null) {
                XposedBridge.hookMethod(legacy, legacyHook());
                ModuleLog.line("(InstaEclipse | StoryBlock): ✅ Hooked (cached legacy): "
                        + legacy.getDeclaringClass().getName() + "." + legacy.getName());
                FeatureStatusTracker.setHooked("GhostStories");
                return;
            }
        }

        // Modern first (447), then legacy (436) - keep the old path for older versions.
        if (tryModernBatchBlock(bridge)) return;
        if (tryLegacyBlock(bridge)) return;
        ModuleLog.line("(InstaEclipse | StoryBlock): ❌ Story-seen sender not resolved on any path");
        FeatureStatusTracker.setMissing("GhostStories");
    }

    /** IG 442+/447: block the reel-seen store's inserts + immediate sender. */
    private boolean tryModernBatchBlock(DexKitBridge bridge) {
        try {
            List<MethodData> seenMethods = DexKitQueryCache.findMethod(bridge, FindMethod.create()
                    .matcher(MethodMatcher.create().usingStrings("media/seen/")));
            if (seenMethods.isEmpty()) return false;

            // The (1-arg, object-returning) builder - its declaring class is the pending ITEM.
            MethodData builder = null;
            for (MethodData m : seenMethods) {
                if (m.getParamTypes().size() == 1 && !"void".equals(String.valueOf(m.getReturnType()))) {
                    builder = m;
                    break;
                }
            }
            if (builder == null) return false; // older shape (no builder) → let legacy handle it

            String itemClassName = builder.getClassName();
            String storeClassName = null;
            for (MethodData caller : DexKitQueryCache.callers(bridge, builder)) {
                String cn = caller.getClassName();
                if (cn != null && !cn.equals(itemClassName)) { storeClassName = cn; break; }
            }
            if (storeClassName == null) return false;

            Class<?> storeClass = Class.forName(storeClassName, false, Module.hostClassLoader);
            int n = hookStoreSendersScopedTo(storeClass);
            if (n == 0) return false;

            DexKitCache.saveString(CACHE_KEY, storeClassName);
            ModuleLog.line("(InstaEclipse | StoryBlock): ✅ Hooked " + n + " sender(s) on store " + storeClassName
                    + " (item builder: " + itemClassName + "." + builder.getName() + ")");
            FeatureStatusTracker.setHooked("GhostStories");
            return true;
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | StoryBlock): ⚠️ modern path error: " + t.getMessage());
            FeatureStatusTracker.setBroken("GhostStories", String.valueOf(t));
            return false;
        }
    }

    // ── Selective "Mark as seen" (#226) & "Mark as seen after interaction" ─────
    // Blocked seen calls are remembered (bounded) with a fingerprint of the strings they carry
    // (args + the pending item's fields). "Mark as seen" on a story replays the original calls whose
    // fingerprint contains that story's media id, so only that story is reported.
    private static final ThreadLocal<Boolean> REPLAYING = new ThreadLocal<>();
    private static final java.util.ArrayDeque<Object[]> BLOCKED = new java.util.ArrayDeque<>(); // {Member, this, args, fp}
    private static final int MAX_BLOCKED = 80;
    private static final long AUTO_ALLOW_TTL_MS = 5 * 60_000L;
    private static final long TRANSPORT_BYPASS_MS = 8_000L;
    private static final java.util.concurrent.ConcurrentHashMap<String, Long> AUTO_ALLOW_MEDIA_IDS =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile long transportAllowUntil = 0L;

    /** Opens a short transport bypass so replayed or interaction-allowed /media/seen/ reaches IG. */
    public static void allowTransportBriefly() {
        long until = android.os.SystemClock.elapsedRealtime() + TRANSPORT_BYPASS_MS;
        if (until > transportAllowUntil) transportAllowUntil = until;
    }

    /** True while an explicit or interaction-triggered story seen report is in flight. */
    public static boolean isTransportAllowed() {
        return transportAllowUntil > 0 && android.os.SystemClock.elapsedRealtime() < transportAllowUntil;
    }

    /**
     * Marks a story as seen after an interaction (like, reaction, reply). Replays any blocked
     * seen call already queued for {@code mediaId}, and also remembers {@code mediaId} briefly so
     * if Instagram queues the seen call when advancing or closing the story, it passes through.
     */
    public static int markSeenOrAllow(String mediaId) {
        if (mediaId == null || mediaId.isEmpty()) return 0;
        long until = android.os.SystemClock.elapsedRealtime() + AUTO_ALLOW_TTL_MS;
        pruneAutoAllowed(android.os.SystemClock.elapsedRealtime());
        AUTO_ALLOW_MEDIA_IDS.put(mediaId, until);
        int sep = mediaId.indexOf('_');
        if (sep > 0) AUTO_ALLOW_MEDIA_IDS.put(mediaId.substring(0, sep), until);
        int replayed = markSeen(mediaId);
        if (replayed == 0 && sep > 0) replayed = markSeen(mediaId.substring(0, sep));
        if (replayed > 0) {
            AUTO_ALLOW_MEDIA_IDS.remove(mediaId);
            if (sep > 0) AUTO_ALLOW_MEDIA_IDS.remove(mediaId.substring(0, sep));
        }
        return replayed;
    }

    private static void pruneAutoAllowed(long now) {
        if (AUTO_ALLOW_MEDIA_IDS.size() > 64) {
            AUTO_ALLOW_MEDIA_IDS.entrySet().removeIf(e -> e.getValue() < now);
        }
    }

    private static boolean matchesAutoAllowed(String fp) {
        if (fp == null || fp.isEmpty() || AUTO_ALLOW_MEDIA_IDS.isEmpty()) return false;
        long now = android.os.SystemClock.elapsedRealtime();
        for (Map.Entry<String, Long> e : AUTO_ALLOW_MEDIA_IDS.entrySet()) {
            if (e.getValue() < now) {
                AUTO_ALLOW_MEDIA_IDS.remove(e.getKey(), e.getValue());
                continue;
            }
            if (fp.contains(e.getKey())) {
                return true;
            }
        }
        return false;
    }

    private static String fingerprintOf(Object[] args) {
        StringBuilder fp = new StringBuilder();
        if (args != null) {
            java.util.Set<Object> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            for (Object a : args) collectStrings(a, fp, 0, seen);
        }
        return fp.toString();
    }

    private static void rememberBlocked(XC_MethodHook.MethodHookParam param, String fp) {
        try {
            synchronized (BLOCKED) {
                BLOCKED.addLast(new Object[]{param.method, param.thisObject, param.args.clone(), fp});
                while (BLOCKED.size() > MAX_BLOCKED) BLOCKED.removeFirst();
            }
        } catch (Throwable ignored) {}
    }

    private static void collectStrings(Object o, StringBuilder out, int depth, java.util.Set<Object> seen) {
        if (o == null || depth > 2 || out.length() > 4000 || !seen.add(o)) return;
        if (o instanceof CharSequence cs) { out.append(cs).append('|'); return; }
        if (o instanceof Map<?, ?> m) {
            for (Map.Entry<?, ?> e : m.entrySet()) {
                collectStrings(e.getKey(), out, depth + 1, seen);
                collectStrings(e.getValue(), out, depth + 1, seen);
            }
            return;
        }
        String cn = o.getClass().getName();
        if (!cn.startsWith("X.") && !cn.startsWith("com.instagram.")) return;
        for (Class<?> c = o.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
                try { f.setAccessible(true); collectStrings(f.get(o), out, depth + 1, seen); }
                catch (Throwable ignored) {}
            }
        }
    }

    /**
     * Sends the story-seen report(s) that ghost mode blocked for this media id. Returns how many
     * blocked calls were replayed (0 = nothing remembered for it, e.g. viewed before IG restarted).
     */
    public static int markSeen(String mediaId) {
        if (mediaId == null || mediaId.isEmpty()) return 0;
        java.util.List<Object[]> hits = new java.util.ArrayList<>();
        synchronized (BLOCKED) {
            java.util.Iterator<Object[]> it = BLOCKED.iterator();
            while (it.hasNext()) {
                Object[] e = it.next();
                if (((String) e[3]).contains(mediaId)) { hits.add(e); it.remove(); }
            }
        }
        int n = 0;
        if (!hits.isEmpty()) allowTransportBriefly();
        for (Object[] e : hits) {
            try {
                REPLAYING.set(Boolean.TRUE);
                XposedBridge.invokeOriginalMethod((java.lang.reflect.Member) e[0], e[1], (Object[]) e[2]);
                n++;
            } catch (Throwable t) {
                ModuleLog.line("(InstaEclipse | StoryBlock): ⚠️ mark-seen replay: " + t);
            } finally {
                REPLAYING.remove();
            }
        }
        ModuleLog.line("(InstaEclipse | StoryBlock): mark-seen " + ps.reso.instaeclipse.utils.log.LogRedact.id(mediaId) + " -> replayed " + n);
        return n;
    }

    /** IG <=441 (436): the sender is a single {@code final void ()} method referencing "media/seen/". */
    private boolean tryLegacyBlock(DexKitBridge bridge) {
        try {
            List<MethodData> methods = DexKitQueryCache.findMethod(bridge, FindMethod.create()
                    .matcher(MethodMatcher.create().usingStrings("media/seen/")));
            for (MethodData method : methods) {
                Method m;
                try { m = method.getMethodInstance(Module.hostClassLoader); }
                catch (Throwable e) { continue; }
                int mod = m.getModifiers();
                if (Modifier.isFinal(mod) && m.getReturnType() == void.class && m.getParameterCount() == 0) {
                    DexKitCache.saveMethod(CACHE_KEY_LEGACY, m);
                    XposedBridge.hookMethod(m, legacyHook());
                    ModuleLog.line("(InstaEclipse | StoryBlock): ✅ Hooked (legacy): "
                            + method.getClassName() + "." + method.getName());
                    FeatureStatusTracker.setHooked("GhostStories");
                    return true;
                }
            }
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | StoryBlock): ⚠️ legacy path error: " + t.getMessage());
        }
        return false;
    }

    private static XC_MethodHook legacyHook() {
        return new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                if (FeatureFlags.isGhostStory) param.setResult(null);
            }
        };
    }

    /**
     * Hooks (to no-op, when isGhostStory) the modern reel-seen store's send paths:
     *   - base inserts: (String,Object)->void and (Map)->void   [batch path]
     *   - store's own immediate sender: (item)->void            [A0O, direct path]
     * Base inserts are shared with other stores, so they are gated on the receiver being an
     * instance of {@code storeClass}; the immediate sender is declared on the store itself.
     * Returns the number of methods hooked.
     */
    private int hookStoreSendersScopedTo(final Class<?> storeClass) {
        XC_MethodHook gate = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                if (FeatureFlags.isGhostStory
                        && param.thisObject != null
                        && storeClass.isInstance(param.thisObject)) {
                    if (REPLAYING.get() == Boolean.TRUE) return; // our own "Mark as seen" replay
                    String fp = fingerprintOf(param.args);
                    if (matchesAutoAllowed(fp)) {
                        allowTransportBriefly();
                        return;
                    }
                    rememberBlocked(param, fp);
                    param.setResult(null); // void: skip the send / queue - nothing reported
                }
            }
        };

        int hooked = 0;

        // Batch inserts live on the base class (PendingActionStore).
        for (Class<?> c = storeClass.getSuperclass(); c != null && c != Object.class; c = c.getSuperclass()) {
            boolean found = false;
            for (Method m : c.getDeclaredMethods()) {
                if (m.getReturnType() != void.class) continue;
                Class<?>[] p = m.getParameterTypes();
                boolean perItem = p.length == 2 && p[0] == String.class && p[1] == Object.class;
                boolean bulk    = p.length == 1 && Map.class.isAssignableFrom(p[0]);
                if (!perItem && !bulk) continue;
                try { m.setAccessible(true); XposedBridge.hookMethod(m, gate); hooked++; found = true; }
                catch (Throwable t) { ModuleLog.line("(InstaEclipse | StoryBlock): ⚠️ insert hook failed: " + t.getMessage()); }
            }
            if (found) break; // inserts all live on the same base level
        }

        // Immediate sender: the store's OWN void method taking a single non-framework object
        // (the pending item, e.g. LX/00dT). That is A0O - builds+sends one seen directly.
        for (Method m : storeClass.getDeclaredMethods()) {
            if (m.getReturnType() != void.class) continue;
            Class<?>[] p = m.getParameterTypes();
            if (p.length != 1) continue;
            Class<?> pt = p[0];
            if (pt.isPrimitive() || pt == String.class || Map.class.isAssignableFrom(pt)
                    || java.util.Collection.class.isAssignableFrom(pt)) continue;
            try { m.setAccessible(true); XposedBridge.hookMethod(m, gate); hooked++; }
            catch (Throwable t) { ModuleLog.line("(InstaEclipse | StoryBlock): ⚠️ immediate-sender hook failed: " + t.getMessage()); }
        }

        return hooked;
    }
}
