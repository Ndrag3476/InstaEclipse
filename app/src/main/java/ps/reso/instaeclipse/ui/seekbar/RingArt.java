package ps.reso.instaeclipse.ui.seekbar;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;

/**
 * The Characters design on an unseen story ring. The ring becomes a glossy tube in the design's
 * colours, lit from the top left (a soft shadow under it, a rolled highlight along it, a bright
 * glint), and a little pearl rides around it: it speeds up and slows down, stretches when it is
 * fast and squashes with a wobble when it brakes, and leaves a fading light trail on the tube.
 * The colours slowly turn the other way. One instance per ring; drawing is cheap, the shaders are
 * made once per size and only moved with a matrix.
 */
public final class RingArt {

    private static final int GLOW = 0, THREAD = 1, INK = 2, BLADE = 3;
    private static final long LAP_MS = 5200;
    private static final float BEAD = 0.58f;              // drop half-width against the tube width              // one ride around the ring
    private static final float LIGHT_X = -0.62f, LIGHT_Y = -0.78f;  // light comes from the top left

    private final int style, look;
    private final int[] cols;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix m = new Matrix();
    private final RectF rf = new RectF();
    private final android.graphics.Path drop = new android.graphics.Path();
    private final float seed;

    // Shaders, made for one ring size.
    private float madeR = -1f, madeW;
    private SweepGradient body, light, trail, blade;
    private RadialGradient tube, shadow, pearl;
    private DashPathEffect stitches;

    // Motion state.
    private long last;
    private float stretch, stretchV, lastSpeed;

    public RingArt(int style, int seed) {
        this.style = style;
        this.seed = (seed & 0xFFFF) / 65535f;
        switch (style) {
            case 13: case 14: case 4: look = THREAD; break;
            case 15: case 9: look = INK; break;
            case 16: case 3: case 17: look = BLADE; break;
            default: look = GLOW;
        }
        int[] pal = StoryBarArt.palette(style);
        int a = pal[0], b = pal[1];
        if (look == INK) {                     // ink is near black: lift it so the shading still reads
            a = mix(a, 0xFF7A3FD0, 0.35f);
            b = mix(b, 0xFF2A1840, 0.2f);
        }
        if (look != INK) {
            a = vivid(a);
            b = vivid(b);
        }
        float[] hsv = new float[3];
        Color.colorToHSV(mix(a, b, 0.5f), hsv);
        hsv[0] = (hsv[0] + 35f) % 360f;
        hsv[1] = Math.min(1f, hsv[1] * 1.1f);
        cols = new int[]{a, b, Color.HSVToColor(hsv)};
    }

    public int style() {
        return style;
    }

