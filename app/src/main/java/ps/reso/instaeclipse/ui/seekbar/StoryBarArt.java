package ps.reso.instaeclipse.ui.seekbar;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;

/**
 * The Characters design on the story progress bar. The bar is only a couple of pixels tall, so every
 * design becomes one of four simple looks in its own colours: a sewn thread pulled by a needle, dark
 * ink with a drip, a steel blade with a glint, or a glowing line with a bright tip.
 */
public final class StoryBarArt {

    private static final int GLOW = 0, THREAD = 1, INK = 2, BLADE = 3, PICTURE = 4, FLAG = 5;
    /** The flags' colours, top to bottom (France runs left to right). */
    private static final int[][] FLAGS = {
            {0xFF141416, 0xFFFAFAF8, 0xFF007A3D}, {0xFF141416, 0xFFFAFAF8, 0xFF009639}, {0xFF003EA0, 0xFFFAFAF8, 0xFFE82E34},
            {0xFF012169, 0xFFC8102E, 0xFF012169}, {0xFFFAFAF8, 0xFFCE1124, 0xFFFAFAF8}, {0xFFFAFAF8, 0xFF0039A6, 0xFFD52B1E},
            {0xFFFF9933, 0xFFFAFAF8, 0xFF138808}};
    private float fillT = Float.NaN, fillB;

    private final int style, look;
    private final int from, to;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rf = new RectF();
    private LinearGradient fill;
    private float fillL = Float.NaN, fillR;
    private RadialGradient halo;
    private float haloR;

    public StoryBarArt(int style) {
        this.style = style;
        switch (style) {
            case 13: case 14: case 4: look = THREAD; from = 0xFFE53950; to = 0xFFFF8A80; break;  // thread, web, snail
            case 15: case 9: look = INK; from = 0xFF101014; to = 0xFF3A1458; break;             // ooze, fish
            case 16: case 3: case 17: look = BLADE; from = 0xFF5E7480; to = 0xFFCFDCE3; break;  // katana, anime, chase
            case CustomCharacter.STYLE: look = PICTURE; from = 0xFFFFFFFF; to = 0xFFFFFFFF; break;  // your picture
            case 21: case 22: case 23: case 24: case 25: case 26: case 27:                         // the flags
                look = FLAG; from = FLAGS[style - 21][0]; to = FLAGS[style - 21][2]; break;
            default: {
                look = GLOW;
                int[] c = colours(style);
                from = c[0];
                to = c[1];
            }
        }
    }

    public int style() {
        return style;
    }

    /** Two colours that stand for a design, used by places that only tint (chat background). */
    public static int[] palette(int style) {
        switch (style) {
            case 13: case 14: case 4: return new int[]{0xFFE53950, 0xFFFF8A80};
            case 15: case 9: return new int[]{0xFF3A1458, 0xFF101014};
            case 16: case 3: case 17: return new int[]{0xFF5E7480, 0xFFCFDCE3};
            case CustomCharacter.STYLE: return new int[]{0xFF7C4DFF, 0xFF00E5A0};
            case 21: case 22: case 23: case 24: case 25: case 26: case 27: {
                int[] f = FLAGS[style - 21];
                return new int[]{f[0] == 0xFFFAFAF8 || f[0] == 0xFF141416 ? f[1] : f[0], f[2]};
            }
            default: return colours(style);
        }
    }

    private static int[] colours(int style) {
        switch (style) {
            case 1: return new int[]{0xFFFFD54F, 0xFFFF9800};   // duck
            case 2: return new int[]{0xFFFFB3C7, 0xFFFF6F91};   // cat
            case 5: return new int[]{0xFFFF9BD2, 0xFFC77DFF};   // cute
            case 6: return new int[]{0xFFE0F7FF, 0xFF9AD8FF};   // liquid glass
            case 7: return new int[]{0xFF39FF14, 0xFF00E5FF};   // arcade
            case 8: return new int[]{0xFFFF6D00, 0xFFFFD600};   // rocket
            case 10: return new int[]{0xFF00E5A0, 0xFF7C4DFF};  // aurora
            case 11: return new int[]{0xFFFF1744, 0xFFFF8A80};  // heartbeat
            case 12: return new int[]{0xFF80D8FF, 0xFFFFFFFF};  // comet
            case 18: return new int[]{0xFFFFEB3B, 0xFFFF4081};  // stretchy label
            case 28: return new int[]{0xFF283250, 0xFFDC2430};  // ninja
            case 29: return new int[]{0xFFFF6B5E, 0xFF1AA0B4};  // sea friend
            default: return new int[]{0xFF00E676, 0xFFB2FF59}; // charge
        }
    }

