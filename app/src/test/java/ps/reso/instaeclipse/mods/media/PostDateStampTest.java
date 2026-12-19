package ps.reso.instaeclipse.mods.media;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.RandomAccessFile;
import java.nio.file.Files;

public class PostDateStampTest {

    private static byte[] mp4(int mvhdVersion) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        DataOutputStream d = new DataOutputStream(out);
        d.writeInt(16); d.writeBytes("ftyp"); d.writeBytes("isom"); d.writeInt(0);
        int mvhdBody = mvhdVersion == 1 ? 4 + 8 + 8 + 4 + 8 : 4 + 4 + 4 + 4 + 4;
        d.writeInt(8 + 8 + mvhdBody); d.writeBytes("moov");
        d.writeInt(8 + mvhdBody); d.writeBytes("mvhd");
        d.writeInt(mvhdVersion << 24);
        if (mvhdVersion == 1) { d.writeLong(0); d.writeLong(0); d.writeInt(1000); d.writeLong(5000); }
        else { d.writeInt(0); d.writeInt(0); d.writeInt(1000); d.writeInt(5000); }
        return out.toByteArray();
    }

    @Test public void writesTheMovieHeaderTimes() throws Exception {
        long posted = 1_794_360_453_647L;
        long expected = posted / 1000 + PostDateStamp.MP4_EPOCH_OFFSET;
        for (int v : new int[]{0, 1}) {
            File f = File.createTempFile("pds", ".mp4");
            try {
                Files.write(f.toPath(), mp4(v));
                long size = f.length();
                assertTrue(PostDateStamp.stampMp4(f, posted));
                assertEquals(size, f.length());
                try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
                    r.seek(16 + 8 + 8 + 4);
                    long created = v == 1 ? r.readLong() : r.readInt() & 0xFFFFFFFFL;
                    long modified = v == 1 ? r.readLong() : r.readInt() & 0xFFFFFFFFL;
                    assertEquals(expected, created);
                    assertEquals(expected, modified);
                }
            } finally {
                f.delete();
            }
        }
    }

    @Test public void leavesOtherFilesAlone() throws Exception {
        File f = File.createTempFile("pds", ".mp4");
        try {
            Files.write(f.toPath(), new byte[]{1, 2, 3, 4, 5, 6, 7, 8, 9});
            assertFalse(PostDateStamp.stampMp4(f, 1_794_360_453_647L));
            assertFalse(PostDateStamp.stamp(f, "application/zip", 1_794_360_453_647L));
        } finally {
            f.delete();
        }
    }
}
