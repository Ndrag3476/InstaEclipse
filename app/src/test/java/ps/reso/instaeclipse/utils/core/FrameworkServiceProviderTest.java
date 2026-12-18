package ps.reso.instaeclipse.utils.core;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.os.Binder;
import android.os.Bundle;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowBinder;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class FrameworkServiceProviderTest {
    @After public void reset() { ShadowBinder.reset(); }

    @Test public void onlyRootAndSystemAreTheFramework() {
        for (int uid : new int[] { 0, 1000, 1_001_000 }) assertTrue(FrameworkServiceProvider.isFramework(uid));
        // shell, an app, our own app in a second user, isolated
        for (int uid : new int[] { 2000, 10_123, 1_010_123, 99_000 }) assertFalse(FrameworkServiceProvider.isFramework(uid));
    }

    @Test public void anAppsServiceNeverReachesTheLibrary() {
        FrameworkServiceProvider p = Robolectric.setupContentProvider(FrameworkServiceProvider.class);
        Bundle service = new Bundle();
        service.putBinder("binder", new Binder());
        ShadowBinder.setCallingUid(10_123);
        assertThrows(SecurityException.class, () -> p.call("SendBinder", null, service));
        ShadowBinder.setCallingUid(0);
        assertNotNull("the library answers the framework", p.call("SendBinder", null, service));
    }
}
