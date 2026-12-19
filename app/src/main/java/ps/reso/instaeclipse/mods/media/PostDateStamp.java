package ps.reso.instaeclipse.mods.media;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Writes the post's date into a downloaded file itself, so the gallery files it under that date
 * whichever way the file is saved (gallery, chosen folder, the app's folder): the MP4 movie header
 * creation time for videos and audio, the EXIF original date for photos. Galleries and Android's
 * media scan read "date taken" from exactly these. Best effort: a file it can't change stays as is.
 */
final class PostDateStamp {
    /** Seconds from 1904-01-01 (the MP4 clock) to 1970-01-01. */
    static final long MP4_EPOCH_OFFSET = 2082844800L;

    private PostDateStamp() {}

    static boolean stamp(File file, String mime, long postedMs) {
        if (file == null || postedMs <= 0 || mime == null) return false;
        try {
            if (mime.startsWith("video/") || mime.startsWith("audio/")) return stampMp4(file, postedMs);
            if (mime.equals("image/jpeg")) return stampJpeg(file, postedMs);
        } catch (Throwable ignored) { }
        return false;
    }

    /** Sets creation and modification time in moov/mvhd. */
    static boolean stampMp4(File file, long postedMs) throws IOException {
        long t = postedMs / 1000 + MP4_EPOCH_OFFSET;
        try (RandomAccessFile f = new RandomAccessFile(file, "rw")) {
            long[] moov = findBox(f, 0, f.length(), "moov");
            if (moov == null) return false;
            long[] mvhd = findBox(f, moov[0], moov[1], "mvhd");
            if (mvhd == null) return false;
            f.seek(mvhd[0]);
            int version = f.read();
            f.skipBytes(3); // flags
            if (version == 1) {
                f.writeLong(t);
                f.writeLong(t);
            } else if (version == 0) {
                f.writeInt((int) t);
                f.writeInt((int) t);
            } else {
                return false;
            }
            return true;
        }
    }

    /** {content start, content end} of the first box named {@code type} in [from, to), or null. */
    static long[] findBox(RandomAccessFile f, long from, long to, String type) throws IOException {
        long pos = from;
        byte[] name = new byte[4];
        while (pos + 8 <= to) {
            f.seek(pos);
            long size = f.readInt() & 0xFFFFFFFFL;
            f.readFully(name);
            long header = 8;
            if (size == 1) {
                size = f.readLong();
                header = 16;
            } else if (size == 0) {
                size = to - pos;
            }
            if (size < header || pos + size > to) return null;
            if (type.equals(new String(name, java.nio.charset.StandardCharsets.US_ASCII)))
                return new long[]{pos + header, pos + size};
            pos += size;
        }
        return null;
    }

    private static boolean stampJpeg(File file, long postedMs) throws IOException {
        android.media.ExifInterface exif = new android.media.ExifInterface(file.getAbsolutePath());
        SimpleDateFormat local = new SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US);
        String when = local.format(new Date(postedMs));
        exif.setAttribute(android.media.ExifInterface.TAG_DATETIME_ORIGINAL, when);
        exif.setAttribute(android.media.ExifInterface.TAG_DATETIME_DIGITIZED, when);
        exif.setAttribute(android.media.ExifInterface.TAG_DATETIME, when);
        if (android.os.Build.VERSION.SDK_INT >= 24) {
            // The offset lets galleries place it at the right moment in any time zone.
            int offsetMin = TimeZone.getDefault().getOffset(postedMs) / 60000;
            String offset = String.format(Locale.US, "%c%02d:%02d", offsetMin < 0 ? '-' : '+',
                    Math.abs(offsetMin) / 60, Math.abs(offsetMin) % 60);
            try {
                exif.setAttribute("OffsetTimeOriginal", offset);
            } catch (Throwable ignored) { }
        }
        exif.saveAttributes();
        return true;
    }
}
