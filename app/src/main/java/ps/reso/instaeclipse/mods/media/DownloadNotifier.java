package ps.reso.instaeclipse.mods.media;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.text.format.Formatter;

import java.text.NumberFormat;
import java.util.Locale;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.utils.core.CommonUtils;
import ps.reso.instaeclipse.utils.download.DownloadEngine;
import ps.reso.instaeclipse.utils.download.FetchRetry;
import ps.reso.instaeclipse.utils.i18n.I18n;

/**
 * The notification of one download: what is being saved ("Reel by @user"), how far it has got
 * ("4.2 MB / 12.8 MB · 33%", or Connecting… until the first bytes), its place in a run of several
 * ("2 of 5"), and at the end a notice that opens the saved file, or says in plain words why it
 * failed and offers Retry.
 *
 * <p>Works in the companion's DownloadSaveService and inside Instagram, which saves by itself when
 * no folder was chosen in the app. Each posts with its own notification permission, on its own
 * copy of the downloads channel; inside Instagram the strings and the icon come from the module.
 */
final class DownloadNotifier {
    static final String CHANNEL = "ie_dl_save";
    /**
     * Inside Instagram every notification carries this tag, so its ids can't replace one of
     * Instagram's. The companion's carry none: its progress is the foreground notification.
     */
    static final String HOST_TAG = "instaeclipse_download";
    /** The least time between two updates of the same phase; Android drops faster ones. */
    private static final long INTERVAL_MS = 500;

    private final Context ctx;
    private final NotificationManager nm;
    private final int progressId, resultId;
    private final String title;
    private String subText;
    private PendingIntent cancel;
    private long lastMs;
    private String lastLine;
    private String lastPhase;
    private volatile Notification shown;

    /**
     * [progressId] carries the running progress (the companion's foreground notification), and
     * [resultId] the final notice. Inside Instagram they're the same, so the notice replaces it.
     */
    DownloadNotifier(Context ctx, int progressId, int resultId, String title) {
        this.ctx = ctx;
        this.nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        this.progressId = progressId;
        this.resultId = resultId;
        this.title = title;
        ensureChannel(ctx);
    }

    /** Item [index] of [count] in this run; one item alone shows no count. */
    DownloadNotifier item(int index, int count) {
        subText = count > 1 ? text(ctx, R.string.ie_dl_item_of, Math.min(index, count), count) : null;
        return this;
    }

    DownloadNotifier cancelWith(PendingIntent action) {
        cancel = action;
        return this;
    }

    String title() { return title; }

    /** Posts and answers the Connecting… notification, the one a foreground service starts with. */
    Notification connecting() {
        lastPhase = null;
        Notification notification = progress(text(ctx, R.string.ie_dl_connecting), 0, true);
        post(progressId, notification);
        return notification;
    }

    /** The progress notification as it shows now, for a foreground service started again. */
    Notification current() {
        Notification notification = shown;
        return notification != null ? notification : connecting();
    }

    /** The engine's progress, as it comes (often). See {@link DownloadEngine.Progress}. */
    void update(String phase, long done, long total) {
        if (DownloadEngine.PHASE_RETRYING.equals(phase)) {
            push(phase, -1, text(ctx, R.string.ie_dl_retrying, (int) done, (int) total));
            return;
        }
        if (DownloadEngine.PHASE_VERIFYING.equals(phase)) { push(phase, -1, text(ctx, R.string.ie_dl_checking)); return; }
        if (DownloadEngine.PHASE_JOINING.equals(phase)) {
            push(phase, total > 0 ? percent(done, total) : -1, text(ctx, R.string.ie_dl_joining));
            return;
        }
        boolean sound = DownloadEngine.PHASE_AUDIO.equals(phase);
        String line;
        int pct = -1;
        if (done <= 0) line = text(ctx, R.string.ie_dl_connecting);
        else if (total > 0) {
            pct = percent(done, total);
            line = size(done) + " / " + size(total) + " · " + NumberFormat.getPercentInstance().format(pct / 100.0);
        } else line = text(ctx, R.string.ie_dl_downloaded, size(done));
        if (sound) line = text(ctx, R.string.ie_dl_sound, line);
        push(phase + (done <= 0 ? ":start" : ""), pct, line);
    }

