package ps.reso.instaeclipse.mods.ui;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.os.Build;

/**
 * How the glass is drawn, shared by the tab bar in Instagram and the preview in the settings.
 *
 * Two styles:
 *  - Frosted: a strong blur under a tinted pill.
 *  - Liquid: the glass stays clear (a light blur only), a lens at the edges bends what is behind
 *    it with a touch of colour split, and a bright rim catches the light. The lens is an AGSL
 *    shader (Android 13+); without it the liquid style keeps a little more blur and tint so the
 *    icons stay readable.
 */
public final class GlassLook {
    private GlassLook() {}

    /** Set once the lens failed on this phone: the liquid style then draws without it. */
    public static volatile boolean broken;

    /** Content recorded around the glass for the lens to pull in (at least the bend). */
    public static final float MARGIN_DP = 24f;

    public static boolean lensAvailable() {
        return Build.VERSION.SDK_INT >= 33 && !broken;
    }

    /** Blur under the glass, in dp. */
    public static float blurDp(boolean liquid) {
        if (!liquid) return 20f;
        return lensAvailable() ? 2.5f : 6f; // a touch of blur, so it reads as glass, not a hole
    }

    /** How opaque the tint over the blurred content is (0..1 of the bar colour). */
    public static float tint(boolean liquid, boolean dark, boolean blurred) {
        if (!blurred) return liquid ? 0.62f : 0.86f; // nothing behind: keep the icons readable
        if (!liquid) return dark ? 0.55f : 0.68f;
        if (lensAvailable()) return dark ? 0.16f : 0.20f;
        return dark ? 0.30f : 0.36f;
    }

    /**
     * The liquid lens, modelled on how iOS draws its glass: the edge is a thick rounded rim
     * (a circular profile, steep at the very edge) that magnifies and bends what is behind it
     * inwards, with the colours splitting a little more at the edge. Colours behind the glass are
     * a little more vivid, a thin bright line runs along the rim (brighter where it faces the
     * light, top left, and on the opposite side) and a soft glow sits just inside it.
     */
    private static final String LENS =
            "uniform shader content;\n"
            + "uniform float2 origin;\n"
            + "uniform float2 size;\n"
            + "uniform float radius;\n"
            + "uniform float depth;\n"
            + "uniform float bend;\n"
            + "uniform float split;\n"
            + "uniform float px;\n"
            + "uniform float vivid;\n"
            + "float box(float2 p, float2 b, float r) {\n"
            + "  float2 q = abs(p) - b + r;\n"
            + "  return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;\n"
            + "}\n"
            + "half3 sat(half3 c, half s) {\n"
            + "  half l = dot(c, half3(0.2126, 0.7152, 0.0722));\n"
            + "  return clamp(mix(half3(l), c, s), 0.0, 1.0);\n"
            + "}\n"
            + "half4 main(float2 xy) {\n"
            + "  float2 hs = size * 0.5;\n"
            + "  float2 p = xy - origin - hs;\n"
            + "  float r = min(radius, min(hs.x, hs.y));\n"
            + "  float d = box(p, hs, r);\n"
            + "  if (d > 0.0) return content.eval(xy);\n"
            + "  float2 n = float2(box(p + float2(1.0, 0.0), hs, r) - box(p - float2(1.0, 0.0), hs, r),\n"
            + "                    box(p + float2(0.0, 1.0), hs, r) - box(p - float2(0.0, 1.0), hs, r));\n"
            + "  float len = length(n);\n"
            + "  n = len > 0.0001 ? n / len : float2(0.0);\n"
            // 0 deep inside, 1 at the edge; the circular profile bends hardest right at the rim.
            + "  float x = clamp(1.0 + d / depth, 0.0, 1.0);\n"
            + "  float k = 1.0 - sqrt(max(1.0 - x * x, 0.0));\n"
            + "  float2 o = -n * k * bend;\n"
            + "  half4 g = content.eval(xy + o);\n"
            + "  float sp = split * (0.4 + 0.6 * k);\n"
            + "  half rr = content.eval(xy + o * (1.0 + sp)).r;\n"
            + "  half bb = content.eval(xy + o * (1.0 - sp)).b;\n"
            + "  half3 c = sat(half3(rr, g.g, bb), half(vivid));\n"
            // The bright line along the rim, and the light caught inside the thick edge.
            + "  float line = 1.0 - smoothstep(0.0, 1.6 * px, -d);\n"
            + "  float face = abs(dot(n, normalize(float2(-1.0, -1.4))));\n"
            + "  c += half3(line * (0.18 + 0.55 * face * face));\n"
            + "  c += half3(pow(x, 5.0) * (0.06 + 0.10 * face));\n"
            + "  return half4(clamp(c, 0.0, 1.0), g.a);\n"
            + "}\n";

