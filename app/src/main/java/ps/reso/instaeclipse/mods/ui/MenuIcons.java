package ps.reso.instaeclipse.mods.ui;

import ps.reso.instaeclipse.compat.AndroidAppHelper;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Proper icons for the rows we add to Instagram's post / reel "..." menus. Those rows ride on
 * internal debug options, which Instagram draws with the Meta logo. Once the sheet is on screen
 * we find our rows by their label (control_option_text) and set a fitting Instagram icon on the
 * row's control_option_icon; a pre-draw listener re-applies it when the list re-binds or scrolls.
 */
public final class MenuIcons {

    private MenuIcons() {}

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    // Weak maps rather than view tags: our R.id values could collide with Instagram's tag keys.
    private static final Map<View, Boolean> WATCHED = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private static final Map<ImageView, Integer> APPLIED = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private static volatile long lastStart;
    private static Map<String, String> iconsByLabel;

    /** Label -> Instagram drawable name, in the current language. */
    private static Map<String, String> icons() {
        Map<String, String> m = iconsByLabel;
        if (m != null) return m;
        Context c = AndroidAppHelper.currentApplication();
        if (c == null) return new HashMap<>();
        m = new HashMap<>();
        m.put(I18n.t(c, R.string.ig_media_info_title), "instagram_info_pano_outline_24");
        m.put(I18n.t(c, R.string.ig_playback_speed_title), "instagram_circle_play_pano_outline_24");
        m.put(I18n.t(c, R.string.ig_external_downloader_title), "instagram_external_link_pano_outline_24");
        m.put(I18n.t(c, R.string.ig_download_choice_copy_image), "instagram_photo_pano_outline_24");
        m.put(I18n.t(c, R.string.ig_caption_copy_menu_item), "instagram_copy_pano_outline_24");
        m.put(I18n.t(c, R.string.ig_caption_translate_menu_item), "instagram_translate_pano_outline_24");
        m.put(I18n.t(c, R.string.feed_select_text), "instagram_text_post_pano_outline_24");
        m.put(I18n.t(c, R.string.ig_dl_title), "instagram_download_pano_outline_24");
        m.put(I18n.t(c, R.string.ig_copy_link_title), "instagram_link_pano_outline_24");
        m.put(I18n.t(c, R.string.ig_post_counts_title), "instagram_edit_pano_outline_24");
        iconsByLabel = m;
        return m;
    }

