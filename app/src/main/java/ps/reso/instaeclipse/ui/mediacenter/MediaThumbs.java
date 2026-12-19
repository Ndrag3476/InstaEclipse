package ps.reso.instaeclipse.ui.mediacenter;

import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Point;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.util.LruCache;
import android.util.Size;
import android.widget.ImageView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.LongConsumer;

import ps.reso.instaeclipse.mediacenter.MediaItem;
import ps.reso.instaeclipse.mediacenter.MediaName;

/**
 * Small pictures for the Media Center's grid: from the system's own thumbnail (documents and
 * gallery items), else decoded small from the file (a photo). A video gets a frame picked by
 * MediaMetadataRetriever that is not (nearly) black, since many videos open on a black frame and
 * the system thumbnail takes exactly that one; its length is read at the same time. Kept in
 * memory and in the companion's cache folder.
 */
final class MediaThumbs {

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService POOL = Executors.newFixedThreadPool(3);
    private static final LruCache<String, Bitmap> MEMORY = new LruCache<String, Bitmap>(24 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap value) { return value.getByteCount(); }
    };
    /** Video lengths in ms, by the same key as the pictures. */
    private static final Map<String, Long> LENGTHS = new ConcurrentHashMap<>();
    static final int SIZE = 360;
    /** Mean brightness (0-255) under which a frame counts as black. */
    private static final int DARK = 16;
    /** Bump when the way thumbnails are made changes, so old ones in the cache are not reused. */
    private static final String CACHE_DIR = "mc_thumbs2";
    private static volatile boolean oldCacheGone;

    private MediaThumbs() {}

    /** The address the companion may read the item from, or null. */
    static Uri readable(MediaItem it) {
        if (it.locked) return it.lockedPath != null ? Uri.fromFile(new java.io.File(it.lockedPath)) : null;
        String u = it.uri != null ? it.uri : it.savedUri;
        return u != null ? Uri.parse(u) : null;
    }

    /**
     * Every address the item may be read from, best first: its file in a folder the companion may
     * open, then its gallery item (readable through the grant Instagram gave). Either can stop
     * working on its own (a folder permission given back, a grant lost), so both are tried.
     */
    static List<Uri> addresses(MediaItem it) {
        List<Uri> out = new ArrayList<>(2);
        if (it.locked) {
            if (it.lockedPath != null) out.add(Uri.fromFile(new java.io.File(it.lockedPath)));
            return out;
        }
        if (it.uri != null) out.add(Uri.parse(it.uri));
        if (it.savedUri != null && !it.savedUri.equals(it.uri)) out.add(Uri.parse(it.savedUri));
        return out;
    }

    /** The first address that opens now, or null (background thread). */
    static Uri firstReadable(ContentResolver cr, MediaItem it) {
        for (Uri u : addresses(it)) {
            try (android.content.res.AssetFileDescriptor fd = cr.openAssetFileDescriptor(u, "r")) {
                if (fd != null) return u;
            } catch (Throwable ignored) { }
        }
        return null;
    }

    private static String key(MediaItem it, Uri uri) {
        return it.name + "|" + (uri != null ? uri : "");
    }

    /**
     * Shows the item's picture in {@code view}. Until it is ready the view is left empty, so the
     * tile's own neutral background shows (never a black square). {@code onLength} gets a
     * video's length in ms as soon as it is known (at once when cached).
     */
    static void load(ImageView view, MediaItem it, Runnable onMissing, LongConsumer onLength) {
        Uri uri = readable(it);
        String key = key(it, uri);
        view.setTag(key);
        Long len = LENGTHS.get(key);
        if (len != null && onLength != null) onLength.accept(len);
        Bitmap cached = MEMORY.get(key);
        if (cached != null) { view.setImageBitmap(cached); return; }
        view.setImageDrawable(null);
        if (uri == null || it.kind() == MediaName.Kind.AUDIO) { if (onMissing != null) onMissing.run(); return; }
        Context app = view.getContext().getApplicationContext();
        List<Uri> all = addresses(it);
        POOL.execute(() -> {
            Bitmap b = null;
            for (Uri u : all) {
                try { b = make(app, it, u, key); } catch (Throwable ignored) { }
                if (b != null) break;
            }
            final Bitmap got = b;
            final Long length = LENGTHS.get(key);
            MAIN.post(() -> {
                if (!key.equals(view.getTag())) return;
                if (length != null && onLength != null) onLength.accept(length);
                if (got != null) { MEMORY.put(key, got); view.setImageBitmap(got); }
                else if (onMissing != null) onMissing.run();
            });
        });
    }

    private static Bitmap make(Context ctx, MediaItem it, Uri uri, String key) throws Exception {
        if (!oldCacheGone) {
            oldCacheGone = true;
            File[] old = new File(ctx.getCacheDir(), "mc_thumbs").listFiles();
            if (old != null) for (File f : old) //noinspection ResultOfMethodCallIgnored
                f.delete();
            //noinspection ResultOfMethodCallIgnored
            new File(ctx.getCacheDir(), "mc_thumbs").delete();
        }
        File dir = new File(ctx.getCacheDir(), CACHE_DIR);
        String base = Integer.toHexString(key.hashCode());
        File disk = new File(dir, base + ".jpg"), lengthFile = new File(dir, base + ".len");
        boolean video = it.kind() == MediaName.Kind.VIDEO;
        if (disk.isFile()) {
            Bitmap b = BitmapFactory.decodeFile(disk.getPath());
            if (b != null) {
                if (video) readLength(lengthFile, key);
                if (!video || LENGTHS.containsKey(key)) return b;
            }
        }
        ContentResolver cr = ctx.getContentResolver();
        Bitmap b = null;
        if (video) {
            b = videoFrame(ctx, uri, key);
            Long len = LENGTHS.get(key);
            if (len != null) write(lengthFile, String.valueOf(len));
        }
        if (b == null) {
            try {
                Bitmap sys = null;
                if (DocumentsContract.isDocumentUri(ctx, uri))
                    sys = DocumentsContract.getDocumentThumbnail(cr, uri, new Point(SIZE, SIZE), null);
                else if (Build.VERSION.SDK_INT >= 29)
                    sys = cr.loadThumbnail(uri, new Size(SIZE, SIZE), null);
                if (sys != null && (!video || brightness(sys) >= DARK)) b = sys;
            } catch (Throwable ignored) { }
        }
        if (b == null && !video) b = decode(cr, uri, SIZE);
        if (b != null) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            try (FileOutputStream out = new FileOutputStream(disk)) {
                b.compress(Bitmap.CompressFormat.JPEG, 82, out);
            } catch (Throwable ignored) { }
        }
        return b;
    }

    /**
     * A small frame of the video that is not black: tried at about 1 s, a tenth, a third and half
     * way, then the very start; the brightest one wins when all are dark.
     */
    private static Bitmap videoFrame(Context ctx, Uri uri, String key) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(ctx, uri);
            long ms = 0;
            try { ms = Long.parseLong(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)); } catch (Throwable ignored) { }
            if (ms > 0) LENGTHS.put(key, ms);
            long[] at = ms > 0
                    ? new long[]{Math.min(1000, ms / 4), ms / 10, ms / 3, ms / 2, 0}
                    : new long[]{1000, 0};
            Bitmap best = null;
            int bestLight = -1;
            for (long t : at) {
                Bitmap f;
                try {
                    f = r.getScaledFrameAtTime(t * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, SIZE, SIZE);
                } catch (Throwable e) { f = null; }
                if (f == null) continue;
                int light = brightness(f);
                if (light >= DARK) { if (best != null && best != f) best.recycle(); return f; }
                if (light > bestLight) { if (best != null) best.recycle(); best = f; bestLight = light; }
                else f.recycle();
            }
            return best;
        } catch (Throwable t) {
            return null;
        } finally {
            try { r.release(); } catch (Throwable ignored) { }
        }
    }

    /** Mean brightness 0-255 over a coarse grid of pixels. */
    static int brightness(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight();
        if (w <= 0 || h <= 0) return 0;
        long sum = 0;
        int n = 0;
        for (int y = h / 16; y < h; y += Math.max(1, h / 8))
            for (int x = w / 16; x < w; x += Math.max(1, w / 8)) {
                int c = b.getPixel(x, y);
                sum += (299 * ((c >> 16) & 0xff) + 587 * ((c >> 8) & 0xff) + 114 * (c & 0xff)) / 1000;
                n++;
            }
        return n > 0 ? (int) (sum / n) : 0;
    }

    private static void readLength(File f, String key) {
        if (!f.isFile()) return;
        try (InputStream in = new java.io.FileInputStream(f)) {
            byte[] buf = new byte[32];
            int n = in.read(buf);
            if (n > 0) LENGTHS.put(key, Long.parseLong(new String(buf, 0, n, StandardCharsets.US_ASCII).trim()));
        } catch (Throwable ignored) { }
    }

    private static void write(File f, String text) {
        //noinspection ResultOfMethodCallIgnored
        f.getParentFile().mkdirs();
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(text.getBytes(StandardCharsets.US_ASCII));
        } catch (Throwable ignored) { }
    }

    /** "0:15", "1:02:03". */
    static String length(long ms) {
        long s = Math.max(0, (ms + 500) / 1000);
        return s >= 3600 ? String.format(java.util.Locale.ROOT, "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60)
                : String.format(java.util.Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    /** A picture decoded no larger than about {@code max} pixels on its short side. */
    static Bitmap decode(ContentResolver cr, Uri uri, int max) throws Exception {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        try (InputStream in = cr.openInputStream(uri)) { BitmapFactory.decodeStream(in, null, o); }
        if (o.outWidth <= 0 || o.outHeight <= 0) return null;
        int sample = 1;
        while (Math.min(o.outWidth, o.outHeight) / (sample * 2) >= max) sample *= 2;
        o = new BitmapFactory.Options();
        o.inSampleSize = sample;
        try (InputStream in = cr.openInputStream(uri)) { return BitmapFactory.decodeStream(in, null, o); }
    }

    static void forget(MediaItem it) {
        String key = key(it, readable(it));
        MEMORY.remove(key);
        LENGTHS.remove(key);
    }
}
