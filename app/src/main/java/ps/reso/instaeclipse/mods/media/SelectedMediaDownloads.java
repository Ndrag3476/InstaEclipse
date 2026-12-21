package ps.reso.instaeclipse.mods.media;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import ps.reso.instaeclipse.utils.dialog.IeDialog;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicBoolean;
import java.io.File;

import ps.reso.instaeclipse.utils.ipc.CompanionBridge;
import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.utils.download.DownloadEngine;
import ps.reso.instaeclipse.utils.download.DownloadRequest;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.core.SettingsManager;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/** All chooser callbacks close over these detached values, never Instagram models or Views. */
final class SelectedMediaDownloads {
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    enum Choice { PHOTO, VIDEO, FRAME, AUDIO, COLLECTION }

    /** Downloader switch: "Save to collection" in the download dialog. */
    static final String COLLECTIONS_KEY = "download_collections";

    static final class Captured {
        final SelectedMediaSnapshot media;
        final DownloadRequest video;
        final DownloadRequest originalVideo;
        final boolean original;
        final String type;
        final DownloadRequest.Options options;
        final String photoUrl;
        final String photoFilename;
        final String customPhotoFilename, originalPhotoFilename;
        final String audioFilename;
        final boolean audioAllowed;
        final List<Captured> children;

        Captured(SelectedMediaSnapshot media, String type, DownloadRequest.Options options) {
            this(media, type, options, false);
        }

        Captured(SelectedMediaSnapshot media, String type, DownloadRequest.Options options, boolean original) {
            this(media, type, options, original, FeatureFlags.offerAudioDownload);
        }

        private Captured(SelectedMediaSnapshot media, String type, DownloadRequest.Options options,
                         boolean original, boolean offerAudioDownload) {
            this(media, type, options, original, offerAudioDownload, null, 0, 0);
        }

        /**
         * {@code albumId}, {@code slide} (1-based) and {@code total}: set for one item of a carousel.
         * Its files are named after the post with the slide's place ("…_<post id>_2of3_original.jpg"),
         * as the older download path did, so every item gets its own ordered name and the Media
         * Center keeps the album together and finds the post's caption.
         */
        private Captured(SelectedMediaSnapshot media, String type, DownloadRequest.Options options,
                         boolean original, boolean offerAudioDownload, String albumId, int slide, int total) {
            this.media = media;
            this.type = type;
            this.options = options;
            this.original = original;
            // Feed/Reel audio is opt-in; keep Story's existing available-format behavior.
            audioAllowed = "story".equals(type) || offerAudioDownload;
            boolean inAlbum = albumId != null && total > 1 && slide >= 1;
            String base = FeedVideoDownloadHook.buildFilename(DownloadFiles.segment(media.owner, 64), type,
                    DownloadFiles.segment(inAlbum ? albumId : media.id, 112), false);
            base = base.substring(0, base.lastIndexOf('.'));
            if (inAlbum) base += FeedVideoDownloadHook.slideTag(slide, total);
            audioFilename = base + "_audio.m4a";
            // Keep the complete Custom request for the frame picker, regardless of the toggle.
            video = media.video ? media.request(filename(base, true, false), options) : null;
            originalVideo = media.video && media.originalVideoUrl != null
                    ? new DownloadRequest(media.id, media.owner, filename(base, true, true), null,
                    List.of(new DownloadRequest.Rendition(media.originalVideoUrl, 0, 0, 0, "", 0)),
                    new DownloadRequest.Options(0, false, false, true), DownloadRequest.AudioExpectation.UNKNOWN) : null;
            photoUrl = original ? media.originalImageUrl : media.imageUrl;
            customPhotoFilename = filename(base, false, false);
            originalPhotoFilename = filename(base, false, true);
            photoFilename = original ? originalPhotoFilename : customPhotoFilename;
            ArrayList<Captured> items = new ArrayList<>();
            int n = media.children.size();
            for (int i = 0; i < n; i++)
                items.add(new Captured(media.children.get(i), type, options, original, audioAllowed,
                        media.id, i + 1, n));
            children = Collections.unmodifiableList(items);
        }

        private Captured(Captured previous, boolean original) {
            media = previous.media;
            type = previous.type;
            options = previous.options;
            this.original = original;
            video = previous.video;
            originalVideo = previous.originalVideo;
            customPhotoFilename = previous.customPhotoFilename;
            originalPhotoFilename = previous.originalPhotoFilename;
            audioFilename = previous.audioFilename;
            audioAllowed = previous.audioAllowed;
            photoUrl = original ? media.originalImageUrl : media.imageUrl;
            photoFilename = original ? originalPhotoFilename : customPhotoFilename;
            ArrayList<Captured> items = new ArrayList<>();
            for (Captured child : previous.children) items.add(child.withOriginal(original));
            children = Collections.unmodifiableList(items);
        }

        Captured withOriginal(boolean value) { return new Captured(this, value); }
        DownloadRequest selectedVideo() { return original ? originalVideo : video; }
        boolean offersAudio() { return audioAllowed && media.separateAudio != null; }
    }

