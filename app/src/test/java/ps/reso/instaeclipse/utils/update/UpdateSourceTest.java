package ps.reso.instaeclipse.utils.update;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.SharedPreferences;

import org.junit.After;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import ps.reso.instaeclipse.utils.core.RepoForTests;

/** Updates come from the hosted folder, else from GitHub, else they are off, not broken. */
public class UpdateSourceTest {
    private static final String OLD = "https://github.com/ReSo7200/InstaEclipse/releases";
    private final Predicate<String> policy = UpdateHttp.policy;

    @After public void reset() {
        UpdateHttp.policy = policy;
        RepoForTests.reset();
        UpdateSource.setForTest(null);
    }

    @Test public void withoutASourceNoRequestIsMade() {
        RepoForTests.set("");
        UpdateSource.setForTest("");
        assertFalse(UpdateSource.available());
        assertNull(UpdateSource.listUrl());
        assertNull(UpdateSource.pageUrl());
        List<String> asked = new ArrayList<>();
        UpdateHttp.policy = url -> { asked.add(url); return false; };
        // No context either: not even an earlier answer is read.
        UpdateRepository.Result r = UpdateRepository.load(null, 0);
        assertEquals(UpdateRepository.Source.NONE, r.source);
        assertTrue(r.releases.isEmpty());
        assertTrue(asked.toString(), asked.isEmpty());
    }

    @Test public void nothingCountsAsTheProjectsOwnRelease() {
        RepoForTests.set("");
        assertFalse(UrlPolicy.isOwnLink(OLD));
        assertFalse(UrlPolicy.isOwnLink("https://objects.githubusercontent.com/x"));
        assertFalse(UrlPolicy.isOwnLink("https://github.com//x"));
    }

    @Test public void aReleaseOfTheOldRepositoryIsNeverInstallable() {
        RepoForTests.set("example/app");
        String name = "InstaEclipse.apk";
        ReleaseInfo r = ReleaseParser.parse("[{\"tag_name\":\"v9\",\"html_url\":\"" + OLD + "/tag/v9\",\"assets\":["
                + ReleaseParserTest.asset(name, OLD + "/download/v9/" + name, 5) + ","
                + ReleaseParserTest.asset(name + ".sha256", OLD + "/download/v9/" + name + ".sha256", 5) + "]}]").get(0);
        assertNull(r.htmlUrl);
        assertNull(r.apkUrl);
        assertFalse(r.installable());
    }

    private static final String BASE = "https://example.com/instaeclipse";

    @Test public void theHostedFolderComesFirst() {
        RepoForTests.set("example/app");
        UpdateSource.setForTest("");
        assertFalse(UpdateSource.hosted());
        assertEquals("example/app", UpdateSource.id());
        assertEquals("https://api.github.com/repos/example/app/releases?per_page=10", UpdateSource.listUrl());
        assertEquals("https://github.com/example/app/releases", UpdateSource.pageUrl());
        assertTrue(UpdateSource.fallbackUrl().endsWith("/version.json"));

        for (String setting : new String[]{BASE, BASE + "/"}) {
            UpdateSource.setForTest(setting);
            assertTrue(UpdateSource.available());
            assertEquals(BASE, UpdateSource.id());
            assertEquals(BASE + "/releases.json", UpdateSource.listUrl());
            assertEquals(BASE + "/", UpdateSource.pageUrl());
            assertNull("no version.json here", UpdateSource.fallbackUrl());
        }
        RepoForTests.set("");
        assertTrue("works without a repository", UpdateSource.available());
    }

    @Test public void onlyAPlainHttpsFolderIsASource() {
        RepoForTests.set("");
        for (String bad : new String[]{"http://example.com/a", "example.com/a", "https://u@example.com/a",
                "https://example.com:8443/a", "https://example.com/a?b", "https://example.com/../a", "https://example.com/%2e%2e/a"}) {
            UpdateSource.setForTest(bad);
            assertFalse(bad, UpdateSource.available());
        }
    }

