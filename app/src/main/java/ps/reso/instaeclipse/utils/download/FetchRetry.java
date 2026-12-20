/* SPDX-License-Identifier: GPL-3.0-only */
package ps.reso.instaeclipse.utils.download;

import java.io.IOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.PortUnreachableException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.security.GeneralSecurityException;

/**
 * When a fetch is worth trying again, and how long to wait first. Pure Java, so the rules are
 * tested without a phone.
 *
 * <p>Only failures of the connection itself are tried again: a timeout, a lost or refused
 * connection, a lookup that failed (no network), and a server that said it's busy (5xx, 408,
 * 429). A refused signature, a page instead of media or a full cache never are. The tries are
 * seconds apart, well inside the hours a signed address lives.
 */
public final class FetchRetry {
    private FetchRetry() { }

    /** What went wrong with the network, in the terms the person saving is told. */
    public enum Problem {
        /** The server stopped answering for longer than the read or connect timeout. */
        TIMEOUT,
        /** No connection at all: the name didn't resolve or nothing could be reached. */
        OFFLINE,
        /** The connection broke while the file came in. */
        CONNECTION_LOST,
        /** The server answered that it couldn't serve the file right now (5xx, 408, 429). */
        SERVER
    }

    /** Tries in all, the first one included. */
    public static final int ATTEMPTS = 3;

    /** The wait before the second try; each later one waits three times longer. A test shortens it. */
    static volatile long firstDelayMs = 1_000;

    /** How long to wait before try [next] (2 or later). */
    static long delayBefore(int next) {
        long delay = firstDelayMs;
        for (int i = 2; i < next; i++) delay *= 3;
        return delay;
    }

    /** The network problem [error] is, or null when it isn't one that a new try can fix. */
    static Problem of(Throwable error) {
        if (error == null) return null;
        if (error instanceof SocketTimeoutException) return Problem.TIMEOUT;
        if (error instanceof UnknownHostException || error instanceof NoRouteToHostException
                || error instanceof ConnectException || error instanceof PortUnreachableException)
            return Problem.OFFLINE;
        // A certificate that doesn't check out is no network hiccup, and trying again won't change it.
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof GeneralSecurityException) return null;
            if (cause.getCause() == cause) break;
        }
        if (error instanceof IOException) return Problem.CONNECTION_LOST;
        return null;
    }

    /** The problem an HTTP status is, or null when the answer is final. */
    static Problem ofStatus(int code) {
        return code == 408 || code == 429 || (code >= 500 && code <= 599) ? Problem.SERVER : null;
    }

    /**
     * The first byte, last byte and full length a {@code Content-Range} header names, as in
     * {@code bytes 1000-4999/5000}, or null when it isn't one. An unknown length ({@code /*})
     * reads as -1.
     */
    static long[] contentRange(String header) {
        if (header == null) return null;
        String value = header.trim();
        if (!value.regionMatches(true, 0, "bytes ", 0, 6)) return null;
        value = value.substring(6).trim();
        int dash = value.indexOf('-'), slash = value.indexOf('/');
        if (dash <= 0 || slash < dash) return null;
        try {
            long first = Long.parseLong(value.substring(0, dash).trim());
            long last = Long.parseLong(value.substring(dash + 1, slash).trim());
            String size = value.substring(slash + 1).trim();
            long length = size.equals("*") ? -1 : Long.parseLong(size);
            if (first < 0 || last < first || (length >= 0 && last >= length)) return null;
            return new long[] { first, last, length };
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Whether an ETag can go in an {@code If-Range}: only a strong one can. */
    static boolean strongValidator(String etag) {
        return etag != null && etag.length() >= 2 && etag.length() <= 256 && etag.startsWith("\"")
                && etag.endsWith("\"") && etag.indexOf('\r') < 0 && etag.indexOf('\n') < 0;
    }
}
