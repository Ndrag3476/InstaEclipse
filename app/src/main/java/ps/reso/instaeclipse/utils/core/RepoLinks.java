package ps.reso.instaeclipse.utils.core;

import androidx.annotation.Nullable;

import ps.reso.instaeclipse.BuildConfig;

/**
 * Links to this project's public GitHub repository. Its "owner/name" lives in one place,
 * {@code GITHUB_REPO} in app/build.gradle, and may be empty while the project has no public home.
 * Then every repository link is null: no update request is made, the rows that would open one are
 * left out, and problems are reported in the Telegram group.
 */
public final class RepoLinks {

    /** Official community. */
    public static final String TELEGRAM_URL = "https://t.me/EclipseMods_Discussion";

    /** Tips for hosting and tools. Becomes an address on the project's own domain once that is live. */
    public static final String SUPPORT_URL = "https://ko-fi.com/eclipsemodsdev";

    /**
     * Invite to the Discord server. Empty until the owner opens the server; the Discord rows stay
     * hidden until then.
     */
    public static final String DISCORD_URL = BuildConfig.DISCORD_URL;

    public static boolean hasDiscord() { return !DISCORD_URL.isEmpty(); }

    private static String repo = clean(BuildConfig.GITHUB_REPO);

    private RepoLinks() {}

    /** False while the project has no public repository. */
    public static boolean hasRepo() { return !repo.isEmpty(); }

    /** "owner/name", or empty. */
    public static String repo() { return repo; }

    @Nullable public static String repoUrl() { return page(""); }

    @Nullable public static String contributorsUrl() { return page("/graphs/contributors"); }

    @Nullable public static String releasesUrl() { return page("/releases"); }

    @Nullable public static String latestReleaseUrl() { return page("/releases/latest"); }

    /** Where "Report a problem" goes: a new issue, or the Telegram group without a repository. */
    public static String reportUrl() { return hasRepo() ? page("/issues/new/choose") : TELEGRAM_URL; }

    /** GitHub's list of this repository's releases. */
    @Nullable public static String releasesApiUrl() {
        return hasRepo() ? "https://api.github.com/repos/" + repo + "/releases?per_page=10" : null;
    }

    /** Update manifest on the default branch, for when the releases list can't be read. */
    @Nullable public static String versionJsonUrl() {
        return hasRepo() ? "https://raw.githubusercontent.com/" + repo + "/refs/heads/main/version.json" : null;
    }

    @Nullable private static String page(String path) {
        return hasRepo() ? "https://github.com/" + repo + path : null;
    }

    /** Anything that isn't a plain "owner/name" counts as no repository. */
    private static String clean(String value) {
        String v = value == null ? "" : value.trim();
        return v.matches("[A-Za-z0-9-]+/[A-Za-z0-9._-]+") ? v : "";
    }

    /** Tests only: what a build with another GITHUB_REPO would do. Null goes back to this build's. */
    static void setForTest(@Nullable String value) { repo = clean(value == null ? BuildConfig.GITHUB_REPO : value); }
}
