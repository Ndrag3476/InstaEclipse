package ps.reso.instaeclipse.ui.seekbar;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.RuntimeShader;
import android.graphics.Shader;

import androidx.annotation.RequiresApi;

/**
 * The double-tap like for a Characters design, played by the design's own character: the same
 * shader as its seek bar, framed on the character alone. It pops in, gathers, jumps with squash and
 * stretch, does its own move (the one it does when you hold the bar: the duck flaps and splashes,
 * the cat arches, the octopus squishes, the flag snaps in the wind) and throws a glossy 3D heart in
 * its own colour, a flag heart for the flags. About 850 ms, drawn on the GPU (Android 13 and up).
 */
@RequiresApi(33)
final class LikeGpu {

    static final long DURATION_MS = 850;

    // Per design (index = design): how much bar shows each side, where the bar fades out under the
    // feet (units above the track, NaN for never), where the heart comes from, its colour, and
    // whether it is glass. Heartbeat is a heart already: it beats instead of throwing one.
    private static final float N = Float.NaN;
    private static final float[] STUB = {0, 7, 6, 5, 6, 7, 6, 6, 6, 7, 6, 6, 6, 7, 6, 6, 6, 6, 7, 6, 0,
            5, 5, 5, 5, 5, 5, 5, 6, 8};
    private static final float[] CUT = {N, N, N, N, N, 1.3f, N, N, N, N, N, N, N, N, N, N, N, N, N, N, N,
            0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f, N, N};
    private static final float[] EX = {0, 9, 7, 3, 6, 3, 0, 3, 7, 3, 0, 0, 0, 4, 0, 1, 2, 4, 0, 0, 0,
            -7, -7, -7, -7, -7, -7, -7, 3, 3};
    private static final float[] EY = {0, 15, 13, 10, 8, 15, 7, 9, 5, 7, 5, 0, 5, 6, 10, 10, 7, 13, 6, 6, 0,
            13, 13, 13, 13, 13, 13, 13, 17, 16};
    private static final int[] HEART = {0, 0xFFFF5A3C, 0xFFFF7AA2, 0xFFFFC23C, 0xFFFF8A9A, 0xFFFF6B8A, 0xFFB9E6FF,
            0xFF2FE0B0, 0xFFFF7A2E, 0xFFFF7A3D, 0xFF3DDBB4, 0, 0xFF8FD3FF, 0xFFE0303E, 0xFFE53950, 0xFF6A3BA8,
            0xFFE8283C, 0xFFC8102E, 0xFFFF4FA3, 0xFF35E06A, 0, 0, 0, 0, 0, 0, 0, 0, 0xFFE0262E, 0xFFFF6B6B};
    private static final boolean[] GLASS = new boolean[30];
    /** Whether a design has a shown shadow of its own under the feet (water, a pill, a strip). */
    private static final boolean[] OWN_GROUND = new boolean[30];

    static {
        GLASS[6] = GLASS[10] = GLASS[12] = true;
        OWN_GROUND[1] = OWN_GROUND[29] = true;
    }

    private static final android.util.SparseArray<LikeGpu> CACHE = new android.util.SparseArray<>();

    private final int style;
    private final RuntimeShader bar, heart;
    private final Paint barPaint = new Paint(), heartPaint = new Paint(), mask = new Paint(), shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float phase = (float) (Math.random() * 20.0);

    private LikeGpu(int style) {
        this.style = style;
        bar = new RuntimeShader(SeekBarShaders.source(style));
        heart = new RuntimeShader(ExtraShaders.heart(style));
        barPaint.setShader(bar);
        heartPaint.setShader(heart);
        mask.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        int c = HEART[style];
        heart.setFloatUniform("uCol", ((c >> 16) & 255) / 255f, ((c >> 8) & 255) / 255f, (c & 255) / 255f, GLASS[style] ? 1f : 0f);
    }

    /** Whether this design's like can be played here. */
    static boolean has(int style) {
        return style > 0 && style <= SeekBarArt.COUNT && style != CustomCharacter.STYLE;
    }

    /** The player for a design, made once (building a shader costs a few milliseconds). */
    static synchronized LikeGpu of(int style) {
        LikeGpu g = CACHE.get(style);
        if (g == null) CACHE.put(style, g = new LikeGpu(style));
        return g;
    }

