package ps.reso.instaeclipse.ui.seekbar;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

/**
 * Our own double-tap like animations for the Characters designs (no files, no network). On Android
 * 13 and up each design's own 3D character plays it ({@link LikeGpu}); older phones get a burst drawn
 * on the canvas: an ink splash, a paper heart that unfolds, a katana slash through the heart, the
 * duck, the cat, or a spark burst, in the design's colour. One instance plays one like;
 * {@link #draw} returns false once it is over.
 */
public final class LikeBurst {

    public static final long DURATION_MS = 850;
    private static final int INK = 0, PAPER = 1, KATANA = 2, DUCK = 3, CAT = 4, SPARK = 5, PICTURE = 6;
    /** Burst per design (index = design, 0 = Instagram's own). */
    private static final int[] KIND = {-1, DUCK, CAT, KATANA, PAPER, PAPER, PAPER, SPARK, SPARK, INK, INK,
            PAPER, SPARK, INK, INK, INK, KATANA, KATANA, PAPER, SPARK, PICTURE};
    /** Main colour per design. */
    private static final int[] COLOR = {0, 0xFFFFC93C, 0xFFF4A259, 0xFFFF3B5C, 0xFFFF7AA2, 0xFFFF6B9A, 0xFFB9E6FF,
            0xFF7C4DFF, 0xFFFF8A3D, 0xFF2EA8FF, 0xFF3DDBB4, 0xFFFF3040, 0xFF8FD3FF, 0xFFE0245E, 0xFFF2F2F7,
            0xFF3A3352, 0xFFFF3040, 0xFFFF5C8A, 0xFFFF4FA3, 0xFFFFD60A, 0xFFFF3040};

    private final int kind, color, style;
    private final long start;
    private boolean gpu;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path heart = new Path();
    private final RectF rf = new RectF();

    private LikeBurst(int style, long start) {
        this.style = style;
        this.kind = style < KIND.length ? KIND[style] : SPARK;
        this.color = style < COLOR.length ? COLOR[style] : 0xFFFF3040;
        this.start = start;
        this.gpu = android.os.Build.VERSION.SDK_INT >= 33 && LikeGpu.has(style);
    }

    /** A burst for design {@code style} starting now, or null when the design has none. */
    public static LikeBurst of(int style, long nowMs) {
        if (style <= 0 || style > SeekBarArt.COUNT || style >= KIND.length && android.os.Build.VERSION.SDK_INT < 33) return null;
        return new LikeBurst(style, nowMs);
    }

    /** Draws the burst centred on (cx, cy) for a heart about {@code size} wide; false once it has ended. */
    public boolean draw(Canvas c, float cx, float cy, float size, long nowMs) {
        float t = (nowMs - start) / (float) DURATION_MS;
        if (t < 0f) t = 0f;
        if (t >= 1f) return false;
        if (gpu) {
            try {
                LikeGpu.of(style).draw(c, t, cx, cy, size);
                return true;
            } catch (Throwable e) {                       // a driver that rejects the shader gets the drawn one
                gpu = false;
                android.util.Log.w("InstaEclipse", "like shader " + style + " failed: " + e);
            }
        }
        float s = size * 0.5f;
        int n = c.save();
        try {
            c.translate(cx, cy);
            switch (kind) {
                case INK: ink(c, t, s); break;
                case PAPER: paper(c, t, s); break;
                case KATANA: katana(c, t, s); break;
                case DUCK: duck(c, t, s); break;
                case CAT: cat(c, t, s); break;
                case PICTURE: picture(c, t, s); break;
                default: spark(c, t, s); break;
            }
        } finally {
            c.restoreToCount(n);
        }
        return true;
    }

    // ---- shared bits ----

