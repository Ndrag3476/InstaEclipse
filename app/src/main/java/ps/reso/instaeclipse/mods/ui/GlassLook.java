package ps.reso.instaeclipse.mods.ui;

import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import java.util.ArrayList;
import java.util.List;

import ps.reso.instaeclipse.mods.ui.theme.IgThemeEngine;

/**
 * Shared optical rendering core for the system-wide Liquid Glass engine.
 *
 * <p>Powers every Instagram glass surface (navigation bar, top bar, sheets/menus, chats) as well
 * as the companion and in-app live previews so changes made in the central Liquid Glass Studio
 * render identically everywhere.
 *
 * <p>Supports four materials ({@link GlassConfig.Style#LIQUID}, {@link GlassConfig.Style#FROSTED},
 * {@link GlassConfig.Style#CLEAR}, {@link GlassConfig.Style#SOLID}) with genuinely wired AGSL
 * optical refraction, depth curvature, spectral chromatic aberration, vibrancy, dynamic blur,
 * tint colour/strength, directional 45° edge highlights, volumetric glass glow + press bloom,
 * hardware-safe outer floating shadows, and animated liquid selection lenses.
 */
public final class GlassLook {
    private GlassLook() {}

    /** Set once the AGSL shader fails on a device: liquid/clear draw cleanly without the lens. */
    public static volatile boolean broken;

    /** Content recorded around glass so refraction/blur can sample smoothly near borders. */
    public static final float MARGIN_DP = 28f;

    public static boolean lensAvailable() {
        return Build.VERSION.SDK_INT >= 33 && !broken;
    }

    public static boolean usesLens(GlassConfig.Params p) {
        return p != null && p.usesLens() && lensAvailable();
    }

    public static boolean needsBackdrop(GlassConfig.Params p) {
        if (p == null || p.style == GlassConfig.Style.SOLID) return false;
        return p.blur > 0 || usesLens(p) || p.vibrancy > 0;
    }

    /** Legacy blur helper kept for compatibility. */
    public static float blurDp(boolean liquid) {
        return GlassConfig.Params.preset(liquid ? GlassConfig.Style.LIQUID : GlassConfig.Style.FROSTED).blurDp();
    }

    /** Legacy tint helper kept for compatibility. */
    public static float tint(boolean liquid, boolean dark, boolean blurred) {
        return GlassConfig.Params.preset(liquid ? GlassConfig.Style.LIQUID : GlassConfig.Style.FROSTED)
                .tintAlpha(dark, blurred);
    }

    /**
     * Resolves the opaque tint base colour for a surface from its native/themed base colour and
     * the configured {@link GlassConfig.TintMode}.
     */
    public static int resolveTintColor(int baseColor, boolean dark, GlassConfig.Params p) {
        return resolveTintColor(baseColor, dark, p, 0);
    }

    /**
     * Same as {@link #resolveTintColor(int, boolean, GlassConfig.Params)} with an optional
     * {@code accentOverride} (non-zero ARGB) for companion previews where {@link IgThemeEngine}
     * is not active.
     */
    public static int resolveTintColor(int baseColor, boolean dark, GlassConfig.Params p, int accentOverride) {
        int base = baseColor | 0xFF000000;
        if (p == null || p.tintMode == GlassConfig.TintMode.AUTO) return base;
        switch (p.tintMode) {
            case NEUTRAL:
                return dark ? 0xFF14161A : 0xFFF5F7FB;
            case ACCENT: {
                int fallback = accentOverride != 0 ? accentOverride : (dark ? 0xFFFFB1C2 : 0xFF9A3D58);
                int accent = (accentOverride != 0 ? accentOverride : IgThemeEngine.accentOr(fallback)) | 0xFF000000;
                float mix = p.style == GlassConfig.Style.SOLID ? 0.24f : 0.36f;
                return blendRgb(base, accent, mix);
            }
            case CUSTOM: {
                int custom = p.tintColor | 0xFF000000;
                float mix = p.style == GlassConfig.Style.SOLID ? 0.85f : 0.52f;
                return blendRgb(base, custom, mix);
            }
            default:
                return base;
        }
    }

    public static int blendRgb(int from, int to, float fraction) {
        float t = Math.max(0f, Math.min(1f, fraction));
        int r = Math.round(Color.red(from) * (1f - t) + Color.red(to) * t);
        int g = Math.round(Color.green(from) * (1f - t) + Color.green(to) * t);
        int b = Math.round(Color.blue(from) * (1f - t) + Color.blue(to) * t);
        return Color.rgb(r, g, b);
    }

    public static float luminance(int c) {
        return (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f;
    }

    /**
     * Optical refraction lens AGSL shader (Android 13+):
     * quarter-circle SDF refraction band along the rounded contour, depth sets how far in the
     * curve bends light (and mixes in a radial normal),
     * 7-sample spectral chromatic dispersion near corners, and saturation vibrancy boost.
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
            + "  if (h <= 0.5 || sd > 0.0 || -sd >= h) { half4 c0 = content.eval(xy); return half4(look(c0.rgb), c0.a); }\n"
            + "  float x = 1.0 + sd / h;\n"
            // Depth shapes the curve: thin glass bends only at the rim, thick glass bends light
            // further in. exp2(1.2 * (1.008 - depth)) is 1 at the Liquid default (56), so the
            // default look is unchanged.
            + "  float d = pow(max(1.0 - sqrt(max(1.0 - x * x, 0.0)), 0.000001), exp2(1.2 * (1.008 - depth))) * amount;\n"
            + "  float gr = min(r * 1.5, min(hs.x, hs.y));\n"
            + "  float2 n = normalize(boxGrad(c, hs, gr) + depth * c / max(length(c), 0.001));\n"
            + "  float2 q = xy - d * n;\n"
            + "  float k = chroma * (c.x * c.y) / max(hs.x * hs.y, 1.0);\n"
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

    /** Directional 45° specular rim light AGSL shader (Android 13+). */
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

    @android.annotation.TargetApi(33)
    public static Object newLens() {
        return new android.graphics.RuntimeShader(LENS);
    }

    /** Builds the chained RenderEffect (blur + optical lens OR blur + vibrancy) for {@code p}. */
    @android.annotation.TargetApi(31)
    public static RenderEffect effect(GlassConfig.Params p, float density, Object lens) {
        if (p == null || p.style == GlassConfig.Style.SOLID) return null;
        return effect(p.blurDp() * density, p, lens);
    }

    /** Same as {@link #effect(GlassConfig.Params, float, Object)} with an explicit blur radius in px. */
    @android.annotation.TargetApi(31)
    public static RenderEffect effect(float blurPx, GlassConfig.Params p, Object lens) {
        if (p == null || p.style == GlassConfig.Style.SOLID) return null;
        RenderEffect base = blurPx >= 0.5f
                ? RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP)
                : null;
        if (lens != null && usesLens(p)) {
            return chainLens(lens, base);
        }
        if (p.vibrancy > 0) {
            ColorMatrix cm = new ColorMatrix();
            cm.setSaturation(p.vibrancyScale());
            RenderEffect vivid = RenderEffect.createColorFilterEffect(new ColorMatrixColorFilter(cm));
            return base != null ? RenderEffect.createChainEffect(vivid, base) : vivid;
        }
        return base;
    }

