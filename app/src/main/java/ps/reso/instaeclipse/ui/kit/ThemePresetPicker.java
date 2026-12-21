package ps.reso.instaeclipse.ui.kit;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.function.IntConsumer;
import java.util.function.IntFunction;

import ps.reso.instaeclipse.mods.ui.theme.IgThemePalette;
import ps.reso.instaeclipse.mods.ui.theme.ThemePresets;
import ps.reso.instaeclipse.mods.ui.theme.ThemeSettingsHelper;

/**
 * The dark and light mode theme choice: a small mock screen in each theme's own colours, two per row, tap
 * one to use it. Looks like {@link GlassStylePicker} and is used by the settings in the app and by
 * the menu inside Instagram, so both look the same.
 */
public final class ThemePresetPicker {
    private ThemePresetPicker() {}

    /**
     * @param values  preset ids to offer, in order
     * @param current the id in use now (marked)
     * @param label   name shown under each card
     * @param palette colours of each id
     * @param textColor colour of the names, the dialog's own text colour so they read on any ROM
     * @param onPick  runs with the tapped id
     */
    public static LinearLayout build(Context c, int[] values, int current, IntFunction<String> label,
                                     IntFunction<IgThemePalette> palette, int textColor, IntConsumer onPick) {
        float d = c.getResources().getDisplayMetrics().density;
        int accent = 0xFF0A84FF;
        LinearLayout column = new LinearLayout(c);
        column.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(16 * d);
        column.setPadding(pad, Math.round(4 * d), pad, Math.round(8 * d));

        FrameLayout[] cards = new FrameLayout[values.length];
        int[] chosen = {current};
        Runnable mark = () -> ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            for (int i = 0; i < values.length; i++) {
                boolean on = values[i] == chosen[0];
                GradientDrawable g = new GradientDrawable();
                g.setCornerRadius(18 * d);
                g.setColor(Color.TRANSPARENT);
                g.setStroke(Math.round((on ? 3 : 1) * d), on ? accent : 0x33888888);
                cards[i].setForeground(g);
            }
        });
        int gap = Math.round(10 * d);
        LinearLayout row = null;
        for (int i = 0; i < values.length; i++) {
            if (i % 2 == 0) {
                row = new LinearLayout(c);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                rlp.topMargin = i == 0 ? 0 : gap;
                column.addView(row, rlp);
            }
            final int id = values[i];
            LinearLayout inner = new LinearLayout(c);
            inner.setOrientation(LinearLayout.VERTICAL);
            inner.addView(new Mock(c, palette.apply(id)));
            TextView name = new TextView(c);
            name.setText(label.apply(id));
            ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> name.setTextColor(textColor));
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setPadding(Math.round(10 * d), Math.round(6 * d), Math.round(8 * d), Math.round(8 * d));
            inner.addView(name);

            FrameLayout card = new FrameLayout(c);
            card.setPadding(Math.round(2 * d), Math.round(2 * d), Math.round(2 * d), Math.round(2 * d));
            card.addView(inner);
            card.setClickable(true);
            card.setOnClickListener(v -> {
                chosen[0] = id;
                mark.run();
                onPick.accept(id);
            });
            cards[i] = card;
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1);
            if (i % 2 == 1) clp.setMarginStart(gap);
            row.addView(card, clp);
        }
        if (values.length % 2 == 1 && row != null) {
            // Keep the last card half wide like the others.
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, 1, 1);
            slp.setMarginStart(gap);
            row.addView(new View(c), slp);
        }
        mark.run();
        return column;
    }

    /**
     * Colours shown for a light mode choice: -1 is stock Instagram (its own white look), 0 keeps
     * the dark mode theme, anything else is that preset.
     */
    public static IgThemePalette lightModePalette(int id, int darkId, String customJson) {
        if (id == -1) {
            IgThemePalette p = ThemePresets.getById(1).palette.copy();
            p.background = 0xFFFFFFFF;
            p.surface = 0xFFEFEFEF;
            p.primaryText = 0xFF000000;
            p.secondaryText = 0xFF737373;
            p.accent = 0xFF0095F6;
            return p;
        }
        if (id == 0) return ThemeSettingsHelper.resolveEffectivePalette(darkId, customJson);
        return ThemeSettingsHelper.resolveEffectivePalette(id, customJson);
    }

    /** A tiny screen in the theme's colours: top bar, two posts with text lines, an accent button. */
    private static final class Mock extends View {
        private final IgThemePalette p;
        private final float d;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        Mock(Context c, IgThemePalette palette) {
            super(c);
            p = palette;
            d = c.getResources().getDisplayMetrics().density;
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            setMeasuredDimension(MeasureSpec.getSize(widthSpec), Math.round(86 * d));
        }

        private void box(Canvas cv, int color, float l, float t, float rt, float b, float radius) {
            paint.setColor(color);
            r.set(l, t, rt, b);
            cv.drawRoundRect(r, radius, radius, paint);
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            float corner = 16 * d, m = 8 * d;
            // Background with the top corners rounded like the card; bottom square under the name.
            box(cv, p.background, 0, 0, w, h + corner, corner);

            // Top bar: title line and the accent dot.
            box(cv, p.primaryText, m, m + 2 * d, m + w * 0.38f, m + 7 * d, 3 * d);
            paint.setColor(p.accent);
            cv.drawCircle(w - m - 5 * d, m + 4.5f * d, 5 * d, paint);

            // Two posts on the surface colour.
            float top = m + 16 * d;
            float postH = 30 * d;
            float half = (w - 3 * m) / 2f;
            for (int k = 0; k < 2; k++) {
                float l = m + k * (half + m);
                box(cv, p.surface, l, top, l + half, top + postH, 8 * d);
                box(cv, p.primaryText, l + 6 * d, top + 7 * d, l + half * 0.7f, top + 11 * d, 2 * d);
                box(cv, p.secondaryText, l + 6 * d, top + 16 * d, l + half * 0.5f, top + 20 * d, 2 * d);
            }

            // Accent button with a text line in the secondary colour beside it.
            float bt = top + postH + 9 * d;
            box(cv, p.accent, m, bt, m + w * 0.32f, bt + 14 * d, 7 * d);
            box(cv, p.secondaryText, m + w * 0.32f + m, bt + 5 * d, w - m - w * 0.2f, bt + 9 * d, 2 * d);
        }
    }
}
