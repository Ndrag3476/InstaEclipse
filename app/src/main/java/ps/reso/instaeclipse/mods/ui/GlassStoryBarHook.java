package ps.reso.instaeclipse.mods.ui;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.DrawableWrapper;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewStub;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Glass story reply bar (switch {@code glassStoryBar}): under a story, the outlined "Send
 * message" pill becomes a frosted glass capsule and the like / comment / share buttons sit on
 * glass, like Instagram on iOS. On your own story the Activity / Share / Highlight / Mention /
 * More buttons ({@code self_reel_item_toolbar_container}) each sit on a round glass drop.
 *
 * <p>The bar on IG 460 is {@code reel_item_toolbar_footer_container} &gt;
 * {@code viewer_reel_item_toolbar_container} with {@code message_composer_container} (the pill)
 * and {@code toolbar_buttons_container} (the buttons). It sits below the story media on the dark
 * page, so nothing is sampled (a blur of black is black, and a story video's SurfaceView must
 * never go into a blur): the glass is the {@link GlassLook#chatDrop} material with the Chats
 * surface's tint, glow, rim and shadow. Both are plain backgrounds, so they follow the bar's own
 * fades and slides and cost nothing per video frame. The row gets {@code clipChildren=false} so
 * the shadows aren't cut at the pill's edge. Everything is put back when the switch goes off.
 */
public final class GlassStoryBarHook {
    private static final String TAG = "(InstaEclipse | GlassStoryBar) ";
    private static final int MAX_BUTTONS = 8;

    private static final Set<View> watchedRoots = Collections.newSetFromMap(new WeakHashMap<>());
    /** Views given a glass background, with the background they had before (may be null). */
    private static final Map<View, Drawable> originals = new WeakHashMap<>();
    private static final Map<View, ColorStateList> originalTints = new WeakHashMap<>();
    /** Rows set to clipChildren=false, with their old value. */
    private static final Map<ViewGroup, Boolean> unclipped = new WeakHashMap<>();

    private static int rootId, pagerId, composerId, buttonsId, selfBarId;
    private static boolean idsResolved, loggedWatch, loggedMissing, loggedAttach;

    private GlassStoryBarHook() {}

    static boolean on() { return FeatureFlags.glassStoryBar && Build.VERSION.SDK_INT >= 31; }

    /** Called on every resume of the main activity (UIHookManager.setupHooks) and on live toggle. */
    public static void watchActivity(Activity a) {
        if (a == null || (!on() && originals.isEmpty())) return;
        try {
            ensureIds(a);
            if (rootId == 0 || composerId == 0) {
                if (!loggedMissing) {
                    loggedMissing = true;
                    ModuleLog.line(TAG + "❌ reel_viewer_root / message_composer_container id not found");
                }
                return;
            }
            View decor = a.getWindow() == null ? null : a.getWindow().getDecorView();
            if (decor == null) return;
            if (watchedRoots.add(decor)) {
                Watcher w = new Watcher(decor);
                decor.getViewTreeObserver().addOnGlobalLayoutListener(w::onLayout);
                // Instagram swaps the bar backgrounds without a layout pass (e.g. coming back
                // from your story's Activity sheet); put the glass back before that frame draws.
                decor.getViewTreeObserver().addOnPreDrawListener(w::onPreDraw);
                GlassLive.register(decor, w::onChange);
                if (!loggedWatch) {
                    loggedWatch = true;
                    ModuleLog.line(TAG + "✅ watching the story reply bar");
                }
            }
            if (on()) {
                View root = decor.findViewById(rootId);
                if (root != null && root.isShown()) scan(root);
            } else {
                restoreAll();
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ watch: " + t);
        }
    }

    @SuppressLint("DiscouragedApi")
    private static void ensureIds(Activity a) {
        if (idsResolved) return;
        String pkg = a.getPackageName();
        android.content.res.Resources res = a.getResources();
        rootId = res.getIdentifier("reel_viewer_root", "id", pkg);
        pagerId = res.getIdentifier("view_pager", "id", pkg);
        composerId = res.getIdentifier("message_composer_container", "id", pkg);
        buttonsId = res.getIdentifier("toolbar_buttons_container", "id", pkg);
        selfBarId = res.getIdentifier("self_reel_item_toolbar_container", "id", pkg);
        idsResolved = true;
    }

    private static final class Watcher {
        private final WeakReference<View> decorRef;
        private WeakReference<View> rootRef = new WeakReference<>(null);
        private long lastSearch;

        Watcher(View decor) { decorRef = new WeakReference<>(decor); }

        void onLayout() {
            if (!on()) {
                if (!originals.isEmpty()) restoreAll();
                return;
            }
            View root = root();
            if (root == null || !root.isShown()) return;
            scan(root);
            redrawMoved();
        }

        /**
         * Buttons that appeared, vanished, moved or faded in inside the row don't re-record the
         * row's background on their own (e.g. your own story's icons fading back in after the
         * Activity sheet closes).
         */
        private void redrawMoved() {
            for (View v : originals.keySet()) {
                if (v == null || !v.isShown()) continue;
                Drawable bg = v.getBackground();
                if ((bg instanceof ButtonsGlass g && g.moved()) || (bg instanceof IconsGlass ig && ig.moved())) v.invalidate();
            }
        }

        boolean onPreDraw() {
            if (!on()) return true;
            try {
                // Closing your story's Activity sheet builds a new viewer: find it on the
                // first frames it draws, not up to half a second later.
                View r = root(40);
                if (r != null && r.isShown()) {
                    scan(r);
                    redrawMoved();
                }
            } catch (Throwable ignored) {}
            return true;
        }

        void onChange() {
            if (!on()) { restoreAll(); return; }
            View root = root();
            if (root != null && root.isShown()) scan(root);
            for (View v : originals.keySet()) if (v != null) v.invalidate();
        }

        private View root() { return root(500); }

        private View root(long minGap) {
            View r = rootRef.get();
            if (r != null && r.isAttachedToWindow()) return r;
            long now = SystemClock.uptimeMillis();
            if (now - lastSearch < minGap) return null;
            lastSearch = now;
            View decor = decorRef.get();
            r = decor == null ? null : decor.findViewById(rootId);
            rootRef = new WeakReference<>(r);
            return r;
        }
    }

    /** Each story page of the viewer's pager has its own bar; fall back to the first one. */
    private static void scan(View root) {
        View pager = pagerId == 0 ? null : root.findViewById(pagerId);
        if (pager instanceof ViewGroup vp && vp.getChildCount() > 0) {
            for (int i = 0; i < vp.getChildCount(); i++) {
                View page = vp.getChildAt(i);
                if (page != null && page.getVisibility() == View.VISIBLE) scanPage(page);
            }
        } else {
            scanPage(root);
        }
    }

    private static void scanPage(View page) {
        View pill = page.findViewById(composerId);
        if (pill != null && pill.getVisibility() == View.VISIBLE && pill.getWidth() > 0 && pill.getHeight() > 0) {
            attach(pill, true);
        }
        View buttons = buttonsId == 0 ? null : page.findViewById(buttonsId);
        if (buttons instanceof ViewGroup && buttons.getVisibility() == View.VISIBLE && buttons.getWidth() > 0) {
            attach(buttons, false);
        }
        // Your own story: Activity / Share / Highlight / Mention / More, each on a glass drop.
        View self = selfBarId == 0 ? null : page.findViewById(selfBarId);
        if (self instanceof ViewGroup && self.getVisibility() == View.VISIBLE && self.getWidth() > 0) {
            attachIcons(self);
        }
    }

    private static void attachIcons(View v) {
        Drawable bg = v.getBackground();
        if (bg instanceof IconsGlass) return;
        boolean known = originals.containsKey(v);
        Drawable original = known ? originals.get(v) : bg;
        if (bg != null && bg != original) original = bg;
        originals.put(v, original);
        if (v.getParent() instanceof ViewGroup row && !unclipped.containsKey(row)) {
            unclipped.put(row, row.getClipChildren());
            row.setClipChildren(false);
        }
        v.setBackground(new IconsGlass(v, original));
        if (!known) ModuleLog.line(TAG + "glass on your own story bar (" + v.getWidth() + "x" + v.getHeight() + ")");
    }

    /** True when your own story's bar is showing next to this row (it replaces the like button). */
    private static boolean selfBarShown(View buttons) {
        if (selfBarId == 0) return false;
        // The two bars are siblings a few levels down the same toolbar.
        android.view.ViewParent p = buttons.getParent();
        for (int up = 0; up < 4 && p instanceof ViewGroup g; up++, p = g.getParent()) {
            View self = g.findViewById(selfBarId);
            if (self != null) return self.isShown() && self.getWidth() > 0;
        }
        return false;
    }

    private static void attach(View v, boolean pill) {
        Drawable bg = v.getBackground();
        if (bg instanceof PillGlass || bg instanceof ButtonsGlass) return;
        Drawable original = originals.containsKey(v) ? originals.get(v) : bg;
        // Instagram set a new background since: that one is the stock look now.
        if (bg != null && bg != original) original = bg;
        originals.put(v, original);
        // A tint on the stock outline would tint the glass too.
        ColorStateList tint = v.getBackgroundTintList();
        if (tint != null) {
            if (!originalTints.containsKey(v)) originalTints.put(v, tint);
            v.setBackgroundTintList(null);
        }
        if (v.getParent() instanceof ViewGroup row && !unclipped.containsKey(row)) {
            unclipped.put(row, row.getClipChildren());
            row.setClipChildren(false);
        }
        v.setBackground(pill ? new PillGlass(v) : new ButtonsGlass(v, original));
        if (!loggedAttach) {
            loggedAttach = true;
            ModuleLog.line(TAG + "glass on the story " + (pill ? "reply pill" : "buttons")
                    + " (" + v.getWidth() + "x" + v.getHeight() + ")");
        }
    }

    private static void restoreAll() {
        for (Map.Entry<View, Drawable> e : new ArrayList<>(originals.entrySet())) {
            View v = e.getKey();
            if (v == null) continue;
            Drawable bg = v.getBackground();
            if (bg instanceof PillGlass || bg instanceof ButtonsGlass || bg instanceof IconsGlass) v.setBackground(e.getValue());
        }
        originals.clear();
        for (Map.Entry<View, ColorStateList> e : new ArrayList<>(originalTints.entrySet())) {
            View v = e.getKey();
            if (v != null && v.getBackgroundTintList() == null) v.setBackgroundTintList(e.getValue());
        }
        originalTints.clear();
        for (Map.Entry<ViewGroup, Boolean> e : new ArrayList<>(unclipped.entrySet())) {
            ViewGroup g = e.getKey();
            if (g != null && Boolean.TRUE.equals(e.getValue())) g.setClipChildren(true);
        }
        unclipped.clear();
    }

    private static GlassConfig.Params params() { return GlassConfig.resolve(GlassConfig.Surface.CHATS); }

    /** The reply pill: a frosted glass capsule in place of the outline. */
    private static final class PillGlass extends Drawable {
        private final float density;
        private final RectF rect = new RectF();

        PillGlass(View host) { density = host.getResources().getDisplayMetrics().density; }

        @Override
        public void draw(Canvas c) {
            Rect b = getBounds();
            if (!on() || b.isEmpty()) return;
            try {
                rect.set(b);
                GlassLook.chatDrop(c, rect, rect.height() / 2f, density, true,
                        GlassLook.VIDEO_MATERIAL, params());
            } catch (Throwable ignored) {}
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /**
     * The buttons beside the pill: a round drop under each button when they stand apart, one
     * capsule around them when they sit side by side (IG 460: like and comment touch). Drawn
     * at the row's height so it lines up with the pill.
     */
    private static final class ButtonsGlass extends DrawableWrapper {
        private final WeakReference<View> host;
        private final float density;
        private final float[] cx = new float[MAX_BUTTONS], cy = new float[MAX_BUTTONS];
        private final RectF rect = new RectF();
        private int count;
        private float drawnSig = Float.NaN;

        ButtonsGlass(View host, Drawable original) {
            super(original);
            this.host = new WeakReference<>(host);
            this.density = host.getResources().getDisplayMetrics().density;
        }

        @Override
        public void draw(Canvas c) {
            if (getDrawable() != null) super.draw(c);
            View v = host.get();
            if (v == null || !on()) return;
            try {
                // On your own story the like button under More is hidden behind the own bar,
                // which gets its own drops.
                drawnSig = sig(v);
                if (selfBarShown(v)) return;
                if (count == 0) return;
                float d = Math.min(v.getHeight(), 52f * density);
                if (d < 24f * density) return;
                GlassConfig.Params p = params();
                float gap = Float.MAX_VALUE;
                for (int i = 1; i < count; i++) gap = Math.min(gap, cx[i] - cx[i - 1]);
                if (count > 1 && gap < d + 6f * density) {
                    // One capsule around all of them.
                    float mid = 0f;
                    for (int i = 0; i < count; i++) mid += cy[i];
                    mid /= count;
                    float half = (cx[count - 1] - cx[0] + gap) / 2f;
                    float centre = (cx[0] + cx[count - 1]) / 2f;
                    half = Math.max(half, d / 2f);
                    rect.set(centre - half, mid - d / 2f, centre + half, mid + d / 2f);
                    GlassLook.chatDrop(c, rect, d / 2f, density, true, GlassLook.VIDEO_MATERIAL, p);
                } else {
                    // Every drop at the origin, so the cached gradients are shared by all of them.
                    rect.set(0f, 0f, d, d);
                    for (int i = 0; i < count; i++) {
                        int save = c.save();
                        c.translate(cx[i] - d / 2f, cy[i] - d / 2f);
                        GlassLook.chatDrop(c, rect, d / 2f, density, true, GlassLook.VIDEO_MATERIAL, p);
                        c.restoreToCount(save);
                    }
                }
            } catch (Throwable ignored) {}
        }

        /** Centres of the shown buttons, left to right; returns a signature of where they are. */
        private float locate(View v) {
            count = 0;
            if (v instanceof ViewGroup g) {
                for (int i = 0; i < g.getChildCount() && count < MAX_BUTTONS; i++) {
                    View ch = g.getChildAt(i);
                    if (ch instanceof ViewStub || ch.getVisibility() != View.VISIBLE
                            || ch.getWidth() <= 0 || ch.getHeight() <= 0) continue;
                    float x = ch.getLeft() + ch.getTranslationX() + ch.getWidth() / 2f;
                    float y = ch.getTop() + ch.getTranslationY() + ch.getHeight() / 2f;
                    int k = count;
                    while (k > 0 && cx[k - 1] > x) { cx[k] = cx[k - 1]; cy[k] = cy[k - 1]; k--; }
                    cx[k] = x;
                    cy[k] = y;
                    count++;
                }
            }
            float sig = count * 7919f + v.getWidth() * 3f + v.getHeight();
            for (int i = 0; i < count; i++) sig = sig * 1.0001f + cx[i] * 31f + cy[i];
            return sig;
        }

        /** Where the buttons are, and whether your own story's bar hides them. */
        private float sig(View v) { return locate(v) + (selfBarShown(v) ? 0.5f : 0f); }

        /** True when the buttons changed since the glass was last drawn. */
        boolean moved() {
            View v = host.get();
            return v != null && sig(v) != drawnSig;
        }

        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /**
     * Your own story's bar: a round glass drop behind every button's icon (the label stays
     * under it, on the page). Icons are found anywhere in the bar, since IG nests some buttons
     * one level deeper ({@code self_toolbar_button_container}).
     */
    private static final class IconsGlass extends DrawableWrapper {
        private final WeakReference<View> host;
        private final float density;
        private final float[] cx = new float[MAX_BUTTONS], cy = new float[MAX_BUTTONS], ca = new float[MAX_BUTTONS];
        private final RectF rect = new RectF();
        private int count;
        private float size;
        private float drawnSig = Float.NaN;

        IconsGlass(View host, Drawable original) {
            super(original);
            this.host = new WeakReference<>(host);
            this.density = host.getResources().getDisplayMetrics().density;
        }

        @Override
        public void draw(Canvas c) {
            if (getDrawable() != null) super.draw(c);
            View v = host.get();
            if (v == null || !on()) return;
            try {
                drawnSig = locate(v);
                if (count == 0) return;
                float d = Math.min(size, 52f * density);
                if (d < 24f * density) return;
                GlassConfig.Params p = params();
                rect.set(0f, 0f, d, d);
                for (int i = 0; i < count; i++) {
                    // Fade with the icon (it fades back in after the Activity sheet closes).
                    int save = ca[i] < 0.99f
                            ? c.saveLayerAlpha(cx[i] - d, cy[i] - d, cx[i] + d, cy[i] + d, Math.round(ca[i] * 255f))
                            : c.save();
                    c.translate(cx[i] - d / 2f, cy[i] - d / 2f);
                    GlassLook.chatDrop(c, rect, d / 2f, density, true, GlassLook.VIDEO_MATERIAL, p);
                    c.restoreToCount(save);
                }
            } catch (Throwable ignored) {}
        }

        private float locate(View v) {
            count = 0;
            size = Float.MAX_VALUE;
            if (v instanceof ViewGroup g) collect(g, 0f, 0f, 1f);
            if (count == 0) size = 0f;
            float sig = count * 7919f + v.getWidth() * 3f + v.getHeight();
            for (int i = 0; i < count; i++) sig = sig * 1.0001f + cx[i] * 31f + cy[i] + Math.round(ca[i] * 20f) * 0.01f;
            return sig;
        }

        /** Shown icons (ImageViews of 24dp or more) below g, in the bar's coordinates. */
        private void collect(ViewGroup g, float ox, float oy, float alpha) {
            for (int i = 0; i < g.getChildCount() && count < MAX_BUTTONS; i++) {
                View ch = g.getChildAt(i);
                if (ch instanceof ViewStub || ch.getVisibility() != View.VISIBLE
                        || ch.getWidth() <= 0 || ch.getHeight() <= 0 || ch.getAlpha() <= 0f) continue;
                float x = ox + ch.getLeft() + ch.getTranslationX();
                float y = oy + ch.getTop() + ch.getTranslationY();
                float a = alpha * Math.min(1f, ch.getAlpha());
                if (ch instanceof ViewGroup cg) {
                    collect(cg, x, y, a);
                } else if (ch instanceof android.widget.ImageView && ch.getHeight() >= 24f * density) {
                    cx[count] = x + ch.getWidth() / 2f;
                    cy[count] = y + ch.getHeight() / 2f;
                    ca[count] = a;
                    size = Math.min(size, Math.min(ch.getWidth(), ch.getHeight()));
                    count++;
                }
            }
        }

        boolean moved() {
            View v = host.get();
            return v != null && locate(v) != drawnSig;
        }

        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
