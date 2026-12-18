package ps.reso.instaeclipse.ui.kit;

import android.content.Context;
import android.content.res.ColorStateList;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.core.view.ViewCompat;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.ui.glass.Appearance;

/** Titles at the top of screens. */
public final class ScreenHeader {
    private ScreenHeader() { }

    /** Back button, title, optional explanation. */
    public static LinearLayout sub(@NonNull Context ctx, @NonNull CharSequence title,
                                   @Nullable CharSequence note, @NonNull Runnable back) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPaddingRelative(Ui.dp(ctx, 8), Ui.dp(ctx, 9), Ui.dp(ctx, 8), Ui.dp(ctx, 10));
        LinearLayout line = new LinearLayout(ctx);
        line.setGravity(android.view.Gravity.CENTER_VERTICAL);
        line.addView(iconButton(ctx, R.drawable.m3_back, R.string.ui_back, back),
                new LinearLayout.LayoutParams(Ui.dp(ctx, 48), Ui.dp(ctx, 48)));
        TextView t = Ui.text(ctx, R.style.TextAppearance_IE_M3_AppName, title);
        ViewCompat.setAccessibilityHeading(t, true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMarginStart(Ui.dp(ctx, 12));
        lp.setMarginEnd(Ui.dp(ctx, 12));
        line.addView(t, lp);
        box.addView(line, Ui.matchWrap());
        if (note != null && note.length() > 0) {
            TextView n = Ui.text(ctx, R.style.TextAppearance_IE_M3_Note, note);
            n.setTextColor(Appearance.color(ctx, com.google.android.material.R.attr.colorOnSurfaceVariant));
            LinearLayout.LayoutParams nlp = Ui.matchWrap();
            nlp.setMargins(Ui.dp(ctx, 12), Ui.dp(ctx, 2), Ui.dp(ctx, 12), 0);
            box.addView(n, nlp);
        }
        return box;
    }

    /** 48dp icon button with a spoken label and a long-press tooltip. */
    public static ImageButton iconButton(@NonNull Context ctx, @DrawableRes int icon, @StringRes int label,
                                         @NonNull Runnable action) {
        ImageButton b = new ImageButton(ctx);
        b.setImageResource(icon);
        b.setScaleType(ImageView.ScaleType.CENTER);
        b.setImageTintList(ColorStateList.valueOf(
                Appearance.color(ctx, com.google.android.material.R.attr.colorOnSurface)));
        // A bounded round highlight centred on the icon: the borderless one grew past the 48dp
        // button and overlapped the button next to it (Home: restart and Open).
        b.setBackgroundResource(R.drawable.ie_icon_ripple);
        b.setPadding(0, 0, 0, 0);
        b.setContentDescription(ctx.getString(label));
        b.setTooltipText(ctx.getString(label));
        b.setOnClickListener(v -> action.run());
        return b;
    }
}
