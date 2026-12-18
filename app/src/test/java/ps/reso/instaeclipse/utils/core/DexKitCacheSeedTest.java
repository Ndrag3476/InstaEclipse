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

import ps.reso.instaeclipse.Xposed.Module;

/** Covers the real "shipped seed" path: asset → SharedPreferences → cache lookup. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = android.app.Application.class)
public class DexKitCacheSeedTest {

    private static final String SEEDED_BUILD = "386314291|s4";

    @Before public void reset() {
        // readSeed() prefers the module APK when present; tests must use the asset instead.
        Module.moduleSourceDir = null;
        DexKitCache.clearCache();
    }

    @After public void cleanup() {
        DexKitCache.clearCache();
        Module.moduleSourceDir = null;
    }

    @Test public void seedForTheCurrentSchemaIsRestored() {
        Context context = ApplicationProvider.getApplicationContext();
        DexKitCache.init(context, SEEDED_BUILD);

        assertTrue("a matching seed makes the cache valid on a fresh install",
                DexKitCache.isCacheValid());
        assertNotNull("string entries are still seeded",
                DexKitCache.loadString("MediaAdapter.bindings"));
    }

    /**
     * The runtime cache key carries the module build identity; the shipped seed never does. A
     * module identity in the key must not disable the seed, or every module update would start
     * with a full cold DexKit sweep.
     */
    @Test public void seedSurvivesTheModuleIdentityInTheRuntimeKey() {
        Context context = ApplicationProvider.getApplicationContext();
        DexKitCache.init(context, SEEDED_BUILD + "|m25-f1ed1912");
        assertTrue("a module identity in the key must not disable the shipped seed",
                DexKitCache.isCacheValid());
        assertNotNull(DexKitCache.loadString("MediaAdapter.bindings"));
        // The seed adopts this build's key, so the next launch is valid without reseeding.
        DexKitCache.init(context, SEEDED_BUILD + "|m25-f1ed1912");
        assertTrue(DexKitCache.isCacheValid());
    }

    /**
     * A module update changes the identity in the key, which must drop descriptors the old
     * build resolved - otherwise an updated hook keeps replaying the old query's results.
     */
    @Test public void moduleUpdateInvalidatesDescriptorsFromTheOldBuild() {
        Context context = ApplicationProvider.getApplicationContext();
        DexKitCache.init(context, SEEDED_BUILD + "|m25-old");
        DexKitCache.saveString("resolved.by.old.build", "1");
        DexKitCache.init(context, SEEDED_BUILD + "|m26-new");
        assertNull("a module update must drop what the old build resolved",
                DexKitCache.loadString("resolved.by.old.build"));
    }

    /** The seed's key is the Instagram build + schema; the module part is not part of it. */
    @Test public void seedKeyDropsTheModuleIdentity() {
        assertEquals(SEEDED_BUILD, DexKitCache.seedKey(SEEDED_BUILD + "|m25-f1ed1912"));
        assertEquals(SEEDED_BUILD, DexKitCache.seedKey(SEEDED_BUILD));
        assertEquals("", DexKitCache.seedKey(null));
    }

    /**
     * Production passes the plain IG version code; the schema must end up in the stored key
     * anyway ({@code vc|s<schema>}), so a later schema bump mismatches and invalidates.
     */
    @Test public void plainVersionCodeShapeSeedsAndStampsTheSchema() {
        Context context = ApplicationProvider.getApplicationContext();
        DexKitCache.init(context, "386314291");

        assertTrue("the plain production shape must seed like the test shape",
                DexKitCache.isCacheValid());
        assertEquals(SEEDED_BUILD, context.getSharedPreferences("instaeclipse_dexkit_cache",
                        Context.MODE_PRIVATE).getString("_v", ""));
        assertNotNull("the shipped seed carries the sweep-complete marker",
                DexKitCache.loadString("InstallComplete"));
    }

    /** A stored key from another schema shape must not survive a schema-shaped init. */
    @Test public void olderSchemaShapeInvalidatesTheCache() {
        Context context = ApplicationProvider.getApplicationContext();
        DexKitCache.init(context, "386314291");
        DexKitCache.saveString("resolved.by.schema4", "1");

        DexKitCache.init(context, "386314291|s3");
        assertFalse(DexKitCache.isCacheValid());
        assertNull(DexKitCache.loadString("resolved.by.schema4"));
    }

    @Test public void seedFromAnotherSchemaIsNotUsed() {
        Context context = ApplicationProvider.getApplicationContext();
        DexKitCache.init(context, "386314291|s3");

        assertFalse("a seed for an older cache schema must not be trusted", DexKitCache.isCacheValid());
        assertNull(DexKitCache.loadString("MediaAdapter.bindings"));
    }

    @Test public void schemaMigrationReseedsInsteadOfStartingCold() {
        Context context = ApplicationProvider.getApplicationContext();
        DexKitCache.init(context, "386314291|s3");
        assertFalse(DexKitCache.isCacheValid());

        // Same Instagram build, newer schema: init must clear the old entries and then seed.
        DexKitCache.init(context, SEEDED_BUILD);
        assertTrue(DexKitCache.isCacheValid());
        assertNotNull(DexKitCache.loadString("MediaAdapter.bindings"));
    }
}
