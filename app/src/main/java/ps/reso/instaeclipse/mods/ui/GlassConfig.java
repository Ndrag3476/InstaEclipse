package ps.reso.instaeclipse.mods.ui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

import ps.reso.instaeclipse.utils.feature.FeatureFlags;

/**
 * Central, system-wide Liquid Glass configuration shared across all Instagram UI surfaces
 * (navigation bar, top bar, sheets/menus, chats) and the companion/in-app live previews.
 *
 * <p>Persisted atomically in {@link FeatureFlags#glassConfigJson} (backward-compatible with
 * {@link FeatureFlags#liquidGlass}). Global parameters control every surface consistently; each
 * {@link Surface} can optionally override its own material parameters without breaking global
 * defaults. Hot-path readers call {@link #resolve(Surface)} with zero per-frame allocations.
 */
public final class GlassConfig {

    public enum Style {
        LIQUID("liquid"),
        FROSTED("frosted"),
        CLEAR("clear"),
        SOLID("solid");

        public final String id;
        Style(String id) { this.id = id; }

        public boolean isLiquidFamily() {
            return this == LIQUID || this == CLEAR;
        }

        public static Style parse(String raw, Style fallback) {
            if (raw == null) return fallback;
            for (Style s : values()) if (s.id.equalsIgnoreCase(raw)) return s;
            return fallback;
        }
    }

    public enum NavMode {
        ADAPTIVE("adaptive"),
        EXPANDED("expanded"),
        COMPACT("compact"),
        CLASSIC("classic");

        public final String id;
        NavMode(String id) { this.id = id; }

        public static NavMode parse(String raw, NavMode fallback) {
            if (raw == null) return fallback;
            for (NavMode m : values()) if (m.id.equalsIgnoreCase(raw)) return m;
            return fallback;
        }
    }

    public enum NavPosition {
        BOTTOM("bottom"),
        TOP("top");

        public final String id;
        NavPosition(String id) { this.id = id; }

        public static NavPosition parse(String raw, NavPosition fallback) {
            if (raw == null) return fallback;
            for (NavPosition p : values()) if (p.id.equalsIgnoreCase(raw)) return p;
            return fallback;
        }
    }

    public enum TintMode {
        AUTO("auto"),
        NEUTRAL("neutral"),
        ACCENT("accent"),
        CUSTOM("custom");

        public final String id;
        TintMode(String id) { this.id = id; }

        public static TintMode parse(String raw, TintMode fallback) {
            if (raw == null) return fallback;
            for (TintMode t : values()) if (t.id.equalsIgnoreCase(raw)) return t;
            return fallback;
        }
    }

    public enum Surface {
        NAV_BAR("nav"),
        TOP_BAR("top"),
        SHEETS("sheets"),
        CHATS("chats");

        public final String id;
        Surface(String id) { this.id = id; }

        public static Surface parse(String raw) {
            if (raw == null) return null;
            for (Surface s : values()) if (s.id.equalsIgnoreCase(raw)) return s;
            return null;
        }
    }

    public static final int DEFAULT_CUSTOM_TINT = 0xFF9A3D58;

    /**
     * Optical and visual parameters for a glass surface. All slider values are in {@code [0, 100]}.
     */
    public static final class Params {
        public final Style style;
        public final int blur;
        public final int refraction;
        public final int depth;
        public final int chromaticAberration;
        public final int vibrancy;
        public final int tint;
        public final TintMode tintMode;
        public final int tintColor;
        public final int edgeHighlight;
        public final int glassGlow;
        public final int shadow;
        public final boolean lensAnimation;
        public final int lensElasticity;

        public Params(Style style, int blur, int refraction, int depth, int chromaticAberration,
                      int vibrancy, int tint, TintMode tintMode, int tintColor,
                      int edgeHighlight, int glassGlow, int shadow,
                      boolean lensAnimation, int lensElasticity) {
            this.style = style == null ? Style.LIQUID : style;
            this.blur = clamp(blur);
            this.refraction = clamp(refraction);
            this.depth = clamp(depth);
            this.chromaticAberration = clamp(chromaticAberration);
            this.vibrancy = clamp(vibrancy);
            this.tint = clamp(tint);
            this.tintMode = tintMode == null ? TintMode.AUTO : tintMode;
            this.tintColor = tintColor | 0xFF000000;
            this.edgeHighlight = clamp(edgeHighlight);
            this.glassGlow = clamp(glassGlow);
            this.shadow = clamp(shadow);
            this.lensAnimation = lensAnimation;
            this.lensElasticity = clamp(lensElasticity);
        }

