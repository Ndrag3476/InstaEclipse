package ps.reso.instaeclipse.utils.core;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import io.github.libxposed.service.XposedProvider;

/**
 * Where the framework hands the companion its service (see {@link RemotePrefsMirror}). The library's
 * own provider takes one from any app, and that app would then be sent the companion's settings. This
 * one stands in front of it.
 *
 * <p>The frameworks' daemon calls it: Vector's and LSPosed's run as root, and Vector's main thread
 * switches to the system user. Nobody else has a reason to.
 */
public final class FrameworkServiceProvider extends ContentProvider {
    private static final int USER_RANGE = 100_000;
    private final XposedProvider library = new XposedProvider();

    @Override public void attachInfo(Context context, ProviderInfo info) {
        super.attachInfo(context, info);
        library.attachInfo(context, info);
    }

    @Override public boolean onCreate() { return true; }

    @Nullable
    @Override
    public Bundle call(@NonNull String method, @Nullable String arg, @Nullable Bundle extras) {
        int uid = Binder.getCallingUid();
        if (!isFramework(uid)) {
            Log.w("InstaEclipse", "(InstaEclipse | Framework): refused a service from uid " + uid);
            throw new SecurityException("only the Xposed framework may call this");
        }
        return library.call(method, arg, extras);
    }

    static boolean isFramework(int uid) {
        int app = uid % USER_RANGE;
        return app == 0 || app == Process.SYSTEM_UID;
    }

    @Nullable @Override public Cursor query(@NonNull Uri uri, @Nullable String[] projection, @Nullable String selection, @Nullable String[] args, @Nullable String order) { return null; }
    @Nullable @Override public String getType(@NonNull Uri uri) { return null; }
    @Nullable @Override public Uri insert(@NonNull Uri uri, @Nullable ContentValues values) { return null; }
    @Override public int delete(@NonNull Uri uri, @Nullable String selection, @Nullable String[] args) { return 0; }
    @Override public int update(@NonNull Uri uri, @Nullable ContentValues values, @Nullable String selection, @Nullable String[] args) { return 0; }
}
