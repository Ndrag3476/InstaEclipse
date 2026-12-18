package ps.reso.instaeclipse.utils.patcher;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.util.Collections;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import ps.reso.instaeclipse.utils.patcher.InstalledInstagram.Fit;
import ps.reso.instaeclipse.utils.patcher.InstalledInstagram.Maker;

public class InstalledInstagramTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test public void knowsWhoSignedIt() {
        assertEquals(Maker.META, InstalledInstagram.maker(true, "aa", "bb"));
        assertEquals(Maker.THIS_PHONE, InstalledInstagram.maker(false, "bb", "bb"));
        assertEquals(Maker.SHARED_KEY, InstalledInstagram.maker(false, PatchKey.SHARED_SHA256, "bb"));
        assertEquals(Maker.SHARED_KEY, InstalledInstagram.maker(false, PatchKey.SHARED_SHA256, null));
        assertEquals(Maker.OTHER, InstalledInstagram.maker(false, "cc", "bb"));
        assertEquals(Maker.OTHER, InstalledInstagram.maker(false, null, null));
    }

    private static Fit fit(Maker maker, long have, long next) {
        return new InstalledInstagram("p", maker, "1", have, false).fit(next);
    }

    @Test public void onlyOurOwnCanBeUpdatedInPlace() {
        assertEquals(Fit.OK, fit(Maker.NONE, -1, 5));
        assertEquals(Fit.OK, fit(Maker.THIS_PHONE, 5, 5));
        assertEquals(Fit.OK, fit(Maker.SHARED_KEY, 4, 5));
        assertEquals(Fit.NEWER, fit(Maker.SHARED_KEY, 6, 5));
        assertEquals(Fit.OTHER_KEY, fit(Maker.META, 4, 5));
        assertEquals(Fit.OTHER_KEY, fit(Maker.OTHER, 6, 5));
    }

    @Test public void packsTheOriginalOutOfAPatchedApp() throws Exception {
        byte[] original = zip("AndroidManifest.xml", "m".getBytes());
        File patched = write("base.apk", zip(PatchInputInspector.MARKER_ORIGIN, original));
        byte[] part = zip("AndroidManifest.xml", "s".getBytes());
        File split = write("split_config.arm64_v8a.apk", zip(PatchInputInspector.MARKER_ORIGIN, part));
        File out = new File(tmp.getRoot(), "out.apks");
        InstalledInstagram.pack(patched, Collections.singletonList(split), out);

        PatchInputInspector.Inspection seen = PatchInputInspector.inspect(out, "out.apks");
        assertEquals(PatchInputInspector.InputKind.BUNDLE, seen.kind);
        assertEquals("base.apk", seen.baseEntry);
        assertEquals(2, seen.entryCount);
        try (ZipFile z = new ZipFile(out)) {
            assertArrayEquals(original, z.getInputStream(z.getEntry("base.apk")).readAllBytes());
            assertArrayEquals(part, z.getInputStream(z.getEntry("split_config.arm64_v8a.apk")).readAllBytes());
        }
    }

    @Test public void packsAnUntouchedAppAsItIs() throws Exception {
        byte[] original = zip("AndroidManifest.xml", "m".getBytes());
        File out = new File(tmp.getRoot(), "out.apks");
        InstalledInstagram.pack(write("base.apk", original), Collections.emptyList(), out);
        try (ZipFile z = new ZipFile(out)) {
            assertArrayEquals(original, z.getInputStream(z.getEntry("base.apk")).readAllBytes());
        }
    }

    private static byte[] zip(String name, byte[] data) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes)) {
            out.putNextEntry(new ZipEntry(name));
            out.write(data);
            out.closeEntry();
        }
        return bytes.toByteArray();
    }

    private File write(String name, byte[] data) throws Exception {
        File f = tmp.newFile(name);
        try (FileOutputStream out = new FileOutputStream(f)) { out.write(data); }
        return f;
    }
}