    /** Legacy overload kept for callers passing a boolean. */
    @android.annotation.TargetApi(31)
    public static RenderEffect effect(boolean liquid, float density, Object lens) {
        return effect(GlassConfig.Params.preset(liquid ? GlassConfig.Style.LIQUID : GlassConfig.Style.FROSTED), density, lens);
    }

    @android.annotation.TargetApi(33)
    private static RenderEffect chainLens(Object lens, RenderEffect blur) {
        RenderEffect shader = RenderEffect.createRuntimeShaderEffect((android.graphics.RuntimeShader) lens, "content");
        return blur != null ? RenderEffect.createChainEffect(shader, blur) : shader;
    }

    private static final java.util.Map<Object, float[]> placed = new java.util.WeakHashMap<>();

    /**
     * Updates lens shader uniforms from {@code p}. Returns true when any value changed so the
     * caller rebuilds its RenderEffect (Android snapshots shader uniforms on effect creation).
     */
    @android.annotation.TargetApi(33)
    public static boolean setUniforms(Object o, int margin, int w, int h, float radius, float density,
                                      GlassConfig.Params p) {
        float maxBand = Math.min(w, h) / 2f;
        float band = Math.min(p.lensBandDp() * density, maxBand);
        float amount = Math.min(band * p.lensAmountScale(), maxBand * 1.4f);
        float tone = p.style == GlassConfig.Style.CLEAR ? 1.03f : 1.0f;
        return place(o, margin, margin, w, h, radius, band, amount,
                p.lensDepth(), p.lensChroma(), p.vibrancyScale(), tone);
    }

    /** Legacy uniforms overload. */
    @android.annotation.TargetApi(33)
    public static boolean setUniforms(Object o, int margin, int w, int h, float radius, float density) {
        return setUniforms(o, margin, w, h, radius, density, GlassConfig.Params.preset(GlassConfig.Style.LIQUID));
    }

    @android.annotation.TargetApi(33)
    public static boolean place(Object o, float x, float y, float w, float h, float radius,
                                float band, float amount, float depth, float chroma,
                                float vivid, float tone) {
        float[] now = {x, y, w, h, radius, band, amount, depth, chroma, vivid, tone};
        float[] was = placed.get(o);
        if (was != null && java.util.Arrays.equals(was, now)) return false;
        placed.put(o, now);
        android.graphics.RuntimeShader lens = (android.graphics.RuntimeShader) o;
        lens.setFloatUniform("origin", x, y);
        lens.setFloatUniform("size", w, h);
        lens.setFloatUniform("radius", radius);
        lens.setFloatUniform("band", band);
        lens.setFloatUniform("amount", amount);
        lens.setFloatUniform("depth", depth);
        lens.setFloatUniform("chroma", chroma);
        lens.setFloatUniform("vivid", vivid);
        lens.setFloatUniform("tone", tone);
        return true;
    }

    // ---------------------------------------------------------------------------------------------
    // Shadows, Volumetric Glass Glow, Specular Rim, Selection Lens, and Chat Drops
    // ---------------------------------------------------------------------------------------------

    private static final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Path shadowClip = new Path();
    private static final RectF shadowRect = new RectF();
    private static BlurMaskFilter shadowFilter;
    private static int shadowFilterBucket = -1;

    /**
     * Draws a soft floating elevation shadow cleanly *outside* {@code r} (using {@code clipOutPath}
     * so transparent/clear glass interiors are never darkened). Main thread only.
     */
    public static void shadow(Canvas c, RectF r, float radius, float density, boolean dark, GlassConfig.Params p) {
        if (p == null || p.shadow <= 0 || r.isEmpty()) return;
        float f = p.shadowFactor();
        float blurR = Math.max(2f, (3f + 13f * f) * density);
        int bucket = Math.round(blurR * 2f);
        if (shadowFilter == null || shadowFilterBucket != bucket) {
            shadowFilter = new BlurMaskFilter(blurR, BlurMaskFilter.Blur.NORMAL);
            shadowFilterBucket = bucket;
        }
        float rad = Math.min(radius, Math.min(r.width(), r.height()) / 2f);
        int alpha = Math.round(255 * (dark ? 0.42f : 0.24f) * f);
        if (alpha <= 0) return;

        int save = c.save();
        try {
            shadowClip.rewind();
            shadowClip.addRoundRect(r, rad, rad, Path.Direction.CW);
            c.clipOutPath(shadowClip);
            shadowPaint.setStyle(Paint.Style.FILL);
            shadowPaint.setMaskFilter(shadowFilter);
            shadowPaint.setColor((alpha << 24));
            float dy = (1.5f + 3.5f * f) * density;
            shadowRect.set(r.left, r.top + dy, r.right, r.bottom + dy);
            c.drawRoundRect(shadowRect, rad, rad, shadowPaint);
        } catch (Throwable ignored) {
            // Software/unsupported clipOutPath fallback: skip shadow rather than muddying interior.
        } finally {
            shadowPaint.setMaskFilter(null);
            c.restoreToCount(save);
        }
    }

    private static final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint touchGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Path glowClip = new Path();

    /**
     * Tiny main-thread cache of geometry- and colour-stable {@link LinearGradient}s. The glass
     * surfaces redraw on every scroll frame but their gradients only change when the surface
     * resizes or its colours change, so without this a fresh Shader was allocated per draw (GC
     * churn → scroll stutter). Each cache keeps a few slots so sibling surfaces drawn in the same
     * frame (header + capsule + nav bar) don't evict each other. Main thread only, so no locking.
     */
    private static final class GradCache {
        private final long[] keys = new long[16];
        private final LinearGradient[] vals = new LinearGradient[16];
        private int clock;

