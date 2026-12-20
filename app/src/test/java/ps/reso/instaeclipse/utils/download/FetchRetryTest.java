package ps.reso.instaeclipse.utils.download;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.EOFException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.security.cert.CertificateException;

import javax.net.ssl.SSLHandshakeException;

/** Which failures are tried again, how long apart, and how a resumed answer is read. */
public class FetchRetryTest {
    @Test public void connectionFailuresAreTriedAgain() {
        assertEquals(FetchRetry.Problem.TIMEOUT, FetchRetry.of(new SocketTimeoutException("read timed out")));
        assertEquals(FetchRetry.Problem.OFFLINE, FetchRetry.of(new UnknownHostException("scontent")));
        assertEquals(FetchRetry.Problem.OFFLINE, FetchRetry.of(new ConnectException("refused")));
        assertEquals(FetchRetry.Problem.CONNECTION_LOST, FetchRetry.of(new SocketException("Connection reset")));
        assertEquals(FetchRetry.Problem.CONNECTION_LOST, FetchRetry.of(new EOFException()));
    }

    @Test public void aBadCertificateIsNotTriedAgain() {
        SSLHandshakeException handshake = new SSLHandshakeException("bad cert");
        handshake.initCause(new CertificateException("untrusted"));
        assertNull(FetchRetry.of(handshake));
        assertNull(FetchRetry.of(new IllegalStateException()));
        assertNull(FetchRetry.of(null));
    }

    @Test public void onlyBusyAnswersAreTriedAgain() {
        for (int code : new int[]{500, 502, 503, 504, 408, 429})
            assertEquals(String.valueOf(code), FetchRetry.Problem.SERVER, FetchRetry.ofStatus(code));
        for (int code : new int[]{200, 206, 301, 400, 401, 403, 404, 410, 416})
            assertNull(String.valueOf(code), FetchRetry.ofStatus(code));
    }

    @Test public void eachWaitIsThreeTimesTheLast() {
        long saved = FetchRetry.firstDelayMs;
        try {
            FetchRetry.firstDelayMs = 1_000;
            assertEquals(1_000, FetchRetry.delayBefore(2));
            assertEquals(3_000, FetchRetry.delayBefore(3));
            assertTrue("three tries in all", FetchRetry.ATTEMPTS == 3);
        } finally {
            FetchRetry.firstDelayMs = saved;
        }
    }

    @Test public void contentRangeIsRead() {
        assertArrayEquals(new long[]{1000, 4999, 5000}, FetchRetry.contentRange("bytes 1000-4999/5000"));
        assertArrayEquals(new long[]{0, 9, -1}, FetchRetry.contentRange("Bytes 0-9/*"));
        assertNull(FetchRetry.contentRange(null));
        assertNull(FetchRetry.contentRange("bytes */5000"));
        assertNull(FetchRetry.contentRange("bytes 10-5/5000"));
        assertNull(FetchRetry.contentRange("bytes 0-5000/5000"));
        assertNull(FetchRetry.contentRange("items 0-9/10"));
    }

    @Test public void onlyAStrongETagGoesInIfRange() {
        assertTrue(FetchRetry.strongValidator("\"abc\""));
        assertFalse(FetchRetry.strongValidator("W/\"abc\""));
        assertFalse(FetchRetry.strongValidator("abc"));
        assertFalse(FetchRetry.strongValidator(null));
    }
}