    private static float clamp(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    /** 0..1 over the part of the animation from a to b. */
    private static float span(float t, float a, float b) {
        return clamp((t - a) / (b - a));
    }

    private static float out(float x) {
        return 1f - (1f - x) * (1f - x) * (1f - x);
    }

    private static float back(float x) {
        float k = 2.2f, y = x - 1f;
        return 1f + y * y * ((k + 1f) * y + k);
    }

    /** Fades the last part away. */
    private static int fade(float t, float from) {
        return (int) (255 * (1f - span(t, from, 1f)));
    }

    private static int alpha(int color, int a) {
        return (color & 0x00FFFFFF) | (Math.max(0, Math.min(255, a * (color >>> 24) / 255)) << 24);
    }

    private static int shade(int color, float f) {
        int r = (int) (((color >> 16) & 255) * f), g = (int) (((color >> 8) & 255) * f), b = (int) ((color & 255) * f);
        return (color & 0xFF000000) | (Math.min(255, r) << 16) | (Math.min(255, g) << 8) | Math.min(255, b);
    }

    /** A heart about 2s wide centred on (0, 0). */
    private Path heart(float s) {
        heart.reset();
        heart.moveTo(0f, s * 0.82f);
        heart.cubicTo(-s * 1.25f, s * 0.02f, -s * 0.95f, -s * 1.05f, 0f, -s * 0.42f);
        heart.cubicTo(s * 0.95f, -s * 1.05f, s * 1.25f, s * 0.02f, 0f, s * 0.82f);
        heart.close();
        return heart;
    }

    private void fill(int color) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
    }

