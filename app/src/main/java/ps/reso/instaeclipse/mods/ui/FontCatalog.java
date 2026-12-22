package ps.reso.instaeclipse.mods.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

import ps.reso.instaeclipse.utils.log.ModuleLog;
import ps.reso.instaeclipse.utils.update.FontsHttp;

/**
 * The free fonts and emoji sets hosted next to the updates (fonts/catalog.json). Nothing of it
 * ships in the APK: the list and its previews are fetched over HTTPS through the update client,
 * cached in Instagram's cache folder, refreshed at most once a day and used from the cache when
 * offline. A chosen file is downloaded, checked against the catalog's sha256 and handed to
 * {@link CustomFontHook#applyDownloaded}. All methods block: call them off the main thread.
 */
public final class FontCatalog {

    public static final class Entry {
        public final String id, name, kind, file, preview, licence, style, note, sha256;
        public final long bytes;

        Entry(JSONObject o) {
            id = o.optString("id");
            name = o.optString("name", id);
            kind = o.optString("kind");
            file = o.optString("file");
            preview = o.optString("preview");
            licence = o.optString("licence");
            style = o.optString("style");
            note = o.optString("note");
            sha256 = o.optString("sha256").toLowerCase(Locale.ROOT);
            bytes = o.optLong("bytes");
        }

        public boolean isEmoji() { return "emoji".equals(kind); }
    }

    public static final class Catalog {
        public final List<Entry> emoji = new ArrayList<>();
        public final List<Entry> text = new ArrayList<>();
    }

    public interface Progress { void on(long done, long total); }

    private static final long DAY_MS = 24L * 60 * 60 * 1000;
    private static final int CATALOG_MAX = 256 * 1024;
    private static final int PREVIEW_MAX = 512 * 1024;
    private static final long FILE_MAX = 32L * 1024 * 1024;
    // Paths inside the folder: plain names and sub folders only.
    private static final String SAFE_PATH = "[A-Za-z0-9_-]+(/[A-Za-z0-9_-]+)*\\.[A-Za-z0-9]+";

    private FontCatalog() {}

    public static boolean available() { return FontsHttp.available(); }

    private static File dir(Context ctx) {
        File d = new File(ctx.getCacheDir(), "ie_fonts");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    /** The list: the cached copy while it is less than a day old, else a fresh one, else the cache. */
    public static Catalog load(Context ctx) {
        File f = new File(dir(ctx), "catalog.json");
        boolean fresh = f.isFile() && System.currentTimeMillis() - f.lastModified() < DAY_MS;
        if (!fresh) {
            try {
                byte[] body = FontsHttp.get(FontsHttp.base() + "catalog.json", CATALOG_MAX);
                Catalog c = parse(new String(body, StandardCharsets.UTF_8));
                if (!c.text.isEmpty() || !c.emoji.isEmpty()) {
                    write(f, body);
                    return c;
                }
            } catch (Throwable t) {
                ModuleLog.line("(InstaEclipse | Font) catalog fetch: " + t);
            }
        }
        try {
            if (f.isFile()) return parse(new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | Font) catalog cache: " + t);
        }
        return null;
    }

    static Catalog parse(String json) throws Exception {
        JSONObject root = new JSONObject(json);
        Catalog c = new Catalog();
        if (root.optInt("version", 0) != 1) return c;
        add(root.optJSONArray("emoji"), c.emoji, "emoji");
        add(root.optJSONArray("text"), c.text, "text");
        return c;
    }

    private static void add(JSONArray arr, List<Entry> into, String kind) {
        if (arr == null) return;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            Entry e = new Entry(o);
            if (e.id.isEmpty() || !kind.equals(e.kind) || !e.file.matches(SAFE_PATH)
                    || !e.sha256.matches("[0-9a-f]{64}") || e.bytes <= 0 || e.bytes > FILE_MAX) continue;
            into.add(e);
        }
    }

    /** The preview strip, from the cache or fetched (kept a day); null when there is none. */
    public static Bitmap preview(Context ctx, Entry e) {
        if (e.preview.isEmpty() || !e.preview.matches(SAFE_PATH)) return null;
        File f = new File(new File(dir(ctx), "preview"), e.preview.replace('/', '_'));
        boolean fresh = f.isFile() && System.currentTimeMillis() - f.lastModified() < DAY_MS;
        if (!fresh) {
            try {
                byte[] body = FontsHttp.get(FontsHttp.base() + e.preview, PREVIEW_MAX);
                if (BitmapFactory.decodeByteArray(body, 0, body.length) != null) write(f, body);
            } catch (Throwable ignored) {
                // offline or not there: use what we have
            }
        }
        return f.isFile() ? BitmapFactory.decodeFile(f.getAbsolutePath()) : null;
    }

    /**
     * Downloads {@code e} to {@link CustomFontHook#downloadTemp} and checks size and sha256.
     * Returns true when it matches; on a mismatch, error or cancel the partial file is deleted.
     * Throws {@link SecurityException} on a checksum mismatch so the caller can say so.
     */
    public static boolean download(Context ctx, Entry e, Progress progress, AtomicBoolean cancel) throws IOException {
        File tmp = CustomFontHook.downloadTemp(ctx, e.isEmoji());
        boolean ok = false;
        HttpURLConnection c = null;
        try {
            c = FontsHttp.open(FontsHttp.base() + e.file);
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            long done = 0;
            try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[64 * 1024];
                int n;
                long lastTick = 0;
                while ((n = in.read(buf)) != -1) {
                    if (cancel.get() || Thread.currentThread().isInterrupted()) throw new InterruptedIOException("cancelled");
                    done += n;
                    if (done > e.bytes) throw new SecurityException("larger than the catalog says");
                    out.write(buf, 0, n);
                    sha.update(buf, 0, n);
                    long now = System.currentTimeMillis();
                    if (progress != null && now - lastTick > 100) { lastTick = now; progress.on(done, e.bytes); }
                }
            }
            if (done != e.bytes || !hex(sha.digest()).equals(e.sha256)) throw new SecurityException("sha256 mismatch");
            if (progress != null) progress.on(done, e.bytes);
            ok = true;
            return true;
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IOException(ex);
        } finally {
            if (c != null) c.disconnect();
            //noinspection ResultOfMethodCallIgnored
            if (!ok) tmp.delete();
        }
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) sb.append(String.format(Locale.ROOT, "%02x", x));
        return sb.toString();
    }

    private static void write(File f, byte[] body) throws IOException {
        //noinspection ResultOfMethodCallIgnored
        f.getParentFile().mkdirs();
        File tmp = new File(f.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) { out.write(body); }
        if (!tmp.renameTo(f)) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            throw new IOException("rename failed");
        }
    }
}
