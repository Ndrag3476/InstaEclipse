package ps.reso.instaeclipse.mods.ui;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.DrawableWrapper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Optional round glass drops behind the Reels side buttons: like, comment, repost, share, save,
 * the "..." menu, and our own download button above them (switch {@code glassReelsButtons}).
 *
 * <p>Nothing is sampled from the video (a reel's SurfaceView can't go into a blur, the reel
 * freezes): each drop is the {@link GlassLook#videoDrop} material in the navigation bar's glass
 * style. The column ({@code clips_ufi_component}) gets a background that draws one drop under
 * each button, so the icons and the count labels draw on top of the drops. Plain Java drawing,
 * so it works on every Android version the module supports.
 */
public final class GlassReelsButtonsHook {
    private static final String TAG = "(InstaEclipse | GlassReelsButtons) ";
    private static final String REEL_DL_TAG = "ie_reel_download";
    private static final int MAX_DROPS = 12;

    private static final Set<View> watchedRoots = Collections.newSetFromMap(new WeakHashMap<>());
    /** Views we put drops on, with the background they had before (may be null). */
    private static final Map<View, Drawable> originals = new WeakHashMap<>();

    private static int pagerId, ufiId, musicId;
    private static int[] buttonIds = new int[0];
    private static boolean idsResolved, loggedWatch, loggedMissing, loggedDrops;

    private GlassReelsButtonsHook() {}

    static boolean on() { return FeatureFlags.glassReelsButtons; }

    public static void watchActivity(Activity a) {
        if (a == null || (!on() && originals.isEmpty())) return;
        try {
            ensureIds(a);
            if (pagerId == 0 || ufiId == 0) {
                if (!loggedMissing) {
                    loggedMissing = true;
                    ModuleLog.line(TAG + "❌ clips_ufi_component / clips_viewer_view_pager id not found");
                }
                return;
            }
            View root = a.getWindow() == null ? null : a.getWindow().getDecorView();
            if (root == null) return;
            if (watchedRoots.add(root)) {
                Watcher w = new Watcher(root);
                root.getViewTreeObserver().addOnGlobalLayoutListener(w::onLayout);
                GlassLive.register(root, w::onChange);
                if (!loggedWatch) {
                    loggedWatch = true;
                    ModuleLog.line(TAG + "✅ watching the Reels side buttons (clips_ufi_component, "
                            + buttonIds.length + " button ids known)");
                }
            }
            View pager = root.findViewById(pagerId);
            if (on()) { if (pager != null && pager.isShown()) scanPager(pager); }
            else restoreAll();
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ watch: " + t);
        }
    }

    @SuppressLint("DiscouragedApi")
    private static void ensureIds(Activity a) {
        if (idsResolved) return;
        String pkg = a.getPackageName();
        android.content.res.Resources res = a.getResources();
        pagerId = res.getIdentifier("clips_viewer_view_pager", "id", pkg);
        ufiId = res.getIdentifier("clips_ufi_component", "id", pkg);
        musicId = res.getIdentifier("clips_music_button_container", "id", pkg);
        // Named buttons of the column (IG 459): taken even when not clickable themselves.
        String[] names = {"like_button", "clips_ufi_like_button", "clips_ufi_comments_button",
                "clips_ufi_share_button", "clips_ufi_more_button", "clips_ufi_more_button_component",
                "clips_repost_button"};
        ArrayList<Integer> ids = new ArrayList<>();
        for (String n : names) {
            int id = res.getIdentifier(n, "id", pkg);
            if (id != 0) ids.add(id);
        }
        buttonIds = new int[ids.size()];
        for (int i = 0; i < buttonIds.length; i++) buttonIds[i] = ids.get(i);
        idsResolved = true;
    }

    private static final class Watcher {
        private final WeakReference<View> rootRef;
        private WeakReference<View> pagerRef = new WeakReference<>(null);
        private long lastSearch;

        Watcher(View root) { rootRef = new WeakReference<>(root); }

        void onLayout() {
            if (!on()) {
                if (!originals.isEmpty()) restoreAll();
                return;
            }
            View pager = pager();
            if (pager == null || !pager.isShown()) return;
            scanPager(pager);
            // The drops follow the buttons: a button that moved inside the column doesn't
            // re-record the column's background on its own.
            for (View v : originals.keySet()) {
                if (v != null && v.isShown() && v.getBackground() instanceof Drops d && d.moved()) v.invalidate();
            }
        }

        void onChange() {
            View root = rootRef.get();
            if (root == null) return;
            if (!on()) { restoreAll(); return; }
            View pager = pager();
            if (pager != null && pager.isShown()) scanPager(pager);
            for (View v : originals.keySet()) if (v != null) v.invalidate();
        }

        private View pager() {
            View p = pagerRef.get();
            if (p != null && p.isAttachedToWindow()) return p;
            long now = SystemClock.uptimeMillis();
            if (now - lastSearch < 500) return null;
            lastSearch = now;
            View root = rootRef.get();
            p = root == null ? null : root.findViewById(pagerId);
            pagerRef = new WeakReference<>(p);
            return p;
        }
    }

    /** Reel pages are the rows of the list inside the pager; each has one button column. */
    private static void scanPager(View pager) {
        if (!(pager instanceof ViewGroup vp) || vp.getChildCount() == 0) return;
        if (!(vp.getChildAt(0) instanceof ViewGroup list)) return;
        for (int i = 0; i < list.getChildCount(); i++) {
            View item = list.getChildAt(i);
            if (item == null || item.getVisibility() != View.VISIBLE) continue;
            View ufi = item.findViewById(ufiId);
            if (ufi instanceof ViewGroup && ufi.getWidth() > 0) attach(ufi, false);
            View dl = item.findViewWithTag(REEL_DL_TAG);
            if (dl != null && dl.getWidth() > 0) attach(dl, true);
        }
    }

    private static void attach(View v, boolean single) {
        Drawable bg = v.getBackground();
        if (bg instanceof Drops) return;
        Drawable original = originals.containsKey(v) ? originals.get(v) : bg;
        // Instagram set a new background since: keep that one under the drops.
        if (bg != null && bg != original) original = bg;
        originals.put(v, original);
        v.setBackground(new Drops(v, original, single));
    }

    private static void restoreAll() {
        for (Map.Entry<View, Drawable> e : new ArrayList<>(originals.entrySet())) {
            View v = e.getKey();
            if (v != null && v.getBackground() instanceof Drops) v.setBackground(e.getValue());
        }
        originals.clear();
    }

    /**
     * Draws the original background, then a glass drop under each button of the column (or one
     * drop in the middle, for our download button). Recorded with the column's own drawing, so
     * it costs nothing per video frame.
     */
    private static final class Drops extends DrawableWrapper {
        private final WeakReference<View> host;
        private final boolean single;
        private final float density;
        private final float[] cx = new float[MAX_DROPS], cy = new float[MAX_DROPS];
        private final int[] ids = new int[MAX_DROPS];
        private final RectF unit = new RectF();
        private int count;
        private final android.util.SparseBooleanArray labelIds = new android.util.SparseBooleanArray();
        private float drawnSig = Float.NaN;

        Drops(View host, Drawable original, boolean single) {
            super(original);
            this.host = new WeakReference<>(host);
            this.single = single;
            this.density = host.getResources().getDisplayMetrics().density;
        }

        @Override
        public void draw(Canvas c) {
            if (getDrawable() != null) super.draw(c);
            View v = host.get();
            if (v == null || !on()) return;
            try {
                drawnSig = locate(v);
                if (count == 0) {
                    if (!loggedDrops && !single && v instanceof ViewGroup g) {
                        loggedDrops = true;
                        ModuleLog.line(TAG + "⚠️ no buttons found in clips_ufi_component ("
                                + g.getChildCount() + " children, " + g.getClass().getName() + ")");
                    }
                    return;
                }
                float d = Math.min(42f * density, Math.min(v.getWidth(), single ? v.getHeight() : Integer.MAX_VALUE) - 2f * density);
                if (d < 16f * density) return;
                GlassConfig.Params p = GlassConfig.resolve(GlassConfig.Surface.NAV_BAR);
                // Every drop at the origin, so the cached gradients are shared by all of them.
                unit.set(0f, 0f, d, d);
                for (int i = 0; i < count; i++) {
                    int save = c.save();
                    c.translate(cx[i] - d / 2f, cy[i] - d / 2f);
                    GlassLook.videoDrop(c, unit, density, p);
                    c.restoreToCount(save);
                }
                if (!loggedDrops && !single) {
                    loggedDrops = true;
                    ModuleLog.line(TAG + "drops behind " + count + " Reels buttons: " + names(v));
                }
            } catch (Throwable t) {
                if (!loggedDrops) {
                    loggedDrops = true;
                    ModuleLog.line(TAG + "⚠️ draw: " + t);
                }
            }
        }

        /** Finds the drop centres; returns a signature of where they are. */
        private float locate(View v) {
            count = 0;
            if (single) {
                cx[0] = v.getWidth() / 2f;
                cy[0] = v.getHeight() / 2f;
                ids[0] = v.getId();
                count = 1;
            } else if (v instanceof ViewGroup g) {
                collect(g, 0f, 0f, 0);
            }
            float sig = count * 7919f + v.getWidth();
            for (int i = 0; i < count; i++) sig = sig * 1.0001f + cx[i] * 31f + cy[i];
            return sig;
        }

        /** True when the buttons moved since the drops were last drawn. */
        boolean moved() {
            View v = host.get();
            return v != null && locate(v) != drawnSig;
        }

        /** Finds the buttons under {@code g}, offset by {@code ox, oy} from the column. */
        private void collect(ViewGroup g, float ox, float oy, int depth) {
            if (depth > 8) return;
            for (int i = 0; i < g.getChildCount() && count < MAX_DROPS; i++) {
                View ch = g.getChildAt(i);
                if (ch.getVisibility() != View.VISIBLE || ch.getWidth() <= 0 || ch.getHeight() <= 0) continue;
                int id = ch.getId();
                if (id != View.NO_ID && id == musicId) continue;
                float x = ox + ch.getLeft() + ch.getTranslationX() - g.getScrollX();
                float y = oy + ch.getTop() + ch.getTranslationY() - g.getScrollY();
                if (isButton(ch)) {
                    addDrop(ch, x, y);
                } else if (ch instanceof ViewGroup cg) {
                    collect(cg, x, y, depth + 1);
                }
            }
        }

        private boolean isButton(View v) {
            if (v instanceof TextView) return false; // count labels stay as they are
            int w = v.getWidth(), h = v.getHeight();
            float max = 96f * density, min = 16f * density;
            if (w < min || h < min || w > max || h > max) return false;
            int id = v.getId();
            if (id != View.NO_ID) {
                for (int b : buttonIds) if (b == id) return true;
                if (isLabel(v, id)) return false;
            }
            return v.isClickable();
        }

        /** Count labels (e.g. like_count, not always TextViews on 459) and the audio cover get no drop. */
        private boolean isLabel(View v, int id) {
            int k = labelIds.indexOfKey(id);
            if (k >= 0) return labelIds.valueAt(k);
            boolean label;
            try {
                String n = v.getResources().getResourceEntryName(id);
                label = n.contains("count") || n.contains("text") || n.contains("music")
                        || n.contains("audio") || n.contains("avatar");
            } catch (Throwable t) {
                label = false;
            }
            labelIds.put(id, label);
            return label;
        }

        /** The drop goes on the icon: the button's first non-text child, else its top square. */
        private void addDrop(View b, float x, float y) {
            float w = b.getWidth(), h = b.getHeight();
            float px = x + w / 2f, py = h > w * 1.25f ? y + w / 2f : y + h / 2f;
            if (b instanceof ViewGroup bg) {
                for (int i = 0; i < bg.getChildCount(); i++) {
                    View ic = bg.getChildAt(i);
                    if (ic instanceof TextView || ic.getVisibility() != View.VISIBLE
                            || ic.getWidth() <= 0 || ic.getHeight() <= 0) continue;
                    float iw = ic.getWidth(), ih = ic.getHeight();
                    px = x + ic.getLeft() + ic.getTranslationX() + iw / 2f;
                    py = y + ic.getTop() + ic.getTranslationY() + (ic instanceof ViewGroup && ih > iw * 1.25f ? iw : ih) / 2f;
                    break;
                }
            }
            cx[count] = px;
            cy[count] = py;
            ids[count] = b.getId();
            count++;
        }

        private String names(View v) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < count; i++) {
                if (i > 0) sb.append(", ");
                String n = "?";
                if (ids[i] != View.NO_ID) {
                    try { n = v.getResources().getResourceEntryName(ids[i]); } catch (Throwable ignored) {}
                }
                sb.append(n);
            }
            return sb.toString();
        }

        @Override
        public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
