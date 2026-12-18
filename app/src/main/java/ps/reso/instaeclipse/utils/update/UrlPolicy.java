package ps.reso.instaeclipse.utils.update;

import java.net.URI;
import java.util.Locale;

import ps.reso.instaeclipse.utils.core.RepoLinks;

/**
 * Origin policy for updates: HTTPS on the default port, and only the current
 * {@link UpdateSource}'s own addresses. For GitHub that includes the CDN hosts its release
 * downloads redirect to; for a hosted source it is that one folder on that one host.
 */
public final class UrlPolicy {
    private UrlPolicy() {}

    static final String[] HOSTS = {
            "api.github.com", "github.com",
            "objects.githubusercontent.com", "release-assets.githubusercontent.com",
            "raw.githubusercontent.com",
    };

    public static boolean isAllowed(String url) {
        if (url == null) return false;
        try {
            URI u = new URI(url);
            if (!"https".equalsIgnoreCase(u.getScheme())) return false;
            if (u.getUserInfo() != null) return false;
            if (u.getPort() != -1 && u.getPort() != 443) return false;
            if (UpdateSource.hosted()) return UpdateSource.inFolder(u);
            if (!RepoLinks.hasRepo()) return false;
            String h = u.getHost();
            if (h == null) return false;
            h = h.toLowerCase(Locale.ROOT);
            for (String ok : HOSTS) if (ok.equals(h)) return true;
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    /** Release page and file links; on github.com they must also belong to this repository. */
    public static boolean isOwnLink(String url) {
        if (!isAllowed(url)) return false;
        if (UpdateSource.hosted()) return true;
        try {
            URI u = new URI(url);
            if (!"github.com".equalsIgnoreCase(u.getHost())) return true; // CDN hosts carry no repo path
            String p = u.getPath() == null ? "" : u.getPath();
            return p.toLowerCase(Locale.ROOT).startsWith(("/" + RepoLinks.repo() + "/").toLowerCase(Locale.ROOT));
        } catch (Exception e) {
            return false;
        }
    }

    /** Changelog links: https only (any host; opened in the external browser, never in-app). */
    public static boolean isSafeExternalLink(String url) {
        if (url == null) return false;
        try {
            URI u = new URI(url);
            return "https".equalsIgnoreCase(u.getScheme()) && u.getHost() != null && u.getUserInfo() == null;
        } catch (Exception e) {
            return false;
        }
    }
}
