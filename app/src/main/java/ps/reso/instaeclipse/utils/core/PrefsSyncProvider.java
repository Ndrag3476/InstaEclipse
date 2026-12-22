package ps.reso.instaeclipse.utils.core;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Map;

/**
 * Lives in the companion app. Instagram -> companion settings sync: the hooked Instagram process
 * calls {@link #METHOD_PUSH} with its settings (and their {@code __igts_} / {@code __applied_}
 * stamps) at startup and after every change made in its own menu, and the companion's
 * {@code instaeclipse_cache} is updated per {@link PrefsMerge} (newer change wins). With several
 * Instagrams it follows the one picked on Home, see {@link InstagramCopies}.
 *
 * <p>Unlike the {@code ACTION_REQUEST_PREFS} round trip, this works when the companion is not
 * running (the call starts it) and doesn't depend on Instagram being alive and unfrozen when the
 * companion opens. Only supported Instagram packages may call it (uid checked via the binder).
 */
public class PrefsSyncProvider extends ContentProvider {

    public static final String AUTHORITY = CommonUtils.MY_PACKAGE_NAME + ".prefsync";
    public static final Uri URI = Uri.parse("content://" + AUTHORITY);
    public static final String METHOD_PUSH = "push";
    /** Instagram reads the companion's settings (+ {@code __ts_} stamps); no secrets. */
    public static final String METHOD_PULL = "pull";
    /** Instagram leaves its last patch diagnostics report, see {@link DiagnosticsMemory}. */
    public static final String METHOD_DIAGNOSTICS = "diagnostics";
    public static final String RESULT_UPDATED = "updated";
    private static final int MAX_ENTRIES = 2000;

    @Override
    public boolean onCreate() {
        return true;
    }

    @Nullable
    @Override
    public Bundle call(@NonNull String method, @Nullable String arg, @Nullable Bundle extras) {
        if (METHOD_PULL.equals(method)) return pull();
        if (METHOD_DIAGNOSTICS.equals(method)) {
            Context ctx = getContext();
            String caller = IpcSecurity.supportedCallerPackage(ctx, Binder.getCallingUid());
            if (caller == null) throw IpcSecurity.denied(ctx, Binder.getCallingUid());
            DiagnosticsMemory.remember(ctx, caller, extras);
            return null;
        }
        if (!METHOD_PUSH.equals(method) || extras == null) return null;
        Context ctx = getContext();
        String caller = IpcSecurity.supportedCallerPackage(ctx, Binder.getCallingUid());
        if (caller == null) throw IpcSecurity.denied(ctx, Binder.getCallingUid());
        if (extras.size() > MAX_ENTRIES) return null;
        SupportMemory.remember(ctx, caller, extras);

        int updated = InstagramCopies.received(ctx, caller, extras);
        Bundle result = new Bundle();
        result.putInt(RESULT_UPDATED, updated);
        // A patched copy with an older InstaEclipse inside says so at the top of its menu.
        result.putBoolean(ps.reso.instaeclipse.utils.patcher.OutdatedCopies.RESULT_REPATCH,
                ps.reso.instaeclipse.utils.patcher.OutdatedCopies.outdated(ctx, caller));
        return result;
    }

    /**
     * Companion -> Instagram settings for frameworks without (or before) remote preferences.
     * Same caller check as push (trusted Instagram package, signer-pinned by CompanionBridge).
     * Read-only: nothing the caller sends is used.
     */
    private Bundle pull() {
        Context ctx = getContext();
        String caller = IpcSecurity.supportedCallerPackage(ctx, Binder.getCallingUid());
        if (caller == null) throw IpcSecurity.denied(ctx, Binder.getCallingUid());
        Map<String, Object> export = InstagramCopies.exportFor(ctx, caller);
        Bundle out = new Bundle();
        for (Map.Entry<String, Object> e : export.entrySet()) {
            Object v = e.getValue();
            if (v instanceof Boolean) out.putBoolean(e.getKey(), (Boolean) v);
            else if (v instanceof Integer) out.putInt(e.getKey(), (Integer) v);
            else if (v instanceof Long) out.putLong(e.getKey(), (Long) v);
            else if (v instanceof String) out.putString(e.getKey(), (String) v);
        }
        return out;
    }

    /** Instagram reads the "Your picture" character (small, already shrunk), read-only, same caller check. */
    @Nullable
    @Override
    public android.os.ParcelFileDescriptor openFile(@NonNull Uri uri, @NonNull String mode) throws java.io.FileNotFoundException {
        Context ctx = getContext();
        String caller = IpcSecurity.supportedCallerPackage(ctx, Binder.getCallingUid());
        if (caller == null) throw IpcSecurity.denied(ctx, Binder.getCallingUid());
        if (!"r".equals(mode) || !ps.reso.instaeclipse.ui.seekbar.CustomCharacter.FILE.equals(uri.getLastPathSegment())) {
            throw new java.io.FileNotFoundException();
        }
        return android.os.ParcelFileDescriptor.open(new java.io.File(ctx.getFilesDir(), ps.reso.instaeclipse.ui.seekbar.CustomCharacter.FILE),
                android.os.ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Nullable
    @Override
    public Cursor query(@NonNull Uri uri, @Nullable String[] projection, @Nullable String selection,
                        @Nullable String[] selectionArgs, @Nullable String sortOrder) {
        return null;
    }

    @Nullable
    @Override
    public String getType(@NonNull Uri uri) {
        return null;
    }

    @Nullable
    @Override
    public Uri insert(@NonNull Uri uri, @Nullable ContentValues values) {
        return null;
    }

    @Override
    public int delete(@NonNull Uri uri, @Nullable String selection, @Nullable String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(@NonNull Uri uri, @Nullable ContentValues values, @Nullable String selection,
                      @Nullable String[] selectionArgs) {
        return 0;
    }
}