    private void stroke(int color, float w) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(w);
        p.setColor(color);
    }

    private void shadowHeart(Canvas c, float s, int a) {
        c.save();
        c.translate(s * 0.05f, s * 0.08f);
        fill(alpha(0x55000000, a));
        c.drawPath(heart(s), p);
        c.restore();
    }

    // ---- ink splash ----

    private void ink(Canvas c, float t, float s) {
        int a = fade(t, 0.78f);
        float g = back(span(t, 0f, 0.28f));
        int dark = shade(color, 0.62f);
        // Splatter flung out around the heart.
        for (int i = 0; i < 11; i++) {
            float ang = (float) (i * 2.39996 + 0.4);
            float d = s * (1.05f + 0.35f * ((i * 37) % 10) / 10f) * out(span(t, 0.05f, 0.4f));
            float r = s * (0.07f + 0.06f * ((i * 53) % 7) / 7f) * (0.5f + 0.5f * span(t, 0.05f, 0.25f));
            fill(alpha(i % 3 == 0 ? dark : color, a));
            c.drawCircle((float) Math.cos(ang) * d, (float) Math.sin(ang) * d * 0.9f, r, p);
        }
        // Drips running down from the bottom of the heart.
        float drip = out(span(t, 0.3f, 0.95f));
        for (int i = 0; i < 3; i++) {
            float x = s * (-0.32f + 0.32f * i), len = s * (0.35f + 0.25f * ((i + 1) % 3)) * drip;
            float top = s * (0.48f - Math.abs(x) / s * 0.55f);
            stroke(alpha(color, a), s * (0.13f - 0.02f * i));
            if (len > 1f) c.drawLine(x, top, x, top + len, p);
            fill(alpha(color, a));
            c.drawCircle(x, top + len, s * (0.09f - 0.012f * i), p);
        }
        // The blob heart, wobbling as it lands.
        float wob = 1f + 0.06f * (float) Math.sin(t * 28f) * (1f - span(t, 0.2f, 0.6f));
        c.save();
        c.scale(g * wob, g / wob);
        fill(alpha(color, a));
        c.drawPath(heart(s), p);
        fill(alpha(dark, a / 2));
        c.drawCircle(-s * 0.35f, s * 0.05f, s * 0.18f, p);
        fill(alpha(0xFFFFFFFF, a / 3));
        c.drawCircle(-s * 0.42f, -s * 0.42f, s * 0.12f, p);
        c.restore();
    }

    // ---- paper heart ----

    private void paper(Canvas c, float t, float s) {
        int a = fade(t, 0.8f);
        float unfold = out(span(t, 0f, 0.35f));
        float pop = back(span(t, 0f, 0.3f));
        float rise = out(span(t, 0.75f, 1f)) * s * 0.6f;
        float tilt = 7f * (float) Math.sin(t * 12f) * span(t, 0.25f, 0.4f) * (1f - span(t, 0.7f, 0.9f));
        // Little paper bits flying out.
        for (int i = 0; i < 8; i++) {
            float k = span(t, 0.18f, 0.8f);
            if (k <= 0f) break;
            float ang = (float) (i * Math.PI / 4 + 0.3);
            float d = s * (0.9f + 0.9f * out(k));
            c.save();
            c.translate((float) Math.cos(ang) * d, (float) Math.sin(ang) * d + s * 0.6f * k * k);
            c.rotate(k * 360f * (i % 2 == 0 ? 1 : -1) + i * 40);
            fill(alpha(i % 2 == 0 ? color : 0xFFFFFFFF, (int) (a * (1f - k))));
            c.drawRect(-s * 0.08f, -s * 0.05f, s * 0.08f, s * 0.05f, p);
            c.restore();
        }
        c.translate(0f, -rise);
        c.rotate(tilt);
        c.scale(pop, pop);
        shadowHeart(c, s, a);
        // Left half lit, right half folded away from the light; unfolds from the crease.
        c.save();
        c.clipRect(-s * 2f, -s * 2f, 0f, s * 2f);
        fill(alpha(color, a));
        c.drawPath(heart(s), p);
        c.restore();
        c.save();
        c.scale(0.15f + 0.85f * unfold, 1f);
        c.clipRect(0f, -s * 2f, s * 2f, s * 2f);
        fill(alpha(shade(color, 0.8f + 0.12f * unfold), a));
        c.drawPath(heart(s), p);
        c.restore();
        stroke(alpha(0x66FFFFFF, a), s * 0.04f);
        c.drawLine(0f, -s * 0.4f, 0f, s * 0.78f, p);
        stroke(alpha(0x33000000, a), s * 0.025f);
        c.drawLine(-s * 0.7f, -s * 0.1f, 0f, s * 0.2f, p);
    }

    // ---- katana slash ----

    private void katana(Canvas c, float t, float s) {
        int a = fade(t, 0.82f);
        float pop = back(span(t, 0f, 0.26f));
        float cut = span(t, 0.28f, 0.42f);
        float apart = out(span(t, 0.42f, 0.7f)) * s * 0.18f;
        float ang = -35f;
        // The two halves, split along the slash.
        for (int half = 0; half < 2; half++) {
            c.save();
            c.rotate(ang);
            c.translate(0f, half == 0 ? -apart : apart);
            if (half == 0) c.clipRect(-s * 3f, -s * 3f, s * 3f, 0f);
            else c.clipRect(-s * 3f, 0f, s * 3f, s * 3f);
            c.rotate(-ang + (half == 0 ? -1 : 1) * 6f * span(t, 0.42f, 0.7f));
            c.scale(pop, pop);
            fill(alpha(color, a));
            c.drawPath(heart(s), p);
            fill(alpha(0x40FFFFFF, a));
            c.drawCircle(-s * 0.45f, -s * 0.4f, s * 0.14f, p);
            c.restore();
        }
        // The slash: a bright streak crossing the heart, then fading.
        if (cut > 0f) {
            float glow = 1f - span(t, 0.45f, 0.75f);
            c.save();
            c.rotate(ang);
            float x0 = -s * 1.7f, x1 = x0 + s * 3.4f * out(cut);
            stroke(alpha(color, (int) (a * 0.5f * glow)), s * 0.28f);
            c.drawLine(x0, 0f, x1, 0f, p);
            stroke(alpha(0xFFFFFFFF, (int) (a * glow)), s * 0.07f);
            c.drawLine(x0, 0f, x1, 0f, p);
            c.restore();
        }
        // Sparks from the cut.
        float k = span(t, 0.38f, 0.8f);
        if (k > 0f && k < 1f) {
            stroke(alpha(0xFFFFFFFF, (int) (a * (1f - k))), s * 0.05f);
            for (int i = 0; i < 7; i++) {
                float sa = (float) Math.toRadians(ang + 90 + (i - 3) * 22 + (i % 2) * 180);
                float r0 = s * (0.4f + 1.1f * out(k)), r1 = r0 + s * 0.22f * (1f - k);
                c.drawLine((float) Math.cos(sa) * r0, (float) Math.sin(sa) * r0, (float) Math.cos(sa) * r1, (float) Math.sin(sa) * r1, p);
            }
        }
    }

    // ---- the duck and the cat ----

    private void floatingHearts(Canvas c, float t, float s, int a, int col) {
        for (int i = 0; i < 3; i++) {
            float k = span(t, 0.25f + i * 0.12f, 0.85f + i * 0.05f);
            if (k <= 0f || k >= 1f) continue;
            c.save();
            c.translate(s * (i - 1) * 0.55f + (float) Math.sin(k * 9f + i) * s * 0.08f, -s * 0.9f - s * 1.1f * k);
            float sc = 0.24f + 0.08f * i;
            c.scale(sc, sc);
            fill(alpha(col, (int) (a * (1f - k * k))));
            c.drawPath(heart(s), p);
            c.restore();
        }
    }

    /** "Your picture": it pops up, wobbles and fades, with little hearts floating off it. */
    private void picture(Canvas c, float t, float s) {
        int a = fade(t, 0.8f);
        float pop = back(span(t, 0f, 0.3f));
        float lean = 8f * (float) Math.sin(t * 14f) * span(t, 0.25f, 0.4f);
        floatingHearts(c, t, s, a, color);
        android.graphics.drawable.Drawable d = CustomCharacter.drawable();
        if (d == null) return;
        c.rotate(lean);
        c.scale(pop, pop);
        int n = c.saveLayerAlpha(-s * 2f, -s * 2f, s * 2f, s * 2f, a);
        CustomCharacter.draw(c, 0f, 0f, s * 1.6f, p);
        c.restoreToCount(n);
    }

    private void duck(Canvas c, float t, float s) {
        int a = fade(t, 0.8f);
        float pop = back(span(t, 0f, 0.3f));
        float bob = (float) Math.sin(t * 18f) * s * 0.06f * span(t, 0.25f, 0.4f);
        float lean = 8f * (float) Math.sin(t * 14f) * span(t, 0.25f, 0.4f);
        floatingHearts(c, t, s, a, 0xFFFF3040);
        c.translate(0f, bob + s * 0.2f);
        c.rotate(lean);
        c.scale(pop, pop);
        // Shadow, body, wing, head, beak, eye, cheek.
        fill(alpha(0x33000000, a));
        rf.set(-s * 0.8f, s * 0.62f, s * 0.8f, s * 0.82f);
        c.drawOval(rf, p);
        fill(alpha(color, a));
        rf.set(-s * 0.85f, -s * 0.05f, s * 0.75f, s * 0.7f);
        c.drawOval(rf, p);
        fill(alpha(shade(color, 0.85f), a));
        rf.set(-s * 0.45f, s * 0.12f, s * 0.25f, s * 0.48f);
        c.drawOval(rf, p);
        fill(alpha(color, a));
        c.drawCircle(s * 0.35f, -s * 0.3f, s * 0.42f, p);
        fill(alpha(0xFFFF8C1A, a));
        rf.set(s * 0.62f, -s * 0.34f, s * 1.02f, -s * 0.12f);
        c.drawOval(rf, p);
        fill(alpha(0xFF222222, a));
        c.drawCircle(s * 0.45f, -s * 0.42f, s * 0.07f, p);
        fill(alpha(0xFFFFFFFF, a));
        c.drawCircle(s * 0.47f, -s * 0.45f, s * 0.025f, p);
        fill(alpha(0x66FF5C8A, a));
        c.drawCircle(s * 0.3f, -s * 0.18f, s * 0.08f, p);
    }

    private void cat(Canvas c, float t, float s) {
        int a = fade(t, 0.8f);
        float pop = back(span(t, 0f, 0.3f));
        float tilt = 10f * (float) Math.sin(t * 13f) * span(t, 0.25f, 0.4f);
        floatingHearts(c, t, s, a, 0xFFFF3040);
        c.rotate(tilt);
        c.scale(pop, pop);
        int fur = color, dark = shade(color, 0.75f);
        // Ears.
        for (int side = -1; side <= 1; side += 2) {
            heart.reset();
            heart.moveTo(side * s * 0.75f, -s * 0.1f);
            heart.lineTo(side * s * 0.62f, -s * 0.95f);
            heart.lineTo(side * s * 0.15f, -s * 0.5f);
            heart.close();
            fill(alpha(fur, a));
            c.drawPath(heart, p);
        }
        fill(alpha(fur, a));
        rf.set(-s * 0.85f, -s * 0.62f, s * 0.85f, s * 0.7f);
        c.drawOval(rf, p);
        fill(alpha(dark, a));
        rf.set(-s * 0.18f, -s * 0.62f, s * 0.18f, -s * 0.35f);
        c.drawOval(rf, p);
        // Heart eyes, nose, mouth, whiskers.
        for (int side = -1; side <= 1; side += 2) {
            c.save();
            c.translate(side * s * 0.34f, -s * 0.08f);
            float beat = 0.2f + 0.04f * (float) Math.sin(t * 30f);
            c.scale(beat, beat);
            fill(alpha(0xFFFF3040, a));
            c.drawPath(heart(s), p);
            c.restore();
            stroke(alpha(0xAA333333, a), s * 0.03f);
            c.drawLine(side * s * 0.45f, s * 0.25f, side * s * 1.05f, s * 0.18f, p);
            c.drawLine(side * s * 0.45f, s * 0.33f, side * s * 1.02f, s * 0.38f, p);
        }
        fill(alpha(0xFFFF7A9C, a));
        c.drawCircle(0f, s * 0.18f, s * 0.07f, p);
        stroke(alpha(0xFF333333, a), s * 0.035f);
        c.drawLine(0f, s * 0.24f, -s * 0.1f, s * 0.34f, p);
        c.drawLine(0f, s * 0.24f, s * 0.1f, s * 0.34f, p);
    }

    // ---- spark burst ----

    private void spark(Canvas c, float t, float s) {
        int a = fade(t, 0.8f);
        float pop = back(span(t, 0f, 0.28f));
        float k = span(t, 0.12f, 0.75f);
        // Ring and rays.
        if (k > 0f && k < 1f) {
            stroke(alpha(color, (int) (a * (1f - k))), s * 0.08f * (1f - k) + 1f);
            c.drawCircle(0f, 0f, s * (0.7f + 1.0f * out(k)), p);
            for (int i = 0; i < 12; i++) {
                float ang = (float) (i * Math.PI / 6);
                float r0 = s * (0.8f + 1.0f * out(k)), r1 = r0 + s * 0.35f * (1f - k);
                stroke(alpha(i % 2 == 0 ? color : 0xFFFFFFFF, (int) (a * (1f - k))), s * 0.07f);
                c.drawLine((float) Math.cos(ang) * r0, (float) Math.sin(ang) * r0, (float) Math.cos(ang) * r1, (float) Math.sin(ang) * r1, p);
            }
        }
        float beat = 1f + 0.08f * (float) Math.sin(span(t, 0.3f, 0.7f) * Math.PI * 2);
        c.scale(pop * beat, pop * beat);
        shadowHeart(c, s, a);
        fill(alpha(color, a));
        c.drawPath(heart(s), p);
        fill(alpha(0x55FFFFFF, a));
        c.drawCircle(-s * 0.42f, -s * 0.4f, s * 0.15f, p);
    }
}
