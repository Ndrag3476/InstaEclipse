package ps.reso.instaeclipse.utils.core;

/** Lets tests in other packages act as a build with a given GITHUB_REPO ("" for none). */
public final class RepoForTests {
    private RepoForTests() { }

    public static void set(String repo) { RepoLinks.setForTest(repo); }

    public static void reset() { RepoLinks.setForTest(null); }
}
