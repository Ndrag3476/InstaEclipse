package ps.reso.instaeclipse.mods.extras;

import android.app.Activity;
import android.graphics.Canvas;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.AbsSeekBar;
import android.widget.SeekBar;

import java.lang.ref.WeakReference;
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
    private static volatile boolean loggedFailure, loggedDraw, loggedFeedDraw, loggedGrab;

    /** Where a bar's design was last drawn, so a finger on the characters above the bar seeks too. */
    private static final class Drawn {
        WeakReference<SeekBar> bar;
        float cy, top;   // track centre and top of the design, in the bar's own pixels
        long at;
    }

    private static final Drawn[] DRAWN = {new Drawn(), new Drawn(), new Drawn(), new Drawn()};
    private static SeekBar grabbed;      // the bar this gesture goes to, while a finger is on a design
    private static float grabbedX, grabbedCy;

    public void install(ClassLoader cl) {
        try {
            final Class<?> bar = cl.loadClass(BAR_CLASS);
            Method onDraw = AbsSeekBar.class.getDeclaredMethod("onDraw", Canvas.class);
            XposedBridge.hookMethod(onDraw, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    int style = FeatureFlags.seekBarDesign(FeatureFlags.seekBarReels);
                    if (style <= 0 || param.thisObject == null || param.thisObject.getClass() != bar) return;
                    JitGuard.tick(param.method);
                    try {
                        if (draw((SeekBar) param.thisObject, (Canvas) param.args[0], style, false)) param.setResult(null);
                    } catch (Throwable t) {
                        if (!loggedFailure) {
                            loggedFailure = true;
                            ModuleLog.line(TAG + "draw failed, using Instagram's bar: " + t);
                        }
                    }
                }
            });
            XposedBridge.hookMethod(Activity.class.getDeclaredMethod("dispatchTouchEvent", MotionEvent.class), new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (FeatureFlags.seekBarDesign(FeatureFlags.seekBarReels) <= 0 && grabbed == null) return;
                    JitGuard.tick(param.method);
                    if (param.args[0] instanceof MotionEvent ev && routeTouch(ev)) param.setResult(true);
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

    /** The feed video seek bar's design, -1 when it keeps the plain bar. */
    public static int feedStyle() {
        int style = FeatureFlags.seekBarDesign(FeatureFlags.seekBarFeed);
        return style > 0 && SeekBarArt.available(style) ? style : -1;
    }

    /**
     * Draws the chosen design on our own feed video seek bar. The bar is made tall enough for the
     * characters, so they need no unclipping and a finger on them already lands on the bar.
     */
    public static boolean drawFeed(SeekBar sb, Canvas c) {
        int style = feedStyle();
        if (style <= 0) return false;
        try {
            return draw(sb, c, style, true);
        } catch (Throwable t) {
            if (!loggedFailure) {
                loggedFailure = true;
                ModuleLog.line(TAG + "feed draw failed, using the plain bar: " + t);
            }
            return false;
        }
    }

    private static boolean draw(SeekBar sb, Canvas c, int style, boolean feed) {
        if (!SeekBarArt.available(style) || sb.getWidth() <= 0 || sb.getMax() <= 0) return false;
        SeekBarArt art = sb.getTag(ART_TAG) instanceof SeekBarArt a && a.style() == style ? a : null;
        if (art == null) {
            art = new SeekBarArt(style);
            sb.setTag(ART_TAG, art);
            if (!feed) {
                // The characters are taller than the bar: let them draw outside their parents.
                ViewParent p = sb.getParent();
                for (int i = 0; i < 6 && p instanceof ViewGroup g; i++, p = g.getParent()) {
                    g.setClipChildren(false);
                    g.setClipToPadding(false);
                }
            }
        }
        if (feed ? !loggedFeedDraw : !loggedDraw) {
            if (feed) loggedFeedDraw = true;
            else loggedDraw = true;
            int[] at = new int[2];
            sb.getLocationInWindow(at);
            ModuleLog.line(TAG + "first draw" + (feed ? " (feed)" : "") + ": style " + style + ", bar " + sb.getWidth() + "x" + sb.getHeight() + " at " + at[0] + "," + at[1]
                    + ", progress " + sb.getProgress() + "/" + sb.getMax() + ", alpha " + sb.getAlpha());
        }
        float dp = sb.getResources().getDisplayMetrics().density;
        float prog = sb.getProgress() / (float) sb.getMax();
        float left = sb.getPaddingLeft() + 4f * dp, right = sb.getWidth() - sb.getPaddingRight() - 4f * dp;
        // The tab bar starts right under this bar and covers whatever hangs lower, so the track moves up instead.
        // Tall characters would stand on the caption above the bar, so they are drawn smaller.
        float u = dp * 1.4f * (art.below() >= 8f ? 0.5f : 0.6f);
        // On the feed the track stays where the plain bar's was, at the bottom of the taller bar.
        float cy = Math.min(feed ? sb.getHeight() - 14f * dp : sb.getHeight() / 2f, sb.getHeight() - art.below() * u);
        art.tint(FeatureFlags.reelSeekBarTint ? ReelColor.of(sb) : null);
        long now = SystemClock.uptimeMillis();
        if (!art.draw(c, left, right, cy, prog, sb.isPressed(), u, now)) return false;
        if (!feed) remember(sb, cy, cy - 30f * u, now);
        // Every frame under a finger; about 60 a second while the reel just plays, to go easy on the battery.
        if (sb.isShown()) {
            if (sb.isPressed()) sb.postInvalidateOnAnimation();
            else sb.postInvalidateDelayed(10);
        }
        return true;
    }

    private static void remember(SeekBar sb, float cy, float top, long now) {
        Drawn slot = null;
        for (Drawn d : DRAWN) {
            if (d.bar != null && d.bar.get() == sb) { slot = d; break; }
            if (slot == null || d.at < slot.at) slot = d;
        }
        if (slot.bar == null || slot.bar.get() != sb) slot.bar = new WeakReference<>(sb);
        slot.cy = cy;
        slot.top = top;
        slot.at = now;
    }

    /**
     * The designs are taller than Instagram's bar, so a finger on a character used to land on the
     * reel instead. A touch that starts on a design (above the bar, within its track) is handed
     * to the bar for the whole gesture, as if it came down on the bar itself.
     */
    private static boolean routeTouch(MotionEvent ev) {
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            grabbed = null;
            SeekBar hit = findBar(ev.getRawX(), ev.getRawY());
            if (hit == null) return false;
            grabbed = hit;
            if (!loggedGrab) {
                loggedGrab = true;
                ModuleLog.line(TAG + "finger on the design above the bar: seeking with it");
            }
        }
        SeekBar sb = grabbed;
        if (sb == null) return false;
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) grabbed = null;
        if (!sb.isAttachedToWindow()) {
            grabbed = null;
            return true;
        }
        if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_POINTER_UP) return true;
        MotionEvent e = MotionEvent.obtain(ev.getDownTime(), ev.getEventTime(), action, ev.getRawX() - grabbedX, grabbedCy, ev.getMetaState());
        try {
            sb.dispatchTouchEvent(e);
        } finally {
            e.recycle();
        }
        return true;
    }

    private static SeekBar findBar(float x, float y) {
        long now = SystemClock.uptimeMillis();
        int[] at = new int[2];
        for (Drawn d : DRAWN) {
            SeekBar sb = d.bar == null ? null : d.bar.get();
            // Only a bar that is on screen and drawing a design right now (it redraws every frame while shown).
            if (sb == null || now - d.at > 400 || !sb.isShown() || sb.getAlpha() < 0.5f || !sb.isEnabled()) continue;
            sb.getLocationOnScreen(at);
            float dp = sb.getResources().getDisplayMetrics().density;
            float left = at[0] + sb.getPaddingLeft(), right = at[0] + sb.getWidth() - sb.getPaddingRight();
            // Above the bar only: on the bar Instagram already takes the touch, and under it is the tab bar.
            if (x < left - 4f * dp || x > right + 4f * dp || y >= at[1] || y < at[1] + Math.min(d.top, -4f * dp)) continue;
            grabbedX = at[0];
            grabbedCy = sb.getHeight() / 2f;
            return sb;
        }
        return null;
    }
}
