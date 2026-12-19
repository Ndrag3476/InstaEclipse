package ps.reso.instaeclipse.ui.kit;

import android.content.Context;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.widget.NestedScrollView;

import ps.reso.instaeclipse.ui.glass.Appearance;

/**
 * A screen opened from a tab: back button, title, optional one-line explanation, then sections.
 * Content starts below the status bar and ends above the navigation bar and keyboard.
 */
public abstract class SubScreenActivity extends AppCompatActivity {

    private LinearLayout screen;

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(Appearance.wrapBase(base));
    }

    @Override
    protected void onCreate(@Nullable Bundle state) {
        Appearance.applyTheme(this);
        super.onCreate(state);
        Appearance.apply(this);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        LinearLayout header = ScreenHeader.sub(this, title(), note(), this::finish);
        if (header.getChildCount() > 0 && header.getChildAt(0) instanceof LinearLayout line) headerActions(line);
        column.addView(header, Ui.matchWrap());
        screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        int side = Ui.dp(this, 16);
        screen.setPadding(side, Ui.dp(this, 4), side, Ui.dp(this, 24));
        column.addView(screen, Ui.matchWrap());

        NestedScrollView scroll = new NestedScrollView(this);
        scroll.setClipToPadding(false);
        scroll.addView(column, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        FrameLayout root = new FrameLayout(this);
        root.addView(scroll);
        setContentView(root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            // Ends above the navigation bar, so its buttons never sit on text.
            v.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime.bottom));
            return WindowInsetsCompat.CONSUMED;
        });
        Appearance.applySystemBars(this);
        Appearance.applyStatusBarVisibility(this);
        build(screen, state);
    }

    @NonNull protected abstract CharSequence title();

    @Nullable protected CharSequence note() { return null; }

    /** Adds icon buttons to the end of the title line ({@link ScreenHeader#iconButton}); none by default. */
    protected void headerActions(@NonNull LinearLayout line) { }

    /** Adds the sections. {@code state} is the saved state on the first call only. */
    protected abstract void build(@NonNull LinearLayout screen, @Nullable Bundle state);

    /** Replaces the sections after something they show has changed. */
    protected final void rebuild() {
        screen.removeAllViews();
        build(screen, null);
    }
}