    /**
     * Draws the played parts. {@code filled} are the played rectangles Instagram would paint white,
     * {@code barL..barR} the whole bar (so colours run across segments), {@code headX} the playing
     * point or NaN, {@code dir} 1 for left to right and -1 for right to left.
     */
    public void draw(Canvas c, java.util.List<RectF> filled, float radius, float barL, float barR,
                     float headX, float headY, int dir, float dp, float tSec) {
        float top = filled.isEmpty() ? 0f : filled.get(0).top, bottom = filled.isEmpty() ? 1f : filled.get(0).bottom;
        if (fill == null || fillL != barL || fillR != barR || look == FLAG && (fillT != top || fillB != bottom)) {
            fillL = barL;
            fillR = barR;
            fillT = top;
            fillB = bottom;
            if (look == FLAG) {                                // hard stripes in the flag's colours
                int[] f = FLAGS[style - 21];
                int[] cs = {f[0], f[0], f[1], f[1], f[2], f[2]};
                float[] at = style == 24 || style == 25 ? new float[]{0f, 0.32f, 0.32f, 0.68f, 0.68f, 1f}
                        : new float[]{0f, 0.3333f, 0.3333f, 0.6667f, 0.6667f, 1f};
                fill = style == 23 ? new LinearGradient(barL, 0f, barR, 0f, cs, at, Shader.TileMode.CLAMP)
                        : new LinearGradient(0f, top, 0f, bottom, cs, at, Shader.TileMode.CLAMP);
            } else {
                fill = new LinearGradient(barL, 0f, barR, 0f, from, to, Shader.TileMode.CLAMP);
            }
        }
        p.setStyle(Paint.Style.FILL);
        p.setShader(fill);
        p.setAlpha(255);
        for (RectF r : filled) {
            if (r.width() <= 0f) continue;
            c.drawRoundRect(r, radius, radius, p);
        }
        p.setShader(null);
        float h = filled.isEmpty() ? 2f * dp : Math.max(1f, filled.get(0).height());
        switch (look) {
            case THREAD: thread(c, filled, headX, headY, dir, h, dp, tSec); break;
            case INK: ink(c, filled, headX, headY, dir, h, dp, tSec); break;
            case BLADE: blade(c, filled, headX, headY, dir, h, dp, tSec); break;
            case PICTURE: picture(c, headX, headY, h, dp, tSec); break;
            default: glow(c, headX, headY, h, dp, tSec); break;
        }
    }

    /** Light stitches along the thread, and a needle pulling it. */
    private void thread(Canvas c, java.util.List<RectF> filled, float hx, float hy, int dir, float h, float dp, float t) {
        p.setColor(0xCCFFFFFF);
        p.setStrokeWidth(Math.max(1f, h * 0.45f));
        p.setStrokeCap(Paint.Cap.ROUND);
        float step = 6f * dp, len = 2.6f * dp;
        for (RectF r : filled) {
            float cy = r.centerY();
            for (float x = r.left + 1.5f * dp; x + len <= r.right - 1f * dp; x += step) c.drawLine(x, cy, x + len, cy, p);
        }
        if (Float.isNaN(hx)) return;
        float bob = (float) Math.sin(t * 6f) * 0.8f * dp;
        float tipX = hx + dir * 9f * dp, tipY = hy - 1.2f * dp + bob;
        float eyeX = hx - dir * 1.5f * dp, eyeY = hy + 0.6f * dp;
        p.setStyle(Paint.Style.STROKE);
        p.setColor(0xFFE8ECEF);
        p.setStrokeWidth(Math.max(1.2f, 1.3f * dp));
        c.drawLine(eyeX, eyeY, tipX, tipY, p);
        p.setColor(0xFF90A4AE);
        p.setStrokeWidth(0.7f * dp);
        rf.set(eyeX - 1.3f * dp, eyeY - 0.9f * dp, eyeX + 1.3f * dp, eyeY + 0.9f * dp);
        c.drawOval(rf, p);
        p.setStyle(Paint.Style.FILL);
    }

