package ps.reso.instaeclipse.utils.ghost;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Pure policy helpers for Ghost Mode: protection counts, quick-toggle key mapping,
 * reply/reaction read-receipt rules, and view-once visual-update suppression rules.
 *
 * <p>Kept free of Android and Xposed dependencies so every rule is unit-tested on the JVM.
 */
public final class GhostPolicy {

    /**
     * Top-level Ghost privacy protections counted in the Ghost Mode status header.
     * Child options (e.g. Read locally, Seen after reply) modify a protection rather than
     * counting as an extra standalone protection.
     */
    public static final List<String> PROTECTION_KEYS = Collections.unmodifiableList(Arrays.asList(
            "spoofLastSeen",
            "airplaneMode",
            "isGhostSeen",
            "isGhostTyping",
            "secretVoiceNotes",
            "hideBlendVisits",
            "isGhostStory",
            "isGhostLive",
            "isGhostScreenshot",
            "isGhostViewOnce",
            "unlimitedViewOnceReplays",
            "permanentViewMode"
    ));

    /** Feature flag key -> its corresponding quickToggle* preference key. */
    public static final Map<String, String> QUICK_TOGGLE_BY_FEATURE;
    static {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("spoofLastSeen", "quickToggleSpoofLastSeen");
        m.put("isGhostSeen", "quickToggleSeen");
        m.put("isGhostTyping", "quickToggleTyping");
        m.put("secretVoiceNotes", "quickToggleSecretVoice");
        m.put("hideBlendVisits", "quickToggleBlendVisits");
        m.put("isGhostStory", "quickToggleStory");
        m.put("isGhostLive", "quickToggleLive");
        m.put("isGhostScreenshot", "quickToggleScreenshot");
        m.put("allowScreenshots", "quickToggleAllowScreenshots");
        m.put("isGhostViewOnce", "quickToggleViewOnce");
        m.put("unlimitedViewOnceReplays", "quickToggleUnlimitedReplays");
        m.put("permanentViewMode", "quickTogglePermanentView");
        m.put("keepEphemeralMessages", "quickToggleEphemeral");
        QUICK_TOGGLE_BY_FEATURE = Collections.unmodifiableMap(m);
    }

    private GhostPolicy() {}

    /** Quick-toggle preference key for {@code featureKey}, or null if not quick-toggleable. */
    public static String quickToggleKeyFor(String featureKey) {
        return featureKey == null ? null : QUICK_TOGGLE_BY_FEATURE.get(featureKey);
    }

    /** Count of currently active top-level Ghost protections. */
    public static int activeProtectionCount(Predicate<String> isOn) {
        if (isOn == null) return 0;
        int count = 0;
        for (String key : PROTECTION_KEYS) {
            if (isOn.test(key)) count++;
        }
        return count;
    }

    /** Count of currently active top-level Ghost protections from live {@code FeatureFlags}. */
    public static int activeProtectionCount() {
        return activeProtectionCount(key -> {
            switch (key) {
                case "spoofLastSeen": return ps.reso.instaeclipse.utils.feature.FeatureFlags.spoofLastSeen;
                case "airplaneMode": return ps.reso.instaeclipse.utils.feature.FeatureFlags.airplaneMode;
                case "isGhostSeen": return ps.reso.instaeclipse.utils.feature.FeatureFlags.isGhostSeen;
                case "isGhostTyping": return ps.reso.instaeclipse.utils.feature.FeatureFlags.isGhostTyping;
                case "secretVoiceNotes": return ps.reso.instaeclipse.utils.feature.FeatureFlags.secretVoiceNotes;
                case "hideBlendVisits": return ps.reso.instaeclipse.utils.feature.FeatureFlags.hideBlendVisits;
                case "isGhostStory": return ps.reso.instaeclipse.utils.feature.FeatureFlags.isGhostStory;
                case "isGhostLive": return ps.reso.instaeclipse.utils.feature.FeatureFlags.isGhostLive;
                case "isGhostScreenshot": return ps.reso.instaeclipse.utils.feature.FeatureFlags.isGhostScreenshot;
                case "isGhostViewOnce": return ps.reso.instaeclipse.utils.feature.FeatureFlags.isGhostViewOnce;
                case "unlimitedViewOnceReplays": return ps.reso.instaeclipse.utils.feature.FeatureFlags.unlimitedViewOnceReplays;
                case "permanentViewMode": return ps.reso.instaeclipse.utils.feature.FeatureFlags.permanentViewMode;
                default: return false;
            }
        });
    }

    /** True when a DirectMutation kind represents sending a DM reply message. */
    public static boolean isReplyMutationKind(String kind) {
        if (kind == null || kind.isEmpty()) return false;
        if ("configure_voice_message".equals(kind)) return true;
        return kind.startsWith("send_")
                && kind.endsWith("_message")
                && !kind.contains("reaction")
                && !"send_like_message".equals(kind);
    }

    /** True when a DirectMutation kind represents a DM reaction mutation. */
    public static boolean isReactionMutationKind(String kind) {
        return "send_reaction".equals(kind);
    }

    /** True when a DirectMutation kind represents a voice-note played receipt. */
    public static boolean isVoicePlayedMutationKind(String kind) {
        return "send_voice_item_seen_marker".equals(kind);
    }

    /** True when a DirectMutation kind represents a story reply or story emoji reaction. */
    public static boolean isStoryReplyMutationKind(String kind) {
        return "send_reel_share_message".equals(kind)
                || "send_story_interaction_reply_text".equals(kind);
    }

    /**
     * True when a reaction payload represents adding or changing a reaction (not deleting one).
     * Removing a reaction uses status {@code "deleted"} and must never send Seen.
     */
    public static boolean isReactionAddition(String status, String node, String itemId) {
        return "created".equals(status)
                && "item".equals(node)
                && itemId != null
                && !itemId.isEmpty()
                && !itemId.startsWith("local_");
    }

    /**
     * Numeric-string message id comparison: returns true if {@code candidate} is strictly newer
     * than {@code current}. Handles Instagram's 64-bit/bigint string item IDs cleanly.
     */
    public static boolean isNewerItemId(String candidate, String current) {
        if (candidate == null || candidate.isEmpty()) return false;
        if (current == null || current.isEmpty()) return true;
        if (candidate.length() != current.length()) return candidate.length() > current.length();
        return candidate.compareTo(current) > 0;
    }

    /** True when view-once/replayable media still has remaining views. */
    public static boolean isUnconsumedVisual(String viewMode, int seenCount) {
        if (seenCount < 0) return false;
        if ("once".equals(viewMode)) return seenCount < 1;
        return ("replayable".equals(viewMode) || "allow_replay".equals(viewMode)) && seenCount < 2;
    }

    /**
     * Whether {@code DirectVisualMessageViewerController}'s visual-consumed update should be
     * suppressed for an item with {@code viewMode} and {@code seenCount}.
     */
    public static boolean shouldSuppressVisualUpdate(
            String viewMode, int seenCount,
            boolean hideOpened, boolean unlimitedReplays, boolean permanentView) {
        if ("permanent".equals(viewMode) && seenCount == 0) {
            return hideOpened || permanentView;
        }
        return isUnconsumedVisual(viewMode, seenCount)
                && (hideOpened || unlimitedReplays || permanentView);
    }
}
