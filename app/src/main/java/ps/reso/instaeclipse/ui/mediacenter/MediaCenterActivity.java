package ps.reso.instaeclipse.ui.mediacenter;

import android.app.PendingIntent;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.database.ContentObserver;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.IntentSenderRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.mediacenter.MediaIndexDb;
import ps.reso.instaeclipse.mediacenter.MediaItem;
import ps.reso.instaeclipse.mediacenter.MediaName;
import ps.reso.instaeclipse.mediacenter.MediaQuery;
import ps.reso.instaeclipse.mediacenter.MediaIndexProvider;
import ps.reso.instaeclipse.mediacenter.MediaRetry;
import ps.reso.instaeclipse.ui.glass.Appearance;
import ps.reso.instaeclipse.ui.glass.GlassDialogs;
import ps.reso.instaeclipse.ui.kit.RowGroup;
import ps.reso.instaeclipse.ui.kit.ScreenHeader;
import ps.reso.instaeclipse.ui.kit.Ui;
import ps.reso.instaeclipse.utils.core.CommonUtils;

/**
 * Media Center: everything InstaEclipse downloaded, newest first, by day, as a grid. Filters,
 * search, favourites, failed downloads with Try again, select to share or delete, and a viewer.
 * Reads the companion's own index (MediaIndexDb) and the folders it may open (MediaFolders).
 */
public final class MediaCenterActivity extends AppCompatActivity {

    /** From Instagram: the account the Media Center was opened from (a user id). */
    public static final String EXTRA_ACCOUNT = "account";
    private static final String KEY_FILTER = "filter";

    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable changed = this::reload;
    /** A download saved or failed while this screen is open (a retry finishing, an album arriving). */
    private final ContentObserver indexChanges = new ContentObserver(main) {
        @Override
        public void onChange(boolean selfChange) {
            main.removeCallbacks(changed);
            main.postDelayed(changed, 400);
        }
    };

    /** Handed to the viewer: the files it swipes through. */
    static List<MediaItem> viewerItems = new ArrayList<>();

    private MediaQuery.Filter filter = MediaQuery.Filter.ALL;
    private String search = "";
    private String account; // null = every account
    private List<MediaItem> all = new ArrayList<>();
    private MediaQuery.Result result;
    private final Set<Long> selected = new LinkedHashSet<>();
    private final Map<MediaName.Source, String> typeWords = new EnumMap<>(MediaName.Source.class);