    static Captured capture(Context ctx, Object media, String type) throws Exception {
        return capture(ctx, media, type, null);
    }

    static Captured capture(Context ctx, Object media, String type, String fallbackOwner) throws Exception {
        boolean offerAudioDownload = FeatureFlags.offerAudioDownload;
        return new Captured(SelectedMediaAdapter.capture(ctx, media, type, fallbackOwner), type,
                new DownloadRequest.Options(FeatureFlags.downloaderQualityMaxShortSide,
                        FeatureFlags.downloaderCompatibility, FeatureFlags.downloaderAllowFallback),
                FeatureFlags.downloaderUseOriginal, offerAudioDownload);
    }

    static void captureAndShowPost(Context ctx, Object media, String type) {
        captureAndShowPost(ctx, media, type, null);
    }

    /** {@code currentSlide}: slide count -> the carousel slide on screen (-1 when unknown), or null. */
    static void captureAndShowPost(Context ctx, Object media, String type,
            java.util.function.IntUnaryOperator currentSlide) {
        try {
            Captured captured = capture(ctx, media, type); // Synchronous, at Download tap.
            int n = captured.children.size();
            showPost(ctx, captured, n > 1 && currentSlide != null ? currentSlide.applyAsInt(n) : -1);
        } catch (Throwable error) { unavailable(ctx, error); }
    }

    /** Runs {@code onDone} once, after every dialog in a chooser chain has closed. */
    private static final class Flow {
        private final Runnable onDone;
        private int open;
        private boolean finished;

        Flow(Runnable onDone) { this.onDone = onDone; }

        void show(IeDialog dialog) {
            open++;
            dialog.onDismiss(() -> FeedVideoDownloadHook.mainHandler.post(() -> {
                if (--open <= 0) finish();
            }));
            android.app.Dialog shown = dialog.show();
            if (shown == null || !shown.isShowing()) {
                if (--open <= 0) finish();
            }
        }

        void finish() {
            if (finished || open > 0) return;
            finished = true;
            if (onDone != null) onDone.run();
        }
    }

    static void showPost(Context ctx, Captured captured) {
        showPost(ctx, captured, -1, (Flow) null);
    }

    /** A carousel offers the slide on screen and all of them, like 0.8.0; any slide is one tap further. */
    static void showPost(Context ctx, Captured captured, int current) {
        showPost(ctx, captured, current, (Flow) null);
    }

    /** Same as {@link #showPost(Context, Captured, int)}, running {@code onDismiss} once the flow ends. */
    static void showPost(Context ctx, Captured captured, int current, Runnable onDismiss) {
        showPost(ctx, captured, current, onDismiss == null ? null : new Flow(onDismiss));
    }

    private static void showPost(Context ctx, Captured captured, int current, Flow flow) {
        if (captured.children.isEmpty()) { showItemChoices(ctx, captured, flow); return; }
        if (!canShow(ctx)) { if (flow != null) flow.finish(); return; }
        int n = captured.children.size();
        boolean known = current >= 0 && current < n;
        if (known && FeedVideoDownloadHook.quickCarousel()) { showItemChoices(ctx, captured.children.get(current), flow); return; }
        ArrayList<CharSequence> labels = new ArrayList<>();
        ArrayList<CharSequence> subs = new ArrayList<>();
        ArrayList<Integer> icons = new ArrayList<>();
        if (known) {
            Captured cur = captured.children.get(current);
            labels.add(I18n.t(ctx, R.string.ig_dl_carousel_current, current + 1, n));
            subs.add(I18n.t(ctx, cur.video != null ? R.string.ie_dl_title_video_plain : R.string.ie_dl_title_photo_plain));
            icons.add(cur.video != null ? R.drawable.m3_reel : R.drawable.ic_ui_gallery);
        }
        labels.add(I18n.t(ctx, R.string.ig_dl_carousel_all, n));
        subs.add(null);
        icons.add(R.drawable.m3_save);
        labels.add(I18n.t(ctx, R.string.ie_download_select_item));
        subs.add(null);
        icons.add(R.drawable.ic_ui_view_grid);
        int offset = known ? 1 : 0;
        boolean collections = collectionsOn();
        if (collections) {
            labels.add(I18n.t(ctx, R.string.dl_coll_pick));
            subs.add(null);
            icons.add(R.drawable.ic_ui_folder);
        }
        IeDialog dialog = new IeDialog(ctx).title(title(ctx, captured));
        addModeToggle(ctx, dialog, captured, next -> showPost(ctx, next, current, flow));
        dialog.choicesWithIcons(labels.toArray(new CharSequence[0]), subs.toArray(new CharSequence[0]),
                toIntArray(icons), -1, which -> {
            if (collections && which == labels.size() - 1) pickCollection(ctx, captured, () -> showPost(ctx, captured, current, flow), flow);
            else if (known && which == 0) showItemChoices(ctx, captured.children.get(current), flow);
            else if (which == offset) startAll(ctx, captured);
            else showItemList(ctx, captured, flow);
        });
        if (flow != null) flow.show(dialog); else dialog.show();
    }

