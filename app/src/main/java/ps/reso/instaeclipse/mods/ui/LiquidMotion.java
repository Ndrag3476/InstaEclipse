package ps.reso.instaeclipse.mods.ui;

import android.graphics.RectF;
import android.os.SystemClock;

/**
 * The movement that makes liquid glass feel liquid: the bubble behind the selected tab slides to
 * a new tab on a spring, stretches along the way like a drop and settles with a small wobble, and
 * swells while a tab is pressed. One per bar. Main thread only.
 *
 * {@link #step} is called from the bar's draw: it moves the bubble one frame towards the target
 * and returns true while it is still moving, so the caller asks for the next frame. Nothing runs
 * once it has settled.
 */
public final class LiquidMotion {
    // Slightly under-damped: one soft overshoot, the "liquid" settle.
    private static final float STIFF = 520f;
    private static final float DAMP = 2f * (float) Math.sqrt(STIFF) * 0.62f;
    private static final float PRESS_STIFF = 900f;
    private static final float PRESS_DAMP = 2f * (float) Math.sqrt(PRESS_STIFF) * 0.7f;

    private float x = Float.NaN, w, y, h; // centre x, width, centre y, height now
    private float vx, vw;                  // their speeds, px per second
    private float press, vPress;            // 0 = resting, 1 = pressed
    private long last;

    /** Where the bubble is drawn this frame. */
    public final RectF out = new RectF();

    /** Jump straight to the target (first frame, or after a long pause). */
    public void snap(RectF target) {
        x = target.centerX();
        w = target.width();
        y = target.centerY();
        h = target.height();
        vx = vw = 0f;
        last = SystemClock.uptimeMillis();
        shape();
    }

    /**
     * One frame towards {@code target}, pressed or not. Returns true while still moving.
     * {@code density} scales the stretch so it looks the same on every screen.
     */
    public boolean step(RectF target, boolean pressed, float density) {
        long now = SystemClock.uptimeMillis();
        if (Float.isNaN(x) || now - last > 1000) {
            // First frame, or nothing drew for a while: no sliding in from a stale place.
            snap(target);
            press = pressed ? 1f : 0f;
            vPress = 0f;
            shape();
            return false;
        }
        float dt = Math.min(0.032f, Math.max(0.001f, (now - last) / 1000f));
        last = now;
        y = target.centerY();
        h = target.height();

        float ax = STIFF * (target.centerX() - x) - DAMP * vx;
        vx += ax * dt;
        x += vx * dt;
        float aw = STIFF * (target.width() - w) - DAMP * vw;
        vw += aw * dt;
        w += vw * dt;
        float goal = pressed ? 1f : 0f;
        float ap = PRESS_STIFF * (goal - press) - PRESS_DAMP * vPress;
        vPress += ap * dt;
        press += vPress * dt;

        boolean moving = Math.abs(target.centerX() - x) > 0.5f || Math.abs(vx) > 5f
                || Math.abs(target.width() - w) > 0.5f || Math.abs(vw) > 5f
                || Math.abs(goal - press) > 0.01f || Math.abs(vPress) > 0.05f;
        if (!moving) {
            x = target.centerX();
            w = target.width();
            vx = vw = 0f;
            press = goal;
            vPress = 0f;
        }
        this.density = density;
        shape();
        return moving;
    }

    private float density = 1f;

    /** Width stretched by the speed, height a little squashed, both grown while pressed. */
    private void shape() {
        float speed = Math.abs(vx) / Math.max(1f, density); // dp per second
        float stretch = Math.min(speed * 0.02f * density, w * 0.45f);
        float squash = Math.min(speed / 9000f, 0.14f);
        float grow = 1f + 0.10f * Math.max(0f, Math.min(1.2f, press));
        float ww = (w + stretch) * grow;
        float hh = h * (1f - squash) * grow;
        out.set(x - ww / 2f, y - hh / 2f, x + ww / 2f, y + hh / 2f);
    }

    /** 0..1: how pressed the bubble is now, for a brighter drop while touched. */
    public float pressAmount() {
        return Math.max(0f, Math.min(1f, press));
    }
}