    /** A new lens shader (Android 13+), kept as Object so older phones never load the class. */
    @android.annotation.TargetApi(33)
    public static Object newLens() {
        return new android.graphics.RuntimeShader(LENS);
    }

    /** The blur for the style, then the lens over the blurred picture when it can run. */
    @android.annotation.TargetApi(31)
    public static RenderEffect effect(boolean liquid, float density, Object lens) {
        float r = blurDp(liquid) * density;
        RenderEffect blur = RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP);
        if (!liquid || lens == null || !lensAvailable()) return blur;
        return chain(lens, blur);
    }

    /** A blur of {@code blurPx}, then the lens over it when one is given (sheets and menus). */
    @android.annotation.TargetApi(31)
    public static RenderEffect effect(float blurPx, Object lens) {
        RenderEffect blur = RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP);
        if (lens == null || !lensAvailable()) return blur;
        return chain(lens, blur);
    }

    @android.annotation.TargetApi(33)
    private static RenderEffect chain(Object lens, RenderEffect blur) {
        return RenderEffect.createChainEffect(
                RenderEffect.createRuntimeShaderEffect((android.graphics.RuntimeShader) lens, "content"), blur);
    }

    /** Places the lens: the glass is w x h at (margin, margin) of the recorded picture. */
    @android.annotation.TargetApi(33)
    public static void setUniforms(Object o, int margin, int w, int h, float radius, float density) {
        android.graphics.RuntimeShader lens = (android.graphics.RuntimeShader) o;
        lens.setFloatUniform("origin", margin, margin);
        lens.setFloatUniform("size", w, h);
        lens.setFloatUniform("radius", radius);
        float depth = Math.min(26f * density, Math.min(w, h) / 2f);
        lens.setFloatUniform("depth", depth);
        lens.setFloatUniform("bend", depth * 0.85f);
        lens.setFloatUniform("split", 0.22f);
        lens.setFloatUniform("px", density);
        lens.setFloatUniform("vivid", 1.35f);
    }

    private static final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final RectF tmp = new RectF();
    /** The rim and sheen gradients, made again only when the glass moves or the mode changes. */
    private static final RectF shadedFor = new RectF();
    private static boolean shadedDark;

    /** The bright liquid rim: strong at the top left, softer at the bottom right. Main thread only. */
    public static void rim(Canvas c, RectF r, float radius, float density, boolean dark) {
        float sw = Math.max(1f, density * 1.2f);
        // With the lens the shader draws the bright line itself; this only adds the light's direction.
        boolean lens = lensAvailable();
        int hi = lens ? (dark ? 0x59FFFFFF : 0x8CFFFFFF) : dark ? 0xA6FFFFFF : 0xF2FFFFFF;
        int lo = lens ? (dark ? 0x26FFFFFF : 0x40FFFFFF) : dark ? 0x59FFFFFF : 0x99FFFFFF;
        int mid = dark ? 0x1FFFFFFF : 0x26FFFFFF;
        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStrokeWidth(sw);
        boolean fresh = rimPaint.getShader() == null || !shadedFor.equals(r) || shadedDark != dark;
        if (fresh) {
            shadedFor.set(r);
            shadedDark = dark;
            rimPaint.setShader(new LinearGradient(r.left, r.top, r.right, r.bottom,
                    new int[]{hi, mid, mid, lo}, new float[]{0f, 0.3f, 0.7f, 1f}, Shader.TileMode.CLAMP));
        }
        tmp.set(r);
        tmp.inset(sw / 2f, sw / 2f);
        float rr = Math.max(0f, Math.min(radius, Math.min(tmp.width(), tmp.height()) / 2f));
        c.drawRoundRect(tmp, rr, rr, rimPaint);
        // Light sitting on the top of the glass, and a faint shade at the bottom for depth.
        float full = Math.min(radius, Math.min(r.width(), r.height()) / 2f);
        sheenPaint.setStyle(Paint.Style.FILL);
        if (fresh || sheenPaint.getShader() == null)
            sheenPaint.setShader(new LinearGradient(0, r.top, 0, r.bottom,
                    new int[]{dark ? 0x1FFFFFFF : 0x38FFFFFF, 0x00FFFFFF, 0x00000000, dark ? 0x26000000 : 0x14000000},
                    new float[]{0f, 0.4f, 0.75f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(r, full, full, sheenPaint);
    }

    private static final Paint bubbleFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint bubbleRim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint bubbleSheen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final RectF bubbleFor = new RectF();
    private static boolean bubbleDark;

    /**
     * The glass bubble behind the selected tab (liquid style): a lighter drop of glass with its
     * own bright rim and a sheen on top, drawn over the bar and under the icon. Main thread only.
     */
    public static void bubble(Canvas c, RectF r, float density, boolean dark) {
        bubble(c, r, density, dark, 0f);
    }

    /** As above; {@code press} 0..1 lights the drop up while a finger is on it. */
    public static void bubble(Canvas c, RectF r, float density, boolean dark, float press) {
        float radius = Math.min(r.width(), r.height()) / 2f;
        boolean fresh = bubbleRim.getShader() == null || !bubbleFor.equals(r) || bubbleDark != dark;
        if (fresh) {
            bubbleFor.set(r);
            bubbleDark = dark;
            bubbleRim.setShader(new LinearGradient(r.left, r.top, r.right, r.bottom,
                    // Light mode ends in a soft shade so the bubble still reads over white.
                    new int[]{dark ? 0xB3FFFFFF : 0xFFFFFFFF, dark ? 0x26FFFFFF : 0x40FFFFFF,
                            dark ? 0x26FFFFFF : 0x14000000, dark ? 0x66FFFFFF : 0x33000000},
                    new float[]{0f, 0.35f, 0.65f, 1f}, Shader.TileMode.CLAMP));
            bubbleSheen.setShader(new LinearGradient(0, r.top, 0, r.bottom,
                    new int[]{dark ? 0x2EFFFFFF : 0x59FFFFFF, 0x00FFFFFF, 0x00000000, dark ? 0x1F000000 : 0x0F000000},
                    new float[]{0f, 0.45f, 0.7f, 1f}, Shader.TileMode.CLAMP));
        }
        bubbleFill.setStyle(Paint.Style.FILL);
        bubbleFill.setColor(dark ? 0x33FFFFFF : 0x38FFFFFF);
        c.drawRoundRect(r, radius, radius, bubbleFill);
        if (!dark) { // a faint grey so the drop shows on a white bar too
            bubbleFill.setColor(0x0F000000);
            c.drawRoundRect(r, radius, radius, bubbleFill);
        }
        if (press > 0.01f) { // pressed: the drop lights up
            bubbleFill.setColor(((int) (press * (dark ? 0x26 : 0x4D)) << 24) | 0x00FFFFFF);
            c.drawRoundRect(r, radius, radius, bubbleFill);
        }
        bubbleSheen.setStyle(Paint.Style.FILL);
        c.drawRoundRect(r, radius, radius, bubbleSheen);
        float sw = Math.max(1f, density * 1.1f);
        bubbleRim.setStyle(Paint.Style.STROKE);
        bubbleRim.setStrokeWidth(sw);
        tmp.set(r);
        tmp.inset(sw / 2f, sw / 2f);
        float rr = Math.max(0f, radius - sw / 2f);
        c.drawRoundRect(tmp, rr, rr, bubbleRim);
    }

    /** The thin frosted edge. */
    public static void edge(Canvas c, RectF r, float radius, float density, boolean dark) {
        float sw = Math.max(1f, density * 0.75f);
        edgePaint.setStyle(Paint.Style.STROKE);
        edgePaint.setStrokeWidth(sw);
        edgePaint.setShader(null);
        edgePaint.setColor(dark ? 0x26FFFFFF : 0x14000000);
        tmp.set(r);
        tmp.inset(sw / 2f, sw / 2f);
        float rr = Math.max(0f, Math.min(radius, Math.min(tmp.width(), tmp.height()) / 2f));
        c.drawRoundRect(tmp, rr, rr, edgePaint);
    }
}
