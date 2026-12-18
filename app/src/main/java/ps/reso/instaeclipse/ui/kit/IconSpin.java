package ps.reso.instaeclipse.ui.kit;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.ImageView;

import androidx.annotation.NonNull;

/**
 * Spins only the glyph of an icon button whose image is a {@code <rotate>} drawable (level 0 and
 * 10000 are both upright). The view itself never rotates, so its press highlight stays still and
 * centred. {@link #stop()} lets the glyph finish its turn and ease to a stop upright instead of
 * freezing at an angle or snapping back.
 */
public final class IconSpin {

    private static final int FULL = 10000;

    private final ImageView view;
    private final long periodMs;
    private ValueAnimator spin;
    private ValueAnimator finish;

    public IconSpin(@NonNull ImageView view, long periodMs) {
        this.view = view;
        this.periodMs = Math.max(1, periodMs);
    }

    public boolean spinning() {
        return spin != null;
    }

    /** Starts (or keeps) the spin; resumes from the current angle if it was finishing its turn. */
    public void start() {
        if (spin != null) return;
        int from = level();
        if (finish != null) {
            ValueAnimator f = finish;
            finish = null;
            f.cancel();
        }
        ValueAnimator a = ValueAnimator.ofInt(from, from + FULL);
        a.setDuration(periodMs);
        a.setRepeatCount(ValueAnimator.INFINITE);
        a.setRepeatMode(ValueAnimator.RESTART);
        a.setInterpolator(new LinearInterpolator());
        a.addUpdateListener(an -> setLevel((Integer) an.getAnimatedValue() % FULL));
        spin = a;
        a.start();
    }

    /** Finishes the current turn, slowing down, and stops exactly upright. */
    public void stop() {
        if (spin == null) return;
        int from = level();
        ValueAnimator s = spin;
        spin = null;
        s.cancel();
        if (from == 0) return;
        int left = FULL - from;
        // A decelerate curve with factor f starts at 2f times its average speed: 1.5x longer than
        // the linear remainder at f = 0.75 starts at exactly the spin's own speed, so there is no jerk.
        ValueAnimator a = ValueAnimator.ofInt(from, FULL);
        a.setDuration(Math.max(1, Math.round(periodMs * 1.5 * left / FULL)));
        a.setInterpolator(new DecelerateInterpolator(0.75f));
        a.addUpdateListener(an -> setLevel((Integer) an.getAnimatedValue() % FULL));
        a.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (finish == animation) {
                    finish = null;
                    setLevel(0);
                }
            }
        });
        finish = a;
        a.start();
    }

    /** Stops at once and sets the glyph upright (view hidden, paused or going away). */
    public void reset() {
        ValueAnimator s = spin, f = finish;
        spin = null;
        finish = null;
        if (s != null) s.cancel();
        if (f != null) f.cancel();
        setLevel(0);
    }

    private int level() {
        return view.getDrawable() == null ? 0 : view.getDrawable().getLevel() % FULL;
    }

    private void setLevel(int level) {
        view.setImageLevel(level);
    }
}