        LinearGradient get(long key) {
            for (int i = 0; i < keys.length; i++) if (vals[i] != null && keys[i] == key) return vals[i];
            return null;
        }

        LinearGradient put(long key, LinearGradient g) {
            int s = clock++ & 15;
            keys[s] = key;
            vals[s] = g;
            return g;
        }
    }

    private static long mix(long k, int v) { return k * 31 + v; }
    private static long mix(long k, float v) { return k * 31 + Math.round(v); }

    private static final GradCache glowCache = new GradCache();
    private static final GradCache rimCache = new GradCache();
    private static final GradCache lensSheenCache = new GradCache();
    private static final GradCache lensRimCache = new GradCache();
    private static final GradCache dropSheenCache = new GradCache();
    private static final GradCache dropRimCache = new GradCache();

    /**
     * Volumetric internal glass glow: a soft luminous top-edge sheen + subtle lower bounce light,
     * plus an interactive touch glow when {@code press > 0}. Main thread only.
     */
    public static void glow(Canvas c, RectF r, float radius, float density, boolean dark,
                            GlassConfig.Params p, float touchX, float touchY, float press) {
        if (p == null || p.glassGlow <= 0 || r.isEmpty()) return;
        float f = p.glowFactor();
        float rad = Math.min(radius, Math.min(r.width(), r.height()) / 2f);
        int save = c.save();
        glowClip.rewind();
        glowClip.addRoundRect(r, rad, rad, Path.Direction.CW);
        c.clipPath(glowClip);

        // Top volumetric sheen + gentle lower edge bounce.
        int topAlpha = Math.round(255 * (dark ? 0.24f : 0.42f) * f);
        int midAlpha = Math.round(255 * (dark ? 0.04f : 0.08f) * f);
        int botAlpha = Math.round(255 * (dark ? 0.11f : 0.10f) * f);
        int hiCol = (p.tintMode == GlassConfig.TintMode.CUSTOM || p.tintMode == GlassConfig.TintMode.ACCENT)
                ? blendRgb(0xFFFFFFFF, resolveTintColor(Color.WHITE, dark, p), 0.25f) & 0x00FFFFFF
                : 0x00FFFFFF;
        glowPaint.setStyle(Paint.Style.FILL);
        long gk = mix(mix(mix(mix(mix(mix(mix(1125899906842597L, r.top), r.bottom),
                topAlpha), midAlpha), botAlpha), hiCol), dark ? 1 : 0);
        LinearGradient gg = glowCache.get(gk);
        if (gg == null) {
            gg = glowCache.put(gk, new LinearGradient(0, r.top, 0, r.bottom,
                    new int[]{(topAlpha << 24) | hiCol, (midAlpha << 24) | hiCol, 0x00FFFFFF,
                            (botAlpha << 24) | (dark ? hiCol : 0x00000000)},
                    new float[]{0f, 0.32f, 0.68f, 1f}, Shader.TileMode.CLAMP));
        }
        glowPaint.setShader(gg);
        c.drawRoundRect(r, rad, rad, glowPaint);

        // Interactive press bloom radiating under the touched tab/control.
        if (press > 0.01f) {
            float bloomR = Math.max(r.height() * 1.1f, 56f * density);
            int pAlpha = Math.round(255 * (dark ? 0.34f : 0.44f) * f * Math.min(1f, press));
            touchGlowPaint.setStyle(Paint.Style.FILL);
            touchGlowPaint.setShader(new RadialGradient(touchX, touchY, bloomR,
                    (pAlpha << 24) | hiCol, 0x00FFFFFF, Shader.TileMode.CLAMP));
            c.drawCircle(touchX, touchY, bloomR, touchGlowPaint);
        }
        c.restoreToCount(save);
    }

    /** Convenience overload for static surfaces without touch coordinates. */
    public static void glow(Canvas c, RectF r, float radius, float density, boolean dark, GlassConfig.Params p) {
        glow(c, r, radius, density, dark, p, 0f, 0f, 0f);
    }

    private static final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final RectF tmp = new RectF();
    private static Object rimShader;
    private static BlurMaskFilter rimSoft;
    private static float rimSoftFor;
    private static boolean rimShaderFailed;

    /**
     * Directional specular edge highlight + fine defining outline, scaled by
     * {@link GlassConfig.Params#edgeHighlight}. Main thread only.
     */
    public static void rim(Canvas c, RectF r, float radius, float density, boolean dark, GlassConfig.Params p) {
        if (p == null || p.edgeHighlight <= 0 || r.isEmpty()) return;
        float f = p.edgeFactor();
        edge(c, r, radius, density, dark, f);
        if (p.style == GlassConfig.Style.SOLID) return;

        float sw = Math.max(1f, (float) Math.ceil((0.55f + 0.45f * f) * density));
        if (rimSoft == null || rimSoftFor != density) {
            rimSoft = new BlurMaskFilter(Math.max(0.5f, 0.25f * density), BlurMaskFilter.Blur.NORMAL);
            rimSoftFor = density;
        }
        tmp.set(r);
        tmp.inset(sw / 2f, sw / 2f);
        float rr = Math.max(0f, Math.min(radius, Math.min(tmp.width(), tmp.height()) / 2f));
        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStrokeWidth(sw);

        if (Build.VERSION.SDK_INT >= 33 && !rimShaderFailed && p.style != GlassConfig.Style.FROSTED) {
            try {
                rimLight(r, radius, dark, f);
                c.drawRoundRect(tmp, rr, rr, rimPaint);
                return;
            } catch (Throwable t) {
                rimShaderFailed = true;
                rimPaint.setShader(null);
                rimPaint.setMaskFilter(null);
            }
        }
        rimPaint.setMaskFilter(null);
        if (Build.VERSION.SDK_INT >= 29) rimPaint.setBlendMode(null);
        float scale = p.style == GlassConfig.Style.FROSTED ? f * 0.65f : f;
        int hi = (Math.round(255 * (dark ? 0.62f : 0.88f) * scale) << 24) | 0x00FFFFFF;
        int mid = (Math.round(255 * (dark ? 0.14f : 0.24f) * scale) << 24) | 0x00FFFFFF;
        long rk = mix(mix(mix(mix(mix(mix(3367900313L, r.left), r.top), r.right), r.bottom), hi), mid);
        LinearGradient rg = rimCache.get(rk);
        if (rg == null) {
            rg = rimCache.put(rk, new LinearGradient(r.left, r.top, r.right, r.bottom,
                    new int[]{hi, mid, mid, hi}, new float[]{0f, 0.35f, 0.65f, 1f}, Shader.TileMode.CLAMP));
        }
        rimPaint.setShader(rg);
        c.drawRoundRect(tmp, rr, rr, rimPaint);
    }

