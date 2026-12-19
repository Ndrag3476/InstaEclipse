package ps.reso.instaeclipse.ui.mediacenter;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.MediaController;
import android.widget.TextView;
import android.widget.VideoView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.mediacenter.MediaIndexDb;
import ps.reso.instaeclipse.mediacenter.MediaItem;
import ps.reso.instaeclipse.mediacenter.MediaName;
import ps.reso.instaeclipse.ui.glass.Appearance;
import ps.reso.instaeclipse.ui.glass.GlassDialogs;
import ps.reso.instaeclipse.ui.kit.Ui;

/** Full-screen viewer for the Media Center: swipe through files, play videos and audio, details below. */
public final class MediaViewerActivity extends AppCompatActivity {

    static final String EXTRA_AT = "at";
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    private List<MediaItem> items;
    private ViewPager2 pager;
    private TextView who, when, caption, counter;
    private ImageButton favourite, openPost;
    private VideoView playing;
    /** Showing locked files: no screenshots, and it closes with the locked folder. */
    private boolean locked;
    static final String PREF_MINI = "mcMiniPlayer";
    private View topBar, bottomBar;
    private androidx.activity.result.ActivityResultLauncher<Uri> pickFolder;

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(Appearance.wrapBase(base));
    }

    @Override
    protected void onCreate(@Nullable Bundle state) {
        Appearance.applyTheme(this);
        super.onCreate(state);
        items = new ArrayList<>(MediaCenterActivity.viewerItems);
        if (items.isEmpty()) { finish(); return; }
        for (MediaItem m : items) if (m.locked) { locked = true; break; }
        if (locked) getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        pickFolder = registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree(), uri -> {
            if (uri == null) return;
            try {
                getContentResolver().takePersistableUriPermission(uri,
                        android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION | android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (SecurityException e) { return; }
            MediaFolders.add(this, uri);
            IO.execute(() -> {
                MediaFolders.scan(this);
                java.util.Map<Long, String> found = new java.util.HashMap<>();
                for (MediaItem m : MediaIndexDb.get(this).all()) found.put(m.id, m.uri);
                main.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    for (MediaItem m : items) if (found.get(m.id) != null) m.uri = found.get(m.id);
                    pager.getAdapter().notifyDataSetChanged();
                });
            });
        });
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);
        setContentView(build());
        int at = Math.min(items.size() - 1, Math.max(0, getIntent().getIntExtra(EXTRA_AT, 0)));
        pager.setCurrentItem(state != null ? state.getInt(EXTRA_AT, at) : at, false);
        details(pager.getCurrentItem());
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        if (pager != null) out.putInt(EXTRA_AT, pager.getCurrentItem());
    }

    @Override
    protected void onPause() {
        super.onPause();
        // in the mini player the video keeps going; it stops when the small window is closed (onStop)
        if (playing != null && !inMiniPlayer()) playing.pause();
        if (locked) MediaLock.showing(false);
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (playing != null) playing.pause();
    }

    private boolean inMiniPlayer() {
        return Build.VERSION.SDK_INT >= 26 && isInPictureInPictureMode();
    }

    /** Leaving while a video plays: it goes on in a small window (unless switched off, or locked). */
    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (Build.VERSION.SDK_INT < 26 || locked || playing == null || !playing.isPlaying()) return;
        if (current().kind() != MediaName.Kind.VIDEO) return;
        if (!ps.reso.instaeclipse.utils.core.CommonUtils.companionCache(this).getBoolean(PREF_MINI, true)) return;
        if (!getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) return;
        try {
            int w = Math.max(1, playing.getWidth()), h = Math.max(1, playing.getHeight());
            float r = Math.max(1 / 2.3f, Math.min(2.3f, w / (float) h));
            android.app.PictureInPictureParams params = new android.app.PictureInPictureParams.Builder()
                    .setAspectRatio(new android.util.Rational(Math.round(r * 1000), 1000)).build();
            enterPictureInPictureMode(params);
        } catch (Throwable ignored) { }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean inMini, @NonNull android.content.res.Configuration config) {
        super.onPictureInPictureModeChanged(inMini, config);
        if (topBar != null) topBar.setVisibility(inMini ? View.GONE : View.VISIBLE);
        if (bottomBar != null) bottomBar.setVisibility(inMini ? View.GONE : View.VISIBLE);
        if (pager != null) pager.setUserInputEnabled(!inMini);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (locked && !MediaLock.isOpen()) { finish(); return; } // the locked folder closed while away
        if (locked) MediaLock.showing(true);
    }

    private View build() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        pager = new ViewPager2(this);
        pager.setAdapter(new Pages());
        pager.setOffscreenPageLimit(1);
        pager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override public void onPageSelected(int position) { details(position); playAt(position); }
        });
        root.addView(pager, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundColor(0x66000000);
        top.addView(button(R.drawable.m3_back, R.string.ui_back, this::finish));
        counter = white(16);
        top.addView(counter, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        openPost = button(R.drawable.ic_ui_instagram, R.string.mc_open_post, () -> {
            String link = current().link();
            if (link != null) MediaCenterActivity.openInInstagram(this, link);
        });
        top.addView(openPost);
        top.addView(button(R.drawable.m3_share, R.string.mc_share, () -> MediaCenterActivity.share(this, Collections.singletonList(current()))));
        favourite = button(R.drawable.ic_ui_heart, R.string.mc_favourite, this::toggleFavourite);
        top.addView(favourite);
        top.addView(button(R.drawable.ic_ui_delete, R.string.mc_delete, this::askDelete));
        root.addView(top, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));
        topBar = top;

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setBackgroundColor(0x88000000);
        bottom.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 16), Ui.dp(this, 12));
        who = white(16);
        when = white(13);
        when.setAlpha(0.8f);
        caption = white(14);
        caption.setMaxLines(4);
        caption.setEllipsize(TextUtils.TruncateAt.END);
        caption.setOnClickListener(v -> caption.setMaxLines(caption.getMaxLines() == 4 ? 40 : 4));
        bottom.addView(who);
        bottom.addView(when);
        bottom.addView(caption);
        root.addView(bottom, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        bottomBar = bottom;

        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            top.setPadding(bars.left, bars.top, bars.right, 0);
            bottom.setPadding(Ui.dp(this, 16) + bars.left, Ui.dp(this, 10), Ui.dp(this, 16) + bars.right, Ui.dp(this, 12) + bars.bottom);
            return insets;
        });
        return root;
    }

    private TextView white(int sp) {
        TextView t = new TextView(this);
        t.setTextColor(Color.WHITE);
        t.setTextSize(sp);
        return t;
    }

    private ImageButton button(int icon, int label, Runnable r) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(icon);
        b.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        b.setBackgroundResource(R.drawable.ie_icon_ripple);
        b.setContentDescription(getString(label));
        b.setTooltipText(getString(label));
        b.setOnClickListener(v -> r.run());
        b.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
        return b;
    }

    private MediaItem current() {
        return items.get(Math.max(0, Math.min(items.size() - 1, pager.getCurrentItem())));
    }

    private void details(int position) {
        if (position < 0 || position >= items.size()) return;
        MediaItem it = items.get(position);
        counter.setText((position + 1) + " / " + items.size());
        String type = getString(MediaCenterActivity.typeLabel(it.source()));
        String head = it.author != null ? "@" + it.author + " · " + type : type;
        if (it.slides > 1) head += " · " + getString(R.string.mc_album, it.slide, it.slides);
        who.setText(head);
        DateFormat f = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT);
        List<String> lines = new ArrayList<>();
        long posted = it.takenAt > 0 ? it.takenAt : postedFromId(it.mediaId);
        if (posted > 0) lines.add(getString(R.string.mc_posted, f.format(new Date(posted))));
        lines.add(getString(R.string.mc_saved_on, f.format(new Date(it.savedAt))));
        if (it.accountName != null) lines.add(getString(R.string.mc_downloaded_on, it.accountName));
        when.setText(TextUtils.join(" · ", lines));
        caption.setText(it.caption != null ? it.caption : "");
        caption.setVisibility(it.caption != null && !it.caption.isEmpty() ? View.VISIBLE : View.GONE);
        openPost.setVisibility(it.link() != null ? View.VISIBLE : View.GONE);
        favourite.setImageResource(it.favourite ? R.drawable.ic_ui_heart_check : R.drawable.ic_ui_heart);
        favourite.setContentDescription(getString(it.favourite ? R.string.mc_unfavourite : R.string.mc_favourite));
    }

    /**
     * When the post date wasn't noted: Instagram media ids start with the time the media was made
     * (milliseconds since 2011-08-24 21:07:01 UTC, shifted left by 23 bits).
     */
    static long postedFromId(String mediaId) {
        if (mediaId == null) return 0;
        try {
            long pk = Long.parseLong(mediaId);
            long t = (pk >>> 23) + 1314220021721L;
            return t > 1314220021721L && t < System.currentTimeMillis() + 86_400_000L ? t : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private void toggleFavourite() {
        MediaItem it = current();
        it.favourite = !it.favourite;
        boolean on = it.favourite;
        details(pager.getCurrentItem());
        IO.execute(() -> MediaIndexDb.get(this).setFavourite(Collections.singletonList(it.id), on));
    }

    private void askDelete() {
        MediaItem it = current();
        GlassDialogs.builder(this)
                .setTitle(getString(R.string.mc_delete_title, 1))
                .setMessage(R.string.mc_delete_text)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.mc_delete, (d, w) -> IO.execute(() -> {
                    boolean ok = MediaFolders.delete(this, it);
                    if (ok) MediaIndexDb.get(this).delete(Collections.singletonList(it.id));
                    main.post(() -> {
                        if (!ok) { Ui.toast(this, R.string.mc_cant_open); return; }
                        MediaThumbs.forget(it);
                        int at = items.indexOf(it);
                        items.remove(it);
                        if (items.isEmpty()) { finish(); return; }
                        pager.getAdapter().notifyItemRemoved(at);
                        details(pager.getCurrentItem());
                    });
                }))
                .show();
    }

    private void playAt(int position) {
        if (playing != null) { playing.pause(); playing = null; }
        RecyclerView rv = (RecyclerView) pager.getChildAt(0);
        // a video's controls float above the whole screen: the pages next to this one put theirs away
        for (int i = 0; i < rv.getChildCount(); i++)
            if (rv.getChildAt(i) instanceof Page other && other.mc != null && rv.getChildAdapterPosition(other) != position) other.mc.hide();
        RecyclerView.ViewHolder h = rv.findViewHolderForAdapterPosition(position);
        if (h != null && h.itemView instanceof Page p && p.video != null) {
            playing = p.video;
            p.video.start();
        }
    }

    private final class Pages extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        @Override public int getItemCount() { return items.size(); }
        @Override public int getItemViewType(int position) {
            MediaName.Kind k = items.get(position).kind();
            return k == MediaName.Kind.VIDEO || k == MediaName.Kind.AUDIO ? 1 : 0;
        }

        @NonNull @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            Page p = new Page(MediaViewerActivity.this, type == 1);
            p.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            return new RecyclerView.ViewHolder(p) { };
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder h, int position) {
            ((Page) h.itemView).bind(items.get(position), position == pager.getCurrentItem());
        }

        @Override
        public void onViewRecycled(@NonNull RecyclerView.ViewHolder h) {
            Page p = (Page) h.itemView;
            if (p.mc != null) p.mc.hide();
            if (p.video != null) p.video.stopPlayback();
        }
    }

    private final class Page extends FrameLayout {
        final ImageView image;
        final VideoView video;
        final TextView message;
        final View allow;
        final LinearLayout notice;
        /** This page's video controls (seek bar), or null. */
        MediaController mc;

        Page(Context ctx, boolean playable) {
            super(ctx);
            image = new ImageView(ctx);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            addView(image, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            if (playable) {
                video = new VideoView(ctx);
                addView(video, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
            } else video = null;
            notice = new LinearLayout(ctx);
            notice.setOrientation(LinearLayout.VERTICAL);
            notice.setGravity(Gravity.CENTER_HORIZONTAL);
            notice.setPadding(Ui.dp(ctx, 32), 0, Ui.dp(ctx, 32), 0);
            message = white(15);
            message.setGravity(Gravity.CENTER);
            notice.addView(message, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            allow = Ui.button(ctx, getString(R.string.mc_allow_folder), false, () -> pickFolder.launch(MediaFolders.DEFAULT_FOLDER));
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            alp.topMargin = Ui.dp(ctx, 16);
            notice.addView(allow, alp);
            notice.setVisibility(GONE);
            addView(notice, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        }

        void bind(MediaItem it, boolean selected) {
            notice.setVisibility(GONE);
            image.setImageDrawable(null);
            String key = it.name;
            setTag(key);
            if (video != null) video.setVisibility(VISIBLE);
            IO.execute(() -> {
                Uri uri = MediaThumbs.firstReadable(getContentResolver(), it);
                main.post(() -> {
                    if (!key.equals(getTag())) return;
                    if (uri != null) show(it, uri, selected);
                    else blocked(it, selected);
                });
            });
        }

        /** Can't open it: ask Instagram for the file's grant again, quietly; else offer the folder. */
        private void blocked(MediaItem it, boolean selected) {
            String key = it.name;
            if (MediaRegrant.mayAsk(it)) {
                MediaRegrant.ask(MediaViewerActivity.this, it, ok -> {
                    if (!key.equals(getTag())) return;
                    if (ok) bind(it, selected && pager.getCurrentItem() == items.indexOf(it));
                    else notice(it);
                });
                return;
            }
            notice(it);
        }

        private void notice(MediaItem it) {
            if (video != null) video.setVisibility(GONE);
            boolean folder = !MediaFolders.holdsDefault(MediaViewerActivity.this);
            message.setText(folder ? R.string.mc_allow_text : R.string.mc_file_gone);
            allow.setVisibility(folder ? VISIBLE : GONE);
            notice.setVisibility(VISIBLE);
        }

        private void show(MediaItem it, Uri uri, boolean selected) {
            if (video != null) {
                if (it.kind() == MediaName.Kind.AUDIO) {
                    image.setImageResource(R.drawable.ic_mic);
                    image.setScaleType(ImageView.ScaleType.CENTER);
                    image.setImageTintList(ColorStateList.valueOf(Color.WHITE));
                }
                if (mc != null) mc.hide();
                MediaController controls = new MediaController(getContext());
                mc = controls;
                controls.setAnchorView(this);
                video.setMediaController(controls);
                video.setOnErrorListener((mp, what, extra) -> {
                    message.setText(R.string.mc_no_player);
                    allow.setVisibility(GONE);
                    notice.setVisibility(VISIBLE);
                    return true;
                });
                video.setOnPreparedListener(mp -> {
                    mp.setLooping(it.kind() == MediaName.Kind.VIDEO);
                    // only the page on screen shows its controls (the next and previous ones load too)
                    if (items.indexOf(it) == pager.getCurrentItem()) controls.show(2500);
                });
                video.setVideoURI(uri);
                if (selected) { playing = video; video.start(); }
                return;
            }
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            image.setImageTintList(null);
            int max = Math.max(getResources().getDisplayMetrics().widthPixels, 1080);
            String key = it.name;
            IO.execute(() -> {
                Bitmap b = null;
                try { b = MediaThumbs.decode(getContentResolver(), uri, max); } catch (Throwable ignored) { }
                Bitmap got = b;
                main.post(() -> {
                    if (!key.equals(getTag())) return;
                    if (got != null) image.setImageBitmap(got);
                    else notice(it);
                });
            });
        }
    }
}
