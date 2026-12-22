package ps.reso.instaeclipse.mods.ghost.ui;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import java.lang.ref.WeakReference;

import ps.reso.instaeclipse.R;

/**
 * Shows ghost mode's state on Instagram's DM button: a small ghost badge in the accent colour on
 * the icon's top corner while ghost mode is on (the icon itself keeps Instagram's colour).
 */
public class GhostEmojiManager {

    private static WeakReference<View> sBadged = new WeakReference<>(null);
    private static Badge sBadge;

    @SuppressLint("DiscouragedApi")
    public static void addGhostEmojiNextToInbox(Activity activity, boolean showGhost) {
        try {
            int id1 = activity.getResources().getIdentifier("action_bar_inbox_button", "id", activity.getPackageName());
            int id2 = activity.getResources().getIdentifier("direct_tab", "id", activity.getPackageName());

            View v = activity.findViewById(id1);
            if (v == null) v = activity.findViewById(id2);
            if (v == null) return;

            ImageView iv = findImageView(v);
            if (iv == null) return;

            // earlier builds tinted the whole icon gold
            iv.clearColorFilter();
            // drawn on the button around the icon: the icon's own view is too tight for it
            View host = v != iv ? v : (iv.getParent() instanceof View p ? p : iv);
            View old = sBadged.get();
            if (old != null && sBadge != null) old.getOverlay().remove(sBadge);
            sBadged = new WeakReference<>(null);
            if (!showGhost) return;

            if (sBadge == null) sBadge = new Badge();
            sBadge.setTheme(iv);
            Runnable place = () -> {
                if (iv.getWidth() == 0 || host.getWidth() == 0) return;
                float d = iv.getResources().getDisplayMetrics().density;
                int size = Math.round(15 * d);
                // the icon's centre inside the host
                float x = iv.getWidth() / 2f, y = iv.getHeight() / 2f;
                for (View c = iv; c != host && c != null; c = c.getParent() instanceof View p ? p : null) {
                    x += c.getLeft() - c.getScrollX() + c.getTranslationX();
                    y += c.getTop() - c.getScrollY() + c.getTranslationY();
                }
                // its top-end corner, half outside the drawn glyph
                boolean rtl = iv.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
                int cx = Math.round(x + (rtl ? -1 : 1) * 10 * d), cy = Math.round(y - 10 * d);
                cy = Math.max(cy, size / 2);
                sBadge.setBounds(cx - size / 2, cy - size / 2, cx + size / 2, cy + size / 2);
                host.getOverlay().remove(sBadge);
                host.getOverlay().add(sBadge);
                host.invalidate();
            };
            if (iv.getWidth() == 0) iv.post(place); else place.run();
            sBadged = new WeakReference<>(host);
        } catch (Throwable ignored) {
        }
    }

    /** Recursively finds the first ImageView in the view tree. */
    private static ImageView findImageView(View view) {
        if (view instanceof ImageView iv) return iv;
        if (view instanceof ViewGroup vg) {
            for (int i = 0; i < vg.getChildCount(); i++) {
                ImageView found = findImageView(vg.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    /** Accent circle with the module's ghost glyph, ringed in the bar's background colour. */
    private static final class Badge extends Drawable {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private Drawable ghost;

        void setTheme(View v) {
            boolean dark = (v.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                    == Configuration.UI_MODE_NIGHT_YES;
            // Theme accent when a custom theme is on, else the InstaEclipse rose (DESIGN.md);
            // ringed in the bar's background, glyph in the accent's on-colour.
            final int accent = ps.reso.instaeclipse.mods.ui.theme.IgThemeEngine.accentOr(dark ? 0xFFFFB1C2 : 0xFF9A3D58);
            final boolean rose = accent == (dark ? 0xFFFFB1C2 : 0xFF9A3D58);
            fill.setColor(accent);
            ps.reso.instaeclipse.mods.ui.theme.IgThemePalette pal =
                    ps.reso.instaeclipse.mods.ui.theme.ModuleUiColors.fullPalette();
            ring.setColor(pal != null ? (0xFF000000 | pal.background) : (dark ? 0xFF000000 : 0xFFFFFFFF));
            final int glyph = rose ? (dark ? 0xFF5E1130 : 0xFFFFFFFF)
                    : ps.reso.instaeclipse.utils.ui.Contrast.on(accent);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(1.5f * v.getResources().getDisplayMetrics().density);
            if (ghost == null) {
                try {
                    ghost = ps.reso.instaeclipse.compat.XModuleResources
                            .createInstance(ps.reso.instaeclipse.Xposed.Module.moduleSourceDir, null)
                            .getDrawable(R.drawable.ic_ghost, null).mutate();
                } catch (Throwable ignored) { }
            }
            if (ghost != null) {
                final Drawable g = ghost;
                ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(
                        () -> g.setTint(glyph));
            }
        }

        @Override public void draw(Canvas c) {
            android.graphics.Rect b = getBounds();
            float r = b.width() / 2f;
            c.drawCircle(b.exactCenterX(), b.exactCenterY(), r, fill);
            c.drawCircle(b.exactCenterX(), b.exactCenterY(), r, ring);
            if (ghost != null) {
                int in = Math.round(b.width() * 0.2f);
                ghost.setBounds(b.left + in, b.top + in, b.right - in, b.bottom - in);
                ghost.draw(c);
            }
        }

        @Override public void setAlpha(int alpha) { fill.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter cf) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