    /** Legacy rim overload. */
    public static void rim(Canvas c, RectF r, float radius, float density, boolean dark) {
        rim(c, r, radius, density, dark, GlassConfig.Params.preset(GlassConfig.Style.LIQUID));
    }

    @android.annotation.TargetApi(33)
    private static void rimLight(RectF r, float radius, boolean dark, float factor) {
        if (rimShader == null) rimShader = new android.graphics.RuntimeShader(RIM);
        android.graphics.RuntimeShader s = (android.graphics.RuntimeShader) rimShader;
        s.setFloatUniform("origin", r.left, r.top);
        s.setFloatUniform("size", r.width(), r.height());
        s.setFloatUniform("radius", Math.min(radius, Math.min(r.width(), r.height()) / 2f));
        s.setFloatUniform("alpha", Math.min(1f, (dark ? 0.68f : 0.92f) * factor));
        if (rimPaint.getShader() != s) rimPaint.setShader(s);
        rimPaint.setMaskFilter(rimSoft);
        rimPaint.setBlendMode(android.graphics.BlendMode.PLUS);
    }

    /** Subtle defining hairline edge, scaled by {@code factor} (0..1). */
    public static void edge(Canvas c, RectF r, float radius, float density, boolean dark, float factor) {
        if (factor <= 0.01f || r.isEmpty()) return;
        float sw = Math.max(1f, density * 0.75f);
        edgePaint.setStyle(Paint.Style.STROKE);
        edgePaint.setStrokeWidth(sw);
        edgePaint.setShader(null);
        int a = Math.round(255 * (dark ? 0.16f : 0.11f) * Math.min(1.2f, factor));
        edgePaint.setColor((a << 24) | (dark ? 0x00FFFFFF : 0x00000000));
        tmp.set(r);
        tmp.inset(sw / 2f, sw / 2f);
        float rr = Math.max(0f, Math.min(radius, Math.min(tmp.width(), tmp.height()) / 2f));
        c.drawRoundRect(tmp, rr, rr, edgePaint);
    }

    /** Legacy edge overload. */
    public static void edge(Canvas c, RectF r, float radius, float density, boolean dark) {
        edge(c, r, radius, density, dark, 1f);
    }

    private static final Paint bubbleFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint bubbleRim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint bubbleSheen = new Paint(Paint.ANTI_ALIAS_FLAG);

    /**
     * Animated selection lens behind the selected tab. Adapts to style (Liquid/Clear optical drop,
     * Frosted soft pill, Solid tonal pill), edge highlights, glass glow, tint mode, press swell,
     * and directional travel velocity. Main thread only.
     */
    public static void selectionLens(Canvas c, RectF r, float density, boolean dark,
                                     float press, float velocityNorm, GlassConfig.Params p) {
        if (r.isEmpty()) return;
        if (p == null) p = GlassConfig.Params.preset(GlassConfig.Style.LIQUID);
        float radius = Math.min(r.width(), r.height()) / 2f;

        if (p.style == GlassConfig.Style.SOLID) {
            bubbleFill.setStyle(Paint.Style.FILL);
            int tintRgb = p.tintMode == GlassConfig.TintMode.ACCENT || p.tintMode == GlassConfig.TintMode.CUSTOM
                    ? resolveTintColor(dark ? Color.WHITE : Color.BLACK, dark, p) & 0x00FFFFFF
                    : (dark ? 0x00FFFFFF : 0x00000000);
            int baseA = Math.round(255 * ((dark ? 0.18f : 0.12f) + 0.08f * press));
            bubbleFill.setColor((baseA << 24) | tintRgb);
            c.drawRoundRect(r, radius, radius, bubbleFill);
            return;
        }

        if (p.style == GlassConfig.Style.FROSTED) {
            bubbleFill.setStyle(Paint.Style.FILL);
            int baseA = Math.round(255 * ((dark ? 0.20f : 0.13f) + 0.10f * press));
            bubbleFill.setColor((baseA << 24) | (dark ? 0x00FFFFFF : 0x00000000));
            c.drawRoundRect(r, radius, radius, bubbleFill);
            if (p.edgeHighlight > 0) {
                float sw = Math.max(1f, density * 0.85f);
                bubbleRim.setStyle(Paint.Style.STROKE);
                bubbleRim.setStrokeWidth(sw);
                int ra = Math.round(255 * (dark ? 0.28f : 0.18f) * p.edgeFactor());
                bubbleRim.setShader(null);
                bubbleRim.setColor((ra << 24) | (dark ? 0x00FFFFFF : 0x00000000));
                tmp.set(r);
                tmp.inset(sw / 2f, sw / 2f);
                c.drawRoundRect(tmp, Math.max(0f, radius - sw / 2f), Math.max(0f, radius - sw / 2f), bubbleRim);
            }
            return;
        }

        // LIQUID & CLEAR: luminous glass drop with velocity-tilted specular sheen and bright rim.
        float glowF = Math.max(0.25f, p.glowFactor());
        float edgeF = Math.max(0.15f, p.edgeFactor());
        float fillScale = p.style == GlassConfig.Style.CLEAR ? 0.72f : 1.0f;

        bubbleFill.setStyle(Paint.Style.FILL);
        int fillA = Math.round(255 * (dark ? 0.20f : 0.24f) * fillScale);
        bubbleFill.setColor((fillA << 24) | 0x00FFFFFF);
        c.drawRoundRect(r, radius, radius, bubbleFill);
        if (!dark) {
            bubbleFill.setColor(0x0E000000);
            c.drawRoundRect(r, radius, radius, bubbleFill);
        }
        if (press > 0.01f) {
            int pa = Math.round(255 * (dark ? 0.18f : 0.30f) * glowF * Math.min(1f, press));
            bubbleFill.setColor((pa << 24) | 0x00FFFFFF);
            c.drawRoundRect(r, radius, radius, bubbleFill);
        }

        // Velocity-tilted internal specular sheen gives the drop real fluid depth while gliding.
        float tiltX = velocityNorm * r.width() * 0.22f;
        int topSheen = (Math.round(255 * (dark ? 0.24f : 0.42f) * glowF) << 24) | 0x00FFFFFF;
        int botShade = (Math.round(255 * (dark ? 0.14f : 0.08f) * glowF) << 24);
        bubbleSheen.setStyle(Paint.Style.FILL);
        long sk = mix(mix(mix(mix(mix(mix(1125899906842597L, r.centerX()), tiltX),
                r.top), r.bottom), topSheen), botShade);
        LinearGradient sg = lensSheenCache.get(sk);
        if (sg == null) {
            sg = lensSheenCache.put(sk, new LinearGradient(r.centerX() + tiltX, r.top, r.centerX() - tiltX, r.bottom,
                    new int[]{topSheen, 0x00FFFFFF, 0x00000000, botShade},
                    new float[]{0f, 0.46f, 0.72f, 1f}, Shader.TileMode.CLAMP));
        }
        bubbleSheen.setShader(sg);
        c.drawRoundRect(r, radius, radius, bubbleSheen);

        if (p.edgeHighlight > 0) {
            float sw = Math.max(1f, density * 1.1f);
            bubbleRim.setStyle(Paint.Style.STROKE);
            bubbleRim.setStrokeWidth(sw);
            int c0 = (Math.round(255 * (dark ? 0.78f : 1.0f) * edgeF) << 24) | 0x00FFFFFF;
            int c1 = (Math.round(255 * (dark ? 0.18f : 0.28f) * edgeF) << 24) | 0x00FFFFFF;
            int c2 = (Math.round(255 * (dark ? 0.16f : 0.10f) * edgeF) << 24) | (dark ? 0x00FFFFFF : 0x00000000);
            int c3 = (Math.round(255 * (dark ? 0.48f : 0.24f) * edgeF) << 24) | (dark ? 0x00FFFFFF : 0x00000000);
            long lrk = mix(mix(mix(mix(mix(mix(mix(mix(3367900313L, r.left), r.right), tiltX),
                    r.top), r.bottom), c0), c1), c3);
            LinearGradient lrg = lensRimCache.get(lrk);
            if (lrg == null) {
                lrg = lensRimCache.put(lrk, new LinearGradient(r.left + tiltX, r.top, r.right - tiltX, r.bottom,
                        new int[]{c0, c1, c2, c3}, new float[]{0f, 0.35f, 0.65f, 1f}, Shader.TileMode.CLAMP));
            }
            bubbleRim.setShader(lrg);
            tmp.set(r);
            tmp.inset(sw / 2f, sw / 2f);
            float rr = Math.max(0f, radius - sw / 2f);
            c.drawRoundRect(tmp, rr, rr, bubbleRim);
        }
    }

