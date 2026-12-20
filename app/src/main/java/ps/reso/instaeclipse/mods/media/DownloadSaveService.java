package ps.reso.instaeclipse.mods.media;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.widget.Toast;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.BuildConfig;
import ps.reso.instaeclipse.utils.log.ModuleLog;
import ps.reso.instaeclipse.utils.log.Logging;
import ps.reso.instaeclipse.utils.download.DownloadEngine;
import ps.reso.instaeclipse.utils.download.DownloadRequest;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import androidx.documentfile.provider.DocumentFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Foreground service that runs in the companion-app process and saves downloaded media
 * to a SAF (Storage Access Framework) folder.
 *
 * <p>The companion app holds the persistable SAF permission for folders picked via
 * FeaturesFragment.  The Xposed module (running in Instagram's process) cannot use
 * that permission directly, so it forwards the CDN URL(s) to this service as plain
 * string extras.  The service downloads the media itself - no file-descriptor passing
 * across different UIDs is required.
 *
 * <p>For video+audio-separate streams the service also handles the merge step locally.
 * Download progress is reported via a live-updating foreground notification.
 */
public class DownloadSaveService extends Service {

    static final String EXTRA_REQUEST = "selectedDownloadRequest";
    private static final String ACTION_CANCEL = BuildConfig.APPLICATION_ID + ".CANCEL_DOWNLOAD";
    private static final String EXTRA_RETRY_OF = "ie_retry_of";
    private final ExecutorService jobs = Executors.newSingleThreadExecutor();
    private final Map<Integer, DownloadEngine.Cancellation> cancellations = new ConcurrentHashMap<>();
    private final Map<Integer, String> jobTokens = new ConcurrentHashMap<>();
    private volatile int activeJobId;
    private int latestStartId;

    private static final int    NOTIF_ID    = 0x49455344; // "IESD" - ongoing progress (foreground)
    private static final int    SUMMARY_ID  = 0x49455346; // end of a run of several
    private static final String CACHE_PREFS = "instaeclipse_cache";

    /** The notification of the job running now. Jobs run one at a time. */
    private volatile DownloadNotifier active;
    /** The jobs queued since the queue was last empty, for "2 of 5" and the run's summary. */
    private final DownloadNotifier.Run run = new DownloadNotifier.Run();

    private static final class SavedMedia {
        final Uri uri;
        final String filename;
        final String mimeType;

        SavedMedia(Uri uri, String filename, String mimeType) {
            this.uri = uri;
            this.filename = filename;
            this.mimeType = mimeType;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        Logging.init(this, "instaeclipse_companion.log");
        // Directory walk + deletes off the main thread; cleanupOrphans is synchronized and skips
        // ACTIVE sessions, so running it behind queued jobs cannot delete a live frame session.
        final File cacheDir = getCacheDir();
        jobs.submit(() -> {
            if (!FrameSessionCache.cleanupOrphans(cacheDir))
                ModuleLog.line("(InstaEclipse | Frame) Startup cache cleanup incomplete");
        });
        DownloadNotifier.ensureChannel(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        latestStartId = startId;
        if (intent != null && ACTION_CANCEL.equals(intent.getAction())) {
            int jobId = intent.getIntExtra("jobId", -1);
            DownloadEngine.Cancellation token = cancellations.get(jobId);
            String expectedToken = jobTokens.get(jobId);
            if (token != null && expectedToken != null
                    && expectedToken.equals(intent.getStringExtra("jobToken"))) token.cancel();
            if (cancellations.isEmpty()) stopSelfResult(latestStartId);
            return START_NOT_STICKY;
        }
        if (!enterForeground()) {
            // Android 12+ refuses the start (background restriction) and Android 15+ refuses it
            // once the daily dataSync budget is spent. Without this catch the whole companion
            // process crashed; now the request fails visibly instead.
            showToast(getString(R.string.ie_download_fgs_blocked));
            if (cancellations.isEmpty()) stopSelfResult(latestStartId);
            return START_NOT_STICKY;
        }

        if (intent == null) { if (cancellations.isEmpty()) stopSelfResult(latestStartId); return START_NOT_STICKY; }
        int retried = intent.getIntExtra(EXTRA_RETRY_OF, 0);
        if (retried != 0) {
            // Retry from a failure notice: that notice goes, the new try shows its own.
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(retried);
        }

        if (intent.getStringExtra("chatExportSubdir") != null) {
            handleChatExport(intent, startId);
            return START_NOT_STICKY;
        }
        DownloadRequest request = null;
        try {
            if (intent.hasExtra(EXTRA_REQUEST)) request = DownloadRequest.fromJson(intent.getStringExtra(EXTRA_REQUEST));
        } catch (RuntimeException invalid) {
            showToast(getString(R.string.ig_toast_download_failed, "Invalid selected media request"));
            if (cancellations.isEmpty()) stopSelfResult(latestStartId);
            return START_NOT_STICKY;
        }

        String url       = intent.getStringExtra("url");
        String audioUrl  = intent.getStringExtra("audioUrl"); // null → single-stream
        String filename  = intent.getStringExtra("filename");
        String mimeType  = intent.getStringExtra("mimeType");
        String username  = intent.getStringExtra("username");
        final String fallbackUrl = intent.getStringExtra("fallbackUrl");
        final boolean extractAudio = intent.getBooleanExtra("extractAudio", false);
        final long trimStartMs = intent.getLongExtra("trimStartMs", 0);
        final long trimDurationMs = intent.getLongExtra("trimDurationMs", -1);

        if (request == null && (url == null || filename == null)) {
            if (cancellations.isEmpty()) stopSelfResult(latestStartId);
            return START_NOT_STICKY;
        }

        SharedPreferences cache = ps.reso.instaeclipse.utils.core.CommonUtils.companionCache(this);
        String saveUri          = cache.getString("downloaderCustomUri", "");
        boolean usernameFolder  = cache.getBoolean("downloaderUsernameFolder", false);

        if (saveUri.isEmpty() || !hasPersistedWriteGrant(saveUri)) {
            // Also covers a folder restored from a backup / device transfer (the URI string is
            // restored, the SAF grant is not) and a grant revoked in system settings.
            showToast(getString(R.string.ig_toast_no_download_folder));
            if (cancellations.isEmpty()) stopSelfResult(latestStartId);
            return START_NOT_STICKY;
        }

        final int    sid    = startId;
        final String fUrl   = url, fAudio = audioUrl, fFile = filename;
        final String fMime  = mimeType, fUser = username, fSave = saveUri;
        final boolean fUF   = usernameFolder;
        final DownloadRequest captured = request;
        final Intent original = intent;
        final DownloadEngine.Cancellation cancellation = new DownloadEngine.Cancellation();
        final String jobToken = UUID.randomUUID().toString();
        final int notificationId = jobToken.hashCode();
        cancellations.put(sid, cancellation);
        jobTokens.put(sid, jobToken);
        run.enqueue();

        jobs.submit(() -> {
            activeJobId = sid;
            final DownloadNotifier note = new DownloadNotifier(this, NOTIF_ID, notificationId,
                    captured != null ? DownloadNotifier.title(this, captured.filename, captured.owner, null)
                            : DownloadNotifier.title(this, fFile, fUser, extractAudio ? "audio/mp4" : fMime))
                    .item(run.index(), run.count()).cancelWith(cancelIntent(sid, jobToken));
            active = note;
            note.connecting();
            boolean ok = false;
            Uri savedUri = null;
            String savedMime = null;
            try {
                DownloadFiles.check(cancellation);
                if (captured != null) {
                    try (DownloadEngine.Result result = DownloadEngine.execute(this, captured, cancellation,
                            note::update)) {
                        note.step(R.string.ie_dl_saving);
                        savedUri = writeViaSaf(result.file, captured.filename, result.mime,
                                fSave, captured.owner, fUF, cancellation);
                        savedMime = result.mime;
                        ok = true;
                        // The toast gets the short form ("1080p video"); the details stay in the log.
                        showToast(getString(result.lowerFallback ? R.string.ie_download_fallback_used
                                : R.string.ie_download_verified, shortSummary(result)));
                        ModuleLog.line("(InstaEclipse | Download) SAF published " + result.summary);
                    }
                    return;
                }
                SavedMedia saved;
                if (extractAudio) {
                    saved = downloadExtractAudioAndSave(fUrl, fFile, fSave, fUser, fUF, trimStartMs, trimDurationMs);
                } else if (fallbackUrl != null) {
                    try {
                        saved = fAudio != null ? downloadMergeAndSave(fUrl, fAudio, fFile, fMime, fSave, fUser, fUF)
                                : downloadAndSave(fUrl, fFile, fMime, fSave, fUser, fUF);
                    } catch (Exception failedUpgrade) {
                        DownloadFiles.check(cancellation);
                        ModuleLog.line("(InstaEclipse | DL) Original DASH failed; using captured progressive fallback");
                        saved = downloadAndSave(fallbackUrl, fFile, fMime, fSave, fUser, fUF);
                        showToast(getString(R.string.ie_download_original_fell_back, shortName(saved.filename)));
                    }
                } else {
                    saved = fAudio != null ? downloadMergeAndSave(fUrl, fAudio, fFile, fMime, fSave, fUser, fUF)
                            : downloadAndSave(fUrl, fFile, fMime, fSave, fUser, fUF);
                }
                savedUri = saved.uri;
                savedMime = saved.mimeType;
                ok = true;
                showToast(getString(R.string.ig_toast_file_saved, shortName(saved.filename)));
                ModuleLog.line("(InstaEclipse | Download) SAF published type=" + saved.mimeType);
            } catch (Throwable e) {
                boolean cancelled = cancellation.isCancelled();
                String reason = DownloadNotifier.reason(this, e, cancelled, "Could not save download");
                DownloadRequest lower = captured != null && !captured.options.allowFallback
                        && e instanceof DownloadEngine.Failure failure && failure.canOfferFallback
                        && !cancelled ? new DownloadRequest(captured.mediaId, captured.owner, captured.filename, captured.manifest, captured.direct, new DownloadRequest.Options(captured.options.maxShortSide, captured.options.compatibility, true, captured.options.originalSelection), captured.audio) : null;
                PendingIntent retry = DownloadNotifier.worthRetrying(e, cancelled)
                        ? retryIntent(notificationId, notificationId, captured != null ? requestIntent(captured) : legacyIntent(original)) : null;
                if (cancelled) note.cancelled();
                else note.failed(reason, retry, lower == null ? null : retryIntent(notificationId + 1, notificationId, requestIntent(lower)));
                showToast(getString(retry != null ? R.string.ie_dl_failed_retry : R.string.ig_toast_download_failed, reason));
                if (!cancelled) indexFailure(captured, original, reason);
                String diagnostic = e instanceof DownloadEngine.Failure failure
                        && !failure.diagnostic.isEmpty() ? " " + failure.diagnostic : "";
                ModuleLog.line("(InstaEclipse | Download) " + (cancelled ? "cancelled" : "failed")
                        + " fallbackAvailable=" + (lower != null) + diagnostic);
            } finally {
                // One file alone gets its own notice; a run of several gets one at its end.
                boolean batch = run.batch();
                int[] summary = run.end(ok, savedUri, savedMime);
                if (ok && !batch) note.saved(savedUri, savedMime);
                if (summary != null) DownloadNotifier.summary(this, SUMMARY_ID, summary[0], summary[1], mediaCenter());
                active = null;
                Logging.flush();
                cancellations.remove(sid);
                jobTokens.remove(sid);
                activeJobId = 0;
                new Handler(Looper.getMainLooper()).post(() -> {
                    if (cancellations.isEmpty()) stopSelfResult(latestStartId);
                });
            }
        });

        return START_NOT_STICKY;
    }

    /** A failed download goes to the Media Center's Failed list, with what Retry needs while its links work. */
    private void indexFailure(DownloadRequest request, Intent intent, String reason) {
        try {
            long now = System.currentTimeMillis();
            if (request != null) {
                java.util.List<String> urls = new java.util.ArrayList<>();
                for (DownloadRequest.Rendition r : request.direct) urls.add(r.url);
                ps.reso.instaeclipse.mediacenter.MediaIndex.failed(this, request.filename, request.owner, reason,
                        ps.reso.instaeclipse.mediacenter.MediaRetry.ofRequest(request.toJson()),
                        ps.reso.instaeclipse.mediacenter.MediaRetry.until(now, urls.toArray(new String[0])));
            } else if (intent != null) {
                ps.reso.instaeclipse.mediacenter.MediaIndex.failed(this, intent.getStringExtra("filename"),
                        intent.getStringExtra("username"), reason,
                        ps.reso.instaeclipse.mediacenter.MediaRetry.ofExtras(intent),
                        ps.reso.instaeclipse.mediacenter.MediaRetry.until(now, intent.getStringExtra("url"),
                                intent.getStringExtra("audioUrl")));
            }
        } catch (Throwable ignored) { }
    }

    // ── Download helpers ──────────────────────────────────────────────────────

    private SavedMedia downloadAndSave(String url, String filename, String mimeType,
                                       String saveUri, String username, boolean usernameFolder)
            throws Exception {
        File tmp = File.createTempFile("ie_dl_", ".bin", getCacheDir());
        try {
            String responseType = downloadToFile(url, tmp, mimeType, this::progress);
            MediaTypeDetector.Result detected = MediaTypeDetector.verified(responseType, filename);
            ModuleLog.line("(InstaEclipse | DL | Type) detected=" + detected.kind);
            step(R.string.ie_dl_saving);
            Uri uri = writeViaSaf(tmp, detected.filename, detected.mimeType,
                    saveUri, username, usernameFolder);
            return new SavedMedia(uri, detected.filename, detected.mimeType);
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    private SavedMedia downloadMergeAndSave(String videoUrl, String audioUrl, String filename,
                                            String mimeType, String saveUri,
                                            String username, boolean usernameFolder)
            throws Exception {
        File cacheDir = getCacheDir();
        long ts = System.currentTimeMillis();
        File tv  = new File(cacheDir, "ie_sv_" + ts + ".mp4");
        File ta  = new File(cacheDir, "ie_sa_" + ts + ".mp4");
        File out = new File(cacheDir, "ie_sm_" + ts + ".mp4");
        try {
            downloadToFile(videoUrl, tv, "video/mp4", this::progress);
            // The sound track shows as such ("Sound: 1.1 MB / 2.0 MB · 55%").
            downloadToFile(audioUrl, ta, "audio/mp4", (phase, done, total) -> progress(
                    DownloadEngine.PHASE_RETRYING.equals(phase) ? phase : DownloadEngine.PHASE_AUDIO, done, total));
            progress(DownloadEngine.PHASE_JOINING, 0, -1);
            // Engine join: Mp4Join for VP9/AV1 (MediaMuxer can't write them to MP4), interleaved
            // native mux with rotation otherwise; both sources and the output are inspected.
            DownloadEngine.joinVerified(tv, ta, out, cancellations.get(activeJobId));

            step(R.string.ie_dl_saving);
            String corrected = MediaTypeDetector.withCorrectExtension(
                    filename, MediaTypeDetector.Kind.VIDEO);
            Uri uri = writeViaSaf(out, corrected, "video/mp4",
                    saveUri, username, usernameFolder);
            return new SavedMedia(uri, corrected, "video/mp4");
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tv.delete();
            //noinspection ResultOfMethodCallIgnored
            ta.delete();
            //noinspection ResultOfMethodCallIgnored
            out.delete();
        }
    }

    /** Downloads a video and saves only its audio track as .m4a (AAC copied as-is, no re-encode). */
    private SavedMedia downloadExtractAudioAndSave(String videoUrl, String filename, String saveUri,
                                                   String username, boolean usernameFolder,
                                                   long trimStartMs, long trimDurationMs)
            throws Exception {
        File cacheDir = getCacheDir();
        long ts = System.currentTimeMillis();
        File tv  = new File(cacheDir, "ie_xv_" + ts + ".mp4");
        File out = new File(cacheDir, "ie_xa_" + ts + ".m4a");
        try {
            DownloadEngine.fetchAudioSource(this, videoUrl, tv, cancellations.get(activeJobId), (phase, done, total) -> progress(
                    DownloadEngine.PHASE_RETRYING.equals(phase) ? phase : DownloadEngine.PHASE_AUDIO, done, total));
            step(R.string.ie_dl_saving);
            extractAudioTrack(tv.getAbsolutePath(), out.getAbsolutePath(),
                    trimStartMs * 1000, trimDurationMs > 0 ? trimDurationMs * 1000 : -1);
            String name = filename.replaceAll("\\.(mp4|m4a)$", "") + ".m4a";
            Uri uri = writeViaSaf(out, name, "audio/mp4", saveUri, username, usernameFolder);
            return new SavedMedia(uri, name, "audio/mp4");
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tv.delete();
            //noinspection ResultOfMethodCallIgnored
            out.delete();
        }
    }

    /** Copies the audio track of {@code videoPath} into an audio-only MP4 (.m4a) at {@code outPath}. */
    static void extractAudioTrack(String videoPath, String outPath) throws Exception {
        extractAudioTrack(videoPath, outPath, 0, -1);
    }

    /**
     * Same, keeping only {@code durationUs} of audio from {@code startUs} (re-timed to start at 0);
     * a duration of -1 keeps the rest of the track. Samples are copied, never re-encoded.
     */
    static void extractAudioTrack(String videoPath, String outPath, long startUs, long durationUs)
            throws Exception {
        MediaExtractor ex = new MediaExtractor();
        MediaMuxer mux = null;
        try {
            ex.setDataSource(videoPath);
            int ai = selectTrack(ex, "audio/");
            if (ai < 0) throw new Exception("This video has no audio track");
            mux = new MediaMuxer(outPath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            MediaFormat format = ex.getTrackFormat(ai);
            int ao = mux.addTrack(format);
            mux.start();
            if (copyTrackRange(ex, mux, ao, format, startUs, durationUs) == 0)
                throw new Exception("The selected audio range is empty");
            mux.stop();
        } finally {
            ex.release();
            if (mux != null) mux.release();
        }
    }

    private static int selectTrack(MediaExtractor ex, String mime) {
        for (int i = 0; i < ex.getTrackCount(); i++) {
            String m = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
            if (m != null && m.startsWith(mime)) { ex.selectTrack(i); return i; }
        }
        return -1;
    }

    /** @return the number of samples written */
    private static int copyTrackRange(MediaExtractor ex, MediaMuxer mux, int outTrack, MediaFormat format,
                                      long startUs, long durationUs) {
        int declared = format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)
                ? format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) : 0;
        ByteBuffer buf = ByteBuffer.allocate(Math.max(1024 * 1024, Math.min(declared, 64 * 1024 * 1024)));
        int written = 0;
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        long end = durationUs > 0 ? startUs + durationUs : Long.MAX_VALUE;
        ex.seekTo(Math.max(0, startUs), MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
        while (true) {
            int sz = ex.readSampleData(buf, 0);
            if (sz < 0) break;
            long t = ex.getSampleTime();
            if (t > end) break;
            if (t >= startUs) {
                info.offset = 0;
                info.size = sz;
                info.presentationTimeUs = t - startUs;
                info.flags = LegacyMediaSave.muxerFlags(ex.getSampleFlags());
                mux.writeSampleData(outTrack, buf, info);
                written++;
            }
            ex.advance();
        }
        return written;
    }

    // ── SAF write ────────────────────────────────────────────────────────────

    private Uri writeViaSaf(File src, String filename, String mimeType,
                             String saveUri, String username, boolean usernameFolder)
            throws Exception {
        return writeViaSaf(src, filename, mimeType, saveUri, username, usernameFolder,
                cancellations.get(activeJobId));
    }

    private Uri writeViaSaf(File src, String filename, String mimeType,
            String saveUri, String username, boolean usernameFolder,
            DownloadEngine.Cancellation cancellation) throws Exception {
        return DownloadPublisher.saveToSaf(this, src, filename, mimeType, saveUri,
                username, usernameFolder, cancellation);
    }

    // ── Chat export (HTML + media batch into a nested subfolder) ───────────────

    private void handleChatExport(Intent intent, int startId) {
        final String subdir       = DownloadRequestValidator.sanitizeSubdir(intent.getStringExtra("chatExportSubdir"));
        final String htmlFilename = DownloadRequestValidator.sanitizeFileName(intent.getStringExtra("htmlFilename"), null);
        final String htmlB64      = intent.getStringExtra("htmlB64");
        final String[] urls  = intent.getStringArrayExtra("mediaUrls");
        final String[] names = intent.getStringArrayExtra("mediaNames");
        if (names != null) {
            for (int i = 0; i < names.length; i++) {
                names[i] = DownloadRequestValidator.sanitizeFileName(names[i], "media_" + (i + 1));
            }
        }
        final String[] mimes = intent.getStringArrayExtra("mediaMimes");
        final int messageCount = intent.getIntExtra("messageCount", 0);

        SharedPreferences cache = ps.reso.instaeclipse.utils.core.CommonUtils.companionCache(this);
        String saveUri = cache.getString("downloaderCustomUri", "");
        if (saveUri.isEmpty()) saveUri = intent.getStringExtra("saveUri");
        final String fSave = saveUri;
        if (fSave == null || fSave.isEmpty()) {
            showToast(getString(R.string.ig_toast_no_download_folder));
            if (cancellations.isEmpty()) stopSelfResult(latestStartId);
            return;
        }

        final DownloadEngine.Cancellation cancellation = new DownloadEngine.Cancellation();
        cancellations.put(startId, cancellation);
        String jobToken = UUID.randomUUID().toString();
        jobTokens.put(startId, jobToken);
        final int notificationId = jobToken.hashCode();
        jobs.submit(() -> {
            activeJobId = startId;
            DownloadNotifier note = new DownloadNotifier(this, NOTIF_ID, notificationId, getString(R.string.ig_chat_export))
                    .cancelWith(cancelIntent(startId, jobToken));
            active = note;
            note.connecting();
            int saved = 0;
            java.util.List<String> missing = new java.util.ArrayList<>();
            int total = urls != null ? urls.length : 0;
            try {
                DocumentFile dir = resolveNestedDir(fSave, subdir);
                // The HTML references media by bare filename (src="0001_photo.jpg"). That only
                // resolves when the page is opened with file:// access - but file managers open it
                // through a content:// URI, where sibling files can't be reached. So as each media is
                // downloaded (and saved to the folder), inline it into the HTML as a base64 data URI,
                // making the page self-contained and render everywhere. Oversized media (large videos)
                // are left as a file reference to keep the HTML openable.
                StringBuilder html = (htmlB64 != null)
                        ? new StringBuilder(new String(android.util.Base64.decode(htmlB64, android.util.Base64.DEFAULT), java.nio.charset.StandardCharsets.UTF_8))
                        : null;
                long inlined = 0;
                final long INLINE_EACH_MAX  = 16L * 1024 * 1024; // skip inlining a single file over 16 MB
                final long INLINE_TOTAL_MAX = 48L * 1024 * 1024; // keep the whole HTML openable
                for (int i = 0; i < total; i++) {
                    DownloadFiles.check(cancellation);
                    note.item(i + 1, total).update(DownloadEngine.PHASE_MEDIA, 0, -1);
                    File tmp = File.createTempFile("ie_cm_", ".bin", getCacheDir());
                    try {
                        downloadToFile(urls[i], tmp, mimes[i], note::update);
                        long len = tmp.length();
                        if (len > 0) {
                            writeFileToDir(dir, tmp, names[i], mimes[i]);
                            saved++;
                            if (html != null && len <= INLINE_EACH_MAX && inlined + len <= INLINE_TOTAL_MAX) {
                                String token = "src=\"" + names[i] + "\"";
                                int idx = html.indexOf(token);
                                if (idx >= 0) {
                                    String dataUri = "src=\"data:" + mimes[i] + ";base64,"
                                            + android.util.Base64.encodeToString(readAll(tmp), android.util.Base64.NO_WRAP) + "\"";
                                    html.replace(idx, idx + token.length(), dataUri);
                                    inlined += len;
                                }
                            }
                        } else missing.add(names[i]);
                    } catch (Throwable failed) {
                        DownloadFiles.check(cancellation);
                        missing.add(names[i]);
                    } finally { //noinspection ResultOfMethodCallIgnored
                        tmp.delete(); }
                }
                Uri htmlUri = null;
                if (html != null && htmlFilename != null) {
                    note.item(0, 0).step(R.string.ie_dl_saving);
                    File htmp = File.createTempFile("ie_html_", ".html", getCacheDir());
                    try {
                        try (FileOutputStream fo = new FileOutputStream(htmp)) {
                            fo.write(ps.reso.instaeclipse.utils.text.ExportMedia.markMissing(html.toString(), missing,
                                    getString(R.string.ig_export_media_missing)).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                        }
                        htmlUri = writeFileToDir(dir, htmp, htmlFilename, "text/html");
                    } finally { //noinspection ResultOfMethodCallIgnored
                        htmp.delete(); }
                }
                final int fSaved = saved;
                DownloadFiles.check(cancellation);
                ModuleLog.line("(InstaEclipse | Export | Service) saved media=" + fSaved + "/" + total);
                String done = missing.isEmpty() ? getString(R.string.ig_export_media_saved, fSaved, subdir)
                        : getString(R.string.ig_export_media_partly, fSaved, missing.size());
                note.saved(htmlUri, "text/html");
                showToast(done);
            } catch (Throwable e) {
                ModuleLog.line("(InstaEclipse | ChatExport | Service) failed type=" + e.getClass().getSimpleName());
                boolean cancelled = cancellation.isCancelled();
                if (cancelled) note.cancelled();
                else note.failed(DownloadNotifier.reason(this, e, false, "Export failed"), null, null);
                showToast(getString(R.string.ig_toast_download_failed,
                        DownloadNotifier.reason(this, e, cancelled, "Export failed")));
            } finally {
                active = null;
                Logging.flush();
                cancellations.remove(startId);
                jobTokens.remove(startId);
                activeJobId = 0;
                new Handler(Looper.getMainLooper()).post(() -> {
                    if (cancellations.isEmpty()) stopSelfResult(latestStartId);
                });
            }
        });
    }

    /** Reads a (small) file fully into memory - used to base64-inline media into the export HTML. */
    private static byte[] readAll(File f) throws Exception {
        try (FileInputStream in = new FileInputStream(f)) {
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream((int) Math.max(1024, f.length()));
            byte[] buf = new byte[32768]; int n;
            while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
            return bos.toByteArray();
        }
    }

    /** Resolves (creating each segment) a nested subfolder like "chats/chat_x" under the SAF tree. */
    private DocumentFile resolveNestedDir(String saveUri, String subPath) throws Exception {
        DocumentFile dir = DocumentFile.fromTreeUri(this, Uri.parse(saveUri));
        if (dir == null || !dir.canWrite()) {
            throw new Exception("SAF folder not writable: was the permission revoked?");
        }
        if (subPath != null) {
            for (String seg : subPath.split("/")) {
                if (seg.isEmpty()) continue;
                DocumentFile sub = dir.findFile(seg);
                if (sub == null || !sub.isDirectory()) sub = dir.createDirectory(seg);
                if (sub == null) throw new Exception("Cannot create folder: " + seg);
                dir = sub;
            }
        }
        return dir;
    }

    /** Writes src into an already-resolved SAF directory, replacing any existing file of that name. */
    private Uri writeFileToDir(DocumentFile dir, File src, String filename, String mimeType)
            throws Exception {
        DocumentFile existing = dir.findFile(filename);
        if (existing != null) //noinspection ResultOfMethodCallIgnored
            existing.delete();
        DocumentFile file = dir.createFile(mimeType != null ? mimeType : "application/octet-stream", filename);
        if (file == null) throw new Exception("SAF createFile returned null: " + filename);
        boolean complete = false;
        try {
            try (OutputStream os = getContentResolver().openOutputStream(file.getUri())) {
                if (os == null) throw new Exception("SAF openOutputStream returned null");
                DownloadFiles.copy(src, os, cancellations.get(activeJobId));
            }
            DownloadFiles.check(cancellations.get(activeJobId));
            complete = true;
            return file.getUri();
        } finally {
            if (!complete) file.delete();
        }
    }

    // ── Network / merge utilities ─────────────────────────────────────────────

    private String downloadToFile(String url, File dest, String mime, DownloadEngine.Progress progress)
            throws Exception {
        return DownloadEngine.fetch(this, url, dest, mime, cancellations.get(activeJobId), progress);
    }
    // ── Notification helpers ──────────────────────────────────────────────────

    /** The running job's progress, to its notification. */
    private void progress(String phase, long done, long total) {
        DownloadNotifier note = active;
        if (note != null) note.update(phase, done, total);
    }

    private void step(int textRes) {
        DownloadNotifier note = active;
        if (note != null) note.step(textRes);
    }

    private PendingIntent cancelIntent(int jobId, String token) {
        Intent cancel = new Intent(this, DownloadSaveService.class).setAction(ACTION_CANCEL)
                .setData(Uri.parse("instaeclipse-download://cancel/" + token))
                .putExtra("jobId", jobId).putExtra("jobToken", token);
        return PendingIntent.getService(this, jobId, cancel,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** Starts [intent] again from the failure notice's Retry. Only this app's own service. */
    private PendingIntent retryIntent(int requestCode, int notice, Intent intent) {
        if (intent == null) return null;
        intent.putExtra(EXTRA_RETRY_OF, notice);
        intent.setData(Uri.parse("instaeclipse-download://retry/" + UUID.randomUUID()));
        return PendingIntent.getForegroundService(this, requestCode, intent,
                PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_IMMUTABLE);
    }

    private Intent requestIntent(DownloadRequest request) {
        return new Intent(this, DownloadSaveService.class).putExtra(EXTRA_REQUEST, request.toJson());
    }

    /** The same save again: the extras it came with (addresses, name, type), never its token. */
    private Intent legacyIntent(Intent original) {
        if (original == null || original.getExtras() == null || original.getStringExtra("url") == null) return null;
        return new Intent(this, DownloadSaveService.class).putExtras(original.getExtras());
    }

    private PendingIntent mediaCenter() {
        Intent open = new Intent(this, ps.reso.instaeclipse.ui.mediacenter.MediaCenterActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return PendingIntent.getActivity(this, SUMMARY_ID, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private void showToast(String msg) {
        // Use application context - service context is invalid after stopSelf() fires
        Context appCtx = getApplicationContext();
        new Handler(Looper.getMainLooper()).post(() ->
                ps.reso.instaeclipse.utils.toast.IeToast.relayFromCompanion(appCtx, msg, Toast.LENGTH_SHORT));
    }

    /** "1080p video" / "photo" / "audio" for the toast. */
    private static String shortSummary(DownloadEngine.Result result) {
        String mime = result.mime == null ? "" : result.mime;
        DownloadEngine.Metadata m = result.metadata;
        if (mime.startsWith("video")) {
            int side = m == null ? 0 : Math.min(m.width, m.height);
            return side > 0 ? side + "p video" : "video";
        }
        if (mime.startsWith("audio")) return "audio";
        if (mime.startsWith("image")) return "photo";
        return "file";
    }

    /** A long file name shortened in the middle, keeping its start and its end: "user_po…1149.mp4". */
    static String shortName(String name) {
        if (name == null || name.length() <= 32) return name;
        return name.substring(0, 16) + "…" + name.substring(name.length() - 14);
    }

    private boolean enterForeground() {
        try {
            DownloadNotifier current = active;
            // A job already running keeps its notification; a new queue starts with Connecting….
            startForeground(NOTIF_ID, current != null ? current.current()
                    : new DownloadNotifier(this, NOTIF_ID, NOTIF_ID,
                            getString(R.string.module_download_channel_name)).connecting());
            return true;
        } catch (RuntimeException refused) { // ForegroundServiceStartNotAllowedException (API 31+)
            ModuleLog.line("(InstaEclipse | Download) foreground start refused: " + refused.getClass().getSimpleName());
            return false;
        }
    }

    /** True when this app still holds a persisted write grant covering the picked SAF tree. */
    private boolean hasPersistedWriteGrant(String saveUri) {
        if (!saveUri.startsWith("content://")) return true; // not a SAF tree; nothing to check
        try {
            Uri wanted = Uri.parse(saveUri);
            for (android.content.UriPermission p : getContentResolver().getPersistedUriPermissions()) {
                if (p.isWritePermission() && wanted.equals(p.getUri())) return true;
            }
            return false;
        } catch (RuntimeException e) {
            return true; // let the write itself report the problem
        }
    }

    /**
     * Android 15+ (API 35): a dataSync foreground service gets ~6h per 24h. When that runs out
     * the system calls this and kills the process with ForegroundServiceDidNotStopInTimeException
     * unless the service stops within seconds. Not annotated @Override so it compiles against
     * compileSdk 34; the framework still dispatches to it on API 35+.
     */
    public void onTimeout(int startId, int fgsType) {
        ModuleLog.line("(InstaEclipse | Download) foreground time limit reached; cancelling active downloads");
        for (DownloadEngine.Cancellation cancellation : cancellations.values()) cancellation.cancel();
        try { stopForeground(STOP_FOREGROUND_REMOVE); } catch (RuntimeException ignored) { }
        stopSelf();
    }

    @Override public void onDestroy() {
        for (DownloadEngine.Cancellation cancellation : cancellations.values()) cancellation.cancel();
        jobs.shutdownNow();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
