package ps.reso.instaeclipse.ui.kit;

import android.content.Context;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;

import androidx.core.view.ViewCompat;
import androidx.core.widget.NestedScrollView;

import ps.reso.instaeclipse.R;

/** The scrolling page of a tab: title, then sections. MainActivity keeps it clear of the bars. */
public final class TabPage {
    public final NestedScrollView root;
    /** Sections go in here. */
    public final LinearLayout screen;

    public TabPage(@NonNull Context ctx, @NonNull CharSequence title) {
        LinearLayout column = new LinearLayout(ctx);
        column.setOrientation(LinearLayout.VERTICAL);
        TextView t = Ui.text(ctx, R.style.TextAppearance_IE_M3_ScreenTitle, title);
        t.setPadding(Ui.dp(ctx, 20), 0, Ui.dp(ctx, 20), 0);
        t.setMinHeight(Ui.dp(ctx, 48)); // the same line as Features and Logs, which have buttons on it
        t.setGravity(android.view.Gravity.CENTER_VERTICAL | android.view.Gravity.START);
        ViewCompat.setAccessibilityHeading(t, true);
        LinearLayout.LayoutParams line = Ui.matchWrap();
        line.setMargins(0, Ui.dp(ctx, 9), 0, Ui.dp(ctx, 9));
        column.addView(t, line);
        screen = new LinearLayout(ctx);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setPadding(Ui.dp(ctx, 16), 0, Ui.dp(ctx, 16), Ui.dp(ctx, 24));
        column.addView(screen, Ui.matchWrap());
        root = new NestedScrollView(ctx);
        root.setTag("ie_scroll");
        root.addView(column, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
    }
}
