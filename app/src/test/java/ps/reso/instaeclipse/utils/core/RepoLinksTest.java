package ps.reso.instaeclipse.utils.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

import ps.reso.instaeclipse.BuildConfig;

/** The public repository is one build setting, and the app works with and without it. */
public class RepoLinksTest {

    @After public void reset() { RepoForTests.reset(); }

    @Test public void theBuildSettingIsTheOnlySource() {
        assertEquals(BuildConfig.GITHUB_REPO, RepoLinks.repo());
        // That account is closed; a build pointing at it would trust whoever takes the name next.
        assertFalse(BuildConfig.GITHUB_REPO.toLowerCase(java.util.Locale.ROOT).startsWith("reso7200/"));
    }

    @Test public void withoutARepositoryThereAreNoLinksAndReportsGoToTelegram() {
        for (String none : new String[]{"", "  ", "name-only", "https://github.com/a/b", "a/b/c"}) {
            RepoForTests.set(none);
            assertFalse(none, RepoLinks.hasRepo());
            assertNull(RepoLinks.repoUrl());
            assertNull(RepoLinks.contributorsUrl());
            assertNull(RepoLinks.releasesUrl());
            assertNull(RepoLinks.latestReleaseUrl());
            assertNull(RepoLinks.releasesApiUrl());
            assertNull(RepoLinks.versionJsonUrl());
            assertEquals(RepoLinks.TELEGRAM_URL, RepoLinks.reportUrl());
        }
    }

    @Test public void settingARepositoryBringsEveryLinkBack() {
        RepoForTests.set("example/app");
        assertTrue(RepoLinks.hasRepo());
        assertEquals("https://github.com/example/app", RepoLinks.repoUrl());
        assertEquals("https://github.com/example/app/graphs/contributors", RepoLinks.contributorsUrl());
        assertEquals("https://github.com/example/app/releases", RepoLinks.releasesUrl());
        assertEquals("https://github.com/example/app/releases/latest", RepoLinks.latestReleaseUrl());
        assertEquals("https://github.com/example/app/issues/new/choose", RepoLinks.reportUrl());
        assertEquals("https://api.github.com/repos/example/app/releases?per_page=10", RepoLinks.releasesApiUrl());
        assertEquals("https://raw.githubusercontent.com/example/app/refs/heads/main/version.json",
                RepoLinks.versionJsonUrl());
    }
}
