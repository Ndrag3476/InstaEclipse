package ps.reso.instaeclipse.utils.patcher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.android.apksig.ApkVerifier;
import com.android.apksig.SigningCertificateLineage;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import org.lsposed.lspatch.share.Constants;
import org.lsposed.patch.ApkPatcher;
import org.lsposed.patch.KeystoreSpec;
import org.lsposed.patch.PatchSpec;
import org.lsposed.patch.util.Logger;

public class ApkResignerTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test public void signsAnApkWithoutASignature() throws Exception {
        PatchKey key = PatchKey.create();
        File apk = plainApk();
        ApkResigner.resign(apk, key, null);
        assertSigner(apk, key);
        assertNull(verify(apk).getSigningCertificateLineage());
        try (ZipFile zip = new ZipFile(apk)) { assertEquals(2, zip.size()); }
    }

    @Test public void replacesASignatureWithoutGrowing() throws Exception {
        File apk = plainApk();
        ApkResigner.resign(apk, PatchKey.create(), null);
        long size = apk.length();
        PatchKey second = PatchKey.create();
        ApkResigner.resign(apk, second, null);
        assertSigner(apk, second);
        assertTrue(Math.abs(apk.length() - size) <= 4096);
    }

    @Test public void theOldKeyHandsOverButCannotUpdate() throws Exception {
        PatchKey shared = PatchKeyTest.shared(), key = PatchKey.create();
        File apk = plainApk();
        ApkResigner.resign(apk, key, shared);
        ApkVerifier.Result r = verify(apk);
        SigningCertificateLineage lineage = r.getSigningCertificateLineage();
        assertNotNull(lineage);
        assertTrue(lineage.isCertificateInLineage(shared.certificate));
        SigningCertificateLineage.SignerCapabilities old = lineage.getSignerCapabilities(shared.certificate);
        assertTrue(old.hasInstalledData());
        assertFalse(old.hasRollback());
        assertTrue(old.hasPermission());
        assertFalse(old.hasSharedUid());
        assertFalse(old.hasAuth());
        assertEquals(key.certificate, r.getV3SchemeSigners().get(0).getCertificate());
    }

    /** The real patch library's output, whose zip table points into the original apk it carries. */
    @Test public void worksOnAPatchedApk() throws Exception {
        File input = plainApk();
        ApkResigner.resign(input, PatchKey.create(), null);
        File keystore = new File("src/main/assets/lspatch/"
                + ("pkcs12".equalsIgnoreCase(java.security.KeyStore.getDefaultType()) ? "keystore.p12" : "keystore.bks"));
        PatchSpec spec = PatchSpec.builder().outputDir(tmp.newFolder()).useManager(false)
                .modules(Collections.singletonList(input))
                .keystore(KeystoreSpec.of(keystore, "123456", "key0", "123456"))
                .sigBypassLevel(Constants.SIGBYPASS_LV_DISABLE).forceOverwrite(true).apk(input).build();
        File patched = new ApkPatcher(new Logger() {
            @Override public void d(String m) { }
            @Override public void i(String m) { }
            @Override public void e(String m) { throw new AssertionError(m); }
        }, spec).patch().get(0);
        assertEquals(PatchKeyTest.shared().certificate, verify(patched).getSignerCertificates().get(0));
        byte[] origin = entry(patched, Constants.ORIGINAL_APK_ASSET_PATH);

        PatchKey key = PatchKey.create();
        ApkResigner.resign(patched, key, PatchKeyTest.shared());
        assertEquals(key.certificate, verify(patched).getV3SchemeSigners().get(0).getCertificate());
        assertTrue(Arrays.equals(origin, entry(patched, Constants.ORIGINAL_APK_ASSET_PATH)));
        assertTrue(Arrays.equals(Files.readAllBytes(input.toPath()), origin));
        assertEquals("payload", new String(entry(patched, "assets/a.txt")));
    }

    private static byte[] entry(File apk, String name) throws Exception {
        try (ZipFile zip = new ZipFile(apk)) {
            return zip.getInputStream(zip.getEntry(name)).readAllBytes();
        }
    }

    private static ApkVerifier.Result verify(File apk) throws Exception {
        ApkVerifier.Result r = new ApkVerifier.Builder(apk).setMinCheckedPlatformVersion(28).build().verify();
        assertTrue(r.getAllErrors().toString(), r.isVerified());
        return r;
    }

    private static void assertSigner(File apk, PatchKey key) throws Exception {
        assertEquals(Collections.singletonList(key.certificate), verify(apk).getSignerCertificates());
    }

    /** A real compiled manifest, stored, plus one file. */
    private File plainApk() throws Exception {
        byte[] manifest;
        File res = new File("build/intermediates").getAbsoluteFile();
        File packed = firstAp(res);
        try (ZipFile zip = new ZipFile(packed)) {
            manifest = zip.getInputStream(zip.getEntry("AndroidManifest.xml")).readAllBytes();
        }
        File apk = tmp.newFile();
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(apk))) {
            out.setMethod(ZipOutputStream.STORED);
            put(out, "AndroidManifest.xml", manifest);
            put(out, "assets/a.txt", "payload".getBytes());
        }
        return apk;
    }

    private static File firstAp(File dir) throws Exception {
        try (java.util.stream.Stream<java.nio.file.Path> all = Files.walk(dir.toPath())) {
            return all.filter(p -> p.toString().endsWith(".ap_")).findFirst()
                    .orElseThrow(() -> new AssertionError("no compiled manifest under " + dir)).toFile();
        }
    }

    private static void put(ZipOutputStream out, String name, byte[] data) throws Exception {
        ZipEntry e = new ZipEntry(name);
        CRC32 crc = new CRC32();
        crc.update(data);
        e.setSize(data.length);
        e.setCompressedSize(data.length);
        e.setCrc(crc.getValue());
        out.putNextEntry(e);
        out.write(data);
        out.closeEntry();
    }
}