    private static void showItemList(Context ctx, Captured captured, Flow flow) {
        if (!canShow(ctx)) { if (flow != null) flow.finish(); return; }
        int n = captured.children.size();
        boolean[] selected = new boolean[n];
        IeDialog dialog = new IeDialog(ctx).title(I18n.t(ctx, R.string.ie_download_select_item));
        addModeToggle(ctx, dialog, captured, next -> showItemList(ctx, next, flow));

        LinearLayout list = new LinearLayout(ctx);
        list.setOrientation(LinearLayout.VERTICAL);
        Runnable[] rowBinders = new Runnable[n];
        TextView[] footerButtons = new TextView[2]; // [0] = selectAll/clear, [1] = download

        Runnable syncFooter = () -> {
            int count = 0;
            for (boolean b : selected) if (b) count++;
            if (footerButtons[0] != null) {
                footerButtons[0].setText(I18n.t(ctx, count == n ? R.string.ig_dialog_unsent_clear_yes : R.string.dl_select_all));
            }
            if (footerButtons[1] != null) {
                String dl = I18n.t(ctx, R.string.ig_dl_title);
                footerButtons[1].setText(count > 0 ? dl + " (" + count + ")" : dl);
                footerButtons[1].setAlpha(count > 0 ? 1f : 0.55f);
            }
        };

        for (int i = 0; i < n; i++) {
            final int idx = i;
            Captured child = captured.children.get(i);
            boolean isVideo = child.video != null;
            boolean hasExtras = isVideo || child.offersAudio();

            LinearLayout row = new LinearLayout(ctx);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dialog.dp(52));
            row.setPadding(dialog.dp(14), dialog.dp(10), dialog.dp(10), dialog.dp(10));

            ImageView typeIcon = new ImageView(ctx);
            Drawable ic = I18n.drawable(ctx, isVideo ? R.drawable.m3_reel : R.drawable.ic_ui_gallery);
            if (ic != null) typeIcon.setImageDrawable(ic);
            typeIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(dialog.dp(20), dialog.dp(20));
            icLp.setMarginEnd(dialog.dp(12));
            row.addView(typeIcon, icLp);

            LinearLayout textCol = new LinearLayout(ctx);
            textCol.setOrientation(LinearLayout.VERTICAL);
            TextView titleTv = new TextView(ctx);
            titleTv.setText(I18n.t(ctx, R.string.ie_download_item, i + 1));
            titleTv.setTextSize(15);
            TextView subTv = new TextView(ctx);
            subTv.setText(I18n.t(ctx, isVideo ? R.string.ie_dl_title_video_plain : R.string.ie_dl_title_photo_plain));
            ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> subTv.setTextColor(dialog.sub));
            subTv.setTextSize(13);
            textCol.addView(titleTv);
            textCol.addView(subTv);
            row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (hasExtras) {
                Drawable tune = I18n.drawable(ctx, R.drawable.m3_tune);
                if (tune != null) {
                    ImageView opt = new ImageView(ctx);
                    opt.setImageDrawable(tune);
                    ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(
                            () -> opt.setImageTintList(ColorStateList.valueOf(dialog.sub)));
                    opt.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                    opt.setPadding(dialog.dp(12), dialog.dp(12), dialog.dp(12), dialog.dp(12));
                    opt.setContentDescription(I18n.t(ctx, R.string.mc_menu_options));
                    opt.setOnClickListener(v -> {
                        dialog.dismiss();
                        showItemChoices(ctx, child, flow);
                    });
                    row.addView(opt, new LinearLayout.LayoutParams(dialog.dp(48), dialog.dp(48)));
                }
            }

            ImageView checkBadge = new ImageView(ctx);
            checkBadge.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            checkBadge.setPadding(dialog.dp(4), dialog.dp(4), dialog.dp(4), dialog.dp(4));
            checkBadge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            Drawable checkIc = I18n.drawable(ctx, R.drawable.m3_check);
            LinearLayout.LayoutParams chkLp = new LinearLayout.LayoutParams(dialog.dp(24), dialog.dp(24));
            chkLp.setMarginStart(dialog.dp(8));
            chkLp.setMarginEnd(dialog.dp(4));
            row.addView(checkBadge, chkLp);

