package ps.reso.instaeclipse.utils.dialog;

import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashSet;
import java.util.Set;

import org.junit.Test;

/**
 * Every screen a search result points at must be one the search can open. History, Instants and
 * Unsent were missing, so tapping any of their results did nothing.
 */
public class MenuSearchOpensTest {

    private static String openSectionSource() throws Exception {
        File f = new File("src/main/java/ps/reso/instaeclipse/utils/dialog/DialogUtils.java");
        if (!f.exists()) f = new File("app/" + f.getPath());
        String src = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        int start = src.indexOf("private static void openSectionImpl(");
        int end = src.indexOf("default:", start);
        assertTrue("openSectionImpl not found", start > 0 && end > start);
        return src.substring(start, end);
    }

    @Test public void everySearchTargetOpens() throws Exception {
        Set<String> targets = new LinkedHashSet<>();
        for (Object[] sec : MenuSearchIndex.SECTIONS) targets.add((String) sec[0]);
        for (Object[] row : MenuSearchIndex.ROWS) targets.add((String) row[2]);
        String body = openSectionSource();
        for (String t : targets) {
            if (t == null || !t.startsWith("show")) continue;
            assertTrue("search can't open " + t, body.contains("case \"" + t + "\""));
        }
    }
}
