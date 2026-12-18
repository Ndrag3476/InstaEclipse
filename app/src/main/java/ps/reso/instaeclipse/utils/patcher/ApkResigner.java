package ps.reso.instaeclipse.utils.patcher;

import com.android.apksig.ApkSignerEngine;
import com.android.apksig.DefaultApkSignerEngine;
import com.android.apksig.SigningCertificateLineage;
import com.android.apksig.SigningCertificateLineage.SignerCapabilities;
import com.android.apksig.apk.ApkSigningBlockNotFoundException;
import com.android.apksig.apk.ApkUtils;
import com.android.apksig.util.DataSource;
import com.android.apksig.util.DataSources;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * Swaps the signature of a finished apk in place. Only the signing block, which sits between the
 * files and the zip's table of contents, is replaced. The files themselves are not moved: a patched
 * apk lists files that live inside the original apk it carries, and an ordinary signer would copy
 * them out or refuse.
 *
 * <p>With {@code old}, the new signature also carries Android's proof that the old key handed over
 * to the new one. Android 9 and later then install it over an app signed with the old key and keep
 * its data. The old key is public, so it can't sign an update or share data any more. It keeps
 * Instagram's own permissions until the next patch, which Android needs for the hand-over.
 */
final class ApkResigner {
    private static final int MIN_SDK = 28;

    private ApkResigner() { }

    static void resign(File apk, PatchKey key, PatchKey old) throws IOException {
        try (RandomAccessFile file = new RandomAccessFile(apk, "rw")) {
            DataSource all = DataSources.asDataSource(file);
            ApkUtils.ZipSections zip = ApkUtils.findZipSections(all);
            long filesEnd = zip.getZipCentralDirectoryOffset();
            try {
                filesEnd = ApkUtils.findApkSigningBlock(all, zip).getStartOffset();
            } catch (ApkSigningBlockNotFoundException unsigned) {
                // Nothing to remove.
            }
            // Both are read before anything is written over them.
            ByteBuffer directory = copy(all, zip.getZipCentralDirectoryOffset(), zip.getZipCentralDirectorySizeBytes());
            ByteBuffer end = ByteBuffer.allocate(zip.getZipEndOfCentralDirectory().remaining())
                    .order(ByteOrder.LITTLE_ENDIAN);
            end.put(zip.getZipEndOfCentralDirectory().duplicate()).flip();
            // Android checks the end record as if the directory started where the block does.
            ApkUtils.setZipEocdCentralDirectoryOffset(end, filesEnd);

            try (ApkSignerEngine engine = engine(key, old)) {
                ApkSignerEngine.OutputApkSigningBlockRequest2 request = engine.outputZipSections2(
                        all.slice(0, filesEnd), DataSources.asDataSource(directory.duplicate()),
                        DataSources.asDataSource(end.duplicate()));
                if (request == null) throw new IOException("no signature was made");
                byte[] block = request.getApkSigningBlock();
                int padding = request.getPaddingSizeBeforeApkSigningBlock();
                long directoryStart = filesEnd + padding + block.length;
                ApkUtils.setZipEocdCentralDirectoryOffset(end, directoryStart);
                file.seek(filesEnd);
                file.write(new byte[padding]);
                file.write(block);
                file.write(directory.array(), directory.arrayOffset(), directory.remaining());
                file.write(end.array(), end.arrayOffset(), end.remaining());
                file.setLength(file.getFilePointer());
                request.done();
                engine.outputDone();
            }
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("could not sign " + apk.getName(), e);
        }
    }

    private static ApkSignerEngine engine(PatchKey key, PatchKey old) throws Exception {
        List<DefaultApkSignerEngine.SignerConfig> signers = new ArrayList<>();
        if (old != null) signers.add(signer("OLD", old));
        signers.add(signer("KEY", key));
        DefaultApkSignerEngine.Builder builder = new DefaultApkSignerEngine.Builder(signers, MIN_SDK)
                .setV1SigningEnabled(false).setV2SigningEnabled(true).setV3SigningEnabled(true);
        if (old != null) {
            // Without the permission right Android refuses the update: Instagram declares permissions,
            // and they still belong to the old key at that moment (INSTALL_FAILED_DUPLICATE_PERMISSION).
            SignerCapabilities handOver = new SignerCapabilities.Builder().setInstalledData(true)
                    .setSharedUid(false).setPermission(true).setRollback(false).setAuth(false).build();
            SignerCapabilities full = new SignerCapabilities.Builder().setInstalledData(true)
                    .setSharedUid(true).setPermission(true).setRollback(false).setAuth(true).build();
            builder.setSigningCertificateLineage(new SigningCertificateLineage.Builder(
                    new SigningCertificateLineage.SignerConfig.Builder(old.key, old.certificate).build(),
                    new SigningCertificateLineage.SignerConfig.Builder(key.key, key.certificate).build())
                    .setMinSdkVersion(MIN_SDK)
                    .setOriginalCapabilities(handOver).setNewCapabilities(full).build())
                    .setMinSdkVersionForRotation(MIN_SDK);
        }
        return builder.build();
    }

    private static DefaultApkSignerEngine.SignerConfig signer(String name, PatchKey key) {
        return new DefaultApkSignerEngine.SignerConfig.Builder(name, key.key, key.chain()).build();
    }

    private static ByteBuffer copy(DataSource from, long offset, long size) throws IOException {
        ByteBuffer out = ByteBuffer.allocate(Math.toIntExact(size));
        from.copyTo(offset, out.capacity(), out);
        out.flip();
        return out;
    }
}