    /** A blob of ink at the tip that keeps dropping a drip, with a light rim so it shows on dark stories. */
    private void ink(Canvas c, java.util.List<RectF> filled, float hx, float hy, int dir, float h, float dp, float t) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(0.8f, 0.6f * dp));
        p.setColor(0x66FFFFFF);
        for (RectF r : filled) if (r.width() > 0f) c.drawRoundRect(r, r.height() / 2f, r.height() / 2f, p);
        p.setStyle(Paint.Style.FILL);
        if (Float.isNaN(hx)) return;
        float blob = Math.max(h * 1.1f, 2.2f * dp);
        p.setColor(0x66FFFFFF);
        c.drawCircle(hx, hy, blob + 0.6f * dp, p);
        p.setColor(to);
        c.drawCircle(hx, hy, blob, p);
        p.setColor(from);
        c.drawCircle(hx - dir * 0.4f * dp, hy + 0.3f * dp, blob * 0.75f, p);
        // The drip grows under the blob, lets go and falls.
        float k = (t % 1.8f) / 1.8f;
        float grow = Math.min(1f, k / 0.6f), fall = Math.max(0f, (k - 0.6f) / 0.4f);
        float r = 1.3f * dp * grow;
        float dy = blob + r + fall * 7f * dp;
        if (r > 0.2f) {
            path.reset();
            float x = hx - dir * 0.6f * dp, y = hy + dy;
            path.moveTo(x, y - r * 2.2f);
            path.quadTo(x + r, y - r * 0.4f, x + r, y);
            path.arcTo(x - r, y - r, x + r, y + r, 0f, 180f, false);
            path.quadTo(x - r, y - r * 0.4f, x, y - r * 2.2f);
            p.setColor((from & 0x00FFFFFF) | (Math.round(255 * (1f - fall * 0.8f)) << 24));
            c.drawPath(path, p);
        }
    }

    /** A shine that runs along the blade, and a turning glint on its edge. */
    private void blade(Canvas c, java.util.List<RectF> filled, float hx, float hy, int dir, float h, float dp, float t) {
        p.setColor(0xB3FFFFFF);
        float band = 14f * dp;
        for (RectF r : filled) {
            if (r.width() <= 0f) continue;
            float x = r.left + ((t * 70f * dp) % (r.width() + band)) - band;
            int n = c.save();
            c.clipRect(r);
            path.reset();
            path.moveTo(x, r.bottom);
            path.lineTo(x + band * 0.4f, r.top);
            path.lineTo(x + band * 0.7f, r.top);
            path.lineTo(x + band * 0.3f, r.bottom);
            path.close();
            c.drawPath(path, p);
            c.restoreToCount(n);
        }
        if (Float.isNaN(hx)) return;
        float s = 3.2f * dp * (0.85f + 0.15f * (float) Math.sin(t * 5f));
        int n = c.save();
        c.rotate(t * 60f, hx, hy);
        path.reset();
        path.moveTo(hx, hy - s);
        path.quadTo(hx, hy, hx + s, hy);
        path.quadTo(hx, hy, hx, hy + s);
        path.quadTo(hx, hy, hx - s, hy);
        path.quadTo(hx, hy, hx, hy - s);
        path.close();
        p.setColor(0xFFFFFFFF);
        c.drawPath(path, p);
        c.restoreToCount(n);
        p.setColor(0xFFFFFFFF);
        c.drawCircle(hx, hy, Math.max(h * 0.7f, 0.9f * dp), p);
    }

    /** "Your picture" rides the tip with a gentle bob; a bright tip until it has loaded. */
    private void picture(Canvas c, float hx, float hy, float h, float dp, float t) {
        if (Float.isNaN(hx)) return;
        if (CustomCharacter.drawable() == null) {
            glow(c, hx, hy, h, dp, t);
            return;
        }
        float bob = (float) Math.sin(t * 5f) * 0.8f * dp;
        CustomCharacter.draw(c, hx, hy + bob, 16f * dp, p);
    }

    /** A soft halo and a bright tip. */
    private void glow(Canvas c, float hx, float hy, float h, float dp, float t) {
        if (Float.isNaN(hx)) return;
        float r = 5f * dp * (0.9f + 0.1f * (float) Math.sin(t * 4f));
        if (halo == null || haloR != r) {
            haloR = r;
            halo = new RadialGradient(0f, 0f, r, new int[]{(to & 0x00FFFFFF) | 0xAA000000, to & 0x00FFFFFF},
                    null, Shader.TileMode.CLAMP);
        }
        int n = c.save();
        c.translate(hx, hy);
        p.setShader(halo);
        c.drawCircle(0f, 0f, r, p);
        p.setShader(null);
        c.restoreToCount(n);
        p.setColor(0xFFFFFFFF);
        c.drawCircle(hx, hy, Math.max(h * 0.8f, 1.2f * dp), p);
    }
}
