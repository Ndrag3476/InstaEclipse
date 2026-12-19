package ps.reso.instaeclipse.utils.ipc;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** Re-signed com.instagram.android (LSPatch / unclone) must be pinnable; random packages never. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class CloneTrustHostTest {
    @Test
    public void reSignedOfficialPackageIsPinnable() {
        Context ctx = ApplicationProvider.getApplicationContext();
        // Not installed / not Meta-signed in the test VM, so it must go through user approval.
        assertFalse(CompanionBridge.isOfficialHostSigner(ctx));
        assertTrue(CloneTrust.isPinnable(ctx, "com.instagram.android"));
    }

    @Test
    public void unsupportedPackagesAreNeverPinnable() {
        Context ctx = ApplicationProvider.getApplicationContext();
        assertFalse(CloneTrust.isPinnable(ctx, "com.example.attacker"));
        assertFalse(CloneTrust.isPinnable(ctx, null));
    }

    @Test
    public void thePublicKeyIsNeverAcceptedAsAPin() {
        String shared = ps.reso.instaeclipse.utils.patcher.PatchKey.SHARED_SHA256;
        String own = shared.replace('c', 'd');
        assertTrue(CloneTrust.acceptable(own, own, true));
        assertFalse(CloneTrust.acceptable(shared, shared, true));
        assertFalse(CloneTrust.acceptable(shared, own, true));
        assertFalse(CloneTrust.acceptable(own, shared, true));
        assertTrue(CloneTrust.acceptable(shared, shared, false));
        assertFalse(CloneTrust.acceptable(null, own, false));
    }

    @Test
    public void untrustedHostIsNotTrusted() {
        Context ctx = ApplicationProvider.getApplicationContext();
        assertFalse(CompanionBridge.isTrustedHost(ctx, "com.instagram.android"));
    }

    @Test
    public void theSameAppInAnotherProfileMatchesOnlyItsOwnAppId() {
        // u0_a209 and u10_a209 (clone profile / Dual Messenger): same install, other user.
        assertTrue(CompanionBridge.sameApp(10209, 1010209));
        assertTrue(CompanionBridge.sameApp(10209, 9510209));
        assertFalse(CompanionBridge.sameApp(10209, 1010210));
        assertFalse(CompanionBridge.sameApp(10209, 10210));
    }

    @Test
    public void allowingAnywayNeedsTheCompanionAndAnInstalledSharedKeyCopy() {
        Context ctx = ApplicationProvider.getApplicationContext();
        // Not installed here: nothing to allow, and nothing counts as allowed.
        assertFalse(CloneTrust.allowShared(ctx, "com.instafel.android"));
        assertFalse(CloneTrust.sharedAllowed(ctx, "com.instafel.android"));
        assertFalse(CloneTrust.hasOwnKey(ctx, "com.instafel.android"));
    }
}