    /** Legacy bubble overloads. */
    public static void bubble(Canvas c, RectF r, float density, boolean dark) {
        selectionLens(c, r, density, dark, 0f, 0f, GlassConfig.Params.preset(GlassConfig.Style.LIQUID));
    }

    public static void bubble(Canvas c, RectF r, float density, boolean dark, float press) {
        selectionLens(c, r, density, dark, press, 0f, GlassConfig.Params.preset(GlassConfig.Style.LIQUID));
    }

    private static final Paint dropFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint dropSheen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint dropRim = new Paint(Paint.ANTI_ALIAS_FLAG);

    /**
     * A liquid glass drop or capsule pill on a chat header (back, call, video, title pill),
     * controlled by the active {@link GlassConfig.Params}. Main thread only.
     */
    public static void chatDrop(Canvas c, RectF r, float radius, float density, boolean dark,
                                int baseColor, GlassConfig.Params p) {
        chatDrop(c, r, radius, density, dark, baseColor, p, 0);
    }

    public static void chatDrop(Canvas c, RectF r, float radius, float density, boolean dark,
                                int baseColor, GlassConfig.Params p, int accentOverride) {
        if (r.isEmpty()) return;
        if (p == null) p = GlassConfig.Params.preset(GlassConfig.Style.LIQUID);
        float rad = Math.min(radius, Math.min(r.width(), r.height()) / 2f);

        if (p.shadow > 0) shadow(c, r, rad, density, dark, p);

        dropFill.setStyle(Paint.Style.FILL);
        int tintRgb = resolveTintColor(baseColor, dark, p, accentOverride) & 0x00FFFFFF;
        if (p.style == GlassConfig.Style.SOLID) {
            int solidBg = dark ? blendRgb(baseColor, 0xFF282C34, 0.55f) : blendRgb(baseColor, 0xFFE9EDF2, 0.7f);
            if (p.tintMode != GlassConfig.TintMode.AUTO) solidBg = resolveTintColor(solidBg, dark, p, accentOverride);
            dropFill.setColor(solidBg | 0xFF000000);
            c.drawRoundRect(r, rad, rad, dropFill);
            if (p.edgeHighlight > 0) edge(c, r, rad, density, dark, p.edgeFactor());
            return;
        }

        float t = p.tint / 100f;
        float fillAlpha = p.style == GlassConfig.Style.CLEAR
                ? (dark ? 0.08f + 0.18f * t : 0.22f + 0.25f * t)
                : p.style == GlassConfig.Style.FROSTED
                ? (dark ? 0.24f + 0.34f * t : 0.42f + 0.34f * t)
                : (dark ? 0.10f + 0.24f * t : 0.28f + 0.32f * t);
        if (p.tintMode == GlassConfig.TintMode.ACCENT || p.tintMode == GlassConfig.TintMode.CUSTOM) {
            dropFill.setColor((Math.round(255 * fillAlpha) << 24) | tintRgb);
        } else if (p.tintMode == GlassConfig.TintMode.NEUTRAL) {
            int neutralRgb = dark ? 0x001E222A : 0x00F5F7FB;
            dropFill.setColor((Math.round(255 * fillAlpha) << 24) | neutralRgb);
        } else {
            dropFill.setColor((Math.round(255 * fillAlpha) << 24) | 0x00FFFFFF);
        }
        c.drawRoundRect(r, rad, rad, dropFill);
        if (!dark) {
            dropFill.setColor((Math.round(255 * (0.04f + 0.05f * t)) << 24));
            c.drawRoundRect(r, rad, rad, dropFill);
        }

        if (p.glassGlow > 0) {
            float gf = p.glowFactor();
            dropSheen.setStyle(Paint.Style.FILL);
            int topA = Math.round(255 * (dark ? 0.16f : 0.36f) * gf);
            int botA = Math.round(255 * (dark ? 0.10f : 0.06f) * gf);
            long dsk = mix(mix(mix(1125899906842597L, r.top), r.bottom), (topA << 8) | botA);
            LinearGradient dsg = dropSheenCache.get(dsk);
            if (dsg == null) {
                dsg = dropSheenCache.put(dsk, new LinearGradient(0, r.top, 0, r.bottom,
                        new int[]{(topA << 24) | 0x00FFFFFF, 0x00FFFFFF, 0x00000000, (botA << 24)},
                        new float[]{0f, 0.45f, 0.72f, 1f}, Shader.TileMode.CLAMP));
            }
            dropSheen.setShader(dsg);
            c.drawRoundRect(r, rad, rad, dropSheen);
        }

        if (p.edgeHighlight > 0) {
            float ef = p.edgeFactor();
            float sw = Math.max(1f, density * 1.0f);
            dropRim.setStyle(Paint.Style.STROKE);
            dropRim.setStrokeWidth(sw);
            int c0 = (Math.round(255 * (dark ? 0.72f : 1.0f) * ef) << 24) | 0x00FFFFFF;
            int c1 = (Math.round(255 * (dark ? 0.16f : 0.24f) * ef) << 24) | 0x00FFFFFF;
            int c2 = (Math.round(255 * (dark ? 0.12f : 0.10f) * ef) << 24) | (dark ? 0x00FFFFFF : 0x00000000);
            int c3 = (Math.round(255 * (dark ? 0.50f : 0.26f) * ef) << 24) | (dark ? 0x00FFFFFF : 0x00000000);
            long drk = mix(mix(mix(mix(mix(mix(mix(3367900313L, r.left), r.top), r.right), r.bottom),
                    c0), c1), c3);
            LinearGradient drg = dropRimCache.get(drk);
            if (drg == null) {
                drg = dropRimCache.put(drk, new LinearGradient(r.left, r.top, r.right, r.bottom,
                        new int[]{c0, c1, c2, c3}, new float[]{0f, 0.35f, 0.65f, 1f}, Shader.TileMode.CLAMP));
            }
            dropRim.setShader(drg);
            tmp.set(r);
            tmp.inset(sw / 2f, sw / 2f);
            float rr = Math.max(0f, rad - sw / 2f);
            c.drawRoundRect(tmp, rr, rr, dropRim);
        }
    }

