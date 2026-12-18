package ps.reso.instaeclipse.utils.crash;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public class TombstoneTextTest {
    private static void varint(ByteArrayOutputStream o, int n) {
        for (; n > 127; n >>>= 7) o.write(n & 127 | 128);
        o.write(n);
    }
    private static byte[] field(int number, byte[] value) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        varint(o, number << 3 | 2);
        varint(o, value.length);
        o.write(value, 0, value.length);
        return o.toByteArray();
    }
    private static byte[] field(int number, String s) { return field(number, s.getBytes(StandardCharsets.UTF_8)); }
    private static byte[] number(int field, int value) { return new byte[] { (byte) (field << 3), (byte) value }; }
    private static byte[] all(byte[]... parts) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] p : parts) o.write(p, 0, p.length);
        return o.toByteArray();
    }
    private static byte[] thread(int id, String name) {
        byte[] frame = all(number(1, 64), field(4, "abort"), field(6, "libc.so"));
        return field(16, all(number(1, id), field(2, all(number(1, id), field(2, name), field(4, frame)))));
    }

    private final byte[] whole = all(number(6, 7), field(14, "bad things"), thread(7, "main"), thread(8, "x".repeat(300)));

    @Test public void showsTheCrashingThread() {
        String s = TombstoneText.decode(whole);
        assertTrue(s, s.contains("Abort message: bad things") && s.contains("Crashing thread: 7 \"main\"") && s.contains("libc.so (abort+0)"));
        assertFalse(s, s.contains("unreadable"));
    }

    @Test public void aCutOffFileStillShowsWhatCameBefore() {
        String s = TombstoneText.decode(Arrays.copyOf(whole, whole.length - 10));
        assertTrue(s, s.contains("Crashing thread: 7 \"main\"") && s.contains("the rest is unreadable"));
    }
}