        /** Curated optical preset for each floating glass style. */
        public static Params preset(Style style) {
            if (style == null) style = Style.LIQUID;
            switch (style) {
                case FROSTED:
                    return new Params(Style.FROSTED,
                            72, // blur (~20dp creamy satin frost)
                            0,  // refraction
                            0,  // depth
                            0,  // chromatic aberration
                            15, // subtle vibrancy (1.18x)
                            58, // veil opacity
                            TintMode.AUTO, DEFAULT_CUSTOM_TINT,
                            30, // crisp hairline edge
                            22, // subtle top sheen
                            42, // floating shadow
                            true, 45);
                case CLEAR:
                    return new Params(Style.CLEAR,
                            8,  // whisper blur (~1dp)
                            42, // light crystal edge refraction
                            45, // medium curvature depth
                            28, // delicate corner dispersion
                            35, // vivid crystal boost (1.42x)
                            16, // very transparent veil
                            TintMode.AUTO, DEFAULT_CUSTOM_TINT,
                            86, // crisp jewel-like specular rim
                            54, // clear glass top glow + press light
                            34, // subtle shadow
                            true, 70);
                case SOLID:
                    return new Params(Style.SOLID,
                            0,  // no blur
                            0,  // no refraction
                            0,  // no depth
                            0,  // no chroma
                            0,  // neutral saturation (1.0x)
                            96, // near-opaque/solid fill
                            TintMode.AUTO, DEFAULT_CUSTOM_TINT,
                            24, // subtle elevation edge
                            10, // subtle top highlight
                            52, // elevation shadow
                            true, 50);
                case LIQUID:
                default:
                    return new Params(Style.LIQUID,
                            20, // blur (~3dp, clear lens like iOS/HyperSpring)
                            76, // strong curved slab refraction
                            56, // deep optical thickness (depth ~1.0)
                            52, // corner spectral dispersion (chroma ~0.62)
                            45, // vivid colors (1.54x saturation)
                            38, // balanced translucent veil
                            TintMode.AUTO, DEFAULT_CUSTOM_TINT,
                            74, // directional 45° specular rim
                            62, // soft volumetric glow + touch light
                            48, // floating drop shadow
                            true, 68);
            }
        }

        public Builder toBuilder() { return new Builder(this); }

        /** Maps blur slider 0..100 to blur radius in dp (0dp .. 34dp, fine control at low end). */
        public float blurDp() {
            if (style == Style.SOLID || blur <= 0) return 0f;
            float t = blur / 100f;
            return 10f * t + 24f * t * t;
        }

        /** True when this configuration uses the AGSL refraction lens shader on Android 13+. */
        public boolean usesLens() {
            return style != Style.SOLID && refraction > 0;
        }

        /** Lens edge band width in dp (6dp .. 36dp). */
        public float lensBandDp() {
            if (!usesLens()) return 0f;
            return 6f + (refraction / 100f) * 30f;
        }

        /** Refraction displacement multiplier relative to band width (0 .. 1.25). */
        public float lensAmountScale() {
            if (!usesLens()) return 0f;
            return (refraction / 100f) * 1.25f;
        }

        /** Optical thickness/dome factor (0 .. 1.8). */
        public float lensDepth() {
            return (depth / 100f) * 1.8f;
        }

        /** Corner spectral dispersion strength (0 .. 1.25). */
        public float lensChroma() {
            return (chromaticAberration / 100f) * 1.25f;
        }

        /** Saturation multiplier (1.0 .. 2.2). */
        public float vibrancyScale() {
            return 1.0f + (vibrancy / 100f) * 1.2f;
        }

        /** Surface veil alpha in 0..1 for the given theme polarity and blur availability. */
        public float tintAlpha(boolean dark, boolean blurred) {
            if (style == Style.SOLID) {
                return Math.max(0.85f, Math.min(1f, 0.85f + (tint / 100f) * 0.15f));
            }
            float t = tint / 100f;
            if (!blurred) {
                // Without hardware blur (Android 9-11 or fallback), raise minimum legibility floor.
                float floor = style == Style.CLEAR ? 0.42f : 0.56f;
                return Math.min(0.95f, floor + t * (0.95f - floor));
            }
            // Slight light-mode lift so dark icons stay crisp over bright photos without dulling 0%.
            float lightLift = (!dark && t > 0.04f) ? 0.06f * Math.min(1f, t * 2.5f) : 0f;
            return Math.min(0.96f, t * 0.92f + lightLift);
        }

