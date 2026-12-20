package ps.reso.instaeclipse.mods.media;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Build;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import ps.reso.instaeclipse.utils.download.DownloadEngine;

/**
 * A download that Instagram saves by itself (no folder chosen in the app, or the app couldn't be
 * reached), with the same notification the app's own downloads get: progress, "2 of 5", a notice
 * that opens the file, and Retry / Cancel.
 *
 * <p>Retry and Cancel are broadcasts to a receiver registered only in this process, not exported,
 * under an action name with a random part; the work they run stays in memory and is never sent
 * anywhere. When Instagram was closed in between, the buttons do nothing (the Media Center still
 * lists the failure).
 */
final class LocalDownloadJob {
    private static final DownloadNotifier.Run RUN = new DownloadNotifier.Run();
    /** Ids for this process's notifications; tagged, so they can't meet Instagram's own. */
    private static final AtomicInteger NEXT_ID = new AtomicInteger(0x0010_0000);
    private static final int SUMMARY_ID = 0x000F_FFFF;
    private static final Map<Integer, Runnable> ACTIONS = new ConcurrentHashMap<>();
    private static final String ACTION = "ps.reso.instaeclipse.LOCAL_DOWNLOAD." + UUID.randomUUID();
    private static volatile boolean registered;

    private final Context app;
    private final int id;
    private final String filename, owner, mime;
    private final DownloadEngine.Cancellation cancellation;
    private final Runnable retry;
    private DownloadNotifier note;

    /**
     * Queues a job (call before handing it to the worker). [retry] runs the whole save again from
     * the failure notice; it should save locally again.
     */
    static LocalDownloadJob queue(Context ctx, String filename, String owner, String mime,
            DownloadEngine.Cancellation cancellation, Runnable retry) {
        RUN.enqueue();
        return new LocalDownloadJob(ctx.getApplicationContext(), filename, owner, mime, cancellation, retry);
    }

    private LocalDownloadJob(Context app, String filename, String owner, String mime,
            DownloadEngine.Cancellation cancellation, Runnable retry) {
        this.app = app;
        this.id = NEXT_ID.incrementAndGet();
        this.filename = filename;
        this.owner = owner;
        this.mime = mime;
        this.cancellation = cancellation;
        this.retry = retry;
    }

    DownloadEngine.Cancellation cancellation() { return cancellation; }

    /** The job starts on the worker: Connecting…, with its place in the run. */
    void begin() {
        try {
            note = new DownloadNotifier(app, id, id, DownloadNotifier.title(app, filename, owner, mime))
                    .item(RUN.index(), RUN.count())
                    .cancelWith(action(app, id * 2, cancellation::cancel));
            note.connecting();
        } catch (Throwable ignored) {
            note = null; // A notification is never worth a failed save.
        }
    }

    /** The engine's progress; see {@link DownloadEngine.Progress}. */
    void update(String phase, long done, long total) {
        DownloadNotifier n = note;
        if (n != null) n.update(phase, done, total);
    }

    void step(int textRes) {
        DownloadNotifier n = note;
        if (n != null) n.step(textRes);
    }

    /** Saved as [uri] (a gallery entry, or null for a file in a folder). */
    void saved(Uri uri, String savedMime) {
        boolean batch = RUN.batch();
        int[] summary = RUN.end(true, uri, savedMime);
        DownloadNotifier n = note;
        ACTIONS.remove(id * 2);
        if (n != null) {
            // In a run of several the progress gives way to one summary at its end.
            if (batch) n.cancelled();
            else n.saved(uri, savedMime);
        }
        summarize(summary);
    }

    /**
     * The save failed. Answers what to tell the person, in plain words, with "Tap Retry." when
     * the notice offers it.
     */
    String failed(Throwable error, String otherwise) {
        boolean cancelled = cancellation.isCancelled();
        int[] summary = RUN.end(false, null, null);
        ACTIONS.remove(id * 2);
        String reason = DownloadNotifier.reason(app, error, cancelled, otherwise);
        boolean offer = retry != null && DownloadNotifier.worthRetrying(error, cancelled);
        DownloadNotifier n = note;
        if (n != null) {
            if (cancelled) n.cancelled();
            else n.failed(reason, offer ? action(app, id * 2 + 1, retry) : null, null);
        }
        summarize(summary);
        if (cancelled) return reason;
        return offer && n != null ? DownloadNotifier.text(app, ps.reso.instaeclipse.R.string.ie_dl_failed_retry, reason)
                : DownloadNotifier.text(app, ps.reso.instaeclipse.R.string.ig_toast_download_failed, reason);
    }

    private void summarize(int[] summary) {
        if (summary == null) return;
        try {
            DownloadNotifier.summary(app, SUMMARY_ID, summary[0], summary[1],
                    DownloadNotifier.openFile(app, RUN.lastUri(), RUN.lastMime(), SUMMARY_ID));
        } catch (Throwable ignored) { }
    }

    /** A PendingIntent that runs [work] here, once. */
    private static PendingIntent action(Context app, int requestCode, Runnable work) {
        register(app);
        ACTIONS.put(requestCode, work);
        Intent intent = new Intent(ACTION).setPackage(app.getPackageName()).putExtra("id", requestCode);
        return PendingIntent.getBroadcast(app, requestCode, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static synchronized void register(Context app) {
        if (registered) return;
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                Runnable work = ACTIONS.remove(intent.getIntExtra("id", -1));
                if (work == null) return;
                // The notice of a retried save goes; the new try posts its own.
                try {
                    android.app.NotificationManager nm = (android.app.NotificationManager)
                            context.getSystemService(Context.NOTIFICATION_SERVICE);
                    int id = intent.getIntExtra("id", -1) / 2;
                    if (nm != null && intent.getIntExtra("id", 0) % 2 == 1)
                        nm.cancel(DownloadNotifier.HOST_TAG, id);
                } catch (RuntimeException ignored) { }
                try { work.run(); } catch (Throwable ignored) { }
            }
        };
        IntentFilter filter = new IntentFilter(ACTION);
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        else app.registerReceiver(receiver, filter);
        registered = true;
    }
}
