package ps.reso.instaeclipse.ui.seekbar;

import android.content.Context;
import android.graphics.Canvas;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

/**
 * A live preview of one seek bar design: it plays by itself (walks along, gets "grabbed" and
 * scrubbed once per loop) and you can drag it to see how the design reacts to touch. A double-tap
 * plays the design's like animation where you tapped.
 */
public final class SeekBarPreviewView extends View {

    private final SeekBarArt art;
    private final float dp;
    private float manual = -1f;
    private long manualUntil;
    private boolean down;
    private float downX, downY;
    private boolean moved;
    private boolean tinted;
    private final int style;
    private LikeBurst burst;
    private float burstX, burstY;
    private long lastTap;
    /** Stand-ins for the colours of a few reels, one after another. */
    private static final float[][] REELS = {{0.25f, 0.62f, 1f}, {1f, 0.48f, 0.30f}, {0.35f, 0.85f, 0.50f}};

    public SeekBarPreviewView(Context context, int style) {
        super(context);
        this.style = style;
        art = new SeekBarArt(style);
        dp = context.getResources().getDisplayMetrics().density;
    }

    /** Shows the design in reel colours instead of its own. */
    public void tinted(boolean on) {
        tinted = on;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        long now = SystemClock.uptimeMillis();
        float pad = 18f * dp;
        float prog;
        boolean touching;
        if (down || now < manualUntil) {
            prog = manual;
            touching = down;
        } else {
            float ph = (now % 9000L) / 9000f;
            // a short scrub in the middle of every loop shows how the design reacts to a finger
            if (ph < 0.33f) prog = ph / 0.33f * 0.3f;
            else if (ph < 0.55f) prog = 0.3f + (ph - 0.33f) / 0.22f * 0.45f;
            else prog = 0.75f + (ph - 0.55f) / 0.45f * 0.25f;
            touching = ph >= 0.33f && ph < 0.55f;
            prog = 0.08f + 0.92f * prog;
        }
        art.tint(tinted ? REELS[(int) (now / 3000L % REELS.length)] : null);
        art.draw(c, pad, getWidth() - pad, getHeight() * 0.70f, prog, touching, dp * 2f, now);
        if (burst != null && !burst.draw(c, burstX, burstY, Math.min(getHeight() * 0.45f, 64f * dp), now)) burst = null;
        postInvalidateOnAnimation();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_MOVE) {
            if (a == MotionEvent.ACTION_DOWN) {
                downX = e.getX();
                downY = e.getY();
                moved = false;
            } else if (!moved && Math.abs(e.getX() - downX) > 6f * dp && Math.abs(e.getX() - downX) > Math.abs(e.getY() - downY)) {
                moved = true;                                      // sideways is ours, up and down still scrolls the page
                getParent().requestDisallowInterceptTouchEvent(true);
            }
            float pad = 18f * dp, w = Math.max(1f, getWidth() - 2 * pad);
            manual = Math.max(0f, Math.min(1f, (e.getX() - pad) / w));
            down = true;
            return true;
        }
        if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
            down = false;
            manualUntil = SystemClock.uptimeMillis() + 1400;
            if (a == MotionEvent.ACTION_UP && !moved) {
                long now = SystemClock.uptimeMillis();
                if (now - lastTap < 320) {                         // a double-tap: show this design's like
                    burst = LikeBurst.of(style, now);
                    burstX = e.getX();
                    burstY = Math.max(getHeight() * 0.3f, Math.min(getHeight() * 0.6f, e.getY()));
                    manualUntil = 0;
                    lastTap = 0;
                } else {
                    lastTap = now;
                }
            }
            return a == MotionEvent.ACTION_UP && !moved ? performClickSafe() : true;
        }
        return true;
    }

    private boolean performClickSafe() {
        performClick();
        return true;
    }
}
