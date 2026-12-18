package ps.reso.instaeclipse.ui.kit;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AnimationUtils;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.List;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.ui.glass.Appearance;
import ps.reso.instaeclipse.ui.glass.Motion;
import ps.reso.instaeclipse.utils.core.Credits;
import ps.reso.instaeclipse.utils.ui.AvatarLoader;

/**
 * People as cards that drift past in an endless loop; a finger on it holds and drags it. The cards
 * are added twice, so jumping back by one copy's width can't be seen. With animations off, or
 * a screen reader on, it is a plain row to swipe.
 */
@SuppressLint("ViewConstructor")
public final class PeopleStrip extends HorizontalScrollView {

    private static final float DP_PER_SECOND = 48f;

    private final LinearLayout cards;
    private final boolean loops;
    private boolean held, running;
    private long last;
    private float part;

    public PeopleStrip(@NonNull Context ctx, @NonNull List<Credits.Person> people) {
        super(ctx);
        setHorizontalScrollBarEnabled(false);
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
        android.view.accessibility.AccessibilityManager reader = ctx.getSystemService(android.view.accessibility.AccessibilityManager.class);
        loops = !Motion.reduceMotion() && (reader == null || !reader.isTouchExplorationEnabled());
        cards = new LinearLayout(ctx);
        addView(cards);
        for (int copy = 0; copy < (loops ? 2 : 1); copy++) {
            for (Credits.Person p : people) {
                View card = card(ctx, p);
                // The second copy is only there for the eye.
                if (copy == 1) card.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(ctx, 132), ViewGroup.LayoutParams.MATCH_PARENT);
                lp.setMarginEnd(Ui.dp(ctx, 10));
                cards.addView(card, lp);
            }
        }
    }

    /** Adds a labelled strip to a screen. */
    public static void add(@NonNull LinearLayout screen, @NonNull CharSequence label, @NonNull List<Credits.Person> people) {
        Context ctx = screen.getContext();
        LinearLayout.LayoutParams lp = Ui.matchWrap();
        lp.topMargin = Ui.dp(ctx, 20);
        screen.addView(Ui.label(ctx, label), lp);
        FrameLayout panel = new FrameLayout(ctx);
        panel.setBackground(rounded(ctx, com.google.android.material.R.attr.colorSurfaceContainer, 24));
        panel.setClipToOutline(true);
        int pad = Ui.dp(ctx, 14);
        panel.setPadding(0, pad, 0, pad);
        PeopleStrip strip = new PeopleStrip(ctx, people);
        strip.setPadding(pad, 0, 0, 0);
        strip.setClipToPadding(false);
        panel.addView(strip, new FrameLayout.LayoutParams(-1, -2));
        screen.addView(panel, Ui.matchWrap());
    }

    private static GradientDrawable rounded(Context ctx, int colorAttr, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(Ui.dp(ctx, radius));
        d.setColor(Appearance.color(ctx, colorAttr));
        return d;
    }

    private static View card(Context ctx, Credits.Person p) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(Ui.dp(ctx, 8), Ui.dp(ctx, 16), Ui.dp(ctx, 8), Ui.dp(ctx, 8));
        card.setBackground(rounded(ctx, com.google.android.material.R.attr.colorSurfaceContainerHigh, 22));

        FrameLayout picture = new FrameLayout(ctx);
        TextView letter = Ui.text(ctx, R.style.TextAppearance_IE_M3_Status, p.name.substring(0, 1).toUpperCase(java.util.Locale.ROOT));
        letter.setGravity(Gravity.CENTER);
        letter.setTextAlignment(TEXT_ALIGNMENT_CENTER);
        letter.setTextColor(Appearance.color(ctx, com.google.android.material.R.attr.colorOnPrimaryContainer));
        letter.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        letter.setBackground(rounded(ctx, com.google.android.material.R.attr.colorPrimaryContainer, 16));
        picture.addView(letter, new FrameLayout.LayoutParams(-1, -1));
        ImageView photo = new ImageView(ctx);
        picture.addView(photo, new FrameLayout.LayoutParams(-1, -1));
        if (p.isOwner()) {
            letter.setVisibility(GONE);
            photo.setImageDrawable(ctx.getApplicationInfo().loadIcon(ctx.getPackageManager()));
        } else {
            AvatarLoader.load(photo, p.pictures);
        }
        card.addView(picture, new LinearLayout.LayoutParams(Ui.dp(ctx, 56), Ui.dp(ctx, 56)));

        TextView name = Ui.text(ctx, R.style.TextAppearance_IE_M3_Row, p.name);
        name.setGravity(Gravity.CENTER);
        name.setTextAlignment(TEXT_ALIGNMENT_CENTER);
        name.setTypeface(name.getTypeface(), android.graphics.Typeface.BOLD);
        name.setMaxLines(1);
        name.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nlp = Ui.matchWrap();
        nlp.topMargin = Ui.dp(ctx, 10);
        card.addView(name, nlp);

        LinearLayout buttons = new LinearLayout(ctx);
        buttons.setGravity(Gravity.CENTER);
        buttons.setMinimumHeight(Ui.dp(ctx, 48));
        button(buttons, p, R.drawable.ic_git_profile, "Eclipse Git", p.git);
        button(buttons, p, R.drawable.ic_github_logo, "GitHub", p.github);
        button(buttons, p, R.drawable.ic_discord_logo, "Discord", p.discord);
        if (p.discordName != null) button(buttons, p, R.drawable.ic_discord_logo, "Discord " + p.discordName, () -> copy(ctx, p.discordName));
        button(buttons, p, R.drawable.ic_telegram_logo, "Telegram", p.telegram);
        card.addView(buttons, Ui.matchWrap());
        return card;
    }

    private static void button(LinearLayout into, Credits.Person p, @DrawableRes int icon, String site, @Nullable String url) {
        if (url != null) button(into, p, icon, site, () -> Ui.openUrl(into.getContext(), url));
    }

    private static void copy(Context ctx, String name) {
        ctx.getSystemService(android.content.ClipboardManager.class).setPrimaryClip(android.content.ClipData.newPlainText("Discord", name));
        ps.reso.instaeclipse.utils.toast.IeToast.makeText(ctx, "Discord: " + name, android.widget.Toast.LENGTH_SHORT).show();
    }

    private static void button(LinearLayout into, Credits.Person p, @DrawableRes int icon, String site, Runnable tap) {
        Context ctx = into.getContext();
        ImageButton b = new ImageButton(ctx);
        b.setImageResource(icon);
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int pad = Ui.dp(ctx, 14);
        b.setPadding(pad, pad, pad, pad);
        b.setImageTintList(ColorStateList.valueOf(Appearance.color(ctx, com.google.android.material.R.attr.colorOnSurfaceVariant)));
        b.setBackgroundResource(ps.reso.instaeclipse.R.drawable.ie_icon_ripple);
        b.setPadding(pad, pad, pad, pad);
        b.setContentDescription(p.name + ", " + site);
        b.setOnClickListener(v -> tap.run());
        into.addView(b, new LinearLayout.LayoutParams(Ui.dp(ctx, 48), Ui.dp(ctx, 48)));
    }

    // ------------------------------------------------------------------ drifting

    private final android.view.accessibility.AccessibilityManager reader =
            getContext().getSystemService(android.view.accessibility.AccessibilityManager.class);

    private final Runnable step = new Runnable() {
        @Override public void run() {
            if (!running) return;
            long now = AnimationUtils.currentAnimationTimeMillis();
            int copy = cards.getWidth() / 2;
            // Cards that move away under the finger can't be explored with a screen reader.
            if (!held && copy > 0 && !(reader != null && reader.isTouchExplorationEnabled())) {
                if (last != 0) part += DP_PER_SECOND * getResources().getDisplayMetrics().density * (now - last) / 1000f;
                int whole = (int) part;
                part -= whole;
                int x = getScrollX() + whole;
                if (x >= copy) x -= copy;
                if (x != getScrollX()) scrollTo(x, 0);
            }
            last = now;
            // One millisecond later, so the main thread can go idle between frames.
            postOnAnimationDelayed(this, 1);
        }
    };

    @Override public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        if (step == null) return;
        removeCallbacks(step);
        running = visible && loops;
        last = 0;
        if (running) postOnAnimationDelayed(step, 1);
    }

    /** Sees every touch, also those that start on a button. */
    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN) held = true;
        else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) held = false;
        return super.dispatchTouchEvent(e);
    }

    /** The drift goes on from where the finger left it; momentum would fight it. */
    @Override public void fling(int velocityX) {
        if (!loops) super.fling(velocityX);
    }
}
