#!/usr/bin/env python3
"""Generates companion palette colors + theme overlays for the Appearance studio.

Each palette is defined by four anchors (background, primary, on-surface,
on-surface-variant). Every other slot is derived by interpolation so surfaces
stay monotonic and text tokens keep their contrast relationship. Status
colors (ok/warn/error) are intentionally NOT generated: they keep the base
semantic values in every palette. Eclipse OLED is the base theme itself and
gets no overlay.
"""
import os

OUT_DIR = os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "res", "values")

# name, bg, primary, on_surface, on_surface_variant
PALETTES = [
    ("midnight",  "#05070F", "#8B7CFF", "#ECEEFA", "#9AA3C7"),
    ("forest",    "#04120B", "#52D99A", "#EAF6EF", "#93B3A4"),
    ("ocean",     "#03141D", "#45C8E8", "#E8F5FA", "#8FB3C4"),
    ("porcelain", "#121110", "#E9C48C", "#F7F1E8", "#B5A894"),
    ("amber",     "#130C03", "#F6B73C", "#FBF0DC", "#C6A87C"),
    ("slate",     "#0B0D10", "#82B4E8", "#EEF2F6", "#9AA7B4"),
    ("pastel",    "#151221", "#C4A8F5", "#F3EEFA", "#B4A6C9"),
]

# Eclipse OLED anchors (from values/colors.xml). Dark Eclipse is the base
# theme itself; only its light variant needs a generated overlay.
ECLIPSE = ("eclipse", "#000000", "#FF5F45", "#F5F5F7", "#8E8E96")


# Base status colors (values/colors.xml); light variants are darkened copies.
STATUS_BASE = {"ok": "#4CC38A", "warn": "#E5A84B", "error": "#FF6B60",
               "log_ok": "#4CC38A", "log_warn": "#E5A84B"}


def rgb(hex_color):
    h = hex_color.lstrip("#")
    return tuple(int(h[i:i + 2], 16) for i in (0, 2, 4))


def mix(a, b, t):
    ca, cb = rgb(a), rgb(b)
    return "#" + "".join("%02X" % round(x + (y - x) * t) for x, y in zip(ca, cb))


def _seed_anchor(name, seed):
    bg = mix(seed, "#000000", 0.88)
    return (name, bg, mix(seed, "#FFFFFF", 0.35),
            mix(bg, "#FFFFFF", 0.93), mix(bg, "#FFFFFF", 0.62))


# Seed palettes (Material 3 Expressive Screen UI picker seeds): anchors are
# derived from the seed with the same interpolation rules as hand palettes.
PALETTES += [_seed_anchor(n, s) for n, s in [
    ("verdant", "#1DB954"), ("violet", "#6750A4"), ("azure", "#0061A4"),
    ("emerald", "#006E1C"), ("crimson", "#BA1A1A"), ("rose", "#984061"),
    ("mauve", "#7D5260"), ("teal", "#006874"),
]]


def rel_luminance(hex_color):
    """WCAG relative luminance."""
    def channel(v):
        c = v / 255.0
        return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4
    r, g, b = rgb(hex_color)
    return 0.2126 * channel(r) + 0.7152 * channel(g) + 0.0722 * channel(b)


def contrast(a, b):
    la, lb = rel_luminance(a), rel_luminance(b)
    hi, lo = max(la, lb), min(la, lb)
    return (hi + 0.05) / (lo + 0.05)


def ensure_contrast(fg, bg, target=4.5):
    """Moves fg toward black (light bg) or white (dark bg) just enough to reach
    the WCAG target, keeping its hue. Returns fg when it already passes."""
    toward = "#000000" if rel_luminance(bg) > 0.5 else "#FFFFFF"
    for i in range(0, 101):
        cand = mix(fg, toward, i / 100.0)
        if contrast(cand, bg) >= target:
            return cand
    return mix(fg, toward, 1.0)


def best_on(fill):
    """Black or white label, whichever has more contrast on the fill."""
    return "#000000" if contrast("#000000", fill) >= contrast("#FFFFFF", fill) else "#FFFFFF"


