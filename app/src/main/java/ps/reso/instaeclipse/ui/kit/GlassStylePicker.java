package ps.reso.instaeclipse.ui.kit;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.function.Consumer;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.utils.i18n.I18n;

/**
 * The glass style choice: a live preview of Liquid and of Frosted, tap one to use it. Used by the
 * settings in the app and by the menu inside Instagram, so both look the same.
 */
public final class GlassStylePicker {
    private GlassStylePicker() {}

    public static LinearLayout build(Context c, boolean liquidNow, Consumer<Boolean> onPick) {
        float d = c.getResources().getDisplayMetrics().density;
        int accent = 0xFF0A84FF;
        LinearLayout column = new LinearLayout(c);
        column.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(16 * d);
        column.setPadding(pad, Math.round(4 * d), pad, Math.round(8 * d));

        FrameLayout[] cards = new FrameLayout[2];
        boolean[] chosen = {liquidNow};
        Runnable mark = () -> {
            for (int i = 0; i < 2; i++) {
                boolean on = (i == 0) == chosen[0];
                GradientDrawable g = new GradientDrawable();
                g.setCornerRadius(18 * d);
                g.setColor(Color.TRANSPARENT);
                g.setStroke(Math.round((on ? 3 : 1) * d), on ? accent : 0x33888888);
                cards[i].setForeground(g);
            }
        };
        for (int i = 0; i < 2; i++) {
            boolean liquid = i == 0;
            TextView label = new TextView(c);
            label.setText(I18n.t(c, liquid ? R.string.ig_glass_liquid : R.string.ig_glass_frosted));
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            label.setTypeface(Typeface.DEFAULT_BOLD);
            label.setPadding(Math.round(4 * d), Math.round((i == 0 ? 4 : 14) * d), 0, Math.round(6 * d));
            column.addView(label);

            FrameLayout card = new FrameLayout(c);
            card.setPadding(Math.round(2 * d), Math.round(2 * d), Math.round(2 * d), Math.round(2 * d));
            card.addView(new GlassPreview(c, liquid));
            card.setClickable(true);
            card.setOnClickListener(v -> {
                chosen[0] = liquid;
                mark.run();
                onPick.accept(liquid);
            });
            cards[i] = card;
            column.addView(card, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        mark.run();

        TextView note = new TextView(c);
        note.setText(I18n.t(c, Build.VERSION.SDK_INT >= 33 ? R.string.ig_glass_style_note
                : R.string.ig_glass_style_note_old));
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        note.setAlpha(0.75f);
        note.setGravity(Gravity.START);
        note.setPadding(Math.round(4 * d), Math.round(12 * d), 0, 0);
        column.addView(note);
        return column;
    }
}
