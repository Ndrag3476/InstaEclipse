package ps.reso.instaeclipse.ui.seekbar;

import android.content.Context;
import android.graphics.Canvas;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

/**
 * A live preview of one seek bar design: it plays by itself (walks along, gets "grabbed" and
 * scrubbed once per loop) and you can drag it to see how the design reacts to touch.
 */
public final class SeekBarPreviewView extends View {

    private final SeekBarArt art;
    private final float dp;
    private float manual = -1f;
    private long manualUntil;
    private boolean down;
    private float downX;
    private boolean moved;

    public SeekBarPreviewView(Context context, int style) {
        super(context);
        art = new SeekBarArt(style);
        dp = context.getResources().getDisplayMetrics().density;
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
        art.draw(c, pad, getWidth() - pad, getHeight() / 2f, prog, touching, dp * 1.5f, now);
        postInvalidateOnAnimation();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_MOVE) {
            if (a == MotionEvent.ACTION_DOWN) { getParent().requestDisallowInterceptTouchEvent(true); downX = e.getX(); moved = false; }
            else if (Math.abs(e.getX() - downX) > 10f * dp) moved = true;
            float pad = 18f * dp, w = Math.max(1f, getWidth() - 2 * pad);
            manual = Math.max(0f, Math.min(1f, (e.getX() - pad) / w));
            down = true;
            return true;
        }
        if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
            down = false;
            manualUntil = SystemClock.uptimeMillis() + 1400;
            return a == MotionEvent.ACTION_UP && !moved ? performClickSafe() : true;
        }
        return true;
    }

    private boolean performClickSafe() {
        performClick();
        return true;
    }
}