def light_slots(p):
    """Light-mode slots derived from the same anchors: tinted near-white
    surfaces darkening with elevation, dark tinted text, and a primary dark
    enough for 4.5:1 text on the light background."""
    _, _bgd, primary, _ond, _vard = p
    W, B = "#FFFFFF", "#000000"
    bg = mix(W, primary, 0.05)
    on = mix("#101014", primary, 0.12)
    variant = ensure_contrast(mix(on, bg, 0.42), bg)
    primary_l = ensure_contrast(mix(primary, B, 0.38), bg)
    variant_surf = mix(bg, on, 0.06)
    secondary = ensure_contrast(mix(primary_l, on, 0.25), bg)
    line = mix(bg, on, 0.13)
    error_l = mix(STATUS_BASE["error"], B, 0.40)
    return {
        "primary": primary_l,
        "on_primary": best_on(primary_l),
        "primary_container": mix(primary, W, 0.75),
        "on_primary_container": mix(primary, B, 0.50),
        "secondary": secondary,
        "on_secondary": best_on(secondary),
        "secondary_container": mix(secondary, W, 0.78),
        "on_secondary_container": mix(secondary, B, 0.40),
        "background": bg,
        "surface": mix(bg, on, 0.012),
        "on_surface": on,
        "surface_variant": variant_surf,
        "on_surface_variant": variant,
        "surface_lowest": bg,
        "surface_low": mix(bg, on, 0.025),
        "surface_container": mix(bg, on, 0.04),
        "surface_high": mix(bg, on, 0.08),
        "surface_highest": mix(bg, on, 0.105),
        "outline": mix(on, bg, 0.35),
        "outline_variant": line,
        "tertiary": ensure_contrast(mix(on, bg, 0.5), bg),
        "glass_rim": "#17000000",
        "glass_fill": mix(bg, on, 0.04),
        "glass_fill_raised": variant_surf,
        "glass_outline": line,
        "glass_chrome": mix(bg, on, 0.04),
        "glass_chrome_fallback": mix(bg, on, 0.04),
        "glass_indicator": mix(bg, on, 0.08),
        "separator": mix(bg, on, 0.11),
        "mesh_base": bg,
        "dialog_bg": mix(bg, on, 0.04),
        "dialog_glass": "#D9" + mix(bg, on, 0.05)[1:],
        "icon_tile": variant_surf,
        "fill_tertiary": variant_surf,
        "fill_capsule": variant_surf,
        "switch_track_off": mix(bg, on, 0.17),
        "nav_item": variant,
        "ok": mix(STATUS_BASE["ok"], B, 0.45),
        "warn": mix(STATUS_BASE["warn"], B, 0.45),
        "error": error_l,
        "on_error": best_on(error_l),
        "log_ok": mix(STATUS_BASE["log_ok"], B, 0.45),
        "log_warn": mix(STATUS_BASE["log_warn"], B, 0.45),
    }


def slots(p):
    _, bg, primary, on, variant = p
    container = mix(bg, primary, 0.16)
    variant_surf = mix(bg, on, 0.09)
    return {
        "primary": primary,
        "on_primary": "#000000",
        "primary_container": container,
        "on_primary_container": on,
        "secondary": variant,
        "on_secondary": "#000000",
        "secondary_container": variant_surf,
        "on_secondary_container": on,
        "background": bg,
        "surface": mix(bg, on, 0.03),
        "on_surface": on,
        "surface_variant": variant_surf,
        "on_surface_variant": variant,
        "surface_lowest": bg,
        "surface_low": mix(bg, on, 0.045),
        "surface_container": mix(bg, on, 0.055),
        "surface_high": mix(bg, on, 0.10),
        "surface_highest": mix(bg, on, 0.14),
        "outline": variant,
        "outline_variant": "#17FFFFFF",
        "glass_fill": mix(bg, on, 0.05),
        "glass_fill_raised": variant_surf,
        "glass_outline": "#17FFFFFF",
        "glass_chrome": mix(bg, on, 0.05),
        "glass_chrome_fallback": mix(bg, on, 0.05),
        "glass_indicator": "#1FFFFFFF",
        "separator": "#17FFFFFF",
        "mesh_base": bg,
        "dialog_bg": mix(bg, on, 0.06),
        "dialog_glass": "#D9" + mix(bg, on, 0.07)[1:],
        "icon_tile": variant_surf,
        "fill_tertiary": variant_surf,
        "fill_capsule": variant_surf,
        "switch_track_off": mix(bg, on, 0.17),
        "nav_item": variant,
    }


