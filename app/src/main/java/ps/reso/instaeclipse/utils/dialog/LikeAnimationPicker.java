package ps.reso.instaeclipse.utils.dialog;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.mods.feed.LikeAnimationHook;
import ps.reso.instaeclipse.utils.core.SettingsManager;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Chooser for the double-tap like animation ({@link FeatureFlags#customLikeAnimation} and
 * {@link FeatureFlags#likeAnimation}): a grid of cards. First Instagram's own choice (off), then
 * Random, then each of Instagram's animations with a still frame of it and its name. Tapping a
 * card picks it right away and plays that animation once; Done or the close button closes.
 * Without the hook (other Instagram versions, or in the app) the cards show a heart instead.
 */
public final class LikeAnimationPicker {
    private static final String TAG = "(InstaEclipse | LikeAnimation): ";
    private LikeAnimationPicker() {}

    public static void show(Context context, Runnable onChanged) {
        IeDialog dlg = new IeDialog(context);
        Context ctx = dlg.ctx;
        String[] styles = LikeAnimationHook.available();
        boolean previews = LikeAnimationHook.canPreview();
        int n = styles.length + 2;
        Cell[] cells = new Cell[n];
        Handler main = new Handler(Looper.getMainLooper());

        int widthDp = (int) (ctx.getResources().getDisplayMetrics().widthPixels * 0.92f / dlg.d) - 36;
        int columns = widthDp >= 520 ? 4 : 3;
        LinearLayout grid = new LinearLayout(ctx);
        grid.setOrientation(LinearLayout.VERTICAL);
        LinearLayout row = null;
        for (int i = 0; i < n; i++) {
            if (i % columns == 0) {
                row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i > 0) rlp.topMargin = dlg.dp(8);
                grid.addView(row, rlp);
            }
            String style = i >= 2 ? styles[i - 2] : null;
            String label = i == 0 ? I18n.t(ctx, R.string.feed_like_anim_default)
                    : i == 1 ? I18n.t(ctx, R.string.feed_like_anim_random) : name(ctx, style);
            Cell c = new Cell(dlg, label, style);
            cells[i] = c;
            if (i == 0) c.icon(R.drawable.ic_ui_instagram);
            else if (i == 1) c.icon(R.drawable.ic_ui_sparkle);
            else if (!previews || !c.still()) c.icon(R.drawable.ic_ui_heart);
            final int idx = i;
            c.root.setOnClickListener(v -> {
                if (idx == 0) {
                    FeatureFlags.customLikeAnimation = false;
                } else {
                    FeatureFlags.customLikeAnimation = true;
                    FeatureFlags.likeAnimation = idx == 1 ? LikeAnimationHook.RANDOM : styles[idx - 2];
                }
                SettingsManager.saveAllFlags();
                for (int k = 0; k < n; k++) cells[k].setSelected(k == idx);
                if (idx >= 2 && previews) cells[idx].play(main);
                if (onChanged != null) onChanged.run();
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
            if (i % columns > 0) clp.setMarginStart(dlg.dp(8));
            row.addView(c.root, clp);
        }
        // Keep the last row's cards the same width as the others.
        for (int i = n % columns == 0 ? columns : n % columns; i < columns && row != null; i++) {
            View pad = new View(ctx);
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, 1, 1);
            plp.setMarginStart(dlg.dp(8));
            row.addView(pad, plp);
        }
        int current = current(styles);
        for (int k = 0; k < n; k++) cells[k].setSelected(k == current);

        dlg.title(I18n.t(ctx, R.string.feed_like_anim))
                .message(I18n.t(ctx, R.string.feed_like_anim_sub))
                .view(grid)
                .onDismiss(() -> main.removeCallbacksAndMessages(null));
        dlg.primary(I18n.t(ctx, R.string.menu_health_sheet_done), null);
        dlg.show();
    }

    /** The grid index of the saved choice: 0 Instagram's, 1 Random, then the styles. */
    private static int current(String[] styles) {
        if (!FeatureFlags.customLikeAnimation) return 0;
        String v = FeatureFlags.likeAnimation;
        if (v == null || v.isEmpty() || LikeAnimationHook.RANDOM.equals(v)) return 1;
        for (int i = 0; i < styles.length; i++) if (styles[i].equals(v)) return i + 2;
        return 0;
    }

    /** One card: a preview box on top, the name under it. */
    private static final class Cell {
        final IeDialog dlg;
        final String style;
        final LinearLayout root;
        final ImageView image;
        final TextView name;
        boolean selected;
        /** Bumped on each play so an older play's check stops. */
        int playId;

        Cell(IeDialog dlg, String label, String style) {
            this.dlg = dlg;
            this.style = style;
            Context ctx = dlg.ctx;
            root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setGravity(Gravity.CENTER_HORIZONTAL);
            root.setPadding(dlg.dp(6), dlg.dp(8), dlg.dp(6), dlg.dp(10));
            root.setClickable(true);
            root.setFocusable(true);
            root.setContentDescription(label);

            image = new ImageView(ctx);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            root.addView(image, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dlg.dp(72)));

            name = new TextView(ctx);
            name.setText(label);
            name.setTextSize(12.5f);
            name.setGravity(Gravity.CENTER);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nlp.topMargin = dlg.dp(6);
            root.addView(name, nlp);

            root.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override
                public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setClassName(android.widget.RadioButton.class.getName());
                    info.setCheckable(true);
                    info.setChecked(selected);
                }
            });
        }

        /** A module icon in the preview box, tinted like the text. */
        void icon(int res) {
            image.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            image.setPadding(dlg.dp(18), dlg.dp(18), dlg.dp(18), dlg.dp(18));
            Drawable d = DialogUtils.moduleIcon(res, dlg.sub);
            image.setImageDrawable(d);
            image.setImageTintList(null);
        }

        /** Instagram's animation, held still; false when it can't be made. */
        boolean still() {
            Drawable d = LikeAnimationHook.preview(dlg.ctx, style, false);
            if (d == null) return false;
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            image.setPadding(0, 0, 0, 0);
            image.setImageDrawable(d);
            return true;
        }

        /** Plays the animation once, then goes back to the still frame. */
        void play(Handler main) {
            Drawable d = LikeAnimationHook.preview(dlg.ctx, style, true);
            if (d == null) return;
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            image.setPadding(0, 0, 0, 0);
            image.setImageDrawable(d);
            final int id = ++playId;
            final long started = SystemClock.uptimeMillis();
            final boolean[] seenPlaying = {false};
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (id != playId || !image.isAttachedToWindow()) return;
                    long elapsed = SystemClock.uptimeMillis() - started;
                    Boolean playing = LikeAnimationHook.isPlaying(d);
                    if (Boolean.TRUE.equals(playing)) seenPlaying[0] = true;
                    boolean done = playing == null ? elapsed >= 3000
                            : (seenPlaying[0] && !playing) || elapsed >= 8000;
                    if (!done) {
                        main.postDelayed(this, 200);
                        return;
                    }
                    try {
                        if (!still()) icon(R.drawable.ic_ui_heart);
                    } catch (Throwable t) {
                        ModuleLog.line(TAG + "picker: " + t);
                    }
                }
            }, 300);
        }

        void setSelected(boolean on) {
            selected = on;
            ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
                GradientDrawable g = dlg.cardBg();
                if (on) {
                    g.setColor(blend(dlg.field, dlg.accent, dlg.dark ? 0.18f : 0.12f));
                    g.setStroke(Math.max(1, dlg.dp(2)), dlg.accent);
                }
                root.setBackground(g);
                name.setTextColor(on ? dlg.accent : dlg.text);
                name.setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            });
        }
    }

    private static int blend(int a, int b, float t) {
        int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        return 0xFF000000 | ((int) (ar + (br - ar) * t) << 16) | ((int) (ag + (bg - ag) * t) << 8) | (int) (ab + (bb - ab) * t);
    }

    /** The current choice, for the menu row. */
    public static String label(Context context) {
        if (!FeatureFlags.customLikeAnimation) return I18n.t(context, R.string.feed_like_anim_default);
        String v = FeatureFlags.likeAnimation;
        if (v == null || v.isEmpty() || LikeAnimationHook.RANDOM.equals(v)) {
            return I18n.t(context, R.string.feed_like_anim_random);
        }
        return name(context, v);
    }

    /**
     * A readable name for one of Instagram's animations. Most are named after the artist who made
     * them (RINGS_LIKE_LAUFEY: Laufey) or a campaign (ANYWAY_LIKE_ACTIVATION: Anyway), so
     * the name is kept as written, not translated.
     */
    public static String name(Context context, String style) {
        if ("RINGS_LIKE_DJAG".equals(style)) return "DJ AG";
        String s = style.replace("RINGS_LIKE_", "").replace("_LIKE_ACTIVATION", "");
        StringBuilder sb = new StringBuilder();
        for (String w : s.split("_")) {
            if (w.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(w.charAt(0)).append(w.substring(1).toLowerCase(Locale.ROOT));
        }
        return sb.toString();
    }
}
