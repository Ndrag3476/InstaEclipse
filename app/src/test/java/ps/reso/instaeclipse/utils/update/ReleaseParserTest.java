package ps.reso.instaeclipse.utils.update;

import static org.junit.Assert.*;

import java.util.List;
import org.junit.Test;

public class ReleaseParserTest {
    @org.junit.Before public void withRepo() { ps.reso.instaeclipse.utils.core.RepoForTests.set("example/app"); UpdateSource.setForTest(""); }

    @org.junit.After public void thisBuildsRepo() { ps.reso.instaeclipse.utils.core.RepoForTests.reset(); UpdateSource.setForTest(null); }

    static final String R = "https://github.com/example/app/releases";
    static String rel(String tag, boolean pre, boolean draft, String assets) {
        return "{\"tag_name\":\"" + tag + "\",\"name\":\"InstaEclipse " + tag + "\",\"prerelease\":" + pre + ",\"draft\":" + draft
                + ",\"html_url\":\"" + R + "/tag/" + tag + "\",\"body\":\"## Fixes\\n- one\",\"assets\":[" + assets + "]}";
    }
    static String asset(String name, String url, long size) {
        return "{\"name\":\"" + name + "\",\"size\":" + size + ",\"browser_download_url\":\"" + url + "\"}";
    }
    static String apk(String tag) {
        String n = "InstaEclipse-" + tag + ".apk";
        return asset(n, R + "/download/" + tag + "/" + n, 17306500) + "," + asset(n + ".sha256", R + "/download/" + tag + "/" + n + ".sha256", 86);
    }

    @Test public void parsesRealShapeAndPicksAssets() {
        List<ReleaseInfo> l = ReleaseParser.parse("[" + rel("v0.9.1", false, false, apk("v0.9.1")) + "]");
        assertEquals(1, l.size());
        ReleaseInfo r = l.get(0);
        assertEquals("0.9.1", r.version);
        assertEquals("InstaEclipse-v0.9.1.apk", r.apkName);
        assertTrue(r.installable());
        assertEquals(17306500, r.apkSize);
        assertTrue(r.sha256Url.endsWith(".apk.sha256"));
    }

    @Test public void skipsDraftsAndMalformed() {
        String json = "[" + rel("v1.0.0", false, true, apk("v1.0.0")) + ",{\"oops\":1},42," + rel("v0.9.1", false, false, apk("v0.9.1")) + "]";
        List<ReleaseInfo> l = ReleaseParser.parse(json);
        assertEquals(1, l.size());
        assertEquals("0.9.1", l.get(0).version);
    }

    @Test public void anEmptyListIsAnAnswerButAnotherPageIsNot() {
        assertTrue(ReleaseParser.isList("[]\n"));
        for (String no : new String[]{null, "", "<html>Sign in to this Wi-Fi</html>", "{\"message\":\"Not found\"}"})
            assertFalse(String.valueOf(no), ReleaseParser.isList(no));
    }

    @Test public void malformedJsonNeverThrows() {
        assertTrue(ReleaseParser.parse("{not json").isEmpty());
        assertTrue(ReleaseParser.parse("{\"message\":\"API rate limit exceeded\"}").isEmpty());
        assertTrue(ReleaseParser.parse(null).isEmpty());
    }

    @Test public void foreignAssetHostsAreIgnored() {
        String bad = asset("InstaEclipse.apk", "https://evil.example/InstaEclipse.apk", 1) + "," + asset("InstaEclipse.apk.sha256", "http://github.com/x.sha256", 1);
        ReleaseInfo r = ReleaseParser.parse("[" + rel("v2.0.0", false, false, bad) + "]").get(0);
        assertNull(r.apkUrl);
        assertFalse(r.installable());
    }

    @Test public void noChecksumMeansNotInstallable() {
        String only = asset("E.apk", R + "/download/v2/E.apk", 5);
        assertFalse(ReleaseParser.parse("[" + rel("v2.0.0", false, false, only) + "]").get(0).installable());
    }

    @Test public void channelSelection() {
        String json = "[" + rel("v1.0.0-beta1", true, false, apk("v1.0.0-beta1")) + "," + rel("v0.9.1", false, false, apk("v0.9.1")) + "]";
        List<ReleaseInfo> l = ReleaseParser.parse(json);
        assertEquals("0.9.1", ReleaseParser.latest(l, false).version);
        assertTrue(ReleaseParser.latest(l, true).prerelease);
        assertEquals(1, ReleaseParser.forChannel(l, false).size());
        assertTrue(ReleaseParser.isNewer(ReleaseParser.latest(l, false), "0.9.0"));
        assertFalse(ReleaseParser.isNewer(ReleaseParser.latest(l, false), "0.9.1"));
        assertFalse("a debug build isn't older than its release", ReleaseParser.isNewer(ReleaseParser.latest(l, false), "0.9.1 Debug"));
        assertTrue(ReleaseParser.isNewer(ReleaseParser.latest(l, false), "0.9.0 Debug"));
        assertNull(ReleaseParser.latest(ReleaseParser.parse("[]"), true));
    }

    @Test public void versionCodeDecidesWhenTheListNamesOne() {
        String old = rel("v1.0.0", false, false, apk("v1.0.0")), coded = old.replaceFirst("\\{", "{\"version_code\":101,");
        ReleaseInfo r = ReleaseParser.latest(ReleaseParser.parse("[" + old + "," + coded + "]"), false);
        assertEquals(101, r.versionCode);
        assertTrue("replaced under the same name", ReleaseParser.isNewer(r, "1.0.0", 100));
        assertFalse(ReleaseParser.isNewer(r, "1.0.0", 101));
        assertTrue("the tester build gets the release", ReleaseParser.isNewer(r, "1.0.0 Debug", 100));
        assertFalse("a tester build's name isn't a version number", ReleaseParser.isNewer(r, "1.0.0 Debug", 102));
        assertTrue("no code in the list: the name decides", ReleaseParser.isNewer(ReleaseParser.parse("[" + old + "]").get(0), "0.8.3", 24));
        for (String odd : new String[] { "-5", "1.5", "true", "{}", "99999999999999999999" })
            assertEquals(0, ReleaseParser.parse("[" + coded.replace(":101,", ":" + odd + ",") + "]").get(0).versionCode);
    }

    @Test public void sha256Formats() {
        String h = "44341d8603cf4df745aa3d05d5b36e7719b4fecd07b9e291f82698e05781cf99";
        assertEquals(h, ReleaseParser.parseSha256(h + "  InstaEclipse-v0.9.1.apk\n", "InstaEclipse-v0.9.1.apk"));
        assertEquals(h, ReleaseParser.parseSha256(h.toUpperCase() + " *InstaEclipse-v0.9.1.apk", "InstaEclipse-v0.9.1.apk"));
        assertEquals(h, ReleaseParser.parseSha256(h, "x.apk"));
        assertNull(ReleaseParser.parseSha256(h + "  other.apk", "InstaEclipse-v0.9.1.apk"));
        assertNull(ReleaseParser.parseSha256("not a hash", "a.apk"));
        assertNull(ReleaseParser.parseSha256(null, "a.apk"));
    }
}