    private TextView summary, empty, selectedLabel;
    private LinearLayout header, selectionBar, accountsRow, accessCard;
    private HorizontalScrollView accountsScroll;
    private EditText searchBox;
    private RecyclerView grid;
    private Adapter adapter;
    private boolean scanned;
    /** Whether the companion may open Download/InstaEclipse (checked at each reload). */
    private volatile boolean folderHeld;
    private final Runnable refreshTiles = () -> { if (adapter != null) adapter.notifyDataSetChanged(); };
    private ActivityResultLauncher<Uri> pickFolder;
    private ActivityResultLauncher<IntentSenderRequest> askDelete;
    private List<MediaItem> pendingGalleryDelete = new ArrayList<>();

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(Appearance.wrapBase(base));
    }

    @Override
    protected void onCreate(@Nullable Bundle state) {
        Appearance.applyTheme(this);
        super.onCreate(state);
        Appearance.apply(this);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        for (MediaName.Source s : MediaName.Source.values()) typeWords.put(s, getString(typeLabel(s)));
        if (state != null) {
            try { filter = MediaQuery.Filter.valueOf(state.getString(KEY_FILTER, "ALL")); } catch (Exception ignored) { }
        }
        String from = getIntent().getStringExtra(EXTRA_ACCOUNT);
        if (from != null && from.matches("\\d{1,32}")
                && CommonUtils.companionCache(this).getBoolean("mediaCenterByAccount", false)) account = from;

        pickFolder = registerForActivityResult(new ActivityResultContracts.OpenDocumentTree(), uri -> {
            if (uri == null) return;
            try {
                getContentResolver().takePersistableUriPermission(uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (SecurityException e) { return; }
            MediaFolders.add(this, uri);
            rescan(true);
        });
        askDelete = registerForActivityResult(new ActivityResultContracts.StartIntentSenderForResult(), r -> {
            if (r.getResultCode() == RESULT_OK && !pendingGalleryDelete.isEmpty()) {
                List<Long> ids = new ArrayList<>();
                for (MediaItem it : pendingGalleryDelete) ids.add(it.id);
                IO.execute(() -> { MediaIndexDb.get(this).delete(ids); main.post(this::reload); });
            }
            pendingGalleryDelete = new ArrayList<>();
        });

        setContentView(build());
        reload();
        rescan(false);
    }

    @Override
    protected void onStart() {
        super.onStart();
        MediaRegrant.retryRefused();
        try { getContentResolver().registerContentObserver(MediaIndexProvider.URI, false, indexChanges); } catch (Throwable ignored) { }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (scanned) reload();
    }

    @Override
    protected void onStop() {
        main.removeCallbacks(changed);
        try { getContentResolver().unregisterContentObserver(indexChanges); } catch (Throwable ignored) { }
        super.onStop();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        out.putString(KEY_FILTER, filter.name());
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        if (!selected.isEmpty()) { clearSelection(); return; }
        if (searchBox.getVisibility() == View.VISIBLE) { closeSearch(); return; }
        super.onBackPressed();
    }

    // ---- layout ----

    private View build() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);

        header = ScreenHeader.sub(this, getString(R.string.mc_title), " ", this::finish);
        LinearLayout line = (LinearLayout) header.getChildAt(0);
        line.addView(ScreenHeader.iconButton(this, R.drawable.m3_search, R.string.mc_search, this::openSearch),
                new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
        line.addView(ScreenHeader.iconButton(this, R.drawable.ic_ui_refresh, R.string.mc_rescan, () -> rescan(true)),
                new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
        summary = (TextView) header.getChildAt(1);
        column.addView(header, Ui.matchWrap());

        selectionBar = new LinearLayout(this);
        selectionBar.setGravity(Gravity.CENTER_VERTICAL);
        selectionBar.setPaddingRelative(Ui.dp(this, 8), Ui.dp(this, 9), Ui.dp(this, 8), Ui.dp(this, 10));
        selectionBar.addView(ScreenHeader.iconButton(this, R.drawable.m3_close, R.string.ui_back, this::clearSelection),
                new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
        selectedLabel = Ui.text(this, R.style.TextAppearance_IE_M3_Row, "");
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        sl.setMarginStart(Ui.dp(this, 12));
        selectionBar.addView(selectedLabel, sl);
        int[][] actions = {{R.drawable.m3_check, R.string.mc_select_all}, {R.drawable.m3_share, R.string.mc_share},
                {R.drawable.ic_ui_star, R.string.mc_favourite}, {R.drawable.ic_ui_delete, R.string.mc_delete}};
        Runnable[] runs = {this::selectAll, this::shareSelected, this::favouriteSelected, this::deleteSelected};
        for (int i = 0; i < actions.length; i++)
            selectionBar.addView(ScreenHeader.iconButton(this, actions[i][0], actions[i][1], runs[i]),
                    new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
        selectionBar.setVisibility(View.GONE);
        column.addView(selectionBar, Ui.matchWrap());

        searchBox = new EditText(this);
        searchBox.setHint(R.string.mc_search_hint);
        searchBox.setSingleLine(true);
        searchBox.setTextAppearance(R.style.TextAppearance_IE_M3_Row);
        searchBox.setPaddingRelative(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));
        GradientDrawable sb = new GradientDrawable();
        sb.setColor(Ui.rowColor(this));
        sb.setCornerRadius(Ui.dp(this, 24));
        searchBox.setBackground(sb);
        searchBox.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) { search = s.toString(); show(); }
        });
        searchBox.setVisibility(View.GONE);
        LinearLayout.LayoutParams slp = Ui.matchWrap();
        slp.setMargins(Ui.dp(this, 16), 0, Ui.dp(this, 16), Ui.dp(this, 8));
        column.addView(searchBox, slp);

        column.addView(chips(), Ui.matchWrap());

        accountsScroll = new HorizontalScrollView(this);
        accountsScroll.setHorizontalScrollBarEnabled(false);
        accountsRow = new LinearLayout(this);
        accountsRow.setPaddingRelative(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
        accountsScroll.addView(accountsRow);
        accountsScroll.setVisibility(View.GONE);
        column.addView(accountsScroll, Ui.matchWrap());

        accessCard = new LinearLayout(this);
        accessCard.setOrientation(LinearLayout.VERTICAL);
        RowGroup g = Ui.group(this);
        TextView at = Ui.text(this, R.style.TextAppearance_IE_M3_Row, getString(R.string.mc_access_title));
        at.setPaddingRelative(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), 0);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(at);
        TextView ax = Ui.text(this, R.style.TextAppearance_IE_M3_Support, getString(R.string.mc_access_text));
        ax.setPaddingRelative(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 16), Ui.dp(this, 4));
        box.addView(ax);
        View btn = Ui.button(this, getString(R.string.mc_access_button), false, () -> pickFolder.launch(MediaFolders.DEFAULT_FOLDER));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.setMarginStart(Ui.dp(this, 16));
        blp.bottomMargin = Ui.dp(this, 10);
        box.addView(btn, blp);
        g.addView(box, Ui.matchWrap());
        accessCard.addView(g, Ui.matchWrap());
        accessCard.setVisibility(View.GONE);
        LinearLayout.LayoutParams alp = Ui.matchWrap();
        alp.setMargins(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 16), Ui.dp(this, 8));
        column.addView(accessCard, alp);

        FrameLayout body = new FrameLayout(this);
        grid = new RecyclerView(this);
        grid.setClipToPadding(false);
        grid.setPadding(0, 0, 0, Ui.dp(this, 24));
        GridLayoutManager lm = new GridLayoutManager(this, 3);
        lm.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override public int getSpanSize(int position) { return adapter.isHeader(position) ? 3 : 1; }
        });
        grid.setLayoutManager(lm);
        adapter = new Adapter();
        grid.setAdapter(adapter);
        body.addView(grid, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        empty = Ui.text(this, R.style.TextAppearance_IE_M3_Note, getString(R.string.mc_empty));
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(Ui.dp(this, 32), Ui.dp(this, 48), Ui.dp(this, 32), 0);
        empty.setVisibility(View.GONE);
        body.addView(empty, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        column.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        FrameLayout root = new FrameLayout(this);
        root.addView(column);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime.bottom));
            return WindowInsetsCompat.CONSUMED;
        });
        Appearance.applySystemBars(this);
        Appearance.applyStatusBarVisibility(this);
        return root;
    }

    private View chips() {
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        ChipGroup group = new ChipGroup(this);
        group.setSingleSelection(true);
        group.setSelectionRequired(true);
        group.setSingleLine(true);
        group.setPaddingRelative(Ui.dp(this, 16), 0, Ui.dp(this, 16), Ui.dp(this, 4));
        int[] labels = {R.string.mc_filter_all, R.string.mc_filter_photos, R.string.mc_filter_videos,
                R.string.mc_filter_audio, R.string.mc_filter_favourites, R.string.mc_filter_failed};
        MediaQuery.Filter[] values = MediaQuery.Filter.values();
        for (int i = 0; i < labels.length; i++) {
            Chip c = new Chip(this, null, com.google.android.material.R.attr.chipStyle);
            c.setText(labels[i]);
            c.setCheckable(true);
            c.setCheckedIconVisible(false);
            c.setId(View.generateViewId());
            MediaQuery.Filter f = values[i];
            c.setChecked(f == filter);
            c.setOnCheckedChangeListener((b, on) -> { if (on) { filter = f; clearSelection(); show(); } });
            group.addView(c);
        }
        scroll.addView(group);
        return scroll;
    }

    private void accountChips() {
        Map<String, String> accounts = new java.util.LinkedHashMap<>();
        for (MediaItem it : all) if (it.account != null && accounts.get(it.account) == null) accounts.put(it.account, it.accountName);
        boolean fromInstagram = getIntent().getStringExtra(EXTRA_ACCOUNT) != null && account != null;
        if (accounts.size() < 2 || fromInstagram) { accountsScroll.setVisibility(View.GONE); return; }
        accountsRow.removeAllViews();
        ChipGroup group = new ChipGroup(this);
        group.setSingleSelection(true);
        group.setSelectionRequired(true);
        group.setSingleLine(true);
        addAccountChip(group, getString(R.string.mc_all_accounts), null);
        for (Map.Entry<String, String> e : accounts.entrySet())
            addAccountChip(group, e.getValue() != null ? "@" + e.getValue() : getString(R.string.an_account, e.getKey()), e.getKey());
        accountsRow.addView(group);
        accountsScroll.setVisibility(View.VISIBLE);
    }

    private void addAccountChip(ChipGroup group, String label, String id) {
        Chip c = new Chip(this, null, com.google.android.material.R.attr.chipStyle);
        c.setText(label);
        c.setCheckable(true);
        c.setCheckedIconVisible(false);
        c.setId(View.generateViewId());
        c.setChecked(id == null ? account == null : id.equals(account));
        c.setOnCheckedChangeListener((b, on) -> { if (on) { account = id; show(); } });
        group.addView(c);
    }

    // ---- data ----

    private void reload() {
        IO.execute(() -> {
            List<MediaItem> items = MediaIndexDb.get(this).all();
            boolean access = MediaFolders.needsAccess(this, items);
            folderHeld = MediaFolders.holdsDefault(this);
            main.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                all = items;
                accessCard.setVisibility(access ? View.VISIBLE : View.GONE);
                accountChips();
                show();
            });
        });
    }

    private void rescan(boolean tell) {
        if (tell) Ui.toast(this, R.string.mc_scanning);
        IO.execute(() -> {
            int n = MediaFolders.scan(this);
            main.post(() -> {
                scanned = true;
                if (isFinishing() || isDestroyed()) return;
                if (tell) ps.reso.instaeclipse.utils.toast.IeToast.makeText(this, getString(R.string.mc_found, n),
                        android.widget.Toast.LENGTH_SHORT).show();
                reload();
            });
        });
    }

    private void show() {
        result = MediaQuery.run(all, filter, search, account, typeWords, TimeZone.getDefault());
        summary.setText(getResources().getQuantityString(R.plurals.mc_files, result.items.size(), result.items.size(), MediaQuery.size(result.bytes)));
        adapter.set(result);
        boolean none = result.items.isEmpty();
        empty.setText(all.isEmpty() ? R.string.mc_empty : R.string.mc_empty_filter);
        empty.setVisibility(none ? View.VISIBLE : View.GONE);
    }

    // ---- search ----

    private void openSearch() {
        searchBox.setVisibility(View.VISIBLE);
        searchBox.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(searchBox, InputMethodManager.SHOW_IMPLICIT);
    }

    private void closeSearch() {
        searchBox.setText("");
        searchBox.setVisibility(View.GONE);
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(searchBox.getWindowToken(), 0);
    }

    // ---- selection ----

    private void toggle(MediaQuery.Tile t) {
        boolean on = !selected.contains(t.item.id);
        for (MediaItem it : t.items) { if (on) selected.add(it.id); else selected.remove(it.id); }
        updateSelection();
    }

    private void selectAll() {
        if (result == null) return;
        for (MediaItem it : result.items) selected.add(it.id);
        updateSelection();
    }

    private void clearSelection() {
        if (selected.isEmpty()) return;
        selected.clear();
        updateSelection();
    }

    private void updateSelection() {
        boolean on = !selected.isEmpty();
        selectionBar.setVisibility(on ? View.VISIBLE : View.GONE);
        header.setVisibility(on ? View.GONE : View.VISIBLE);
        selectedLabel.setText(getString(R.string.mc_selected, selected.size()));
        adapter.notifyDataSetChanged();
    }

    private List<MediaItem> selectedItems() {
        List<MediaItem> out = new ArrayList<>();
        for (MediaItem it : all) if (selected.contains(it.id)) out.add(it);
        return out;
    }

    private void shareSelected() {
        share(this, selectedItems());
    }

    private void favouriteSelected() {
        List<MediaItem> items = selectedItems();
        boolean allFav = true;
        for (MediaItem it : items) allFav &= it.favourite;
        boolean on = !allFav;
        List<Long> ids = new ArrayList<>(selected);
        IO.execute(() -> { MediaIndexDb.get(this).setFavourite(ids, on); main.post(() -> { clearSelection(); reload(); }); });
    }

    private void deleteSelected() {
        List<MediaItem> items = selectedItems();
        if (items.isEmpty()) return;
        confirmDelete(items);
    }

    void confirmDelete(List<MediaItem> items) {
        GlassDialogs.builder(this)
                .setTitle(getString(R.string.mc_delete_title, items.size()))
                .setMessage(R.string.mc_delete_text)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.mc_delete, (d, w) -> delete(items))
                .show();
    }

    private void delete(List<MediaItem> items) {
        IO.execute(() -> {
            List<Long> gone = new ArrayList<>();
            List<MediaItem> gallery = new ArrayList<>();
            int failed = 0;
            for (MediaItem it : items) {
                if (it.failed() || MediaFolders.delete(this, it)) { gone.add(it.id); MediaThumbs.forget(it); }
                else if (it.savedUri != null && Build.VERSION.SDK_INT >= 30) gallery.add(it);
                else failed++;
            }
            MediaIndexDb.get(this).delete(gone);
            int f = failed;
            main.post(() -> {
                clearSelection();
                reload();
                if (!gallery.isEmpty() && Build.VERSION.SDK_INT >= 30) askGalleryDelete(gallery);
                if (f > 0) ps.reso.instaeclipse.utils.toast.IeToast.makeText(this,
                        getString(R.string.mc_delete_some, gone.size(), f), android.widget.Toast.LENGTH_LONG).show();
                else if (!gone.isEmpty()) ps.reso.instaeclipse.utils.toast.IeToast.makeText(this,
                        getString(R.string.mc_deleted, gone.size()), android.widget.Toast.LENGTH_SHORT).show();
            });
        });
    }

    /** Files Instagram saved in the gallery: Android itself asks before they are deleted (API 30+). */
    @androidx.annotation.RequiresApi(30)
    private void askGalleryDelete(List<MediaItem> items) {
        try {
            List<Uri> uris = new ArrayList<>();
            for (MediaItem it : items) uris.add(Uri.parse(it.savedUri));
            PendingIntent pi = MediaStore.createDeleteRequest(getContentResolver(), uris);
            pendingGalleryDelete = items;
            askDelete.launch(new IntentSenderRequest.Builder(pi.getIntentSender()).build());
        } catch (Throwable t) {
            Ui.toast(this, R.string.mc_cant_open);
        }
    }

    static void share(Context ctx, List<MediaItem> items) {
        ArrayList<Uri> uris = new ArrayList<>();
        for (MediaItem it : items) {
            Uri u = MediaThumbs.readable(it);
            if (u != null && !it.failed()) uris.add(u);
        }
        if (uris.isEmpty()) { Ui.toast(ctx, R.string.mc_cant_open); return; }
        Intent send;
        if (uris.size() == 1) {
            send = new Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.get(0));
            String mime = items.get(0).mime;
            send.setType(mime != null ? mime : "*/*");
        } else {
            send = new Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
            send.setType("*/*");
        }
        ClipData clip = ClipData.newRawUri("", uris.get(0));
        for (int i = 1; i < uris.size(); i++) clip.addItem(new ClipData.Item(uris.get(i)));
        send.setClipData(clip);
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        Ui.start(ctx, Intent.createChooser(send, ctx.getString(R.string.mc_share)));
    }

    // ---- opening ----

    private void open(MediaQuery.Tile t) {
        if (!selected.isEmpty()) { toggle(t); return; }
        if (t.item.failed()) { failedDialog(t.item); return; }
        viewerItems = new ArrayList<>(result.items);
        int at = viewerItems.indexOf(t.item);
        startActivity(new Intent(this, MediaViewerActivity.class).putExtra(MediaViewerActivity.EXTRA_AT, Math.max(0, at)));
    }

    private void failedDialog(MediaItem it) {
        StringBuilder msg = new StringBuilder(it.name);
        if (it.error != null) msg.append("\n\n").append(getString(R.string.mc_failed_because, it.error));
        boolean canRetry = it.retry != null && it.retryUntil > System.currentTimeMillis();
        // no retry kept: Instagram saved this one itself (no download folder), so only the post can redo it
        if (!canRetry) msg.append("\n\n").append(getString(it.retry != null ? R.string.mc_retry_gone : R.string.mc_retry_from_post));
        androidx.appcompat.app.AlertDialog.Builder b = GlassDialogs.builder(this)
                .setTitle(typeLabel(it.source()))
                .setMessage(msg.toString())
                .setNegativeButton(R.string.mc_delete, (d, w) -> IO.execute(() -> {
                    MediaIndexDb.get(this).delete(java.util.Collections.singletonList(it.id));
                    main.post(this::reload);
                }));
        if (canRetry) b.setPositiveButton(R.string.mc_retry, (d, w) -> retry(it));
        else if (it.link() != null) b.setPositiveButton(R.string.mc_open_post, (d, w) -> openInInstagram(this, it.link()));
        b.show();
    }

    private void retry(MediaItem it) {
        Intent i = MediaRetry.intent(this, it.retry);
        if (i == null) { Ui.toast(this, R.string.mc_retry_gone); return; }
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
            Ui.toast(this, R.string.mc_retrying);
        } catch (Throwable t) {
            Ui.toast(this, R.string.mc_retry_gone);
        }
    }

    /** Opens a link in Instagram when it's there, else in the browser. */
    static void openInInstagram(Context ctx, String link) {
        Intent view = new Intent(Intent.ACTION_VIEW, Uri.parse(link));
        for (String pkg : CommonUtils.SUPPORTED_PACKAGES) {
            try {
                ctx.getPackageManager().getPackageInfo(pkg, 0);
                ctx.startActivity(new Intent(view).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return;
            } catch (Throwable ignored) { }
        }
        Ui.openUrl(ctx, link);
    }

    static int typeLabel(MediaName.Source s) {
        switch (s) {
            case POST: return R.string.mc_type_post;
            case REEL: return R.string.mc_type_reel;
            case STORY: return R.string.mc_type_story;
            case HIGHLIGHT: return R.string.mc_type_highlight;
            case COMMENT: return R.string.mc_type_comment;
            case DM: return R.string.mc_type_dm;
            case PROFILE: return R.string.mc_type_profile;
            default: return R.string.mc_type_other;
        }
    }

    // ---- grid ----

    private final class Adapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        private final List<Object> rows = new ArrayList<>(); // Long (day) or Tile

        void set(MediaQuery.Result r) {
            rows.clear();
            for (MediaQuery.Day d : r.days) {
                rows.add(d.day);
                rows.addAll(d.tiles);
            }
            notifyDataSetChanged();
        }

        boolean isHeader(int position) {
            return position >= 0 && position < rows.size() && rows.get(position) instanceof Long;
        }

        @Override public int getItemViewType(int position) { return isHeader(position) ? 0 : 1; }
        @Override public int getItemCount() { return rows.size(); }

        @NonNull @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            if (type == 0) {
                TextView t = Ui.text(MediaCenterActivity.this, R.style.TextAppearance_IE_M3_Row, "");
                t.setTypeface(Typeface.DEFAULT_BOLD);
                t.setPaddingRelative(Ui.dp(MediaCenterActivity.this, 16), Ui.dp(MediaCenterActivity.this, 18),
                        Ui.dp(MediaCenterActivity.this, 16), Ui.dp(MediaCenterActivity.this, 8));
                t.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                return new RecyclerView.ViewHolder(t) { };
            }
            return new TileHolder(new TileView(MediaCenterActivity.this));
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder h, int position) {
            Object row = rows.get(position);
            if (row instanceof Long day) {
                ((TextView) h.itemView).setText(DateFormat.getDateInstance(DateFormat.FULL).format(new Date(day)));
                return;
            }
            MediaQuery.Tile t = (MediaQuery.Tile) row;
            TileView v = (TileView) h.itemView;
            v.bind(t, selected.contains(t.item.id));
            v.setOnClickListener(x -> open(t));
            v.setOnLongClickListener(x -> { toggle(t); return true; });
        }
    }

    private static final class TileHolder extends RecyclerView.ViewHolder {
        TileHolder(View v) { super(v); }
    }

    /** A square tile: the picture, its type, album size, favourite / failed / selected marks. */
    private final class TileView extends FrameLayout {
        final ImageView image, mark, check;
        final TextView type, album, fallback, length, allow;

        TileView(Context ctx) {
            super(ctx);
            int m = Ui.dp(ctx, 1);
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(m, m, m, m);
            setLayoutParams(lp);
            setBackgroundColor(Ui.rowColor(ctx));
            image = new ImageView(ctx);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            addView(image, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            fallback = Ui.text(ctx, R.style.TextAppearance_IE_M3_Support, "");
            fallback.setGravity(Gravity.CENTER);
            fallback.setPadding(Ui.dp(ctx, 6), 0, Ui.dp(ctx, 6), 0);
            addView(fallback, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            allow = new TextView(ctx);
            allow.setText(R.string.mc_allow_short);
            allow.setTextSize(12);
            allow.setTextColor(Appearance.color(ctx, com.google.android.material.R.attr.colorOnPrimary));
            allow.setPadding(Ui.dp(ctx, 10), Ui.dp(ctx, 5), Ui.dp(ctx, 10), Ui.dp(ctx, 6));
            GradientDrawable ab = new GradientDrawable();
            ab.setColor(Appearance.color(ctx, androidx.appcompat.R.attr.colorPrimary));
            ab.setCornerRadius(Ui.dp(ctx, 16));
            allow.setBackground(ab);
            allow.setContentDescription(getString(R.string.mc_allow_folder));
            allow.setOnClickListener(v -> pickFolder.launch(MediaFolders.DEFAULT_FOLDER));
            allow.setVisibility(GONE);
            LayoutParams alw = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            alw.bottomMargin = Ui.dp(ctx, 34);
            addView(allow, alw);
            type = badge(ctx);
            addView(type, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START));
            album = badge(ctx);
            addView(album, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END));
            length = badge(ctx);
            LayoutParams llp = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
            llp.setMargins(0, 0, Ui.dp(ctx, 6), Ui.dp(ctx, 6));
            addView(length, llp);
            mark = new ImageView(ctx);
            mark.setImageTintList(ColorStateList.valueOf(Color.WHITE));
            int s = Ui.dp(ctx, 22);
            LayoutParams mlp = new LayoutParams(s, s, Gravity.BOTTOM | Gravity.START);
            mlp.setMargins(Ui.dp(ctx, 6), 0, 0, Ui.dp(ctx, 6));
            addView(mark, mlp);
            check = new ImageView(ctx);
            check.setImageResource(R.drawable.m3_check);
            check.setImageTintList(ColorStateList.valueOf(Color.WHITE));
            GradientDrawable cb = new GradientDrawable();
            cb.setShape(GradientDrawable.OVAL);
            cb.setColor(Appearance.color(ctx, androidx.appcompat.R.attr.colorPrimary));
            check.setBackground(cb);
            check.setPadding(Ui.dp(ctx, 3), Ui.dp(ctx, 3), Ui.dp(ctx, 3), Ui.dp(ctx, 3));
            LayoutParams clp = new LayoutParams(Ui.dp(ctx, 26), Ui.dp(ctx, 26), Gravity.BOTTOM | Gravity.END);
            clp.setMargins(0, 0, Ui.dp(ctx, 6), Ui.dp(ctx, 6));
            addView(check, clp);
        }

        private TextView badge(Context ctx) {
            TextView t = new TextView(ctx);
            t.setTextColor(Color.WHITE);
            t.setTextSize(12);
            t.setPadding(Ui.dp(ctx, 8), Ui.dp(ctx, 2), Ui.dp(ctx, 8), Ui.dp(ctx, 3));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0x99000000);
            bg.setCornerRadius(Ui.dp(ctx, 12));
            t.setBackground(bg);
            LayoutParams lp = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            t.setLayoutParams(lp);
            return t;
        }

        @Override
        protected void onMeasure(int w, int h) {
            super.onMeasure(w, w); // square
        }

        /** The folder button under the name; the name moves up to make room. */
        private void showAllow(boolean on) {
            allow.setVisibility(on ? VISIBLE : GONE);
            int side = Ui.dp(getContext(), 6);
            fallback.setPadding(side, 0, side, on ? Ui.dp(getContext(), 48) : 0);
        }

        void bind(MediaQuery.Tile t, boolean isSelected) {
            MediaItem it = t.item;
            ((LayoutParams) type.getLayoutParams()).setMargins(Ui.dp(getContext(), 6), Ui.dp(getContext(), 6), 0, 0);
            ((LayoutParams) album.getLayoutParams()).setMargins(0, Ui.dp(getContext(), 6), Ui.dp(getContext(), 6), 0);
            type.setText(typeLabel(it.source()));
            album.setVisibility(t.count() > 1 ? VISIBLE : GONE);
            album.setText("❐ " + t.count());
            fallback.setVisibility(GONE);
            showAllow(false);
            setTag(it.name);
            MediaName.Kind kind = it.kind();
            if (it.failed()) {
                mark.setImageResource(R.drawable.ic_ui_error);
                mark.setVisibility(VISIBLE);
            } else if (it.favourite) {
                mark.setImageResource(R.drawable.ic_ui_heart);
                mark.setVisibility(VISIBLE);
            } else if (kind == MediaName.Kind.VIDEO) {
                mark.setImageResource(R.drawable.m3_reel);
                mark.setVisibility(VISIBLE);
            } else mark.setVisibility(GONE);
            check.setVisibility(isSelected ? VISIBLE : GONE);
            image.setAlpha(isSelected ? 0.6f : 1f);
            length.setVisibility(GONE);
            String label = kind == MediaName.Kind.AUDIO ? "♪ " + (it.author != null ? "@" + it.author : it.name)
                    : it.failed() ? (it.author != null ? "@" + it.author : it.name) : (it.author != null ? "@" + it.author : "");
            if (it.failed()) {
                image.setImageDrawable(null);
                fallback.setText(label);
                fallback.setVisibility(VISIBLE);
                return;
            }
            MediaThumbs.load(image, it, () -> {
                fallback.setText(label.isEmpty() ? it.name : label);
                fallback.setVisibility(VISIBLE);
                if (kind == MediaName.Kind.AUDIO) return; // never has a picture
                if (MediaRegrant.mayAsk(it)) {
                    // quietly ask Instagram to let the companion open its file again
                    MediaRegrant.ask(MediaCenterActivity.this, it, ok -> {
                        if (!it.name.equals(getTag())) return;
                        if (ok) { main.removeCallbacks(refreshTiles); main.postDelayed(refreshTiles, 120); }
                        else showAllow(!folderHeld);
                    });
                } else showAllow(!folderHeld);
            }, ms -> {
                if (kind != MediaName.Kind.VIDEO || isSelected) return;
                length.setText(MediaThumbs.length(ms));
                length.setVisibility(VISIBLE);
            });
        }
    }
}
