package ps.reso.instaeclipse.ui.seekbar;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;

import ps.reso.instaeclipse.R;

/**
 * Animated Reels seek bar designs, drawn entirely in code (no files, no network). On Android 13 and
 * up they are GPU shaders ({@link SeekBarGpu}); older phones get the canvas drawings below. One instance
 * keeps the little bit of state a design needs (smoothed speed, touch blend, walk cycle) and is
 * used by both the live previews in the app and the Reels seek bar inside Instagram, so what you
 * pick is what you get.
 */
public final class SeekBarArt {

    /** 0 is Instagram's own bar; 1..COUNT are the designs below. */
    public static final int COUNT = 29;
    static final int STRETCH = 18, CHARGE = 19;
    /** The designs from here on are drawn on the GPU only and need Android 13. */
    private static final int GPU_ONLY = 13;
    public static final int[] NAMES = {
            R.string.sb_style_default, R.string.sb_style_duck, R.string.sb_style_cat, R.string.sb_style_anime,
            R.string.sb_style_snail, R.string.sb_style_cute, R.string.sb_style_glass, R.string.sb_style_gaming,
            R.string.sb_style_rocket, R.string.sb_style_fish, R.string.sb_style_aurora, R.string.sb_style_heartbeat,
            R.string.sb_style_comet, R.string.sb_style_thread, R.string.sb_style_web, R.string.sb_style_ooze,
            R.string.sb_style_katana, R.string.sb_style_chase, R.string.sb_style_stretch, R.string.sb_style_charge,
            R.string.sb_style_picture, R.string.sb_style_jordan, R.string.sb_style_palestine, R.string.sb_style_france,
            R.string.sb_style_uk, R.string.sb_style_england, R.string.sb_style_russia, R.string.sb_style_india,
            R.string.sb_style_ninja, R.string.sb_style_sea};
    public static final int[] DESCS = {
            R.string.sb_desc_default, R.string.sb_desc_duck, R.string.sb_desc_cat, R.string.sb_desc_anime,
            R.string.sb_desc_snail, R.string.sb_desc_cute, R.string.sb_desc_glass, R.string.sb_desc_gaming,
            R.string.sb_desc_rocket, R.string.sb_desc_fish, R.string.sb_desc_aurora, R.string.sb_desc_heartbeat,
            R.string.sb_desc_comet, R.string.sb_desc_thread, R.string.sb_desc_web, R.string.sb_desc_ooze,
            R.string.sb_desc_katana, R.string.sb_desc_chase, R.string.sb_desc_stretch, R.string.sb_desc_charge,
            R.string.sb_desc_picture, R.string.sb_desc_jordan, R.string.sb_desc_palestine, R.string.sb_desc_france,
            R.string.sb_desc_uk, R.string.sb_desc_england, R.string.sb_desc_russia, R.string.sb_desc_india,
            R.string.sb_desc_ninja, R.string.sb_desc_sea};

    /** How far each design reaches below its track, in units. */
    private static final float[] BELOW = {0, 5.5f, 6.5f, 11, 9.5f, 3, 10, 9.5f, 9.5f, 9, 5, 11, 6, 5, 6.5f, 6, 11, 3, 8, 10, 4,
            3, 3, 3, 3, 3, 3, 3, 3, 6};

    private final int style;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rf = new RectF();
    private long lastMs;
    private final Paint add = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final android.util.SparseArray<RadialGradient> glows = new android.util.SparseArray<>();
    private SeekBarGpu gpu;
    private boolean gpuFailed;
    private float[] tint;
    private float disp = -1f, vel, touch, t, walk, stretch, stretchV;

