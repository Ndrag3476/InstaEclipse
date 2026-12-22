package ps.reso.instaeclipse.utils.ghost;

import android.content.Context;
import android.util.AtomicFile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import ps.reso.instaeclipse.compat.AndroidAppHelper;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Messages the server itself said were unsent: a "remove" delta for /direct_v2/threads/T/items/I or a
 * direct_v2_delete_item push. Keep unsent trusts these instead of guessing from what leaves the cached chat
 * (a refresh, a trimmed page or app start also make messages leave it). Idea of trusting only the server's
 * remove events and the delete push learned from MyInsta's unsent messages; the code is our own.
 *
 * <p>Kept for a week in Instagram's files dir, so a push that came while the chat was not open still
 * confirms the message when its chat is refreshed later.
 */
public final class UnsentEvents {

    private static final String FILE_NAME = "ie_unsent_events.json";
    static final long KEEP_MS = 7L * 24 * 60 * 60 * 1000;
    static final int MAX = 500;
    private static final Pattern ITEM_PATH = Pattern.compile("^/?direct_v2/threads/([^/]+)/items/([^/?#]+)/?$");

    /** item id -> when the server said it was unsent. */
    private static final LinkedHashMap<String, Long> confirmed = new LinkedHashMap<>();
    private static boolean loaded;

    /** True once the server's remove deltas can be seen on this Instagram version. */
    public static volatile boolean deltasBound;

    private UnsentEvents() { }

    /** [thread, item] of a remove op's path, or null when the op is not a removed chat message. */
    public static String[] removedItem(String op, String path) {
        if (!"remove".equals(op) || path == null || path.length() > 512) return null;
        Matcher m = ITEM_PATH.matcher(path);
        return m.matches() ? new String[]{m.group(1), m.group(2)} : null;
    }

    /** [thread, item] of a direct_v2_delete_item push (its link carries did = thread, x or dx = item). */
    public static String[] pushedRemoval(String collapseKey, String link) {
        if (!"direct_v2_delete_item".equals(collapseKey) || link == null || link.length() > 8192) return null;
        int query = link.indexOf('?');
        if (query < 0) return null;
        int end = link.indexOf('#', query);
        Map<String, String> params = new HashMap<>();
        for (String pair : link.substring(query + 1, end < 0 ? link.length() : end).split("&")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) continue;
            try {
                params.putIfAbsent(URLDecoder.decode(pair.substring(0, eq), "UTF-8"),
                        URLDecoder.decode(pair.substring(eq + 1), "UTF-8"));
            } catch (Exception bad) { return null; }
        }
        String thread = params.get("did"), item = params.containsKey("x") ? params.get("x") : params.get("dx");
        return isId(thread) && isId(item) ? new String[]{thread, item} : null;
    }

    static boolean isId(String s) { return s != null && !s.isEmpty() && s.length() <= 128; }

    public static void confirm(String thread, String item, String source) {
        if (!isId(item)) return;
        boolean fresh;
        synchronized (UnsentEvents.class) {
            load();
            fresh = confirmed.put(item, System.currentTimeMillis()) == null;
            trim(System.currentTimeMillis());
            persist();
        }
        if (fresh) ModuleLog.line("(InstaEclipse | KeepUnsent) server unsend event (" + source + "), thread known=" + isId(thread));
    }

    public static synchronized boolean isConfirmed(String item) {
        if (item == null) return false;
        load();
        Long at = confirmed.get(item);
        return at != null && System.currentTimeMillis() - at < KEEP_MS;
    }

    // ── storage ───────────────────────────────────────────────────────────────
    private static void trim(long now) {
        for (Iterator<Map.Entry<String, Long>> it = confirmed.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, Long> e = it.next();
            if (confirmed.size() > MAX || now - e.getValue() >= KEEP_MS) it.remove();
        }
    }

    private static File file() {
        Context ctx = AndroidAppHelper.currentApplication();
        return ctx == null ? null : new File(ctx.getFilesDir(), FILE_NAME);
    }

    private static void load() {
        if (loaded) return;
        File f = file();
        if (f == null) return;
        loaded = true;
        try {
            if (!f.exists() && !new File(f.getPath() + ".bak").exists()) return;
            JSONArray arr = new JSONArray(new String(new AtomicFile(f).readFully(), StandardCharsets.UTF_8));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                confirmed.put(o.optString("i"), o.optLong("t"));
            }
            confirmed.remove("");
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | KeepUnsent) unsend events could not be read");
        }
    }

    private static void persist() {
        File f = file();
        if (f == null) return;
        AtomicFile out = new AtomicFile(f);
        FileOutputStream stream = null;
        try {
            JSONArray arr = new JSONArray();
            for (Map.Entry<String, Long> e : confirmed.entrySet())
                arr.put(new JSONObject().put("i", e.getKey()).put("t", e.getValue()));
            stream = out.startWrite();
            stream.write(arr.toString().getBytes(StandardCharsets.UTF_8));
            out.finishWrite(stream);
        } catch (Throwable t) {
            if (stream != null) out.failWrite(stream);
        }
    }
}
