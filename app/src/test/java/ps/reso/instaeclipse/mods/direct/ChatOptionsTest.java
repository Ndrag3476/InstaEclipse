package ps.reso.instaeclipse.mods.direct;

import static org.junit.Assert.*;

import org.junit.After;
import org.junit.Test;

import java.util.TimeZone;

import ps.reso.instaeclipse.utils.feature.FeatureCatalog;

public class ChatOptionsTest {
    private static final long HOUR = 3_600_000L, NOON = 1_800_014_400_000L; // 12:00 UTC

    @After public void reset() {
        for (String key : new String[]{"composer_hide_camera", "composer_hide_sticker"}) FeatureCatalog.set(key, false);
    }

    @Test public void onlyChosenButtonsGoAway() {
        assertFalse(ComposerButtonsHook.hidesButton("CAMERA"));
        FeatureCatalog.set("composer_hide_camera", true);
        FeatureCatalog.set("composer_hide_sticker", true);
        assertTrue(ComposerButtonsHook.hidesButton("CAMERA"));
        assertTrue(ComposerButtonsHook.hidesButton("STICKER_SEARCH"));
        assertFalse(ComposerButtonsHook.hidesButton("GALLERY"));
        assertFalse(ComposerButtonsHook.hidesButton("SEND"));
        assertFalse(ComposerButtonsHook.hidesButton(null));
    }

    @Test public void aRunningCallKeepsItsButton() {
        assertTrue(ComposerButtonsHook.startsCall("COMBINED_CALL_V3"));
        assertTrue(ComposerButtonsHook.startsCall("VIDEO_CALL"));
        assertFalse(ComposerButtonsHook.startsCall("ONGOING_VIDEO_CALL"));
        assertFalse(ComposerButtonsHook.startsCall("PERSISTENT_MENU"));
    }

    @Test public void daysFollowTheCalendar() {
        TimeZone utc = TimeZone.getTimeZone("UTC");
        long midnight = NOON - NOON % (24 * HOUR), noon = midnight + 12 * HOUR;
        assertEquals(0, ActiveTimeHook.daysAgo(noon, midnight, utc));
        assertEquals(1, ActiveTimeHook.daysAgo(noon, midnight - 1, utc));
        assertEquals(1, ActiveTimeHook.daysAgo(noon, midnight - 24 * HOUR, utc));
        assertEquals(2, ActiveTimeHook.daysAgo(noon, midnight - 24 * HOUR - 1, utc));
    }

    @Test public void alertsDoNotRepeat() {
        AlertPolicy p = new AlertPolicy();
        assertTrue(p.typing("a", 0));
        assertFalse(p.typing("a", AlertPolicy.TYPING_PAUSE_MS - 1));
        assertTrue(p.typing("b", 1));
        assertTrue(p.typing("a", AlertPolicy.TYPING_PAUSE_MS));
        assertFalse("the first status is no news", p.online("u", true));
        assertFalse(p.online("u", false));
        assertTrue(p.online("u", true));
        assertFalse(p.online("u", true));
        assertTrue(p.mayShowOnline("u", 0));
        assertFalse(p.mayShowOnline("u", AlertPolicy.ONLINE_PAUSE_MS - 1));
        assertTrue(p.mayShowOnline("u", AlertPolicy.ONLINE_PAUSE_MS));
        assertFalse("not several at once", p.mayShowOnline("v", AlertPolicy.ONLINE_PAUSE_MS + 1));
    }
}