        /** Specular rim alpha factor (0 .. 1). */
        public float edgeFactor() {
            return edgeHighlight / 100f;
        }

        /** Inner sheen and touch glow factor (0 .. 1). */
        public float glowFactor() {
            return glassGlow / 100f;
        }

        /** Elevation shadow factor (0 .. 1). */
        public float shadowFactor() {
            return shadow / 100f;
        }

        /** Hash of the shader/RenderEffect-relevant fields so caches rebuild only when needed. */
        public int effectFingerprint() {
            int h = style.ordinal();
            h = 31 * h + blur;
            h = 31 * h + refraction;
            h = 31 * h + depth;
            h = 31 * h + chromaticAberration;
            h = 31 * h + vibrancy;
            return h;
        }

        JsonObject toJson() {
            JsonObject o = new JsonObject();
            o.addProperty("style", style.id);
            o.addProperty("blur", blur);
            o.addProperty("refraction", refraction);
            o.addProperty("depth", depth);
            o.addProperty("chroma", chromaticAberration);
            o.addProperty("vibrancy", vibrancy);
            o.addProperty("tint", tint);
            o.addProperty("tintMode", tintMode.id);
            o.addProperty("tintColor", tintColor);
            o.addProperty("edge", edgeHighlight);
            o.addProperty("glow", glassGlow);
            o.addProperty("shadow", shadow);
            o.addProperty("lensAnim", lensAnimation);
            o.addProperty("elasticity", lensElasticity);
            return o;
        }

