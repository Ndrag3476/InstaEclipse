package ps.reso.instaeclipse.ui.mediacenter;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import ps.reso.instaeclipse.mediacenter.MediaGrants;
import ps.reso.instaeclipse.mediacenter.MediaItem;
import ps.reso.instaeclipse.utils.core.IpcSecurity;
import ps.reso.instaeclipse.utils.ipc.ModuleReplies;

/**
 * Companion side of {@link MediaGrants}: when a file Instagram saved can't be opened, asks the
 * module in Instagram, silently, to give the companion its grant again. Requests from one screen are
 * gathered into one (a grid page at once). Each file is asked about once while the app runs, so a
 * file that still fails never loops; when Instagram doesn't answer (not running), the screen offers
 * the folder access instead.
 */
final class MediaRegrant {

    private enum State { ASKING, GRANTED, REFUSED }

    private static final long GATHER_MS = 150, WAIT_MS = 3000;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Map<String, State> STATE = new HashMap<>();
    private static final Map<String, List<Consumer<Boolean>>> WAITING = new HashMap<>();
    private static final Set<String> QUEUE = new LinkedHashSet<>();
    private static Context app;
    private static final Runnable FLUSH = MediaRegrant::flush;

    private MediaRegrant() {}

    /** True while asking Instagram can still help this item (main thread). */
    static boolean mayAsk(MediaItem it) {
        String s = it.savedUri;
        if (!MediaGrants.isMediaUri(s)) return false;
        State st = STATE.get(s);
        return st == null || st == State.ASKING;
    }

    /** Asks for {@code it}; {@code done} gets true when the grant came back (main thread). */
    static void ask(Context ctx, MediaItem it, Consumer<Boolean> done) {
        if (!mayAsk(it)) { done.accept(false); return; }
        String s = it.savedUri;
        WAITING.computeIfAbsent(s, k -> new ArrayList<>()).add(done);
        if (STATE.get(s) == State.ASKING) return;
        STATE.put(s, State.ASKING);
        QUEUE.add(s);
        app = ctx.getApplicationContext();
        MAIN.removeCallbacks(FLUSH);
        MAIN.postDelayed(FLUSH, GATHER_MS);
    }

    /** Instagram may have started since; let unanswered files be asked about again. */
    static void retryRefused() {
        STATE.values().removeIf(s -> s == State.REFUSED);
    }

    private static void flush() {
        if (QUEUE.isEmpty() || app == null) return;
        ArrayList<String> batch = new ArrayList<>();
        for (Iterator<String> i = QUEUE.iterator(); i.hasNext() && batch.size() < MediaGrants.MAX; ) {
            batch.add(i.next());
            i.remove();
        }
        if (!QUEUE.isEmpty()) MAIN.postDelayed(FLUSH, GATHER_MS);
        Context ctx = app;
        String nonce = IpcSecurity.newNonce();
        Intent request = new Intent(MediaGrants.ACTION)
                .putStringArrayListExtra(MediaGrants.EXTRA_URIS, batch)
                .putExtra(IpcSecurity.EXTRA_NONCE, nonce);
        boolean[] over = {false};
        ModuleReplies.Pending[] pending = {null};
        Runnable timeout = () -> {
            if (over[0]) return;
            over[0] = true;
            if (pending[0] != null) pending[0].cancel();
            finish(ctx, batch, new ArrayList<>());
        };
        try {
            pending[0] = IpcSecurity.requestReply(ctx, request, MediaGrants.ACTION + ".REPLY", new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent reply) {
                    if (over[0]) return;
                    over[0] = true;
                    MAIN.removeCallbacks(timeout);
                    List<String> granted = IpcSecurity.nonceMatches(nonce, reply)
                            ? reply.getStringArrayListExtra(MediaGrants.EXTRA_GRANTED) : null;
                    finish(ctx, batch, granted != null ? granted : new ArrayList<>());
                }
            });
        } catch (RuntimeException ignored) { }
        if (pending[0] == null) timeout.run();
        else MAIN.postDelayed(timeout, WAIT_MS);
    }

    private static void finish(Context ctx, List<String> asked, List<String> granted) {
        Set<String> ok = new LinkedHashSet<>();
        for (String s : granted) {
            if (!asked.contains(s)) continue; // only what was asked for
            keep(ctx, Uri.parse(s));
            ok.add(s);
        }
        for (String s : asked) {
            boolean yes = ok.contains(s);
            STATE.put(s, yes ? State.GRANTED : State.REFUSED);
            List<Consumer<Boolean>> waiting = WAITING.remove(s);
            if (waiting != null) for (Consumer<Boolean> w : waiting) w.accept(yes);
        }
    }

    /** Keeps the new grant past restarts and updates when Android allows it. */
    private static void keep(Context ctx, Uri uri) {
        try {
            ctx.getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (Throwable e) {
            try {
                ctx.getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Throwable ignored) { }
        }
    }
}
