package ps.reso.instaeclipse.mods.extras;

import android.graphics.Canvas;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.AbsSeekBar;
import android.widget.SeekBar;

import java.lang.reflect.Method;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.ui.seekbar.SeekBarArt;
import ps.reso.instaeclipse.utils.core.JitGuard;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Animated Reels seek bar designs: Instagram's own reel scrubber (VideoScrubberSeekBar, a plain
 * SeekBar) keeps doing all the work - touch, seeking, labels, show and hide - and only its
 * drawing is replaced by the chosen design from {@link SeekBarArt}. Off (style 0) it does
 * nothing at all.
 */
public final class ReelSeekBarHook {

    private static final String TAG = "(InstaEclipse | ReelSeekBar): ";
    private static final String BAR_CLASS = "com.instagram.ui.mediaactions.VideoScrubberSeekBar";
    private static final int ART_TAG = 0x7e1e0452;
    private static volatile boolean loggedFailure, loggedDraw;

    public void install(ClassLoader cl) {
        try {
            final Class<?> bar = cl.loadClass(BAR_CLASS);
            Method onDraw = AbsSeekBar.class.getDeclaredMethod("onDraw", Canvas.class);
            XposedBridge.hookMethod(onDraw, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    int style = FeatureFlags.reelSeekBarStyle;
                    if (style <= 0 || param.thisObject == null || param.thisObject.getClass() != bar) return;
                    JitGuard.tick(param.method);
                    try {
                        if (draw((SeekBar) param.thisObject, (Canvas) param.args[0], style)) param.setResult(null);
                    } catch (Throwable t) {
                        if (!loggedFailure) {
                            loggedFailure = true;
                            ModuleLog.line(TAG + "draw failed, using Instagram's bar: " + t);
                        }
                    }
                }
            });
            FeatureStatusTracker.setHooked("ReelSeekBar");
            FeatureStatusTracker.setHooked("reelSeekBarTint");
            ModuleLog.line(TAG + "✅ " + BAR_CLASS);
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ " + t);
            FeatureStatusTracker.setMissing("ReelSeekBar", "the Reels seek bar was not found in this Instagram version");
            FeatureStatusTracker.setMissing("reelSeekBarTint", "the Reels seek bar was not found in this Instagram version");
        }
    }

    private static boolean draw(SeekBar sb, Canvas c, int style) {
        if (!SeekBarArt.available(style) || sb.getWidth() <= 0 || sb.getMax() <= 0) return false;
        SeekBarArt art = sb.getTag(ART_TAG) instanceof SeekBarArt a && a.style() == style ? a : null;
        if (art == null) {
            art = new SeekBarArt(style);
            sb.setTag(ART_TAG, art);
            // The characters are taller than the bar: let them draw outside their parents.
            ViewParent p = sb.getParent();
            for (int i = 0; i < 6 && p instanceof ViewGroup g; i++, p = g.getParent()) {
                g.setClipChildren(false);
                g.setClipToPadding(false);
            }
        }
        if (!loggedDraw) {
            loggedDraw = true;
            int[] at = new int[2];
            sb.getLocationInWindow(at);
            ModuleLog.line(TAG + "first draw: style " + style + ", bar " + sb.getWidth() + "x" + sb.getHeight() + " at " + at[0] + "," + at[1]
                    + ", progress " + sb.getProgress() + "/" + sb.getMax() + ", alpha " + sb.getAlpha());
        }
        float dp = sb.getResources().getDisplayMetrics().density;
        float prog = sb.getProgress() / (float) sb.getMax();
        float left = sb.getPaddingLeft() + 4f * dp, right = sb.getWidth() - sb.getPaddingRight() - 4f * dp;
        // The tab bar starts right under this bar and covers whatever hangs lower, so the track moves up instead.
        // Tall characters would stand on the caption above the bar, so they are drawn smaller.
        float u = dp * 1.4f * (art.below() >= 8f ? 0.62f : 0.8f);
        float cy = Math.min(sb.getHeight() / 2f, sb.getHeight() - art.below() * u);
        art.tint(FeatureFlags.reelSeekBarTint ? ReelColor.of(sb) : null);
        if (!art.draw(c, left, right, cy, prog, sb.isPressed(), u, SystemClock.uptimeMillis())) return false;
        // Every frame under a finger; about 60 a second while the reel just plays, to go easy on the battery.
        if (sb.isShown()) {
            if (sb.isPressed()) sb.postInvalidateOnAnimation();
            else sb.postInvalidateDelayed(10);
        }
        return true;
    }
}
