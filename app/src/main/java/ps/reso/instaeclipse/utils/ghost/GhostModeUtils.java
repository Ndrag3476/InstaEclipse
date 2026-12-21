package ps.reso.instaeclipse.utils.ghost;

import android.app.Activity;
import android.content.Context;
import android.widget.Toast;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.mods.ghost.ui.GhostEmojiManager;
import ps.reso.instaeclipse.mods.ui.UIHookManager;
import ps.reso.instaeclipse.utils.core.SettingsManager;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.i18n.I18n;

public class GhostModeUtils {
    /** A quick option counts only when this Instagram version has the feature; its saved state stays. */
    private static boolean picked(boolean chosen, String option) {
        return chosen && ps.reso.instaeclipse.utils.feature.FeatureSupport.isSupported(option);
    }

    public static boolean isGhostModeActive() {
        if (picked(FeatureFlags.quickToggleSeen, "quickToggleSeen") && FeatureFlags.isGhostSeen) return true;
        if (picked(FeatureFlags.quickToggleTyping, "quickToggleTyping") && FeatureFlags.isGhostTyping) return true;
        if (picked(FeatureFlags.quickToggleScreenshot, "quickToggleScreenshot") && FeatureFlags.isGhostScreenshot) return true;
        if (picked(FeatureFlags.quickToggleViewOnce, "quickToggleViewOnce") && FeatureFlags.isGhostViewOnce) return true;
        if (picked(FeatureFlags.quickToggleUnlimitedReplays, "quickToggleUnlimitedReplays") && FeatureFlags.unlimitedViewOnceReplays) return true;
        if (picked(FeatureFlags.quickToggleStory, "quickToggleStory") && FeatureFlags.isGhostStory) return true;
        if (picked(FeatureFlags.quickToggleLive, "quickToggleLive") && FeatureFlags.isGhostLive) return true;
        if (picked(FeatureFlags.quickToggleEphemeral, "quickToggleEphemeral") && FeatureFlags.keepEphemeralMessages) return true;
        if (picked(FeatureFlags.quickTogglePermanentView, "quickTogglePermanentView") && FeatureFlags.permanentViewMode) return true;
        if (picked(FeatureFlags.quickToggleSpoofLastSeen, "quickToggleSpoofLastSeen") && FeatureFlags.spoofLastSeen) return true;
        if (picked(FeatureFlags.quickToggleSecretVoice, "quickToggleSecretVoice") && FeatureFlags.secretVoiceNotes) return true;
        if (picked(FeatureFlags.quickToggleBlendVisits, "quickToggleBlendVisits") && FeatureFlags.hideBlendVisits) return true;
        return picked(FeatureFlags.quickToggleAllowScreenshots, "quickToggleAllowScreenshots") && FeatureFlags.allowScreenshots;
    }