# color slot -> theme attr overridden by the palette overlay
ATTR_FOR_SLOT = {
    "primary": "iePrimary", "on_primary": "ieOnPrimary",
    "primary_container": "iePrimaryContainer",
    "on_primary_container": "ieOnPrimaryContainer",
    "secondary": "ieSecondary", "on_secondary": "ieOnSecondary",
    "secondary_container": "ieSecondaryContainer",
    "on_secondary_container": "ieOnSecondaryContainer",
    "background": "ieBackground", "surface": "ieSurface",
    "on_surface": "ieOnSurface", "surface_variant": "ieSurfaceVariant",
    "on_surface_variant": "ieOnSurfaceVariant",
    "surface_lowest": "ieSurfaceLowest", "surface_low": "ieSurfaceLow",
    "surface_container": "ieSurfaceContainer", "surface_high": "ieSurfaceHigh",
    "surface_highest": "ieSurfaceHighest", "outline": "ieOutline",
    "outline_variant": "ieOutlineVariant", "glass_fill": "ieGlassFill",
    "tertiary": "ieTertiary", "glass_rim": "ieGlassRim",
    "glass_fill_raised": "ieGlassFillRaised", "glass_outline": "ieGlassOutline",
    "glass_chrome": "ieGlassChrome",
    "glass_chrome_fallback": "ieGlassChromeFallback",
    "glass_indicator": "ieGlassIndicator", "separator": "ieSeparator",
    "mesh_base": "ieMeshBase", "dialog_bg": "ieDialogBg",
    "dialog_glass": "ieDialogGlass", "icon_tile": "ieIconTile",
    "fill_tertiary": "ieFillTertiary", "fill_capsule": "ieFillCapsule",
    "switch_track_off": "ieSwitchTrackOff", "nav_item": "ieNavItem",
    # Light overlays only: darkened status colors for light backgrounds.
    "ok": "ieOk", "warn": "ieWarn", "error": "ieError", "on_error": "ieOnError",
    "log_ok": "ieLogOk", "log_warn": "ieLogWarn",
}


def style_name(palette_name):
    return "ThemeOverlay.IE.Palette." + palette_name.capitalize()


def main():
    colors = ['<?xml version="1.0" encoding="utf-8"?>', "<resources>",
              "    <!-- Generated by tools/gen_appearance_palettes.py - do not edit by hand. -->"]
    themes = ['<?xml version="1.0" encoding="utf-8"?>', "<resources>",
              "    <!-- Generated by tools/gen_appearance_palettes.py - do not edit by hand.",
              "         Eclipse OLED is the base theme; these overlays only remap ie* attrs. -->"]
    for p in PALETTES:
        name = p[0]
        s = slots(p)
        colors.append(f'    <!-- {name} -->')
        for slot in sorted(s):
            colors.append(f'    <color name="ie_{name}_{slot}">{s[slot]}</color>')
        themes.append(f'    <style name="{style_name(name)}" parent="IEPaletteRoot">')
        for slot in sorted(s):
            themes.append(f'        <item name="{ATTR_FOR_SLOT[slot]}">@color/ie_{name}_{slot}</item>')
        # Accent-linked tokens always follow the palette primary.
        themes.append(f'        <item name="ieSwitchOn">@color/ie_{name}_primary</item>')
        themes.append(f'        <item name="ieOnAccentTile">@color/ie_{name}_primary</item>')
        themes.append("    </style>")
    # Light variants for every palette (incl. Eclipse, whose dark form is the base theme).
    for p in [ECLIPSE] + PALETTES:
        name = p[0]
        s = light_slots(p)
        colors.append(f'    <!-- {name} light -->')
        for slot in sorted(s):
            colors.append(f'    <color name="ie_{name}_light_{slot}">{s[slot]}</color>')
        themes.append(f'    <style name="{style_name(name)}Light" parent="IEPaletteRoot">')
        for slot in sorted(s):
            themes.append(f'        <item name="{ATTR_FOR_SLOT[slot]}">@color/ie_{name}_light_{slot}</item>')
        themes.append(f'        <item name="ieSwitchOn">@color/ie_{name}_light_primary</item>')
        themes.append(f'        <item name="ieOnAccentTile">@color/ie_{name}_light_primary</item>')
        # C-22 (B8 minimum): pin the six attrs light overlays did not override
        # to exactly what the base theme resolves today (themes.xml ie* ->
        # colors.xml base tokens; these are their current light values via
        # fallback). Zero-visual-change; light-adapted values for these
        # slots are a separate owner decision, not invented here.
        themes.append('        <item name="ieOnTertiary">@color/ie_on_tertiary</item>')
        themes.append('        <item name="ieTertiaryContainer">@color/ie_tertiary_container</item>')
        themes.append('        <item name="ieOnTertiaryContainer">@color/ie_on_tertiary_container</item>')
        themes.append('        <item name="ieGlassSpecular">@color/ie_glass_specular</item>')
        themes.append('        <item name="ieGlassSheen">@color/ie_glass_sheen</item>')
        themes.append('        <item name="ieGlassEffects">true</item>')
        themes.append('        <item name="android:windowLightStatusBar">true</item>')
        themes.append('        <item name="android:windowLightNavigationBar">true</item>')
        themes.append("    </style>")
    colors.append("</resources>")
    themes.append("</resources>")
    with open(os.path.join(OUT_DIR, "colors_palettes.xml"), "w") as f:
        f.write("\n".join(colors) + "\n")
    with open(os.path.join(OUT_DIR, "themes_palettes.xml"), "w") as f:
        f.write("\n".join(themes) + "\n")
    print("wrote colors_palettes.xml, themes_palettes.xml")


if __name__ == "__main__":
    main()
