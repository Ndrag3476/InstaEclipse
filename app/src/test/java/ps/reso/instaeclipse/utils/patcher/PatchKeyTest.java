package ps.reso.instaeclipse.utils.patcher;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.file.Files;

public class PatchKeyTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test public void madeOnceAndKept() throws Exception {
        File dir = new File(tmp.getRoot(), "signing");
        assertFalse(PatchKey.exists(dir));
        assertNull(PatchKey.load(dir));
        PatchKey first = PatchKey.loadOrCreate(dir);
        assertEquals(first.sha256(), PatchKey.loadOrCreate(dir).sha256());
        assertEquals(64, first.sha256().length());
        assertNotEquals(first.sha256(), PatchKey.create().sha256());
    }

    @Test public void backupComesBackOnlyWithItsPassword() throws Exception {
        PatchKey key = PatchKey.create();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        key.write(out, "correct horse".toCharArray());
        PatchKey back = PatchKey.read(new ByteArrayInputStream(out.toByteArray()), "correct horse".toCharArray());
        assertEquals(key.sha256(), back.sha256());
        assertArrayEquals(key.key.getEncoded(), back.key.getEncoded());
        assertThrows(IOException.class, () -> PatchKey.read(
                new ByteArrayInputStream(out.toByteArray()), "wrong horse".toCharArray()));
        assertThrows(IOException.class, () -> PatchKey.read(
                new ByteArrayInputStream("not a key".getBytes()), "correct horse".toCharArray()));
    }

    @Test public void restoringReplacesTheKey() throws Exception {
        File dir = tmp.newFolder();
        PatchKey.loadOrCreate(dir);
        PatchKey other = PatchKey.create();
        other.save(dir);
        assertEquals(other.sha256(), PatchKey.load(dir).sha256());
    }

    @Test public void aDamagedKeyIsNeverReplaced() throws Exception {
        File dir = tmp.newFolder();
        PatchKey.loadOrCreate(dir);
        File file = new File(dir, "patch-key.p12");
        Files.write(file.toPath(), new byte[]{1, 2, 3});
        assertThrows(IOException.class, () -> PatchKey.loadOrCreate(dir));
        assertEquals(3, file.length());
    }

    /** The key 0.8.3 signed with is the one this app ships, so its installs can be moved over. */
    @Test public void sharedKeyIsTheOneFrom083() throws Exception {
        assertEquals(PatchKey.SHARED_SHA256, shared().sha256());
    }

    static PatchKey shared() throws IOException {
        try (FileInputStream in = new FileInputStream("src/main/assets/lspatch/keystore.p12")) {
            return PatchKey.read(in, "123456".toCharArray());
        }
    }
}
