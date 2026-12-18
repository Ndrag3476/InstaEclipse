package ps.reso.instaeclipse.ota;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashSet;
import java.util.function.BooleanSupplier;

/** Looks for a newer signed list and fetches the update it names. Blocking; never on the main thread. */
final class OtaCheck {
    static final long EVERY_MS = 6 * 60 * 60 * 1000L;
    /** Between two checks at the very least: after a failed one, or while an update keeps crashing. */
    static final long RETRY_MS = 10 * 60 * 1000L;

    /** Where files come from. Trust comes from the signature, never from the source. */
    interface Source { InputStream open(String name) throws IOException; }

    private final OtaStore store;
    private final Source source;
    private final String key;
    private final int loader;

    OtaCheck(OtaStore store, Source source, String key, int loader) {
        this.store = store;
        this.source = source;
        this.key = key;
        this.loader = loader;
    }

    /** @param urgent an update's last start didn't finish: ask now whether it was stopped or replaced */
    boolean due(long now, boolean urgent) {
        return !within(now, store.get("failed"), RETRY_MS)
                && !within(now, store.get("checked"), urgent ? RETRY_MS : EVERY_MS);
    }

    private static boolean within(long now, long since, long span) { return since > 0 && now >= since && now - since < span; }

    /**
     * @param own      build inside the installed app
     * @param running  build loaded now; its file stays
     * @param download false on a metered network: only the list, so a bad update can still be stopped.
     *                 Asked after the list is saved
     * @return what happened, for the log
     */
    String run(long now, long own, long running, long ig, BooleanSupplier download) throws Exception {
        String result;
        try {
            result = look(own, running, ig, download);
        } catch (Exception e) {
            store.put("failed", now);
            throw e;
        }
        // Only a check that worked counts. One cut short by a crash leaves no trace and is repeated.
        store.put("checked", now);
        return result;
    }

    private String look(long own, long running, long ig, BooleanSupplier download) throws Exception {
        byte[] file = SignedFile.read(source.open("updates.json"), OtaManifest.MAX_BYTES);
        OtaManifest m = OtaManifest.open(file, key);
        if (m.serial < store.get("serial")) throw new IOException("older list refused");
        // Saved before any download: stopping a bad update must not depend on fetching the next one.
        store.makeFolder();
        File tmp = new File(store.dir, "updates.tmp");
        Files.write(tmp.toPath(), file);
        Files.move(tmp.toPath(), store.manifestFile().toPath(), StandardCopyOption.REPLACE_EXISTING);
        store.put("serial", m.serial);
        OtaManifest.Update u = m.best(own, loader, ig, store.bad());
        String result = "nothing newer";
        if (u != null && !store.holds(u)) {
            if (!download.getAsBoolean()) {
                result = OtaManifest.name(u.build) + " waits for Wi-Fi";
            } else {
                fetch(u);
                result = OtaManifest.name(u.build) + " ready for the next start";
            }
        } else if (u != null) {
            result = OtaManifest.name(u.build) + " is here already";
        }
        HashSet<String> keep = new HashSet<>();
        if (running > 0) keep.add(OtaManifest.fileName(running));
        if (u != null) keep.add(u.fileName());
        store.keepOnly(keep);
        return result;
    }

    private void fetch(OtaManifest.Update u) throws Exception {
        File part = new File(store.dir, u.build + ".part");
        part.delete();
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        long total = 0;
        try (InputStream in = source.open(u.fileName()); FileOutputStream out = new FileOutputStream(part)) {
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) != -1; ) {
                total += n;
                if (total > u.size) break;
                md.update(buf, 0, n);
                out.write(buf, 0, n);
            }
            out.getFD().sync();
        } catch (IOException e) {
            part.delete();
            throw e;
        }
        if (total != u.size || !OtaStore.hex(md.digest()).equals(u.sha256)) {
            part.delete();
            throw new IOException(OtaManifest.name(u.build) + " doesn't match the signed list");
        }
        // Android refuses to load code from a file the app could still write to.
        if (!part.setReadOnly()) throw new IOException("can't lock the update file");
        Files.move(part.toPath(), store.apk(u).toPath(), StandardCopyOption.REPLACE_EXISTING);
    }
}
