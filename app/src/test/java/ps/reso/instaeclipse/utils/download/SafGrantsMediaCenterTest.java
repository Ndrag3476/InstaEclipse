package ps.reso.instaeclipse.utils.download;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Collections;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class SafGrantsMediaCenterTest {
    private static final String IE = "content://com.android.externalstorage.documents/tree/primary%3ADownload%2FInstaEclipse";

    /** Resetting the download folder must not take Download/InstaEclipse away from the Media Center. */
    @Test public void keepsAFolderTheMediaCenterUses() {
        SharedPreferences prefs = ApplicationProvider.getApplicationContext()
                .getSharedPreferences("t", Context.MODE_PRIVATE);
        prefs.edit().putStringSet(SafGrants.MEDIA_CENTER_FOLDERS, Collections.singleton(IE)).commit();
        assertFalse(SafGrants.shouldRelease(IE, null, SafGrants.inUse(prefs, "")));
        prefs.edit().clear().commit();
        assertTrue(SafGrants.shouldRelease(IE, null, SafGrants.inUse(prefs, "")));
    }
}