    /** Call when our rows were just added to a menu; fixes their icons once the sheet shows. */
    public static void fixSoon() {
        try {
            start();
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | MenuIcons) start: " + t);
        }
    }

    private static void start() {
        long now = SystemClock.uptimeMillis();
        if (now - lastStart < 300) return;
        lastStart = now;
        iconsByLabel = null; // pick up a language change
        final int[] tries = {0};
        MAIN.postDelayed(new Runnable() {
            @Override
            public void run() {
                boolean found = false;
                try {
                    for (View root : rootViews()) found |= watch(root);
                } catch (Throwable t) {
                    ModuleLog.line("(InstaEclipse | MenuIcons) " + t);
                }
                if (!found && ++tries[0] < 25) MAIN.postDelayed(this, 80);
            }
        }, 60);
    }

    /** Applies once and keeps re-applying while this window is showing. */
    private static boolean watch(View root) {
        if (!apply(root)) return false;
        try {
            listen(root);
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | MenuIcons) listen: " + t);
        }
        return true;
    }

    private static void listen(View root) {
        if (WATCHED.put(root, Boolean.TRUE) == null) {
            // Pre-draw (throttled), not global layout: rows scrolled into view are bound without a
            // layout pass on the window, so a layout listener misses them.
            final long[] last = {0};
            final Runnable catchUp = () -> apply(root); // the frame skipped by the throttle
            ViewTreeObserver.OnPreDrawListener l = () -> {
                long t = SystemClock.uptimeMillis();
                if (t - last[0] > 80) { last[0] = t; apply(root); }
                else { root.removeCallbacks(catchUp); root.postDelayed(catchUp, 100); }
                return true;
            };
            root.getViewTreeObserver().addOnPreDrawListener(l);
            root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View v) {}
                @Override public void onViewDetachedFromWindow(View v) {
                    v.getViewTreeObserver().removeOnPreDrawListener(l);
                    WATCHED.remove(v);
                    v.removeOnAttachStateChangeListener(this);
                }
            });
        }
    }

    /** True if at least one of our rows is in this window. Never throws: this also runs from a
     *  pre-draw listener on Instagram's UI thread, where an exception would crash the app; on any
     *  failure the row simply keeps Instagram's own icon. */
    private static boolean apply(View root) {
        try {
            return applyUnsafe(root);
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | MenuIcons) apply: " + t);
            return false;
        }
    }

    private static boolean applyUnsafe(View root) {
        Context c = root.getContext();
        int textId = c.getResources().getIdentifier("control_option_text", "id", c.getPackageName());
        int iconId = c.getResources().getIdentifier("control_option_icon", "id", c.getPackageName());
        Map<String, String> map = icons();
        if (map.isEmpty()) return false;
        boolean any = false;
        java.util.ArrayDeque<View> st = new java.util.ArrayDeque<>();
        st.push(root);
        while (!st.isEmpty()) {
            View v = st.pop();
            if (v instanceof TextView tv) {
                String icon = tv.getText() == null ? null : map.get(tv.getText().toString().trim());
                if (icon == null) continue;
                any = true;
                ImageView img = iconFor(tv, textId, iconId);
                if (img == null) continue;
                int res = c.getResources().getIdentifier(icon, "drawable", c.getPackageName());
                if (res == 0) res = c.getResources().getIdentifier(icon.replace("_pano", ""), "drawable", c.getPackageName());
                if (res == 0 || (Integer.valueOf(res).equals(APPLIED.get(img)) && img.getDrawable() != null)) continue;
                img.setImageResource(res); // keeps the row's tint
                APPLIED.put(img, res);
            } else if (v instanceof ViewGroup g) {
                for (int i = 0; i < g.getChildCount(); i++) st.push(g.getChildAt(i));
            }
        }
        return any;
    }

    /**
     * The icon of the row holding {@code label}. Post menus use control_option_icon next to
     * control_option_text; other sheets (reels, comments, IGDS lists) use their own ids, so
     * fall back to the only small ImageView in the label's row, walking up at most 3 parents and
     * never into a container with many rows.
     */
    static ImageView iconFor(TextView label, int textId, int iconId) {
        if (label.getId() == textId && iconId != 0 && label.getParent() instanceof ViewGroup row) {
            View iv = row.findViewById(iconId);
            if (iv instanceof ImageView img) return img;
        }
        View cur = label;
        for (int depth = 0; depth < 3 && cur.getParent() instanceof ViewGroup row; depth++) {
            if (row.getChildCount() > 4) return null; // a list, not a row
            ImageView only = null;
            int found = 0;
            java.util.ArrayDeque<View> st = new java.util.ArrayDeque<>();
            st.push(row);
            while (!st.isEmpty() && found < 2) {
                View v = st.pop();
                if (v instanceof ImageView img && v.getVisibility() == View.VISIBLE && isIconSized(img)) {
                    only = img;
                    found++;
                } else if (v instanceof ViewGroup g && (v == row || g.getChildCount() <= 4)) {
                    for (int i = 0; i < g.getChildCount(); i++) st.push(g.getChildAt(i));
                }
            }
            if (found == 1) return only;
            if (found > 1) return null; // ambiguous: leave Instagram's icon alone
            cur = row;
        }
        return null;
    }

    private static boolean isIconSized(ImageView img) {
        float d = img.getResources().getDisplayMetrics().density;
        int w = img.getWidth() > 0 ? img.getWidth() : img.getLayoutParams() != null ? img.getLayoutParams().width : -1;
        if (w == android.view.ViewGroup.LayoutParams.WRAP_CONTENT) return true; // unmeasured glyph
        return w > 0 && w <= 48 * d; // MATCH_PARENT / 0dp-weighted images are never row icons
    }

    /** Every window's root view (activity, dialogs, bottom sheets). */
    @SuppressWarnings("unchecked")
    private static List<View> rootViews() {
        try {
            Class<?> wmg = Class.forName("android.view.WindowManagerGlobal");
            Object inst = wmg.getMethod("getInstance").invoke(null);
            java.lang.reflect.Field f = wmg.getDeclaredField("mViews");
            f.setAccessible(true);
            synchronized (inst) {
                return new java.util.ArrayList<>((List<View>) f.get(inst));
            }
        } catch (Throwable t) {
            List<View> out = new java.util.ArrayList<>();
            android.app.Activity a = UIHookManager.getCurrentActivity();
            if (a != null && a.getWindow() != null) out.add(a.getWindow().getDecorView());
            return out;
        }
    }
}
