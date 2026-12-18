package ps.reso.instaeclipse.utils.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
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

import ps.reso.instaeclipse.Xposed.Module;

/**
 * Sweep checkpoints: a mid-sweep stage must never read as "complete" (the warm check
 * compares the plain value), and an interrupted sweep's stage must be readable back so
 * the next launch can log where it stopped. The partial form carries the cache schema,
 * like the runtime key, so a checkpoint from an older schema is not progress here.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = android.app.Application.class)
public class DexKitCacheCheckpointTest {

    private static final String KEY = "InstallComplete";
    private static final String COMPLETE = "27";

    @Before public void reset() {
        Module.moduleSourceDir = null;
        DexKitCache.clearCache();
        DexKitCache.init(ApplicationProvider.getApplicationContext(), "386314291|s4");
    }

    @After public void cleanup() {
        DexKitCache.clearCache();
        Module.moduleSourceDir = null;
    }

    @Test public void partialCheckpointIsNotCompleteAndNamesItsStage() {
        String partial = DexKitCache.checkpointValue(COMPLETE, "ghost-metaai");
        assertNotEquals(COMPLETE, partial);
        assertEquals("ghost-metaai", DexKitCache.checkpointStage(partial, COMPLETE));
    }

    @Test public void finishedCheckpointIsThePlainCompleteValue() {
        assertEquals(COMPLETE, DexKitCache.checkpointValue(COMPLETE, null));
        assertNull(DexKitCache.checkpointStage(COMPLETE, COMPLETE));
        assertNull(DexKitCache.checkpointStage(null, COMPLETE));
        assertNull(DexKitCache.checkpointStage("unrelated", COMPLETE));
    }

    @Test public void checkpointRoundTripsThroughPrefs() {
        DexKitCache.saveCheckpoint(KEY, COMPLETE, "extras-dm");
        String stored = DexKitCache.loadString(KEY);
        assertEquals("extras-dm", DexKitCache.checkpointStage(stored, COMPLETE));

        DexKitCache.saveCheckpoint(KEY, COMPLETE, null);
        assertEquals(COMPLETE, DexKitCache.loadString(KEY));
        assertNull(DexKitCache.checkpointStage(DexKitCache.loadString(KEY), COMPLETE));
    }

    @Test public void partialValueCarriesTheCurrentSchema() {
        assertTrue(DexKitCache.checkpointValue(COMPLETE, "dev")
                .endsWith("|s" + DexKitCache.CACHE_SCHEMA));
    }
}
