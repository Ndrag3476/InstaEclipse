package ps.reso.instaeclipse.ui.kit;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StyleRes;
import androidx.core.graphics.ColorUtils;
import androidx.core.view.ViewCompat;

import com.google.android.material.button.MaterialButton;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.ui.glass.Appearance;
import ps.reso.instaeclipse.utils.toast.IeToast;

/** Small building blocks shared by the companion's screens. */
public final class Ui {
    private Ui() { }

    public static int dp(@NonNull Context ctx, float v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    public static TextView text(@NonNull Context ctx, @StyleRes int style, @NonNull CharSequence text) {
        // Unlike a plain TextView this one takes the line height from the style, as the layouts do.
        TextView v = new com.google.android.material.textview.MaterialTextView(ctx);
        v.setTextAppearance(style);
        v.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        v.setText(text);
        return v;
    }

    /** Text so large that a second column would squeeze the words of a row. */
    public static boolean largeText(@NonNull Context ctx) {
        return ctx.getResources().getConfiguration().fontScale >= 1.3f;
    }

    public static int rowColor(@NonNull Context ctx) {
        return Appearance.color(ctx, com.google.android.material.R.attr.colorSurfaceContainer);
    }

    public static int ripple(@NonNull Context ctx) {
        return ColorUtils.setAlphaComponent(
                Appearance.color(ctx, com.google.android.material.R.attr.colorOnSurface), 0x24);
    }

    public static RowGroup group(@NonNull Context ctx) {
        return new RowGroup(ctx, rowColor(ctx), ripple(ctx));
    }

    /** Section label above a group; TalkBack can jump between these. */
    public static TextView label(@NonNull Context ctx, @NonNull CharSequence text) {
        TextView v = text(ctx, R.style.TextAppearance_IE_M3_Section, text);
        v.setPaddingRelative(dp(ctx, 4), 0, dp(ctx, 4), dp(ctx, 8));
        ViewCompat.setAccessibilityHeading(v, true);
        return v;
    }

    /** Adds a label (may be null) and an empty group to a screen, and returns the group. */
    public static RowGroup section(@NonNull LinearLayout screen, @Nullable CharSequence label) {
        Context ctx = screen.getContext();
        int gap = screen.getChildCount() == 0 ? 0 : dp(ctx, 20);
        if (label != null) {
            LinearLayout.LayoutParams lp = matchWrap();
            lp.topMargin = gap;
            screen.addView(label(ctx, label), lp);
            gap = 0;
        }
        RowGroup g = group(ctx);
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = gap;
        screen.addView(g, lp);
        return g;
    }

    /** A paragraph in the same block shape as the rows. */
    public static TextView note(@NonNull RowGroup group, @NonNull CharSequence text) {
        Context ctx = group.getContext();
        TextView v = text(ctx, R.style.TextAppearance_IE_M3_Note, text);
        int p = dp(ctx, 16);
        v.setPadding(p, p, p, p);
        group.addView(v, matchWrap());
        return v;
    }

    public static MaterialButton button(@NonNull Context ctx, @NonNull CharSequence label, boolean primary,
                                        @NonNull Runnable action) {
        MaterialButton b = new MaterialButton(ctx, null, primary
                ? com.google.android.material.R.attr.materialButtonStyle
                : com.google.android.material.R.attr.materialButtonOutlinedStyle);
        b.setText(label);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    /** The one main action of a screen. */
    public static MaterialButton mainAction(@NonNull LinearLayout screen, @NonNull CharSequence label,
                                            @NonNull Runnable action) {
        Context ctx = screen.getContext();
        MaterialButton b = button(ctx, label, true, action);
        b.setMinHeight(dp(ctx, 56));
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = dp(ctx, 20);
        screen.addView(b, lp);
        return b;
    }

    public static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    public static void toast(@NonNull Context ctx, int text) {
        IeToast.makeText(ctx, ctx.getString(text), android.widget.Toast.LENGTH_LONG).show();
    }

    /** Starts a screen or another app; a restricted or missing one shows a message, not a crash. */
    public static void start(@NonNull Context ctx, @NonNull Intent intent) {
        try {
            ctx.startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException e) {
            toast(ctx, R.string.ig_toast_no_app_to_open);
        }
    }

    /** Opens a link; with no browser the address is copied. */
    public static void openUrl(@NonNull Context ctx, @NonNull String url) {
        try {
            ctx.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    .addCategory(Intent.CATEGORY_BROWSABLE));
        } catch (ActivityNotFoundException | SecurityException e) {
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText(url, url));
            toast(ctx, R.string.community_no_browser);
        }
    }
}
