package ps.reso.instaeclipse.mods.devops.config;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.os.Bundle;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class DataImportActivityTest {
    @Test public void thePickerOpensOnceAlsoWhenThePhoneIsTurned() {
        DataImportActivity first = Robolectric.buildActivity(DataImportActivity.class).create().get();
        assertNotNull(shadowOf(first).getNextStartedActivityForResult());
        DataImportActivity again = Robolectric.buildActivity(DataImportActivity.class).create(new Bundle()).get();
        assertNull(shadowOf(again).getNextStartedActivityForResult());
    }
}
