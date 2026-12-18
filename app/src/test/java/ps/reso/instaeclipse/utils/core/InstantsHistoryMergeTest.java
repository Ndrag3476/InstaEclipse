package ps.reso.instaeclipse.utils.core;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** The two Instants history switches became one: on if either old one was on, once. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = android.app.Application.class)
public class InstantsHistoryMergeTest {

    private SharedPreferences prefs(Boolean keepViewed, Boolean history) {
        Context c = ApplicationProvider.getApplicationContext();
        SharedPreferences p = c.getSharedPreferences("merge_test", Context.MODE_PRIVATE);
        SharedPreferences.Editor e = p.edit().clear();
        if (keepViewed != null) e.putBoolean("keepViewedInstants", keepViewed);
        if (history != null) e.putBoolean("keepInstantHistory", history);
        e.commit();
        return p;
    }

    @Test public void oldKeepViewedTurnsHistoryOn() {
        SharedPreferences p = prefs(true, false);
        assertTrue(SettingsManager.migrateInstantsHistory(p));
        assertTrue(p.getBoolean("keepInstantHistory", false));
        assertFalse(p.contains("keepViewedInstants"));
    }

    @Test public void historyAloneStaysOn() {
        SharedPreferences p = prefs(null, true);
        SettingsManager.migrateInstantsHistory(p);
        assertTrue(p.getBoolean("keepInstantHistory", false));
    }

    @Test public void bothOffStayOff() {
        SharedPreferences p = prefs(false, false);
        SettingsManager.migrateInstantsHistory(p);
        assertFalse(p.getBoolean("keepInstantHistory", true));
    }

    @Test public void runsOnlyOnceSoTurningItOffSticks() {
        SharedPreferences p = prefs(true, false);
        SettingsManager.migrateInstantsHistory(p);
        p.edit().putBoolean("keepInstantHistory", false).putBoolean("keepViewedInstants", true).commit();
        assertFalse(SettingsManager.migrateInstantsHistory(p));
        assertFalse(p.getBoolean("keepInstantHistory", true));
    }
}