    @Test public void onlyAddressesInTheFolderAreAllowed() {
        RepoForTests.set("example/app");
        UpdateSource.setForTest(BASE);
        for (String ok : new String[]{BASE + "/releases.json", BASE + "/", BASE + "/v1.0.0/InstaEclipse-1.0.0.apk",
                "https://EXAMPLE.com/instaeclipse/a..b.apk", "https://example.com:443/instaeclipse/a.apk"}) {
            assertTrue(ok, UrlPolicy.isAllowed(ok));
            assertTrue(ok, UrlPolicy.isOwnLink(ok));
        }
        for (String bad : new String[]{
                "http://example.com/instaeclipse/a.apk", "https://example.com:8443/instaeclipse/a.apk",
                "https://u:p@example.com/instaeclipse/a.apk", "https://example.com@evil.com/instaeclipse/a.apk",
                "https://example.com.evil.com/instaeclipse/a.apk", "https://evilexample.com/instaeclipse/a.apk",
                "https://www.example.com/instaeclipse/a.apk", "https://example.com./instaeclipse/a.apk",
                "https://example.com/other/a.apk", "https://example.com/instaeclipse-evil/a.apk", "https://example.com/instaeclipse",
                BASE + "/../a.apk", BASE + "/x/../../a.apk", BASE + "/%2e%2e/a.apk", BASE + "/.%2E/a.apk", BASE + "/..%2fa.apk",
                BASE + "/%252e%252e/a.apk", BASE + "/..;/a.apk", BASE + "/..\\a.apk", BASE + "/..",
                "https://github.com/example/app/releases/download/v1/a.apk", "https://api.github.com/repos/example/app/releases",
                "https://objects.githubusercontent.com/x", null}) {
            assertFalse(bad, UrlPolicy.isAllowed(bad));
            assertFalse(bad, UrlPolicy.isOwnLink(bad));
        }
        UpdateSource.setForTest("");
        assertFalse("not for the GitHub source", UrlPolicy.isAllowed(BASE + "/a.apk"));
    }

    @Test public void theHostedListIsReadLikeGithubs() {
        UpdateSource.setForTest(BASE);
        String name = "InstaEclipse-1.0.0.apk";
        ReleaseInfo r = ReleaseParser.parse("[{\"tag_name\":\"v1.0.0\",\"html_url\":\"" + OLD + "\",\"assets\":["
                + ReleaseParserTest.asset(name, BASE + "/" + name, 5) + ","
                + ReleaseParserTest.asset(name + ".sha256", BASE + "/" + name + ".sha256", 5) + "]}]").get(0);
        assertTrue(r.installable());
        assertEquals(BASE + "/" + name, r.apkUrl);
        assertNull("a page outside the folder is dropped, so the folder itself opens", r.htmlUrl);
    }

    /** An answer saved from one source must not be shown, or installed from, under another. */
    @Test public void changingTheSourceForgetsTheSavedAnswer() {
        RepoForTests.set("example/app");
        UpdateSource.setForTest(BASE);
        Map<String, Object> saved = new HashMap<>();
        saved.put("source", "example/app");
        saved.put("body", "[{\"tag_name\":\"v9\"}]");
        saved.put("etag", "\"v1\"");
        saved.put("fetchedAt", System.currentTimeMillis());
        saved.put("prerelease", true);
        UpdateRepository.forgetOtherSource(prefs(saved));
        assertEquals(BASE, saved.get("source"));
        assertFalse(saved.containsKey("body"));
        assertFalse(saved.containsKey("etag"));
        assertEquals("the person's own choice stays", true, saved.get("prerelease"));

        saved.put("body", "[{\"tag_name\":\"v9\"}]");
        UpdateRepository.forgetOtherSource(prefs(saved));
        assertTrue("the same source keeps its answer", saved.containsKey("body"));
    }

    private static SharedPreferences prefs(Map<String, Object> values) {
        Object[] editor = new Object[1];
        editor[0] = Proxy.newProxyInstance(UpdateSourceTest.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.Editor.class}, (p, m, a) -> {
                    if (m.getName().equals("remove")) values.remove(a[0]);
                    else if (m.getName().startsWith("put")) values.put((String) a[0], a[1]);
                    return m.getReturnType() == SharedPreferences.Editor.class ? p : null;
                });
        return (SharedPreferences) Proxy.newProxyInstance(UpdateSourceTest.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class}, (p, m, a) ->
                        m.getName().equals("edit") ? editor[0] : values.getOrDefault(a[0], a[1]));
    }
}
