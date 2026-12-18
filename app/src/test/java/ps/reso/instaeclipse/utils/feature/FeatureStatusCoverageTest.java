package ps.reso.instaeclipse.utils.feature;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Every feature the load toast lists (FeatureSupport) must report its hook with
 * FeatureStatusTracker.setHooked somewhere. Without that the toast can never tell the user whether
 * it works, so a broken lookup goes unnoticed. hook-verify's "Feature status" section checks the
 * same thing at runtime against a real APK.
 */
public class FeatureStatusCoverageTest {

    private static File src(String rel) {
        File f = new File("src/main/java/ps/reso/instaeclipse/" + rel);
        return f.exists() ? f : new File("app/" + f.getPath());
    }

    @Test public void everyRegisteredFeatureReportsItsHook() throws IOException {
        Set<String> keys = new TreeSet<>();
        for (Set<String> status : FeatureSupport.mapping().values()) keys.addAll(status);
        assertTrue("too few keys: " + keys, keys.size() > 50);

        List<String> hookedLines = new ArrayList<>();
        Path root = src("").toPath();
        try (Stream<Path> files = Files.walk(root)) {
            for (Path p : (Iterable<Path>) files.filter(x -> x.toString().endsWith(".java"))::iterator) {
                for (String line : Files.readAllLines(p, StandardCharsets.UTF_8)) {
                    if (line.contains("setHooked(")) hookedLines.add(line);
                }
            }
        }
        List<String> missing = new ArrayList<>();
        for (String k : keys) {
            String lit = "\"" + k + "\"";
            if (hookedLines.stream().noneMatch(l -> l.contains(lit))) missing.add(k);
        }
        assertTrue("features with no setHooked(\"key\") call (the load toast can't report them): " + missing,
                missing.isEmpty());
    }
}