    public static void toggleSelectedGhostOptions(Context context) {
        boolean anySelected = false;
        boolean shouldDisable = false;

        if (picked(FeatureFlags.quickToggleSeen, "quickToggleSeen")) {
            anySelected = true;
            if (FeatureFlags.isGhostSeen) shouldDisable = true;
        }
        if (picked(FeatureFlags.quickToggleTyping, "quickToggleTyping")) {
            anySelected = true;
            if (FeatureFlags.isGhostTyping) shouldDisable = true;
        }
        if (picked(FeatureFlags.quickToggleScreenshot, "quickToggleScreenshot")) {
            anySelected = true;
            if (FeatureFlags.isGhostScreenshot) shouldDisable = true;
        }
        if (picked(FeatureFlags.quickToggleViewOnce, "quickToggleViewOnce")) {
            anySelected = true;
            if (FeatureFlags.isGhostViewOnce) shouldDisable = true;
        }
        if (picked(FeatureFlags.quickToggleUnlimitedReplays, "quickToggleUnlimitedReplays")) {
            anySelected = true;
            if (FeatureFlags.unlimitedViewOnceReplays) shouldDisable = true;
        }
        if (picked(FeatureFlags.quickToggleStory, "quickToggleStory")) {
            anySelected = true;
            if (FeatureFlags.isGhostStory) shouldDisable = true;
        }
        if (picked(FeatureFlags.quickToggleLive, "quickToggleLive")) {
            anySelected = true;
            if (FeatureFlags.isGhostLive) shouldDisable = true;
        }
        if (picked(FeatureFlags.quickToggleEphemeral, "quickToggleEphemeral")) {
            anySelected = true;
            if (FeatureFlags.keepEphemeralMessages) shouldDisable = true;
        }
        if (picked(FeatureFlags.quickTogglePermanentView, "quickTogglePermanentView")) {
            anySelected = true;
            if (FeatureFlags.permanentViewMode) shouldDisable = true;
        }
        if (picked(FeatureFlags.quickToggleAllowScreenshots, "quickToggleAllowScreenshots")) {
            anySelected = true;
            if (FeatureFlags.allowScreenshots) shouldDisable = true;
        }
        if (picked(FeatureFlags.quickToggleSpoofLastSeen, "quickToggleSpoofLastSeen")) {
            anySelected = true;
            if (FeatureFlags.spoofLastSeen) shouldDisable = true;
        }
        if (picked(FeatureFlags.quickToggleSecretVoice, "quickToggleSecretVoice")) {
            anySelected = true;
            if (FeatureFlags.secretVoiceNotes) shouldDisable = true;
        }
        if (picked(FeatureFlags.quickToggleBlendVisits, "quickToggleBlendVisits")) {
            anySelected = true;
            if (FeatureFlags.hideBlendVisits) shouldDisable = true;
        }

        if (!anySelected) {
            Activity activity = UIHookManager.getCurrentActivity();
            if (activity != null) {
                GhostEmojiManager.addGhostEmojiNextToInbox(activity, false);
            }
            // nothing picked yet: open the picker right here instead of a dead end
            ps.reso.instaeclipse.utils.toast.IeToast.makeText(context, I18n.t(context, R.string.ig_toast_ghost_pick), Toast.LENGTH_LONG).show();
            try {
                ps.reso.instaeclipse.utils.dialog.DialogUtils.showGhostQuickToggleOptions(activity != null ? activity : context);
            } catch (Throwable ignored) { }
            return;
        }

        boolean newState = !shouldDisable; // true = enable, false = disable

        if (picked(FeatureFlags.quickToggleSeen, "quickToggleSeen")) FeatureFlags.isGhostSeen = newState;
        if (picked(FeatureFlags.quickToggleTyping, "quickToggleTyping")) FeatureFlags.isGhostTyping = newState;
        if (picked(FeatureFlags.quickToggleScreenshot, "quickToggleScreenshot")) FeatureFlags.isGhostScreenshot = newState;
        if (picked(FeatureFlags.quickToggleViewOnce, "quickToggleViewOnce")) FeatureFlags.isGhostViewOnce = newState;
        if (picked(FeatureFlags.quickToggleUnlimitedReplays, "quickToggleUnlimitedReplays")) FeatureFlags.unlimitedViewOnceReplays = newState;
        if (picked(FeatureFlags.quickToggleStory, "quickToggleStory")) FeatureFlags.isGhostStory = newState;
        if (picked(FeatureFlags.quickToggleLive, "quickToggleLive")) FeatureFlags.isGhostLive = newState;
        if (picked(FeatureFlags.quickToggleEphemeral, "quickToggleEphemeral")) FeatureFlags.keepEphemeralMessages = newState;
        if (picked(FeatureFlags.quickTogglePermanentView, "quickTogglePermanentView")) FeatureFlags.permanentViewMode = newState;
        if (picked(FeatureFlags.quickToggleAllowScreenshots, "quickToggleAllowScreenshots")) FeatureFlags.allowScreenshots = newState;
        if (picked(FeatureFlags.quickToggleSpoofLastSeen, "quickToggleSpoofLastSeen")) FeatureFlags.spoofLastSeen = newState;
        if (picked(FeatureFlags.quickToggleSecretVoice, "quickToggleSecretVoice")) FeatureFlags.secretVoiceNotes = newState;
        if (picked(FeatureFlags.quickToggleBlendVisits, "quickToggleBlendVisits")) FeatureFlags.hideBlendVisits = newState;

        // Save changes
        SettingsManager.saveAllFlags();

        Activity activity = UIHookManager.getCurrentActivity();
        if (activity != null) {
            GhostEmojiManager.addGhostEmojiNextToInbox(activity, newState); // true = show ghost, false = hide
        }


        // Toast
        if (newState) {
            ps.reso.instaeclipse.utils.toast.IeToast.makeText(context, "👻 " + I18n.t(context, R.string.ig_toast_ghost_enabled), Toast.LENGTH_SHORT).show();
        } else {
            ps.reso.instaeclipse.utils.toast.IeToast.makeText(context, "❌ " + I18n.t(context, R.string.ig_toast_ghost_disabled), Toast.LENGTH_SHORT).show();
        }
    }
}
