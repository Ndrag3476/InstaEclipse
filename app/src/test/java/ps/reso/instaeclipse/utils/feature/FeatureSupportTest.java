package ps.reso.instaeclipse.utils.feature;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** A row is greyed only when the whole feature is surely absent from the running Instagram version. */
public class FeatureSupportTest {
    @Before @After public void clean() {
        FeatureStatusTracker.reset();
    }

    @Test public void missingCountsOnlyOnceEveryHookWasTried() {
        FeatureStatusTracker.setMissing("GhostTyping");
        assertTrue("still installing", FeatureSupport.isSupported("isGhostTyping"));
        assertTrue(FeatureSupport.unsupported().isEmpty());
        FeatureStatusTracker.setInstallFinished();
        assertFalse(FeatureSupport.isSupported("isGhostTyping"));
        assertFalse("its quick option follows", FeatureSupport.isSupported("quickToggleTyping"));
        assertTrue(FeatureSupport.isSupported("isGhostStory"));
        assertTrue("a setting without a hook is never greyed", FeatureSupport.isSupported("noSuchSetting"));
        assertEquals(new TreeSet<>(Arrays.asList("isGhostTyping", "quickToggleTyping")), FeatureSupport.unsupported());
    }

    @Test public void otherFailuresStayEnabled() {
        FeatureStatusTracker.setBroken("GhostTyping", "timed out");
        FeatureStatusTracker.setMissing("GhostTyping");
        FeatureStatusTracker.setMissing("GhostStory");
        FeatureStatusTracker.setBroken("GhostStory", "exception");
        FeatureStatusTracker.setHooked("GhostLive");
        FeatureStatusTracker.setMissing("GhostLive");
        FeatureStatusTracker.setMissing("GhostViewOnce");
        FeatureStatusTracker.setHooked("GhostViewOnce");
        FeatureStatusTracker.setInstallFinished();
        assertTrue(FeatureSupport.unsupported().isEmpty());
        assertTrue(FeatureStatusTracker.isBroken("GhostTyping"));
        assertFalse(FeatureStatusTracker.isBroken("GhostLive"));
    }

    @Test public void aSearchThatThrewGreysNothing() {
        FeatureStatusTracker.setMissing("GhostTyping");
        FeatureStatusTracker.lookupFailed();
        FeatureStatusTracker.setInstallFinished();
        assertFalse(FeatureStatusTracker.lookupsReliable());
        assertTrue(FeatureSupport.unsupported().isEmpty());
    }

    @Test public void unsupportedIsNotAFailureInTheHealthList() {
        FeatureStatusTracker.setEnabled("GhostTyping", 1);
        FeatureStatusTracker.setEnabled("GhostStory", 1);
        FeatureStatusTracker.setMissing("GhostTyping");
        FeatureStatusTracker.setBroken("GhostStory", "exception");
        FeatureStatusTracker.setInstallFinished();
        assertEquals(new HashSet<>(Arrays.asList("GhostStory")), FeatureStatusTracker.getHealthStatus().keySet());
    }

    @Test public void aSettingWithSeveralHooksNeedsAllOfThemMissing() {
        for (Map.Entry<String, Set<String>> e : FeatureSupport.mapping().entrySet()) {
            if (e.getValue().size() < 2) continue;
            FeatureStatusTracker.reset();
            FeatureStatusTracker.setMissing(e.getValue().iterator().next());
            FeatureStatusTracker.setInstallFinished();
            assertTrue(e.getKey(), FeatureSupport.isSupported(e.getKey()));
        }
    }

    @Test public void textFromInstagramKeepsOnlyKnownSettings() {
        assertEquals(new TreeSet<>(Arrays.asList("isGhostLive", "isGhostTyping")),
                FeatureSupport.parse("isGhostTyping,,evil\nkey,isGhostLive"));
        assertTrue(FeatureSupport.parse("").isEmpty());
        assertTrue(FeatureSupport.parse(null).isEmpty());
    }

    @Test public void everySettingInTheTableExists() {
        Set<String> catalog = new HashSet<>();
        for (FeatureCatalog.Entry e : FeatureCatalog.ALL) catalog.add(e.key);
        for (String setting : FeatureSupport.mapping().keySet()) {
            if (catalog.contains(setting)) continue;
            try {
                FeatureFlags.class.getField(setting);
            } catch (NoSuchFieldException e) {
                throw new AssertionError("no such setting: " + setting);
            }
        }
    }

    /** A hook that reports "not in this version" under a name no switch knows would grey nothing. */
    @Test public void everyMissingReportBelongsToASetting() throws Exception {
        Set<String> known = new HashSet<>();
        for (Set<String> keys : FeatureSupport.mapping().values()) known.addAll(keys);
        known.add("feedVideoTapPause"); // has no switch
        File root = new File("src/main/java");
        if (!root.exists()) root = new File("app/src/main/java");
        Pattern call = Pattern.compile("setMissing\\(\\s*\"([^\"]+)\"");
        Set<String> unknown = new TreeSet<>();
        int found = 0;
        try (Stream<Path> files = Files.walk(root.toPath())) {
            for (Path p : (Iterable<Path>) files.filter(x -> x.toString().endsWith(".java"))::iterator) {
                Matcher m = call.matcher(new String(Files.readAllBytes(p), StandardCharsets.UTF_8));
                while (m.find()) {
                    found++;
                    if (!known.contains(m.group(1))) unknown.add(m.group(1));
                }
            }
        }
        assertTrue("found only " + found, found > 20);
        assertTrue("reported but in no row of FeatureSupport: " + unknown, unknown.isEmpty());
    }
}
