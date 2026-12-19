package ps.reso.instaeclipse.ui.mediacenter;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;

import ps.reso.instaeclipse.R;

/**
 * The locked folder's door: the phone's own lock screen check (fingerprint, face, PIN, pattern or
 * password) through KeyguardManager, so no extra permission. Once opened it stays open while you
 * move between the Media Center and its viewer, and closes 30 seconds after you leave.
 */
final class MediaLock {

    private static final long GRACE_MS = 30_000;
    private static long lastSeen;
    private static boolean open;
    /** A locked screen is in front right now: the folder stays open however long it is looked at. */
    private static boolean showing;

    private MediaLock() {}

    /** Whether the phone has a screen lock (the locked folder needs one). */
    static boolean available(Context ctx) {
        KeyguardManager km = ctx.getSystemService(KeyguardManager.class);
        return km != null && km.isDeviceSecure();
    }

    static boolean isOpen() {
        if (open && showing) return true;
        if (open && SystemClock.elapsedRealtime() - lastSeen < GRACE_MS) return true;
        open = false;
        return false;
    }

    /** The check's screen, or null when the phone has no lock. */
    static Intent ask(Activity a) {
        KeyguardManager km = a.getSystemService(KeyguardManager.class);
        if (km == null || !km.isDeviceSecure()) return null;
        //noinspection deprecation: the BiometricPrompt way needs USE_BIOMETRIC; this one needs nothing
        return km.createConfirmDeviceCredentialIntent(a.getString(R.string.mc_locked), a.getString(R.string.mc_locked_ask));
    }

    static void opened() {
        open = true;
        lastSeen = SystemClock.elapsedRealtime();
    }

    /** A locked screen came to the front ({@code true}) or left it. */
    static void showing(boolean on) {
        showing = on;
        if (open) lastSeen = SystemClock.elapsedRealtime();
    }

    static void close() {
        open = false;
    }
}
