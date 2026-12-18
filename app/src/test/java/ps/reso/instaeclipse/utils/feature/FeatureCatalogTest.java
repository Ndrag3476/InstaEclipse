package ps.reso.instaeclipse.utils.feature;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.HashSet;
import java.util.Set;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = android.app.Application.class)
public class FeatureCatalogTest {

    @After public void reset() {
        for (FeatureCatalog.Entry e : FeatureCatalog.ALL) {
            FeatureCatalog.set(e.key, e.type == FeatureCatalog.Type.BOOL ? (Object) (e.def == 1)
                    : e.type == FeatureCatalog.Type.TEXT ? "" : (Object) e.def);
        }
    }

    @Test public void entriesAreWellFormed() {
        Context ctx = ApplicationProvider.getApplicationContext();
        Set<String> keys = new HashSet<>();
        // The catalog may legitimately be empty (the dead glass group was removed for 1.0.0);
        // every entry that does exist must still be well formed.
        for (FeatureCatalog.Entry e : FeatureCatalog.ALL) {
            assertTrue("duplicate " + e.key, keys.add(e.key));
            assertTrue("pref key style " + e.key, e.key.matches("[a-z][a-z0-9_]+"));
            assertNotEquals(e.key, 0, FeatureCatalog.sectionTitle(e.section));
            assertFalse("label " + e.key, ctx.getString(e.label).trim().isEmpty());
            if (e.summary != 0) assertFalse(ctx.getString(e.summary).trim().isEmpty());
            assertNotEquals("icon " + e.key, 0, e.icon);
            if (e.type == FeatureCatalog.Type.BOOL && e.parent == null) assertNotNull("status id " + e.key, e.status);
            if (e.parent != null) {
                FeatureCatalog.Entry p = FeatureCatalog.entry(e.parent);
                assertNotNull("parent of " + e.key, p);
                assertEquals(FeatureCatalog.Type.BOOL, p.type);
            }
            if (e.type == FeatureCatalog.Type.CHOICE) assertTrue(e.choices.length >= 2 && e.def >= 0 && e.def < e.choices.length);
            if (e.type == FeatureCatalog.Type.NUMBER) assertTrue(e.range[0] <= e.def && e.def <= e.range[1]);
        }
        for (String[] pair : FeatureCatalog.LEGACY) assertNotNull(FeatureCatalog.entry(pair[1]));
    }

    @Test public void everyEntryAddedThisReleaseIsMarkedNew() {
        for (FeatureCatalog.Entry e : FeatureCatalog.ALL) assertTrue(e.key, e.isNew());
    }

    @Test public void prefsRoundTrip() {
        SharedPreferences prefs = ApplicationProvider.getApplicationContext().getSharedPreferences("cat_test", Context.MODE_PRIVATE);
        // Every catalog entry survives a save -> reset -> load round trip (vacuous while the
        // catalog is empty, which is fine: the removed glass key below must stay unknown).
        java.util.Map<String, Object> expected = new java.util.HashMap<>();
        for (FeatureCatalog.Entry e : FeatureCatalog.ALL) {
            Object v;
            switch (e.type) {
                case BOOL: v = !(e.def == 1); break;
                case TEXT: v = "x"; break;
                default: v = FeatureCatalog.clamp(e, e.def + 1); break;
            }
            FeatureCatalog.set(e.key, v);
            expected.put(e.key, FeatureCatalog.value(e));
        }
        SharedPreferences.Editor ed = prefs.edit();
        CatalogPrefs.save(ed);
        ed.commit();
        reset();
        CatalogPrefs.load(prefs);
        for (FeatureCatalog.Entry e : FeatureCatalog.ALL) assertEquals(e.key, expected.get(e.key), FeatureCatalog.value(e));
        assertNull(FeatureCatalog.entry("myinsta_glass"));
        assertFalse(FeatureCatalog.on("myinsta_glass"));
        assertFalse(FeatureCatalog.on("hide_composer_camera"));
    }

    @Test public void wrongTypeInPrefsKeepsDefault() {
        SharedPreferences prefs = ApplicationProvider.getApplicationContext().getSharedPreferences("cat_test2", Context.MODE_PRIVATE);
        SharedPreferences.Editor ed = prefs.edit();
        for (FeatureCatalog.Entry e : FeatureCatalog.ALL) ed.putString(e.key, "yes");
        ed.commit();
        reset();
        CatalogPrefs.load(prefs);
        for (FeatureCatalog.Entry e : FeatureCatalog.ALL) {
            if (e.type == FeatureCatalog.Type.BOOL) assertEquals(e.key, e.def == 1, FeatureCatalog.raw(e.key));
        }
        assertFalse(FeatureCatalog.on("myinsta_glass"));
    }

    @Test public void unknownKeysAreOff() {
        assertFalse(FeatureCatalog.on("no_such_key"));
        assertNull(FeatureCatalog.entry(null));
        assertEquals("", FeatureCatalog.text("no_such_key"));
        // Removed for 1.0.0: the dead glass switch must not come back as a known key.
        assertNull(FeatureCatalog.entry("myinsta_glass"));
        assertFalse(FeatureCatalog.on("myinsta_glass"));
    }
}
