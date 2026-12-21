package ps.reso.instaeclipse.mods.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ProfileMenuHookCountTest {
    @Test
    public void parsesHeaderPostCounts() {
        assertEquals(0, ProfileMenuHook.parseCount("0"));
        assertEquals(0, ProfileMenuHook.parseCount("٠"));
        assertEquals(1, ProfileMenuHook.parseCount("1"));
        assertEquals(1234, ProfileMenuHook.parseCount("1,234"));
        assertTrue(ProfileMenuHook.parseCount("12.5K") > 0);
        assertEquals(-1, ProfileMenuHook.parseCount("posts"));
        assertEquals(-1, ProfileMenuHook.parseCount(""));
        assertEquals(-1, ProfileMenuHook.parseCount(null));
    }
}