    /** A step with no count: one of the ie_dl_* phase strings. */
    void step(int textRes) {
        push("step:" + textRes, -1, text(ctx, textRes));
    }

    /** The file is saved; tapping the notice opens it when there's a [uri] to open. */
    void saved(Uri uri, String mime) {
        PendingIntent open = openFile(ctx, uri, mime, resultId);
        Notification.Builder b = builder(ctx).setContentTitle(title)
                .setContentText(text(ctx, open != null ? R.string.ie_dl_saved_tap : R.string.ie_dl_saved))
                .setAutoCancel(true).setCategory(Notification.CATEGORY_STATUS);
        if (open != null) b.setContentIntent(open);
        finish(b.build());
    }

    /**
     * The save failed for [reason] (plain words, see {@link #reason}). [retry] tries the same
     * again, [lower] (or null) with a lower quality allowed.
     */
    void failed(String reason, PendingIntent retry, PendingIntent lower) {
        String line = retry != null ? text(ctx, R.string.ie_dl_failed_retry, reason)
                : text(ctx, R.string.ig_toast_download_failed, reason);
        Notification.Builder b = builder(ctx).setContentTitle(title).setContentText(line)
                .setStyle(new Notification.BigTextStyle().bigText(line))
                .setAutoCancel(true).setCategory(Notification.CATEGORY_ERROR);
        if (retry != null) {
            b.addAction(new Notification.Action.Builder(null, text(ctx, R.string.ie_dl_retry), retry).build());
            b.setContentIntent(retry);
        }
        if (lower != null)
            b.addAction(new Notification.Action.Builder(null, text(ctx, R.string.ie_download_retry_lower), lower).build());
        finish(b.build());
    }

    /** The person cancelled: no notice is left. */
    void cancelled() {
        try {
            if (nm != null) {
                nm.cancel(tag(ctx), resultId);
                if (progressId != resultId) nm.cancel(tag(ctx), progressId);
            }
        } catch (RuntimeException ignored) { }
    }

    /** One notice for the end of a run of several: [saved] of [count], opening [open] (or nothing). */
    static void summary(Context ctx, int id, int saved, int count, PendingIntent open) {
        Notification.Builder b = builder(ctx).setContentTitle(text(ctx, R.string.ie_dl_batch_title))
                .setContentText(text(ctx, R.string.ie_dl_batch_saved, saved, count))
                .setAutoCancel(true).setCategory(Notification.CATEGORY_STATUS);
        if (open != null) b.setContentIntent(open);
        post(ctx, id, b.build());
    }

    // ── What is being saved ───────────────────────────────────────────────────

    /**
     * "Reel by @user", "Story by @user" and so on, from the file name the save was given
     * ({@code <owner>_<type>_<id>…}, see FeedVideoDownloadHook.buildFilename) and its type.
     */
    static String title(Context ctx, String filename, String owner, String mime) {
        String name = filename == null ? "" : filename;
        String who = owner == null ? "" : owner.trim();
        if (who.startsWith("@")) who = who.substring(1);
        String type = typeOf(name, who);
        boolean audio = (mime != null && mime.startsWith("audio/")) || name.endsWith(".m4a") || type.endsWith("audio")
                || type.equals("post_music");
        boolean video = mime != null ? mime.startsWith("video/") : name.endsWith(".mp4");
        boolean known = !who.isEmpty() && !who.equalsIgnoreCase("unknown");
        if (!known) return text(ctx, audio ? R.string.ie_dl_title_audio_plain
                : video ? R.string.ie_dl_title_video_plain : R.string.ie_dl_title_photo_plain);
        if (audio && !type.equals("voice")) return text(ctx, R.string.ie_dl_title_audio, who);
        switch (type) {
            case "reel": return text(ctx, R.string.ie_dl_title_reel, who);
            case "story": return text(ctx, R.string.ie_dl_title_story, who);
            case "highlight": return text(ctx, R.string.ie_dl_title_highlight, who);
            case "post": return text(ctx, R.string.ie_dl_title_post, who);
            case "profile": return text(ctx, R.string.ie_dl_title_profile, who);
            case "dm": case "voice": case "sticker": return text(ctx, R.string.ie_dl_title_message, who);
            default: return text(ctx, video ? R.string.ie_dl_title_video : R.string.ie_dl_title_photo, who);
        }
    }

