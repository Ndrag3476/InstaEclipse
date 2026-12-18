package ps.reso.instaeclipse.utils.update;

import static org.junit.Assert.*;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** A11 §9: local mock server for the update client (real GitHub releases: HANDED OFF). */
public class UpdateHttpMockServerTest {
    private ServerSocket server;
    private String base;
    private final AtomicReference<String> seenEtag = new AtomicReference<>();
    private java.util.function.Predicate<String> saved;

    private void handle(Socket c) throws IOException {
        BufferedReader in = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8));
        String first = in.readLine();
        if (first == null) return;
        String path = first.split(" ")[1];
        String etag = null, line;
        while ((line = in.readLine()) != null && !line.isEmpty()) {
            if (line.toLowerCase().startsWith("if-none-match:")) etag = line.substring(14).trim();
        }
        OutputStream o = c.getOutputStream();
        StringBuilder h = new StringBuilder();
        byte[] body = new byte[0];
        switch (path) {
            case "/releases":
                seenEtag.set(etag);
                if ("\"v1\"".equals(etag)) h.append("HTTP/1.1 304 Not Modified\r\n");
                else { body = "[]".getBytes(StandardCharsets.UTF_8); h.append("HTTP/1.1 200 OK\r\nETag: \"v1\"\r\n"); }
                break;
            case "/hop": h.append("HTTP/1.1 302 Found\r\nLocation: /releases\r\n"); break;
            case "/escape": h.append("HTTP/1.1 302 Found\r\nLocation: https://evil.example/x.apk\r\n"); break;
            case "/to-github": h.append("HTTP/1.1 302 Found\r\nLocation: https://github.com/example/app/x.apk\r\n"); break;
            case "/to-host": h.append("HTTP/1.1 302 Found\r\nLocation: https://example.com/instaeclipse/x.apk\r\n"); break;
            case "/out-of-folder": h.append("HTTP/1.1 302 Found\r\nLocation: https://example.com/other/x.apk\r\n"); break;
            case "/lookalike": h.append("HTTP/1.1 302 Found\r\nLocation: https://example.com.evil.com/instaeclipse/x.apk\r\n"); break;
            case "/to-http": h.append("HTTP/1.1 302 Found\r\nLocation: http://example.com/instaeclipse/x.apk\r\n"); break;
            case "/loop": h.append("HTTP/1.1 302 Found\r\nLocation: /loop\r\n"); break;
            case "/big": body = new byte[64 * 1024]; h.append("HTTP/1.1 200 OK\r\n"); break;
            case "/limited": h.append("HTTP/1.1 403 Forbidden\r\nX-RateLimit-Remaining: 0\r\nX-RateLimit-Reset: 1999999999\r\n"); break;
            // Secondary rate limit: remaining is not 0, the error body names the limit.
            case "/limited-body": body = "{\"message\":\"You have exceeded a secondary rate limit\"}".getBytes(StandardCharsets.UTF_8); h.append("HTTP/1.1 403 Forbidden\r\nX-RateLimit-Remaining: 59\r\nX-RateLimit-Reset: 1999999999\r\n"); break;
            case "/forbidden": body = "Forbidden".getBytes(StandardCharsets.UTF_8); h.append("HTTP/1.1 403 Forbidden\r\n"); break;
            default: h.append("HTTP/1.1 404 Not Found\r\n");
        }
        h.append("Content-Length: ").append(body.length).append("\r\nConnection: close\r\n\r\n");
        try { o.write(h.toString().getBytes(StandardCharsets.US_ASCII)); o.write(body); o.flush(); } catch (IOException ignored) { }
    }

    @Before public void start() throws IOException {
        server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        Thread t = new Thread(() -> {
            while (!server.isClosed()) {
                try (Socket c = server.accept()) { handle(c); } catch (IOException ignored) { }
            }
        }, "mock-github");
        t.setDaemon(true);
        t.start();
        base = "http://127.0.0.1:" + server.getLocalPort();
        saved = UpdateHttp.policy;
        UpdateHttp.policy = u -> u != null && (u.startsWith(base) || UrlPolicy.isAllowed(u));
    }

    @After public void stop() throws IOException {
        UpdateSource.setForTest(null);
        ps.reso.instaeclipse.utils.core.RepoForTests.reset();
        UpdateHttp.policy = saved; server.close(); }

    @Test public void okAndEtag() throws IOException {
        UpdateHttp.Response r = UpdateHttp.get(base + "/releases", null, null, 1024);
        assertEquals(200, r.code);
        assertEquals("[]", r.body);
        assertEquals("\"v1\"", r.etag);
        UpdateHttp.Response r2 = UpdateHttp.get(base + "/releases", null, r.etag, 1024);
        assertEquals(304, r2.code);
        assertEquals("\"v1\"", seenEtag.get());
    }

    @Test public void sameOriginRedirectFollowed() throws IOException {
        assertEquals(200, UpdateHttp.get(base + "/hop", null, null, 1024).code);
    }

    @Test(expected = UpdateHttp.BlockedRedirect.class)
    public void redirectToForeignHostRefused() throws IOException {
        UpdateHttp.get(base + "/escape", null, null, 1024);
    }

    /** Every hop is checked, not only the first address. */
    @Test public void aRedirectCannotLeaveTheHostedFolder() throws IOException {
        UpdateSource.setForTest("https://example.com/instaeclipse");
        for (String hop : new String[]{"/escape", "/to-github", "/out-of-folder", "/lookalike", "/to-http"}) refused(hop);
        assertEquals(200, UpdateHttp.get(base + "/hop", null, null, 1024).code);
    }

    @Test public void aGithubRedirectCannotReachTheHostedFolder() throws IOException {
        UpdateSource.setForTest("");
        ps.reso.instaeclipse.utils.core.RepoForTests.set("example/app");
        refused("/to-host");
    }

    private void refused(String path) throws IOException {
        try { UpdateHttp.get(base + path, null, null, 1024); fail(path + " was followed"); }
        catch (UpdateHttp.BlockedRedirect expected) { }
    }

    @Test public void redirectLoopStops() {
        try { UpdateHttp.get(base + "/loop", null, null, 1024); fail(); }
        catch (IOException e) { assertTrue(e.getMessage().contains("too many redirects")); }
    }

    @Test public void responseSizeCapped() {
        try { UpdateHttp.get(base + "/big", null, null, 1024); fail(); }
        catch (IOException e) { assertTrue(e.getMessage().contains("too large")); }
    }

    @Test public void rateLimitDetected() throws IOException {
        UpdateHttp.Response r = UpdateHttp.get(base + "/limited", null, null, 1024);
        assertTrue(r.rateLimited);
        assertEquals(1999999999L, r.rateLimitResetSec);
    }

    @Test public void rateLimitDetectedFromErrorBody() throws IOException {
        UpdateHttp.Response r = UpdateHttp.get(base + "/limited-body", null, null, 1024);
        assertEquals(403, r.code);
        assertTrue(r.rateLimited);
        assertEquals(1999999999L, r.rateLimitResetSec);
    }

    @Test public void plainForbiddenIsNotRateLimited() throws IOException {
        UpdateHttp.Response r = UpdateHttp.get(base + "/forbidden", null, null, 1024);
        assertEquals(403, r.code);
        assertFalse(r.rateLimited);
    }

    @Test(expected = UpdateHttp.BlockedRedirect.class)
    public void productionPolicyRefusesPlainHttp() throws IOException {
        UpdateHttp.policy = saved;
        UpdateHttp.get(base + "/releases", null, null, 1024);
    }
}
