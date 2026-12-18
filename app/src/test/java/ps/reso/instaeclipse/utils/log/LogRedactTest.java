package ps.reso.instaeclipse.utils.log;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LogRedactTest {

    private static final String CDN =
            "https://scontent-bom1-1.cdninstagram.com/v/t51.2885-15/123456789_987654321_n.jpg"
                    + "?stp=dst-jpg&_nc_ht=x&oh=00_SECRETSIG&oe=6750ABCD";

    @Test public void signedCdnUrlLosesQueryAndFilename() {
        String r = LogRedact.text("(InstaEclipse | Reel) media tag hit, url=" + CDN + " done");
        assertEquals("(InstaEclipse | Reel) media tag hit, url=https://scontent-bom1-1.cdninstagram.com/v/… done", r);
        assertFalse(r.contains("SECRETSIG"));
        assertFalse(r.contains("oe="));
        assertFalse(r.contains("123456789"));
    }

    @Test public void shareLinkLosesShortcodeAndTracking() {
        String r = LogRedact.url("https://www.instagram.com/p/DAbCdEfGh12/?igsh=MzRlODBiNWFlZA==");
        assertEquals("https://www.instagram.com/p/…", r);
    }

    @Test public void profileUrlLosesUsername() {
        assertEquals("https://www.instagram.com/…", LogRedact.url("https://www.instagram.com/some.user/"));
        assertEquals("https://www.instagram.com/…", LogRedact.url("https://www.instagram.com/some.user"));
    }

    @Test public void userinfoAndFragmentDropped() {
        assertEquals("https://host.example/…", LogRedact.text("https://user:pw@host.example/a?b#c"));
        assertEquals("https://host.example/…", LogRedact.text("https://host.example?token=abc"));
        assertEquals("https://host.example", LogRedact.text("https://host.example"));
        assertEquals("https://host.example/", LogRedact.text("https://host.example/"));
    }

    @Test public void customSchemesRedactedButLocalSchemesKept() {
        assertEquals("instagram://media/…",
                LogRedact.text("instagram://media?id=123_456"));
        String local = "content://ps.reso.instaeclipse.logmirror/log file:///data/x.log";
        assertSame(local, LogRedact.text(local));
    }

    @Test public void multipleUrlsAndStackTraceText() {
        String trace = "java.io.FileNotFoundException: " + CDN + "\n\tat a.b(C.java:1)\nprobe=" + CDN;
        String r = LogRedact.text(trace);
        assertFalse(r.contains("SECRETSIG"));
        assertTrue(r.contains("\n\tat a.b(C.java:1)\n"));
        assertEquals(2, r.split("cdninstagram.com/v/…", -1).length - 1);
    }

    @Test public void idempotent() {
        String once = LogRedact.text("x " + CDN + " https://www.instagram.com/p/abc/ y");
        assertEquals(once, LogRedact.text(once));
        assertEquals(once, LogRedact.text(LogRedact.text(once)));
    }

    @Test public void noUrlFastPathReturnsSameInstance() {
        String s = "plain line without links";
        assertSame(s, LogRedact.text(s));
        assertEquals(null, LogRedact.text(null));
    }

    @Test public void foreignTextLosesSignInData() {
        String in = "Cookie: sessionid=123%3Aabc; ds_user_id=42\nAuthorization: Bearer IGT:2:eyJkc191\n"
                + "{\"password\":\"hunter2\",\"enc_password\": \"#PWD:4:1:x\"} mail me.too@example.co.uk";
        String out = LogRedact.foreign(in);
        for (String secret : new String[] { "123%3Aabc", "eyJkc191", "hunter2", "#PWD", "me.too", "=42" })
            assertFalse(secret + " in " + out, out.contains(secret));
        assertEquals(out, LogRedact.foreign(out));
        assertEquals(null, LogRedact.foreign(null));
    }

    @Test public void foreignTextKeepsWhatHelps() {
        String trace = "Abort message: JNI DETECTED ERROR\n\"main\" prio=5 tid=1 Native\n  at X.0a1.run(SourceFile:12)\n"
                + "#00 pc 0000000000089abc  /apex/com.android.runtime/lib64/bionic/libc.so (abort+164)";
        assertEquals(trace, LogRedact.foreign(trace));
    }

    @Test public void idIsShortStableAndHidesValue() {
        String a = LogRedact.id("some.user");
        assertTrue(a.matches("#[0-9a-f]{8}"));
        assertEquals(a, LogRedact.id("some.user"));
        assertNotEquals(a, LogRedact.id("other.user"));
        assertEquals("null", LogRedact.id(null));
        assertEquals("\"\"", LogRedact.id(""));
        assertFalse(LogRedact.id(3141592653589793238L).contains("3141592653"));
    }

    @Test public void lineHidesIdsNamesAndQuotedJson() {
        String out = LogRedact.line("media 3141592653589793238_1234567890 by @some.user (@x_y) thread=340282366841710300949128146123456789");
        for (String s : new String[] { "3141592653589793238", "1234567890", "some.user", "x_y", "34028236" })
            assertFalse(s + " in " + out, out.contains(s));
        assertEquals(out, LogRedact.line(out));
        String json = LogRedact.line("failed: org.json.JSONException: Unterminated string at character 9 of {\"text\":\n\"meet at 5\n\tat org.json.JSONTokener.x(JSONTokener.java:4)");
        assertFalse(json, json.contains("meet"));
        assertTrue(json, json.endsWith("\n\tat org.json.JSONTokener.x(JSONTokener.java:4)"));
        String value = LogRedact.line("org.json.JSONException: Value hi there bob at text of type java.lang.String cannot be converted to JSONObject");
        assertFalse(value, value.contains("bob"));
        assertTrue(value, value.endsWith("of type java.lang.String cannot be converted to JSONObject"));
    }

    @Test public void lineKeepsWhatHelps() {
        for (String s : new String[] { "hooked X.0AB@1f3c2d in 12 ms", "gate config 36310271995674648 absent", "saved at 1797500000000, 123456789 bytes",
                "instance com.instagram.feed.Media@abc1234", "UserSession.get() -> null", "at X.1(SourceFile:12)" })
            assertEquals(s, LogRedact.line(s));
        assertEquals(null, LogRedact.line(null));
    }

    @Test public void veryLongLinesStayFast() {
        char[] c = new char[200_000];
        java.util.Arrays.fill(c, 'a');
        long t = System.nanoTime();
        LogRedact.line(new String(c) + " @");
        assertTrue(System.nanoTime() - t < 5_000_000_000L);
    }

    @Test public void urlHelperHandlesNullAndNonUrl() {
        assertEquals("null", LogRedact.url(null));
        assertTrue(LogRedact.url("not-a-url-but-maybe-a-code").matches("#[0-9a-f]{8}"));
    }
}