    /**
     * Draws the ring into {@code ring} (Instagram's centre line box for a stroke of {@code stroke}).
     * {@code now} drives the motion; pass a fixed time for a still frame.
     */
    public void draw(Canvas c, RectF ring, float stroke, long now, boolean moving) {
        float cx = ring.centerX(), cy = ring.centerY();
        float w = stroke * 1.3f;                 // a little fuller than Instagram's line, so it reads round
        float bead = w * BEAD;
        // Outer edge where Instagram's is; the extra width goes inwards, under the avatar's edge.
        float r = Math.min(ring.width(), ring.height()) / 2f + stroke / 2f - w / 2f - 0.5f;
        if (r <= w) return;
        if (Math.abs(r - madeR) > 0.5f || Math.abs(w - madeW) > 0.5f) make(r, w);

        float t = ((now + (long) (seed * LAP_MS)) % (LAP_MS * 60)) / (float) LAP_MS;
        float dt = last == 0 || !moving ? 0f : Math.min(0.1f, (now - last) / 1000f);
        last = now;

        // 1. Soft shadow under the tube, a little lower than it.
        m.setScale(1f, 1f);
        m.postTranslate(cx, cy + w * 0.45f);
        shadow.setLocalMatrix(m);
        shade(shadow);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(w * 2.1f);
        c.drawCircle(cx, cy + w * 0.45f, r, p);

        // 2. The tube: colours turning slowly backwards.
        p.setStrokeWidth(w);
        m.setRotate(-t * 70f, cx, cy);
        m.preTranslate(cx, cy);
        body.setLocalMatrix(m);
        shade(body);
        c.drawCircle(cx, cy, r, p);
        if (look == BLADE) {
            m.setRotate(t * 40f, cx, cy);
            m.preTranslate(cx, cy);
            blade.setLocalMatrix(m);
            shade(blade);
            c.drawCircle(cx, cy, r, p);
        }
        // Round across the tube (dark edges, a rolled highlight), then light from the top left.
        m.setTranslate(cx, cy);
        tube.setLocalMatrix(m);
        shade(tube);
        c.drawCircle(cx, cy, r, p);
        light.setLocalMatrix(m);
        shade(light);
        c.drawCircle(cx, cy, r, p);

        if (look == THREAD) {                    // stitches running along the tube
            p.setShader(null);
            p.setColor(0x66FFFFFF);
            p.setStrokeWidth(Math.max(1f, w * 0.2f));
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setPathEffect(stitches);
            c.save();
            c.rotate(-t * 70f, cx, cy);
            c.drawCircle(cx, cy, r - w * 0.12f, p);
            c.restore();
            p.setPathEffect(null);
            p.setStrokeCap(Paint.Cap.BUTT);
        }

        // 3. Glint: a short bright stroke on the lit side, breathing a little.
        float breathe = 0.75f + 0.25f * (float) Math.sin(t * Math.PI * 2 * 0.6);
        p.setShader(null);
        p.setColor(Color.argb((int) (200 * breathe), 255, 255, 255));
        p.setStrokeWidth(Math.max(1f, w * 0.22f));
        p.setStrokeCap(Paint.Cap.ROUND);
        float gr = r - w * 0.18f;
        rf.set(cx - gr, cy - gr, cx + gr, cy + gr);
        c.drawArc(rf, 208f, 26f, false, p);
        p.setStrokeWidth(Math.max(1f, w * 0.14f));
        p.setColor(Color.argb((int) (120 * breathe), 255, 255, 255));
        c.drawArc(rf, 242f, 7f, false, p);
        p.setStrokeCap(Paint.Cap.BUTT);

        // 4. The pearl: eased ride (fast, then a slow glide), position on the ring.
        float lap = t % 1f;
        float ang = (float) (Math.PI * 2 * (lap + 0.14 * Math.sin(Math.PI * 2 * lap))) - (float) Math.PI / 2f;
        float speed = 1f + 0.88f * (float) Math.cos(Math.PI * 2 * lap);       // 0.12 .. 1.88
        // Squash and stretch on a spring: it stretches as it rushes and wobbles round when it brakes.
        if (dt > 0f) {
            float target = (speed - 1f) * 0.5f;
            float accel = (speed - lastSpeed) / dt;
            stretchV += ((target - stretch) * 120f - stretchV * 9f - accel * 0.05f) * dt;
            stretch += stretchV * dt;
            stretch = Math.max(-0.35f, Math.min(0.6f, stretch));
        } else if (!moving) {
            stretch = 0f;
            stretchV = 0f;
        }
        lastSpeed = speed;
        float px = cx + r * (float) Math.cos(ang), py = cy + r * (float) Math.sin(ang);
        float deg = (float) Math.toDegrees(ang) + 90f;           // direction of travel

        // Light trail behind it, longer when it is fast.
        float tail = 40f + 95f * (speed / 1.88f);
        float f = tail / 360f;
        if (Math.abs(f - trailF) > 0.03f) {
            trailF = f;
            trail = new SweepGradient(0f, 0f,
                    new int[]{0x00FFFFFF, withAlpha(mix(cols[1], 0xFFFFFFFF, 0.7f), 0xE8), 0x00FFFFFF, 0x00FFFFFF},
                    new float[]{0f, f, Math.min(1f, f + 0.002f), 1f});
        }
        m.setRotate(deg - 90f - tail, cx, cy);
        m.preTranslate(cx, cy);
        trail.setLocalMatrix(m);
        shade(trail);
        p.setStrokeWidth(w * 0.8f);
        p.setStrokeCap(Paint.Cap.ROUND);
        rf.set(cx - r, cy - r, cx + r, cy + r);
        c.drawArc(rf, deg - 90f - tail, tail, false, p);
        p.setStrokeCap(Paint.Cap.BUTT);

        // The drop: a round head and a tail that grows when it rushes and pulls in, bulging a little,
        // when it brakes. It rides inside the tube, so the avatar on top never hides it.
        float h = bead * (1f + 0.4f * Math.max(0f, -stretch));
        float len = h * Math.max(1.05f, 1.7f + (stretch > 0f ? 3.4f : 1.8f) * stretch);
        float fx = len - h;                                       // centre of the round head
        drop.reset();
        drop.moveTo(-len, 0f);
        drop.cubicTo(-len * 0.35f, -h * 0.35f, fx - h * 0.7f, -h, fx, -h);
        rf.set(fx - h, -h, fx + h, h);
        drop.arcTo(rf, -90f, 180f, false);
        drop.cubicTo(fx - h * 0.7f, h, -len * 0.35f, h * 0.35f, -len, 0f);
        drop.close();
        // The light stays at the top left of the screen while the drop turns: undo the turn for it.
        double rad = Math.toRadians(-deg);
        float lx = (float) (LIGHT_X * Math.cos(rad) - LIGHT_Y * Math.sin(rad));
        float ly = (float) (LIGHT_X * Math.sin(rad) + LIGHT_Y * Math.cos(rad));

        p.setStyle(Paint.Style.FILL);
        c.save();
        c.translate(px, py);
        c.rotate(deg);
        // Soft shadow on the tube, away from the light.
        p.setShader(null);
        p.setColor(0x38000000);
        c.save();
        c.translate(-lx * w * 0.3f, -ly * w * 0.3f);
        c.drawPath(drop, p);
        c.restore();
        // Body: lit near the head on the light side, deep colour in the tail.
        m.setScale(Math.max(1f, len / h * 0.7f), 1f);
        m.postTranslate(fx * 0.5f + lx * h * 0.45f, ly * h * 0.45f);
        pearl.setLocalMatrix(m);
        shade(pearl);
        c.drawPath(drop, p);
        // A thin darker rim, so it reads as glass and not a flat sticker.
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, h * 0.14f));
        p.setColor(0x40000000);
        c.drawPath(drop, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xF0FFFFFF);                     // specular glint on the head
        c.drawCircle(fx + lx * h * 0.42f, ly * h * 0.42f, h * 0.3f, p);
        p.setColor(0x60FFFFFF);                     // bounce light from the tube on the far side
        c.drawCircle(fx - lx * h * 0.5f, -ly * h * 0.5f, h * 0.16f, p);
        c.restore();
        p.setStyle(Paint.Style.STROKE);
    }

    private float trailF = -1f;

    private void make(float r, float w) {
        madeR = r;
        madeW = w;
        int a = cols[0], b = cols[1], c3 = cols[2];
        body = new SweepGradient(0f, 0f, new int[]{a, c3, b, mix(a, b, 0.5f), a}, new float[]{0f, 0.3f, 0.55f, 0.8f, 1f});
        blade = new SweepGradient(0f, 0f,
                new int[]{0x00FFFFFF, 0x90FFFFFF, 0x00FFFFFF, 0x00FFFFFF, 0x70FFFFFF, 0x00FFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.04f, 0.08f, 0.5f, 0.53f, 0.57f, 1f});
        float ri = (r - w / 2f), ro = r + w / 2f;
        float ki = ri / ro;
        tube = new RadialGradient(0f, 0f, ro,
                new int[]{0x40000000, 0x40000000, 0x00000000, 0x99FFFFFF, 0x00FFFFFF, 0x18000000, 0x58000000},
                new float[]{0f, ki, ki + (1f - ki) * 0.12f, ki + (1f - ki) * 0.32f, ki + (1f - ki) * 0.55f, ki + (1f - ki) * 0.82f, 1f},
                Shader.TileMode.CLAMP);
        // Angles: 0 is to the right, going clockwise. Lit at the top left (225), dark at the bottom right (45).
        light = new SweepGradient(0f, 0f,
                new int[]{0x14000000, 0x30000000, 0x08000000, 0x00FFFFFF, 0x66FFFFFF, 0x00FFFFFF, 0x14000000},
                new float[]{0f, 0.125f, 0.3f, 0.45f, 0.625f, 0.8f, 1f});
        float sw = w * 2.1f;
        float so = r + sw / 2f, si = Math.max(0f, r - sw / 2f);
        shadow = new RadialGradient(0f, 0f, so,
                new int[]{0x00000000, 0x00000000, 0x38000000, 0x00000000},
                new float[]{0f, si / so, r / so, 1f}, Shader.TileMode.CLAMP);
        float bead = w * BEAD;
        pearl = new RadialGradient(0f, 0f, bead * 1.55f,
                new int[]{mix(b, 0xFFFFFFFF, 0.85f), mix(b, 0xFFFFFFFF, 0.4f), b, mix(a, 0xFF000000, 0.2f)},
                new float[]{0f, 0.3f, 0.65f, 1f}, Shader.TileMode.CLAMP);
        stitches = new DashPathEffect(new float[]{w * 0.9f, w * 0.8f}, 0f);
        trailF = -1f;
        trail = new SweepGradient(0f, 0f, 0x00FFFFFF, 0x00FFFFFF);
    }

    /** A shader at full strength: the paint's colour alpha would fade it. */
    private void shade(Shader s) {
        p.setColor(0xFF000000);
        p.setShader(s);
    }

    /** Rich and bright, so the shading reads on dark and light screens alike. */
    private static int vivid(int c) {
        float[] hsv = new float[3];
        Color.colorToHSV(c, hsv);
        if (hsv[1] > 0.15f) hsv[1] = Math.min(1f, hsv[1] * 1.15f + 0.05f);
        hsv[2] = Math.max(hsv[2], 0.9f);
        return Color.HSVToColor(hsv);
    }

    private static int mix(int a, int b, float k) {
        return Color.argb(
                Math.round(Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * k),
                Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * k),
                Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * k),
                Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k));
    }

    private static int withAlpha(int c, int a) {
        return (c & 0x00FFFFFF) | (a << 24);
    }
}
