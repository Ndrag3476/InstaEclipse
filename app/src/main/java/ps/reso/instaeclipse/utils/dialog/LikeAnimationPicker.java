package ps.reso.instaeclipse.utils.dialog;

import android.content.Context;

import java.util.Locale;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.mods.feed.LikeAnimationHook;
import ps.reso.instaeclipse.utils.core.SettingsManager;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.i18n.I18n;

/**
 * Chooser for the double-tap like animation ({@link FeatureFlags#customLikeAnimation} and
 * {@link FeatureFlags#likeAnimation}). First row: Instagram's own choice (off), then Random, then
 * each of Instagram's animations by name.
 */
public final class LikeAnimationPicker {
    private LikeAnimationPicker() {}

    public static void show(Context context, Runnable onChanged) {
        String[] styles = LikeAnimationHook.available();
        String[] labels = new String[styles.length + 2];
        labels[0] = I18n.t(context, R.string.feed_like_anim_default);
        labels[1] = I18n.t(context, R.string.feed_like_anim_random);
        int current = 0;
        if (FeatureFlags.customLikeAnimation) {
            current = LikeAnimationHook.RANDOM.equals(FeatureFlags.likeAnimation) ? 1 : 0;
        }
        for (int i = 0; i < styles.length; i++) {
            labels[i + 2] = name(context, styles[i]);
            if (FeatureFlags.customLikeAnimation && styles[i].equals(FeatureFlags.likeAnimation)) current = i + 2;
        }
        new IeDialog(context)
                .title(I18n.t(context, R.string.feed_like_anim))
                .choices(labels, current, which -> {
                    if (which == 0) {
                        FeatureFlags.customLikeAnimation = false;
                    } else {
                        FeatureFlags.customLikeAnimation = true;
                        FeatureFlags.likeAnimation = which == 1 ? LikeAnimationHook.RANDOM : styles[which - 2];
                    }
                    SettingsManager.saveAllFlags();
                    if (onChanged != null) onChanged.run();
                })
                .show();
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
    static String name(Context context, String style) {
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