    private static float clamp(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    private static float span(float t, float a, float b) {
        return clamp((t - a) / (b - a));
    }

    private static float out(float x) {
        return 1f - (1f - x) * (1f - x) * (1f - x);
    }

    private static float back(float x, float k) {
        float y = x - 1f;
        return 1f + y * y * ((k + 1f) * y + k);
    }

    /** Draws the like at {@code t} (0..1) centred on (cx, cy) for a heart {@code size} px wide. */
    void draw(Canvas c, float t, float cx, float cy, float size) {
        float u = size / 36f * (style == 11 ? 1.25f : 1f);
        float gx = cx, gy = cy + size * 0.28f;
        float pop = 0.2f + 0.8f * back(span(t, 0f, 0.2f), 2.2f);
        float a = span(t, 0.24f, 0.58f), h = a > 0f && a < 1f ? 4f * a * (1f - a) * 5.5f : 0f;
        float sy = 1f;
        if (t > 0.10f && t < 0.24f) sy -= 0.16f * (float) Math.sin(Math.PI * (t - 0.10f) / 0.14f);   // gather
        if (a > 0f && a < 1f) sy += 0.10f * (1f - Math.abs(2f * a - 1f));                          // stretch in the air
        if (t > 0.58f) {                                                                           // land and settle
            float k = t - 0.58f;
            sy -= 0.17f * (float) Math.exp(-k * 14f) * (float) Math.cos(k * 38f);
        }
        float sx = 1f / (float) Math.sqrt(sy);
        float touch = span(t, 0.14f, 0.32f) * (1f - span(t, 0.62f, 0.86f));
        float alpha = 1f - span(t, 0.80f, 1f);
        float r = size * 0.75f;

        int outer = c.saveLayerAlpha(cx - r, cy - r, cx + r, cy + r, Math.round(255 * alpha));
        if (!OWN_GROUND[style]) {                                     // the shadow stays on the ground
            float sw = 1f / (1f + h * 0.12f);
            shadow.setShader(new RadialGradient(0f, 0f, 1f, new int[]{Math.round(0x55 * sw) << 24, 0},
                    null, Shader.TileMode.CLAMP));
            c.save();
            c.translate(gx, gy);
            c.scale(7f * u * sw, 1.6f * u * sw);
            c.drawCircle(0f, 0f, 1f, shadow);
            c.restore();
        }
        c.saveLayer(cx - r, cy - r, cx + r, cy + r, null);
        c.save();
        c.translate(gx, gy - h * u);
        c.scale(sx, sy);
        float stub = STUB[style] * u, walk = 10f + 6f * t;
        bar.setFloatUniform("uFrom", 0f);
        bar.setFloatUniform("uTint", 0f, 0f, 0f, 0f);
        bar.setFloatUniform("uO", 0f, 0f);
        bar.setFloatUniform("uLR", -stub, stub);
        bar.setFloatUniform("uU", u);
        bar.setFloatUniform("uT", phase + t * 0.9f);
        bar.setFloatUniform("uTouch", touch);
        bar.setFloatUniform("uSpd", 0.5f * span(t, 0.2f, 0.4f) * (1f - span(t, 0.5f, 0.7f)));
        bar.setFloatUniform("uYaw", 1f);
        bar.setFloatUniform("uLean", -0.08f * (float) Math.sin(t * 12f) * touch);
        bar.setFloatUniform("uWalk", walk);
        bar.setFloatUniform("uStep", walk);
        bar.setFloatUniform("uHold", t);
        bar.setFloatUniform("uPlay", 1f);
        bar.setFloatUniform("uPop", pop);
        bar.setFloatUniform("uBlink", 0f);
        c.drawRect(-r * 1.4f, -r * 1.7f, r * 1.4f, r * 0.6f, barPaint);
        float cut = CUT[style];
        if (!Float.isNaN(cut)) {                                      // the bar under the feet fades away
            mask.setShader(new LinearGradient(0f, -(cut + 0.6f) * u, 0f, -(cut - 0.5f) * u, 0xFF000000, 0, Shader.TileMode.CLAMP));
            c.drawRect(-r * 1.4f, -r * 1.7f, r * 1.4f, r * 0.6f, mask);
        }
        c.restore();
        mask.setShader(new LinearGradient(cx - size * 0.55f, 0f, cx + size * 0.55f, 0f,
                new int[]{0, 0xFF000000, 0xFF000000, 0}, new float[]{0f, 0.28f, 0.72f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(cx - r, cy - r, cx + r, cy + r, mask);
        c.restore();

        if (t > 0.30f && (HEART[style] != 0 || ExtraShaders.isFlag(style))) {
            float ht = span(t, 0.30f, 1f), hs = back(span(t, 0.30f, 0.48f), 3f);
            float hy = gy - (EY[style] * sy + h) * u - 10f * u * out(ht);
            float hx = gx + EX[style] * u + 1.2f * u * (float) Math.sin(ht * 5f);
            float wob = 0.12f * (float) Math.sin(ht * 20f) * (1f - ht);
            heart.setFloatUniform("uC", hx, hy);
            heart.setFloatUniform("uS", 9f * u / 1.2f * hs * (1f + 0.15f * ht));
            heart.setFloatUniform("uR", 0.18f * (float) Math.sin(ht * 7f) * (1f - ht));
            heart.setFloatUniform("uA", 1f);
            heart.setFloatUniform("uSq", 1f + wob, 1f - wob);
            float hr = 9f * u;
            c.drawRect(hx - hr, hy - hr, hx + hr, hy + hr, heartPaint);
        }
        c.restoreToCount(outer);
    }
}
