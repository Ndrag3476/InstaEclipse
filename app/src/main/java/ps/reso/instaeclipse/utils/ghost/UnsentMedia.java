package ps.reso.instaeclipse.utils.ghost;

import android.content.Context;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Arrays;
import java.util.Comparator;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import ps.reso.instaeclipse.compat.AndroidAppHelper;
import ps.reso.instaeclipse.utils.feature.FeatureCatalog;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * The photos, videos, voice messages and GIFs of unsent messages ("Save unsent media"). They are read
 * from the address Instagram already had for the message, in the moments after it was unsent, and
 * stay in Instagram's own private folder next to the {@link UnsentLog} that names them.
 */
public final class UnsentMedia {
    private static final String FOLDER = "ie_unsent_media";
    private static final int CONNECT_MS = 15000, READ_MS = 30000, BUFFER = 32768;
    private static final long MB = 1024L * 1024;
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "IE-UnsentMedia");
        t.setDaemon(true);
        return t;
    });

    private UnsentMedia() {}

    private static File folder() {
        Context ctx = AndroidAppHelper.currentApplication();
        return ctx == null ? null : new File(ctx.getFilesDir(), FOLDER);
    }

    /** The saved file of an entry, or null when there is none (any more). */
    public static File file(String name) {
        File folder = folder();
        if (folder == null || name == null || name.isEmpty() || !name.equals(new File(name).getName())) return null;
        File file = new File(folder, name);
        return file.isFile() ? file : null;
    }

    static void delete(String name) {
        File file = file(name);
        //noinspection ResultOfMethodCallIgnored
        if (file != null) file.delete();
    }

    static void clear() {
        File folder = folder();
        File[] files = folder == null ? null : folder.listFiles();
        //noinspection ResultOfMethodCallIgnored
        if (files != null) for (File f : files) f.delete();
    }

    /** A file name for message {@code id}: only characters that are safe in one. */
    static String nameFor(String id, String ext) {
        String safe = id == null ? "" : id.replaceAll("[^A-Za-z0-9]", "");
        if (safe.length() > 48) safe = safe.substring(safe.length() - 48);
        String end = ext != null && ext.matches("\\.[a-z0-9]{2,5}") ? ext : ".bin";
        return safe.isEmpty() ? null : safe + end;
    }

    /** Fetches {@code url} for entry {@code id} in the background and links it to the entry. */
    public static void save(String id, String url, String ext) {
        String name = nameFor(id, ext);
        File folder = folder();
        if (name == null || folder == null || url == null || !url.startsWith("https://")) return;
        WORKER.execute(() -> {
            File part = new File(folder, name + ".part"), out = new File(folder, name);
            try {
                if (!folder.isDirectory() && !folder.mkdirs()) return;
                if (!fetch(url, part) || !part.renameTo(out)) {
                    ModuleLog.line("(InstaEclipse | UnsentMedia) the file could not be fetched any more");
                    return;
                }
                if (!UnsentLog.attach(id, name)) delete(name); // the entry was removed meanwhile
                trim(folder, FeatureCatalog.num("unsent_media_mb") * MB);
                ModuleLog.line("(InstaEclipse | UnsentMedia) saved one file");
            } catch (Throwable t) {
                ModuleLog.line("(InstaEclipse | UnsentMedia) " + t.getClass().getSimpleName());
            } finally {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
            }
        });
    }

    private static boolean fetch(String url, File out) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(CONNECT_MS);
            c.setReadTimeout(READ_MS);
            c.setRequestProperty("User-Agent", "Instagram");
            if (c.getResponseCode() / 100 != 2) return false;
            try (InputStream in = c.getInputStream(); FileOutputStream to = new FileOutputStream(out)) {
                byte[] buffer = new byte[BUFFER];
                int n;
                while ((n = in.read(buffer)) > 0) to.write(buffer, 0, n);
            }
            return out.length() > 0;
        } finally {
            c.disconnect();
        }
    }

    /** Deletes the oldest files until the folder fits into {@code max} bytes; the newest one always stays. */
    static void trim(File folder, long max) {
        File[] files = folder.listFiles();
        if (files == null || max <= 0) return;
        Arrays.sort(files, Comparator.comparingLong(File::lastModified));
        long size = 0;
        for (File f : files) size += f.length();
        for (int i = 0; i < files.length - 1 && size > max; i++) {
            long length = files[i].length();
            if (files[i].delete()) size -= length;
        }
    }

    /** Bytes used on the phone. */
    public static long size() {
        File folder = folder();
        File[] files = folder == null ? null : folder.listFiles();
        long size = 0;
        if (files != null) for (File f : files) size += f.length();
        return size;
    }

    /** What a message is, as the switches in the menu group it. */
    public static String kind(JSONObject message) {
        if (message == null) return "text";
        return kind(message.optString("item_type", ""), isVideo(message, 0));
    }

    static String kind(String type, boolean video) {
        return switch (type) {
            case "", "text", "link", "like" -> "text";
            case "voice_media" -> "voice";
            case "animated_media" -> "gif";
            case "sticker", "static_sticker", "avatar_sticker", "direct_sticker", "cutout_sticker" -> "sticker";
            case "media", "raven_media", "visual_media" -> video ? "video" : "photo";
            default -> type.contains("sticker") ? "sticker" : "shared";
        };
    }

    private static boolean isVideo(JSONObject o, int depth) {
        if (o.optInt("media_type") == 2) return true;
        for (String key : new String[]{"media", "visual_media", "raven_media"}) {
            JSONObject inner = depth > 2 ? null : o.optJSONObject(key);
            if (inner != null && isVideo(inner, depth + 1)) return true;
        }
        return false;
    }

    /** Whether unsent messages of this kind are kept ("What to keep"). */
    public static boolean keeps(String kind) { return FeatureCatalog.on("unsent_keep_" + kind); }
}
