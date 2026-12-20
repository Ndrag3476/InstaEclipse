package ps.reso.instaeclipse.ui.kit;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.function.Consumer;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.mods.ui.GlassConfig;
import ps.reso.instaeclipse.ui.glass.Appearance;
import ps.reso.instaeclipse.utils.i18n.I18n;

/**
 * Live 4-style Glass Style picker (Liquid, Frosted, Clear, Solid) with real-time animated
 * {@link GlassPreview} cards. Shared by both the companion app and the in-Instagram menu.
 */
public final class GlassStylePicker {
    private GlassStylePicker() {}

    public static int styleNameRes(GlassConfig.Style style) {
        if (style == null) return R.string.ig_glass_style_liquid;
        switch (style) {
            case FROSTED: return R.string.ig_glass_style_frosted;
            case CLEAR:   return R.string.ig_glass_style_clear;
            case SOLID:   return R.string.ig_glass_style_solid;
            case LIQUID:
            default:      return R.string.ig_glass_style_liquid;
        }
    }

    /** Full 4-style picker (Liquid, Frosted, Clear, Solid) inside a LinearLayout. */
    public static View build(Context c, GlassConfig.Style current, Consumer<GlassConfig.Style> onPick) {
        float d = c.getResources().getDisplayMetrics().density;
        int accent = Appearance.color(c, androidx.appcompat.R.attr.colorPrimary);
        if (Color.alpha(accent) == 0) accent = 0xFFFFB1C2;
        int onSurface = Appearance.color(c, com.google.android.material.R.attr.colorOnSurface);
        if (Color.alpha(onSurface) == 0) onSurface = Color.WHITE;
        int onSurfaceVariant = Appearance.color(c, com.google.android.material.R.attr.colorOnSurfaceVariant);
        if (Color.alpha(onSurfaceVariant) == 0) onSurfaceVariant = 0xB3FFFFFF;
        int outline = Appearance.color(c, com.google.android.material.R.attr.colorOutlineVariant);
        if (Color.alpha(outline) == 0) outline = 0x33888888;
        GlassConfig.Style[] styles = GlassConfig.Style.values();

        LinearLayout column = new LinearLayout(c);
        column.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(16 * d);
        column.setPadding(pad, Math.round(4 * d), pad, Math.round(12 * d));

        FrameLayout[] cards = new FrameLayout[styles.length];
        GlassConfig.Style[] chosen = {current == null ? GlassConfig.Style.LIQUID : current};
        int finalAccent = accent;
        int finalOutline = outline;
        Runnable mark = () -> {
            for (int i = 0; i < styles.length; i++) {
                boolean on = styles[i] == chosen[0];
                GradientDrawable g = new GradientDrawable();
                g.setCornerRadius(18 * d);
                g.setColor(Color.TRANSPARENT);
                g.setStroke(Math.round((on ? 3 : 1) * d), on ? finalAccent : finalOutline);
                cards[i].setForeground(g);
            }
        };

        for (int i = 0; i < styles.length; i++) {
            GlassConfig.Style st = styles[i];
            TextView label = new TextView(c);
            label.setText(I18n.t(c, styleNameRes(st)));
            label.setTextColor(onSurface);
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            label.setTypeface(Typeface.DEFAULT_BOLD);
            label.setPadding(Math.round(4 * d), Math.round((i == 0 ? 4 : 12) * d), 0, Math.round(6 * d));
            column.addView(label);

            FrameLayout card = new FrameLayout(c);
            card.setPadding(Math.round(2 * d), Math.round(2 * d), Math.round(2 * d), Math.round(2 * d));
            card.addView(new GlassPreview(c, st));
            card.setClickable(true);
            card.setOnClickListener(v -> {
                chosen[0] = st;
                mark.run();
                onPick.accept(st);
            });
            cards[i] = card;
            column.addView(card, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        mark.run();

        TextView note = new TextView(c);
        note.setText(I18n.t(c, Build.VERSION.SDK_INT >= 33 ? R.string.ig_glass_style_note
                : R.string.ig_glass_style_note_old));
        note.setTextColor(onSurfaceVariant);
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        note.setGravity(Gravity.START);
        note.setPadding(Math.round(4 * d), Math.round(12 * d), 0, 0);
        column.addView(note);
        return column;
    }

    /** Legacy 2-style overload delegating to the 4-style picker. */
    public static View build(Context c, boolean liquidNow, Consumer<Boolean> onPick) {
        return build(c, liquidNow ? GlassConfig.Style.LIQUID : GlassConfig.Style.FROSTED,
                st -> onPick.accept(st.isLiquidFamily()));
    }
}
