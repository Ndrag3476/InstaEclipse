package ps.reso.instaeclipse.utils.text;

import java.util.Collection;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** An exported chat says where a photo or video is missing, instead of leaving it out. */
public final class ExportMedia {
    private ExportMedia() { }

    /** Puts {@code note} in the place of every media element whose file is in {@code missing}. */
    public static String markMissing(String html, Collection<String> missing, String note) {
        String safe = note.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        for (String name : missing) {
            html = Pattern.compile("<(video|audio|img)\\b[^>]*\\bsrc=\"" + Pattern.quote(name) + "\"[^>]*>(</\\1>)?")
                    .matcher(html).replaceAll(Matcher.quoteReplacement("<div class=ph>" + safe + "</div>"));
        }
        return html;
    }
}
