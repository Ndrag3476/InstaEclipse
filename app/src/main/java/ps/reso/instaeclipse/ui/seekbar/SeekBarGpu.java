package ps.reso.instaeclipse.ui.seekbar;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RuntimeShader;
import android.graphics.Typeface;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

/**
 * Runs one design from {@link SeekBarShaders} and gives it a body: springs for the grab, the lean and
 * the turn, a playhead that glides between Instagram's position updates, and a step count tied to
 * the distance really travelled, so feet never slide.
 */
@RequiresApi(33)
final class SeekBarGpu {

    /** How far a design reaches above and below the track, in units. */
    private static final float UP = 36f, DOWN = 17f;

    private final RuntimeShader shader;
    private final Paint paint = new Paint();
    private long lastMs;
    private float time, step, hold;
    private float x = -1f, velocity, speed, play;           // playhead 0..1, px/s, 0..1, 0..1
    private float target = -1f, rate, sinceChange, interval = 0.25f;
    private float nextBlink = 2.2f, blinkEnd;
    private boolean facingLeft;
    private final Spring grab = new Spring(420f, 0.58f, 0f);
    private final Spring lean = new Spring(190f, 0.34f, 0f);
    private final Spring yaw = new Spring(150f, 0.72f, 1f);
    private final Spring pop = new Spring(260f, 0.52f, 0f);

    private final int style;
    private float from = -1f;                               // where the finger came down, 0..1
    private final float[] tint = new float[4];              // eased towards what tint() was given
    private float[] tintTo;
    private Paint text;

    SeekBarGpu(int style) {
        this.style = style;
        shader = new RuntimeShader(SeekBarShaders.source(style));
        paint.setShader(shader);
    }

    /** The colour for the played part, or null for the design's own. */
    void tint(@Nullable float[] rgb) {
        tintTo = rgb;
    }

    void draw(Canvas c, float left, float right, float cy, float prog, boolean held, float u, long nowMs) {
        float dt = lastMs == 0 ? 0.008f : Math.min(0.05f, Math.max(0f, (nowMs - lastMs) / 1000f));
        lastMs = nowMs;
        boolean still = !ValueAnimator.areAnimatorsEnabled();  // the phone asks for no animations
        float l = left + 8f * u, r = right - 12f * u, w = Math.max(1f, r - l);
        prog = Math.max(0f, Math.min(1f, prog));

        float before = x;
        boolean jumped = follow(prog, held, dt);
        float v = jumped || before < 0f || dt <= 0f ? 0f : (x - before) * w / u / dt;      // units per second
        velocity += (v - velocity) * ease(dt, 22f);
        float a = Math.abs(velocity), scrub = held || a > 90f ? Math.min(1f, Math.max(0f, a - 40f) / 320f) : 0f;
        speed += (scrub - speed) * ease(dt, scrub > speed ? 16f : 6f);
        play += ((a > 0.4f ? 1f : 0f) - play) * ease(dt, 7f);
        if (!jumped) step += Math.min(Math.abs(v), 48f) * dt;
        if (!still) time += dt;
        if (time > 900f) time = 0f;
        if (held && !still) hold += dt;

        if (velocity < -45f) facingLeft = true;
        else if (velocity > 20f || !held && velocity > -10f) facingLeft = false;
        yaw.to(facingLeft ? -1f : 1f, dt);
        grab.to(held ? 1f : 0f, dt);
        lean.to(still ? 0f : Math.max(-0.34f, Math.min(0.34f, velocity / 900f)), dt);
        if (jumped) pop.value = 0.15f;
        pop.to(1f, dt);
        if (time > nextBlink) {
            blinkEnd = time + 0.12f;
            nextBlink = time + (Math.random() < 0.2 ? 0.3f : 2.4f + 2.8f * (float) Math.random());
        } else if (nextBlink - time > 6f) nextBlink = time + 2f;

        if (from < 0f || !held && grab.value < 0.02f) from = x;
        else if (!held) from += (x - from) * ease(dt, 13f);
        for (int i = 0; i < 3; i++) {
            if (tintTo != null) tint[i] = tint[3] < 0.02f ? tintTo[i] : tint[i] + (tintTo[i] - tint[i]) * ease(dt, 3f);
        }
        tint[3] += ((tintTo != null ? 1f : 0f) - tint[3]) * ease(dt, 4f);

        float px = l + w * x;
        shader.setFloatUniform("uFrom", (from - x) * w / u);
        shader.setFloatUniform("uTint", tint[0], tint[1], tint[2], tint[3]);
        shader.setFloatUniform("uO", px, cy);
        shader.setFloatUniform("uLR", l, r);
        shader.setFloatUniform("uU", u);
        shader.setFloatUniform("uT", time);
        shader.setFloatUniform("uTouch", Math.max(0f, grab.value));
        shader.setFloatUniform("uSpd", speed);
        shader.setFloatUniform("uYaw", yaw.value);
        shader.setFloatUniform("uLean", lean.value);
        shader.setFloatUniform("uWalk", (px - l) / u);
        shader.setFloatUniform("uStep", step);
        shader.setFloatUniform("uHold", hold);
        shader.setFloatUniform("uPlay", still ? 0f : play);
        shader.setFloatUniform("uPop", Math.max(0.05f, pop.value));
        shader.setFloatUniform("uBlink", time < blinkEnd ? 1f : 0f);
        c.drawRect(left - 14f * u, cy - UP * u, right + 14f * u, cy + DOWN * u, paint);
        if (style == SeekBarArt.STRETCH) {
            float t = Math.max(0f, Math.min(1f, grab.value)), s = Math.max(0.05f, pop.value), away = Math.abs(from - x) * w / u;
            float rest = t < 0.1f ? 1f : Math.max(0f, Math.min(1f, (away - 12f) / 5f));
            float tilt = -0.10f - lean.value * 1.1f + 0.03f * (float) Math.sin(time * 1.6f);
            number(c, l + w * from, cy, from, 6.8f * u * s, -0.10f, 0xFF17181C, rest);
            number(c, px, cy, x, 6.8f * u * s * (1f + 0.22f * t), tilt, 0xFFFFFFFF, Math.max(0f, t * 4f - 1f));
        } else if (style == SeekBarArt.CHARGE) {
            float s = Math.max(0.05f, pop.value) * (1f + 0.16f * Math.max(0f, grab.value));
            number(c, px + 3.0f * u * s, cy, x, 7.2f * u * s, 0f, 0xFFFFFFFF, 1f);
        }
    }