        static Params fromJson(JsonObject o, Params fallback) {
            if (o == null) return fallback;
            Style s = Style.parse(optString(o, "style", null), fallback.style);
            Params base = s == fallback.style ? fallback : preset(s);
            return new Params(
                    s,
                    optInt(o, "blur", base.blur),
                    optInt(o, "refraction", base.refraction),
                    optInt(o, "depth", base.depth),
                    optInt(o, "chroma", base.chromaticAberration),
                    optInt(o, "vibrancy", base.vibrancy),
                    optInt(o, "tint", base.tint),
                    TintMode.parse(optString(o, "tintMode", null), base.tintMode),
                    optInt(o, "tintColor", base.tintColor),
                    optInt(o, "edge", base.edgeHighlight),
                    optInt(o, "glow", base.glassGlow),
                    optInt(o, "shadow", base.shadow),
                    optBool(o, "lensAnim", base.lensAnimation),
                    optInt(o, "elasticity", base.lensElasticity));
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof Params p)) return false;
            return blur == p.blur && refraction == p.refraction && depth == p.depth
                    && chromaticAberration == p.chromaticAberration && vibrancy == p.vibrancy
                    && tint == p.tint && tintColor == p.tintColor && edgeHighlight == p.edgeHighlight
                    && glassGlow == p.glassGlow && shadow == p.shadow
                    && lensAnimation == p.lensAnimation && lensElasticity == p.lensElasticity
                    && style == p.style && tintMode == p.tintMode;
        }

        @Override
        public int hashCode() {
            return Objects.hash(style, blur, refraction, depth, chromaticAberration, vibrancy,
                    tint, tintMode, tintColor, edgeHighlight, glassGlow, shadow,
                    lensAnimation, lensElasticity);
        }

        public static final class Builder {
            public Style style;
            public int blur, refraction, depth, chromaticAberration, vibrancy, tint, tintColor;
            public TintMode tintMode;
            public int edgeHighlight, glassGlow, shadow, lensElasticity;
            public boolean lensAnimation;

            public Builder(Params p) {
                this.style = p.style;
                this.blur = p.blur;
                this.refraction = p.refraction;
                this.depth = p.depth;
                this.chromaticAberration = p.chromaticAberration;
                this.vibrancy = p.vibrancy;
                this.tint = p.tint;
                this.tintMode = p.tintMode;
                this.tintColor = p.tintColor;
                this.edgeHighlight = p.edgeHighlight;
                this.glassGlow = p.glassGlow;
                this.shadow = p.shadow;
                this.lensAnimation = p.lensAnimation;
                this.lensElasticity = p.lensElasticity;
            }

            /** Applies a style's curated material defaults while preserving tint mode/color & lens motion toggle. */
            public Builder applyPreset(Style s) {
                Params preset = preset(s);
                this.style = preset.style;
                this.blur = preset.blur;
                this.refraction = preset.refraction;
                this.depth = preset.depth;
                this.chromaticAberration = preset.chromaticAberration;
                this.vibrancy = preset.vibrancy;
                this.tint = preset.tint;
                this.edgeHighlight = preset.edgeHighlight;
                this.glassGlow = preset.glassGlow;
                this.shadow = preset.shadow;
                this.lensElasticity = preset.lensElasticity;
                return this;
            }

            public Params build() {
                return new Params(style, blur, refraction, depth, chromaticAberration, vibrancy,
                        tint, tintMode, tintColor, edgeHighlight, glassGlow, shadow,
                        lensAnimation, lensElasticity);
            }
        }
    }

    /** Per-component override entry. When {@link #enabled} is false, global params apply directly. */
    public static final class SurfaceOverride {
        public final boolean enabled;
        public final Params params;

        public SurfaceOverride(boolean enabled, Params params) {
            this.enabled = enabled;
            this.params = params == null ? Params.preset(Style.LIQUID) : params;
        }
    }

    /** Immutable snapshot of the complete Liquid Glass system configuration. */
    public static final class Snapshot {
        public final int version;
        public final NavMode navMode;
        public final NavPosition navPosition;
        public final Params global;
        private final EnumMap<Surface, SurfaceOverride> overrides;
        private final EnumMap<Surface, Params> resolved;

        public Snapshot(int version, NavMode navMode, NavPosition navPosition, Params global,
                        Map<Surface, SurfaceOverride> overrides) {
            this.version = version;
            this.navMode = navMode == null ? NavMode.ADAPTIVE : navMode;
            this.navPosition = navPosition == null ? NavPosition.BOTTOM : navPosition;
            this.global = global == null ? Params.preset(Style.LIQUID) : global;
            this.overrides = new EnumMap<>(Surface.class);
            if (overrides != null) {
                for (Surface s : Surface.values()) {
                    SurfaceOverride o = overrides.get(s);
                    if (o != null) this.overrides.put(s, o);
                }
            }
            this.resolved = new EnumMap<>(Surface.class);
            for (Surface s : Surface.values()) {
                this.resolved.put(s, computeResolved(s));
            }
        }

        private Params computeResolved(Surface s) {
            SurfaceOverride o = overrides.get(s);
            if (o != null && o.enabled) return o.params;
            return global;
        }

        public Params forSurface(Surface s) {
            if (s == null) return global;
            Params p = resolved.get(s);
            return p != null ? p : global;
        }

        public boolean hasOverride(Surface s) {
            SurfaceOverride o = overrides.get(s);
            return o != null && o.enabled;
        }

        public SurfaceOverride overrideFor(Surface s) {
            SurfaceOverride o = overrides.get(s);
            return o != null ? o : new SurfaceOverride(false, global);
        }

        public Snapshot withNavMode(NavMode mode) {
            return new Snapshot(NEXT_VERSION.incrementAndGet(), mode, navPosition, global, overrides);
        }

        public Snapshot withNavPosition(NavPosition pos) {
            return new Snapshot(NEXT_VERSION.incrementAndGet(), navMode, pos, global, overrides);
        }

        public Snapshot withGlobal(Params newGlobal) {
            return new Snapshot(NEXT_VERSION.incrementAndGet(), navMode, navPosition, newGlobal, overrides);
        }

        public Snapshot withOverride(Surface s, boolean enabled, Params params) {
            EnumMap<Surface, SurfaceOverride> next = new EnumMap<>(Surface.class);
            next.putAll(overrides);
            next.put(s, new SurfaceOverride(enabled, params == null ? global : params));
            return new Snapshot(NEXT_VERSION.incrementAndGet(), navMode, navPosition, global, next);
        }

        public Snapshot clearOverride(Surface s) {
            EnumMap<Surface, SurfaceOverride> next = new EnumMap<>(Surface.class);
            next.putAll(overrides);
            next.remove(s);
            return new Snapshot(NEXT_VERSION.incrementAndGet(), navMode, navPosition, global, next);
        }

        public String toJson() {
            JsonObject root = new JsonObject();
            root.addProperty("v", 1);
            root.addProperty("navMode", navMode.id);
            root.addProperty("navPos", navPosition.id);
            root.add("global", global.toJson());
            JsonObject ov = new JsonObject();
            for (Surface s : Surface.values()) {
                SurfaceOverride o = overrides.get(s);
                if (o != null && o.enabled) {
                    JsonObject so = o.params.toJson();
                    so.addProperty("enabled", true);
                    ov.add(s.id, so);
                }
            }
            if (ov.size() > 0) root.add("overrides", ov);
            return root.toString();
        }
    }

    private static final AtomicInteger NEXT_VERSION = new AtomicInteger(1);
    private static volatile Snapshot cached;
    private static volatile String cachedRaw;
    private static volatile boolean cachedLegacyLiquid;

    private GlassConfig() {}

    /** Default configuration (honors legacy liquidGlass boolean when no JSON is saved yet). */
    public static Snapshot defaults(boolean legacyLiquid) {
        return new Snapshot(NEXT_VERSION.incrementAndGet(),
                NavMode.ADAPTIVE,
                NavPosition.BOTTOM,
                Params.preset(legacyLiquid ? Style.LIQUID : Style.FROSTED),
                null);
    }

    /** Parses a JSON snapshot (falls back cleanly to defaults on empty or malformed input). */
    public static Snapshot parse(String json, boolean legacyLiquid) {
        Snapshot def = defaults(legacyLiquid);
        if (json == null || json.trim().isEmpty()) return def;
        try {
            JsonElement el = JsonParser.parseString(json);
            if (!el.isJsonObject()) return def;
            JsonObject root = el.getAsJsonObject();
            NavMode navMode = NavMode.parse(optString(root, "navMode", null), NavMode.ADAPTIVE);
            NavPosition navPos = NavPosition.parse(optString(root, "navPos", null), NavPosition.BOTTOM);
            JsonObject globalObj = root.has("global") && root.get("global").isJsonObject()
                    ? root.getAsJsonObject("global") : null;
            Params global = Params.fromJson(globalObj, def.global);
            EnumMap<Surface, SurfaceOverride> overrides = new EnumMap<>(Surface.class);
            if (root.has("overrides") && root.get("overrides").isJsonObject()) {
                JsonObject ov = root.getAsJsonObject("overrides");
                for (Surface s : Surface.values()) {
                    if (ov.has(s.id) && ov.get(s.id).isJsonObject()) {
                        JsonObject so = ov.getAsJsonObject(s.id);
                        boolean en = optBool(so, "enabled", true);
                        Params sp = Params.fromJson(so, global);
                        overrides.put(s, new SurfaceOverride(en, sp));
                    }
                }
            }
            return new Snapshot(NEXT_VERSION.incrementAndGet(), navMode, navPos, global, overrides);
        } catch (Throwable ignored) {
            return def;
        }
    }

    /** Current active configuration snapshot in the hooked Instagram process. Zero allocations on hit. */
    public static Snapshot current() {
        String raw = FeatureFlags.glassConfigJson;
        if (raw == null) raw = "";
        boolean legacy = FeatureFlags.liquidGlass;
        Snapshot snap = cached;
        if (snap != null && raw.equals(cachedRaw) && (!raw.isEmpty() || legacy == cachedLegacyLiquid)) {
            return snap;
        }
        Snapshot parsed = parse(raw, legacy);
        cachedRaw = raw;
        cachedLegacyLiquid = legacy;
        cached = parsed;
        return parsed;
    }

    /** Resolved parameters for a specific Instagram surface. */
    public static Params resolve(Surface surface) {
        return current().forSurface(surface);
    }

    /** Forces a fresh parse on the next read and bumps version so shader caches refresh. */
    public static void invalidate() {
        cached = null;
        cachedRaw = null;
    }

    /** Updates FeatureFlags directly (used by the in-Instagram menu). */
    public static void applyInHost(Snapshot snapshot) {
        if (snapshot == null) return;
        String json = snapshot.toJson();
        FeatureFlags.glassConfigJson = json;
        FeatureFlags.liquidGlass = snapshot.global.style.isLiquidFamily();
        cachedRaw = json;
        cachedLegacyLiquid = FeatureFlags.liquidGlass;
        cached = snapshot;
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(100, v));
    }

    private static String optString(JsonObject o, String k, String def) {
        if (o == null || !o.has(k)) return def;
        JsonElement e = o.get(k);
        return e.isJsonPrimitive() ? e.getAsString() : def;
    }

    private static int optInt(JsonObject o, String k, int def) {
        if (o == null || !o.has(k)) return def;
        JsonElement e = o.get(k);
        if (!e.isJsonPrimitive()) return def;
        try { return e.getAsInt(); } catch (Throwable ignored) { return def; }
    }

    private static boolean optBool(JsonObject o, String k, boolean def) {
        if (o == null || !o.has(k)) return def;
        JsonElement e = o.get(k);
        if (!e.isJsonPrimitive()) return def;
        try { return e.getAsBoolean(); } catch (Throwable ignored) { return def; }
    }
}
