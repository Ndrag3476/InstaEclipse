package ps.reso.instaeclipse.utils.update;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Minimal HTTPS client for the update manager (A11 §1): the update source's own
 * addresses only, redirects followed manually and re-checked against {@link UrlPolicy}, timeouts, response-size cap.
 * Blocking: call from a background thread only.
 */
final class UpdateHttp {
    static final int TIMEOUT_MS = 15_000;
    static final int MAX_REDIRECTS = 5;
    static final String UA = "InstaEclipse-UpdateManager";

    private UpdateHttp() {}

    /** Origin policy; replaced only by unit tests (local mock server). */
    static java.util.function.Predicate<String> policy = UrlPolicy::isAllowed;

    static final class Response {
        final int code; final String body; final String etag; final long rateLimitResetSec; final boolean rateLimited;
        Response(int code, String body, String etag, long reset, boolean limited) {
            this.code = code; this.body = body; this.etag = etag; this.rateLimitResetSec = reset; this.rateLimited = limited;
        }
    }

    static final class BlockedRedirect extends IOException {
        BlockedRedirect() { super("address outside the update source refused"); }
    }

    /** Opens {@code url}, following up to 5 redirects that stay inside the allowlist. */
    static HttpURLConnection open(String url, String accept, String etag) throws IOException {
        return open(url, accept, etag, policy);
    }

    /** Same, with another allowlist (the fonts folder, see {@link FontsHttp}). */
    static HttpURLConnection open(String url, String accept, String etag,
                                  java.util.function.Predicate<String> allow) throws IOException {
        String current = url;
        for (int i = 0; i <= MAX_REDIRECTS; i++) {
            if (!allow.test(current)) throw new BlockedRedirect();
            HttpURLConnection c = (HttpURLConnection) new URL(current).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(TIMEOUT_MS);
            c.setReadTimeout(TIMEOUT_MS);
            c.setRequestProperty("User-Agent", UA);
            if (accept != null) c.setRequestProperty("Accept", accept);
            if (etag != null && i == 0) c.setRequestProperty("If-None-Match", etag);
            int code = c.getResponseCode();
            if (code >= 300 && code < 400 && code != HttpURLConnection.HTTP_NOT_MODIFIED) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new IOException("redirect without Location");
                current = new URL(new URL(current), loc).toString();
                continue;
            }
            return c;
        }
        throw new IOException("too many redirects");
    }

    static Response get(String url, String accept, String etag, int maxBytes) throws IOException {
        HttpURLConnection c = open(url, accept, etag);
        try {
            int code = c.getResponseCode();
            String remaining = c.getHeaderField("X-RateLimit-Remaining");
            long reset = parseLong(c.getHeaderField("X-RateLimit-Reset"));
            boolean limited = isRateLimited(code, remaining, reset, errorBody(c, code));
            if (code != HttpURLConnection.HTTP_OK) return new Response(code, null, null, reset, limited);
            byte[] data = readCapped(c.getInputStream(), maxBytes);
            return new Response(code, new String(data, StandardCharsets.UTF_8), c.getHeaderField("ETag"), reset, false);
        } finally {
            c.disconnect();
        }
    }

    static byte[] readCapped(InputStream in, int maxBytes) throws IOException {
        try (InputStream is = in) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) != -1) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                bos.write(buf, 0, n);
                if (bos.size() > maxBytes) throw new IOException("response too large");
            }
            return bos.toByteArray();
        }
    }

    /**
     * Rate-limit signals, widest first: 429 always; 403 with {@code X-RateLimit-Remaining: 0};
     * a 403 carrying a reset header but no remaining header (primary-limit replies that omit it);
     * and a 403 whose error body names a rate limit (secondary limit, where remaining is not 0).
     * A plain 403 with none of these is not a rate limit.
     */
    static boolean isRateLimited(int code, String remaining, long resetSec, String errorBody) {
        if (code == 429) return true;
        if (code != 403) return false;
        if (remaining != null && "0".equals(remaining.trim())) return true;
        if (remaining == null && resetSec > 0) return true;
        return errorBody != null && errorBody.toLowerCase(Locale.ROOT).contains("rate limit");
    }

    /** Best-effort capped error body for 403/429 only (rate-limit detection); "" when unreadable. */
    private static String errorBody(HttpURLConnection c, int code) {
        if (code != 403 && code != 429) return "";
        try {
            InputStream in = c.getErrorStream();
            if (in == null) return "";
            return new String(readCapped(in, 4096), StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static long parseLong(String s) {
        try { return s == null ? 0 : Long.parseLong(s.trim()); } catch (NumberFormatException e) { return 0; }
    }
}
