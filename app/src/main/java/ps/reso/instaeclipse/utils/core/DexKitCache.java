package ps.reso.instaeclipse.utils.core;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import ps.reso.instaeclipse.xposedcompat.XposedBridge;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Caches DexKit-resolved method signatures in SharedPreferences, keyed by
 * Instagram's version code <em>and</em> the InstaEclipse module build. On the
 * first run (or after an IG / module update), DexKit runs as normal and saves
 * each resolved {@link Method} descriptor. On every subsequent launch of the
 * same pair, the saved descriptor is used via reflection - skipping DexKit.
 * A fresh install may instead start from the descriptor snapshot baked into
 * the module APK (see {@link #seedFromAsset}).
 *
 * <h3>Usage pattern (single method)</h3>
 * <pre>
 *   if (DexKitCache.isCacheValid()) {
 *       Method m = DexKitCache.loadMethod("MyHook", classLoader);
 *       if (m != null) { hookIt(m); return; }
 *   }
 *   // DexKit path
 *   Method m = findViaDexKit(bridge);
 *   if (m != null) {
 *       DexKitCache.saveMethod("MyHook", m);
 *       hookIt(m);
 *   }
 * </pre>
 *
 * <h3>Separator</h3>
 * Method descriptors are encoded as {@code className + NUL + methodName + NUL + descriptor}.
 * The NUL character ({@code \u0000}) never appears in class/method names or JVM descriptors.
 */
public class DexKitCache {

    private static final String PREF_NAME  = "instaeclipse_dexkit_cache";
    private static final String KEY_VER    = "_v";
    private static final String KEY_MOD    = "_mod";
    private static final char   SEP        = '\u0000';
    /**
     * Baked descriptor snapshot generated once from a completed phone sweep (see seed export).
     * Best-effort, single build only: the seed key is one exact {@code IG vc|s<schema>} pair
     * (currently {@code 386314291|s4}), so fresh installs on that exact Instagram build start
     * warm and every other build starts cold. A per-build/multi-key seed needs a completed
     * sweep export per build (debug.instaeclipse.exportcache) and is future work - the key
     * check in {@link #seedFromAsset} already refuses a mismatched build, so a stale seed
     * can never be applied to the wrong Instagram.
     */
    private static final String SEED_ASSET = "instaeclipse_dexkit_seed.json";
    /**
     * Bump when a DexKit query/matcher (or the descriptor encoding) changes.
     */
    public static final int CACHE_SCHEMA = 4;
    /**
     * How long a cached "found nothing" is trusted before the discovery runs again. One
     * failed search (empty result from a swallowed error) must not disable a hook forever,
     * while a genuinely absent feature only pays one DexKit query per day.
     */
    private static final long NEGATIVE_TTL_MS = 24L * 60 * 60 * 1000;

    private static SharedPreferences prefs;
    private static boolean cacheValid = false;
    /** Non-{@link RescanReason#NONE} when this process cleared the cache at {@link #init}. */
    private static RescanReason rescanReason = RescanReason.NONE;
    private static boolean rescanNoticeConsumed = false;

    /** Why the hooks cache was wiped for this process (drives the one-shot update popup). */
    public enum RescanReason {
        NONE,
        FIRST_RUN,
        IG_UPDATE,
        MODULE_UPDATE,
        BOTH
    }

    // ── Lifecycle ────────────────────────────────────────────────────────────

    /**
     * Must be called once per app-attach, before any hooks run.
     * Compares {@code igVersion} (e.g. the IG long version code as a string)
     * with the stored version; clears the cache when they differ.
     */
    public static void init(Context context, String igVersion) {
        init(context, igVersion, null);
    }

    /**
     * Same as {@link #init(Context, String)}, also keyed by the InstaEclipse
     * {@code moduleVersion} (typically {@code BuildConfig.VERSION_CODE}). A module
     * update with the same Instagram build still invalidates the cache so new
     * DexKit matchers are not skipped via stale descriptors.
     */
    public static void init(Context context, String igVersion, String moduleVersion) {
        prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        String storedIg = prefs.getString(KEY_VER, "");
        String storedMod = prefs.getString(KEY_MOD, "");
        String mod = moduleVersion != null ? moduleVersion : "";
        // The schema is part of the runtime key (storedIg form "vc|s<schema>"), so bumping
        // CACHE_SCHEMA alone invalidates a stale cache. Production callers pass the plain IG
        // version code; older tests/callers may pass the full "vc|s<schema>" shape. Both
        // normalize to the same stored shape (one migration exception below).
        String normalizedIg = igVersion.contains("|s") ? igVersion : igVersion + "|s" + CACHE_SCHEMA;
        // Always log what was stored vs requested, so a FIRST_RUN (or any wipe) can be
        // diagnosed from the log alone instead of guessed from field reports.
        ModuleLog.line("(DexKitCache) init storedIg=" + storedIg + " storedMod=" + storedMod
                + " ig=" + igVersion + " mod=" + mod + " normalizedIg=" + normalizedIg);
        // Migration: a pre-schema stamp stores the plain vc. Trust it once and restamp below,
        // so upgrading does not throw away an otherwise warm cache.
        boolean igOk = storedIg.equals(normalizedIg) || storedIg.equals(igVersion);
        boolean modOk = mod.isEmpty() || storedMod.equals(mod);
        if (igOk && modOk && !storedIg.isEmpty()) {
            cacheValid = true;
            rescanReason = RescanReason.NONE;
            if (!storedIg.equals(normalizedIg)) {
                prefs.edit().putString(KEY_VER, normalizedIg).apply();
            }
            ModuleLog.line("(DexKitCache) Cache valid for IG " + igVersion
                    + (mod.isEmpty() ? "" : " / module " + mod));
            return;
        }

        cacheValid = false;
        boolean hadIg = !storedIg.isEmpty();
        boolean hadMod = !storedMod.isEmpty();
        boolean igChanged = hadIg && !igOk;
        boolean modChanged = !mod.isEmpty() && hadMod && !modOk;
        if (!hadIg && !hadMod) rescanReason = RescanReason.FIRST_RUN;
        else if (igChanged && modChanged) rescanReason = RescanReason.BOTH;
        else if (igChanged) rescanReason = RescanReason.IG_UPDATE;
        else if (modChanged || (!mod.isEmpty() && !modOk)) rescanReason = RescanReason.MODULE_UPDATE;
        else rescanReason = RescanReason.FIRST_RUN;

        SharedPreferences.Editor ed = prefs.edit().clear().putString(KEY_VER, normalizedIg);
        if (!mod.isEmpty()) ed.putString(KEY_MOD, mod);
        ed.apply();
        // Start from the descriptors baked into the module when the seed was made for this
        // Instagram build + schema; an IG update still fails the seed's key check and starts cold.
        if (seedFromAsset(context, normalizedIg, mod)) {
            cacheValid = true;
            rescanReason = RescanReason.NONE;
            ModuleLog.line("(DexKitCache) Seeded from " + SEED_ASSET + " for IG " + igVersion);
            return;
        }
        ModuleLog.line("(DexKitCache) IG " + storedIg + "→" + igVersion
                + " module " + storedMod + "→" + mod
                + ", cache cleared (" + rescanReason + ")");
    }

    /** Returns {@code true} when the stored cache matches this IG + module build. */
    public static boolean isCacheValid() {
        return cacheValid;
    }

    /** Why a cold re-scan started this process, or {@link RescanReason#NONE}. */
    public static RescanReason getRescanReason() {
        return rescanReason;
    }

    /**
     * One-shot: {@code true} the first time a cold re-scan notice should be shown
     * this process (IG and/or module update, or first run).
     */
    public static boolean consumeRescanNotice() {
        if (rescanReason == RescanReason.NONE || rescanNoticeConsumed) return false;
        rescanNoticeConsumed = true;
        return true;
    }

    /**
     * Wipes all cached descriptors and marks the cache invalid for this session.
     * DexKit will re-run its full search on the next Instagram restart.
     */
    public static void clearCache() {
        if (prefs == null) return;
        prefs.edit().clear().apply();
        cacheValid = false;
        rescanReason = RescanReason.MODULE_UPDATE;
        rescanNoticeConsumed = false;
        ModuleLog.line("(DexKitCache) Cache manually cleared: DexKit will re-run on next launch");
    }

    // ── Single method ────────────────────────────────────────────────────────

    public static void saveMethod(String key, Method m) {
        if (prefs == null || m == null) return;
        prefs.edit().putString("m_" + key, encode(m)).apply();
    }

    /** Returns {@code null} on any decode failure (treat as a cache miss). */
    public static Method loadMethod(String key, ClassLoader loader) {
        if (prefs == null) return null;
        String val = prefs.getString("m_" + key, null);
        return val != null ? decode(val, loader) : null;
    }

    // ── Multiple methods ─────────────────────────────────────────────────────

    public static void saveMethods(String key, List<Method> methods) {
        if (prefs == null || methods == null) return;
        SharedPreferences.Editor ed = prefs.edit();
        if (methods.isEmpty()) {
            // Negative result - never permanent. "Found nothing" is indistinguishable from
            // "the search failed" (a DexKit hiccup, an unreadable dex, a resolver that swallows
            // its error into an empty list), so the negative is stamped and expires after
            // NEGATIVE_TTL_MS; a later launch then re-runs the discovery and re-caches whatever
            // it finds. Without this, one failed search would leave the hook uninstalled for
            // the whole life of the cache.
            ed.putInt("mc_" + key, 0).putLong("mn_" + key, System.currentTimeMillis()).apply();
            return;
        }
        ed.putInt("mc_" + key, methods.size());
        for (int i = 0; i < methods.size(); i++) {
            ed.putString("m_" + key + "_" + i, encode(methods.get(i)));
        }
        ed.remove("mn_" + key);
        ed.apply();
    }

    /**
     * Returns the cached list, or {@code null} if any entry is missing / cannot
     * be decoded (so the whole DexKit search is re-run in that case).
     */
    public static List<Method> loadMethods(String key, ClassLoader loader) {
        if (prefs == null) return null;
        int count = prefs.getInt("mc_" + key, -1);
        if (count < 0) return null;
        // A cached empty list is a negative result. Trust it only while it is fresh: an
        // expired negative reads as a miss, so the discovery runs again instead of
        // installing nothing for the rest of the cache's life.
        if (count == 0 && negativeExpired(key)) return null;
        List<Method> result = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            String val = prefs.getString("m_" + key + "_" + i, null);
            if (val == null) return null;
            Method m = decode(val, loader);
            if (m == null) return null;
            result.add(m);
        }
        return result;
    }

    // ── Arbitrary strings (class names, etc.) ────────────────────────────────

    public static void saveString(String key, String value) {
        if (prefs == null) return;
        prefs.edit().putString("s_" + key, value).apply();
    }

    public static String loadString(String key) {
        if (prefs == null) return null;
        return prefs.getString("s_" + key, null);
    }

    /**
     * Waits until the queued {@link android.content.SharedPreferences.Editor#apply()} writes hit
     * disk. Call once when a sweep completes so an immediate process kill cannot lose the cache.
     */
    public static void flush() {
        if (prefs != null) prefs.edit().commit();
    }

    // ── Sweep checkpoints ────────────────────────────────────────────────────

    /**
     * Checkpoint value written under the sweep-complete key. Mid-sweep stages are
     * {@code <completeValue>@<stage>|s<schema>}; the finished sweep writes the plain
     * {@code completeValue}, which is what the warm check compares against. Keying the
     * partial form with the schema keeps a checkpoint from an older cache schema from
     * being read as progress for this one.
     */
    public static String checkpointValue(String completeValue, String stage) {
        if (stage == null || stage.isEmpty()) return completeValue;
        return completeValue + "@" + stage + "|s" + CACHE_SCHEMA;
    }

    /** Persists sweep progress after a hook group (see {@link #checkpointValue}). */
    public static void saveCheckpoint(String completeKey, String completeValue, String stage) {
        saveString(completeKey, checkpointValue(completeValue, stage));
    }

    /** The stage a previous interrupted sweep reached, or {@code null} when none/finished. */
    public static String checkpointStage(String storedValue, String completeValue) {
        if (storedValue == null || storedValue.equals(completeValue)) return null;
        int at = storedValue.indexOf('@');
        if (at < 0 || !storedValue.startsWith(completeValue + "@")) return null;
        String rest = storedValue.substring(at + 1);
        int schema = rest.indexOf("|s");
        return schema >= 0 ? rest.substring(0, schema) : rest;
    }

    // ── Query-result negatives (DexKitQueryCache) ────────────────────────────
    //
    // A completed DexKitQueryCache search that found nothing used to be re-run on every
    // launch. The empty result is now cached (as an empty string under the query key) and
    // stamped here; the stamp is trusted for NEGATIVE_TTL_MS, then the query runs again.
    // Boundedness is safe for three reasons: the query key already hashes the query, the
    // whole cache (stamps included) is wiped when the IG version or schema in the key
    // changes, and 24h mirrors the mn_ negative TTL used for method-descriptor caches -
    // long enough to skip a day of launches, short enough that a transient failure
    // (unreadable dex, native hiccup) cannot disable a query for a cache's whole life.

    /** Stamps a query key whose latest completed search found nothing. */
    public static void saveQueryNegative(String queryKey) {
        if (prefs == null || queryKey == null) return;
        prefs.edit().putLong("qn_" + queryKey, System.currentTimeMillis()).apply();
    }

    /** Drops a query key's negative stamp (a later search found results). */
    public static void clearQueryNegative(String queryKey) {
        if (prefs == null || queryKey == null) return;
        prefs.edit().remove("qn_" + queryKey).apply();
    }

    /** True when a stamped negative is still within {@link #NEGATIVE_TTL_MS}. */
    public static boolean queryNegativeFresh(String queryKey) {
        if (prefs == null || queryKey == null) return false;
        long saved = prefs.getLong("qn_" + queryKey, 0L);
        return saved > 0L && System.currentTimeMillis() - saved <= NEGATIVE_TTL_MS;
    }

    /** True when a stamped negative exists but has expired (query must run again). */
    public static boolean queryNegativeExpired(String queryKey) {
        if (prefs == null || queryKey == null) return false;
        long saved = prefs.getLong("qn_" + queryKey, 0L);
        return saved > 0L && System.currentTimeMillis() - saved > NEGATIVE_TTL_MS;
    }

    // ── Baked seed (precomputed on one device, shipped in the module) ────────

    /**
     * Restores the descriptor snapshot shipped as {@code assets/instaeclipse_dexkit_seed.json}.
     * Only used when the host has no cache yet and the snapshot was made for this exact IG
     * version + schema, so a different Instagram build can never receive stale descriptors.
     */
    /**
     * The Instagram-build + schema part of a runtime cache key ({@code ig|s<schema>|m<module>}),
     * which is what a shipped seed is written for.
     */
    static String seedKey(String buildKey) {
        if (buildKey == null) return "";
        int module = buildKey.indexOf("|m");
        return module < 0 ? buildKey : buildKey.substring(0, module);
    }

    private static boolean seedFromAsset(Context context, String igVersion, String moduleVersion) {
        try {
            String seed = readSeed(context);
            if (seed == null) return false;
            JSONObject root = new JSONObject(seed);
            // The seed is written for an Instagram build + schema, never for one module build: it
            // is regenerated when a query changes, and tying it to a commit would make every
            // module update start cold. The module part of the runtime key is therefore ignored
            // here and stamped onto the imported entries below. Callers pass either a plain
            // Instagram version code (schema appended here) or a full "ig|s<schema>|m<module>"
            // build key (module part dropped by seedKey).
            String checkKey = igVersion.contains("|s") ? igVersion : igVersion + "|s" + CACHE_SCHEMA;
            if (!seedKey(checkKey).equals(root.optString("key"))) return false;
            JSONObject entries = root.optJSONObject("entries");
            if (entries == null || entries.length() == 0) return false;
            SharedPreferences.Editor editor = prefs.edit();
            int n = 0;
            for (Iterator<String> it = entries.keys(); it.hasNext(); ) {
                String key = it.next();
                Object value = entries.opt(key);
                if (value instanceof String) editor.putString(key, (String) value);
                else if (value instanceof Integer) editor.putInt(key, (Integer) value);
                else if (value instanceof Long) editor.putLong(key, (Long) value);
                else if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
                else continue;
                n++;
            }
            // Adopt the seed under THIS module build's key: the entries came from a seed, but the
            // running build is the one that must find them valid next launch. Without this the
            // stored key would stay the seed's and every launch would clear + reseed.
            editor.putString(KEY_VER, igVersion);
            if (moduleVersion != null && !moduleVersion.isEmpty()) {
                editor.putString(KEY_MOD, moduleVersion);
            }
            if (!editor.commit()) return false;
            ModuleLog.line("(DexKitCache) seed entries=" + n + " for " + igVersion);
            return true;
        } catch (Throwable t) {
            ModuleLog.line("(DexKitCache) seed failed: " + t);
            return false;
        }
    }

    /**
     * Reads the seed from the module APK itself. The host context's assets are Instagram's, not
     * the module's, so {@code context.getAssets()} cannot see it under LSPatch.
     */
    private static String readSeed(Context context) {
        String source = ps.reso.instaeclipse.Xposed.Module.moduleSourceDir;
        if (source != null) {
            try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(source)) {
                java.util.zip.ZipEntry entry = zip.getEntry("assets/" + SEED_ASSET);
                if (entry != null) try (InputStream in = zip.getInputStream(entry)) {
                    return readAll(in);
                }
            } catch (Throwable ignored) {
                // Not a zip (directory install); fall through to the host assets.
            }
        }
        try (InputStream in = context.getAssets().open(SEED_ASSET)) {
            return readAll(in);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Writes every stored descriptor as JSON, for the one-off seed generation build. */
    public static boolean exportTo(File out) {
        try {
            String json = exportJson();
            if (json == null) return false;
            File parent = out.getParentFile();
            if (parent != null && !parent.isDirectory()) parent.mkdirs();
            try (Writer writer = new OutputStreamWriter(new FileOutputStream(out), StandardCharsets.UTF_8)) {
                writer.write(json);
            }
            ModuleLog.line("(DexKitCache) exported -> " + out);
            return true;
        } catch (Throwable t) {
            ModuleLog.line("(DexKitCache) export failed: " + t);
            return false;
        }
    }

    /** The full descriptor snapshot as JSON, or null when there is no cache. */
    public static String exportJson() {
        if (prefs == null) return null;
        try {
            JSONObject entries = new JSONObject();
            for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
                Object value = entry.getValue();
                if (value instanceof String || value instanceof Integer
                        || value instanceof Long || value instanceof Boolean) {
                    entries.put(entry.getKey(), value);
                }
            }
            JSONObject root = new JSONObject();
            // Export the seed's own key shape (Instagram + schema), not the runtime key: a seed
            // tied to one module build could never be shipped, and check-dex-seed.py requires it.
            root.put("key", seedKey(prefs.getString(KEY_VER, "")));
            root.put("entries", entries);
            ModuleLog.line("(DexKitCache) export entries=" + entries.length());
            return root.toString();
        } catch (Throwable t) {
            ModuleLog.line("(DexKitCache) export failed: " + t);
            return null;
        }
    }

    /**
     * Cached list-of-methods query. A non-empty cached list is a permanent hit. A cached empty
     * list is a *negative*: trusted for {@link #NEGATIVE_TTL_MS}, then the discovery runs
     * again - a hook whose search failed must not stay uninstalled forever (resolvers turn
     * their own errors into empty lists, so "failed" and "genuinely absent" look alike).
     */
    public static List<Method> methods(String key, ClassLoader loader, Supplier<List<Method>> resolver) {
        if (isCacheValid()) {
            List<Method> cached = loadMethods(key, loader);
            if (cached != null) return cached;
        }
        List<Method> found;
        try {
            found = resolver.get();
        } catch (Throwable t) {
            ModuleLog.line("(DexKitCache) " + key + " resolve failed: " + t);
            ps.reso.instaeclipse.utils.feature.FeatureStatusTracker.lookupFailed();
            return new ArrayList<>();
        }
        if (found == null) {
            // The resolver gave up (its own failure path); cache nothing so the next launch
            // retries the discovery instead of remembering an empty result.
            return new ArrayList<>();
        }
        saveMethods(key, found);
        return found;
    }

    /**
     * Remembers under {@code key} that this Instagram version doesn't have the target, unless a
     * search failed in this run: then the next start looks again.
     */
    public static void saveMissing(String key) {
        if (ps.reso.instaeclipse.utils.feature.FeatureStatusTracker.lookupsReliable()) saveString(key, "missing");
    }

    /** True when a cached "found nothing" is old enough to no longer be trusted. */
    private static boolean negativeExpired(String key) {
        long saved = prefs.getLong("mn_" + key, 0L);
        // No timestamp (a seed import or a pre-fix build): keep the old behavior and trust it,
        // so an existing warm cache and the shipped seed keep working unchanged.
        return saved > 0L && System.currentTimeMillis() - saved > NEGATIVE_TTL_MS;
    }

    /** Stable descriptor for a resolved method; safe to store and re-resolve later. */
    public static String encodeMethod(Method method) {
        return encode(method);
    }

    /** Resolves {@link #encodeMethod} output against the current host class loader. */
    public static Method decodeMethod(String encoded, ClassLoader loader) {
        return decode(encoded, loader);
    }

    /** Stable descriptor for a resolved field; safe to store and re-resolve later. */
    public static String encodeField(java.lang.reflect.Field field) {
        return field.getDeclaringClass().getName() + SEP + field.getName() + SEP + descriptor(field.getType());
    }

    /** Resolves {@link #encodeField} output against the current host class loader. */
    public static java.lang.reflect.Field decodeField(String encoded, ClassLoader loader) {
        try {
            int i1 = encoded.indexOf(SEP);
            int i2 = encoded.indexOf(SEP, i1 + 1);
            if (i1 < 0 || i2 < 0) return null;
            Class<?> clazz = Class.forName(encoded.substring(0, i1), false, loader);
            java.lang.reflect.Field field = clazz.getDeclaredField(encoded.substring(i1 + 1, i2));
            if (!descriptor(field.getType()).equals(encoded.substring(i2 + 1))) return null;
            field.setAccessible(true);
            return field;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String readAll(InputStream in) throws java.io.IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[16 * 1024];
        for (int read = in.read(buffer); read != -1; read = in.read(buffer)) out.write(buffer, 0, read);
        return out.toString(StandardCharsets.UTF_8.name());
    }

    // ── Encoding / Decoding ──────────────────────────────────────────────────

    private static String encode(Method m) {
        return m.getDeclaringClass().getName() + SEP + m.getName() + SEP + descriptor(m);
    }

    private static Method decode(String encoded, ClassLoader loader) {
        try {
            int i1 = encoded.indexOf(SEP);
            int i2 = encoded.indexOf(SEP, i1 + 1);
            if (i1 < 0 || i2 < 0) return null;
            String className  = encoded.substring(0, i1);
            String methodName = encoded.substring(i1 + 1, i2);
            String desc       = encoded.substring(i2 + 1);
            Class<?> clazz = Class.forName(className, false, loader);
            for (Method m : ps.reso.instaeclipse.utils.core.SafeReflect.methods(clazz)) {
                if (m.getName().equals(methodName) && descriptor(m).equals(desc)) {
                    m.setAccessible(true);
                    return m;
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static String descriptor(Class<?> type) {
        StringBuilder sb = new StringBuilder();
        typeDesc(sb, type);
        return sb.toString();
    }

    /** Builds a JVM method descriptor string, e.g. {@code (Ljava/lang/String;I)V}. */
    private static String descriptor(Method m) {
        StringBuilder sb = new StringBuilder("(");
        for (Class<?> p : m.getParameterTypes()) typeDesc(sb, p);
        sb.append(")");
        typeDesc(sb, m.getReturnType());
        return sb.toString();
    }

    private static void typeDesc(StringBuilder sb, Class<?> t) {
        while (t.isArray()) { sb.append('['); t = t.getComponentType(); }
        if (t.isPrimitive()) {
            if      (t == void.class)    sb.append('V');
            else if (t == boolean.class) sb.append('Z');
            else if (t == byte.class)    sb.append('B');
            else if (t == char.class)    sb.append('C');
            else if (t == short.class)   sb.append('S');
            else if (t == int.class)     sb.append('I');
            else if (t == long.class)    sb.append('J');
            else if (t == float.class)   sb.append('F');
            else if (t == double.class)  sb.append('D');
        } else {
            sb.append('L').append(t.getName().replace('.', '/')).append(';');
        }
    }
}
