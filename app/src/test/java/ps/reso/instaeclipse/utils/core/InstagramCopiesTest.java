package ps.reso.instaeclipse.utils.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.os.Bundle;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Map;

/** Two Instagrams on one phone: the app shows the picked one's settings, and neither gets the other's. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class InstagramCopiesTest {
    private static final String OFFICIAL = "com.instagram.android";
    private static final String CLONE = "com.instagramclone.android";
    private final Application app = ApplicationProvider.getApplicationContext();
    private SharedPreferences cache;

    @Before public void setup() {
        install(OFFICIAL);
        install(CLONE);
        cache = CommonUtils.companionCache(app);
    }

    @Test public void theCloneDoesNotChangeWhatIsShownForTheOfficialOne() {
        InstagramCopies.received(app, OFFICIAL, ig("isGhostSeen", false, 100));
        InstagramCopies.received(app, CLONE, ig("isGhostSeen", true, 200));
        assertFalse(cache.getBoolean("isGhostSeen", true));
    }

    @Test public void aMixFromBeforeIsPutRight() {
        cache.edit().putBoolean("isGhostSeen", true).commit(); // came from the clone
        InstagramCopies.received(app, OFFICIAL, ig("isGhostSeen", false, 100));
        assertFalse(cache.getBoolean("isGhostSeen", true));
    }

    @Test public void pickingShowsThatOnesSettingsAndBack() {
        Bundle official = ig("isGhostSeen", false, 100);
        official.putBoolean("likeUndo", true); // the clone never saved this one
        InstagramCopies.received(app, OFFICIAL, official);
        InstagramCopies.received(app, CLONE, ig("isGhostSeen", true, 200));
        cache.edit().putString("homePinnedShortcuts", "likeUndo").commit();

        pick(CLONE);
        assertTrue(cache.getBoolean("isGhostSeen", false));
        assertFalse(cache.contains("likeUndo"));
        assertEquals("the app's own settings stay", "likeUndo", cache.getString("homePinnedShortcuts", ""));

        pick(OFFICIAL);
        assertFalse(cache.getBoolean("isGhostSeen", true));
        assertTrue(cache.getBoolean("likeUndo", false));
    }

    @Test public void aChangeMadeHereGoesToThePickedOneOnly() {
        InstagramCopies.received(app, OFFICIAL, ig("isGhostSeen", false, 100));
        InstagramCopies.received(app, CLONE, ig("isGhostSeen", false, 100));
        Intent change = new Intent("ps.reso.instaeclipse.ACTION_UPDATE_PREF")
                .putExtra("key", "isGhostSeen").putExtra("value", true);
        CommonUtils.broadcastToInstagram(app, change);
        assertEquals("addressed to the picked one", OFFICIAL, change.getPackage());
        long sent = cache.getLong("__ts_isGhostSeen", 0);
        assertTrue(cache.getBoolean("isGhostSeen", false));

        // The official one takes it over.
        Map<String, Object> forOfficial = InstagramCopies.exportFor(app, OFFICIAL);
        assertEquals(true, forOfficial.get("isGhostSeen"));
        assertEquals(sent, forOfficial.get("__ts_isGhostSeen"));

        // The clone must not take it over when it starts or comes back.
        assertFalse(InstagramCopies.exportFor(app, CLONE).containsKey("__ts_isGhostSeen"));

        // Picked: the clone's own value is shown, and it still has nothing to take over.
        pick(CLONE);
        assertFalse(cache.getBoolean("isGhostSeen", true));
        assertFalse(InstagramCopies.exportFor(app, CLONE).containsKey("__ts_isGhostSeen"));
    }

    @Test public void aThemeColourForOneDoesNotRestartTheOther() {
        Bundle official = ig("customThemeEnabled", true, 100);
        official.putString("themePaletteJson", "official");
        official.putLong("__igts_themePaletteJson", 100);
        Bundle clone = ig("customThemeEnabled", true, 100);
        clone.putString("themePaletteJson", "clone");
        clone.putLong("__igts_themePaletteJson", 100);
        InstagramCopies.received(app, OFFICIAL, official);
        InstagramCopies.received(app, CLONE, clone);

        pick(CLONE);
        assertEquals("clone", cache.getString("themePaletteJson", ""));
        CommonUtils.broadcastToInstagram(app, new Intent("ps.reso.instaeclipse.ACTION_UPDATE_PREF_STRING")
                .putExtra("key", "themePaletteJson").putExtra("value", "clone-red"));

        Map<String, Object> forOfficial = InstagramCopies.exportFor(app, OFFICIAL);
        assertFalse(forOfficial.containsKey("__ts_themePaletteJson"));
        Map<String, Object> forClone = InstagramCopies.exportFor(app, CLONE);
        assertEquals("clone-red", forClone.get("themePaletteJson"));
        assertTrue(forClone.containsKey("__ts_themePaletteJson"));

        // An in-app change in the official one leaves what is shown for the clone alone.
        Bundle later = ig("customThemeEnabled", true, 100);
        later.putString("themePaletteJson", "official-blue");
        later.putLong("__igts_themePaletteJson", 300);
        InstagramCopies.received(app, OFFICIAL, later);
        assertEquals("clone-red", cache.getString("themePaletteJson", ""));
    }

    @Test public void aChangeForOneThatWasNotRunningWaitsForItAsSent() {
        InstagramCopies.received(app, OFFICIAL, ig("isGhostSeen", false, 100));
        InstagramCopies.received(app, CLONE, ig("isGhostSeen", false, 100));
        CommonUtils.broadcastToInstagram(app, new Intent("ps.reso.instaeclipse.ACTION_UPDATE_PREF")
                .putExtra("key", "isGhostSeen").putExtra("value", true));
        long sent = cache.getLong("__ts_isGhostSeen", 0);

        // The official one was not running. The clone is picked and shown now.
        pick(CLONE);
        assertFalse(cache.getBoolean("isGhostSeen", true));
        Map<String, Object> forOfficial = InstagramCopies.exportFor(app, OFFICIAL);
        assertEquals("what was sent, not the clone's value", true, forOfficial.get("isGhostSeen"));
        assertEquals(sent, forOfficial.get("__ts_isGhostSeen"));

        pick(OFFICIAL); // still waiting there
        assertTrue(cache.getBoolean("isGhostSeen", false));

        // Taken over, then switched off in its own menu: that is what is shown.
        Bundle official = ig("isGhostSeen", false, sent + 5);
        official.putLong("__applied_isGhostSeen", sent);
        InstagramCopies.received(app, OFFICIAL, official);
        assertFalse(cache.getBoolean("isGhostSeen", true));
        assertEquals("a reinstalled Instagram gets its latest back", false,
                InstagramCopies.exportFor(app, OFFICIAL).get("isGhostSeen"));
    }

    @Test public void withOneInstagramAChangeGoesToAllAsBefore() {
        InstagramCopies.received(app, OFFICIAL, ig("isGhostSeen", false, 100));
        Intent change = new Intent("ps.reso.instaeclipse.ACTION_UPDATE_PREF")
                .putExtra("key", "isGhostSeen").putExtra("value", true);
        CommonUtils.broadcastToInstagram(app, change);
        assertEquals(null, change.getPackage());
        long sent = cache.getLong("__ts_isGhostSeen", 0);
        assertEquals(sent, InstagramCopies.exportFor(app, OFFICIAL).get("__ts_isGhostSeen"));
        // A copy that never ran with InstaEclipse yet takes it over when it does.
        Map<String, Object> forClone = InstagramCopies.exportFor(app, CLONE);
        assertEquals(true, forClone.get("isGhostSeen"));
        assertEquals(sent, forClone.get("__ts_isGhostSeen"));
    }

    @Test public void theFileFallbackOnlyTakesWhatWasSentToIt() {
        InstagramCopies.received(app, OFFICIAL, ig("isGhostSeen", false, 100));
        InstagramCopies.received(app, CLONE, ig("isGhostSeen", false, 100));
        CommonUtils.broadcastToInstagram(app, new Intent("ps.reso.instaeclipse.ACTION_UPDATE_PREF")
                .putExtra("key", "isGhostSeen").putExtra("value", true));
        Map<String, ?> file = cache.getAll();
        assertTrue(PrefsMerge.readableBy(OFFICIAL, file).containsKey("__ts_isGhostSeen"));
        assertFalse(PrefsMerge.readableBy(CLONE, file).containsKey("__ts_isGhostSeen"));
    }

    @Test public void withoutInstaEclipseInThePickedOneTheOtherIsShown() {
        InstagramCopies.received(app, CLONE, ig("isGhostSeen", true, 200));
        assertTrue(cache.getBoolean("isGhostSeen", false));
        InstagramCopies.received(app, CLONE, ig("isGhostSeen", false, 300));
        assertFalse(cache.getBoolean("isGhostSeen", true));
    }

    @Test public void anAnswerWithoutSettingsChangesNothing() {
        InstagramCopies.received(app, OFFICIAL, ig("isGhostSeen", true, 100));
        InstagramCopies.received(app, CLONE, ig("isGhostSeen", true, 100));
        Bundle error = new Bundle();
        error.putString("error", "Module reply exceeds the supported size");
        assertEquals(0, InstagramCopies.received(app, OFFICIAL, error));
        assertTrue(cache.getBoolean("isGhostSeen", false));
        assertFalse(cache.contains("error"));
    }

    private void pick(String pkg) {
        cache.edit().putString(CompanionPrefs.CHOSEN_INSTAGRAM, pkg).commit();
        InstagramCopies.showPicked(app);
    }

    private static Bundle ig(String key, boolean on, long changed) {
        Bundle b = new Bundle();
        b.putBoolean(key, on);
        b.putLong("__igts_" + key, changed);
        return b;
    }

    private void install(String pkg) {
        PackageInfo pi = new PackageInfo();
        pi.packageName = pkg;
        pi.versionName = "459.0.0.39.68";
        pi.applicationInfo = new ApplicationInfo();
        pi.applicationInfo.packageName = pkg;
        shadowOf(app.getPackageManager()).installPackage(pi);
    }
}