    public SeekBarArt(int style) {
        this.style = style;
        add.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.ADD));
    }

    public int style() {
        return style;
    }

    /** The room this design needs under its track. */
    public float below() {
        return BELOW[style];
    }

    /** Whether this phone can draw a design at all. */
    public static boolean available(int style) {
        return style >= 0 && style < GPU_ONLY || style == CustomCharacter.STYLE
                || style <= COUNT && android.os.Build.VERSION.SDK_INT >= 33;
    }

    /** The colour for the played part (red, green, blue, 0..1), or null for the design's own. */
    public void tint(float[] rgb) {
        tint = rgb;
    }

    /** Draws the bar with the track from {@code left} to {@code right} at height {@code cy}; false when this phone cannot. */
    public boolean draw(Canvas c, float left, float right, float cy, float prog, boolean touching, float dp, long nowMs) {
        if (style == CustomCharacter.STYLE) {
            picture(c, left, right, cy, prog, touching, dp, nowMs);
            return true;
        }
        if (android.os.Build.VERSION.SDK_INT >= 33 && !gpuFailed) {
            try {
                if (gpu == null) gpu = new SeekBarGpu(style);
                gpu.tint(tint);
                gpu.draw(c, left, right, cy, prog, touching, dp, nowMs);
                return true;
            } catch (Throwable e) { // a driver that rejects the shader still gets the drawn version
                gpuFailed = true;
                gpu = null;
                android.util.Log.w("InstaEclipse", "seek bar shader " + style + " failed: " + e);
            }
        }
        if (style >= GPU_ONLY) return false;
        float dt = lastMs == 0 ? 0.016f : Math.min(0.06f, (nowMs - lastMs) / 1000f);
        lastMs = nowMs;
        if (prog < 0f) prog = 0f;
        if (prog > 1f) prog = 1f;
        // Instagram reports the position in steps; ease towards it so the motion is silky at any refresh rate.
        float last = disp;
        if (disp < 0f || Math.abs(prog - disp) > 0.35f) disp = prog;
        else disp += (prog - disp) * (1f - (float) Math.exp(-dt * (touching ? 42f : 15f)));
        float v = last < 0f || dt <= 0f ? 0f : Math.abs(disp - last) / dt;
        if (last >= 0f && Math.abs(disp - last) > 0.35f) v = 0f; // a loop, not a scrub
        vel += (Math.min(v, 3f) - vel) * Math.min(1f, dt * 10f);
        touch += ((touching ? 1f : 0f) - touch) * Math.min(1f, dt * 9f);
        t += dt;
        walk += dt * (4f + 3f * touch) + (touching ? 0f : vel * 20f * dt);
        // A little spring for the stretchy designs.
        stretchV += ((Math.min(vel * 6f, 1.4f) - stretch) * 220f - stretchV * 16f) * dt;
        stretch += stretchV * dt;

        // Characters lead with a head or a nose: keep it on the bar at 100%.
        final float[] lead = {0, 15, 15, 8, 14, 9, 8, 9, 15, 5, 8, 8, 8};
        float x = left + (right - left - lead[Math.max(0, Math.min(12, style))] * dp) * disp;
        if (style == 9) x = Math.max(x, left + 27f * dp); // the koi's body trails behind its head
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        int n = c.save();
        try {
            switch (style) {
                case 1: duck(c, left, right, cy, x, dp); break;
                case 2: cat(c, left, right, cy, x, dp); break;
                case 3: anime(c, left, right, cy, x, dp); break;
                case 4: snail(c, left, right, cy, x, dp); break;
                case 5: cute(c, left, right, cy, x, dp); break;
                case 6: glass(c, left, right, cy, x, dp); break;
                case 7: gaming(c, left, right, cy, x, dp); break;
                case 8: rocket(c, left, right, cy, x, dp); break;
                case 9: fish(c, left, right, cy, x, dp); break;
                case 10: aurora(c, left, right, cy, x, dp); break;
                case 11: heartbeat(c, left, right, cy, x, dp); break;
                case 12: comet(c, left, right, cy, x, dp); break;
                default: break;
            }
        } finally {
            c.restoreToCount(n);
            p.setShader(null);
            add.setShader(null);
            p.setPathEffect(null);
        }
        return true;
    }

    /** "Your picture": a plain track, and the picked picture riding it with a little hop as it moves. */
    private void picture(Canvas c, float left, float right, float cy, float prog, boolean touching, float dp, long nowMs) {
        float dt = lastMs == 0 ? 0.016f : Math.min(0.06f, (nowMs - lastMs) / 1000f);
        lastMs = nowMs;
        prog = Math.max(0f, Math.min(1f, prog));
        float last = disp;
        if (disp < 0f || Math.abs(prog - disp) > 0.35f) disp = prog;
        else disp += (prog - disp) * (1f - (float) Math.exp(-dt * (touching ? 42f : 15f)));
        float v = last < 0f || dt <= 0f ? 0f : Math.abs(disp - last) / dt;
        vel += (Math.min(v, 3f) - vel) * Math.min(1f, dt * 10f);
        touch += ((touching ? 1f : 0f) - touch) * Math.min(1f, dt * 9f);
        walk += dt * (6f + 6f * touch + vel * 30f);
        float h = (22f + 6f * touch) * dp;
        float half = h * 0.5f;
        float x = left + half + (right - left - 2f * half) * disp;
        int played = tint == null ? 0xFFFFFFFF
                : 0xFF000000 | Math.round(tint[0] * 255) << 16 | Math.round(tint[1] * 255) << 8 | Math.round(tint[2] * 255);
        p.setShader(null);
        p.setStrokeCap(Paint.Cap.ROUND);
        line(c, left, right, cy, (2.5f + touch) * dp, 0x55FFFFFF);
        line(c, left, x, cy, (2.5f + touch) * dp, played);
        float hop = Math.abs((float) Math.sin(walk)) * (1.5f + Math.min(vel * 4f, 3f)) * dp;
        CustomCharacter.draw(c, x, cy - half + 3f * dp - hop, h, p);
    }

    // ---- helpers -----------------------------------------------------------------------------

    /** Shader fills ignore the colour, but not its alpha: start from opaque so nothing turns see-through. */
    private void shade(Shader sh) {
        p.setColor(0xFFFFFFFF);
        p.setShader(sh);
    }

    private void line(Canvas c, float x0, float x1, float y, float w, int color) {
        if (x1 <= x0) return;
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(w);
        p.setColor(color);
        c.drawLine(x0, y, x1, y, p);
        p.setStyle(Paint.Style.FILL);
    }

    private void gradLine(Canvas c, float x0, float x1, float y, float w, int a, int b) {
        if (x1 <= x0) return;
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(w);
        shade(new LinearGradient(x0, y, x1, y, a, b, Shader.TileMode.CLAMP));
        c.drawLine(x0, y, x1, y, p);
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
    }

    private void oval(Canvas c, float cx, float cy, float rx, float ry, int color) {
        p.setColor(color);
        rf.set(cx - rx, cy - ry, cx + rx, cy + ry);
        c.drawOval(rf, p);
    }

    private void dot(Canvas c, float cx, float cy, float r, int color) {
        p.setColor(color);
        c.drawCircle(cx, cy, r, p);
    }

    private void stroke(Canvas c, float w, int color) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(w);
        p.setColor(color);
        c.drawPath(path, p);
        p.setStyle(Paint.Style.FILL);
    }

    /** A ball shaded like glass or rubber: lit from the top left. */
    private void ball(Canvas c, float cx, float cy, float r, int light, int dark) {
        shade(new RadialGradient(cx - r * 0.35f, cy - r * 0.4f, r * 1.5f, light, dark, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r, p);
        p.setShader(null);
    }

    private static int alpha(int color, float a) {
        int al = Math.max(0, Math.min(255, Math.round(((color >>> 24) & 0xff) * a)));
        return (al << 24) | (color & 0xffffff);
    }

    private static int mix(int a, int b, float k) {
        k = Math.max(0f, Math.min(1f, k));
        int ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255, br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
        return 0xFF000000 | (Math.round(ar + (br - ar) * k) << 16) | (Math.round(ag + (bg - ag) * k) << 8) | Math.round(ab + (bb - ab) * k);
    }

    private static float frac(float v) {
        return v - (float) Math.floor(v);
    }

    private static float s(float v) {
        return (float) Math.sin(v);
    }

    private static float hash(int i) {
        return frac((float) Math.sin(i * 127.1f + 311.7f) * 43758.547f);
    }

    /** Soft light that adds to what is behind it (cached gradient, no allocation per frame). */
    private void glow(Canvas c, float x, float y, float r, int color, float a) {
        if (a <= 0.01f || r <= 0f) return;
        RadialGradient g = glows.get(color);
        if (g == null) {
            g = new RadialGradient(0, 0, 1, new int[]{alpha(color, 0.95f), alpha(color, 0.32f), 0},
                    new float[]{0f, 0.42f, 1f}, Shader.TileMode.CLAMP);
            glows.put(color, g);
        }
        add.setShader(g);
        add.setAlpha(Math.min(255, Math.round(255 * a)));
        c.save();
        c.translate(x, y);
        c.scale(r, r);
        c.drawCircle(0, 0, 1, add);
        c.restore();
        add.setShader(null);
    }

    /** A line that blooms: the same line three times wider and fainter, added on top. */
    private void bloom(Canvas c, float x0, float x1, float y, float w, int color, float a) {
        if (x1 <= x0) return;
        add.setShader(null);
        add.setStyle(Paint.Style.STROKE);
        add.setStrokeCap(Paint.Cap.ROUND);
        for (int i = 0; i < 3; i++) {
            add.setStrokeWidth(w * (1f + i * 1.7f));
            add.setColor(alpha(color, a * (i == 0 ? 0.9f : i == 1 ? 0.26f : 0.1f)));
            c.drawLine(x0, y, x1, y, add);
        }
        add.setStyle(Paint.Style.FILL);
    }

    private void star(Canvas c, float x, float y, float r, float rot, int color) {
        path.reset();
        for (int i = 0; i < 8; i++) {
            float a = rot + i * (float) Math.PI / 4f;
            float rr = (i % 2 == 0) ? r : r * 0.28f;
            float px = x + (float) Math.cos(a) * rr, py = y + (float) Math.sin(a) * rr;
            if (i == 0) path.moveTo(px, py); else path.lineTo(px, py);
        }
        path.close();
        p.setColor(color);
        c.drawPath(path, p);
    }

    /** A four point sparkle with soft light: the "something special happened" mark. */
    private void sparkle(Canvas c, float x, float y, float r, int color, float a) {
        glow(c, x, y, r * 1.6f, color, a * 0.6f);
        path.reset();
        path.moveTo(x - r, y); path.quadTo(x, y, x, y - r); path.quadTo(x, y, x + r, y); path.quadTo(x, y, x, y + r); path.quadTo(x, y, x - r, y);
        p.setColor(alpha(0xFFFFFFFF, a));
        c.drawPath(path, p);
    }

    private void heart(Canvas c, float x, float y, float r, int color) {
        path.reset();
        path.moveTo(x, y + r * 0.9f);
        path.cubicTo(x - r * 1.7f, y - r * 0.2f, x - r * 0.8f, y - r * 1.5f, x, y - r * 0.5f);
        path.cubicTo(x + r * 0.8f, y - r * 1.5f, x + r * 1.7f, y - r * 0.2f, x, y + r * 0.9f);
        p.setColor(color);
        c.drawPath(path, p);
    }

    // ---- 1 Duck: a rubber-glossy duck paddling on rippling water --------------------------------

    private float wave(float px, float amp, float u) {
        return (s(px / (8f * u) - t * 2.4f) + 0.45f * s(px / (3.6f * u) - t * 4.3f)) * amp * 0.5f;
    }

    private void duck(Canvas c, float l, float r, float cy, float x, float u) {
        float amp = (1.1f + 1.3f * touch + 0.7f * Math.min(1f, vel * 4f)) * u;
        // the whole water line, faint
        path.reset();
        for (float px = l; px <= r; px += 2.5f * u) { float py = cy + wave(px, amp * 0.5f, u); if (px == l) path.moveTo(px, py); else path.lineTo(px, py); }
        stroke(c, 1.8f * u, 0x40BFE9FF);
        if (x > l + 2) { // played water: filled, lit from above
            path.reset(); path.moveTo(l, cy + 6f * u);
            for (float px = l; px <= x; px += 2.5f * u) path.lineTo(px, cy + wave(px, amp, u));
            path.lineTo(x, cy + 6f * u); path.close();
            shade(new LinearGradient(0, cy - 2f * u, 0, cy + 6f * u, 0x884FD8FF, 0x002F8CFF, Shader.TileMode.CLAMP));
            c.drawPath(path, p); p.setShader(null);
            path.reset();
            for (float px = l; px <= x; px += 2.5f * u) { float py = cy + wave(px, amp, u); if (px == l) path.moveTo(px, py); else path.lineTo(px, py); }
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.6f * u);
            shade(new LinearGradient(l, 0, x, 0, 0xFF2F8CFF, 0xFF7BE8FF, Shader.TileMode.CLAMP)); c.drawPath(path, p); p.setShader(null);
            p.setStrokeWidth(0.9f * u); p.setColor(0x99FFFFFF); path.offset(0, -1.1f * u); c.drawPath(path, p); p.setStyle(Paint.Style.FILL);
        }
        float wy = cy + wave(x, amp, u), slope = (wave(x + 3f * u, amp, u) - wave(x - 3f * u, amp, u)) / (6f * u);
        for (int i = 0; i < 2; i++) { // paddle ripples
            float ph = frac(t * 0.8f + i * 0.5f);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1f * u); p.setColor(alpha(0xCCFFFFFF, (1f - ph) * (1f - touch)));
            rf.set(x - (7f + 12f * ph) * u, wy - (1f + 1.8f * ph) * u, x + (7f + 12f * ph) * u, wy + (1f + 1.8f * ph) * u); c.drawOval(rf, p); p.setStyle(Paint.Style.FILL);
        }
        float hop = touch * 11f * u, sway = s(t * 11f) * 7f * touch;
        glow(c, x, wy - 3f * u, 12f * u, 0xFFFFD23F, 0.28f * (1f - touch));
        c.save();
        c.translate(x, wy - 5.5f * u - hop);
        c.rotate((float) Math.toDegrees(Math.atan(slope)) * 0.9f + sway + s(t * 2.3f) * 2f);
        if (touch > 0.05f) { // lifted out of the water: webbed feet dangle
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.6f * u); p.setColor(alpha(0xFFFF8A1F, touch));
            for (int i = 0; i < 2; i++) { float fx = (i == 0 ? -2.5f : 2.5f) * u, sw = s(t * 9f + i * 2f) * 2f * u * touch;
                c.drawLine(fx, 4f * u, fx + sw, 4f * u + 6f * u * touch, p); c.drawLine(fx + sw, 4f * u + 6f * u * touch, fx + sw + 3f * u, 4f * u + 6f * u * touch, p); }
            p.setStyle(Paint.Style.FILL);
        }
        path.reset(); path.moveTo(-6f * u, -1f * u); path.quadTo(-12f * u, -3f * u, -10f * u, -8f * u); path.quadTo(-7f * u, -5f * u, -3f * u, -4f * u); path.close();
        p.setColor(0xFFF2AE12); c.drawPath(path, p);
        shade(new RadialGradient(-2f * u, -3f * u, 11f * u, 0xFFFFE27A, 0xFFFFB80F, Shader.TileMode.CLAMP));
        rf.set(-9f * u, -6f * u, 9f * u, 6f * u); c.drawOval(rf, p); p.setShader(null);
        oval(c, -1.5f * u, 0.6f * u, 5.2f * u, 3.3f * u, 0xFFF5A800);
        oval(c, -2f * u, -0.3f * u, 4f * u, 2.2f * u, 0xFFFFC52E);
        oval(c, -3f * u, -4.2f * u, 4f * u, 1.1f * u, 0x88FFFFFF);
        ball(c, 6.2f * u, -7f * u, 4.9f * u, 0xFFFFE27A, 0xFFFFB80F);
        oval(c, 4.6f * u, -9.3f * u, 1.7f * u, 0.8f * u, 0x77FFFFFF);
        path.reset(); path.moveTo(10.2f * u, -7.8f * u); path.quadTo(15.5f * u, -8.2f * u, 15.2f * u, -6.6f * u); path.quadTo(12f * u, -5.8f * u, 10.2f * u, -6.2f * u); path.close();
        p.setColor(0xFFFF9A2E); c.drawPath(path, p);
        oval(c, 12.4f * u, -6f * u, 2.8f * u, 0.8f * u, 0xFFE8700F);
        dot(c, 7.9f * u, -8.3f * u, 1.05f * u, 0xFF1B1B1B); dot(c, 8.2f * u, -8.7f * u, 0.35f * u, 0xFFFFFFFF);
        dot(c, 5.2f * u, -5.4f * u, 1.1f * u, 0x66FF7A7A);
        c.restore();
        // the water in front of the duck so it sits in it
        if (touch < 0.9f) {
            path.reset(); path.moveTo(x - 11f * u, cy + 6f * u);
            for (float px = x - 11f * u; px <= x + 11f * u; px += 2f * u) path.lineTo(px, cy + wave(px, amp, u) + 0.2f * u);
            path.lineTo(x + 11f * u, cy + 6f * u); path.close();
            p.setColor(alpha(0xFF3FA8F0, 0.85f * (1f - touch))); c.drawPath(path, p);
            path.reset(); for (float px = x - 11f * u; px <= x + 11f * u; px += 2f * u) { float py = cy + wave(px, amp, u); if (px == x - 11f * u) path.moveTo(px, py); else path.lineTo(px, py); }
            stroke(c, 1f * u, alpha(0xCCFFFFFF, 1f - touch));
        }
        float sp = Math.max(touch, Math.min(1f, vel * 3f));
        for (int i = 0; i < 9; i++) { // splashes
            float ph = frac(t * 1.4f + hash(i) );
            float dx = (hash(i + 20) - 0.5f) * 24f * u * ph, dy = -(ph * (1f - ph)) * 4f * (8f + 10f * hash(i + 40)) * u;
            dot(c, x + dx, wy + dy, (0.5f + 0.7f * hash(i + 60)) * u * (1f - ph * 0.5f), alpha(0xFFDDF6FF, sp * (1f - ph)));
        }
    }

    // ---- 2 Cat: a sleek cat with glowing paw prints ------------------------------------------------

    private void cat(Canvas c, float l, float r, float cy, float x, float u) {
        line(c, l, r, cy, 2.2f * u, 0x30FFFFFF);
        float th = (2.4f + 1.2f * touch) * u;
        gradLine(c, l, Math.max(l + 1, x), cy, th, 0x66B69CFF, 0xFFD9C8FF);
        bloom(c, Math.max(l, x - 60f * u), Math.max(l + 1, x), cy, th * 0.8f, 0xFFB69CFF, 0.5f);
        for (float px = x - 14f * u; px > l + 4f * u; px -= 13f * u) { // glowing paw prints
            float a = Math.max(0f, 1f - (x - px) / (90f * u));
            int col = alpha(0xFFE9DDFF, a);
            glow(c, px, cy + 6f * u, 6f * u, 0xFFB69CFF, a * 0.5f);
            dot(c, px, cy + 6.6f * u, 1.5f * u, col);
            for (int i = -1; i <= 1; i++) dot(c, px + i * 2f * u, cy + 3.8f * u - (i == 0 ? 0.9f : 0f) * u, 0.75f * u, col);
        }
        float ph = walk * 2f, crouch = touch;
        float bodyY = -9.5f * u + crouch * 2.2f * u - Math.abs(s(ph)) * 1.1f * u * (1f - crouch);
        c.save();
        c.translate(x, cy - 1f * u);
        int fur = 0xFFFFA94D, dark = 0xFFC9661C, light = 0xFFFFD39A;
        // tail with a little lag
        float lag = s(t * 3f) * 4f * u * (1f - crouch) - vel * 4f * u;
        path.reset(); path.moveTo(-8f * u, bodyY + 1.5f * u);
        path.cubicTo(-14f * u, bodyY, -14f * u + lag, bodyY - 8f * u - crouch * 5f * u, -10f * u + lag * 1.4f, bodyY - 13f * u - crouch * 6f * u);
        stroke(c, 3f * u, fur);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.6f * u); p.setColor(dark);
        for (int i = 0; i < 4; i++) { // legs with a knee
            float lx = (i < 2 ? -5.5f : 5.2f) * u + (i % 2) * 3f * u, sw = s(ph + i * 1.6f);
            c.drawLine(lx, bodyY + 3f * u, lx + sw * 2.4f * u, -2.2f * u + Math.max(0f, -sw) * 1.4f * u, p);
            c.drawLine(lx + sw * 2.4f * u, -2.2f * u + Math.max(0f, -sw) * 1.4f * u, lx + sw * 3f * u + 1f * u, 0f, p);
        }
        p.setStyle(Paint.Style.FILL);
        shade(new LinearGradient(0, bodyY - 6f * u, 0, bodyY + 6f * u, fur, mix(fur, dark, 0.4f), Shader.TileMode.CLAMP));
        rf.set(-9.5f * u, bodyY - 5.4f * u + crouch * 0.8f * u, 9.5f * u, bodyY + 5f * u); c.drawOval(rf, p); p.setShader(null);
        oval(c, 0.5f * u, bodyY + 2.6f * u, 6.5f * u, 2.2f * u, light);
        oval(c, -1f * u, bodyY - 4f * u, 6f * u, 1.1f * u, 0x55FFFFFF);
        for (int i = -1; i <= 1; i++) oval(c, i * 4f * u, bodyY - 4.2f * u, 0.9f * u, 1.7f * u, dark);
        float hx = 9.5f * u, hy = bodyY - 3.5f * u + crouch * 1.5f * u;
        path.reset(); path.moveTo(hx - 4.6f * u, hy - 2f * u); path.lineTo(hx - 3.6f * u, hy - 8.4f * u); path.lineTo(hx - 0.4f * u, hy - 4f * u); path.close();
        path.moveTo(hx + 0.4f * u, hy - 4f * u); path.lineTo(hx + 3.6f * u, hy - 8.4f * u); path.lineTo(hx + 4.6f * u, hy - 2f * u); path.close();
        p.setColor(fur); c.drawPath(path, p);
        path.reset(); path.moveTo(hx - 3.6f * u, hy - 3.4f * u); path.lineTo(hx - 3.2f * u, hy - 6.4f * u); path.lineTo(hx - 1.6f * u, hy - 4.2f * u); path.close();
        path.moveTo(hx + 1.6f * u, hy - 4.2f * u); path.lineTo(hx + 3.2f * u, hy - 6.4f * u); path.lineTo(hx + 3.6f * u, hy - 3.4f * u); path.close();
        p.setColor(0xFFFF9DB4); c.drawPath(path, p);
        ball(c, hx, hy, 5.3f * u, light, fur);
        boolean blink = frac(t / 3.4f) > 0.965f;
        float eyeH = (blink ? 0.25f : 1.5f + crouch * 0.5f) * u;
        for (int i = -1; i <= 1; i += 2) {
            oval(c, hx + i * 2.1f * u, hy - 0.6f * u, 1.25f * u, eyeH, 0xFF7CFF9E);
            oval(c, hx + i * 2.1f * u, hy - 0.6f * u, 0.45f * u, eyeH * 0.9f, 0xFF10261A);
            glow(c, hx + i * 2.1f * u, hy - 0.6f * u, 4f * u, 0xFF7CFF9E, 0.3f);
        }
        dot(c, hx, hy + 1.5f * u, 0.8f * u, 0xFFFF6F8F);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(0.6f * u); p.setColor(0xDDFFFFFF);
        for (int i = -1; i <= 1; i += 2) { c.drawLine(hx + i * 3f * u, hy + 1.3f * u, hx + i * 8.5f * u, hy + (0.1f + i * 0.5f) * u, p);
            c.drawLine(hx + i * 3f * u, hy + 2.1f * u, hx + i * 8f * u, hy + 3.4f * u, p); }
        p.setStyle(Paint.Style.FILL);
        c.restore();
    }

    // ---- 3 Anime: a sparkling slash with sakura -----------------------------------------------------

    private void anime(Canvas c, float l, float r, float cy, float x, float u) {
        line(c, l, r, cy, 1.8f * u, 0x30FFFFFF);
        float th = (2.4f + 1.8f * touch) * u;
        gradLine(c, l, Math.max(l + 1, x), cy, th, 0x44FF5FB4, 0xFFFF9BD6);
        gradLine(c, Math.max(l, x - 120f * u), Math.max(l + 1, x), cy, th * 0.45f, 0x00FFFFFF, 0xFFFFFFFF);
        bloom(c, l, Math.max(l + 1, x), cy, th * 0.8f, 0xFFFF5FB4, 0.45f);
        bloom(c, Math.max(l, x - 70f * u), Math.max(l + 1, x), cy, th * 0.7f, 0xFF59E6FF, 0.4f);
        float sp = Math.min(1f, vel * 2f + touch);
        for (int i = 0; i < 4; i++) { // speed lines
            float len = (10f + 30f * sp + i * 8f) * u, yy = cy + (i - 1.5f) * 4.2f * u;
            gradLine(c, x - len - 10f * u, x - 8f * u, yy, 0.8f * u, 0x00FFFFFF, alpha(0xFFFFFFFF, 0.25f + 0.75f * sp));
        }
        for (int i = 0; i < 12; i++) { // petals, turning in 3D as they fall
            float ph = frac(t * 0.3f + i * 0.0833f + hash(i) * 0.1f);
            float px = x - ph * 90f * u - 4f * u;
            if (px < l) continue;
            float py = cy - 6f * u + ph * 24f * u + s(t * 1.7f + i) * 4f * u;
            c.save(); c.translate(px, py); c.rotate(ph * 340f + i * 50f); c.scale(1f, 0.25f + 0.75f * Math.abs(s(t * 2.6f + i)));
            oval(c, 0, 0, 2.6f * u, 1.5f * u, alpha(0xFFFFB7D5, 1f - ph)); oval(c, 0.6f * u, 0, 1.3f * u, 0.7f * u, alpha(0xFFFFEAF3, 0.8f * (1f - ph)));
            c.restore();
        }
        glow(c, x, cy, (14f + 8f * touch) * u, 0xFFFF7AC8, 0.9f);
        // lens flare cross
        float fl = (16f + 12f * touch) * u;
        gradLine(c, x - fl, x + fl, cy, 0.9f * u, 0x00FFFFFF, 0xCCFFFFFF);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(0.9f * u); shade(new LinearGradient(x, cy - fl * 0.8f, x, cy + fl * 0.8f, new int[]{0, 0xCCFFFFFF, 0}, null, Shader.TileMode.CLAMP));
        c.drawLine(x, cy - fl * 0.8f, x, cy + fl * 0.8f, p); p.setShader(null); p.setStyle(Paint.Style.FILL);
        star(c, x, cy, (8f + 4f * touch) * u, t * (1.6f + vel * 3f), 0xFFFFFFFF);
        dot(c, x, cy, 2f * u, 0xFFFF5FB4);
        if (touch > 0.05f) {
            float k = frac(t * 1.4f);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.3f * u); p.setColor(alpha(0xFFFFFFFF, touch * (1f - k)));
            c.drawCircle(x, cy, (9f + 18f * k) * u, p); p.setStyle(Paint.Style.FILL);
            for (int i = 0; i < 6; i++) { float a = i * 1.0472f + t; sparkle(c, x + (float) Math.cos(a) * (10f + 14f * k) * u, cy + (float) Math.sin(a) * (10f + 14f * k) * u, 2f * u * (1f - k), 0xFFFFC2E2, touch * (1f - k)); }
        }
    }

    // ---- 4 Snail: a glossy shell and a wet trail ------------------------------------------------------

    private void snail(Canvas c, float l, float r, float cy, float x, float u) {
        line(c, l, r, cy, 1.4f * u, 0x26FFFFFF);
        if (x > l + 1) {
            gradLine(c, l, x, cy, 4.8f * u, 0x5590E070, 0xCC9BF07C);
            bloom(c, l, x, cy, 2f * u, 0xFFB8FF9A, 0.3f);
            gradLine(c, l, x, cy - 1.1f * u, 1.1f * u, 0x00FFFFFF, 0x99FFFFFF);
            for (int i = 0; i < 4; i++) { float bx = x - (14f + i * 22f) * u - frac(t * 0.2f + i * 0.25f) * 8f * u; if (bx > l) { ball(c, bx, cy - 3.2f * u - 1f * u * s(t + i), (1.1f + 0.3f * i % 2) * u, 0xDDFFFFFF, 0x77B8FF9A); } }
        }
        float cr = s(walk * 1.4f), len = (1f + 0.12f * cr) * (1f + 0.35f * touch);
        c.save(); c.translate(x, cy - 2f * u);
        path.reset(); path.moveTo(-10f * u * len, 0); path.quadTo(-3f * u, -5.5f * u, 8f * u * len, -3.5f * u);
        path.quadTo(14.5f * u * len, -9f * u, 11.5f * u * len, -12.5f * u); path.lineTo(9.6f * u * len, -11.4f * u);
        path.quadTo(10.8f * u * len, -7f * u, 6f * u, 0f); path.close();
        shade(new LinearGradient(0, -12f * u, 0, 1f * u, 0xFFF4E88F, 0xFFD6C25A, Shader.TileMode.CLAMP)); c.drawPath(path, p); p.setShader(null);
        oval(c, 1f * u, -0.8f * u, 11f * u * len, 1.4f * u, 0xFFC8B24A);
        float sx = -2f * u;
        glow(c, sx, -9f * u, 12f * u, 0xFFFFB066, 0.18f);
        ball(c, sx, -9f * u, 8.3f * u, 0xFFD99A5C, 0xFF7A4A24);
        path.reset();
        for (int i = 0; i <= 44; i++) { float a = i * 0.45f, rr = (0.4f + i * 0.17f) * u;
            float px = sx + (float) Math.cos(a) * rr, py = -9f * u + (float) Math.sin(a) * rr; if (i == 0) path.moveTo(px, py); else path.lineTo(px, py); }
        stroke(c, 1.2f * u, 0xFF5B3718);
        oval(c, sx - 3f * u, -13f * u, 3f * u, 1.3f * u, 0x66FFFFFF);
        for (int i = 0; i < 2; i++) {
            float bx = (9.8f + i * 2.4f) * u * len, wob = s(t * 3f + i * 1.7f) * 1.4f * u - vel * 3f * u;
            float tx = bx + 3f * u + wob, ty = -16.5f * u - 3.5f * u * touch;
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.2f * u); p.setColor(0xFFE9D77A);
            c.drawLine(bx, -10.5f * u, tx, ty, p); p.setStyle(Paint.Style.FILL);
            dot(c, tx, ty, 1.8f * u, 0xFFFFFFFF); dot(c, tx + 0.5f * u, ty, 0.85f * u, 0xFF1B1B1B);
        }
        c.restore();
        if (touch > 0.2f) for (int i = 0; i < 3; i++) gradLine(c, x - (32f + i * 5f) * u, x - 16f * u, cy - (3f + i * 3f) * u, 0.9f * u, 0x00FFFFFF, alpha(0xAAFFFFFF, touch));
    }

    // ---- 5 Cute: a bouncy mochi with sparkles ----------------------------------------------------------

    private void cute(Canvas c, float l, float r, float cy, float x, float u) {
        line(c, l, r, cy, 3.6f * u, 0x44FFC4E1);
        if (x > l + 1) { gradLine(c, l, x, cy, 3.6f * u, 0xFFFFA8D0, 0xFFFF6FAE); bloom(c, l, x, cy, 2f * u, 0xFFFF8FC1, 0.35f); }
        for (float px = l + 8f * u; px < x - 6f * u; px += 14f * u) heart(c, px, cy, 1.5f * u, 0xEEFFFFFF);
        for (int i = 0; i < 5; i++) { float sx = l + (x - l) * hash(i + 3); if (x > l + 10 * u) sparkle(c, sx, cy - 3f * u * hash(i), 1.6f * u, 0xFFFFE0F0, 0.5f + 0.5f * s(t * 3f + i * 2f)); }
        float cyc = frac(t * 1.45f);
        float jump = s(cyc * (float) Math.PI) * (9f + 5f * touch) * u;
        boolean landing = cyc > 0.9f || cyc < 0.07f;
        float sy = landing ? 0.8f : 1f + 0.1f * s(cyc * 6.28f), sx = 2f - sy;
        float by = cy - 8f * u - jump;
        float sh = 1f - Math.min(1f, jump / (22f * u));
        p.setColor(0x44000000); rf.set(x - 7f * u * sh, cy + 1.2f * u, x + 7f * u * sh, cy + 3f * u); c.drawOval(rf, p);
        glow(c, x, by, 16f * u, 0xFFFF8FC1, 0.5f);
        c.save(); c.translate(x, by + 8f * u); c.scale(sx, sy); c.translate(0, -8f * u);
        ball(c, 0, 0, 8.6f * u, 0xFFFFFFFF, 0xFFFFC2DC);
        dot(c, -4.8f * u, 2.2f * u, 1.9f * u, 0x88FF7FAE); dot(c, 4.8f * u, 2.2f * u, 1.9f * u, 0x88FF7FAE);
        if (touch > 0.5f) {
            path.reset(); path.moveTo(-4.4f * u, -1.6f * u); path.lineTo(-2.2f * u, -0.2f * u); path.lineTo(-4.4f * u, 1.1f * u);
            path.moveTo(4.4f * u, -1.6f * u); path.lineTo(2.2f * u, -0.2f * u); path.lineTo(4.4f * u, 1.1f * u);
            stroke(c, 1.1f * u, 0xFF5A3347); oval(c, 0, 3.2f * u, 1.2f * u, 1.6f * u, 0xFF5A3347);
        } else {
            dot(c, -3.2f * u, -0.8f * u, 1.2f * u, 0xFF5A3347); dot(c, 3.2f * u, -0.8f * u, 1.2f * u, 0xFF5A3347);
            dot(c, -2.8f * u, -1.3f * u, 0.4f * u, 0xFFFFFFFF); dot(c, 3.6f * u, -1.3f * u, 0.4f * u, 0xFFFFFFFF);
            path.reset(); rf.set(-1.9f * u, 0.4f * u, 1.9f * u, 3.4f * u); path.arcTo(rf, 20, 140); stroke(c, 1f * u, 0xFF5A3347);
        }
        c.restore();
        for (int i = 0; i < 4; i++) { float ph = frac(t * 0.55f + i * 0.25f);
            heart(c, x + (i - 1.5f) * 7f * u + s(t * 2f + i) * 2f * u, by - 10f * u - ph * 16f * u, 1.6f * u * (1f - ph * 0.4f), alpha(0xFFFF6FAE, 1f - ph)); }
    }

    // ---- 6 Liquid glass -----------------------------------------------------------------------------------

    private void glass(Canvas c, float l, float r, float cy, float x, float u) {
        float h = (5f + 1.5f * touch) * u;
        rf.set(l, cy - h / 2, r, cy + h / 2);
        p.setColor(0x30FFFFFF); c.drawRoundRect(rf, h, h, p);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(0.7f * u); p.setColor(0x44FFFFFF); c.drawRoundRect(rf, h, h, p); p.setStyle(Paint.Style.FILL);
        if (x > l + 1) {
            shade(new LinearGradient(l, cy, x, cy, 0x669FDFFF, 0xFFFFFFFF, Shader.TileMode.CLAMP));
            rf.set(l, cy - h / 2, x, cy + h / 2); c.drawRoundRect(rf, h, h, p); p.setShader(null);
            float sw = l + (x - l) * frac(t * 0.45f); // a shimmer sweeping through the filled part
            glow(c, sw, cy, 8f * u, 0xFFFFFFFF, 0.55f);
            glow(c, x - 8f * u, cy, 18f * u, 0xFF8FD8FF, 0.55f);
        }
        float k = Math.max(-0.15f, stretch);
        float rad = (9f + 3.5f * touch) * u, tail = k * 24f * u, squeeze = 1f - 0.2f * Math.min(1f, k), rr = rad * squeeze, bx = x - tail;
        glow(c, x, cy + rad * 0.9f, rad * 1.8f, 0xFF7FD0FF, 0.22f + 0.2f * touch);
        path.reset();
        path.moveTo(x, cy - rad);
        path.cubicTo(x - tail * 0.5f, cy - rr * 0.55f, bx + tail * 0.2f, cy - rr * 0.8f, bx, cy - rr * 0.8f);
        rf.set(bx - rr * 0.8f, cy - rr * 0.8f, bx + rr * 0.8f, cy + rr * 0.8f);
        path.arcTo(rf, 270f, -180f);
        path.cubicTo(bx + tail * 0.2f, cy + rr * 0.8f, x - tail * 0.5f, cy + rr * 0.55f, x, cy + rad);
        rf.set(x - rad, cy - rad, x + rad, cy + rad);
        path.arcTo(rf, 90f, -180f);
        path.close();
        p.setColor(0x26FFFFFF); c.drawPath(path, p);
        shade(new RadialGradient(x, cy - rad * 0.2f, rad * 1.3f, new int[]{0x05FFFFFF, 0x18BFE8FF, 0x55FFFFFF}, new float[]{0f, 0.7f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(x, cy, rad, p); p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.2f * u); p.setColor(0x55FF7AA0); c.drawCircle(x + 0.7f * u, cy, rad, p);   // a hint of colour split at the rim
        p.setColor(0x5566B8FF); c.drawCircle(x - 0.7f * u, cy, rad, p);
        p.setStrokeWidth(1.3f * u); p.setColor(0xBBFFFFFF); c.drawPath(path, p);
        p.setStrokeWidth(1.8f * u); p.setColor(0xDDFFFFFF);
        rf.set(x - rad * 0.68f, cy - rad * 0.68f, x + rad * 0.68f, cy + rad * 0.68f); c.drawArc(rf, 195f + s(t) * 14f, 55f, false, p);
        p.setStrokeWidth(0.9f * u); p.setColor(0x66FFFFFF); c.drawArc(rf, 25f + s(t) * 14f, 40f, false, p);
        p.setStyle(Paint.Style.FILL);
        dot(c, x + rad * 0.4f, cy + rad * 0.42f, 1.2f * u, 0xAAFFFFFF);
    }

    // ---- 7 Gaming: a glowing chomper and a ghost --------------------------------------------------------------

    private void gaming(Canvas c, float l, float r, float cy, float x, float u) {
        line(c, l, r, cy, 1.2f * u, 0x22FFFFFF);
        float step = 8.5f * u;
        for (float px = l + step; px < r; px += step) {
            if (px <= x + 7f * u) continue;
            boolean power = Math.round((px - l) / step) % 10 == 0;
            float pr = power ? (2.3f + 0.6f * s(t * 7f)) * u : 1f * u;
            glow(c, px, cy, pr * 3.2f, 0xFFFFC98A, power ? 0.8f : 0.45f);
            dot(c, px, cy, pr, 0xFFFFE9C8);
        }
        if (x > l + 1) bloom(c, Math.max(l, x - 40f * u), x, cy, 1f * u, 0xFFFFE02E, 0.35f);
        for (int i = 0; i < 7; i++) { float ph = frac(t * 2.2f + i / 7f); // crumbs of eaten pellets
            sparkle(c, x - 8f * u - ph * 22f * u, cy + (hash(i) - 0.5f) * 10f * u, 1.4f * u * (1f - ph), 0xFFFFE9A0, (1f - ph) * (0.4f + vel + touch)); }
        float mouth = (4f + 38f * Math.abs(s(t * 10f))) * (1f + 0.25f * touch);
        glow(c, x, cy, 15f * u, 0xFFFFD60A, 0.55f + 0.3f * touch);
        c.save(); c.translate(x, cy);
        rf.set(-8.5f * u, -8.5f * u, 8.5f * u, 8.5f * u);
        shade(new RadialGradient(-2f * u, -3f * u, 12f * u, 0xFFFFF27A, 0xFFFFB800, Shader.TileMode.CLAMP));
        c.drawArc(rf, mouth, 360f - 2f * mouth, true, p); p.setShader(null);
        dot(c, 0.5f * u, -4.4f * u, 1.1f * u, 0xFF222222); dot(c, 0.9f * u, -4.8f * u, 0.4f * u, 0xFFFFFFFF);
        c.restore();
        float gx = x - (32f - 13f * touch + 3f * s(t * 3f)) * u, gy = cy - 1f * u - 1.2f * u * s(t * 6f);
        if (gx > l + 6f * u) {
            int col = touch > 0.5f ? 0xFF4A6BFF : 0xFFFF4D6D;
            glow(c, gx, gy, 14f * u, col, 0.5f);
            c.save(); c.translate(gx, gy);
            path.reset(); path.moveTo(-6.5f * u, 5.5f * u); path.lineTo(-6.5f * u, -2f * u);
            rf.set(-6.5f * u, -8.5f * u, 6.5f * u, 4.5f * u); path.arcTo(rf, 180, 180); path.lineTo(6.5f * u, 5.5f * u);
            float w = s(t * 12f) * 0.9f * u;
            path.lineTo(3.6f * u, 3.4f * u + w); path.lineTo(1.2f * u, 5.5f * u); path.lineTo(-1.2f * u, 3.4f * u - w); path.lineTo(-3.6f * u, 5.5f * u); path.close();
            shade(new LinearGradient(0, -8f * u, 0, 6f * u, mix(col, 0xFFFFFFFF, 0.3f), col, Shader.TileMode.CLAMP)); c.drawPath(path, p); p.setShader(null);
            dot(c, -2.4f * u, -2.6f * u, 1.8f * u, 0xFFFFFFFF); dot(c, 2.4f * u, -2.6f * u, 1.8f * u, 0xFFFFFFFF);
            dot(c, -1.6f * u, -2.4f * u, 0.85f * u, 0xFF1B2A7A); dot(c, 3.2f * u, -2.4f * u, 0.85f * u, 0xFF1B2A7A);
            c.restore();
        }
        float cx = r - 2f * u;
        if (x < cx - 9f * u) { // a cherry waits at the end
            glow(c, cx, cy + 1f * u, 8f * u, 0xFFFF3B3B, 0.4f);
            ball(c, cx - 1.6f * u, cy + 2f * u, 2.6f * u, 0xFFFF7A7A, 0xFFD01C1C); ball(c, cx + 2.5f * u, cy + 2.8f * u, 2.6f * u, 0xFFFF7A7A, 0xFFD01C1C);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(0.9f * u); p.setColor(0xFF3FA34D);
            c.drawLine(cx - 1.6f * u, cy, cx + 1f * u, cy - 4.5f * u, p); c.drawLine(cx + 2.5f * u, cy + 0.6f * u, cx + 1f * u, cy - 4.5f * u, p); p.setStyle(Paint.Style.FILL);
        }
    }

    // ---- 8 Rocket ---------------------------------------------------------------------------------------------------

    private void rocket(Canvas c, float l, float r, float cy, float x, float u) {
        for (int i = 0; i < 34; i++) { // stars drifting by
            float sx = l + (r - l) * hash(i + 9), sp = 0.4f + hash(i) * 0.9f;
            float fx = l + frac((sx - l) / (r - l) - t * 0.02f * sp) * (r - l);
            if (fx > x + 16f * u) dot(c, fx, cy + (hash(i + 50) - 0.5f) * 14f * u, (0.4f + 0.7f * hash(i + 70)) * u, alpha(0xFFFFFFFF, 0.25f + 0.45f * (0.5f + 0.5f * s(t * 2f + i))));
        }
        float fl = (16f + 12f * touch + 16f * Math.min(1f, vel)) * u * (0.9f + 0.1f * s(t * 31f));
        gradLine(c, Math.max(l, x - 110f * u), Math.max(l + 1, x - 10f * u), cy, 1.6f * u, 0x00FF6A1F, 0xAAFF9A3C);
        for (int i = 0; i < 9; i++) { float ph = frac(t * 1.0f + i / 9f); // turbulent smoke
            float px = x - 14f * u - ph * 70f * u; if (px < l) continue;
            float py = cy + s(i * 2.3f + t * 2f) * (1f + 3f * ph) * u;
            dot(c, px, py, (1.3f + 2.8f * ph) * u, alpha(0xFFC4CAD8, 0.4f * (1f - ph)));
            glow(c, px, py, (2f + 3f * ph) * u * 1.6f, 0xFFFF8A2E, 0.35f * (1f - ph) * (1f - ph)); }
        c.save(); c.translate(x, cy + s(t * 27f) * 0.3f * u * (1f + touch * 2f));
        glow(c, -12f * u, 0, fl * 0.9f, 0xFFFF7A1A, 0.8f);
        path.reset(); path.moveTo(-9f * u, -3.2f * u); path.quadTo(-9f * u - fl * 0.6f, -1.5f * u, -9f * u - fl, 0); path.quadTo(-9f * u - fl * 0.6f, 1.5f * u, -9f * u, 3.2f * u); path.close();
        shade(new LinearGradient(-9f * u, 0, -9f * u - fl, 0, 0xFFFFD36A, 0x00FF5A1A, Shader.TileMode.CLAMP)); c.drawPath(path, p); p.setShader(null);
        path.reset(); path.moveTo(-9f * u, -1.7f * u); path.lineTo(-9f * u - fl * 0.55f, 0); path.lineTo(-9f * u, 1.7f * u); path.close();
        p.setColor(0xFFFFFBE0); c.drawPath(path, p);
        path.reset(); path.moveTo(-4f * u, -4.2f * u); path.lineTo(-10.5f * u, -9.5f * u); path.lineTo(-10f * u, -3.5f * u); path.close();
        path.moveTo(-4f * u, 4.2f * u); path.lineTo(-10.5f * u, 9.5f * u); path.lineTo(-10f * u, 3.5f * u); path.close();
        shade(new LinearGradient(0, -9f * u, 0, 9f * u, 0xFFFF6B7A, 0xFFB8222F, Shader.TileMode.CLAMP)); c.drawPath(path, p); p.setShader(null);
        shade(new LinearGradient(0, -5f * u, 0, 5f * u, 0xFFFFFFFF, 0xFFB7C0DA, Shader.TileMode.CLAMP));
        rf.set(-10f * u, -4.8f * u, 8f * u, 4.8f * u); c.drawOval(rf, p); p.setShader(null);
        path.reset(); path.moveTo(5f * u, -4.2f * u); path.quadTo(14f * u, -2f * u, 15f * u, 0); path.quadTo(14f * u, 2f * u, 5f * u, 4.2f * u); path.close();
        shade(new LinearGradient(0, -4f * u, 0, 4f * u, 0xFFFF7A86, 0xFFC02634, Shader.TileMode.CLAMP)); c.drawPath(path, p); p.setShader(null);
        p.setColor(0xFFDDE3F5); rf.set(-9f * u, -0.5f * u, 6f * u, 0.5f * u); c.drawRect(rf, p);
        dot(c, -0.5f * u, -0.2f * u, 2.9f * u, 0xFF2B4A8C); ball(c, -0.5f * u, -0.2f * u, 2.4f * u, 0xFF8FC8FF, 0xFF2F6FE0);
        oval(c, -1.4f * u, -1.2f * u, 0.9f * u, 0.5f * u, 0xAAFFFFFF);
        c.restore();
    }

    // ---- 9 Fish: a koi gliding through ripples -------------------------------------------------------------------------

    private void fish(Canvas c, float l, float r, float cy, float x, float u) {
        for (int i = 0; i < 2; i++) { float ph = frac(t * 0.5f + i * 0.5f); // ripples around the koi
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1f * u); p.setColor(alpha(0xAAFFFFFF, (1f - ph) * 0.6f));
            rf.set(x - (6f + 22f * ph) * u, cy - (2f + 5f * ph) * u, x + (6f + 22f * ph) * u, cy + (2f + 5f * ph) * u); c.drawOval(rf, p); p.setStyle(Paint.Style.FILL); }
        for (int pass = 0; pass < 2; pass++) {
            float end = pass == 0 ? r : x;
            if (end <= l) continue;
            path.reset(); boolean first = true;
            for (float px = l; px <= end; px += 3f * u) {
                float py = cy + 6f * u + s(px / (7f * u) - t * (2.5f + pass)) * (1f + 0.5f * touch) * u;
                if (first) { path.moveTo(px, py); first = false; } else path.lineTo(px, py);
            }
            stroke(c, (pass == 0 ? 1.6f : 2.2f) * u, pass == 0 ? 0x40BFEFFF : 0xCC4FD8F0);
        }
        // the koi: a chain of body points following the head with a lag, drawn as one smooth shape
        final int n = 11;
        float[] bx = new float[n], by = new float[n], bw = new float[n];
        float amp = (1.6f + 1.2f * touch + 1.2f * Math.min(1f, vel * 3f)) * u, sp = 5.2f + 2.5f * touch;
        float len = 24f * u * (1f + 0.15f * touch);
        for (int i = 0; i < n; i++) {
            float k = i / (float) (n - 1);
            bx[i] = x - k * len;
            by[i] = cy + s(t * sp - k * 3.4f) * amp * (0.25f + 1.4f * k * k);
            bw[i] = (float) Math.sin(Math.min(1f, 0.18f + k * 1.1f) * Math.PI * 0.62f) * 4.8f * u * (1f - 0.55f * k * k);
        }
        float tx = bx[n - 1], ty = by[n - 1], tw = s(t * sp - 3.4f - 0.6f) * 22f;
        c.save(); c.translate(tx, ty); c.rotate(tw * 0.6f); // tail fin
        path.reset(); path.moveTo(2f * u, 0); path.quadTo(-6f * u, -8f * u, -13f * u, -6f * u); path.quadTo(-8f * u, 0, -13f * u, 6f * u); path.quadTo(-6f * u, 8f * u, 2f * u, 0); path.close();
        shade(new LinearGradient(2f * u, 0, -13f * u, 0, 0xFFFF7A2E, 0x55FFC08A, Shader.TileMode.CLAMP)); c.drawPath(path, p); p.setShader(null);
        c.restore();
        for (int side = -1; side <= 1; side += 2) { // pectoral fins
            float fx = bx[2], fy = by[2], fa = side * (28f + 14f * s(t * 4f + side));
            c.save(); c.translate(fx, fy); c.rotate(fa);
            oval(c, -3f * u, side * 2.8f * u, 4.8f * u, 1.6f * u, 0xBBFF9A5C); c.restore();
        }
        path.reset(); path.moveTo(bx[0] + 4f * u, by[0]);
        for (int i = 0; i < n; i++) path.lineTo(bx[i], by[i] - bw[i]);
        for (int i = n - 1; i >= 0; i--) path.lineTo(bx[i], by[i] + bw[i]);
        path.close();
        shade(new LinearGradient(0, cy - 6f * u, 0, cy + 6f * u, 0xFFFF9A4D, 0xFFE8501A, Shader.TileMode.CLAMP)); c.drawPath(path, p); p.setShader(null);
        for (int i = 2; i < n - 3; i += 3) oval(c, bx[i], by[i] - bw[i] * 0.25f, 2.6f * u, bw[i] * 0.6f, 0xEEFFFFFF); // white patches
        oval(c, bx[1], by[1] - bw[1] * 0.55f, 5f * u, 0.9f * u, 0x66FFFFFF);
        dot(c, x - 0.4f * u, by[0] - 1.6f * u, 1.1f * u, 0xFF171717); dot(c, x - 0.1f * u, by[0] - 2f * u, 0.4f * u, 0xFFFFFFFF);
        for (int i = 0; i < 6; i++) { float ph = frac(t * (0.55f + 0.25f * touch) + i / 6f); // bubbles
            ball(c, x + 3f * u + s(i * 3f + t * 2f) * 2.5f * u, cy - 4f * u - ph * 20f * u, (0.6f + 0.9f * hash(i)) * u * (1f - ph * 0.3f), alpha(0xFFFFFFFF, 0.75f * (1f - ph)), alpha(0xFFBFEFFF, 0.2f * (1f - ph))); }
    }

    // ---- 10 Aurora ---------------------------------------------------------------------------------------------------------

    private void aurora(Canvas c, float l, float r, float cy, float x, float u) {
        line(c, l, r, cy, 1.3f * u, 0x2EFFFFFF);
        if (x > l + 2) {
            int[] cols = {0xFF38FFA8, 0xFF38B6FF, 0xFFB26BFF};
            for (int b = 0; b < 3; b++) { // curtains
                float hmax = (9f + 7f * touch + b * 2f) * u;
                path.reset(); path.moveTo(l, cy);
                for (float px = l; px <= x; px += 2.5f * u) {
                    float fade = Math.min(1f, (px - l) / (26f * u)) * Math.min(1f, 0.4f + (x - px) / (30f * u));
                    float hh = (0.55f + 0.45f * s(px / (10f * u) + t * (0.9f + b * 0.35f) + b * 2.1f)) * (0.7f + 0.3f * s(px / (4.2f * u) - t * 1.6f + b)) * hmax * fade;
                    path.lineTo(px, cy - hh);
                }
                path.lineTo(x, cy); path.close();
                add.setShader(new LinearGradient(0, cy, 0, cy - hmax, alpha(cols[b], 0.75f), 0, Shader.TileMode.CLAMP));
                c.drawPath(path, add); add.setShader(null);
            }
            bloom(c, l, x, cy, 1.4f * u, 0xFF7CFFD0, 0.7f);
        }
        glow(c, x, cy, (13f + 7f * touch) * u, 0xFF6BFFD0, 0.9f);
        glow(c, x, cy, 7f * u, 0xFFFFFFFF, 0.8f);
        dot(c, x, cy, 3f * u, 0xFFFFFFFF);
        int sp = touch > 0.05f ? 11 : 5;
        for (int i = 0; i < sp; i++) { float ph = frac(t * 0.8f + i * 0.17f + hash(i) * 0.3f);
            sparkle(c, x + (hash(i + 5) - 0.5f) * 26f * u, cy - 4f * u - ph * 22f * u * (0.5f + touch), (0.8f + 1.6f * hash(i)) * u * (1f - ph), 0xFFBFFFEA, (1f - ph) * (0.35f + 0.65f * touch)); }
        for (int i = 0; i < 18; i++) { // twinkling stars over the unplayed part
            float sx = l + (r - l) * hash(i + 80);
            if (sx > x + 8f * u) dot(c, sx, cy - 7f * u * hash(i + 99) + 2f * u, 0.5f * u, alpha(0xFFFFFFFF, 0.2f + 0.5f * (0.5f + 0.5f * s(t * 2f + i))));
        }
    }

    // ---- 11 Heartbeat ---------------------------------------------------------------------------------------------------------

    private float ecg(float k) { // one beat in 0..1
        if (k < 0.12f) return 0.12f * s(k / 0.12f * (float) Math.PI);
        if (k > 0.30f && k < 0.36f) return -0.25f * s((k - 0.30f) / 0.06f * (float) Math.PI);
        if (k >= 0.36f && k < 0.43f) return s((k - 0.36f) / 0.07f * (float) Math.PI);
        if (k >= 0.43f && k < 0.50f) return -0.45f * s((k - 0.43f) / 0.07f * (float) Math.PI);
        if (k >= 0.62f && k < 0.82f) return 0.22f * s((k - 0.62f) / 0.2f * (float) Math.PI);
        return 0f;
    }

    private void heartbeat(Canvas c, float l, float r, float cy, float x, float u) {
        float rate = 1.1f + 0.5f * touch;
        float beat = frac(t * rate), lub = (float) Math.exp(-beat * 9f), dub = (float) Math.exp(-Math.abs(beat - 0.28f) * 14f) * 0.6f, pulse = Math.max(lub, dub);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1f * u); p.setColor(0x33FF8FA3);
        p.setPathEffect(new android.graphics.DashPathEffect(new float[]{3f * u, 3.5f * u}, 0)); c.drawLine(x, cy, r, cy, p);
        p.setPathEffect(null); p.setStyle(Paint.Style.FILL);
        float beatLen = 48f * u, amp = (9f + 5f * pulse + 4f * touch) * u;
        if (x > l + 2) {
            path.reset();
            float scroll = t * 20f * u;
            for (float px = l; px <= x; px += 1.4f * u) {
                float k = frac((px - l - scroll) / beatLen);
                float py = cy - ecg(k) * amp;
                if (px == l) path.moveTo(px, py); else path.lineTo(px, py);
            }
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(5f * u); shade(new LinearGradient(Math.max(l, x - 120f * u), 0, x, 0, 0x00FF3B6B, 0x66FF2E63, Shader.TileMode.CLAMP));
            c.drawPath(path, p); // soft halo under the line
            p.setStrokeWidth(1.9f * u); shade(new LinearGradient(Math.max(l, x - 120f * u), 0, x, 0, 0x33FF5A7E, 0xFFFF6B8A, Shader.TileMode.CLAMP));
            c.drawPath(path, p); p.setShader(null); p.setStyle(Paint.Style.FILL);
        }
        glow(c, x, cy, (11f + 10f * pulse) * u, 0xFFFF2E63, 0.9f);
        for (int i = 0; i < 2; i++) { float k = frac(beat + i * 0.16f); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.1f * u);
            p.setColor(alpha(0xFFFF6B8A, (1f - k) * (i == 0 ? 1f : 0.5f))); c.drawCircle(x, cy, (5f + 17f * k) * u, p); p.setStyle(Paint.Style.FILL); }
        float hr = (4.6f + 2.2f * pulse + touch) * u;
        heart(c, x, cy - 0.4f * u, hr, 0xFFFFFFFF);
        heart(c, x, cy - 0.4f * u, hr * 0.7f, 0xFFFF4D74);
    }

    // ---- 12 Comet ---------------------------------------------------------------------------------------------------------------

    private void comet(Canvas c, float l, float r, float cy, float x, float u) {
        line(c, l, r, cy, 1.2f * u, 0x30FFFFFF);
        float tail = (52f + 44f * Math.min(1f, vel) + 34f * touch) * u, x0 = Math.max(l, x - tail);
        if (x - x0 > 1) {
            for (int k = 0; k < 2; k++) { // an ion tail and a dust tail, curving a little
                float wv = (k == 0 ? 3.4f : 5.4f) * u, bend = (k == 0 ? -1f : 1f) * (4f + 3f * s(t * 1.3f)) * u;
                path.reset(); path.moveTo(x0, cy + bend); path.quadTo((x0 + x) * 0.5f, cy + bend * 0.5f - wv * 0.4f, x, cy - wv); path.lineTo(x, cy + wv); path.quadTo((x0 + x) * 0.5f, cy + bend * 0.5f + wv * 0.4f, x0, cy + bend); path.close();
                add.setShader(new LinearGradient(x0, 0, x, 0, 0, k == 0 ? 0xCC59D8FF : 0x88B26BFF, Shader.TileMode.CLAMP));
                c.drawPath(path, add); add.setShader(null);
            }
        }
        for (int i = 0; i < 22; i++) {
            float ph = frac(t * 0.8f + i / 22f), d = ph * tail * 0.95f, px = x - d - 3f * u;
            if (px < l) continue;
            float py = cy + s(i * 2.3f + t * 4f) * (1.5f + 6f * ph) * u + (hash(i) - 0.5f) * 4f * u * ph;
            glow(c, px, py, (1.6f + 1.4f * (1f - ph)) * u * 1.8f, i % 2 == 0 ? 0xFF8FE9FF : 0xFFD9A8FF, 0.7f * (1f - ph));
        }
        glow(c, x, cy, (16f + 6f * touch) * u, 0xFF59D8FF, 0.95f);
        glow(c, x, cy, 8f * u, 0xFFFFFFFF, 0.9f);
        ball(c, x, cy, (4.2f + 1.2f * touch) * u, 0xFFFFFFFF, 0xFFBFEFFF);
        float fl = (11f + 9f * touch) * u;
        gradLine(c, x - fl, x + fl, cy, 0.9f * u, 0x00FFFFFF, 0xDDFFFFFF);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(0.9f * u); shade(new LinearGradient(x, cy - fl * 0.8f, x, cy + fl * 0.8f, new int[]{0, 0xDDFFFFFF, 0}, null, Shader.TileMode.CLAMP));
        c.drawLine(x, cy - fl * 0.8f, x, cy + fl * 0.8f, p); p.setShader(null); p.setStyle(Paint.Style.FILL);
        if (touch > 0.05f) { p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1f * u); p.setColor(alpha(0xFF8FE9FF, touch * (1f - frac(t * 1.5f)))); c.drawCircle(x, cy, (7f + 16f * frac(t * 1.5f)) * u, p); p.setStyle(Paint.Style.FILL); }
    }
}
