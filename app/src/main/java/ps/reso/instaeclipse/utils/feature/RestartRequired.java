package ps.reso.instaeclipse.utils.feature;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Features whose hooks are only installed when the flag is on at Instagram startup, so switching
 * them (on, at least) needs an Instagram restart. Both settings UIs (companion and in-IG dialog)
 * use {@link #withNote} so the label says so.
 */
public final class RestartRequired {

    public static final Set<String> KEYS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "customFontEnabled",    // CustomFontHook.install: typeface hooks only when on
            "customEmojiEnabled",   // CustomFontHook.install: typeface hooks only when on
            "disableVideoAutoPlay", // DisableVideoAutoPlayHook: overlay lifecycle hooks only when on
            "customStoryRingSize",  // StoryRingSizeHook.install returns when off
            "glassTabBar",          // GlassTabBarHook: installed at startup only
            "floatingTabBar",       // GlassTabBarHook: the bar style is chosen at startup
            "glassSheets",          // GlassSheetHook: watches the sheets from the next start
            "glassTopBar",          // GlassTopBarHook: watches Home from the next start
            "glassChats",           // GlassChatHook: watches chats from the next start
            "edgeToEdge",           // EdgeToEdgeHook: installed at startup only
            "holdLeftSlowMotion",   // PlaybackSpeedHook: its text hint hooks only when on at startup
            "savedOnProfile",       // label already says so
            "expandCaptions")));    // label already says so

    private RestartRequired() {}

    public static boolean isRestartRequired(String key) {
        return key != null && KEYS.contains(key);
    }

    /**
     * {@code label} plus " (note)" for restart-required keys. Labels that already mention a
     * restart are returned unchanged, so the note is never doubled.
     */
    public static String withNote(String label, String key, String note) {
        if (label == null || note == null || note.isEmpty() || !isRestartRequired(key)) return label;
        // A translated label may carry its own restart hint in brackets at the end.
        String trimmed = label.trim();
        if (label.toLowerCase(Locale.ROOT).contains("restart")
                || label.toLowerCase(Locale.ROOT).contains(note.toLowerCase(Locale.ROOT))
                || trimmed.endsWith(")") || trimmed.endsWith("）")) return label;
        return label + " (" + note + ")";
    }
}
