package ps.reso.instaeclipse.mods.media;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.slider.LabelFormatter;
import com.google.android.material.slider.Slider;
import java.io.File;
import java.util.Collections;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.ui.glass.Appearance;
import ps.reso.instaeclipse.ui.kit.ScreenHeader;
import ps.reso.instaeclipse.ui.kit.Ui;
import ps.reso.instaeclipse.utils.download.DownloadEngine;
import ps.reso.instaeclipse.utils.download.DownloadRequest;
import ps.reso.instaeclipse.utils.download.VideoFrameExtractor;
import ps.reso.instaeclipse.utils.ipc.BrokerPayload;
import ps.reso.instaeclipse.utils.log.Logging;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/** Private, broker-launched picker. URLs and source video never enter saved instance state. */
public final class VideoFramePickerActivity extends AppCompatActivity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final DownloadEngine.Cancellation cancellation = new DownloadEngine.Cancellation();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicInteger generation = new AtomicInteger();
    // The following three resources are accessed only by the serial worker.
    private FrameSessionCache.Session session;
    private DownloadEngine.Result downloaded;
    private VideoFrameExtractor extractor;
    private DownloadRequest request;
    private ImageView preview;
    private TextView status, position;
    private Slider slider;
    private Button save;
    private ProgressBar progress;
    private Bitmap shownBitmap;
    private long durationUs, selectedUs;
    private long lastProgressAt;
    private int exportWidth, exportHeight;
    private boolean ready, saving;
    private Runnable pendingPreview;

    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(Appearance.wrapBase(base));
    }

    @Override protected void onCreate(Bundle state) {
        Appearance.applyTheme(this);
        super.onCreate(state);
        Appearance.apply(this);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        Logging.init(this, "instaeclipse_companion.log");
        buildUi();
        if (state != null) { failMessage(getString(R.string.ie_frame_reopen)); return; }
        try {
            String json = getIntent().getStringExtra(BrokerPayload.FRAME_REQUEST);
            request = BrokerPayload.request(BrokerPayload.activity(BrokerPayload.FRAME,
                    Collections.singletonMap(BrokerPayload.FRAME_REQUEST, json)).get(BrokerPayload.FRAME_REQUEST));
            getIntent().removeExtra(BrokerPayload.FRAME_REQUEST);
        } catch (RuntimeException invalid) { failMessage(getString(R.string.ie_frame_reopen)); return; }
        worker.execute(this::prepare);
    }

    /** One frame at the usual 30 fps: the step buttons move the selection by this much. */
    private static final long FRAME_US = 1_000_000 / 30;
    private View stepBack, stepForward;

    private void buildUi() {
        int surface = Appearance.color(this, com.google.android.material.R.attr.colorSurface);
        int onSurface = Appearance.color(this, com.google.android.material.R.attr.colorOnSurface);
        int outline = Appearance.color(this, com.google.android.material.R.attr.colorOutlineVariant);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(surface);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsetsCompat.CONSUMED;
        });

        root.addView(ScreenHeader.sub(this, getString(R.string.ie_save_video_frame), null, this::finish),
                Ui.matchWrap());

        int pad = Ui.dp(this, 16);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(pad, Ui.dp(this, 4), pad, pad);
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));

        // The frame, on a rounded 28dp media card; spinner in the middle, status pill at the bottom.
        FrameLayout card = new FrameLayout(this);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(0xFF000000);
        cardBg.setCornerRadius(Ui.dp(this, 28));
        cardBg.setStroke(Math.max(1, Ui.dp(this, 1)), outline);
        card.setBackground(cardBg);
        card.setClipToOutline(true);
        preview = new ImageView(this);
        preview.setContentDescription(getString(R.string.ie_frame_preview));
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        card.addView(preview, new FrameLayout.LayoutParams(-1, -1));
        progress = new ProgressBar(this);
        progress.setIndeterminateTintList(ColorStateList.valueOf(0xFFFFFFFF));
        card.addView(progress, new FrameLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44), Gravity.CENTER));
        status = new TextView(this);
        status.setText(R.string.ie_frame_preparing);
        status.setTextColor(0xFFFFFFFF);
        status.setTextSize(13);
        status.setPadding(Ui.dp(this, 14), Ui.dp(this, 6), Ui.dp(this, 14), Ui.dp(this, 6));
        GradientDrawable chip = new GradientDrawable();
        chip.setColor(0xB8000000);
        chip.setCornerRadius(Ui.dp(this, 24));
        status.setBackground(chip);
        FrameLayout.LayoutParams chipLp = new FrameLayout.LayoutParams(-2, -2,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        chipLp.bottomMargin = Ui.dp(this, 12);
        card.addView(status, chipLp);
        body.addView(card, new LinearLayout.LayoutParams(-1, 0, 1));

        // Time, then the M3 scrubber with 48dp one-frame step buttons on each side.
        position = Ui.text(this, R.style.TextAppearance_IE_M3_Status, "");
        position.setGravity(Gravity.CENTER);
        position.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        position.setTypeface(Typeface.MONOSPACE);
        position.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 4));
        body.addView(position, Ui.matchWrap());

        LinearLayout scrub = new LinearLayout(this);
        scrub.setGravity(Gravity.CENTER_VERTICAL);
        stepBack = stepButton(onSurface, true);
        stepForward = stepButton(onSurface, false);
        slider = new Slider(this);
        slider.setValueFrom(0f);
        slider.setValueTo(10_000f);
        slider.setValue(0f);
        slider.setLabelBehavior(LabelFormatter.LABEL_GONE);
        slider.setEnabled(false);
        slider.setContentDescription(getString(R.string.ie_frame_position));
        int btnSize = Ui.dp(this, 48);
        scrub.addView(stepBack, new LinearLayout.LayoutParams(btnSize, btnSize));
        scrub.addView(slider, new LinearLayout.LayoutParams(0, -2, 1));
        scrub.addView(stepForward, new LinearLayout.LayoutParams(btnSize, btnSize));
        body.addView(scrub, Ui.matchWrap());
        slider.addOnChangeListener((s, value, fromUser) -> {
            if (!fromUser || !ready || saving) return;
            long end = Math.max(0, durationUs - 1);
            int v = Math.round(value);
            selectedUs = end / 10_000 * v + end % 10_000 * v / 10_000;
            updatePosition();
            schedulePreview();
        });

        TextView help = Ui.text(this, R.style.TextAppearance_IE_M3_Support, getString(R.string.ie_frame_help));
        help.setGravity(Gravity.CENTER);
        help.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        help.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 14));
        body.addView(help, Ui.matchWrap());

        MaterialButton saveButton = Ui.button(this, getString(R.string.ie_frame_save), true, this::saveSelected);
        saveButton.setIconResource(R.drawable.m3_save);
        saveButton.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_START);
        saveButton.setCornerRadius(Ui.dp(this, 28));
        saveButton.setMinHeight(Ui.dp(this, 56));
        saveButton.setEnabled(false);
        save = saveButton;
        body.addView(save, Ui.matchWrap());

        setContentView(root);
        Appearance.applySystemBars(this);
        Appearance.applyStatusBarVisibility(this);
    }

    private View stepButton(int tint, boolean back) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(R.drawable.m3_go);
        b.setScaleType(ImageView.ScaleType.CENTER);
        if (back) b.setRotation(180f);
        b.setImageTintList(ColorStateList.valueOf(tint));
        b.setBackgroundResource(R.drawable.ie_icon_ripple);
        b.setPadding(0, 0, 0, 0);
        b.setContentDescription(getString(R.string.ie_frame_position) + (back ? " −" : " +"));
        b.setEnabled(false);
        b.setAlpha(0.4f);
        b.setOnClickListener(view -> step(back ? -FRAME_US : FRAME_US));
        return b;
    }

    /** Moves the selection by one frame and keeps the slider in step. */
    private void step(long deltaUs) {
        if (!ready || saving) return;
        long end = Math.max(0, durationUs - 1);
        selectedUs = Math.max(0, Math.min(end, selectedUs + deltaUs));
        slider.setValue(end == 0 ? 0f : (float) (selectedUs * 10_000 / end));
        updatePosition(); schedulePreview();
    }

    private void setStepsEnabled(boolean on) {
        for (View v : new View[]{stepBack, stepForward}) {
            if (v == null) continue;
            v.setEnabled(on);
            v.setAlpha(on ? 1f : 0.4f);
        }
    }

    private void prepare() {
        try {
            session = FrameSessionCache.create(getCacheDir());
            Context sourceContext = new ContextWrapper(getApplicationContext()) {
                @Override public File getCacheDir() { return session.directory(); }
            };
            downloaded = DownloadEngine.execute(sourceContext, request, cancellation, (phase, done, total) -> {
                long now = android.os.SystemClock.elapsedRealtime();
                if (now - lastProgressAt < 250 && done != total) return;
                lastProgressAt = now;
                main.post(() -> { if (alive()) status.setText(total > 0
                        ? getString(R.string.ie_frame_preparing_progress, Math.min(100, done * 100 / total))
                        : getString(R.string.ie_frame_preparing)); });
            });
            extractor = VideoFrameExtractor.open(downloaded.file, downloaded.metadata, cancellation);
            long duration = downloaded.metadata.durationUs;
            int rotation = Math.floorMod(downloaded.metadata.rotation, 360);
            int width = rotation == 90 || rotation == 270 ? downloaded.metadata.height : downloaded.metadata.width;
            int height = rotation == 90 || rotation == 270 ? downloaded.metadata.width : downloaded.metadata.height;
            main.post(() -> {
                if (!alive()) return;
                durationUs = duration; exportWidth = width; exportHeight = height;
                ready = true; slider.setEnabled(true); setStepsEnabled(true);
                updatePosition(); schedulePreview();
            });
        } catch (Exception | OutOfMemoryError failure) { failed(failure); }
    }

    private void schedulePreview() {
        save.setEnabled(false); status.setText(R.string.ie_frame_loading);
        progress.setVisibility(View.VISIBLE);
        int current = generation.incrementAndGet();
        long time = selectedUs;
        if (pendingPreview != null) main.removeCallbacks(pendingPreview);
        pendingPreview = () -> {
            if (!alive()) return;
            worker.execute(() -> {
                if (closed.get() || current != generation.get()) return;
                try {
                    Bitmap bitmap = extractor.preview(time, cancellation);
                    main.post(() -> {
                        if (!alive() || current != generation.get()) { bitmap.recycle(); return; }
                        Bitmap old = shownBitmap;
                        shownBitmap = bitmap; preview.setImageBitmap(bitmap);
                        // Detach the previous drawable before releasing its pixel allocation.
                        if (old != null) old.recycle();
                        status.setText(getString(R.string.ie_frame_ready, exportWidth, exportHeight));
                        progress.setVisibility(View.GONE); save.setEnabled(true);
                    });
                } catch (Exception | OutOfMemoryError failure) {
                    if (current == generation.get()) failed(failure);
                }
            });
        };
        main.postDelayed(pendingPreview, 160);
    }

    private void saveSelected() {
        if (!ready || saving || !save.isEnabled()) return;
        saving = true; slider.setEnabled(false); setStepsEnabled(false); save.setEnabled(false);
        status.setText(R.string.ie_frame_saving); progress.setVisibility(View.VISIBLE);
        long time = selectedUs;
        worker.execute(() -> {
            try {
                File png = File.createTempFile("frame_", ".png", session.directory());
                VideoFrameExtractor.SavedFrame saved = extractor.savePng(time, png, cancellation);
                String base = request.filename.replaceFirst("\\.[^.]*$", "");
                String filename = DownloadFiles.segment(base, 180) + "_frame_" + saved.timeUs / 1000 + "ms.png";
                DownloadPublisher.saveFrame(this, png, filename, request.owner, cancellation);
                boolean cleaned = cleanup();
                ModuleLog.line("(InstaEclipse | Frame) PNG published width=" + saved.width + " height=" + saved.height
                        + " timeUs=" + saved.timeUs + " temporaryCleanup=" + cleaned);
                Logging.flush();
                main.post(() -> {
                    if (!alive()) return;
                    ps.reso.instaeclipse.utils.toast.IeToast.makeText(this, getString(cleaned ? R.string.ie_frame_saved : R.string.ie_frame_cleanup_pending,
                            saved.width, saved.height), Toast.LENGTH_LONG).show();
                    finish();
                });
            } catch (Exception | OutOfMemoryError failure) { failed(failure); }
        });
    }

    private void failed(Throwable failure) {
        generation.incrementAndGet();
        boolean cleaned = cleanup();
        String code = failure instanceof VideoFrameExtractor.FrameFailure
                ? ((VideoFrameExtractor.FrameFailure) failure).code : "PREPARE_OR_SAVE";
        ModuleLog.line("(InstaEclipse | Frame) failed cause=" + code + " temporaryCleanup=" + cleaned);
        Logging.flush();
        main.post(() -> {
            if (!alive()) return;
            String message = getString(cleaned ? R.string.ie_frame_failed : R.string.ie_frame_cleanup_pending);
            if (cleaned && failure instanceof VideoFrameExtractor.FrameFailure)
                message += "\n" + failure.getMessage(); // Helper-owned fixed text, never a platform exception.
            failMessage(message);
        });
    }

    /** Serial-worker only; called after cancellation, failure, save, and lifecycle destruction. */
    private boolean cleanup() {
        boolean cleaned = true;
        if (extractor != null) {
            try { extractor.close(); } catch (Exception failure) { cleaned = false; }
            extractor = null;
        }
        if (downloaded != null) { downloaded.close(); downloaded = null; }
        if (session != null) {
            try { session.close(); } catch (Exception failure) { cleaned = false; }
            session = null;
        }
        return cleaned;
    }

    private void failMessage(String message) {
        if (pendingPreview != null) main.removeCallbacks(pendingPreview);
        ready = false; slider.setEnabled(false); setStepsEnabled(false); save.setEnabled(false);
        progress.setVisibility(View.GONE); status.setText(message);
    }
    private boolean alive() { return !closed.get() && !isFinishing() && !isDestroyed(); }
    private void updatePosition() { position.setText(getString(R.string.ie_frame_time, time(selectedUs), time(durationUs))); }
    private static String time(long us) {
        long ms = Math.max(0, us / 1000);
        return String.format(Locale.getDefault(), "%d:%02d.%03d", ms / 60_000, ms / 1000 % 60, ms % 1000);
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        // No request, URLs, media identifiers, filenames or file paths are saved here.
    }
    @Override protected void onDestroy() {
        closed.set(true); cancellation.cancel(); generation.incrementAndGet();
        if (pendingPreview != null) main.removeCallbacks(pendingPreview);
        preview.setImageDrawable(null);
        if (shownBitmap != null) { shownBitmap.recycle(); shownBitmap = null; }
        worker.execute(() -> { if (!cleanup()) ModuleLog.line("(InstaEclipse | Frame) temporary cleanup pending"); Logging.flush(); });
        worker.shutdown();
        super.onDestroy();
    }
}
