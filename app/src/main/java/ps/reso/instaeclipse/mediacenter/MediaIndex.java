package ps.reso.instaeclipse.mediacenter;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import ps.reso.instaeclipse.BuildConfig;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Writes to the Media Center's index from wherever a download ends: in the companion (its save
 * service) straight into {@link MediaIndexDb}; in Instagram (it saved the file itself, or knows
 * the post) through {@link MediaIndexProvider}. Never blocks the caller; a failure only costs the
 * entry, and the folder scan still finds the file by its name.
 */
public final class MediaIndex {

    static final String SAVED = "saved";
    static final String FAILED = "failed";
    static final String NOTE = "note";
    static final String COLLECT = "collect";

    /** The downloading account in Instagram's process (set by the module; null in the companion). */
    public interface Account { String id(); String name(); }

    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "IE-MediaIndex");
        t.setDaemon(true);
        return t;
    });
    private static volatile Account account;

    private MediaIndex() {}

    public static void setAccount(Account a) { account = a; }

    /** A file was saved. {@code uri}: its address ({@code companionReadable}: one the companion can open). */
    public static void saved(Context ctx, String name, Uri uri, String mime, long size, String author, boolean companionReadable) {
        if (ctx == null || !on(ctx) || name == null) return;
        // only media (not settings backups or exports)
        if (MediaName.kindOfMime(mime) == MediaName.Kind.OTHER && MediaName.parse(name).kind == MediaName.Kind.OTHER) return;
        Bundle b = new Bundle();
        b.putString("name", name);
        if (uri != null) b.putString(companionReadable ? "uri" : "savedUri", uri.toString());
        b.putString("mime", mime);
        b.putLong("size", size);
        b.putString("author", author);
        if (!inCompanion(ctx) && uri != null && "content".equals(uri.getScheme())) grant(ctx, uri);
        send(ctx, SAVED, b);
    }

    /** A download failed; {@code retry} (companion only) is what a Retry would send again. */
    public static void failed(Context ctx, String name, String author, String error, String retry, long retryUntil) {
        if (ctx == null || !on(ctx) || name == null) return;
        Bundle b = new Bundle();
        b.putString("name", name);
        b.putString("author", author);
        b.putString("error", error);
        if (retry != null && inCompanion(ctx)) {
            b.putString("retry", retry);
            b.putLong("retryUntil", retryUntil);
        }
        send(ctx, FAILED, b);
    }

    /** What Instagram knows about the post being downloaded (module side). */
    public static void note(Context ctx, String mediaId, String code, String caption, long takenAtMs, String author) {
        note(ctx, mediaId, code, caption, takenAtMs, author, null);
    }

    /** The same, with the author's picture link as Instagram shows it. */
    public static void note(Context ctx, String mediaId, String code, String caption, long takenAtMs, String author,
                            String pic) {
        if (ctx == null || !on(ctx)) return;
        String pk = MediaName.pk(mediaId);
        if (pk == null) return;
        Bundle b = new Bundle();
        b.putString("pk", pk);
        b.putString("code", code);
        b.putString("caption", caption);
        b.putLong("takenAt", takenAtMs);
        b.putString("author", author);
        b.putString("pic", pictureLink(pic));
        send(ctx, NOTE, b);
    }

    /**
     * The next saves of these posts (media numbers) go to collection {@code name}: kept here for
     * saves Instagram makes itself, and sent to the companion for the ones it makes.
     */
    public static void collect(Context ctx, java.util.List<String> pks, String name) {
        String n = DownloadCollections.cleanName(name);
        if (ctx == null || n == null || pks == null || pks.isEmpty()) return;
        DownloadCollections.assign(pks, n);
        if (inCompanion(ctx)) return;
        Bundle b = new Bundle();
        b.putString("name", n);
        b.putString("pks", String.join(",", pks.subList(0, Math.min(pks.size(), 50))));
        send(ctx, COLLECT, b);
    }

    /** {@code url} when it is an https link to Instagram's own picture servers, else null. */
    public static String pictureLink(String url) {
        if (url == null || url.length() > 2048) return null;
        try {
            android.net.Uri u = android.net.Uri.parse(url);
            String host = u.getHost();
            if (!"https".equals(u.getScheme()) || host == null) return null;
            host = host.toLowerCase(java.util.Locale.ROOT);
            return host.endsWith(".cdninstagram.com") || host.endsWith(".fbcdn.net") ? url : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Analyzer reports ("an_" calls) from Instagram's process, on the same quiet background queue. */
    public static void report(Context ctx, String method, Bundle b) {
        if (ctx == null || !method.startsWith("an_") || inCompanion(ctx)) return;
        send(ctx, method, b);
    }

    private static void send(Context ctx, String method, Bundle b) {
        Account a = account;
        if (a != null) {
            try {
                if (a.id() != null && !b.containsKey("account")) b.putString("account", a.id());
                if (a.name() != null && !b.containsKey("accountName")) b.putString("accountName", a.name());
            } catch (Throwable ignored) {}
        }
        Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        IO.execute(() -> {
            try {
                if (inCompanion(app)) MediaIndexProvider.handle(app, method, b, true);
                else app.getContentResolver().call(MediaIndexProvider.URI, method, null, b);
            } catch (Throwable t) {
                ModuleLog.line("(InstaEclipse | MediaCenter) not indexed: " + t.getClass().getSimpleName());
            }
        });
    }

    /**
     * Lets the companion open a file Instagram saved in the gallery: a read grant for this one
     * item, kept by the companion if Android allows. Nothing else of Instagram's is shared.
     */
    private static void grant(Context ctx, Uri uri) {
        try {
            if (!"media".equals(uri.getAuthority())) return;
            ctx.grantUriPermission(BuildConfig.APPLICATION_ID, uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                            | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        } catch (Throwable ignored) {}
    }

    /** The "mediaCenter" setting: Instagram's copy of it there, the companion's own here. */
    private static boolean on(Context ctx) {
        if (!inCompanion(ctx)) return ps.reso.instaeclipse.utils.feature.FeatureFlags.mediaCenter;
        return ps.reso.instaeclipse.utils.core.CommonUtils.companionCache(ctx).getBoolean("mediaCenter", true);
    }

    public static boolean inCompanion(Context ctx) {
        return BuildConfig.APPLICATION_ID.equals(ctx.getPackageName());
    }
}