    /** Legacy chatDrop overload. */
    public static void chatDrop(Canvas c, RectF r, float radius, float density, boolean dark) {
        chatDrop(c, r, radius, density, dark, dark ? Color.BLACK : Color.WHITE,
                GlassConfig.Params.preset(GlassConfig.Style.LIQUID));
    }

    // ---------------------------------------------------------------------------------------------
    // Glass over a playing video (Reels): no sampling, the material is drawn
    // ---------------------------------------------------------------------------------------------

    /** Base colour of the dark material glass shows over a video (like iOS over video). */
    static final int VIDEO_MATERIAL = 0xFF1C1C1E;

    private static final Paint frostFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint frostVeil = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint frostBand = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Path frostClip = new Path();
    private static final GradCache frostVeilCache = new GradCache();
    private static BlurMaskFilter frostBandFilter;
    private static int frostBandBucket = -1;

    /**
     * Glass over a video that can't be sampled: a reel's SurfaceView can't go into a blur (the
     * reel freezes on its cover). Draws the chosen style instead: a dark translucent frost that
     * gets thicker with the blur and tint sliders, a milky top veil (more with blur and
     * vibrancy), and for Liquid a soft bright band along the edge where the lens would bend the
     * light. Clear and Solid draw nothing here and return false, the caller keeps its own fill.
     * Main thread only, no allocations once the gradient is cached.
     */
    public static boolean videoFrost(Canvas c, RectF r, float radius, float density, GlassConfig.Params p) {
        if (p == null || r.isEmpty()) return false;
        if (p.style != GlassConfig.Style.LIQUID && p.style != GlassConfig.Style.FROSTED) return false;
        float rad = Math.max(0f, Math.min(radius, Math.min(r.width(), r.height()) / 2f));
        float b = p.blur / 100f, t = p.tint / 100f, v = p.vibrancy / 100f;
        boolean frosted = p.style == GlassConfig.Style.FROSTED;
        float alpha = frosted ? 0.32f + 0.24f * b + 0.10f * t : 0.28f + 0.20f * b + 0.10f * t;
        alpha = Math.max(0.22f, Math.min(0.74f, alpha));
        int rgb = resolveTintColor(VIDEO_MATERIAL, true, p) & 0x00FFFFFF;
        frostFill.setStyle(Paint.Style.FILL);
        frostFill.setShader(null);
        frostFill.setColor((Math.round(255 * alpha) << 24) | rgb);
        c.drawRoundRect(r, rad, rad, frostFill);

        // A blurred backdrop is brighter and flatter than the raw video: a milky top veil.
        int veilA = Math.round(255 * Math.min(0.20f, 0.04f + 0.06f * b + 0.06f * v));
        if (veilA > 0) {
            long k = mix(mix(mix(7046029254386353L, r.top), r.bottom), veilA);
            LinearGradient g = frostVeilCache.get(k);
            if (g == null) {
                g = frostVeilCache.put(k, new LinearGradient(0, r.top, 0, r.bottom,
                        new int[]{(veilA << 24) | 0x00FFFFFF, ((veilA / 3) << 24) | 0x00FFFFFF, 0x00FFFFFF},
                        new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            }
            frostVeil.setStyle(Paint.Style.FILL);
            frostVeil.setShader(g);
            c.drawRoundRect(r, rad, rad, frostVeil);
        }

        // Liquid: a soft inner bright band stands in for the lens bending light at the edge.
        if (!frosted && p.refraction > 0) {
            float rf = p.refraction / 100f;
            float band = Math.min(rad, (3f + 7f * rf) * density);
            int bandA = Math.round(255 * Math.min(0.22f, (0.06f + 0.10f * rf) * (0.6f + 0.4f * p.lensDepth())));
            if (band >= 1f && bandA > 0) {
                int bucket = Math.round(band);
                if (frostBandFilter == null || frostBandBucket != bucket) {
                    frostBandFilter = new BlurMaskFilter(Math.max(1f, band * 0.6f), BlurMaskFilter.Blur.NORMAL);
                    frostBandBucket = bucket;
                }
                int save = c.save();
                frostClip.rewind();
                frostClip.addRoundRect(r, rad, rad, Path.Direction.CW);
                c.clipPath(frostClip);
                frostBand.setStyle(Paint.Style.STROKE);
                frostBand.setStrokeWidth(band);
                frostBand.setMaskFilter(frostBandFilter);
                frostBand.setColor((bandA << 24) | 0x00FFFFFF);
                c.drawRoundRect(r, rad, rad, frostBand);
                c.restoreToCount(save);
            }
        }
        return true;
    }

    /**
     * A round glass drop behind a control over a playing video (the Reels side buttons): the
     * {@link #videoFrost} material for Liquid/Frosted, a faint tinted bubble for Clear, a dark
     * tonal disc for Solid, then the style's glow and rim. Gradients are cached by position, so
     * draw every drop of one size at the same spot (translate the canvas first). Main thread only.
     */
    public static void videoDrop(Canvas c, RectF r, float density, GlassConfig.Params p) {
        if (r.isEmpty()) return;
        if (p == null) p = GlassConfig.Params.preset(GlassConfig.Style.LIQUID);
        float rad = Math.min(r.width(), r.height()) / 2f;
        if (p.shadow > 0) shadow(c, r, rad, density, true, p);
        int rgb = resolveTintColor(VIDEO_MATERIAL, true, p) & 0x00FFFFFF;
        if (p.style == GlassConfig.Style.SOLID) {
            frostFill.setStyle(Paint.Style.FILL);
            frostFill.setShader(null);
            frostFill.setColor(0xDB000000 | rgb);
            c.drawRoundRect(r, rad, rad, frostFill);
            if (p.edgeHighlight > 0) edge(c, r, rad, density, true, p.edgeFactor());
            return;
        }
        if (!videoFrost(c, r, rad, density, p)) {
            float t = p.tint / 100f;
            frostFill.setStyle(Paint.Style.FILL);
            frostFill.setShader(null);
            frostFill.setColor((Math.round(255 * (0.10f + 0.16f * t)) << 24) | rgb);
            c.drawRoundRect(r, rad, rad, frostFill);
        }
        if (p.glassGlow > 0) glow(c, r, rad, density, true, p);
        if (p.edgeHighlight > 0) rim(c, r, rad, density, true, p);
    }

    // ---------------------------------------------------------------------------------------------
    // Hardware-safe backdrop recording (avoids SurfaceView video holes & Ripple RenderThread crashes)
    // ---------------------------------------------------------------------------------------------

    /** Optional hooks for backdrop recording (e.g. skipping sheet dimmers or filling shrunk reels). */
    interface BackdropIntercept {
        boolean skipSibling(View s);
        boolean drawGroupContent(Canvas rc, ViewGroup g);
    }

    /** Ancestor path of {@link #hasSurfaceVideoBehind}, reused: it runs on every bar frame. */
    private static final View[] videoPath = new View[24];

    /**
     * Fast check whether an unoccluded, visible {@link android.view.SurfaceView} (e.g. Reels video)
     * lies behind {@code target} overlapping window rect {@code [left, top, right, bottom]}.
     * Walks siblings top-down (closest first) and stops at an opaque covering sibling so an
     * obscured SurfaceView behind another tab never disables real blur. Accumulates local bounds
     * downward instead of calling getLocationInWindow() on every node.
     */
    static boolean hasSurfaceVideoBehind(View target, float left, float top, float right, float bottom, int[] scratch) {
        if (target == null || left >= right || top >= bottom) return false;
        View[] path = videoPath;
        int len = 0;
        try {
            View cur = target;
            while (cur != null && len < path.length) {
                path[len++] = cur;
                if (cur.getId() == android.R.id.content) break;
                ViewParent p = cur.getParent();
                cur = p instanceof View pv ? pv : null;
            }
            // Walk from closest parent outward, siblings top-down (highest draw order first).
            for (int level = 1; level < len; level++) {
                if (!(path[level] instanceof ViewGroup parent)) break;
                View branch = path[level - 1];
                int idx = parent.indexOfChild(branch);
                for (int i = idx - 1; i >= 0; i--) {
                    View s = parent.getChildAt(i);
                    if (s.getVisibility() != View.VISIBLE || s.getAlpha() <= 0f
                            || s.getWidth() <= 0 || s.getHeight() <= 0) continue;
                    s.getLocationInWindow(scratch);
                    float sx = scratch[0], sy = scratch[1];
                    float sw = s.getWidth() * Math.abs(s.getScaleX());
                    float sh = s.getHeight() * Math.abs(s.getScaleY());
                    if (sx >= right || sy >= bottom || sx + sw <= left || sy + sh <= top) continue;
                    int hit = scanSurfaceVideo(s, sx, sy, left, top, right, bottom, 0);
                    if (hit > 0) return true;
                    if (hit < 0) return false; // covered by an opaque non-video view above any video
                }
            }
            return false;
        } finally {
            java.util.Arrays.fill(path, 0, len, null);
        }
    }

    /**
     * Returns +1 if a visible SurfaceView overlaps the rect, -1 if an opaque non-video sibling
     * completely covers the rect without containing a SurfaceView, or 0 otherwise.
     */
    private static int scanSurfaceVideo(View v, float vx, float vy,
                                        float left, float top, float right, float bottom, int depth) {
        if (v == null || depth > 24 || v.getVisibility() != View.VISIBLE
                || v.getAlpha() <= 0f || v.getWidth() <= 0 || v.getHeight() <= 0) return 0;
        float vw = v.getWidth() * Math.abs(v.getScaleX());
        float vh = v.getHeight() * Math.abs(v.getScaleY());
        if (vx >= right || vy >= bottom || vx + vw <= left || vy + vh <= top) return 0;
        if (v instanceof android.view.SurfaceView) return 1;
        if (v instanceof ViewGroup g) {
            float cl = left, ct = top, cr = right, cb = bottom;
            if (g.getClipChildren()) {
                cl = Math.max(cl, vx);
                ct = Math.max(ct, vy);
                cr = Math.min(cr, vx + vw);
                cb = Math.min(cb, vy + vh);
                if (cl >= cr || ct >= cb) return 0;
            }
            float sx = g.getScaleX(), sy = g.getScaleY();
            for (int i = g.getChildCount() - 1; i >= 0; i--) {
                View ch = g.getChildAt(i);
                if (ch.getVisibility() != View.VISIBLE || ch.getAlpha() <= 0f
                        || ch.getWidth() <= 0 || ch.getHeight() <= 0) continue;
                float cx = vx + (ch.getLeft() - g.getScrollX() + ch.getTranslationX()) * sx;
                float cy = vy + (ch.getTop() - g.getScrollY() + ch.getTranslationY()) * sy;
                int hit = scanSurfaceVideo(ch, cx, cy, cl, ct, cr, cb, depth + 1);
                if (hit != 0) return hit;
            }
        }
        if (v.getAlpha() >= 0.99f && vx <= left && vy <= top && vx + vw >= right && vy + vh >= bottom) {
            Drawable bg = v.getBackground();
            if (bg instanceof android.graphics.drawable.ColorDrawable cd && Color.alpha(cd.getColor()) == 255) {
                return -1;
            }
        }
        return 0;
    }

    /**
     * Draws every sibling rendered before {@code target}, level by level up to
     * {@code android.R.id.content}, farthest back first. Shared by sheets, popups, and chat pills.
     */
    @android.annotation.TargetApi(31)
    static void drawBehindPath(Canvas rc, View target, float ox, float oy, int bw, int bh, int[] scratch) {
        drawBehindPath(rc, target, ox, oy, bw, bh, scratch, null);
    }

    @android.annotation.TargetApi(31)
    static void drawBehindPath(Canvas rc, View target, float ox, float oy, int bw, int bh,
                               int[] scratch, BackdropIntercept intercept) {
        List<View> path = new ArrayList<>();
        View cur = target;
        while (cur != null) {
            path.add(0, cur);
            if (cur.getId() == android.R.id.content) break;
            ViewParent p = cur.getParent();
            cur = p instanceof View pv ? pv : null;
        }
        if (path.isEmpty()) return;
        View root = path.get(0);
        root.getLocationInWindow(scratch);
        int rootSave = rc.save();
        try {
            // Clip to the visible window content so off-screen pager tabs never bleed into the blur margin.
            if (root.getWidth() > 0 && root.getHeight() > 0) {
                rc.clipRect(scratch[0] - ox, scratch[1] - oy,
                        scratch[0] + root.getWidth() - ox, scratch[1] + root.getHeight() - oy);
            }
            for (int level = 0; level + 1 < path.size(); level++) {
                if (!(path.get(level) instanceof ViewGroup parent)) return;
                View branch = path.get(level + 1);
                int idx = parent.indexOfChild(branch);
                for (int i = 0; i < idx; i++) {
                    View s = parent.getChildAt(i);
                    if (intercept != null && intercept.skipSibling(s)) continue;
                    float sa = s.getAlpha();
                    if (s.getVisibility() != View.VISIBLE || sa <= 0.01f || s.getWidth() == 0) continue;
                    s.getLocationInWindow(scratch);
                    float dx = scratch[0] - ox, dy = scratch[1] - oy;
                    if (dx >= bw || dy >= bh || dx + s.getWidth() <= 0 || dy + s.getHeight() <= 0) continue;
                    int save = rc.save();
                    rc.translate(dx, dy);
                    if (sa < 0.995f) {
                        rc.saveLayerAlpha(0, 0, s.getWidth(), s.getHeight(), Math.round(255 * sa));
                    }
                    rc.translate(-s.getScrollX(), -s.getScrollY());
                    drawSkippingVideo(rc, s, 0, intercept);
                    rc.restoreToCount(save);
                }
            }
        } finally {
            rc.restoreToCount(rootSave);
        }
    }

    /**
     * Draws a view behind a glass into the blur's {@link android.graphics.RecordingCanvas} without
     * going through {@link ViewGroup#dispatchDraw} (avoids SurfaceView video freeze and
     * RenderNodeDrawable::drawBackwardsProjectedNodes SIGSEGV on Android 13+).
     */
    /**
     * Set when a blur recording drew a TextureView (Reels video). A blur only repaints when its
     * glass view is redrawn, so a TextureView frame behind it stays frozen unless the glass keeps
     * redrawing while the video is there. Main thread only; callers reset it before recording.
     */
    static boolean sawTextureVideo;

    @android.annotation.TargetApi(31)
    static void drawSkippingVideo(Canvas rc, View v) {
        drawSkippingVideo(rc, v, 0, null);
    }

    @android.annotation.TargetApi(31)
    private static void drawSkippingVideo(Canvas rc, View v, int depth, BackdropIntercept intercept) {
        if (v instanceof android.view.SurfaceView) return;
        if (v instanceof android.view.TextureView) sawTextureVideo = true;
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
        boolean handled = intercept != null && intercept.drawGroupContent(rc, g);
        if (!handled) {
            for (int pass = 0; pass < 2; pass++) for (int i = 0; i < g.getChildCount(); i++) {
                View c = g.getChildAt(i);
                if ((c.getZ() < 0f) != (pass == 0)) continue;
                float ca = c.getAlpha();
                if (c.getVisibility() != View.VISIBLE || ca <= 0.01f
                        || c.getWidth() <= 0 || c.getHeight() <= 0) continue;
                if (c instanceof android.view.SurfaceView) continue;
                boolean idMatrix = c.getMatrix().isIdentity();
                if (idMatrix && rc.quickReject(c.getLeft(), c.getTop(), c.getRight(), c.getBottom())) continue;
                int save = rc.save();
                rc.translate(c.getLeft(), c.getTop());
                if (!idMatrix) rc.concat(c.getMatrix());
                android.graphics.Rect cb = c.getClipBounds();
                if (cb != null) rc.clipRect(cb);
                if (ca < 0.995f) {
                    rc.saveLayerAlpha(0, 0, c.getWidth(), c.getHeight(), Math.round(255 * ca));
                }
                rc.translate(-c.getScrollX(), -c.getScrollY());
                drawSkippingVideo(rc, c, depth + 1, intercept);
                rc.restoreToCount(save);
            }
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

    /** Per-class answer of {@link #isComposeCanvas}: it runs for every group behind a glass, every frame. */
    private static final java.util.Map<Class<?>, Boolean> composeClasses =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static boolean isComposeCanvas(View v) {
        Class<?> c = v.getClass();
        Boolean known = composeClasses.get(c);
        if (known == null) {
            known = c.getName().contains("AndroidComposeView");
            composeClasses.put(c, known);
        }
        return known;
    }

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
