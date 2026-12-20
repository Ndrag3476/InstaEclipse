package ps.reso.instaeclipse.mediacenter;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import ps.reso.instaeclipse.analyzer.AnalyzerStore;
import ps.reso.instaeclipse.utils.core.CommonUtils;
import ps.reso.instaeclipse.utils.core.IpcSecurity;

/**
 * Lives in the companion. The hooked Instagram process reports here what it downloaded (Media
 * Center) and what your own lists, counts and follow actions showed (Analyzer). Write-only: it
 * never returns anything it stores. Only trusted Instagram packages may call it (uid checked via
 * the binder, signer-pinned by CompanionBridge), and every value is bounded and checked.
 */
public class MediaIndexProvider extends ContentProvider {

    public static final String AUTHORITY = CommonUtils.MY_PACKAGE_NAME + ".mediaindex";
    public static final Uri URI = Uri.parse("content://" + AUTHORITY);

    @Override
    public boolean onCreate() {
        return true;
    }

    @Nullable
    @Override
    public Bundle call(@NonNull String method, @Nullable String arg, @Nullable Bundle extras) {
        Context ctx = getContext();
        if (ctx == null || extras == null) return null;
        if (IpcSecurity.supportedCallerPackage(ctx, Binder.getCallingUid()) == null)
            throw new SecurityException("caller is not a supported Instagram package");
        if (extras.size() > 24) return null;
        handle(ctx, method, extras, false);
        return null;
    }

    /** {@code local}: from the companion's own save service (may carry retry data). */
    static void handle(Context ctx, String method, Bundle b, boolean local) {
        if (method.startsWith("an_")) {
            if (!local) AnalyzerStore.get(ctx).receive(method, b, ps.reso.instaeclipse.analyzer.AnalyzerSettings.capture(ctx));
            return;
        }
        if (MediaIndex.COLLECT.equals(method)) {
            // Folder choice for the next saves; works with the Media Center off too.
            String name = DownloadCollections.cleanName(text(b, "name", DownloadCollections.MAX_NAME, null));
            String pks = text(b, "pks", 50 * 41, "\\d{1,40}(,\\d{1,40})*");
            if (name != null && pks != null) DownloadCollections.assign(java.util.Arrays.asList(pks.split(",")), name);
            return;
        }
        if (!ps.reso.instaeclipse.utils.core.CommonUtils.companionCache(ctx).getBoolean("mediaCenter", true)) return;
        MediaIndexDb db = MediaIndexDb.get(ctx);
        String account = text(b, "account", 32, "\\d+");
        String accountName = text(b, "accountName", 64, "[A-Za-z0-9._]+");
        switch (method) {
            case MediaIndex.NOTE: {
                String pk = text(b, "pk", 40, "\\d+");
                if (pk == null) return;
                String author = text(b, "author", 64, "[A-Za-z0-9._]+");
                db.note(pk, text(b, "code", 64, "[A-Za-z0-9_-]+"), text(b, "caption", 300, null),
                        Math.max(0, b.getLong("takenAt", 0)), author, account, accountName);
                db.picture(author, MediaIndex.pictureLink(text(b, "pic", 2048, null)));
                return;
            }
            case MediaIndex.SAVED:
            case MediaIndex.FAILED: {
                MediaItem it = new MediaItem();
                it.name = fileName(b.getString("name"));
                if (it.name == null) return;
                it.author = text(b, "author", 64, null);
                if (it.author != null && !it.author.matches("[A-Za-z0-9._-]+")) it.author = null;
                it.account = account;
                it.accountName = accountName;
                it.savedAt = System.currentTimeMillis();
                if (MediaIndex.SAVED.equals(method)) {
                    it.status = MediaItem.SAVED;
                    it.mime = text(b, "mime", 64, "[a-z]+/[a-z0-9.+-]+");
                    it.size = Math.max(0, b.getLong("size", 0));
                    String uri = text(b, "uri", 2048, null);
                    String saved = text(b, "savedUri", 2048, null);
                    // Instagram may only point at its gallery items; the companion's own documents
                    // come from its own save service or its folder scan.
                    if (local && uri != null && uri.startsWith("content://")) it.uri = uri;
                    if (saved != null && saved.startsWith("content://media/")) {
                        it.savedUri = saved;
                        keepGrant(ctx, Uri.parse(saved));
                    }
                } else {
                    it.status = MediaItem.FAILED;
                    it.error = text(b, "error", 200, null);
                    if (local) {
                        it.retry = text(b, "retry", 300_000, null);
                        it.retryUntil = b.getLong("retryUntil", 0);
                    }
                }
                long id = db.put(it);
                String coll = it.status == MediaItem.SAVED && ps.reso.instaeclipse.utils.core.CommonUtils.companionCache(ctx)
                        .getBoolean("download_collections", false) ? DownloadCollections.forFile(it.name) : null;
                long collId = coll != null && id >= 0 ? db.collectionNamed(coll) : -1;
                if (collId >= 0) db.addToCollection(collId, java.util.Collections.singletonList(id));
                try { ctx.getContentResolver().notifyChange(URI, null); } catch (Throwable ignored) { }
                return;
            }
            default:
        }
    }

    private static void keepGrant(Context ctx, Uri uri) {
        try {
            ctx.getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (Throwable ignored) {
            try {
                ctx.getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Throwable ignored2) { }
        }
    }

    /** A plain file name (no folders, no control characters), or null. */
    static String fileName(String v) {
        if (v == null || v.isEmpty() || v.length() > 255 || v.equals(".") || v.equals("..")) return null;
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c == '/' || c == '\\' || Character.isISOControl(c)) return null;
        }
        return v;
    }

    /** A bounded string (cut to {@code max}), null when absent, empty or not matching {@code pattern}. */
    static String text(Bundle b, String key, int max, String pattern) {
        Object o = b.get(key);
        if (!(o instanceof String s) || s.isEmpty()) return null;
        if (s.length() > max) s = s.substring(0, max);
        if (pattern != null && !s.matches(pattern)) return null;
        return s;
    }

    @Nullable @Override
    public Cursor query(@NonNull Uri uri, @Nullable String[] p, @Nullable String s, @Nullable String[] a, @Nullable String o) { return null; }
    @Nullable @Override public String getType(@NonNull Uri uri) { return null; }
    @Nullable @Override public Uri insert(@NonNull Uri uri, @Nullable ContentValues values) { return null; }
    @Override public int delete(@NonNull Uri uri, @Nullable String s, @Nullable String[] a) { return 0; }
    @Override public int update(@NonNull Uri uri, @Nullable ContentValues v, @Nullable String s, @Nullable String[] a) { return 0; }
}
