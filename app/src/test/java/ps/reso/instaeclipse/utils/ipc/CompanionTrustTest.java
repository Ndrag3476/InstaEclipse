package ps.reso.instaeclipse.utils.ipc;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.pm.PackageInfo;
import android.content.pm.PermissionInfo;
import android.content.pm.Signature;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.security.MessageDigest;

import ps.reso.instaeclipse.BuildConfig;

/** An app with the companion's name or permission isn't the companion. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE)
public class CompanionTrustTest {
    private static final String US = BuildConfig.APPLICATION_ID;
    private static final int SIGNATURE = PermissionInfo.PROTECTION_SIGNATURE;

    @Test public void onlyOurCertificateAndOurOwnSignaturePermissionPass() {
        assertNull(CompanionTrust.problem(true, true, US, SIGNATURE));
        assertNotNull(CompanionTrust.problem(false, false, US, SIGNATURE));
        assertNotNull(CompanionTrust.problem(true, false, US, SIGNATURE));
        assertTrue(CompanionTrust.problem(true, true, "com.example.attacker", SIGNATURE).contains("com.example.attacker"));
        assertNotNull(CompanionTrust.problem(true, true, null, SIGNATURE));
        assertNotNull(CompanionTrust.problem(true, true, US, PermissionInfo.PROTECTION_NORMAL));
    }

    @Test public void certificateNeedsExactlyOneSigner() throws Exception {
        PackageInfo pi = new PackageInfo();
        assertNull(CompanionTrust.certificate(pi));
        Signature s = new Signature(new byte[] { 1, 2, 3 });
        pi.signatures = new Signature[] { s };
        assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(new byte[] { 1, 2, 3 }), CompanionTrust.certificate(pi));
        pi.signatures = new Signature[] { s, s };
        assertNull(CompanionTrust.certificate(pi));
    }
}