            Runnable bind = () -> ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
                boolean on = selected[idx];
                GradientDrawable bg = dialog.cardBg();
                if (on) bg.setStroke(Math.max(1, dialog.dp(1.5f)), dialog.accent);
                row.setBackground(bg);
                titleTv.setTextColor(on ? dialog.accent : dialog.text);
                titleTv.setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                typeIcon.setImageTintList(ColorStateList.valueOf(on ? dialog.accent : dialog.sub));
                GradientDrawable circle = new GradientDrawable();
                circle.setShape(GradientDrawable.OVAL);
                if (on) {
                    circle.setColor(dialog.accent);
                    checkBadge.setBackground(circle);
                    if (checkIc != null) {
                        checkBadge.setImageDrawable(checkIc.mutate());
                        checkBadge.setImageTintList(ColorStateList.valueOf(dialog.onAccent));
                    }
                } else {
                    circle.setColor(0x00000000);
                    circle.setStroke(Math.max(1, dialog.dp(1.5f)), dialog.sub);
                    checkBadge.setBackground(circle);
                    checkBadge.setImageDrawable(null);
                }
            });
            rowBinders[idx] = bind;
            bind.run();

            row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override
                public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setClassName(android.widget.CheckBox.class.getName());
                    info.setCheckable(true);
                    info.setChecked(selected[idx]);
                }
            });
            row.setOnClickListener(v -> {
                selected[idx] = !selected[idx];
                bind.run();
                syncFooter.run();
            });
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) rlp.topMargin = dialog.dp(8);
            list.addView(row, rlp);
        }
        dialog.view(list);

        footerButtons[0] = dialog.secondary(I18n.t(ctx, R.string.dl_select_all), null);
        footerButtons[0].setOnClickListener(v -> {
            boolean allOn = true;
            for (boolean b : selected) if (!b) { allOn = false; break; }
            for (int i = 0; i < n; i++) {
                selected[i] = !allOn;
                rowBinders[i].run();
            }
            syncFooter.run();
        });
        footerButtons[1] = dialog.primaryKeepOpen(I18n.t(ctx, R.string.ig_dl_title), () -> {
            ArrayList<Captured> picked = new ArrayList<>();
            for (int i = 0; i < n; i++) if (selected[i]) picked.add(captured.children.get(i));
            if (picked.isEmpty()) {
                toast(ctx, I18n.t(ctx, R.string.dl_select_none));
                return;
            }
            dialog.dismiss();
            if (picked.size() == 1) {
                Captured one = picked.get(0);
                start(ctx, one, one.video != null, false);
            } else {
                toast(ctx, I18n.t(ctx, R.string.ig_toast_downloading_all_n_items, picked.size()));
                for (Captured item : picked) start(ctx, item, item.video != null, true);
            }
        });
        syncFooter.run();
        if (flow != null) flow.show(dialog); else dialog.show();
    }

    private static void addModeToggle(Context ctx, IeDialog dialog, Captured captured,
                                      java.util.function.Consumer<Captured> onSwitched) {
        dialog.segmented(
                I18n.t(ctx, R.string.ie_downloader_original),
                I18n.t(ctx, R.string.ie_downloader_custom),
                captured.original,
                wantOriginal -> {
                    if (wantOriginal != captured.original) onSwitched.accept(switchMode(captured));
                });
    }

    private static int[] toIntArray(List<Integer> list) {
        int[] out = new int[list.size()];
        for (int i = 0; i < list.size(); i++) out[i] = list.get(i);
        return out;
    }

    /** Every slide, with one toast for the batch instead of one per item. */
    private static void startAll(Context ctx, Captured captured) {
        toast(ctx, I18n.t(ctx, R.string.ig_toast_downloading_all_n_items, captured.children.size()));
        for (Captured child : captured.children) start(ctx, child, child.video != null, true);
    }

    private static void showItemChoices(Context ctx, Captured captured, Flow flow) {
        ArrayList<CharSequence> labels = new ArrayList<>();
        ArrayList<Integer> icons = new ArrayList<>();
        ArrayList<Choice> choices = new ArrayList<>();
        if (captured.media.imageUrl != null) {
            labels.add(I18n.t(ctx, R.string.ig_story_download_photo));
            icons.add(R.drawable.ic_ui_gallery);
            choices.add(Choice.PHOTO);
        }
        if (captured.video != null) {
            labels.add(I18n.t(ctx, R.string.ie_download_video));
            icons.add(R.drawable.m3_reel);
            choices.add(Choice.VIDEO);
            labels.add(I18n.t(ctx, R.string.ie_save_video_frame));
            icons.add(R.drawable.ic_ui_camera);
            choices.add(Choice.FRAME);
        }
        if (captured.offersAudio()) {
            labels.add(I18n.t(ctx, R.string.ig_download_choice_audio));
            icons.add(R.drawable.ic_mic);
            choices.add(Choice.AUDIO);
        }
        if (choices.isEmpty()) { unavailable(ctx, null); if (flow != null) flow.finish(); return; }
        if (collectionsOn()) {
            labels.add(I18n.t(ctx, R.string.dl_coll_pick));
            icons.add(R.drawable.ic_ui_folder);
            choices.add(Choice.COLLECTION);
        }
        // Nothing to choose (a photo): download it right away, in the quality of the Downloader setting.
        if (choices.size() == 1) { startChoice(ctx, captured, choices.get(0)); if (flow != null) flow.finish(); return; }
        if (!canShow(ctx)) { if (flow != null) flow.finish(); return; }
        IeDialog dialog = new IeDialog(ctx).title(title(ctx, captured));
        addModeToggle(ctx, dialog, captured, next -> showItemChoices(ctx, next, flow));
        dialog.choicesWithIcons(labels.toArray(new CharSequence[0]), toIntArray(icons), -1, which -> {
            if (choices.get(which) == Choice.COLLECTION) pickCollection(ctx, captured, () -> showItemChoices(ctx, captured, flow), flow);
            else startChoice(ctx, captured, choices.get(which));
        });
        if (flow != null) flow.show(dialog); else dialog.show();
    }

    static boolean collectionsOn() {
        return ps.reso.instaeclipse.utils.feature.FeatureCatalog.on(COLLECTIONS_KEY);
    }

    /** "Download", or "Download to <collection>" once one is chosen for this post. */
    private static String title(Context ctx, Captured captured) {
        String coll = collectionsOn() ? ps.reso.instaeclipse.mediacenter.DownloadCollections.forPk(
                ps.reso.instaeclipse.mediacenter.MediaName.pk(captured.media.id)) : null;
        return coll == null ? I18n.t(ctx, R.string.ig_dl_title) : I18n.t(ctx, R.string.dl_coll_title, coll);
    }

    private static final String COLL_PREFS = "ie_download_collections";

    /** Collection names used from Instagram, most recent first (the companion's list isn't readable here). */
    private static List<String> collectionNames(Context ctx) {
        List<String> out = new ArrayList<>();
        String saved = ctx.getSharedPreferences(COLL_PREFS, Context.MODE_PRIVATE).getString("names", "");
        for (String n : saved.split("\n")) {
            String c = ps.reso.instaeclipse.mediacenter.DownloadCollections.cleanName(n);
            if (c != null && !out.contains(c)) out.add(c);
        }
        return out;
    }

    private static void rememberCollection(Context ctx, String name) {
        List<String> names = collectionNames(ctx);
        names.remove(name);
        names.add(0, name);
        if (names.size() > 30) names = names.subList(0, 30);
        ctx.getSharedPreferences(COLL_PREFS, Context.MODE_PRIVATE).edit().putString("names", String.join("\n", names)).apply();
    }

    /** Pick or make a collection for this post, then {@code then} (back to the download choices). */
    private static void pickCollection(Context ctx, Captured captured, Runnable then, Flow flow) {
        if (!canShow(ctx)) { if (flow != null) flow.finish(); return; }
        List<String> names = collectionNames(ctx);
        CharSequence[] labels = new CharSequence[names.size() + 1];
        for (int i = 0; i < names.size(); i++) labels[i] = names.get(i);
        labels[names.size()] = I18n.t(ctx, R.string.dl_coll_new);
        IeDialog dialog = new IeDialog(ctx).title(I18n.t(ctx, R.string.dl_coll_pick));
        dialog.choices(labels, -1, which -> {
            if (which < names.size()) useCollection(ctx, captured, names.get(which), then);
            else newCollection(ctx, captured, then, flow);
        });
        if (flow != null) flow.show(dialog); else dialog.show();
    }

    private static void newCollection(Context ctx, Captured captured, Runnable then, Flow flow) {
        if (!canShow(ctx)) { if (flow != null) flow.finish(); return; }
        IeDialog dialog = new IeDialog(ctx).title(I18n.t(ctx, R.string.dl_coll_new));
        android.widget.EditText field = dialog.input(I18n.t(ctx, R.string.dl_coll_name));
        dialog.secondary(ctx.getString(android.R.string.cancel), () -> { });
        dialog.primary(ctx.getString(android.R.string.ok), () -> {
            String name = ps.reso.instaeclipse.mediacenter.DownloadCollections.cleanName(field.getText().toString());
            if (name == null) { toast(ctx, I18n.t(ctx, R.string.dl_coll_bad_name)); return; }
            useCollection(ctx, captured, name, then);
        });
        if (flow != null) flow.show(dialog); else dialog.show();
    }

    private static void useCollection(Context ctx, Captured captured, String name, Runnable then) {
        List<String> pks = new ArrayList<>();
        addPk(pks, captured);
        for (Captured child : captured.children) addPk(pks, child);
        rememberCollection(ctx, name);
        ps.reso.instaeclipse.mediacenter.MediaIndex.collect(ctx, pks, name);
        then.run();
    }

    private static void addPk(List<String> pks, Captured c) {
        String pk = c == null || c.media == null ? null : ps.reso.instaeclipse.mediacenter.MediaName.pk(c.media.id);
        if (pk != null && !pks.contains(pk)) pks.add(pk);
    }

    static String modeLabel(Context ctx, Captured captured) {
        return I18n.t(ctx, R.string.ie_downloader_mode,
                I18n.t(ctx, captured.original ? R.string.ie_downloader_original : R.string.ie_downloader_custom));
    }

    static Captured switchMode(Captured captured) {
        Captured next = captured.withOriginal(!captured.original);
        FeatureFlags.downloaderUseOriginal = next.original;
        SettingsManager.saveAllFlags();
        return next;
    }

    static void startChoice(Context ctx, Captured captured, Choice choice) {
        switch (choice) {
            case PHOTO -> start(ctx, captured, false);
            case VIDEO -> start(ctx, captured, true);
            case FRAME -> startFrame(ctx, captured.video);
            case COLLECTION -> { }
            case AUDIO -> {
                OriginalMediaSelection.Audio audio = captured.media.separateAudio;
                if (captured.offersAudio()) FeedVideoDownloadHook.downloadAudio(ctx, audio.url,
                        captured.audioFilename,
                        captured.media.owner, audio.extract, audio.startMs, audio.durationMs);
            }
        }
    }

    static void startFrame(Context ctx, DownloadRequest request) {
        if (request == null) { unavailable(ctx, null); return; }
        try {
            CompanionBridge.saveFrame(ctx, request, error -> {
                if (error != null) failed(ctx, error);
            });
        } catch (Throwable error) {
            failed(ctx, "Could not open video frame picker");
        }
    }

    static void start(Context ctx, Captured captured, boolean video) {
        start(ctx, captured, video, false);
    }

    /** {@code batch}: part of a "Download all", which shows its own toast, so no per-item ones. */
    static void start(Context ctx, Captured captured, boolean video, boolean batch) {
        start(ctx, captured, video, batch, false);
    }

    /**
     * The companion can't be reached (Instagram can't bind to it: autostart / background limits on
     * some phones, or the app missing). The file is saved by Instagram itself instead, to
     * Download/InstaEclipse, since the folder chosen in the companion is only writable there.
     */
    /**
     * Whether a download the app didn't take should be saved by Instagram itself: the app can't be
     * reached, or it refused the request. The installed app checks requests with its own copy of
     * the rules, so one older than an over-the-air update may refuse what the update sends (a new
     * field, media host or type); Instagram then saves it with the update's rules. Never on
     * "denied", which is the caller check.
     */
    static boolean companionUnreachable(String error) {
        return error != null && (error.startsWith("Companion connection") || error.startsWith("Companion unavailable")
                || error.startsWith("Companion disconnected") || error.startsWith("Companion is busy")
                || error.startsWith("Companion request failed"));
    }

    /** Instagram saves it itself; a warning only when that can't be the chosen folder. */
    static void savedLocally(Context ctx) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (DownloadPublisher.reachesChosenFolder(FeatureFlags.downloaderCustomPath)
                || now - LAST_LOCAL_WARNING.getAndSet(now) < 60_000) return; // once for a batch
        toast(ctx, I18n.t(ctx, R.string.ig_dl_companion_fallback));
    }
    private static final java.util.concurrent.atomic.AtomicLong LAST_LOCAL_WARNING =
            new java.util.concurrent.atomic.AtomicLong(-60_000);

    private static void start(Context ctx, Captured captured, boolean video, boolean batch, boolean local) {
        // Standard with "Prefer videos that play everywhere" (#309, #311): Instagram's own pick can be
        // AV1, which some players and WhatsApp refuse. Take the sharpest H.264 version instead, any
        // resolution, through the Best path. With the switch off Standard is unchanged.
        if (video && captured.original && FeatureFlags.downloaderCompatibility && captured.video != null) {
            startVideo(ctx, captured.media.request(captured.video.filename,
                    new DownloadRequest.Options(0, true, true)), batch, local);
            return;
        }
        if (captured.original && (video ? captured.media.originalPlan == null : captured.photoUrl == null)) {
            toast(ctx, I18n.t(ctx, R.string.ie_downloader_original_unavailable));
            return;
        }
        if (video && captured.original) { startOriginal(ctx, captured, batch); return; }
        if (video) { startVideo(ctx, captured.selectedVideo(), batch, local); return; }
        if (captured.photoUrl == null) { unavailable(ctx, null); return; }
        saveDirectPhoto(ctx, captured.photoUrl, captured.photoFilename, captured.media.owner, batch, local);
    }

    /** Downloads a single image URL through the same companion/local pipeline as post photos. */
    static void saveDirectPhoto(Context ctx, String url, String filename, String owner) {
        saveDirectPhoto(ctx, url, filename, owner, false, false);
    }

    private static void saveDirectPhoto(Context ctx, String url, String filename, String owner,
            boolean batch, boolean local) {
        try {
            if (!local && FeedVideoDownloadHook.hasCompanionDestination()) {
                CompanionBridge.downloadLegacy(ctx, url, null, filename,
                        "image/jpeg", owner, error -> {
                            if (companionUnreachable(error)) { savedLocally(ctx); saveDirectPhoto(ctx, url, filename, owner, batch, true); }
                            else if (error != null) failed(ctx, error);
                            else if (!batch) toast(ctx, I18n.t(ctx, R.string.ig_toast_downloading_photo));
                        });
                return;
            }
        } catch (Throwable error) { failed(ctx, "Could not start download service"); return; }
        DownloadEngine.Cancellation cancel = new DownloadEngine.Cancellation();
        Context app = ctx.getApplicationContext();
        if (!batch) toast(ctx, I18n.t(ctx, R.string.ig_toast_downloading_photo));
        LocalDownloadJob job = LocalDownloadJob.queue(app, filename, owner, "image/jpeg",
                cancel, () -> saveDirectPhoto(ctx, url, filename, owner, true, true));
        WORKER.submit(() -> {
            job.begin();
            File temp = null;
            try {
                temp = File.createTempFile("ie_photo_", ".bin", app.getCacheDir());
                String mime = DownloadEngine.fetch(app, url, temp, "image/jpeg", cancel, job::update);
                MediaTypeDetector.Result detected = MediaTypeDetector.verified(mime, filename);
                job.step(R.string.ie_dl_saving);
                android.net.Uri saved = DownloadPublisher.save(app, temp, detected.filename, detected.mimeType,
                        owner, cancel);
                job.saved(saved, detected.mimeType);
                if (!batch) toast(ctx, I18n.t(ctx, R.string.ig_toast_file_saved, detected.filename));
            } catch (Throwable error) {
                String message = job.failed(error, "Photo download failed");
                if (!cancel.isCancelled())
                    ps.reso.instaeclipse.mediacenter.MediaIndex.failed(app, filename, owner,
                            DownloadNotifier.reason(app, error, false, "Photo download failed"), null, 0);
                toast(ctx, message);
            } finally { if (temp != null) temp.delete(); }
        });
    }

    /** Publishes an already-local media file (e.g. a View Once file or rendered frame) via MediaStore. */
    static void saveLocalFile(Context ctx, File source, String filename, String mime, String owner,
            boolean deleteSource) {
        if (ctx == null || source == null) { unavailable(ctx, null); return; }
        DownloadEngine.Cancellation cancel = new DownloadEngine.Cancellation();
        Context app = ctx.getApplicationContext();
        boolean isVideo = mime != null && mime.startsWith("video/");
        toast(ctx, I18n.t(ctx, isVideo ? R.string.ig_toast_downloading_video : R.string.ig_toast_downloading_photo));
        LocalDownloadJob job = LocalDownloadJob.queue(app, filename, owner, mime, cancel, null);
        WORKER.submit(() -> {
            job.begin();
            try {
                if (!source.isFile() || source.length() <= 0)
                    throw new java.io.IOException("Source file is missing or empty");
                job.step(R.string.ie_dl_saving);
                android.net.Uri saved = DownloadPublisher.save(app, source, filename, mime, owner, cancel);
                job.saved(saved, mime);
                toast(ctx, I18n.t(ctx, R.string.ig_toast_file_saved, filename));
            } catch (Throwable error) {
                String message = job.failed(error, isVideo ? "Video download failed" : "Photo download failed");
                if (!cancel.isCancelled())
                    ps.reso.instaeclipse.mediacenter.MediaIndex.failed(app, filename, owner,
                            DownloadNotifier.reason(app, error, false, "Save failed"), null, 0);
                toast(ctx, message);
            } finally {
                if (deleteSource) source.delete();
            }
        });
    }

    private static void startOriginal(Context ctx, Captured captured, boolean batch) {
        OriginalMediaSelection.Plan plan = captured.media.originalPlan;
        String filename = captured.originalVideo.filename;
        WORKER.submit(() -> {
            try {
                // Preserve upstream 0.8.1 automatic progressive fallback and native merge.
                String base = plan.fallbackUrl == null ? plan.url : plan.fallbackUrl;
                String[] upgrade = plan.fallbackUrl == null ? null : new String[]{plan.url, plan.audioUrl};
                boolean delegated = FeedVideoDownloadHook.downloadCapturedOriginal(ctx, base,
                        filename, true, captured.media.owner, upgrade, batch);
                if (!delegated && !batch) toast(ctx, I18n.t(ctx, R.string.ig_toast_file_saved, filename));
            } catch (Throwable failure) { failed(ctx, "Original download failed"); }
        });
    }

    static void startVideo(Context ctx, DownloadRequest request) {
        startVideo(ctx, request, false);
    }

    static void startVideo(Context ctx, DownloadRequest request, boolean batch) {
        startVideo(ctx, request, batch, false);
    }

    static void startVideo(Context ctx, DownloadRequest request, boolean batch, boolean local) {
        if (request == null) { unavailable(ctx, null); return; }
        try {
            if (!local && FeedVideoDownloadHook.hasCompanionDestination()) {
                CompanionBridge.download(ctx, request, error -> {
                    if (companionUnreachable(error)) { savedLocally(ctx); startVideo(ctx, request, batch, true); }
                    else if (error != null) failed(ctx, error);
                    else if (!batch) toast(ctx, I18n.t(ctx, R.string.ig_toast_downloading_video));
                });
                return;
            }
        } catch (Throwable error) { failed(ctx, "Could not start download service"); return; }

        DownloadEngine.Cancellation cancel = new DownloadEngine.Cancellation();
        Context app = ctx.getApplicationContext();
        if (!batch) toast(ctx, I18n.t(ctx, R.string.ig_toast_downloading_video));
        LocalDownloadJob job = LocalDownloadJob.queue(app, request.filename, request.owner, "video/mp4", cancel,
                () -> startVideo(ctx, request, true, true));
        WORKER.submit(() -> {
            job.begin();
            try (DownloadEngine.Result result = DownloadEngine.execute(app, request, cancel, job::update)) {
                job.step(R.string.ie_dl_saving);
                android.net.Uri saved = DownloadPublisher.save(app, result.file, request.filename, result.mime,
                        request.owner, cancel);
                job.saved(saved, result.mime);
                if (!batch || result.lowerFallback)
                    toast(ctx, I18n.t(ctx, result.lowerFallback ? R.string.ie_download_fallback_used
                            : R.string.ie_download_verified, result.summary));
                ModuleLog.line("(InstaEclipse | Download) published " + result.summary);
            } catch (DownloadEngine.Failure failure) {
                if (cancel.isCancelled()) toast(ctx, job.failed(failure, null));
                else if (failure.canOfferFallback && !request.options.allowFallback && canShow(ctx)) {
                    job.failed(failure, failure.getMessage());
                    // Occupy this serial worker until the prompt is dismissed, so a later item
                    // of a batch cannot cover a decision about this one.
                    if (offerFallbackAndWait(ctx, failure.getMessage(), cancel))
                        startVideo(ctx, allowFallback(request), batch, local);
                } else {
                    String message = job.failed(failure, failure.getMessage());
                    ps.reso.instaeclipse.mediacenter.MediaIndex.failed(app, request.filename, request.owner,
                            DownloadNotifier.reason(app, failure, false, failure.getMessage()), null, 0);
                    toast(ctx, message);
                }
            } catch (Throwable error) {
                String message = job.failed(error, "Could not save verified video");
                if (!cancel.isCancelled())
                    ps.reso.instaeclipse.mediacenter.MediaIndex.failed(app, request.filename, request.owner, "Could not save verified video", null, 0);
                toast(ctx, message);
            }
        });
    }

    private static boolean offerFallbackAndWait(Context ctx, String failure,
            DownloadEngine.Cancellation cancellation) {
        CountDownLatch dismissed = new CountDownLatch(1);
        AtomicBoolean retry = new AtomicBoolean(false);
        AtomicReference<IeDialog> prompt = new AtomicReference<>();
        FeedVideoDownloadHook.mainHandler.post(() -> {
            if (!canShow(ctx) || cancellation.isCancelled()) { dismissed.countDown(); return; }
            try {
                IeDialog dialog = new IeDialog(ctx)
                        .title(I18n.t(ctx, R.string.ig_dl_title))
                        .message(failure + "\n\n" + I18n.t(ctx, R.string.ie_download_fallback_prompt))
                        .onDismiss(dismissed::countDown);
                dialog.secondary(ctx.getString(android.R.string.cancel), null);
                dialog.primary(I18n.t(ctx, R.string.ie_download_retry_lower), () -> retry.set(true));
                prompt.set(dialog);
                dialog.show();
            } catch (Throwable ignored) { dismissed.countDown(); }
        });
        try {
            while (!dismissed.await(250, TimeUnit.MILLISECONDS)) {
                if (!canShow(ctx) || cancellation.isCancelled()) return false;
            }
            return retry.get() && canShow(ctx) && !cancellation.isCancelled();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            cancellation.cancel();
            return false;
        } finally {
            FeedVideoDownloadHook.mainHandler.post(() -> {
                try { IeDialog dialog = prompt.get(); if (dialog != null) dialog.dismiss(); }
                catch (Throwable ignored) { }
            });
        }
    }

    static DownloadRequest allowFallback(DownloadRequest original) {
        return new DownloadRequest(original.mediaId, original.owner, original.filename,
                original.manifest, original.direct, new DownloadRequest.Options(
                original.options.maxShortSide, original.options.compatibility, true,
                original.options.originalSelection), original.audio);
    }

    static void unavailable(Context ctx, Throwable error) {
        ModuleLog.line("(InstaEclipse | MediaAdapter) capture unavailable"
                + (error == null ? "" : " (" + error.getClass().getSimpleName()
                + (error.getMessage() == null ? "" : ": " + error.getMessage()) + ")"));
        toast(ctx, I18n.t(ctx, R.string.ie_download_unavailable));
    }

    private static String filename(String base, boolean video, boolean original) {
        return base + (original ? "_original" : "_custom") + (video ? ".mp4" : ".jpg");
    }

    private static boolean canShow(Context context) {
        Context c = context;
        for (int i = 0; i < 8; i++) {
            if (c instanceof Activity a) return !a.isFinishing() && !a.isDestroyed();
            if (!(c instanceof ContextWrapper wrapper) || wrapper.getBaseContext() == c) break;
            c = wrapper.getBaseContext();
        }
        return false;
    }

    private static void failed(Context ctx, String reason) {
        toast(ctx, I18n.t(ctx, R.string.ig_toast_download_failed, reason));
    }
    private static void toast(Context ctx, String message) {
        FeedVideoDownloadHook.mainHandler.post(() -> ps.reso.instaeclipse.utils.toast.IeToast.makeText(ctx.getApplicationContext(), message, Toast.LENGTH_LONG).show());
    }
}
