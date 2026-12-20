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
        return lensAvailable() ? 5f : 6f;
    }

    /** How opaque the tint over the blurred content is (0..1 of the bar colour). */
    public static float tint(boolean liquid, boolean dark, boolean blurred) {
        if (!blurred) return liquid ? 0.62f : 0.86f; // nothing behind: keep the icons readable
        if (!liquid) return dark ? 0.55f : 0.68f;
        if (lensAvailable()) return dark ? 0.30f : 0.38f; // a light veil over vivid colours
        return dark ? 0.30f : 0.36f;
    }

    /**
     * The liquid lens. Like iOS glass: inside a band along the edge (about 18dp) the picture is
     * pulled inwards along the edge's normal, following a quarter-circle profile, so the edge
     * looks like the thick rounded rim of a glass slab that magnifies what is behind it. The
     * normal leans towards the outside of the shape for depth. Near the corners the colours
     * split a little, as in thick glass. Colours through the glass are more vivid and a little
     * brighter (with a soft knee so whites don't clip). The bright rim is drawn on top, see
     * {@link #rim}.
     */
    private static final String LENS =
            "uniform shader content;\n"
            + "uniform float2 origin;\n"
            + "uniform float2 size;\n"
            + "uniform float radius;\n"
            + "uniform float band;\n"
            + "uniform float amount;\n"
            + "uniform float chroma;\n"
            + "uniform float vivid;\n"
            + "uniform float tone;\n"
            + "float box(float2 p, float2 b, float r) {\n"
            + "  float2 q = abs(p) - b + r;\n"
            + "  return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;\n"
            + "}\n"
            + "half3 look(half3 c) {\n"
            + "  half l = dot(c, half3(0.2126, 0.7152, 0.0722));\n"
            + "  c = max(mix(half3(l), c, half(vivid)), 0.0) * half(tone);\n"
            + "  half3 over = max(c - 0.8, 0.0);\n"
            + "  return min(c - over + over / (1.0 + over * 2.5), 1.0);\n"
            + "}\n"
            + "half4 main(float2 xy) {\n"
            + "  float2 hs = size * 0.5;\n"
            + "  float2 p = xy - origin - hs;\n"
            + "  float r = min(radius, min(hs.x, hs.y));\n"
            + "  float d = box(p, hs, r);\n"
            + "  float h = min(band, min(hs.x, hs.y));\n"
            + "  if (d > 0.0 || -d >= h) { half4 c0 = content.eval(xy); return half4(look(c0.rgb), c0.a); }\n"
            // The normal from a rounder copy of the shape, so it turns smoothly around the corners.
            + "  float gr = min(r * 1.5, min(hs.x, hs.y));\n"
            + "  float2 n = float2(box(p + float2(1.0, 0.0), hs, gr) - box(p - float2(1.0, 0.0), hs, gr),\n"
            + "                    box(p + float2(0.0, 1.0), hs, gr) - box(p - float2(0.0, 1.0), hs, gr));\n"
            + "  n = length(n) > 0.0001 ? normalize(n) : float2(0.0);\n"
            + "  float2 away = length(p) > 0.0001 ? normalize(p) : float2(0.0);\n"
            + "  n = length(n + away) > 0.0001 ? normalize(n + away) : n;\n"
            + "  float x = 1.0 - (-d) / h;\n"
            + "  float2 o = -n * (1.0 - sqrt(max(1.0 - x * x, 0.0))) * amount;\n"
            + "  float ci = chroma * (0.4 + 0.6 * abs(p.x * p.y) / (hs.x * hs.y));\n"
            + "  half4 g = content.eval(xy + o);\n"
            + "  half rr = content.eval(xy + o * (1.0 + 0.35 * ci)).r;\n"
            + "  half bb = content.eval(xy + o * (1.0 - 0.35 * ci)).b;\n"
            + "  return half4(look(half3(rr, g.g, bb)), g.a);\n"
            + "}\n";

    /**
     * The rim light: a thin line along the edge, its brightness set by how much the edge faces
     * the light (45 degrees, both ways), added on top of the glass.
     */
    private static final String RIM =
            "uniform float2 origin;\n"
            + "uniform float2 size;\n"
            + "uniform float radius;\n"
            + "uniform half alpha;\n"
            + "float box(float2 p, float2 b, float r) {\n"
            + "  float2 q = abs(p) - b + r;\n"
            + "  return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;\n"
            + "}\n"
            + "half4 main(float2 xy) {\n"
            + "  float2 hs = size * 0.5;\n"
            + "  float2 p = xy - origin - hs;\n"
            + "  float gr = min(radius * 1.5, min(hs.x, hs.y));\n"
            + "  float2 n = float2(box(p + float2(1.0, 0.0), hs, gr) - box(p - float2(1.0, 0.0), hs, gr),\n"
            + "                    box(p + float2(0.0, 1.0), hs, gr) - box(p - float2(0.0, 1.0), hs, gr));\n"
            + "  n = length(n) > 0.0001 ? normalize(n) : float2(0.0);\n"
            + "  half k = half(abs(dot(n, float2(0.7071, 0.7071))));\n"
            + "  half a = alpha * (0.25 + 0.75 * k);\n"
            + "  return half4(a, a, a, a);\n"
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
        lens.setFloatUniform("band", 18f * density);
        lens.setFloatUniform("amount", 16f * density);
        lens.setFloatUniform("chroma", 1f);
        lens.setFloatUniform("vivid", 1.5f);
        lens.setFloatUniform("tone", 1.04f);
    }

    private static final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final RectF tmp = new RectF();
    /** The rim and sheen gradients, made again only when the glass moves or the mode changes. */
    private static final RectF shadedFor = new RectF();
    private static boolean shadedDark;

    private static Object rimShader;
    private static boolean rimShaderFailed;

    /**
     * The rim light and a faint outline. With Android 13+ the line's brightness follows the
     * edge's direction (brightest where it faces 45 degrees, top left and bottom right) and is
     * added to the glass; older phones get a diagonal gradient instead. Main thread only.
     */
    public static void rim(Canvas c, RectF r, float radius, float density, boolean dark) {
        float sw = Math.max(2f, (float) Math.ceil(0.5f * density) * 2f);
        tmp.set(r);
        tmp.inset(sw / 2f, sw / 2f);
        float rr = Math.max(0f, Math.min(radius, Math.min(tmp.width(), tmp.height()) / 2f));
        // The faint outline that keeps the edge visible over flat colours.
        edge(c, r, radius, density, dark);
        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStrokeWidth(sw);
        if (Build.VERSION.SDK_INT >= 33 && !rimShaderFailed) {
            try {
                rimLight(r, radius, dark);
                c.drawRoundRect(tmp, rr, rr, rimPaint);
                return;
            } catch (Throwable t) {
                rimShaderFailed = true;
                rimPaint.setShader(null);
            }
        }
        int hi = dark ? 0x8CFFFFFF : 0xCCFFFFFF;
        int mid = dark ? 0x1AFFFFFF : 0x33FFFFFF;
        boolean fresh = !(rimPaint.getShader() instanceof LinearGradient) || !shadedFor.equals(r) || shadedDark != dark;
        if (fresh) {
            shadedFor.set(r);
            shadedDark = dark;
            rimPaint.setShader(new LinearGradient(r.left, r.top, r.right, r.bottom,
                    new int[]{hi, mid, mid, hi}, new float[]{0f, 0.35f, 0.65f, 1f}, Shader.TileMode.CLAMP));
        }
        c.drawRoundRect(tmp, rr, rr, rimPaint);
    }

    @android.annotation.TargetApi(33)
    private static void rimLight(RectF r, float radius, boolean dark) {
        if (rimShader == null) rimShader = new android.graphics.RuntimeShader(RIM);
        android.graphics.RuntimeShader s = (android.graphics.RuntimeShader) rimShader;
        s.setFloatUniform("origin", r.left, r.top);
        s.setFloatUniform("size", r.width(), r.height());
        s.setFloatUniform("radius", Math.min(radius, Math.min(r.width(), r.height()) / 2f));
        s.setFloatUniform("alpha", dark ? 0.55f : 0.75f);
        if (rimPaint.getShader() != s) rimPaint.setShader(s);
        rimPaint.setBlendMode(android.graphics.BlendMode.PLUS);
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
