package ps.reso.instaeclipse.utils.patcher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Which files "Get Instagram" accepts, and which parts of a bundle it installs. */
public class InstagramFileTest {
    private static final String ORIGINAL = "5f3e50f435583c9ae626302a71f7340044087a7e2c60adacfc254205a993e305";
    private static final String ROTATED = "3a10c50c";

    private static List<String> set(String... s) { return Arrays.asList(s); }

    @Test public void onlyInstagramsOwnSignatureIsAccepted() {
        assertTrue(InstagramSignature.isInstagram(set(ORIGINAL), set()));
        assertFalse(InstagramSignature.isInstagram(set(), set()));
        assertFalse(InstagramSignature.isInstagram(set("ab"), set()));
        assertFalse("an extra signer is not Instagram", InstagramSignature.isInstagram(set(ORIGINAL, "ab"), set()));
        assertFalse("another app's lineage", InstagramSignature.isInstagram(set("ab"), set("cd", "ab")));
    }

    @Test public void theNewKeyNeedsTheOldOneInItsHistory() {
        String rotated = null;
        for (java.lang.reflect.Field f : InstagramSignature.class.getDeclaredFields()) {
            try {
                f.setAccessible(true);
                Object v = f.get(null);
                if (v instanceof String && ((String) v).startsWith(ROTATED)) rotated = (String) v;
            } catch (ReflectiveOperationException | RuntimeException ignored) { }
        }
        assertTrue(rotated != null);
        assertFalse(InstagramSignature.isInstagram(set(rotated), set()));
        assertFalse(InstagramSignature.isInstagram(set(rotated), set(rotated)));
        assertTrue(InstagramSignature.isInstagram(set(rotated), set(ORIGINAL, rotated)));
    }

    @Test public void onlyThePhonesOwnLibrariesAreInstalled() {
        List<String> bundle = Arrays.asList("base.apk", "split_config.arm64_v8a.apk", "split_config.armeabi_v7a.apk",
                "split_config.x86_64.apk", "split_config.en.apk", "split_config.xxhdpi.apk");
        List<String> parts = InstagramFile.entriesFor(bundle, "base.apk", new String[]{"arm64-v8a", "armeabi-v7a"});
        assertTrue(parts.contains("base.apk"));
        assertTrue(parts.contains("split_config.arm64_v8a.apk"));
        assertFalse(parts.contains("split_config.x86_64.apk"));
        assertTrue(parts.contains("split_config.en.apk"));
        assertTrue(parts.contains("split_config.xxhdpi.apk"));
        assertEquals(Collections.singletonList("base.apk"),
                InstagramFile.entriesFor(Collections.singletonList("base.apk"), "base.apk", new String[]{"arm64-v8a"}));
    }
}