    /** The percentage, centred on a point and tilted like the label under it (radians, up is positive). */
    private void number(Canvas c, float cx, float cy, float at, float size, float tilt, int color, float alpha) {
        if (alpha <= 0f) return;
        if (text == null) {
            text = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
            text.setTypeface(Typeface.create(Typeface.SANS_SERIF, 700, false));
            text.setFontFeatureSettings("tnum");
            text.setTextAlign(Paint.Align.CENTER);
        }
        text.setTextSize(size);
        text.setColor(color);
        text.setAlpha(Math.round(255 * Math.min(1f, alpha)));
        int n = Math.round(at * 100f);
        c.save();
        c.rotate((float) Math.toDegrees(-tilt), cx, cy);
        c.drawText(style == SeekBarArt.CHARGE ? Integer.toString(n) : n + "%", cx, cy + size * 0.355f, text);
        c.restore();
    }

    /**
     * Moves the playhead. Under a finger it chases it; while playing, Instagram reports the position
     * a few times a second, so it travels at the measured rate instead of hopping between reports.
     * Returns true when the reel started over.
     */
    private boolean follow(float prog, boolean held, float dt) {
        sinceChange += dt;
        if (x < 0f) {
            x = target = prog;
            return true;
        }
        boolean loop = !held && prog < 0.12f && x - prog > 0.3f;
        if (loop) {
            x = target = prog;
            sinceChange = 0f;
            return true;
        }
        if (prog != target) {
            float moved = prog - target;
            if (!held && moved > 0f && moved < 0.12f && sinceChange < 1.2f) {
                interval += (sinceChange - interval) * 0.3f;
                float now = moved / Math.max(sinceChange, 0.004f);
                rate = rate <= 0f ? now : rate + (now - rate) * 0.25f;
            } else rate = 0f;
            target = prog;
            sinceChange = 0f;
        } else if (sinceChange > interval * 2.5f + 0.12f) rate = 0f;   // paused
        if (held) {
            rate = 0f;
            x += (prog - x) * ease(dt, 38f);
        } else {
            x += rate * dt;
            x += (target + rate * sinceChange - x) * ease(dt, rate > 0f ? 5f : 14f);
        }
        x = Math.max(0f, Math.min(1f, x));
        return false;
    }

    private static float ease(float dt, float k) {
        return 1f - (float) Math.exp(-dt * k);
    }

    /** A damped spring; small fixed steps keep it the same at 60 and 120 Hz. */
    private static final class Spring {
        final float stiffness, damping;
        float value, velocity;

        Spring(float stiffness, float ratio, float start) {
            this.stiffness = stiffness;
            this.damping = 2f * ratio * (float) Math.sqrt(stiffness);
            this.value = start;
        }

        void to(float target, float dt) {
            for (float left = dt; left > 0f; left -= 0.004f) {
                float h = Math.min(0.004f, left);
                velocity += ((target - value) * stiffness - velocity * damping) * h;
                value += velocity * h;
            }
        }
    }
}
