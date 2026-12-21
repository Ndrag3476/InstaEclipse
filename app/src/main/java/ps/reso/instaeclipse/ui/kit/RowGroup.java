package ps.reso.instaeclipse.ui.kit;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.View;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;

import java.util.Arrays;

/**
 * Stacked rows that read as one block: a small gap between rows, large corners on the outside of
 * the block and small ones inside. Rows may be added, removed or hidden at any time; the corners
 * follow what is visible. Colours are passed in, so this also works inside Instagram, where our
 * theme attributes do not exist.
 */
public class RowGroup extends LinearLayout {
    private static final int GAP_DP = 3;
    private static final int OUTER_DP = 24;
    private static final int INNER_DP = 6;

    private final float density;
    private final int rowColor;
    private final int rippleColor;

    public RowGroup(@NonNull Context context, int rowColor, int rippleColor) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        this.rowColor = rowColor;
        this.rippleColor = rippleColor;
        setOrientation(VERTICAL);
        setDividerDrawable(new ColorDrawable(0) {
            @Override public int getIntrinsicHeight() { return Math.round(GAP_DP * density); }
            @Override public int getIntrinsicWidth() { return 0; }
        });
        setShowDividers(SHOW_DIVIDER_MIDDLE);
    }

    @Override
    public void onViewAdded(View child) {
        super.onViewAdded(child);
        if (!(child.getBackground() instanceof RowBackground)) setRow(child, rowColor, rippleColor);
    }

    /** A row in another colour than the rest of the group. */
    public static void tint(@NonNull View row, int color, int ripple) {
        setRow(row, color, ripple);
    }

    private static RowBackground setRow(View row, int color, int ripple) {
        int l = row.getPaddingLeft(), t = row.getPaddingTop();
        int r = row.getPaddingRight(), b = row.getPaddingBottom();
        RowBackground bg = new RowBackground(color, ripple);
        row.setBackground(bg);
        row.setPadding(l, t, r, b);
        return bg;
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int first = -1, last = -1;
        for (int i = 0; i < getChildCount(); i++) {
            if (getChildAt(i).getVisibility() == GONE) continue;
            if (first < 0) first = i;
            last = i;
        }
        for (int i = Math.max(0, first); i <= last; i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE || !(child.getBackground() instanceof RowBackground)) continue;
            ((RowBackground) child.getBackground()).corners(density, i == first, i == last);
        }
        super.onMeasure(widthSpec, heightSpec);
    }

    /** Gives a recycled row its place in a block. */
    public static void shape(@NonNull View row, int color, int ripple, boolean first, boolean last) {
        RowBackground bg = row.getBackground() instanceof RowBackground
                && ((RowBackground) row.getBackground()).color == color
                ? (RowBackground) row.getBackground() : setRow(row, color, ripple);
        bg.corners(row.getResources().getDisplayMetrics().density, first, last);
    }

    /** Copy of the row's current corner radii when styled by RowGroup, or null otherwise. */
    public static float[] cornerRadiiOf(@NonNull View row) {
        if (!(row.getBackground() instanceof RowBackground bg)) return null;
        float[] radii = bg.shape.getCornerRadii();
        return radii == null ? null : Arrays.copyOf(radii, radii.length);
    }

    private static final class RowBackground extends RippleDrawable {
        private final GradientDrawable shape;
        final int color;
        private int key = -1;

        RowBackground(int color, int ripple) {
            this(new GradientDrawable(), color, ripple);
        }

        private RowBackground(GradientDrawable shape, int color, int ripple) {
            super(bypassedCsl(ripple), shape, null);
            this.shape = shape;
            this.color = color;
            ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> shape.setColor(color));
        }

        private static ColorStateList bypassedCsl(int color) {
            return ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> ColorStateList.valueOf(color));
        }

        void corners(float density, boolean first, boolean last) {
            int k = (first ? 1 : 0) | (last ? 2 : 0);
            if (k == key) return;
            key = k;
            float[] radii = new float[8];
            Arrays.fill(radii, 0, 4, (first ? OUTER_DP : INNER_DP) * density);
            Arrays.fill(radii, 4, 8, (last ? OUTER_DP : INNER_DP) * density);
            shape.setCornerRadii(radii);
        }
    }
}
