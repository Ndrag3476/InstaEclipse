package ps.reso.instaeclipse.mods.ui;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;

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
        return lensAvailable() ? 3f : 6f;
    }

    /** How opaque the tint over the blurred content is (0..1 of the bar colour). */
    public static float tint(boolean liquid, boolean dark, boolean blurred) {
        if (!blurred) return liquid ? 0.62f : 0.86f; // nothing behind: keep the icons readable
        if (!liquid) return dark ? 0.55f : 0.68f;
        if (lensAvailable()) return 0.40f; // a veil in the bar's colour over vivid colours
        return dark ? 0.30f : 0.36f;
    }

    /**
     * The liquid lens, the same technique as Kyant0's AndroidLiquidGlass (used by HyperSpring and
     * InstaGlass), written here again. Inside a band along the edge the picture is pulled inwards
     * following a quarter-circle profile; on the tab bar the band reaches nearly to the middle, so
     * the whole pill reads as a rounded glass rod that magnifies what is behind it. The direction
     * mixes the edge's normal with the direction from the centre ({@code depth}) so the slab looks
     * thick. Near the corners the colours fan out into a soft rainbow (seven samples). Colours
     * through the glass are more vivid. The rim light is drawn on top, see {@link #rim}.
     */
    private static final String LENS =
            "uniform shader content;\n"
            + "uniform float2 origin;\n"
            + "uniform float2 size;\n"
            + "uniform float radius;\n"
            + "uniform float band;\n"
            + "uniform float amount;\n"
            + "uniform float depth;\n"
            + "uniform float chroma;\n"
            + "uniform float vivid;\n"
            + "uniform float tone;\n"
            + "float box(float2 p, float2 hs, float r) {\n"
            + "  float2 q = abs(p) - (hs - float2(r));\n"
            + "  return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;\n"
            + "}\n"
            + "float2 boxGrad(float2 p, float2 hs, float r) {\n"
            + "  float2 q = abs(p) - (hs - float2(r));\n"
            + "  if (q.x >= 0.0 || q.y >= 0.0) return sign(p) * normalize(max(q, 0.0) + 0.0001);\n"
            + "  float gx = step(q.y, q.x);\n"
            + "  return sign(p) * float2(gx, 1.0 - gx);\n"
            + "}\n"
            + "half3 look(half3 c) {\n"
            + "  half l = dot(c, half3(0.2126, 0.7152, 0.0722));\n"
            + "  return clamp(mix(half3(l), c, half(vivid)) * half(tone), 0.0, 1.0);\n"
            + "}\n"
            + "half4 main(float2 xy) {\n"
            + "  float2 hs = size * 0.5;\n"
            + "  float2 c = xy - origin - hs;\n"
            + "  float r = min(radius, min(hs.x, hs.y));\n"
            + "  float sd = box(c, hs, r);\n"
            + "  float h = min(band, min(hs.x, hs.y));\n"
            + "  if (sd > 0.0 || -sd >= h) { half4 c0 = content.eval(xy); return half4(look(c0.rgb), c0.a); }\n"
            + "  float x = 1.0 + sd / h;\n"
            + "  float d = (1.0 - sqrt(max(1.0 - x * x, 0.0))) * amount;\n"
            + "  float gr = min(r * 1.5, min(hs.x, hs.y));\n"
            + "  float2 n = normalize(boxGrad(c, hs, gr) + depth * c / max(length(c), 0.001));\n"
            + "  float2 q = xy - d * n;\n"
            + "  float k = chroma * (c.x * c.y) / (hs.x * hs.y);\n"
            + "  if (abs(k) < 0.001) { half4 g0 = content.eval(q); return half4(look(g0.rgb), g0.a); }\n"
            + "  float2 disp = -d * n * k;\n"
            + "  half4 s0 = content.eval(q + disp);\n"
            + "  half4 s1 = content.eval(q + disp * 0.6667);\n"
            + "  half4 s2 = content.eval(q + disp * 0.3333);\n"
            + "  half4 s3 = content.eval(q);\n"
            + "  half4 s4 = content.eval(q - disp * 0.3333);\n"
            + "  half4 s5 = content.eval(q - disp * 0.6667);\n"
            + "  half4 s6 = content.eval(q - disp);\n"
            + "  half rr = (s0.r + s1.r + s2.r) / 3.5 + s6.r / 7.0;\n"
            + "  half gg = s1.g / 7.0 + (s2.g + s3.g + s4.g) / 3.5;\n"
            + "  half bb = (s4.b + s5.b + s6.b) / 3.0;\n"
            + "  half aa = (s0.a + s1.a + s2.a + s3.a + s4.a + s5.a + s6.a) / 7.0;\n"
            + "  return half4(look(half3(rr, gg, bb)), aa);\n"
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
            + "  half a = alpha * half(abs(dot(n, float2(0.7071, 0.7071))));\n"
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

    /**
     * Places the lens: the glass is w x h at (margin, margin) of the recorded picture. Returns
     * true when the placement changed: Android copies a shader's values when the RenderEffect is
     * made, so the caller must make the effect again then (else the lens runs with zeros and the
     * glass comes out black).
     */
    @android.annotation.TargetApi(33)
    public static boolean setUniforms(Object o, int margin, int w, int h, float radius, float density) {
        float band = Math.min(28f * density, Math.min(w, h) / 2f);
        return place(o, margin, margin, w, h, radius, band, 1f, 0.6f);
    }

    private static final java.util.Map<Object, float[]> placed = new java.util.WeakHashMap<>();

    /** Sets the lens values; true when they differ from the last ones (see {@link #setUniforms}). */
    @android.annotation.TargetApi(33)
    public static boolean place(Object o, float x, float y, float w, float h, float radius, float band,
                                float depth, float chroma) {
        float[] now = {x, y, w, h, radius, band, depth, chroma};
        float[] was = placed.get(o);
        if (was != null && java.util.Arrays.equals(was, now)) return false;
        placed.put(o, now);
        android.graphics.RuntimeShader lens = (android.graphics.RuntimeShader) o;
        lens.setFloatUniform("origin", x, y);
        lens.setFloatUniform("size", w, h);
        lens.setFloatUniform("radius", radius);
        lens.setFloatUniform("band", band);
        lens.setFloatUniform("amount", band);
        lens.setFloatUniform("depth", depth);
        lens.setFloatUniform("chroma", chroma);
        lens.setFloatUniform("vivid", 1.5f);
        lens.setFloatUniform("tone", 1f);
        return true;
    }

    private static final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final RectF tmp = new RectF();
    /** The rim and sheen gradients, made again only when the glass moves or the mode changes. */
    private static final RectF shadedFor = new RectF();
    private static boolean shadedDark;

    private static Object rimShader;
    private static android.graphics.BlurMaskFilter rimSoft;
    private static float rimSoftFor;
    private static boolean rimShaderFailed;

    /**
     * The rim light and a faint outline. With Android 13+ the line's brightness follows the
     * edge's direction (brightest where it faces 45 degrees, top left and bottom right) and is
     * added to the glass; older phones get a diagonal gradient instead. Main thread only.
     */
    public static void rim(Canvas c, RectF r, float radius, float density, boolean dark) {
        float sw = Math.max(1f, (float) Math.ceil(0.5f * density));
        if (rimSoft == null || rimSoftFor != density) {
            rimSoft = new android.graphics.BlurMaskFilter(Math.max(0.5f, 0.25f * density), android.graphics.BlurMaskFilter.Blur.NORMAL);
            rimSoftFor = density;
        }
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
        s.setFloatUniform("alpha", dark ? 0.5f : 0.7f);
        if (rimPaint.getShader() != s) rimPaint.setShader(s);
        rimPaint.setMaskFilter(rimSoft);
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

    private static final Paint dropFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint dropSheen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint dropRim = new Paint(Paint.ANTI_ALIAS_FLAG);

    /**
     * A liquid glass drop or capsule pill on a chat header (back, call, video, title pill): more
     * translucent than the tab bar's selected bubble so the blurred chat behind shines through,
     * with a soft sheen and a crisp diagonal specular rim like iOS. Main thread only.
     */
    public static void chatDrop(Canvas c, RectF r, float radius, float density, boolean dark) {
        float rad = Math.min(radius, Math.min(r.width(), r.height()) / 2f);
        dropFill.setStyle(Paint.Style.FILL);
        dropFill.setColor(dark ? 0x1CFFFFFF : 0x59FFFFFF);
        c.drawRoundRect(r, rad, rad, dropFill);
        if (!dark) { // a faint shade so the glass reads on a plain white chat too
            dropFill.setColor(0x0C000000);
            c.drawRoundRect(r, rad, rad, dropFill);
        }
        dropSheen.setStyle(Paint.Style.FILL);
        dropSheen.setShader(new LinearGradient(0, r.top, 0, r.bottom,
                new int[]{dark ? 0x1AFFFFFF : 0x4DFFFFFF, 0x00FFFFFF, 0x00000000, dark ? 0x14000000 : 0x0D000000},
                new float[]{0f, 0.45f, 0.72f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(r, rad, rad, dropSheen);
        float sw = Math.max(1f, density * 1.0f);
        dropRim.setStyle(Paint.Style.STROKE);
        dropRim.setStrokeWidth(sw);
        dropRim.setShader(new LinearGradient(r.left, r.top, r.right, r.bottom,
                new int[]{dark ? 0xA6FFFFFF : 0xFFFFFFFF, dark ? 0x24FFFFFF : 0x38FFFFFF,
                        dark ? 0x1AFFFFFF : 0x16000000, dark ? 0x73FFFFFF : 0x38000000},
                new float[]{0f, 0.35f, 0.65f, 1f}, Shader.TileMode.CLAMP));
        tmp.set(r);
        tmp.inset(sw / 2f, sw / 2f);
        float rr = Math.max(0f, rad - sw / 2f);
        c.drawRoundRect(tmp, rr, rr, dropRim);
    }

    /** The thin frosted edge. */
    public static void edge(Canvas c, RectF r, float radius, float density, boolean dark) {
        float sw = Math.max(1f, density * 0.75f);
        edgePaint.setStyle(Paint.Style.STROKE);
        edgePaint.setStrokeWidth(sw);
        edgePaint.setShader(null);
        edgePaint.setColor(dark ? 0x1FFFFFFF : 0x14000000);
        tmp.set(r);
        tmp.inset(sw / 2f, sw / 2f);
        float rr = Math.max(0f, Math.min(radius, Math.min(tmp.width(), tmp.height()) / 2f));
        c.drawRoundRect(tmp, rr, rr, edgePaint);
    }

    /**
     * Draws a view behind a glass into the blur's {@link android.graphics.RecordingCanvas} without
     * going through {@link ViewGroup#dispatchDraw}. Calling {@link View#draw} on a ViewGroup with
     * a hardware RecordingCanvas records its children's live RenderNodes a second time:
     *  - a SurfaceView's RenderNode moves its video hole into the blur and freezes the reel;
     *  - a child RenderNode with a backwards-projected RippleDrawable can crash RenderThread
     *    (RenderNodeDrawable::drawBackwardsProjectedNodes SIGSEGV) on Android 13+.
     * Walking ViewGroups manually and calling {@link View#draw} only on leaf views (and Compose
     * hosts, which draw their own canvas content) avoids double-recording any View RenderNode and
     * lets us skip SurfaceViews and cull off-screen children.
     */
    @android.annotation.TargetApi(31)
    static void drawSkippingVideo(Canvas rc, View v) {
        drawSkippingVideo(rc, v, 0);
    }

    @android.annotation.TargetApi(31)
    private static void drawSkippingVideo(Canvas rc, View v, int depth) {
        if (v instanceof android.view.SurfaceView) return;
        if (!(v instanceof ViewGroup g) || depth > 24 || isComposeCanvas(v)) {
            v.draw(rc);
            return;
        }
        Drawable bg = g.getBackground();
        if (bg != null) {
            int save = rc.save();
            rc.translate(g.getScrollX(), g.getScrollY());
            drawBgSafe(rc, bg);
            rc.restoreToCount(save);
        }
        int clipSave = rc.save();
        if (g.getClipChildren()) {
            rc.clipRect(g.getScrollX(), g.getScrollY(), g.getScrollX() + g.getWidth(), g.getScrollY() + g.getHeight());
        }
        if (g.getClipToPadding()) {
            rc.clipRect(g.getScrollX() + g.getPaddingLeft(), g.getScrollY() + g.getPaddingTop(),
                    g.getScrollX() + g.getWidth() - g.getPaddingRight(),
                    g.getScrollY() + g.getHeight() - g.getPaddingBottom());
        }
        // Views lifted below the others (negative Z, like the blurred reel backdrop) go first.
        for (int pass = 0; pass < 2; pass++) for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            if ((c.getZ() < 0f) != (pass == 0)) continue;
            if (c.getVisibility() != View.VISIBLE || c.getAlpha() <= 0f
                    || c.getWidth() <= 0 || c.getHeight() <= 0) continue;
            if (c instanceof android.view.SurfaceView) continue;
            boolean idMatrix = c.getMatrix().isIdentity();
            if (idMatrix && rc.quickReject(c.getLeft(), c.getTop(), c.getRight(), c.getBottom())) continue;
            int save = rc.save();
            rc.translate(c.getLeft(), c.getTop());
            if (!idMatrix) rc.concat(c.getMatrix());
            android.graphics.Rect cb = c.getClipBounds();
            if (cb != null) rc.clipRect(cb);
            rc.translate(-c.getScrollX(), -c.getScrollY());
            drawSkippingVideo(rc, c, depth + 1);
            rc.restoreToCount(save);
        }
        rc.restoreToCount(clipSave);
        if (Build.VERSION.SDK_INT >= 23) {
            Drawable fg = g.getForeground();
            if (fg != null) {
                int save = rc.save();
                rc.translate(g.getScrollX(), g.getScrollY());
                drawBgSafe(rc, fg);
                rc.restoreToCount(save);
            }
        }
    }

    private static boolean isComposeCanvas(View v) {
        return v.getClass().getName().contains("AndroidComposeView");
    }

    /** Draws a background/foreground; for a RippleDrawable, draws its non-mask content layers only. */
    private static void drawBgSafe(Canvas rc, Drawable d) {
        if (d instanceof android.graphics.drawable.RippleDrawable rd) {
            for (int i = 0; i < rd.getNumberOfLayers(); i++) {
                if (rd.getId(i) != android.R.id.mask) {
                    Drawable layer = rd.getDrawable(i);
                    if (layer != null) layer.draw(rc);
                }
            }
            return;
        }
        d.draw(rc);
    }

}
