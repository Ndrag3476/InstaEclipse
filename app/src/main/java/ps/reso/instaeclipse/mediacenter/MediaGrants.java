package ps.reso.instaeclipse.mediacenter;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import ps.reso.instaeclipse.BuildConfig;
import ps.reso.instaeclipse.utils.core.IpcSecurity;
import ps.reso.instaeclipse.utils.ipc.CompanionReceiver;
import ps.reso.instaeclipse.utils.ipc.ModuleReplies;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Lets the companion open again the files Instagram saved in the gallery itself, after it lost the
 * read grant Instagram gave it for each one. Instagram created those files, so it may open them and
 * give that grant again. The companion asks here (a permission-protected receiver, checked against
 * our signed companion at every command) with the items' gallery addresses; Instagram grants only
 * files it owns and that are named like our downloads, and answers with the ones it granted.
 */
public final class MediaGrants {
    public static final String ACTION = BuildConfig.APPLICATION_ID + ".ACTION_MEDIA_REGRANT";
    public static final String EXTRA_URIS = "uris";
    public static final String EXTRA_GRANTED = "granted";
    /** At most this many files per request (a grid page or two). */
    public static final int MAX = 120;

    /** A gallery item address: content://media/&lt;volume&gt;/&lt;collection&gt;/&lt;number&gt;, nothing else. */
    private static final Pattern MEDIA_URI = Pattern.compile(
            "content://media/[a-z0-9_-]{1,40}/(downloads|images/media|video/media|audio/media|file)/\\d{1,19}");

    private MediaGrants() {}

    public static boolean isMediaUri(String s) {
        return s != null && s.length() <= 120 && MEDIA_URI.matcher(s).matches();
    }

    /** Instagram side: answers the companion's requests. */
    public static void register(Context context) {
        CompanionReceiver receiver = new CompanionReceiver() {
            @Override
            protected void onCommand(Context ctx, Intent intent) {
                ArrayList<String> asked;
                try { asked = intent.getStringArrayListExtra(EXTRA_URIS); } catch (RuntimeException e) { return; }
                if (asked == null || asked.isEmpty()) return;
                Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
                String nonce = intent.getStringExtra(IpcSecurity.EXTRA_NONCE);
                Thread t = new Thread(() -> {
                    ArrayList<String> granted = grant(app, asked);
                    Bundle b = new Bundle();
                    b.putStringArrayList(EXTRA_GRANTED, granted);
                    if (nonce != null && nonce.matches("[0-9a-f]{32}")) b.putString(IpcSecurity.EXTRA_NONCE, nonce);
                    ModuleReplies.reply(intent, b);
                    ModuleLog.line("(InstaEclipse | MediaCenter) gave back access to " + granted.size() + " of " + asked.size() + " files");
                }, "IE-MediaGrants");
                t.setDaemon(true);
                t.start();
            }
        };
        IpcSecurity.registerCompanionOnlyReceiver(context, receiver, new IntentFilter(ACTION));
    }

    static ArrayList<String> grant(Context app, List<String> asked) {
        ArrayList<String> out = new ArrayList<>();
        int seen = 0;
        for (String s : asked) {
            if (++seen > MAX) break;
            if (!isMediaUri(s)) continue;
            Uri uri = Uri.parse(s);
            try {
                if (!ours(app, uri)) continue;
                app.grantUriPermission(BuildConfig.APPLICATION_ID, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                out.add(s);
            } catch (Throwable ignored) { }
        }
        return out;
    }

    /** Only what this Instagram saved, and only our downloads (never the user's other photos). */
    private static boolean ours(Context app, Uri uri) {
        boolean scoped = Build.VERSION.SDK_INT >= 29;
        String[] cols = scoped
                ? new String[]{MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.OWNER_PACKAGE_NAME}
                : new String[]{MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATA};
        try (Cursor c = app.getContentResolver().query(uri, cols, null, null, null)) {
            if (c == null || !c.moveToFirst()) return false;
            String name = c.getString(0), second = c.getString(1);
            if (name == null || MediaName.parse(name).type == null) return false; // named like our downloads
            if (scoped) return app.getPackageName().equals(second);
            return second != null && second.replace('\\', '/').contains("/Download/InstaEclipse/");
        }
    }
}
