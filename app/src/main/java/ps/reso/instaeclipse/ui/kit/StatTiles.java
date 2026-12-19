package ps.reso.instaeclipse.ui.kit;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.ui.glass.Appearance;

/**
 * Numbers shown as tiles, two to a line: an icon in a tinted circle, the number large, what it
 * counts and a short note under it. A tile opens what it counts (when it is given something to open).
 */
public final class StatTiles extends LinearLayout {

    private static final int GAP_DP = 8;
    @NonNull private LinearLayout line;
    private int inLine;

    public StatTiles(@NonNull Context ctx) {
        super(ctx);
        setOrientation(VERTICAL);
        line = newLine();
    }

    /**
     * Adds a tile. {@code warn}: a count of something lost, drawn in the theme's third colour.
     */
    public StatTiles add(@DrawableRes int icon, @NonNull CharSequence title, @NonNull CharSequence note,
                         @NonNull CharSequence number, boolean warn, @androidx.annotation.Nullable Runnable open) {
        Context ctx = getContext();
        if (inLine == 2) { line = newLine(); inLine = 0; }
        LinearLayout tile = new LinearLayout(ctx);
        tile.setOrientation(VERTICAL);
        int p = Ui.dp(ctx, 14);
        tile.setPadding(p, p, p, p);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(Ui.rowColor(ctx));
        shape.setCornerRadius(Ui.dp(ctx, 24));
        tile.setBackground(new RippleDrawable(ColorStateList.valueOf(Ui.ripple(ctx)), shape, null));

        LinearLayout top = new LinearLayout(ctx);
        top.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout badge = new FrameLayout(ctx);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(Appearance.color(ctx, warn ? com.google.android.material.R.attr.colorTertiaryContainer
                : com.google.android.material.R.attr.colorPrimaryContainer));
        badge.setBackground(circle);
        ImageView iv = new ImageView(ctx);
        iv.setImageResource(icon);
        iv.setImageTintList(ColorStateList.valueOf(Appearance.color(ctx, warn
                ? com.google.android.material.R.attr.colorOnTertiaryContainer
                : com.google.android.material.R.attr.colorOnPrimaryContainer)));
        int is = Ui.dp(ctx, 20);
        badge.addView(iv, new FrameLayout.LayoutParams(is, is, Gravity.CENTER));
        int bs = Ui.dp(ctx, 36);
        top.addView(badge, new LayoutParams(bs, bs));
        top.addView(new android.view.View(ctx), new LayoutParams(0, 1, 1f));
        if (open != null) {
            ImageView go = new ImageView(ctx);
            go.setImageResource(R.drawable.m3_go);
            go.setImageTintList(ColorStateList.valueOf(Appearance.color(ctx, com.google.android.material.R.attr.colorOnSurfaceVariant)));
            int gs = Ui.dp(ctx, 18);
            top.addView(go, new LayoutParams(gs, gs));
        }
        tile.addView(top, Ui.matchWrap());
        TextView num = Ui.text(ctx, com.google.android.material.R.style.TextAppearance_Material3_HeadlineMedium, number);
        num.setSingleLine(true);
        LayoutParams nlp = Ui.matchWrap();
        nlp.topMargin = Ui.dp(ctx, 10);
        tile.addView(num, nlp);

        TextView t = Ui.text(ctx, R.style.TextAppearance_IE_M3_Row, title);
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        tile.addView(t, Ui.matchWrap());
        TextView n = Ui.text(ctx, R.style.TextAppearance_IE_M3_Support, note);
        n.setMaxLines(2);
        n.setEllipsize(TextUtils.TruncateAt.END);
        tile.addView(n, Ui.matchWrap());

        tile.setContentDescription(title + ": " + number + ". " + note);
        if (open != null) tile.setOnClickListener(v -> open.run());
        LayoutParams lp = new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f);
        if (inLine == 1) lp.setMarginStart(Ui.dp(ctx, GAP_DP));
        line.addView(tile, lp);
        inLine++;
        return this;
    }

    private LinearLayout newLine() {
        LinearLayout l = new LinearLayout(getContext());
        l.setOrientation(HORIZONTAL);
        l.setBaselineAligned(false);
        LayoutParams lp = Ui.matchWrap();
        if (getChildCount() > 0) lp.topMargin = Ui.dp(getContext(), GAP_DP);
        addView(l, lp);
        return l;
    }
}
