package ps.reso.instaeclipse.regression;

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.Test;

/**
 * Gate: MyInsta may be used as a code and layout reference, but its branding must not reach
 * what a user reads. Checks the VISIBLE text of every string resource (the element body), not the
 * resource names, which are internal. Adding a MyInsta name to a visible string fails this test.
 */
public class BrandingGateTest {

    private static final Pattern STRING_ELEMENT =
            Pattern.compile("<string\\b[^>]*>(.*?)</string>", Pattern.DOTALL);
    private static final String FORBIDDEN = "myinsta";

    @Test
    public void noVisibleStringMentionsMyInsta() throws IOException {
        File res = resDir();
        List<String> offenders = new ArrayList<>();
        int checked = 0;
        for (File values : valuesDirs(res)) {
            File[] files = values.listFiles((d, n) -> n.endsWith(".xml"));
            if (files == null) continue;
            for (File f : files) {
                String xml = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                Matcher m = STRING_ELEMENT.matcher(xml);
                while (m.find()) {
                    checked++;
                    if (m.group(1).toLowerCase(Locale.ROOT).contains(FORBIDDEN)) {
                        offenders.add(f.getName() + ": " + m.group(1).trim());
                    }
                }
            }
        }
        assertTrue("expected to scan string resources, found none under " + res, checked > 0);
        if (!offenders.isEmpty()) {
            fail("MyInsta name in visible text (remove or rephrase):\n" + String.join("\n", offenders));
        }
    }

    private static File resDir() {
        File r = new File("src/main/res");
        if (!r.isDirectory()) r = new File("app/src/main/res");
        return r;
    }

    private static List<File> valuesDirs(File res) {
        List<File> out = new ArrayList<>();
        File[] dirs = res.listFiles((d, n) -> n.equals("values") || n.startsWith("values-"));
        if (dirs != null) for (File d : dirs) out.add(d);
        return out;
    }
}