    /** The type word of a file name made by buildFilename, or "" when it isn't one. */
    static String typeOf(String filename, String owner) {
        String rest = filename;
        if (!owner.isEmpty()) {
            String segment = DownloadFiles.segment(owner, 64);
            if (segment != null && filename.startsWith(segment + "_")) rest = filename.substring(segment.length() + 1);
        }
        String lower = rest.toLowerCase(Locale.ROOT);
        for (String type : new String[]{"post_music", "post_audio", "reel_audio", "story_audio"})
            if (lower.startsWith(type + "_")) return type;
        int cut = lower.indexOf('_');
        return cut > 0 ? lower.substring(0, cut) : "";
    }

    /**
     * What to tell the person about a failure, in plain words: "the connection timed out" rather
     * than the exception. Anything with no plain wording keeps the engine's message.
     */
    static String reason(Context ctx, Throwable error, boolean cancelled, String otherwise) {
        if (cancelled) return text(ctx, R.string.ie_download_cancelled);
        if (error instanceof DownloadEngine.Failure failure) {
            if (failure.problem != null) return problem(ctx, failure.problem);
            switch (failure.status) {
                case "EXPIRED": return text(ctx, R.string.ie_dl_err_expired);
                case "STORAGE": return text(ctx, R.string.ie_dl_err_storage);
                case "TOO_LARGE": return text(ctx, R.string.ie_dl_err_too_large);
                case "CANCELLED": return text(ctx, R.string.ie_download_cancelled);
                default: return failure.getMessage();
            }
        }
        return otherwise;
    }

    static String problem(Context ctx, FetchRetry.Problem problem) {
        switch (problem) {
            case TIMEOUT: return text(ctx, R.string.ie_dl_err_timeout);
            case OFFLINE: return text(ctx, R.string.ie_dl_err_offline);
            case SERVER: return text(ctx, R.string.ie_dl_err_server);
            default: return text(ctx, R.string.ie_dl_err_lost);
        }
    }

    /** Whether another try of the same could work: not after a refused signature or a cancel. */
    static boolean worthRetrying(Throwable error, boolean cancelled) {
        if (cancelled) return false;
        return !(error instanceof DownloadEngine.Failure failure)
                || !(failure.status.equals("EXPIRED") || failure.status.equals("CANCELLED"));
    }

    // ── Building and posting ──────────────────────────────────────────────────

    private void push(String phase, int pct, String line) {
        long now = System.currentTimeMillis();
        // A new phase shows at once; the same one at most every INTERVAL_MS, and not at all unchanged.
        if (phase.equals(lastPhase) && (line.equals(lastLine) || now - lastMs < INTERVAL_MS)) return;
        lastPhase = phase;
        lastLine = line;
        lastMs = now;
        post(progressId, progress(line, Math.max(0, pct), pct < 0));
    }

    private Notification progress(String line, int pct, boolean indeterminate) {
        Notification.Builder b = builder(ctx).setContentTitle(title).setContentText(line)
                .setProgress(100, pct, indeterminate).setOngoing(true).setOnlyAlertOnce(true)
                .setShowWhen(false).setCategory(Notification.CATEGORY_PROGRESS);
        if (subText != null) b.setSubText(subText);
        if (cancel != null)
            b.addAction(new Notification.Action.Builder(null, ctx.getString(android.R.string.cancel), cancel).build());
        return shown = b.build();
    }

    private void finish(Notification notification) {
        if (progressId != resultId) {
            try { if (nm != null) nm.cancel(tag(ctx), progressId); } catch (RuntimeException ignored) { }
        }
        post(resultId, notification);
    }

    private void post(int id, Notification notification) {
        post(ctx, id, notification);
    }

