package ps.reso.instaeclipse.utils.ghost;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

public class GhostPolicyTest {

    @Test
    public void protectionCountMatchesActiveTopLevelKeysOnly() {
        Set<String> on = new HashSet<>(Arrays.asList(
                "isGhostSeen",
                "secretVoiceNotes",
                "hideBlendVisits",
                "unlimitedViewOnceReplays",
                // Child options must not increase the top-level protection count.
                "markSeenReadLocally",
                "markReadAfterReply",
                "seenAfterReacting",
                "markChatRead",
                "markReadEyeButton",
                "storySeenAfterInteraction"
        ));
        assertEquals(4, GhostPolicy.activeProtectionCount(on::contains));
        assertTrue(ps.reso.instaeclipse.utils.feature.FeatureFlags.defaultOn("markReadEyeButton"));
        assertEquals(0, GhostPolicy.activeProtectionCount(k -> false));
        assertEquals(GhostPolicy.PROTECTION_KEYS.size(), GhostPolicy.activeProtectionCount(k -> true));
    }

    @Test
    public void quickToggleMappingCoversAllNewAndExistingEntries() {
        assertEquals("quickToggleSpoofLastSeen", GhostPolicy.quickToggleKeyFor("spoofLastSeen"));
        assertEquals("quickToggleSeen", GhostPolicy.quickToggleKeyFor("isGhostSeen"));
        assertEquals("quickToggleSecretVoice", GhostPolicy.quickToggleKeyFor("secretVoiceNotes"));
        assertEquals("quickToggleBlendVisits", GhostPolicy.quickToggleKeyFor("hideBlendVisits"));
        assertEquals("quickToggleUnlimitedReplays", GhostPolicy.quickToggleKeyFor("unlimitedViewOnceReplays"));
        assertEquals("quickTogglePermanentView", GhostPolicy.quickToggleKeyFor("permanentViewMode"));
        assertNull(GhostPolicy.quickToggleKeyFor("markReadAfterReply"));
        assertNull(GhostPolicy.quickToggleKeyFor(null));
    }

    @Test
    public void replyAndReactionMutationClassification() {
        assertTrue(GhostPolicy.isReplyMutationKind("send_text_message"));
        assertTrue(GhostPolicy.isReplyMutationKind("send_media_share_message"));
        assertTrue(GhostPolicy.isReplyMutationKind("configure_voice_message"));
        assertFalse(GhostPolicy.isReplyMutationKind("send_reaction"));
        assertFalse(GhostPolicy.isReplyMutationKind("send_reaction_message"));
        assertFalse(GhostPolicy.isReplyMutationKind("send_like_message"));
        assertFalse(GhostPolicy.isReplyMutationKind("send_voice_item_seen_marker"));
        assertFalse(GhostPolicy.isReplyMutationKind(""));
        assertFalse(GhostPolicy.isReplyMutationKind(null));

        assertTrue(GhostPolicy.isReactionMutationKind("send_reaction"));
        assertFalse(GhostPolicy.isReactionMutationKind("send_text_message"));

        assertTrue(GhostPolicy.isVoicePlayedMutationKind("send_voice_item_seen_marker"));
        assertFalse(GhostPolicy.isVoicePlayedMutationKind("configure_voice_message"));

        assertTrue(GhostPolicy.isStoryReplyMutationKind("send_reel_share_message"));
        assertTrue(GhostPolicy.isStoryReplyMutationKind("send_story_interaction_reply_text"));
        assertFalse(GhostPolicy.isStoryReplyMutationKind("send_text_message"));
    }

    @Test
    public void reactionAdditionExcludesDeletionsAndLocalIds() {
        assertTrue(GhostPolicy.isReactionAddition("created", "item", "3214567890123456"));
        assertFalse(GhostPolicy.isReactionAddition("deleted", "item", "3214567890123456"));
        assertFalse(GhostPolicy.isReactionAddition("created", "item", "local_987654"));
        assertFalse(GhostPolicy.isReactionAddition("created", "thread", "3214567890123456"));
        assertFalse(GhostPolicy.isReactionAddition("created", "item", ""));
        assertFalse(GhostPolicy.isReactionAddition(null, "item", "3214567890123456"));
    }

    @Test
    public void itemIdOrderingHandlesDifferentLengthsAndBigInts() {
        assertTrue(GhostPolicy.isNewerItemId("100", null));
        assertTrue(GhostPolicy.isNewerItemId("1000", "999"));
        assertTrue(GhostPolicy.isNewerItemId("32000000000000000002", "32000000000000000001"));
        assertFalse(GhostPolicy.isNewerItemId("999", "1000"));
        assertFalse(GhostPolicy.isNewerItemId("100", "100"));
        assertFalse(GhostPolicy.isNewerItemId("", "100"));
    }

    @Test
    public void visualUpdateSuppressionRespectsViewModeAndFlags() {
        // Unconsumed view-once ("once", seenCount == 0):
        assertTrue(GhostPolicy.shouldSuppressVisualUpdate("once", 0, true, false, false));
        assertTrue(GhostPolicy.shouldSuppressVisualUpdate("once", 0, false, true, false));
        assertTrue(GhostPolicy.shouldSuppressVisualUpdate("once", 0, false, false, true));
        assertFalse(GhostPolicy.shouldSuppressVisualUpdate("once", 0, false, false, false));
        // Already consumed view-once (seenCount >= 1):
        assertFalse(GhostPolicy.shouldSuppressVisualUpdate("once", 1, true, true, true));

        // Replayable / allow_replay (seenCount 0 or 1):
        assertTrue(GhostPolicy.shouldSuppressVisualUpdate("replayable", 0, false, true, false));
        assertTrue(GhostPolicy.shouldSuppressVisualUpdate("replayable", 1, false, true, false));
        assertTrue(GhostPolicy.shouldSuppressVisualUpdate("allow_replay", 1, false, true, false));
        assertFalse(GhostPolicy.shouldSuppressVisualUpdate("replayable", 2, true, true, true));
        assertFalse(GhostPolicy.shouldSuppressVisualUpdate("replayable", 0, false, false, false));

        // Permanent view_mode (converted by Unlock view-once/twice):
        assertTrue(GhostPolicy.shouldSuppressVisualUpdate("permanent", 0, true, false, false));
        assertTrue(GhostPolicy.shouldSuppressVisualUpdate("permanent", 0, false, false, true));
        assertFalse(GhostPolicy.shouldSuppressVisualUpdate("permanent", 0, false, true, false));
        assertFalse(GhostPolicy.shouldSuppressVisualUpdate("permanent", 1, true, true, true));
    }
}
