package ps.reso.instaeclipse.utils.dialog;

import static org.junit.Assert.assertArrayEquals;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

// DialogUtils.<clinit> creates a main-Looper Handler (search debounce), so this
// needs the Robolectric sandbox instead of the plain not-mocked android.jar.
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class LinkSettingsActionsTest {
    @Test public void openByDefaultFirstOnAndroid12() {
        assertArrayEquals(new String[]{"android.settings.APP_OPEN_BY_DEFAULT_SETTINGS",
                "android.settings.APPLICATION_DETAILS_SETTINGS"}, DialogUtils.linkSettingsActions(31));
    }

    @Test public void appInfoOnOlderAndroid() {
        assertArrayEquals(new String[]{"android.settings.APPLICATION_DETAILS_SETTINGS"}, DialogUtils.linkSettingsActions(30));
    }
}
