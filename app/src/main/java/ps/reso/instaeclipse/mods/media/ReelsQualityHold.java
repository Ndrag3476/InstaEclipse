package ps.reso.instaeclipse.mods.media;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.view.View;

import ps.reso.instaeclipse.utils.dialog.DialogUtils;
import ps.reso.instaeclipse.utils.feature.FeatureCatalog;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * "Hold Reels for quality": touch and hold the Reels tab to pick the Reels playback quality.
 * Instagram has no action of its own on that hold, so nothing is taken away; switched off, the
 * listener is removed again.
 */
public final class ReelsQualityHold {
    static final String KEY = "hold_reels_quality";
    private static volatile int clipsTabId;

    private ReelsQualityHold() {}

    @SuppressLint("DiscouragedApi")
    public static void watchActivity(Activity activity) {
        try {
            if (clipsTabId == 0)
                clipsTabId = activity.getResources().getIdentifier("clips_tab", "id", activity.getPackageName());
            if (clipsTabId == 0) return;
            View tab = activity.findViewById(clipsTabId);
            if (tab == null) return;
            boolean on = FeatureCatalog.on(KEY);
            boolean ours = Boolean.TRUE.equals(tab.getTag(ps.reso.instaeclipse.R.id.ie_reels_quality_hold));
            if (on && !ours) {
                tab.setOnLongClickListener(v -> {
                    DialogUtils.showReelQualityPicker(activity);
                    ps.reso.instaeclipse.mods.ui.utils.VibrationUtil.vibrate(activity);
                    return true;
                });
                tab.setTag(ps.reso.instaeclipse.R.id.ie_reels_quality_hold, Boolean.TRUE);
            } else if (!on && ours) {
                tab.setOnLongClickListener(null);
                tab.setLongClickable(false);
                tab.setTag(ps.reso.instaeclipse.R.id.ie_reels_quality_hold, null);
            }
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | ReelsQualityHold) ❌ " + t);
        }
    }
}
