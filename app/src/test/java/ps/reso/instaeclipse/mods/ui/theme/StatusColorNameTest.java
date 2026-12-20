package ps.reso.instaeclipse.mods.ui.theme;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Close friends / active-now / success colors keep Instagram's value under a custom theme. */
public class StatusColorNameTest {

    @Test
    public void closeFriendsAndGreensAreNotThemed() {
        String[] attrs = {"igds_color_close_friends", "igds_color_close_friends_gradient_start",
                "igds_color_success", "igds_color_active_badge", "igds_color_brand_ig_green"};
        for (String a : attrs) assertEquals(a, -1, IgThemeEngine.slotForAttrName(a));
        String[] colors = {"close_friends_color", "bds_green_5", "igds_prism_green_05", "igds_success"};
        for (String c : colors) assertEquals(c, -1, IgThemeEngine.slotForColorName(c));
    }

    @Test
    public void ordinaryColorsStillThemed() {
        assertTrue(IgThemeEngine.slotForAttrName("igds_color_primary_background") >= 0);
        assertTrue(IgThemeEngine.slotForColorName("bds_grey_9") >= 0);
        assertTrue(IgThemeEngine.slotForAttrName("igds_color_elevated_background") >= 0);
    }
}
