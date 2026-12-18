package ps.reso.instaeclipse.utils.core;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * People coming from 0.8.3 keep their settings: every value 0.8.3 saves is read and saved again unchanged.
 * settings-keys-0.8.3.txt lists the keys and types of 0.8.3's SettingsManager.saveAllFlags.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = android.app.Application.class)
public class SettingsFrom083Test {

    private static Map<String, String> keys() throws Exception {
        Map<String, String> keys = new LinkedHashMap<>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(
                SettingsFrom083Test.class.getResourceAsStream("/settings-keys-0.8.3.txt")))) {
            for (String line; (line = in.readLine()) != null; ) keys.put(line.split(" ")[0], line.split(" ")[1]);
        }
        return keys;
    }

    private Map<String, Object> changedByUpdate(boolean on) throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        SharedPreferences prefs = context.getSharedPreferences("instaeclipse_prefs", Context.MODE_PRIVATE);
        SharedPreferences.Editor edit = prefs.edit().clear();
        for (Map.Entry<String, String> key : keys().entrySet()) {
            switch (key.getValue()) {
                case "Boolean": edit.putBoolean(key.getKey(), on); break;
                case "Int": edit.putInt(key.getKey(), 7); break;
                case "String": edit.putString(key.getKey(), "7.0"); break;
                default: fail("new type " + key);
            }
        }
        edit.putBoolean("themeLightMigratedV1", true).commit();
        Map<String, ?> before = new LinkedHashMap<>(prefs.getAll());
        java.lang.reflect.Field held = SettingsManager.class.getDeclaredField("prefs");
        held.setAccessible(true);
        held.set(null, prefs);
        SettingsManager.loadAllFlags(context);
        SettingsManager.saveAllFlags();
        Map<String, Object> changed = new TreeMap<>();
        for (String key : keys().keySet())
            if (!before.get(key).equals(prefs.getAll().get(key))) changed.put(key, prefs.getAll().get(key));
        return changed;
    }

    @Test public void everythingSwitchedOnStaysOn() throws Exception {
        assertEquals(235, keys().size());
        assertEquals(Map.of(), changedByUpdate(true));
    }

    @Test public void everythingSwitchedOffStaysOff() throws Exception {
        assertEquals(Map.of(), changedByUpdate(false));
    }
}
