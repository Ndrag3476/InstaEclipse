package ps.reso.instaeclipse.utils.update;

import androidx.annotation.Nullable;

import java.net.URI;
import java.util.Locale;

import ps.reso.instaeclipse.BuildConfig;
import ps.reso.instaeclipse.utils.core.RepoLinks;

/**
 * Where updates come from. {@code UPDATE_URL} in app/build.gradle wins: an https folder the
 * project hosts, with a releases.json in the shape of GitHub's releases API. Without it, the
 * releases of {@code GITHUB_REPO}. Without either there are no updates: no request is made and
 * everything about them is hidden. A source never accepts the other one's addresses.
 */
public final class UpdateSource {
    /** The hosted folder without a trailing slash, or empty. */
    private static String base = clean(BuildConfig.UPDATE_URL);

    private UpdateSource() {}

    public static boolean available() { return hosted() || RepoLinks.hasRepo(); }

    /** True when updates come from the project's own host rather than GitHub. */
    static boolean hosted() { return !base.isEmpty(); }

    /** Names the source a saved answer came from; empty when there is none. */
    static String id() { return hosted() ? base : RepoLinks.repo(); }

    /** The list of releases. */
    @Nullable static String listUrl() { return hosted() ? base + "/releases.json" : RepoLinks.releasesApiUrl(); }

    /** Limited fallback for when GitHub's list can't be read; the hosted source has none. */
    @Nullable static String fallbackUrl() { return hosted() ? null : RepoLinks.versionJsonUrl(); }

    /** The page to open when a release has none of its own. */
    @Nullable public static String pageUrl() { return hosted() ? base + "/" : RepoLinks.releasesUrl(); }

    /** True when {@code u} (already known to be plain https) is inside the hosted folder. */
    static boolean inFolder(URI u) {
        if (!hosted()) return false;
        URI b = URI.create(base);
        String path = u.getRawPath();
        return b.getHost().equalsIgnoreCase(u.getHost())
                && path != null && path.startsWith(b.getRawPath() + "/") && !climbs(path);
    }

    /** The fonts and emoji folder of the hosted source ("" when there is none). */
    static String fontsBase() { return hosted() ? base + "/fonts/" : ""; }

    /** True when {@code u} (already known to be plain https) is inside the fonts folder. */
    static boolean inFonts(URI u) {
        String path = u.getRawPath();
        return inFolder(u) && path.startsWith(URI.create(base).getRawPath() + "/fonts/");
    }

    /** ".." in any spelling. Encoded separators and percent signs have no use here either. */
    private static boolean climbs(String rawPath) {
        String p = rawPath.toLowerCase(Locale.ROOT);
        if (p.contains("%2f") || p.contains("%5c") || p.contains("%25")) return true;
        for (String part : p.replace("%2e", ".").split("/")) {
            int params = part.indexOf(';');
            String name = params < 0 ? part : part.substring(0, params);
            if (name.equals(".") || name.equals("..")) return true;
        }
        return false;
    }

    /** Anything but https://host/optional/folder counts as not set. */
    private static String clean(String value) {
        String v = value == null ? "" : value.trim();
        while (v.endsWith("/")) v = v.substring(0, v.length() - 1);
        if (!v.matches("https://[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+(/[A-Za-z0-9_~-][A-Za-z0-9._~-]*)*")) return "";
        try {
            return URI.create(v).getHost() == null ? "" : v;
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    /** Tests only: what a build with another UPDATE_URL would do. Null goes back to this build's. */
    static void setForTest(@Nullable String value) { base = clean(value == null ? BuildConfig.UPDATE_URL : value); }
}
