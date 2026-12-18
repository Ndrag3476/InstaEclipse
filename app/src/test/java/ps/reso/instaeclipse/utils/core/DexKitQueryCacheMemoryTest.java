package ps.reso.instaeclipse.utils.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import ps.reso.instaeclipse.Xposed.Module;

/**
 * Cold-process dedupe: results resolved earlier in the same process must be readable
 * while the persisted cache is still cold (mid-sweep), so a repeated query inside one
 * sweep does not re-scan the APK. {@link DexKitQueryCache#load} consults this map before
 * the validity-gated prefs.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = android.app.Application.class)
public class DexKitQueryCacheMemoryTest {

    private static final String KEY = "q_fm_aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    @Before public void reset() {
        Module.moduleSourceDir = null;
        DexKitCache.clearCache();
    }

    @After public void cleanup() {
        DexKitCache.clearCache();
        Module.moduleSourceDir = null;
    }

    @Test public void rememberedResultSurvivesTheColdValidityGate() {
        Context context = ApplicationProvider.getApplicationContext();
        // An unknown IG build: no seed, cache invalid - the mid-sweep state.
        DexKitCache.init(context, "999999999");
        assertFalse(DexKitCache.isCacheValid());

        DexKitQueryCache.remember(KEY, "Lcom/example/A;.m()V");
        assertEquals("Lcom/example/A;.m()V", DexKitQueryCache.recall(KEY));
    }

    @Test public void unknownKeyRecallsNull() {
        assertNull(DexKitQueryCache.recall("q_fm_never-resolved"));
        DexKitQueryCache.remember(null, "x");
        assertNull(DexKitQueryCache.recall(null));
    }
}
