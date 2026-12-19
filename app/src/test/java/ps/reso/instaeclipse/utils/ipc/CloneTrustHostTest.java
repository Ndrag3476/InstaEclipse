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

    private static final String SHARED = ps.reso.instaeclipse.utils.patcher.PatchKey.SHARED_SHA256;
    private static final String OWN = SHARED.replace('c', 'd');

    @Test
    public void aPinOfTheOwnKeyIsAccepted() {
        assertTrue(CloneTrust.acceptable(OWN, OWN, true, false));
        assertTrue(CloneTrust.acceptable(OWN, OWN, true, true));
    }

    @Test
    public void aSharedKeyPinWithoutConsentIsRefused() {
        // A pin from before 1.0 has no consent stored with it.
        assertFalse(CloneTrust.acceptable(SHARED, SHARED, true, false));
    }

    @Test
    public void aSharedKeyPinWithConsentIsAccepted() {
        assertTrue(CloneTrust.acceptable(SHARED, SHARED, true, true));
        assertTrue(CloneTrust.acceptable(SHARED, SHARED, false, false));
    }

    @Test
    public void aChangedSignerIsRefused() {
        assertFalse(CloneTrust.acceptable(OWN, SHARED, true, true));
        assertFalse(CloneTrust.acceptable(SHARED, OWN, true, true));
        assertFalse(CloneTrust.acceptable(OWN, OWN.replace('d', 'e'), false, false));
        assertFalse(CloneTrust.acceptable(OWN, null, true, true));
        assertFalse(CloneTrust.acceptable(null, OWN, false, true));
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
