package ps.reso.instaeclipse.utils.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import ps.reso.instaeclipse.Xposed.Module;

/**
 * A "found nothing" must not be cached forever: one failed search (an empty result that a
 * resolver produced after swallowing its own error) would otherwise keep the hook uninstalled
 * for the whole life of the cache, because an empty cached list reads as a valid hit.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = android.app.Application.class)
public class DexKitCacheNegativeTest {

    /** Matches {@link DexKitCache#PREF_NAME}; the stamp lives next to the cached entries. */
    private static final String PREFS = "instaeclipse_dexkit_cache";
    private static final long DAY_MS = 24L * 60 * 60 * 1000;

    @Before public void reset() {
        // readSeed() prefers the module APK when present; tests must use the asset instead.
        Module.moduleSourceDir = null;
        DexKitCache.clearCache();
    }

    @After public void cleanup() {
        DexKitCache.clearCache();
        Module.moduleSourceDir = null;
    }

    private Context seeded() {
        Context context = ApplicationProvider.getApplicationContext();
        DexKitCache.init(context, "386314291|s4");
        assertTrue(DexKitCache.isCacheValid());
        return context;
    }

    /** Ages the negative stamp past the TTL, exactly like a day-old failed search. */
    private static void ageStamp(Context context, String key) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putLong("mn_" + key, System.currentTimeMillis() - DAY_MS - 1)
                .commit();
    }

    @Test public void freshNegativeIsATemporaryHit() {
        seeded();
        DexKitCache.saveMethods("hook.negative", new ArrayList<>());
        List<Method> cached = DexKitCache.loadMethods("hook.negative", null);
        assertNotNull("a fresh negative is a hit: no re-scan right after the search", cached);
        assertTrue(cached.isEmpty());
    }

    @Test public void expiredNegativeIsARetry() {
        Context context = seeded();
        DexKitCache.saveMethods("hook.expired", new ArrayList<>());
        ageStamp(context, "hook.expired");
        assertNull("an expired negative reads as a miss so the discovery re-runs",
                DexKitCache.loadMethods("hook.expired", null));
    }

    @Test public void legacyNegativeWithoutStampStaysTrusted() {
        Context context = seeded();
        // What a pre-fix build (or the shipped seed) writes: count 0 and no timestamp.
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt("mc_hook.legacy", 0).commit();
        assertNotNull("legacy negatives keep working: no mass re-scan after the fix",
                DexKitCache.loadMethods("hook.legacy", null));
    }

    @Test public void aSuccessfulSearchRemovesTheStamp() throws Exception {
        Context context = seeded();
        // The key once failed (a stamped negative), then a successful search re-saves it.
        DexKitCache.saveMethods("hook.recovered", new ArrayList<>());
        assertTrue(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getAll().containsKey("mn_hook.recovered"));
        java.lang.reflect.Method m = String.class.getMethod("length");
        DexKitCache.saveMethods("hook.recovered", List.of(m));
        assertFalse("a recovered key must not keep a stale negative stamp",
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                        .getAll().containsKey("mn_hook.recovered"));
        List<Method> cached = DexKitCache.loadMethods("hook.recovered", String.class.getClassLoader());
        assertNotNull(cached);
        assertEquals(1, cached.size());
    }

    @Test public void resolverGaveUpIsNotCachedAsANegative() {
        seeded();
        Supplier<List<Method>> gaveUp = () -> null;
        List<Method> out = DexKitCache.methods("hook.gaveup", null, gaveUp);
        assertTrue(out.isEmpty());
        assertNull("a resolver that gave up must not poison the cache",
                DexKitCache.loadMethods("hook.gaveup", null));
    }

    @Test public void resolverThrowIsNotCachedAsANegative() {
        seeded();
        Supplier<List<Method>> threw = () -> {
            throw new IllegalStateException("dexkit hiccup");
        };
        List<Method> out = DexKitCache.methods("hook.threw", null, threw);
        assertTrue(out.isEmpty());
        assertNull("a failed search must not poison the cache",
                DexKitCache.loadMethods("hook.threw", null));
    }

    @Test public void methodsRetriesAfterTheNegativeExpires() {
        Context context = seeded();
        // First run finds nothing (saved as a stamped negative).
        DexKitCache.methods("hook.retry", null, ArrayList::new);
        assertNotNull(DexKitCache.loadMethods("hook.retry", null));
        ageStamp(context, "hook.retry");
        AtomicInteger runs = new AtomicInteger();
        List<Method> out = DexKitCache.methods("hook.retry", null, () -> {
            runs.incrementAndGet();
            return new ArrayList<>();
        });
        assertTrue(out.isEmpty());
        assertEquals("an expired negative re-runs the discovery", 1, runs.get());
    }

    // ── Query-result negatives (DexKitQueryCache stamps, same TTL contract) ──

    @Test public void queryNegativeStampIsFreshThenExpires() {
        Context context = seeded();
        String key = "q_fm_0123456789abcdef0123456789abcdef01234567";
        assertFalse(DexKitCache.queryNegativeFresh(key));
        assertFalse(DexKitCache.queryNegativeExpired(key));

        DexKitCache.saveQueryNegative(key);
        assertTrue("a just-stamped empty query result is trusted",
                DexKitCache.queryNegativeFresh(key));
        assertFalse(DexKitCache.queryNegativeExpired(key));

        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putLong("qn_" + key, System.currentTimeMillis() - DAY_MS - 1).commit();
        assertFalse(DexKitCache.queryNegativeFresh(key));
        assertTrue("an aged stamp must re-run the query",
                DexKitCache.queryNegativeExpired(key));
    }

    @Test public void clearingAQueryNegativeRemovesBothStates() {
        seeded();
        String key = "q_fc_0123456789abcdef0123456789abcdef01234567";
        DexKitCache.saveQueryNegative(key);
        DexKitCache.clearQueryNegative(key);
        assertFalse(DexKitCache.queryNegativeFresh(key));
        assertFalse(DexKitCache.queryNegativeExpired(key));
    }

    @Test public void freshNegativeKeepsTheResolverSkipped() {
        Context context = seeded();
        AtomicInteger runs = new AtomicInteger();
        DexKitCache.methods("hook.warm", null, () -> {
            runs.incrementAndGet();
            return new ArrayList<>();
        });
        assertEquals(1, runs.get());
        // While the negative is fresh, later calls must not re-run the discovery.
        DexKitCache.methods("hook.warm", null, () -> {
            runs.incrementAndGet();
            return new ArrayList<>();
        });
        assertEquals("a fresh negative suppresses the re-scan", 1, runs.get());
        ageStamp(context, "hook.warm");
        DexKitCache.methods("hook.warm", null, () -> {
            runs.incrementAndGet();
            return new ArrayList<>();
        });
        assertEquals("after expiry the discovery runs again", 2, runs.get());
    }
}
