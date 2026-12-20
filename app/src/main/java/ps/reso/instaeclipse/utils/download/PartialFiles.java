/* SPDX-License-Identifier: GPL-3.0-only */
package ps.reso.instaeclipse.utils.download;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;

/**
 * The part of a file a failed fetch got, kept in the cache so a Retry carries on from there
 * instead of starting over. Pure Java.
 *
 * <p>Each part lives in {@code ie_parts} next to the fetch's own file, named after a hash of the
 * address (never the address itself) and the file's full length: {@code <sha256>_<length>.part}.
 * A part is only good for as long as its signed address can be: it is dropped after six hours,
 * and only the newest few are kept.
 */
final class PartialFiles {
    private PartialFiles() { }

    static final String DIR = "ie_parts";
    static final long KEEP_MS = 6L * 60 * 60 * 1000;
    static final int KEEP = 4;

    /** A part that was taken up: how much of the file it holds, and the file's full length. */
    static final class Claimed {
        final long have, total;

        Claimed(long have, long total) {
            this.have = have;
            this.total = total;
        }
    }

    /**
     * Move the part kept for [url] into [into], if there is a usable one, and say how much it
     * holds. [into] must be empty. Anything stale or broken is deleted on the way.
     */
    static Claimed claim(String url, File into) {
        File dir = dir(into);
        if (dir == null) return null;
        try {
            prune(dir, System.currentTimeMillis());
            String prefix = key(url) + "_";
            File[] parts = dir.listFiles((d, name) -> name.startsWith(prefix) && name.endsWith(".part"));
            if (parts == null) return null;
            for (File part : parts) {
                long total = totalOf(part.getName(), prefix);
                long have = part.length();
                if (total <= 0 || have <= 0 || have >= total || (into.exists() && !into.delete())
                        || !part.renameTo(into)) {
                    Downloader.delete(part);
                    continue;
                }
                return new Claimed(have, total);
            }
        } catch (RuntimeException ignored) {
            // A part is a shortcut, never a requirement.
        }
        return null;
    }

    /** Keep what [from] holds of [url]'s [total] bytes for a later try. [from] is gone afterwards. */
    static void keep(String url, File from, long total) {
        File dir = dir(from);
        try {
            long have = from.length();
            if (dir == null || total <= 0 || have <= 0 || have >= total || (!dir.isDirectory() && !dir.mkdirs())) {
                Downloader.delete(from);
                return;
            }
            forget(url, dir);
            File part = new File(dir, key(url) + "_" + total + ".part");
            if (!from.renameTo(part)) Downloader.delete(from);
            else //noinspection ResultOfMethodCallIgnored
                part.setLastModified(System.currentTimeMillis());
            prune(dir, System.currentTimeMillis());
        } catch (RuntimeException e) {
            Downloader.delete(from);
        }
    }

    /** Drop any part kept for [url] next to [near]. */
    static void forget(String url, File near) {
        File dir = near != null && near.getName().equals(DIR) ? near : dir(near);
        if (dir == null) return;
        try {
            String prefix = key(url) + "_";
            File[] parts = dir.listFiles((d, name) -> name.startsWith(prefix));
            if (parts != null) for (File part : parts) Downloader.delete(part);
        } catch (RuntimeException ignored) {
            // Nothing useful to do.
        }
    }

    /** Remove parts past their time, then all but the newest [KEEP]. */
    static void prune(File dir, long now) {
        File[] parts = dir.listFiles((d, name) -> name.endsWith(".part"));
        if (parts == null) return;
        Arrays.sort(parts, Comparator.comparingLong(File::lastModified).reversed());
        int kept = 0;
        for (File part : parts) {
            long age = now - part.lastModified();
            if (age > KEEP_MS || age < -KEEP_MS || ++kept > KEEP) Downloader.delete(part);
        }
    }

    static File dir(File near) {
        File parent = near == null ? null : near.getParentFile();
        return parent == null ? null : new File(parent, DIR);
    }

    /** The full length a part's name gives, or -1. */
    static long totalOf(String name, String prefix) {
        try {
            return Long.parseLong(name.substring(prefix.length(), name.length() - ".part".length()));
        } catch (RuntimeException e) {
            return -1;
        }
    }

    /** A name for [url] that says nothing about it. */
    static String key(String url) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(url.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(64);
            for (byte b : hash) hex.append(Character.forDigit((b >> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
            return hex.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
