package ps.reso.instaeclipse.ui.analyzer;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.analyzer.AnalyzerSettings;

/**
 * "Protect Analyzer": the phone's own lock screen check (fingerprint, face, PIN, pattern or
 * password, whatever the phone uses) before the Analyzer shows anything. Through KeyguardManager,
 * so no extra permission. Unlocked stays unlocked while you move between the Analyzer's screens.
 */
final class AnalyzerLock {

    /** Left for longer than this, the Analyzer asks again. */
    private static final long GRACE_MS = 30_000;
    private static long lastSeen;
    private static boolean unlocked;

    private AnalyzerLock() {}

    static boolean available(Context ctx) {
        KeyguardManager km = ctx.getSystemService(KeyguardManager.class);
        return km != null && km.isDeviceSecure();
    }

    /** Whether the screen must ask before it shows anything. */
    static boolean needed(Context ctx) {
        if (!AnalyzerSettings.on(ctx, AnalyzerSettings.PROTECT) || !available(ctx)) return false;
        if (unlocked && SystemClock.elapsedRealtime() - lastSeen < GRACE_MS) return false;
        unlocked = false;
        return true;
    }

    /** The check's screen, or null when the phone has no lock. */
    static Intent ask(Activity a) {
        KeyguardManager km = a.getSystemService(KeyguardManager.class);
        if (km == null) return null;
        //noinspection deprecation: the BiometricPrompt way needs USE_BIOMETRIC; this one needs nothing
        return km.createConfirmDeviceCredentialIntent(a.getString(R.string.an_title), a.getString(R.string.an_locked));
    }

    static void unlocked() {
        unlocked = true;
        lastSeen = SystemClock.elapsedRealtime();
    }

    /** An Analyzer screen is on screen or was just left. */
    static void seen() {
        if (unlocked) lastSeen = SystemClock.elapsedRealtime();
    }
}
