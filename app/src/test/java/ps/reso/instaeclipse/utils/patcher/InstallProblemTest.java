package ps.reso.instaeclipse.utils.patcher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import android.content.pm.PackageInstaller;

import org.junit.Test;

import ps.reso.instaeclipse.utils.patcher.InstallProblem.Kind;
import ps.reso.instaeclipse.utils.patcher.InstallProblem.Next;

public class InstallProblemTest {
    private static Kind pm(String s) { return InstallProblem.ofPm(s).kind; }

    @Test public void theCodeDecidesOverTheStatus() {
        // Android reports both a different signature and a newer version around the same status.
        assertEquals(Kind.OTHER_KEY, InstallProblem.of(PackageInstaller.STATUS_FAILURE_CONFLICT,
                "INSTALL_FAILED_UPDATE_INCOMPATIBLE: Existing package com.instagram.android signatures do not match newer version; ignoring!").kind);
        assertEquals(Kind.NEWER_INSTALLED, InstallProblem.of(PackageInstaller.STATUS_FAILURE,
                "INSTALL_FAILED_VERSION_DOWNGRADE: Downgrade detected").kind);
    }

    @Test public void withoutACodeTheStatusDecides() {
        assertEquals(Kind.CANCELLED, InstallProblem.of(PackageInstaller.STATUS_FAILURE_ABORTED, null).kind);
        assertEquals(Kind.BLOCKED, InstallProblem.of(PackageInstaller.STATUS_FAILURE_BLOCKED, "Play Protect").kind);
        assertEquals(Kind.OTHER, InstallProblem.of(PackageInstaller.STATUS_FAILURE, "odd").kind);
    }

    @Test public void readsWhatPmPrints() {
        InstallProblem p = InstallProblem.ofPm("Failure [INSTALL_FAILED_NO_MATCHING_ABIS: Failed to extract native libraries, res=-113]\n");
        assertEquals(Kind.WRONG_PHONE, p.kind);
        assertEquals("INSTALL_FAILED_NO_MATCHING_ABIS: Failed to extract native libraries, res=-113", p.detail);
        assertEquals(Kind.DAMAGED, pm("Failure [INSTALL_PARSE_FAILED_NO_CERTIFICATES: x]"));
        assertEquals(Kind.MISSING_PART, pm("Failure [INSTALL_FAILED_MISSING_SPLIT: Missing split for com.instagram.android]"));
        assertEquals(Kind.OTHER, pm("Failure [INSTALL_FAILED_SOMETHING_NEW]"));
        assertNull(InstallProblem.ofPm("java.lang.SecurityException: nope"));
        assertNull(InstallProblem.ofPm(null));
    }

    @Test public void onlyAnUnreplaceableAppOffersRemoval() {
        for (Kind k : Kind.values()) {
            assertEquals(k.name(), k == Kind.OTHER_KEY || k == Kind.NEWER_INSTALLED, k.next == Next.REMOVE_OLD);
        }
    }
}
