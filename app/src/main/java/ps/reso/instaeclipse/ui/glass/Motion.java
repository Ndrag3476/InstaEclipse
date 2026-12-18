package ps.reso.instaeclipse.ui.glass;

import android.animation.ValueAnimator;
import android.content.Context;
import android.os.Build;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.view.animation.PathInterpolator;

import androidx.annotation.RequiresApi;

/** Motion / haptics / accessibility helpers shared by the glass components.
 *
 *  <p>B8 8.0 note: res/values/integers.xml and res/interpolator/ie_motion_*.xml
 *  mirror the durations/curves below, but these static fields stay the API:
 *  every field is context-free and IG-side DialogUtils consumes them directly
 *  inside Instagram, where companion resources are not reliably loadable
 *  (plan 8.3). Reading resources here would need a Context-bearing init path
 *  that does not exist yet; until it does, keep the res mirrors in sync. */
public final class Motion {
    private Motion() { }

    /** FastOutSlowIn easing (LastWave launch morph/flight curve). */
    public static final PathInterpolator FAST_OUT_SLOW_IN = new PathInterpolator(0.4f, 0f, 0.2f, 1f);

    /** M3 Expressive emphasized easing: cubic-bezier(0.2, 0, 0, 1). */
    public static final PathInterpolator EMPHASIZED = new PathInterpolator(0.2f, 0f, 0f, 1f);

    /** Friend design's --spring-soft: cubic-bezier(0.22, 1, 0.36, 1). */
    public static final PathInterpolator SPRING_SOFT = new PathInterpolator(0.22f, 1f, 0.36f, 1f);

    /** Friend design's --spring: cubic-bezier(0.32, 0.72, 0, 1) (detail push/pop). */
    public static final PathInterpolator SPRING = new PathInterpolator(0.32f, 0.72f, 0f, 1f);

    /** HyperSpring's restrained curves, shared by companion-only entrance and chrome motion. */
    public static final PathInterpolator POWER3_OUT =
            new PathInterpolator(0.215f, 0.61f, 0.355f, 1f);
    public static final PathInterpolator POWER4_OUT =
            new PathInterpolator(0.165f, 0.84f, 0.44f, 1f);
    public static final PathInterpolator BACK_OUT =
            new PathInterpolator(0.34f, 1.56f, 0.64f, 1f);

    /** In-Instagram main sheet enter duration (ms). Res migration is a later batch; named here for now. */
    public static final long SHEET_ENTER_MS = 450;

    /** In-Instagram sheet exit duration (ms). */
    public static final long SHEET_EXIT_MS = 260;

    /** One step between pages of the in-Instagram sheet, or of the app's feature list (ms). */
    public static final long SECTION_ENTER_MS = 380;

    /** Pill-switch knob travel duration (ms). */
    public static final long KNOB_MS = 420;

    /** Scales a duration by the Appearance animation-speed setting (50–150%). */
    public static long scaledDuration(long ms) {
        return Math.max(1L, Math.round(ms / Appearance.motionSpeed()));
    }

    /** System animator duration scale (API 33+); 1 when the platform does not expose it. */
    public static float durationScale() {
        return Build.VERSION.SDK_INT >= 33 ? durationScale33() : 1f;
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private static float durationScale33() {
        return ValueAnimator.getDurationScale();
    }

    /** True when the user turned animations off (Settings › Accessibility › Remove animations). */
    public static boolean reduceMotion() {
        return !ValueAnimator.areAnimatorsEnabled();
    }

    /** TalkBack / Switch Access: never auto-hide chrome, never rely on gestures to reveal it. */
    public static boolean touchExploration(Context ctx) {
        AccessibilityManager am = (AccessibilityManager) ctx.getSystemService(Context.ACCESSIBILITY_SERVICE);
        return am != null && am.isEnabled() && am.isTouchExplorationEnabled();
    }

    /** Light "selection changed" tick, the Android equivalent of UISelectionFeedbackGenerator. */
    public static void selectionTick(View v) {
        int c = Build.VERSION.SDK_INT >= 34 ? HapticFeedbackConstants.SEGMENT_TICK
                : HapticFeedbackConstants.CLOCK_TICK;
        v.performHapticFeedback(c);
    }

    public static float dp(Context ctx, float v) {
        return v * ctx.getResources().getDisplayMetrics().density;
    }

    /** Normalised damped spring for short, non-interactive settling motion. */
    public static float spring(float t, float response, float damping) {
        if (t <= 0f) return 0f;
        double z = Math.max(0.05, Math.min(0.999, damping));
        double w0 = 2 * Math.PI / Math.max(0.05, response);
        double wd = w0 * Math.sqrt(1 - z * z);
        double zw = z * w0;
        return (float) (1 - Math.exp(-zw * t)
                * (Math.cos(wd * t) + zw / wd * Math.sin(wd * t)));
    }
}
