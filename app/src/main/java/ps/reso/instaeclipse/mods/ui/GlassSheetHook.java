package ps.reso.instaeclipse.mods.ui;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RecordingCanvas;
import android.graphics.RenderNode;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.SystemClock;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine;
import ps.reso.instaeclipse.mods.ui.theme.IgThemeEngine;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Glass sheets: Instagram's bottom sheets (comments, share, post ... menus and other slide-up
 * sheets) rendered through the shared {@link GlassConfig} / {@link GlassLook} system (global
 * settings with optional per-surface overrides for {@link GlassConfig.Surface#SHEETS}).
 */
public final class GlassSheetHook {
    private static final String TAG = "(InstaEclipse | GlassSheet) ";
    private static final String[] CHAIN = {"layout_container_bottom_sheet", "bottom_sheet_container",
            "bottom_sheet_content_container", "bottom_sheet_container_view"};
    private static final Set<View> watched = Collections.newSetFromMap(new WeakHashMap<>());
    /** Last non-null cover drawable seen for a video box, in case IG drops it while playing. */
    private static final Map<View, WeakReference<Drawable>> coverCache = new WeakHashMap<>();
    private static final Map<View, Drawable> clearedInner = new WeakHashMap<>();
    /** Bubble fills we recoloured, with Instagram's colour to put back when glass is turned off. */
    private static final Map<Drawable, Integer> bubbleOriginal = new WeakHashMap<>();
    private static final Map<View, Drawable> bubbleRims = new WeakHashMap<>();
    private static int sheetId, outerId, dimmerId, rootClipsId, clipsPagerId, clipsVideoId;
    private static final int[] chainIds = new int[CHAIN.length];
    private static boolean bubbleLogged, bubbleFailLogged;
    private static boolean idsResolved, logged, clearedLogged, blurFailLogged, softwareLogged;
    private static int missLogs, treeLogs;
    private static float fallbackRadius;
    private static int dumps;

    private GlassSheetHook() {}

    static boolean on() { return FeatureFlags.glassSheets && Build.VERSION.SDK_INT >= 31; }

    /**
     * Called on every activity resume (UIHookManager.setupHooks for the main and modal activities,
     * UIHookManager.noteResumed for every other Instagram activity) and on live toggle.
     *
     * <p>Instagram's bottom sheet navigator ({@code IgFragmentActivity} + its sheet controller)
     * adds an outer {@code bottom_sheet_container} holding {@code background_dimmer} and the sheet
     * ({@code layout_container_bottom_sheet}). The main activity keeps one under
     * {@code activity_and_camera_shared_views_main_container}, other activities (profiles, posts
     * and stories opened from a DM run in a {@code ModalActivity}) keep it under the decor view,
     * and fragments that stack their own sheets (DM thread, story viewer) inflate another one
     * into their own view and rename the inner sheet to a generated id. So the whole window is
     * watched and every outer container found is styled.
     */
    @SuppressLint("DiscouragedApi")
    public static void watchActivity(Activity a) {
        if (a == null || !on()) return;
        try {
            if (!idsResolved) {
                String pkg = a.getPackageName();
                sheetId = a.getResources().getIdentifier("layout_container_bottom_sheet", "id", pkg);
                outerId = a.getResources().getIdentifier("bottom_sheet_container", "id", pkg);
                dimmerId = a.getResources().getIdentifier("background_dimmer", "id", pkg);
                rootClipsId = a.getResources().getIdentifier("root_clips_layout", "id", pkg);
                clipsPagerId = a.getResources().getIdentifier("clips_viewer_view_pager", "id", pkg);
                clipsVideoId = a.getResources().getIdentifier("clips_video_container", "id", pkg);
                for (int i = 0; i < CHAIN.length; i++) chainIds[i] = a.getResources().getIdentifier(CHAIN[i], "id", pkg);
                idsResolved = true;
            }
            if (sheetId == 0 || outerId == 0 || a.getWindow() == null) return;
            View root = a.getWindow().peekDecorView();
            if (!(root instanceof ViewGroup g)) return;
            if (watched.add(root)) {
                root.getViewTreeObserver().addOnGlobalLayoutListener(() -> apply(g, false));
            }
            apply(g, true);
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ watch: " + t);
        }
    }

    /** Outer sheet containers found per window, kept: apply() runs on every layout. */
    private static final Map<View, List<WeakReference<View>>> outers = new WeakHashMap<>();
    private static final Map<View, Long> lastScan = new WeakHashMap<>();
    private static final Set<View> rescanPosted = Collections.newSetFromMap(new WeakHashMap<>());
    private static final long SCAN_GAP_MS = 120;

    /** Known outer containers of {@code root}, rescanning the window at most every {@link #SCAN_GAP_MS}. */
    private static List<View> outersOf(ViewGroup root, boolean force) {
        List<WeakReference<View>> known = outers.get(root);
        long now = SystemClock.uptimeMillis();
        Long last = lastScan.get(root);
        if (known == null || force || last == null || now - last >= SCAN_GAP_MS) {
            List<View> found = new ArrayList<>();
            scan(root, found, 0);
            known = new ArrayList<>();
            for (View v : found) known.add(new WeakReference<>(v));
            outers.put(root, known);
            lastScan.put(root, now);
        } else if (rescanPosted.add(root)) {
            // A sheet can appear inside the gap: look again once it has passed.
            root.postDelayed(() -> {
                rescanPosted.remove(root);
                if (on() && root.isAttachedToWindow()) apply(root, false);
            }, SCAN_GAP_MS);
        }
        List<View> out = new ArrayList<>(known.size());
        for (WeakReference<View> r : known) {
            View v = r.get();
            if (v != null && v.isAttachedToWindow()) out.add(v);
        }
        return out;
    }

    /** Visible-tree walk for outer sheet containers; never walks into one (sheets hold long lists). */
    private static void scan(View v, List<View> out, int depth) {
        if (depth > 40) return;
        // Kept while hidden too: the main activity's container sits GONE until a sheet opens.
        if (v.getId() == outerId && isOuter(v)) { out.add(v); return; }
        if (v.getVisibility() == View.GONE) return;
        if (v instanceof ViewGroup g) for (int i = 0; i < g.getChildCount(); i++) scan(g.getChildAt(i), out, depth + 1);
    }

    /** The outer container holds the dimmer and the sheet; the sheet's inner frame reuses the id. */
    private static boolean isOuter(View v) {
        if (!(v instanceof ViewGroup g)) return false;
        for (int i = 0; i < g.getChildCount(); i++) {
            int id = g.getChildAt(i).getId();
            if ((dimmerId != 0 && id == dimmerId) || id == sheetId) return true;
        }
        return false;
    }

    /** The sheet inside an outer container: the {@code layout_container_bottom_sheet} child, or the
     *  child holding the inner {@code bottom_sheet_container} when the id was renamed. */
    private static View sheetIn(View outer) {
        if (!(outer instanceof ViewGroup g)) return null;
        View renamed = null;
        for (int i = 0; i < g.getChildCount(); i++) {
            View ch = g.getChildAt(i);
            if (ch.getId() == sheetId) return ch;
            if (renamed == null && ch instanceof ViewGroup cg && ch.getId() != dimmerId) {
                for (int j = 0; j < cg.getChildCount(); j++) {
                    if (cg.getChildAt(j).getId() == outerId) { renamed = ch; break; }
                }
            }
        }
        return renamed;
    }

    private static void apply(ViewGroup root, boolean fromResume) {
        if (!on() || root.getChildCount() == 0) return;
        try {
            for (View outer : outersOf(root, fromResume)) {
                if (!outer.isShown()) continue;
                View sheet = sheetIn(outer);
                if (sheet != null && sheet.isShown()) applySheet(sheet, fromResume);
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ " + t);
        }
    }

    private static void applySheet(View sheet, boolean fromResume) {
        try {
            List<View> chain = new ArrayList<>();
            chain.add(sheet);
            collectChain(sheet, chain, 0);
            View carrier = null;
            int color = 0;
            for (View v : chain) {
                Drawable bg = v.getBackground();
                if (bg instanceof SheetGlass sg) { carrier = v; color = sg.color; break; }
                int c = fillColor(bg);
                if (c != 0 && Color.alpha(c) > 0) { carrier = v; color = c; break; }
            }
            if (carrier == null) {
                // Newer sheets (the share sheet on IG 460) paint the fill on an unnamed child
                // further down: take the first full-width plain fill near the sheet's top.
                View found = findFill(sheet, sheet.getWidth(), 0);
                if (found != null) {
                    // The fill can sit on a header strip only, with the body painting the same
                    // colour on its own: glass the whole sheet and clear the inner fills below.
                    // The parent holding the strip is what Instagram slides (translationY), while the
                    // sheet container itself spans the whole screen above it.
                    boolean done = found.getBackground() instanceof SheetGlass;
                    color = done ? ((SheetGlass) found.getBackground()).color : fillColor(found.getBackground());
                    carrier = done || !(found.getParent() instanceof ViewGroup pg) || pg == sheet ? found : pg;
                    if (!done && treeLogs < 2) {
                        treeLogs++;
                        StringBuilder sb = new StringBuilder();
                        tree(sheet, 0, sb);
                        ModuleLog.line(TAG + "fill below the sheet on " + name(found) + ":" + sb);
                    }
                    if (!done) {
                        float density = sheet.getResources().getDisplayMetrics().density;
                        fallbackRadius = topRadius(found.getBackground(), density);
                    }
                }
            }
            if (carrier == null) {
                if (missLogs < 3) {
                    missLogs++;
                    StringBuilder sb = new StringBuilder();
                    for (View v : chain) sb.append(' ').append(name(v)).append('=')
                            .append(v.getBackground() == null ? "-" : v.getBackground().getClass().getName());
                    sb.append(" | tree:");
                    tree(sheet, 0, sb);
                    ModuleLog.line(TAG + "no plain sheet background:" + sb);
                }
                return;
            }
            SheetGlass glass;
            if (carrier.getBackground() instanceof SheetGlass existing) {
                glass = existing;
                if (fromResume) glass.refresh(carrier);
                else if (carrier.isShown()) glass.onLayoutChanged(carrier);
            } else {
                float density = carrier.getResources().getDisplayMetrics().density;
                float r = carrier.getBackground() == null && fallbackRadius > 0
                        ? fallbackRadius : topRadius(carrier.getBackground(), density);
                glass = new SheetGlass(carrier, color, r,
                        carrier.getBackground(), density);
                carrier.setBackground(glass);
                glass.follow(carrier);
                if (!logged) {
                    logged = true;
                    ModuleLog.line(TAG + "✅ sheet glass on " + name(carrier));
                }
            }
            int remapped = color;
            if (IgThemeEngine.isActive()) {
                try { remapped = IgColorRemapEngine.remap(color); } catch (Throwable ignored) {}
            }
            clearInner(carrier, color, remapped, carrier.getWidth(), 0);
            bubbles(carrier, remapped, carrier.getWidth(), 0);
            if (dumps < 3 && carrier.getHeight() > 0) {
                dumps++;
                StringBuilder sb = new StringBuilder();
                dump(carrier, carrier.getWidth(), 0, sb);
                ModuleLog.line(TAG + "inside the sheet (#" + Integer.toHexString(color) + "):" + sb);
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ " + t);
        }
    }

    private static void clearInner(View v, int color, int remapped, int width, int depth) {
        if (!(v instanceof ViewGroup g) || depth > 8 || width <= 0) return;
        int c0 = color | 0xFF000000;
        int c1 = remapped | 0xFF000000;
        for (int i = 0; i < g.getChildCount(); i++) {
            View ch = g.getChildAt(i);
            if (ch.getWidth() < width * 0.9f) continue;
            Drawable bg = ch.getBackground();
            int c = fillColor(bg);
            // List rows (Collaborators) keep a pressed-state list whose resting state is the fill.
            if (c == 0 && bg instanceof android.graphics.drawable.StateListDrawable sl) c = fillColor(sl.getCurrent());
            if (c != 0 && Color.alpha(c) > 0) {
                int opaque = c | 0xFF000000;
                if (sameSurface(opaque, c0, c1)) {
                    if (!clearedInner.containsKey(ch)) clearedInner.put(ch, ch.getBackground());
                    ch.setBackground(null);
                    if (!clearedLogged) {
                        clearedLogged = true;
                        ModuleLog.line(TAG + "cleared inner fill on " + name(ch));
                    }
                }
            }
            clearInner(ch, color, remapped, width, depth + 1);
        }
    }

    /**
     * A fill that paints as the sheet's own surface: the same colour, or (with a custom theme)
     * another surface colour only a shade away. The Collaborators list rows use a slightly
     * different background than the sheet, which stayed solid under the glass.
     */
    private static boolean sameSurface(int opaque, int c0, int c1) {
        if (opaque == c0 || opaque == c1) return true;
        if (IgThemeEngine.isActive()) {
            try {
                int r = IgColorRemapEngine.remap(opaque) | 0xFF000000;
                if (r == c1 || close(r, c1)) return true;
            } catch (Throwable ignored) {}
        }
        return close(opaque, c0) || nearSurface(opaque, c0) || nearSurface(opaque, c1);
    }

    /** Grey-ish and only a shade lighter or darker than the sheet: a list surface, not content. */
    private static boolean nearSurface(int c, int sheet) {
        int r = Color.red(c), g = Color.green(c), b = Color.blue(c);
        int sr = Color.red(sheet), sg = Color.green(sheet), sb = Color.blue(sheet);
        if (Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b)) > 40) return false;
        if (Math.max(sr, Math.max(sg, sb)) - Math.min(sr, Math.min(sg, sb)) > 40) return false;
        return Math.abs(GlassLook.luminance(c) - GlassLook.luminance(sheet)) < 0.06f;
    }

    private static boolean close(int a, int b) {
        return Math.abs(Color.red(a) - Color.red(b)) <= 6 && Math.abs(Color.green(a) - Color.green(b)) <= 6
                && Math.abs(Color.blue(a) - Color.blue(b)) <= 6;
    }

    /**
     * Glass bubbles: the search pill and the round buttons Instagram puts on a sheet (search row,
     * create group, share/copy link/add to story circles) keep their own opaque fill, which shows
     * as dark blobs on the glass. Neutral fills close to the sheet's colour become a see-through
     * pill with a rim, like the iOS app; coloured ones (WhatsApp, Meta AI) are left alone.
     */
    private static void bubbles(View v, int sheetColor, int width, int depth) {
        if (!(v instanceof ViewGroup g) || depth > 14 || width <= 0) return;
        float density = v.getResources().getDisplayMetrics().density;
        for (int i = 0; i < g.getChildCount(); i++) {
            View ch = g.getChildAt(i);
            if (ch.getVisibility() != View.VISIBLE) continue;
            Drawable bg = ch.getBackground();
            if (bg != null && ch.getWidth() > 0 && ch.getWidth() < width * 0.9f
                    && ch.getHeight() > 0 && ch.getHeight() <= 140 * density) {
                // Instagram's own drawable is kept and only recoloured (rows rebind it later, so a
                // swapped class could crash a cast and would lose WhatsApp/Meta AI colours).
                Drawable shape = bg instanceof android.graphics.drawable.StateListDrawable sl ? sl.getCurrent() : bg;
                if (shape instanceof android.graphics.drawable.RippleDrawable rd && rd.getNumberOfLayers() > 0) shape = rd.getDrawable(0);
                else if (shape instanceof android.graphics.drawable.LayerDrawable ld && ld.getNumberOfLayers() > 0) shape = ld.getDrawable(0);
                android.content.res.ColorStateList tint = ch.getBackgroundTintList();
                boolean filtered = tint != null || bg.getColorFilter() != null || shape.getColorFilter() != null;
                if (!filtered && bg instanceof android.graphics.drawable.LayerDrawable ld
                        && !(bg instanceof android.graphics.drawable.RippleDrawable) && ld.getNumberOfLayers() > 1) {
                    // Layered circles: every plain grey layer turns see-through, coloured ones stay.
                    for (int li = 1; li < ld.getNumberOfLayers(); li++) {
                        Drawable layer = ld.getDrawable(li);
                        if (layer instanceof GradientDrawable lg && lg.getColorFilter() == null) {
                            int lc = fillColor(lg);
                            if (lc != 0 && Color.alpha(lc) > 200 && neutralNear(lc, sheetColor)) {
                                bg.mutate();
                                lg = (GradientDrawable) ld.getDrawable(li);
                                if (!bubbleOriginal.containsKey(lg)) bubbleOriginal.put(lg, lc);
                                boolean dk = GlassLook.luminance(lc | 0xFF000000) < 0.5f;
                                lg.setColor(dk ? 0x1FFFFFFF : 0x14000000);
                            }
                        }
                    }
                }
                if (filtered || !(shape instanceof GradientDrawable || shape instanceof ColorDrawable)) {
                    sampledBubble(ch, bg, shape, sheetColor, density);
                } else {
                    int c = fillColor(shape);
                    if (c != 0 && Color.alpha(c) > 200 && neutralNear(c, sheetColor)) {
                        int col = c;
                        if (IgThemeEngine.isActive()) {
                            try { col = IgColorRemapEngine.remap(col); } catch (Throwable ignored) {}
                        }
                        boolean dark = GlassLook.luminance(col | 0xFF000000) < 0.5f;
                        // LayerDrawable.mutate() swaps its layers for fresh copies: look the shape up again.
                        Drawable before = shape;
                        bg.mutate();
                        shape = shapeOf(bg);
                        // Instagram keeps the old layer and colours it per row later (WhatsApp green,
                        // Meta AI): watched in syncBubbles() so the drawn copy follows.
                        if (before != shape && shape instanceof GradientDrawable) bubbleSource.put(shape, before);
                        if (!(shape instanceof GradientDrawable || shape instanceof ColorDrawable)) continue;
                        if (!bubbleOriginal.containsKey(shape)) bubbleOriginal.put(shape, c);
                        int glassFill = dark ? 0x1FFFFFFF : 0x14000000;
                        int rimColor = dark ? 0x40FFFFFF : 0x24000000;
                        int sw = Math.max(1, Math.round(density));
                        if (shape instanceof GradientDrawable gd) {
                            gd.setColor(glassFill);
                            gd.setStroke(sw, rimColor);
                        } else {
                            // A plain colour clipped to a round outline: the rim goes on as a foreground.
                            ((ColorDrawable) shape).setColor(glassFill);
                            if (ch.getForeground() == null) {
                                GradientDrawable rim = new GradientDrawable();
                                boolean round = Math.abs(ch.getWidth() - ch.getHeight()) < 4 * density;
                                if (round) rim.setShape(GradientDrawable.OVAL);
                                else rim.setCornerRadius(ch.getHeight() / 2f);
                                rim.setColor(Color.TRANSPARENT);
                                rim.setStroke(sw, rimColor);
                                ch.setForeground(rim);
                                bubbleRims.put(ch, rim);
                            }
                        }
                        if (!bubbleLogged) {
                            bubbleLogged = true;
                            ModuleLog.line(TAG + "glass bubble on " + name(ch));
                        }
                    } else if (bubbleRims.containsKey(ch) && ch.getForeground() == bubbleRims.get(ch)
                            && (c == 0 || Color.alpha(c) > 200)) {
                        // Instagram painted its own colour again (a recycled WhatsApp circle): no rim.
                        ch.setForeground(null);
                        bubbleRims.remove(ch);
                    }
                }
            }
            bubbles(ch, sheetColor, width, depth + 1);
        }
    }

    private static final Map<Drawable, Integer> bubbleAlpha = new WeakHashMap<>();
    /** Drawn layer copy -> the layer Instagram still holds and recolours. */
    private static final Map<Drawable, Drawable> bubbleSource = new WeakHashMap<>();

    /** Before each sheet frame: a layer Instagram coloured since (brand buttons) gets its colour back. */
    static void syncBubbles() {
        if (bubbleSource.isEmpty()) return;
        for (java.util.Map.Entry<Drawable, Drawable> e : new java.util.HashMap<>(bubbleSource).entrySet()) {
            Drawable drawn = e.getKey(), src = e.getValue();
            if (!(drawn instanceof GradientDrawable gd) || src == null) continue;
            int c = fillColor(src);
            if (c == 0 || Color.alpha(c) <= 200) continue;
            Integer orig = bubbleOriginal.get(drawn);
            if (orig != null && (c | 0xFF000000) == (orig | 0xFF000000)) continue;
            if (neutralNear(c, ANY_NEUTRAL) && orig != null
                    && Math.abs(GlassLook.luminance(c | 0xFF000000) - GlassLook.luminance(orig | 0xFF000000)) < 0.18f) continue;
            gd.setColor(c);
            gd.setStroke(0, 0);
            bubbleOriginal.remove(drawn);
            bubbleSource.remove(drawn);
        }
    }
    private static android.graphics.Bitmap probe;
    private static Canvas probeCanvas;

    /**
     * Bubbles whose colour comes from a tint or colour filter (the round share buttons: one
     * drawable, coloured per row). The colour is read by drawing it into a tiny bitmap; grey ones
     * are faded to see-through with a rim, coloured ones (WhatsApp, Meta AI) are put back.
     */
    private static void sampledBubble(View ch, Drawable bg, Drawable shape, int sheetColor, float density) {
        try {
            if (probe == null) {
                probe = android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888);
                probeCanvas = new Canvas(probe);
            }
            Rect b = bg.getBounds();
            if (b.width() <= 0 || b.height() <= 0) return;
            int oldAlpha = bg.getAlpha();
            probe.eraseColor(Color.TRANSPARENT);
            int save = probeCanvas.save();
            probeCanvas.scale(4f / b.width(), 4f / b.height());
            probeCanvas.translate(-b.left, -b.top);
            if (oldAlpha != 255) bg.setAlpha(255);
            bg.draw(probeCanvas);
            if (oldAlpha != 255) bg.setAlpha(oldAlpha);
            probeCanvas.restoreToCount(save);
            int c = probe.getPixel(2, 2);
            boolean ours = bubbleAlpha.containsKey(bg);
            if (Color.alpha(c) > 200 && neutralNear(c, sheetColor)) {
                if (!ours) bubbleAlpha.put(bg, oldAlpha);
                int col = c;
                if (IgThemeEngine.isActive()) {
                    try { col = IgColorRemapEngine.remap(col); } catch (Throwable ignored) {}
                }
                boolean dark = GlassLook.luminance(col | 0xFF000000) < 0.5f;
                if (bg.getAlpha() != 80) bg.setAlpha(80);
                addRim(ch, shape, density, dark);
                if (!bubbleLogged) {
                    bubbleLogged = true;
                    ModuleLog.line(TAG + "glass bubble on " + name(ch));
                }
            } else if (Color.alpha(c) > 200) {
                if (ours) { bg.setAlpha(bubbleAlpha.remove(bg)); }
                if (shape instanceof GradientDrawable gd && bubbleOriginal.containsKey(gd)) {
                    // Recoloured before Instagram tinted it (WhatsApp green): stock look again.
                    gd.setColor(bubbleOriginal.remove(gd));
                    gd.setStroke(0, 0);
                }
                if (bubbleRims.containsKey(ch) && ch.getForeground() == bubbleRims.get(ch)) {
                    ch.setForeground(null);
                    bubbleRims.remove(ch);
                }
            }
        } catch (Throwable t) {
            if (!bubbleFailLogged) {
                bubbleFailLogged = true;
                ModuleLog.line(TAG + "⚠️ bubble sample: " + t);
            }
        }
    }

    /** The drawable that paints the fill: current state, ripple content or first layer. */
    private static Drawable shapeOf(Drawable bg) {
        Drawable shape = bg instanceof android.graphics.drawable.StateListDrawable sl ? sl.getCurrent() : bg;
        if (shape instanceof android.graphics.drawable.RippleDrawable rd && rd.getNumberOfLayers() > 0) shape = rd.getDrawable(0);
        else if (shape instanceof android.graphics.drawable.LayerDrawable ld && ld.getNumberOfLayers() > 0) shape = ld.getDrawable(0);
        return shape;
    }

    private static void addRim(View ch, Drawable shape, float density, boolean dark) {
        if (ch.getForeground() != null) return;
        GradientDrawable rim = new GradientDrawable();
        boolean round = (shape instanceof GradientDrawable gd && gd.getShape() == GradientDrawable.OVAL)
                || Math.abs(ch.getWidth() - ch.getHeight()) < 4 * density;
        if (round) rim.setShape(GradientDrawable.OVAL);
        else rim.setCornerRadius(ch.getHeight() / 2f);
        rim.setColor(Color.TRANSPARENT);
        rim.setStroke(Math.max(1, Math.round(density)), dark ? 0x40FFFFFF : 0x24000000);
        ch.setForeground(rim);
        bubbleRims.put(ch, rim);
    }

    private static final Set<View> pageBubbleRoots = Collections.newSetFromMap(new WeakHashMap<>());

    /** Puts Instagram's own colour back on every bubble we recoloured. */
    static void restoreBubbles() {
        for (java.util.Map.Entry<Drawable, Integer> e : new java.util.HashMap<>(bubbleOriginal).entrySet()) {
            Drawable d = e.getKey();
            if (d instanceof GradientDrawable gd) { gd.setColor(e.getValue()); gd.setStroke(0, 0); }
            else if (d instanceof ColorDrawable cd) cd.setColor(e.getValue());
        }
        for (java.util.Map.Entry<Drawable, Integer> e : new java.util.HashMap<>(bubbleAlpha).entrySet()) {
            if (e.getKey() != null) e.getKey().setAlpha(e.getValue());
        }
        bubbleAlpha.clear();
        for (java.util.Map.Entry<View, Drawable> e : new java.util.HashMap<>(bubbleRims).entrySet()) {
            if (e.getKey() != null && e.getKey().getForeground() == e.getValue()) e.getKey().setForeground(null);
        }
        bubbleRims.clear();
        bubbleOriginal.clear();
        bubbleSource.clear();
    }

    /** Any grey: pages without a sheet colour to compare with (profile header buttons). */
    static final int ANY_NEUTRAL = 0x00ABCDEF;

    /** Glass bubbles on a page's own buttons (the profile header), see {@link #bubbles}. */
    static void pageBubbles(View root, java.util.function.BooleanSupplier stillOn) {
        try {
            if (pageBubbleRoots.add(root)) {
                GlassLive.register(root, () -> { if (!stillOn.getAsBoolean()) restoreBubbles(); });
            }
            // Fills matching the page itself are invisible in stock (the stats row's press
            // shapes): only ones that stand out from the page become bubbles.
            int page = pageColor(root);
            minDiff = 0.012f;
            try {
                bubbles(root, page != 0 ? page : ANY_NEUTRAL, root.getWidth(), 0);
            } finally {
                minDiff = 0f;
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ page bubbles: " + t);
        }
    }

    private static float minDiff;

    /** First opaque plain fill behind {@code v}, walking up to the window. */
    private static int pageColor(View v) {
        for (android.view.ViewParent p = v.getParent(); p instanceof View pv; p = pv.getParent()) {
            int c = fillColor(pv.getBackground());
            if (c != 0 && Color.alpha(c) == 255) return c;
        }
        try {
            android.util.TypedValue tv = new android.util.TypedValue();
            if (v.getContext().getTheme().resolveAttribute(android.R.attr.windowBackground, tv, true)
                    && tv.type >= android.util.TypedValue.TYPE_FIRST_COLOR_INT && tv.type <= android.util.TypedValue.TYPE_LAST_COLOR_INT) {
                return tv.data;
            }
        } catch (Throwable ignored) {}
        return 0;
    }

    /** Grey-ish and within a small brightness step of the sheet: a surface, not a brand colour. */
    private static boolean neutralNear(int c, int sheet) {
        // Chroma, not saturation: Instagram's dark blue-grey surfaces (#10202b) are very
        // saturated in HSV terms yet plainly grey to the eye.
        int r = Color.red(c), g = Color.green(c), b = Color.blue(c);
        if (Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b)) > 48) return false;
        if (sheet == ANY_NEUTRAL) return true;
        float d = Math.abs(GlassLook.luminance(c | 0xFF000000) - GlassLook.luminance(sheet | 0xFF000000));
        return d < 0.18f && d >= minDiff;
    }

    private static void dump(View v, int width, int depth, StringBuilder sb) {
        if (!(v instanceof ViewGroup g) || depth > 8 || sb.length() > 1500) return;
        for (int i = 0; i < g.getChildCount(); i++) {
            View ch = g.getChildAt(i);
            if (ch.getWidth() < width * 0.9f) continue;
            Drawable bg = ch.getBackground();
            if (bg != null) {
                int c = fillColor(bg);
                sb.append(' ').append(depth).append(':').append(name(ch)).append('=')
                        .append(c != 0 ? "#" + Integer.toHexString(c) : bg.getClass().getSimpleName());
            }
            dump(ch, width, depth + 1, sb);
        }
    }

    /** First full-width descendant with an opaque plain fill, in a breadth-first order. */
    private static View findFill(View root, int width, int unused) {
        if (width <= 0) return null;
        List<View> level = new ArrayList<>();
        level.add(root);
        for (int depth = 0; depth < 8 && !level.isEmpty(); depth++) {
            List<View> next = new ArrayList<>();
            for (View v : level) {
                if (!(v instanceof ViewGroup g)) continue;
                for (int i = 0; i < g.getChildCount(); i++) {
                    View ch = g.getChildAt(i);
                    if (ch.getVisibility() != View.VISIBLE || ch.getWidth() < width * 0.9f) continue;
                    if (ch.getTop() > ch.getResources().getDisplayMetrics().density * 48) continue;
                    Drawable bg = ch.getBackground();
                    if (bg instanceof SheetGlass) return ch;
                    int c = fillColor(bg);
                    if (c != 0 && Color.alpha(c) == 255) return ch;
                    next.add(ch);
                }
            }
            level = next;
        }
        return null;
    }

    private static void tree(View v, int depth, StringBuilder sb) {
        if (depth > 7 || sb.length() > 2500) return;
        Drawable bg = v.getBackground();
        sb.append(' ').append(depth).append(':').append(v.getClass().getSimpleName()).append('/').append(name(v))
                .append('[').append(v.getWidth()).append('x').append(v.getHeight()).append('@').append(v.getTop()).append(']');
        if (bg != null) {
            int c = fillColor(bg);
            sb.append('=').append(c != 0 ? "#" + Integer.toHexString(c) : bg.getClass().getSimpleName());
        }
        if (v instanceof ViewGroup g) for (int i = 0; i < g.getChildCount(); i++) tree(g.getChildAt(i), depth + 1, sb);
    }

    private static void collectChain(View v, List<View> out, int depth) {
        if (depth > 6) return;
        int id = v.getId();
        if (depth > 0) for (int cid : chainIds) if (cid != 0 && cid == id) { out.add(v); break; }
        if (v instanceof ViewGroup g) for (int i = 0; i < g.getChildCount(); i++) collectChain(g.getChildAt(i), out, depth + 1);
    }

    private static String name(View v) {
        try { return v.getResources().getResourceEntryName(v.getId()); } catch (Throwable t) { return v.getClass().getSimpleName(); }
    }

    private static int fillColor(Drawable d) {
        if (d instanceof ColorDrawable cd) return cd.getColor();
        if (d instanceof GradientDrawable gd && gd.getColor() != null) return gd.getColor().getDefaultColor();
        return 0;
    }

    private static float topRadius(Drawable d, float density) {
        if (d instanceof GradientDrawable gd) {
            try {
                float[] radii = gd.getCornerRadii();
                if (radii != null && radii.length > 0) return radii[0];
            } catch (Throwable ignored) {}
            try { if (gd.getCornerRadius() > 0) return gd.getCornerRadius(); } catch (Throwable ignored) {}
        }
        return 0f;
    }

    /** Glass background of one bottom sheet, wired live to {@link GlassConfig.Surface#SHEETS}. */
    static final class SheetGlass extends Drawable {
        final int color;
        private final WeakReference<View> host;
        private final float radius, density;
        private final Drawable original;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final int[] loc = new int[2];
        private final int[] other = new int[2];
        private final SheetBackdrop backdrop = new SheetBackdrop();
        private Object clipNode, blurNode, lensShader;
        private int effectKey = Integer.MIN_VALUE;
        private boolean drawing, wasShown;
        private int drawnX = Integer.MIN_VALUE, drawnY = Integer.MIN_VALUE;
        private int drawnW = -1, drawnH = -1;
        private long lastLayoutRefreshAt;
        private final Runnable settle;

        SheetGlass(View host, int color, float radius, Drawable original, float density) {
            this.host = new WeakReference<>(host);
            this.color = color;
            this.radius = radius;
            this.original = original;
            this.density = density;
            this.settle = () -> {
                View v = this.host.get();
                if (v != null && on() && v.getBackground() == this && v.isAttachedToWindow() && v.isShown()) {
                    v.invalidate();
                }
            };
            GlassLive.register(host, () -> {
                effectKey = Integer.MIN_VALUE;
                View v = this.host.get();
                if (!on()) {
                    for (java.util.Map.Entry<View, Drawable> e : new java.util.HashMap<>(clearedInner).entrySet()) {
                        if (e.getKey() != null && e.getKey().getBackground() == null) e.getKey().setBackground(e.getValue());
                    }
                    clearedInner.clear();
                    restoreBubbles();
                    if (v != null && v.getBackground() == this) v.setBackground(original);
                    return;
                }
                if (v != null && v.isAttachedToWindow()) v.invalidate();
            });
        }

        void follow(View v) {
            android.view.ViewTreeObserver.OnPreDrawListener pre = () -> {
                if (on()) {
                    try { syncBubbles(); } catch (Throwable t) { ModuleLog.line(TAG + "⚠️ bubbles sync: " + t); }
                }
                if (on() && v.getBackground() == this) {
                    boolean shown = v.isShown();
                    if (shown) {
                        v.getLocationInWindow(other);
                        int w = v.getWidth(), h = v.getHeight();
                        if (!wasShown || other[0] != drawnX || other[1] != drawnY || w != drawnW || h != drawnH) {
                            wasShown = true;
                            v.invalidate();
                            // Re-record once after slide/shrink/fade animations finish settling.
                            v.removeCallbacks(settle);
                            v.postDelayed(settle, 260);
                        }
                    } else if (wasShown) {
                        wasShown = false;
                        v.removeCallbacks(settle);
                    }
                }
                return true;
            };
            v.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View view) { view.getViewTreeObserver().addOnPreDrawListener(pre); }
                @Override public void onViewDetachedFromWindow(View view) {
                    view.getViewTreeObserver().removeOnPreDrawListener(pre);
                    view.removeCallbacks(settle);
                    wasShown = false;
                }
            });
            if (v.isAttachedToWindow()) v.getViewTreeObserver().addOnPreDrawListener(pre);
        }

        /** Called on activity resume so returning from a profile refreshes the blurred backdrop. */
        void refresh(View v) {
            if (!v.isAttachedToWindow() || !v.isShown()) return;
            v.invalidate();
            v.removeCallbacks(settle);
            v.postDelayed(settle, 260);
        }

        /** Called on host layout changes (e.g. fragment push/pop) to catch backdrop transitions. */
        void onLayoutChanged(View v) {
            long now = SystemClock.uptimeMillis();
            if (now - lastLayoutRefreshAt < 400) return;
            lastLayoutRefreshAt = now;
            v.removeCallbacks(settle);
            v.postDelayed(settle, 260);
        }

        @Override
        protected void onBoundsChange(Rect b) {
            if (original != null) original.setBounds(b);
        }

        @Override
        public void draw(Canvas c) {
            View v = host.get();
            Rect b = getBounds();
            if (!on() || v == null || b.isEmpty() || drawing || !c.isHardwareAccelerated()) {
                if (!softwareLogged && on() && v != null && !b.isEmpty() && !drawing) {
                    softwareLogged = true;
                    ModuleLog.line(TAG + "sheet drawn without glass: canvas not hardware accelerated");
                }
                if (original != null) original.draw(c);
                return;
            }
            int base = color;
            if (IgThemeEngine.isActive()) {
                try { base = IgColorRemapEngine.remap(base); } catch (Throwable ignored) {}
            }
            GlassConfig.Params p = GlassConfig.resolve(GlassConfig.Surface.SHEETS);
            boolean dark = GlassLook.luminance(base) < 0.5f;
            int tintRgb = GlassLook.resolveTintColor(base, dark, p);
            boolean solidStyle = p.style == GlassConfig.Style.SOLID;

            rect.set(b);
            rect.bottom += radius;

            v.getLocationInWindow(loc);
            drawnX = loc[0];
            drawnY = loc[1];
            drawnW = v.getWidth();
            drawnH = v.getHeight();

            boolean blurred = false;
            if (!solidStyle && GlassLook.needsBackdrop(p)) {
                drawing = true;
                try {
                    blurred = blur(c, b, v, base | 0xFF000000, p);
                } catch (Throwable t) {
                    blurred = false;
                    if (!blurFailLogged) {
                        blurFailLogged = true;
                        StackTraceElement[] st = t.getStackTrace();
                        ModuleLog.line(TAG + "⚠️ sheet blur failed, drawn without glass: " + t
                                + (st.length > 0 ? " at " + st[0] : ""));
                    }
                } finally {
                    drawing = false;
                }
                if (!blurred) {
                    if (original != null) original.draw(c);
                    return;
                }
            } else {
                blurred = true;
            }

            // Text sits on sheets: keep gentle readability lift for Liquid/Frosted while honoring 0..100%.
            float a = p.tintAlpha(dark, !solidStyle);
            if (!solidStyle && p.style != GlassConfig.Style.CLEAR && p.tint > 5) {
                a = Math.min(0.95f, a + 0.14f);
            }
            fill.setColor((tintRgb & 0x00FFFFFF) | (Math.round(255 * a) << 24));
            int save = c.save();
            c.clipRect(b);
            c.drawRoundRect(rect, radius, radius, fill);
            if (p.glassGlow > 0 && !solidStyle) {
                GlassLook.glow(c, rect, Math.max(radius, 1f), density, dark, p);
            }
            if (p.edgeHighlight > 0) {
                GlassLook.rim(c, rect, Math.max(radius, 1f), density, dark, p);
            }
            c.restoreToCount(save);
        }

        @android.annotation.TargetApi(31)
        private boolean blur(Canvas c, Rect b, View v, int opaque, GlassConfig.Params p) {
            if (clipNode == null) {
                clipNode = new RenderNode("ie_sheet_clip");
                blurNode = new RenderNode("ie_sheet_blur");
            }
            RenderNode clip = (RenderNode) clipNode;
            RenderNode blur = (RenderNode) blurNode;
            boolean lens = GlassLook.usesLens(p);
            int w = b.width(), h = b.height();
            int m = lens ? Math.round(GlassLook.MARGIN_DP * density) : 0;
            int key = (p.effectFingerprint() * 31) ^ (lens ? 1 : 0);
            int under = Math.round(radius);
            boolean moved = false;
            if (lens) {
                try {
                    if (lensShader == null) lensShader = GlassLook.newLens();
                    moved = GlassLook.setUniforms(lensShader, m, w, h + under, Math.max(radius, 1f), density, p);
                } catch (Throwable t) {
                    GlassLook.broken = true;
                    ModuleLog.line(TAG + "⚠️ lens: " + t);
                    return false;
                }
            }
            if (key != effectKey || moved) {
                try {
                    // Add a subtle readability boost over nav bar blur for dense comment text unless blur=0.
                    float blurDp = p.blur > 0 ? Math.min(36f, p.blurDp() + (p.style == GlassConfig.Style.CLEAR ? 2f : 8f)) : 0f;
                    blur.setRenderEffect(GlassLook.effect(blurDp * density, p, lens ? lensShader : null));
                } catch (Throwable t) {
                    GlassLook.broken = true;
                    ModuleLog.line(TAG + "⚠️ lens: " + t);
                    return false;
                }
                effectKey = key;
            }
            int bw = w + 2 * m, bh = h + 2 * m;
            v.getLocationInWindow(loc);
            drawnX = loc[0];
            drawnY = loc[1];
            drawnW = v.getWidth();
            drawnH = v.getHeight();
            float ox = loc[0] + b.left - m, oy = loc[1] + b.top - m;

            blur.setPosition(0, 0, bw, bh);
            GlassLook.sawTextureVideo = false;
            RecordingCanvas rc = blur.beginRecording(bw, bh);
            try {
                rc.drawColor(opaque);
                GlassLook.drawBehindPath(rc, v, ox, oy, bw, bh, other, backdrop);
            } finally {
                blur.endRecording();
            }
            clip.setPosition(b.left, b.top, b.right, b.bottom);
            Outline o = new Outline();
            o.setRoundRect(0, 0, w, h + under, radius);
            clip.setOutline(o);
            clip.setClipToOutline(true);
            RecordingCanvas cc = clip.beginRecording(w, h);
            try {
                if (m != 0) cc.translate(-m, -m);
                cc.drawRenderNode(blur);
            } finally {
                clip.endRecording();
            }
            c.drawRenderNode(clip);
            // A video playing in a TextureView behind the sheet: the blur only repaints when the
            // sheet redraws, so keep redrawing while it's there or the sheet shows a frozen frame.
            if (GlassLook.sawTextureVideo) {
                GlassLook.sawTextureVideo = false;
                v.postInvalidateOnAnimation();
                if (!loggedLiveVideo) {
                    loggedLiveVideo = true;
                    ModuleLog.line(TAG + "video behind the sheet: redrawing the blur every frame");
                }
            }
            return true;
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /**
     * Keeps sheet blur consistent over Reels and videos:
     *  - skips the sheet's own {@code background_dimmer} so it doesn't blacken the glass;
     *  - when a Reel is shrunk into the top preview for the comments sheet, draws the active Reel's
     *    cover full-bleed across the Reels backdrop so the glass sheet doesn't blur empty black;
     *  - when a full-screen Reel or feed video plays on a skipped SurfaceView with its cover hidden,
     *    paints the sibling cover drawable so the sheet still has real content to blur.
     */
    private static final class SheetBackdrop implements GlassLook.BackdropIntercept {
        private final Rect tmpRect = new Rect();

        @Override
        public boolean skipSibling(View s) {
            return dimmerId != 0 && s.getId() == dimmerId;
        }

        @Override
        public boolean drawGroupContent(Canvas rc, ViewGroup g) {
            int id = g.getId();
            if (clipsVideoId != 0 && ((rootClipsId != 0 && id == rootClipsId)
                    || (clipsPagerId != 0 && id == clipsPagerId))) {
                View vidBox = findActiveVideoBox(g, 0);
                if (vidBox != null && vidBox.getParent() instanceof ViewGroup box) {
                    ImageView cover = findCoverImageView(box, vidBox);
                    Drawable cached = cacheCover(vidBox, cover);
                    float effScale = effectiveScaleX(vidBox, g);
                    if (effScale < 0.95f) {
                        if (drawCoverFullBleed(rc, cover, cached, g.getWidth(), g.getHeight())) {
                            return true;
                        }
                    }
                }
                return false;
            }
            int count = g.getChildCount();
            if (count >= 2 && count <= 8) {
                View vidChild = findDirectVideoChild(g);
                if (vidChild != null) {
                    ImageView cover = findCoverImageView(g, vidChild);
                    Drawable cached = cacheCover(vidChild, cover);
                    boolean hidden = cover == null || cover.getVisibility() != View.VISIBLE || cover.getAlpha() < 0.95f;
                    if (hidden) {
                        int save = rc.save();
                        rc.translate(vidChild.getLeft(), vidChild.getTop());
                        drawCoverFullBleed(rc, cover, cached, vidChild.getWidth(), vidChild.getHeight());
                        rc.restoreToCount(save);
                    }
                }
            }
            return false;
        }

        private View findActiveVideoBox(View v, int depth) {
            if (depth > 20 || v.getVisibility() != View.VISIBLE || v.getAlpha() <= 0.01f
                    || v.getWidth() <= 0 || v.getHeight() <= 0) return null;
            if (v.getId() == clipsVideoId) {
                return v.getGlobalVisibleRect(tmpRect) ? v : null;
            }
            if (!(v instanceof ViewGroup g)) return null;
            View best = null;
            long bestArea = 0;
            for (int i = 0; i < g.getChildCount(); i++) {
                View found = findActiveVideoBox(g.getChildAt(i), depth + 1);
                if (found != null && found.getGlobalVisibleRect(tmpRect)) {
                    long area = (long) tmpRect.width() * tmpRect.height();
                    if (area > bestArea) {
                        bestArea = area;
                        best = found;
                    }
                }
            }
            return best;
        }

        private static float effectiveScaleX(View v, View stopAt) {
            float sx = 1f;
            for (View cur = v; cur != null && cur != stopAt;
                 cur = cur.getParent() instanceof View pv ? pv : null) {
                sx *= Math.abs(cur.getScaleX());
            }
            return sx;
        }

        private static View findDirectVideoChild(ViewGroup g) {
            for (int i = 0; i < g.getChildCount(); i++) {
                View c = g.getChildAt(i);
                if (c.getVisibility() != View.VISIBLE || c.getWidth() <= 0 || c.getHeight() <= 0) continue;
                if ((clipsVideoId != 0 && c.getId() == clipsVideoId) || hasDirectSurfaceChild(c)) return c;
            }
            return null;
        }

        private static boolean hasDirectSurfaceChild(View v) {
            if (v instanceof SurfaceView) return true;
            if (!(v instanceof ViewGroup g)) return false;
            for (int i = 0; i < g.getChildCount(); i++) {
                View ch = g.getChildAt(i);
                if (ch instanceof SurfaceView && ch.getVisibility() == View.VISIBLE) return true;
            }
            return false;
        }

        private static ImageView findCoverImageView(ViewGroup box, View vidChild) {
            int minW = vidChild.getWidth() / 2;
            int minH = vidChild.getHeight() / 2;
            ImageView best = null;
            long bestArea = -1;
            ImageView fallback = null;
            for (int i = 0; i < box.getChildCount(); i++) {
                View sib = box.getChildAt(i);
                if (sib == vidChild || !(sib instanceof ImageView iv)) continue;
                Drawable d = iv.getDrawable();
                if (d == null) continue;
                long area = (long) iv.getWidth() * iv.getHeight();
                if (iv.getWidth() >= minW && iv.getHeight() >= minH && area > bestArea) {
                    bestArea = area;
                    best = iv;
                } else if (fallback == null && iv.getWidth() == 0 && iv.getHeight() == 0
                        && !d.getClass().getSimpleName().contains("Keyframes")) {
                    fallback = iv;
                }
            }
            return best != null ? best : fallback;
        }

        private static Drawable cacheCover(View key, ImageView cover) {
            Drawable d = cover != null ? cover.getDrawable() : null;
            if (d != null) {
                coverCache.put(key, new WeakReference<>(d));
                return d;
            }
            WeakReference<Drawable> ref = coverCache.get(key);
            return ref != null ? ref.get() : null;
        }

        private static boolean drawCoverFullBleed(Canvas rc, ImageView cover, Drawable cached,
                                                  int targetW, int targetH) {
            if (targetW <= 0 || targetH <= 0) return false;
            if (cover != null && cover.getDrawable() != null && cover.getWidth() > 0 && cover.getHeight() > 0) {
                int cw = cover.getWidth(), ch = cover.getHeight();
                float s = Math.max(targetW / (float) cw, targetH / (float) ch);
                int save = rc.save();
                try {
                    rc.clipRect(0, 0, targetW, targetH);
                    rc.translate((targetW - cw * s) * 0.5f, (targetH - ch * s) * 0.5f);
                    rc.scale(s, s);
                    cover.draw(rc);
                    return true;
                } catch (Throwable ignored) {
                    return false;
                } finally {
                    rc.restoreToCount(save);
                }
            }
            Drawable d = cover != null && cover.getDrawable() != null ? cover.getDrawable() : cached;
            if (d == null) return false;
            Rect old = d.copyBounds();
            int iw = d.getIntrinsicWidth(), ih = d.getIntrinsicHeight();
            int save = rc.save();
            try {
                rc.clipRect(0, 0, targetW, targetH);
                if (iw > 0 && ih > 0) {
                    float s = Math.max(targetW / (float) iw, targetH / (float) ih);
                    int dw = Math.round(iw * s), dh = Math.round(ih * s);
                    int dx = (targetW - dw) / 2, dy = (targetH - dh) / 2;
                    d.setBounds(dx, dy, dx + dw, dy + dh);
                } else {
                    d.setBounds(0, 0, targetW, targetH);
                }
                d.draw(rc);
                return true;
            } catch (Throwable ignored) {
                return false;
            } finally {
                d.setBounds(old);
                rc.restoreToCount(save);
            }
        }
    }

    private static boolean loggedLiveVideo;
}