    private static void post(Context ctx, int id, Notification notification) {
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            // Without the notification permission this does nothing; the toasts still say how it went.
            if (nm != null) nm.notify(tag(ctx), id, notification);
        } catch (RuntimeException ignored) { }
    }

    private static String tag(Context ctx) {
        return CommonUtils.MY_PACKAGE_NAME.equals(ctx.getPackageName()) ? null : HOST_TAG;
    }

    private static Notification.Builder builder(Context ctx) {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(ctx, CHANNEL) : new Notification.Builder(ctx);
        Icon icon = smallIcon(ctx);
        if (icon != null) b.setSmallIcon(icon);
        else b.setSmallIcon(android.R.drawable.stat_sys_download);
        return b;
    }

    /** Opens the saved file in the phone's viewer, or null when there's nothing to open. */
    static PendingIntent openFile(Context ctx, Uri uri, String mime, int requestCode) {
        if (uri == null || mime == null || !"content".equals(uri.getScheme())) return null;
        Intent view = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        return PendingIntent.getActivity(ctx, requestCode, view,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static void ensureChannel(Context ctx) {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            NotificationChannel channel = new NotificationChannel(CHANNEL,
                    text(ctx, R.string.module_download_channel_name), NotificationManager.IMPORTANCE_LOW);
            channel.setDescription(text(ctx, R.string.ie_dl_channel_desc));
            channel.setSound(null, null);
            channel.setShowBadge(false);
            // Creating an existing channel again only updates its name and description.
            nm.createNotificationChannel(channel);
        } catch (RuntimeException ignored) { }
    }

    private static volatile Bitmap hostIcon;

    /**
     * The app's logo. In the companion it's the app's own resource; inside Instagram that id
     * means nothing to the system, so the module's drawable is drawn into a bitmap once.
     */
    private static Icon smallIcon(Context ctx) {
        try {
            if (CommonUtils.MY_PACKAGE_NAME.equals(ctx.getPackageName()))
                return Icon.createWithResource(ctx, R.drawable.ic_logo);
            Bitmap bitmap = hostIcon;
            if (bitmap == null) {
                Drawable logo = I18n.moduleResources(ctx).getDrawable(R.drawable.ic_logo, null);
                int size = Math.max(24, Math.round(24 * ctx.getResources().getDisplayMetrics().density));
                bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
                logo.setBounds(0, 0, size, size);
                logo.draw(new Canvas(bitmap));
                hostIcon = bitmap;
            }
            return Icon.createWithBitmap(bitmap);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private String size(long bytes) {
        return Formatter.formatShortFileSize(ctx, bytes);
    }

    static int percent(long done, long total) {
        return total <= 0 ? 0 : (int) Math.max(0, Math.min(100, done * 100 / total));
    }

    /** The module's strings, in the companion directly and inside Instagram through I18n. */
    static String text(Context ctx, int id, Object... args) {
        if (CommonUtils.MY_PACKAGE_NAME.equals(ctx.getPackageName()))
            return args.length == 0 ? ctx.getString(id) : ctx.getString(id, args);
        return I18n.t(ctx, id, args);
    }

    /**
     * The jobs of one run of a queue, so each shows "2 of 5" and a run of several ends with one
     * summary rather than a notice per file.
     */
    static final class Run {
        private int queued, finished, saved;
        private Uri lastUri;
        private String lastMime;

        synchronized void enqueue() {
            if (queued == 0) { lastUri = null; lastMime = null; }
            queued++;
        }

        /** How many jobs this run has so far. */
        synchronized int count() { return queued; }

        /** The place of the job that starts now. */
        synchronized int index() { return finished + 1; }

        synchronized boolean batch() { return queued > 1; }

        /**
         * A job ended. Answers {saved, count} when it was the last of a run of several, which
         * then wants its summary, else null. The run starts over once all its jobs ended.
         */
        synchronized int[] end(boolean ok, Uri uri, String mime) {
            finished++;
            if (ok) {
                saved++;
                if (uri != null) { lastUri = uri; lastMime = mime; }
            }
            if (finished < queued) return null;
            int[] summary = queued > 1 ? new int[]{saved, queued} : null;
            queued = finished = saved = 0;
            return summary;
        }

        synchronized Uri lastUri() { return lastUri; }

        synchronized String lastMime() { return lastMime; }
    }
}
