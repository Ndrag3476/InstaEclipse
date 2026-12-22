package ps.reso.instaeclipse.fragments;

import ps.reso.instaeclipse.utils.toast.IeToast;

import ps.reso.instaeclipse.utils.dialog.LimitDialogs;
import ps.reso.instaeclipse.ui.glass.GlassDialogs;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.transition.AutoTransition;
import android.transition.TransitionManager;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.color.MaterialColors;
import ps.reso.instaeclipse.ui.glass.Appearance;
import ps.reso.instaeclipse.ui.glass.AppearanceActivity;
import ps.reso.instaeclipse.ui.glass.Motion;
import ps.reso.instaeclipse.ui.kit.PageTurn;
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Scanner;
import java.util.Set;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.ui.kit.RowGroup;
import ps.reso.instaeclipse.ui.kit.Ui;
import ps.reso.instaeclipse.mods.location.LocationPickerActivity;
import ps.reso.instaeclipse.mods.ui.GlassConfig;
import ps.reso.instaeclipse.ui.glass.LiquidGlassStudioActivity;
import ps.reso.instaeclipse.ui.theme.ThemeCustomizerActivity;

public class FeaturesFragment extends Fragment {

    private SharedPreferences localCache;
    private View fragmentView;
    private RecyclerView recyclerFeatures;
    private FeatureAdapter adapter;
    private TextView tvHeaderTitle;
    private TextView tvHeaderSubtitle;
    private ImageButton btnBack;
    private View searchRow;
    private TextInputEditText etSearch;
    /** True while the search text is being changed programmatically (skip re-filtering). */
    private boolean suppressSearchWatcher = false;
    private ActivityResultLauncher<Uri> dirPickerLauncher;
    private ActivityResultLauncher<Uri> crashDirPickerLauncher;
    private ActivityResultLauncher<String[]> restoreFileLauncher;
    private ActivityResultLauncher<String> notifPermLauncher;
    private String pendingNotificationFeatureKey;
    private ActivityResultLauncher<Intent> locationPickerLauncher;
    private ActivityResultLauncher<Intent> themeCustomizerLauncher;
    private ActivityResultLauncher<Intent> glassStudioLauncher;
    private ActivityResultLauncher<Intent> seekBarLauncher;

    private String currentMenu = "main";

    /** Search rebuilds are debounced so fast typing does not rebuild per keystroke. */
    private final android.os.Handler searchHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private String pendingSearchQuery = "";
    private final Runnable searchTask = () -> {
        if (!isAdded() || etSearch == null || etSearch.getText() == null) return;
        // A navigation in the debounce window clears the field silently; don't
        // let the stale task pull the user back to the search results.
        if (!pendingSearchQuery.equals(etSearch.getText().toString())) return;
        // Android restoring the empty field also lands here: an open section stays open.
        if (pendingSearchQuery.trim().isEmpty() && !"main".equals(currentMenu)) return;
        runSearch(pendingSearchQuery);
    };
    // STAGING SYSTEM: Holds changes before applying

    /** Nonce of the last ACTION_REQUEST_PREFS; replies without it are ignored (IpcSecurity). */
    private String prefsNonce;
    private ps.reso.instaeclipse.utils.ipc.ModuleReplies.Pending prefsReply, configReply;
    private ps.reso.instaeclipse.utils.ipc.ModuleReplies.Pending diagnosticReply;
    private String diagnosticNonce;

    /** Settings the Instagram on this phone has nothing for (SupportMemory): shown greyed out. */
    private Set<String> unsupported = java.util.Collections.emptySet();
    /** The Instagram the settings were last asked from. */
    private String askedPackage;

    private void readSupport() {
        unsupported = ps.reso.instaeclipse.utils.core.SupportMemory.unsupported(requireContext(),
                ps.reso.instaeclipse.utils.core.CommonUtils.activeInstagramPackage(requireContext()));
    }

    private boolean isSupported(FeatureItem item) {
        if (item.childKeys != null) return !unsupported.containsAll(item.childKeys);
        String key = item.supportKey != null ? item.supportKey : item.prefKey;
        return key == null || !unsupported.contains(key);
    }

    private final BroadcastReceiver prefsReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if ("ps.reso.instaeclipse.ACTION_SEND_PREFS".equals(intent.getAction())
                    && ps.reso.instaeclipse.utils.core.IpcSecurity.nonceMatches(prefsNonce, intent)) {
                Bundle bundle = intent.getExtras();
                if (bundle != null) {
                    ps.reso.instaeclipse.utils.core.SupportMemory.remember(context, askedPackage, bundle);
                    // Older builds stored the reply's nonce extra as if it were a setting.
                    localCache.edit().remove("pathJustSetLocally")
                            .remove(ps.reso.instaeclipse.utils.core.IpcSecurity.EXTRA_NONCE).apply();
                    // Instagram's values, minus the ones this app changed more recently (pending
                    // in Instagram, such as a folder just picked): see PrefsMerge.
                    ps.reso.instaeclipse.utils.core.InstagramCopies.received(context, askedPackage, bundle);
                    // Rebuild downloader/reels menus so the current value reflects immediately
                    readSupport();
                    if ("downloader".equals(currentMenu)) {
                        loadDownloaderMenu();
                    } else if ("reels".equals(currentMenu)) {
                        loadReelsMenu();
                    } else {
                        // Also recomputes the main-menu "N on" counts
                        refreshVisibleMenu();
                    }
                }
            }
        }
    };

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        restoreFileLauncher = registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
            if (uri == null) return;
            if (!ps.reso.instaeclipse.utils.core.FilePick.accepts(requireContext(), uri, ps.reso.instaeclipse.utils.core.FilePick.JSON_EXTS)) {
                ps.reso.instaeclipse.utils.core.FilePick.wrongFile(requireContext(), ".json");
                return;
            }
            // Bounded read (BrokerPayload.readConfig caps the size) instead of slurping an arbitrary
            // picked file into memory; only known, correctly typed settings are applied.
            try (InputStream is = requireContext().getContentResolver().openInputStream(uri)) {
                String json = ps.reso.instaeclipse.utils.ipc.BrokerPayload.readConfig(is);
                Map<String, Object> parsed = ps.reso.instaeclipse.utils.backup.SettingsRestore.parse(json);
                Map<String, Object> local = ps.reso.instaeclipse.utils.backup.SettingsRestore.parseCompanionLocal(json);
                if (parsed.isEmpty() && local.isEmpty()) throw new IllegalArgumentException(getString(R.string.json_not_valid));
                // Extreme Mode locks the distraction switches until reinstall (or the Focus Lock
                // ends): an older backup must not switch them back on.
                boolean locked = ps.reso.instaeclipse.utils.backup.SettingsRestore.isLocked(
                        localCache.getBoolean("isExtremeMode", false),
                        localCache.getString("focusLockUntil", ""), System.currentTimeMillis());
                Map<String, Object> restored = ps.reso.instaeclipse.utils.backup.SettingsRestore.filterLocked(parsed, locked);
                // Keys kept out by Extreme Mode / Focus Lock are reported in the
                // confirm dialog, before anything is applied.
                int lockedSkipped = parsed.size() - restored.size();
                String restoreMessage = getString(R.string.restore_confirm_message, restored.size() + local.size());
                if (lockedSkipped > 0) {
                    restoreMessage += " " + getString(R.string.restore_locked_skipped, lockedSkipped);
                }
                ps.reso.instaeclipse.ui.glass.GlassDialogs.builder(requireContext())
                        .setTitle(R.string.restore_confirm_title)
                        .setMessage(restoreMessage)
                        .setPositiveButton(android.R.string.ok, (dialog, which) -> applyRestore(local, restored))
                        .setNegativeButton(android.R.string.cancel, null)
                        .show();
            } catch (Exception e) {
                ps.reso.instaeclipse.utils.toast.IeToast.makeText(requireContext(), e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        });

        notifPermLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(), granted -> {
                    String key = pendingNotificationFeatureKey;
                    pendingNotificationFeatureKey = null;
                    if (key == null || !isAdded()) return;
                    if (granted) applySwitches(true, key);
                    else ps.reso.instaeclipse.utils.toast.IeToast.makeText(
                            requireContext(), R.string.feat_download_notifications_denied, Toast.LENGTH_SHORT).show();
                    refreshVisibleMenu();
                });

        locationPickerLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(), result -> {
                    if (result == null || result.getData() == null) return;
                    Intent data = result.getData();
                    double lat = data.getDoubleExtra(LocationPickerActivity.RESULT_LAT, 0.0);
                    double lng = data.getDoubleExtra(LocationPickerActivity.RESULT_LNG, 0.0);
                    SharedPreferences.Editor ed = localCache.edit();
                    ed.putString("spoofLat", String.valueOf(lat));
                    ed.putString("spoofLng", String.valueOf(lng));
                    ed.commit();
                    makeLocalCacheWorldReadable();

                    Intent b1 = new Intent("ps.reso.instaeclipse.ACTION_UPDATE_PREF_STRING");
                    b1.putExtra("key", "spoofLat");
                    b1.putExtra("value", String.valueOf(lat));
                    ps.reso.instaeclipse.utils.core.CommonUtils.broadcastToInstagram(requireContext(), b1);

                    Intent b2 = new Intent("ps.reso.instaeclipse.ACTION_UPDATE_PREF_STRING");
                    b2.putExtra("key", "spoofLng");
                    b2.putExtra("value", String.valueOf(lng));
                    ps.reso.instaeclipse.utils.core.CommonUtils.broadcastToInstagram(requireContext(), b2);

                    if ("location".equals(currentMenu)) loadLocationMenu();
                });

        themeCustomizerLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(), result -> {
                    if ("theme".equals(currentMenu)) loadThemeMenu();
                });

        seekBarLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(), result -> {
                    if ("reels".equals(currentMenu)) loadReelsMenu();
                });
        glassStudioLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(), result -> {
                    if ("glass".equals(currentMenu)) loadGlassMenu();
                });

        // Crash-report folder: only the companion writes there (CrashReportProvider), so it is
        // not pushed to Instagram.
        crashDirPickerLauncher = registerForActivityResult(new ActivityResultContracts.OpenDocumentTree(), uri -> {
            if (uri == null) return;
            android.content.ContentResolver cr = requireContext().getContentResolver();
            if (!ps.reso.instaeclipse.utils.download.SafGrants.take(cr, uri)) {
                ps.reso.instaeclipse.utils.toast.IeToast.makeText(requireContext(), getString(R.string.ie_crash_folder_failed), Toast.LENGTH_SHORT).show();
                return;
            }
            ps.reso.instaeclipse.utils.download.SafGrants.releaseReplaced(cr, localCache,
                    localCache.getString(ps.reso.instaeclipse.utils.crash.CrashReportProvider.PREF_URI, ""),
                    uri.toString(), localCache.getString("downloaderCustomUri", ""));
            String path = uri.getPath();
            path = path != null
                    ? path.replace("/tree/primary:", "/storage/emulated/0/").replace("/document/primary:", "/storage/emulated/0/")
                    : uri.toString();
            localCache.edit()
                    .putString(ps.reso.instaeclipse.utils.crash.CrashReportProvider.PREF_URI, uri.toString())
                    .putString(ps.reso.instaeclipse.utils.crash.CrashReportProvider.PREF_PATH, path)
                    .commit();
            ps.reso.instaeclipse.utils.toast.IeToast.makeText(requireContext(), getString(R.string.ie_crash_folder_updated), Toast.LENGTH_SHORT).show();
            if ("app".equals(currentMenu)) loadAppMenu();
        });

        dirPickerLauncher = registerForActivityResult(new ActivityResultContracts.OpenDocumentTree(), uri -> {
            if (uri != null) {
                android.content.ContentResolver cr = requireContext().getContentResolver();
                if (!ps.reso.instaeclipse.utils.download.SafGrants.take(cr, uri)) {
                    // Some providers return a tree without a persistable grant; it would be lost
                    // on the next reboot, so don't save it (this used to crash the companion).
                    ps.reso.instaeclipse.utils.toast.IeToast.makeText(requireContext(), getString(R.string.ie_crash_folder_failed), Toast.LENGTH_SHORT).show();
                    return;
                }
                ps.reso.instaeclipse.utils.download.SafGrants.releaseReplaced(cr, localCache,
                        localCache.getString("downloaderCustomUri", ""), uri.toString(),
                        localCache.getString(ps.reso.instaeclipse.utils.crash.CrashReportProvider.PREF_URI, ""));

                String uriString = uri.toString();
                String path = uri.getPath();

                if (path != null) {
                    path = path.replace("/tree/primary:", "/storage/emulated/0/");
                    path = path.replace("/document/primary:", "/storage/emulated/0/");
                } else {
                    path = uriString;
                }

                // The stamp sent below keeps Instagram's next answer from bringing the old path back.
                // commit() (not apply()) ensures the XML is flushed to disk before we make it
                // world-readable so the module's XSharedPreferences can pick it up on cold start.
                SharedPreferences.Editor editor = localCache.edit();
                editor.putString("downloaderCustomUri", uriString);
                editor.putString("downloaderCustomPath", path);
                editor.commit();
                ps.reso.instaeclipse.utils.core.BackgroundAccess.askIfNeeded(requireContext(), localCache, true);
                makeLocalCacheWorldReadable();

                Intent intentUri = new Intent("ps.reso.instaeclipse.ACTION_UPDATE_PREF_STRING");
                intentUri.putExtra("key", "downloaderCustomUri");
                intentUri.putExtra("value", uriString);
                ps.reso.instaeclipse.utils.core.CommonUtils.broadcastToInstagram(requireContext(), intentUri);

                Intent intentPath = new Intent("ps.reso.instaeclipse.ACTION_UPDATE_PREF_STRING");
                intentPath.putExtra("key", "downloaderCustomPath");
                intentPath.putExtra("value", path);
                ps.reso.instaeclipse.utils.core.CommonUtils.broadcastToInstagram(requireContext(), intentPath);

                ps.reso.instaeclipse.utils.toast.IeToast.makeText(requireContext(), getString(R.string.ig_toast_download_folder_updated), Toast.LENGTH_SHORT).show();

                if ("downloader".equals(currentMenu)) {
                    loadDownloaderMenu();
                }
            }
        });
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        String restoredMenu = null;
        if (savedInstanceState != null) {
            restoredMenu = savedInstanceState.getString("current_menu");
        }
        fragmentView = inflater.inflate(R.layout.fragment_features, container, false);
        localCache = ps.reso.instaeclipse.utils.core.CommonUtils.companionCache(requireContext());
        ps.reso.instaeclipse.utils.core.SettingsManager.migrateInstantsHistory(localCache);
        readSupport();
        if (ps.reso.instaeclipse.utils.core.BackgroundAccess.needsStoragePermission()
                && ContextCompat.checkSelfPermission(requireContext(), android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, 0x5E);
        }
        // Downloads to a chosen folder need this app to start from Instagram, and the folder's grant.
        String folder = localCache.getString("downloaderCustomUri", "");
        if (ps.reso.instaeclipse.utils.core.BackgroundAccess.folderGrantLost(requireContext(), folder))
            ps.reso.instaeclipse.utils.core.BackgroundAccess.askToRechooseFolder(requireContext(), () -> dirPickerLauncher.launch(null));
        else if (!folder.isEmpty())
            ps.reso.instaeclipse.utils.core.BackgroundAccess.askIfNeeded(requireContext(), localCache, false);

        recyclerFeatures = fragmentView.findViewById(R.id.recycler_features);
        recyclerFeatures.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(requireContext()));
        recyclerFeatures.addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override public void getItemOffsets(@NonNull android.graphics.Rect out, @NonNull View view,
                                                 @NonNull RecyclerView parent, @NonNull RecyclerView.State state) {
                int at = parent.getChildAdapterPosition(view);
                if (at >= 0 && adapter.items.get(at).segmentPosition > 0) out.top = Ui.dp(view.getContext(), 3);
            }
        });
        // Disable change animations so conditional enabled/alpha updates are instant, not crossfaded
        recyclerFeatures.setItemAnimator(null);
        adapter = new FeatureAdapter();
        recyclerFeatures.setAdapter(adapter);

        tvHeaderTitle = fragmentView.findViewById(R.id.tv_header_title);
        tvHeaderSubtitle = fragmentView.findViewById(R.id.tv_header_subtitle);
        btnBack = fragmentView.findViewById(R.id.btn_back);

        searchRow = fragmentView.findViewById(R.id.search_row);
        etSearch = fragmentView.findViewById(R.id.et_search);
        etSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                if (suppressSearchWatcher) return;
                pendingSearchQuery = s.toString();
                searchHandler.removeCallbacks(searchTask);
                searchHandler.postDelayed(searchTask, 120);
            }
        });
        etSearch.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                hideKeyboard();
                etSearch.clearFocus();
                return true;
            }
            return false;
        });
        // Dismiss the keyboard once the user starts scrolling through results
        recyclerFeatures.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(@NonNull RecyclerView rv, int newState) {
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING && etSearch.hasFocus()) {
                    hideKeyboard();
                    etSearch.clearFocus();
                }
            }
        });

        btnBack.setOnClickListener(v -> leaveSection());

        requireActivity().getOnBackPressedDispatcher().addCallback(getViewLifecycleOwner(), new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                // Tabs stay STARTED while hidden, so this callback also sees Back on other tabs.
                if (isHidden()) {
                    passThrough();
                } else if (!"main".equals(currentMenu)) {
                    leaveSection();
                } else if (isSearching()) {
                    // Back while searching clears the query (the watcher restores the main menu)
                    etSearch.setText("");
                    etSearch.clearFocus();
                    hideKeyboard();
                } else {
                    passThrough();
                }
            }

            /** Lets the activity handle Back, then re-arms: on API 31+ a task's first activity is only moved
             *  to the back, so leaving this disabled would break Back in sub-menus afterwards. */
            private void passThrough() {
                setEnabled(false);
                requireActivity().getOnBackPressedDispatcher().onBackPressed();
                setEnabled(true);
            }
        });


        // openSection() may have asked for a section before this view existed.
        restoreInitialMenu(restoredMenu != null ? restoredMenu : currentMenu);

        return fragmentView;
    }

    // =========================================================
    // MENU DATA MODEL & ADAPTER
    // =========================================================

    public static class FeatureItem {
        public static final int TYPE_HEADER = 0;
        public static final int TYPE_SWITCH = 1;
        public static final int TYPE_CLICKABLE = 2;
        public static final int TYPE_MASTER_SWITCH = 3;
        public static final int TYPE_SPACER = 4;
        public static final int TYPE_EMPTY = 5;
        /** The download folder card: title is the path, onClick changes it. */
        public static final int TYPE_FOLDER = 6;

        public int type;
        public String title;
        public String prefKey;
        public Runnable onClick;
        public int iconRes;
        public boolean isExtreme;
        public List<String> childKeys;
        /** When this switch is turned ON, also stage this key as true (parent dependency). */
        public String dependsOn;
        /** When this switch is turned OFF, also stage this key as false (child cascade). */
        public String cascadeOffKey;
        /** Switch is only enabled when at least one key in this list is currently true. */
        public List<String> requiresAnyOf;
        /** Switch is locked (disabled) when this key is currently true. */
        public String disabledWhenTrue;

        public int segmentPosition;
        public int segmentSize;

        /** Setting whose support greys the row, for rows without a switch (default: prefKey). */
        public String supportKey;
        /** Optional Quick Toggle preference key for an inline star button on Ghost rows. */
        public String quickToggleKey;

        /** Secondary line under the title (e.g. "3 on" on main-menu category rows). */
        public String subtitle;
        /** Long description shown in a popup from the row's (i) button, when set. */
        public String info;
        /** Short state at the end of the row, e.g. "3 on". */
        public String end;
        /** Icon of a row on the main list; rows inside sections have none. */
        public int menuIcon;
        /** Added in this release: the title gets the "New" pill. */
        public boolean isNew;
        /** Row navigates into a sub-menu: shows a trailing chevron. */
        public boolean isNav;
        /** Extra words search also finds this row by (other names for it), never shown. */
        public String keywords;
        /** Sub-menu this main-menu row opens (used to recompute its count). */
        Category category;
        /**
         * Companion-only switch: its state comes
         * from {@link #localChecked} and a toggle calls {@link #onLocalToggle} right away.
         */
        java.util.function.BooleanSupplier localChecked;
        java.util.function.Consumer<Boolean> onLocalToggle;
    }

    static class HeaderViewHolder extends RecyclerView.ViewHolder {
        final TextView tvHeader;
        HeaderViewHolder(View v) {
            super(v);
            tvHeader = v.findViewById(R.id.tv_header);
        }
    }

    static class ItemViewHolder extends RecyclerView.ViewHolder {
        final TextView tvTitle, tvNew, tvSubtitle, tvEnd;
        final ImageView ivIcon, ivChevron, ivInfo, ivQuickStar;
        final MaterialSwitch swToggle;
        ItemViewHolder(View v) {
            super(v);
            tvTitle = v.findViewById(R.id.tv_title);
            tvNew = v.findViewById(R.id.tv_new_pill);
            tvSubtitle = v.findViewById(R.id.tv_subtitle);
            tvEnd = v.findViewById(R.id.tv_end);
            ivIcon = v.findViewById(R.id.iv_icon);
            ivChevron = v.findViewById(R.id.iv_chevron);
            ivInfo = v.findViewById(R.id.iv_info);
            ivQuickStar = v.findViewById(R.id.iv_quick_star);
            swToggle = v.findViewById(R.id.sw_toggle);
            // The whole row is the switch: one touch target and one TalkBack item.
            v.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override public void onInitializeAccessibilityNodeInfo(@NonNull View host,
                        @NonNull android.view.accessibility.AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    boolean sw = swToggle.getVisibility() == View.VISIBLE;
                    info.setClassName(sw ? android.widget.Switch.class.getName() : android.widget.Button.class.getName());
                    info.setCheckable(sw);
                    if (sw) info.setChecked(swToggle.isChecked());
                }
            });
        }
    }

    /** The download folder at the top of the Downloader. */
    static class FolderViewHolder extends RecyclerView.ViewHolder {
        final TextView path;
        final View change;
        FolderViewHolder(View v) {
            super(v);
            path = v.findViewById(R.id.folder_path);
            change = v.findViewById(R.id.folder_change);
        }
    }

    static class EmptyViewHolder extends RecyclerView.ViewHolder {
        final TextView title;
        final TextView body;
        EmptyViewHolder(View view) {
            super(view);
            title = view.findViewById(R.id.empty_title);
            body = view.findViewById(R.id.empty_body);
        }
    }

    private class FeatureAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        List<FeatureItem> items = new ArrayList<>();

        public void setItems(List<FeatureItem> items) {
            this.items = items;
            notifyDataSetChanged();
        }

        @Override
        public int getItemViewType(int position) {
            switch (items.get(position).type) {
                case FeatureItem.TYPE_HEADER: return 0;
                case FeatureItem.TYPE_SPACER: return 2;
                case FeatureItem.TYPE_EMPTY: return 3;
                case FeatureItem.TYPE_FOLDER: return 4;
                default: return 1;
            }
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            LayoutInflater inflater = LayoutInflater.from(parent.getContext());
            switch (viewType) {
                case 0: return new HeaderViewHolder(inflater.inflate(R.layout.item_feature_header, parent, false));
                case 2:
                    View space = new View(parent.getContext());
                    space.setLayoutParams(new RecyclerView.LayoutParams(
                            RecyclerView.LayoutParams.MATCH_PARENT, Ui.dp(parent.getContext(), 12)));
                    return new RecyclerView.ViewHolder(space) {};
                case 3: return new EmptyViewHolder(inflater.inflate(R.layout.item_feature_empty, parent, false));
                case 4: return new FolderViewHolder(inflater.inflate(R.layout.item_feature_folder, parent, false));
                default: return new ItemViewHolder(inflater.inflate(R.layout.item_feature, parent, false));
            }
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            FeatureItem item = items.get(position);
            if (holder instanceof HeaderViewHolder) {
                ((HeaderViewHolder) holder).tvHeader.setText(item.title);
            } else if (holder instanceof EmptyViewHolder) {
                ((EmptyViewHolder) holder).title.setText(item.title);
                ((EmptyViewHolder) holder).title.setVisibility(item.title == null ? View.GONE : View.VISIBLE);
                ((EmptyViewHolder) holder).body.setText(item.subtitle);
            } else if (holder instanceof FolderViewHolder) {
                FolderViewHolder folder = (FolderViewHolder) holder;
                Context ctx = folder.itemView.getContext();
                RowGroup.shape(folder.itemView, Appearance.color(ctx,
                        com.google.android.material.R.attr.colorPrimaryContainer), 0, true, true);
                folder.path.setText(item.title);
                folder.change.setOnClickListener(v -> item.onClick.run());
            } else if (holder instanceof ItemViewHolder) {
                bindRow((ItemViewHolder) holder, item);
            }
        }

        private void bindRow(ItemViewHolder row, FeatureItem item) {
            Context ctx = row.itemView.getContext();
            boolean master = item.type == FeatureItem.TYPE_MASTER_SWITCH;
            RowGroup.shape(row.itemView,
                    master ? Appearance.color(ctx, com.google.android.material.R.attr.colorPrimaryContainer) : Ui.rowColor(ctx),
                    Ui.ripple(ctx), item.segmentPosition == 0, item.segmentPosition >= item.segmentSize - 1);
            row.tvTitle.setText(item.title);
            row.tvTitle.setTextColor(Appearance.color(ctx, master
                    ? com.google.android.material.R.attr.colorOnPrimaryContainer
                    : com.google.android.material.R.attr.colorOnSurface));
            row.tvNew.setVisibility(showsPill(item) ? View.VISIBLE : View.GONE);
            // Only the list of sections has icons; inside a section the words are enough.
            row.ivIcon.setVisibility(item.menuIcon != 0 ? View.VISIBLE : View.GONE);
            if (item.menuIcon != 0) row.ivIcon.setImageResource(item.menuIcon);

            boolean supported = isSupported(item);
            if (!supported) row.tvTitle.setTextColor(Appearance.color(ctx,
                    com.google.android.material.R.attr.colorOnSurfaceVariant));
            String subtitle = supported ? item.subtitle : getString(R.string.feature_unsupported);
            row.tvSubtitle.setText(subtitle);
            row.tvSubtitle.setVisibility(subtitle == null || subtitle.isEmpty() ? View.GONE : View.VISIBLE);
            row.tvEnd.setText(item.end);
            row.tvEnd.setVisibility(item.end == null ? View.GONE : View.VISIBLE);
            row.ivChevron.setVisibility(item.isNav ? View.VISIBLE : View.GONE);
            row.ivInfo.setVisibility(item.info != null ? View.VISIBLE : View.GONE);
            row.ivInfo.setOnClickListener(item.info == null ? null : v -> GlassDialogs.builder(ctx)
                    .setTitle(item.title).setMessage(item.info)
                    .setPositiveButton(android.R.string.ok, null).show());
            if (item.quickToggleKey != null && supported) {
                boolean starred = getCurrentState(item.quickToggleKey);
                row.ivQuickStar.setVisibility(View.VISIBLE);
                row.ivQuickStar.setImageResource(starred ? R.drawable.ic_ui_star_filled : R.drawable.ic_ui_star);
                row.ivQuickStar.setImageTintList(android.content.res.ColorStateList.valueOf(Appearance.color(ctx,
                        starred ? androidx.appcompat.R.attr.colorPrimary
                                : com.google.android.material.R.attr.colorOnSurfaceVariant)));
                row.ivQuickStar.setContentDescription(getString(
                        starred ? R.string.ig_ghost_star_remove : R.string.ig_ghost_star_add));
                row.ivQuickStar.setOnClickListener(v -> {
                    boolean next = !getCurrentState(item.quickToggleKey);
                    applySwitches(next, item.quickToggleKey);
                    int pos = row.getBindingAdapterPosition();
                    if (pos != RecyclerView.NO_POSITION) notifyItemChanged(pos);
                });
            } else {
                row.ivQuickStar.setVisibility(View.GONE);
                row.ivQuickStar.setOnClickListener(null);
            }

            boolean enabled = true;
            if (item.requiresAnyOf != null) {
                enabled = false;
                for (String k : item.requiresAnyOf) {
                    if (getCurrentState(k)) { enabled = true; break; }
                }
            }
            if (item.disabledWhenTrue != null && getCurrentState(item.disabledWhenTrue)) enabled = false;
            row.itemView.setEnabled(enabled && supported);
            row.swToggle.setEnabled(enabled && supported);
            // Not faded when unsupported: the reason has to stay readable.
            row.itemView.setAlpha(enabled || !supported ? 1f : 0.45f);

            row.swToggle.setOnCheckedChangeListener(null);
            if (item.type == FeatureItem.TYPE_CLICKABLE) {
                row.swToggle.setVisibility(View.GONE);
                row.itemView.setOnClickListener(v -> { if (item.onClick != null) item.onClick.run(); });
                return;
            }
            row.swToggle.setVisibility(View.VISIBLE);
            row.itemView.setOnClickListener(v -> row.swToggle.toggle());
            boolean on;
            if (item.onLocalToggle != null) {
                on = item.localChecked != null && item.localChecked.getAsBoolean();
            } else if (master) {
                on = false;
                for (String key : item.childKeys) {
                    if (unsupported.contains(key)) continue;
                    on = getCurrentState(key);
                    if (!on) break;
                }
            } else {
                on = item.prefKey != null && getCurrentState(item.prefKey);
            }
            boolean moved = row.swToggle.isChecked() != on;
            row.swToggle.setChecked(on);
            // A recycled row shows its own state at once instead of sliding from the last one's.
            if (moved) row.swToggle.jumpDrawablesToCurrentState();
            row.swToggle.setOnCheckedChangeListener((btn, checked) -> {
                if (item.onLocalToggle != null) item.onLocalToggle.accept(checked);
                else toggled(row, item, btn, checked);
            });
        }

        private void toggled(ItemViewHolder row, FeatureItem item, android.widget.CompoundButton btn, boolean checked) {
            if (checked && isDownloadFeature(item.prefKey) && needsNotificationPermission()) {
                requestNotificationPermission(item.prefKey);
                btn.setChecked(false);
                return;
            }
            if (item.isExtreme && checked) {
                GlassDialogs.builder(row.itemView.getContext())
                        .setTitle(getString(R.string.ig_dialog_distraction_extreme_title))
                        .setMessage(getString(R.string.ig_dialog_distraction_extreme_message))
                        .setPositiveButton(getString(R.string.ig_dialog_yes), (dialog, which) -> {
                            applySwitches(true, item.prefKey);
                            applySwitches(true, "isDistractionFree");
                            putStringPref("focusLockUntil", ""); // permanent, no end time
                            updateMasterSwitches();
                            refreshConditionalItems();
                        })
                        .setNegativeButton(getString(R.string.ig_dialog_cancel),
                                (dialog, which) -> row.swToggle.setChecked(false))
                        // Back / tap outside = Cancel, so the switch never shows on while it isn't
                        .setOnCancelListener(dialog -> row.swToggle.setChecked(false))
                        .show();
                return;
            }
            if (item.type == FeatureItem.TYPE_MASTER_SWITCH) {
                applySwitches(checked, item.childKeys.toArray(new String[0]));
                for (int i = 0; i < items.size(); i++) {
                    if (items.get(i).type == FeatureItem.TYPE_SWITCH) notifyItemChanged(i);
                }
                refreshConditionalItems();
                updateGhostHeaderSubtitle();
            } else if (item.prefKey != null) {
                applySwitches(checked, item.prefKey);
                // Auto-enable parent dependency chain (e.g. glassReelsBehind -> floatingTabBar -> glassTabBar)
                if (checked && item.dependsOn != null) {
                    String dep = item.dependsOn;
                    for (int guard = 0; dep != null && guard < 4; guard++) {
                        applySwitches(true, dep);
                        refreshRowByKey(dep);
                        dep = findDependsOn(dep);
                    }
                }
                // Auto-disable child dependency chain (e.g. glassTabBar -> floatingTabBar -> glassReelsBehind)
                if (!checked && item.cascadeOffKey != null) {
                    String child = item.cascadeOffKey;
                    for (int guard = 0; child != null && guard < 4; guard++) {
                        applySwitches(false, child);
                        refreshRowByKey(child);
                        child = findCascadeOff(child);
                    }
                }
                updateMasterSwitches();
                refreshConditionalItems();
                updateGhostHeaderSubtitle();
            }
        }

        private void refreshRowByKey(String prefKey) {
            for (int i = 0; i < items.size(); i++) {
                if (prefKey.equals(items.get(i).prefKey)) {
                    notifyItemChanged(i);
                    break;
                }
            }
        }

        private String findDependsOn(String prefKey) {
            for (int i = 0; i < items.size(); i++) {
                if (prefKey.equals(items.get(i).prefKey)) return items.get(i).dependsOn;
            }
            if ("glassReelsBehind".equals(prefKey)) return "floatingTabBar";
            if ("floatingTabBar".equals(prefKey)) return "glassTabBar";
            return null;
        }

        private String findCascadeOff(String prefKey) {
            for (int i = 0; i < items.size(); i++) {
                if (prefKey.equals(items.get(i).prefKey)) return items.get(i).cascadeOffKey;
            }
            if ("glassTabBar".equals(prefKey)) return "floatingTabBar";
            if ("floatingTabBar".equals(prefKey)) return "glassReelsBehind";
            return null;
        }

        /** Refreshes any item whose enabled state depends on runtime conditions. */
        void refreshConditionalItems() {
            for (int i = 0; i < items.size(); i++) {
                FeatureItem fi = items.get(i);
                if (fi.requiresAnyOf != null || fi.disabledWhenTrue != null) notifyItemChanged(i);
            }
        }

        private void updateMasterSwitches() {
            for (int i = 0; i < items.size(); i++) {
                if (items.get(i).type == FeatureItem.TYPE_MASTER_SWITCH) notifyItemChanged(i);
            }
        }

        @Override
        public int getItemCount() {
            return items.size();
        }
    }

    // =========================================================
    // MENU BUILDING HELPERS
    // =========================================================

    private void showMenu(String menu, String title, List<Object> definitions) {
        showMenu(menu, title, definitions, true);
    }

    /** @param animate false for live search updates. */
    private void showMenu(String menu, String title, List<Object> definitions, boolean animate) {
        // A page drawn again after one of its settings changed is not a step anywhere: it stays put.
        if (!"main".equals(menu) && menu.equals(currentMenu) && adapter.getItemCount() > 0) {
            int[] at = listPosition();
            showMenu(menu, title, definitions, false, at == null ? -1 : at[0], at == null ? 0 : at[1]);
            return;
        }
        showMenu(menu, title, definitions, animate && !menu.equals(currentMenu), -1, 0);
    }

    /** First visible row and its offset, or null for an empty list. */
    @Nullable
    private int[] listPosition() {
        if (!(recyclerFeatures.getLayoutManager() instanceof androidx.recyclerview.widget.LinearLayoutManager lm)) return null;
        int first = lm.findFirstVisibleItemPosition();
        View v = first >= 0 ? lm.findViewByPosition(first) : null;
        return first < 0 ? null : new int[]{first, v == null ? 0 : v.getTop() - recyclerFeatures.getPaddingTop()};
    }

    /**
     * Fills the page: title, what it is for, rows.
     * @param restoreFirst >= 0 restores that scroll position instead of jumping to the top.
     */
    private void showMenu(String menu, String title, List<Object> definitions, boolean animate, int restoreFirst, int restoreTop) {
        boolean isMain = "main".equals(menu);

        // Remember where the main list was, so Back from a section returns to the same spot.
        if (!isMain && "main".equals(currentMenu) && !isSearching()) {
            int[] at = listPosition();
            if (at != null) mainListState = at;
        }
        PageTurn turn = animate && Appearance.screenAnimations(requireContext()) && !Motion.reduceMotion()
                ? PageTurn.from((ViewGroup) fragmentView) : null;

        List<FeatureItem> displayList = new ArrayList<>();
        for (int di = 0; di < definitions.size(); di++) {
            Object def = definitions.get(di);
            if (def instanceof String) {
                FeatureItem header = new FeatureItem();
                header.type = FeatureItem.TYPE_HEADER;
                header.title = (String) def;
                displayList.add(header);
            } else if (def instanceof FeatureItem) {
                displayList.add((FeatureItem) def);
            } else if (def instanceof List) {
                @SuppressWarnings("unchecked")
                List<FeatureItem> group = (List<FeatureItem>) def;
                for (int i = 0; i < group.size(); i++) {
                    FeatureItem item = group.get(i);
                    item.segmentPosition = i;
                    item.segmentSize = group.size();
                    displayList.add(item);
                }
                if (di < definitions.size() - 1) {
                    FeatureItem spacer = new FeatureItem();
                    spacer.type = FeatureItem.TYPE_SPACER;
                    displayList.add(spacer);
                }
            }
        }

        tvHeaderTitle.setText(title);
        btnBack.setVisibility(isMain ? View.GONE : View.VISIBLE);
        // A section's title sits beside its back button, so the rows start higher up.
        tvHeaderTitle.setTextAppearance(isMain ? R.style.TextAppearance_IE_M3_ScreenTitle : R.style.TextAppearance_IE_M3_AppName);
        searchRow.setVisibility(isMain ? View.VISIBLE : View.GONE);
        if (!isMain) clearSearchSilently();
        boolean back = isMain || "qt".equals(currentMenu);
        if (!menu.equals(currentMenu)) pillsShown.clear(); // a pill seen in the last list is gone in this one
        currentMenu = menu;
        String about = isMain ? null : menuDescription(menu);
        tvHeaderSubtitle.setText(about);
        tvHeaderSubtitle.setVisibility(about == null ? View.GONE : View.VISIBLE);
        adapter.setItems(displayList);
        if (restoreFirst >= 0 && recyclerFeatures.getLayoutManager() instanceof androidx.recyclerview.widget.LinearLayoutManager lm) {
            lm.scrollToPositionWithOffset(Math.min(restoreFirst, Math.max(0, adapter.getItemCount() - 1)), restoreTop);
        } else {
            recyclerFeatures.scrollToPosition(0);
        }

        // In from the end for a section, from the start on the way back.
        if (turn != null) turn.to(back ? -1 : 1);
        if (pendingFocusHeader != null) recyclerFeatures.post(this::focusPendingHeader);
    }

    /** Translated one-line description for a sub-menu, or null. */
    private String menuDescription(String key) {
        if (key == null) return null;
        switch (key) {
            case "ghost": return ghostStatusSubtitle();
            case "hidechats": return getString(R.string.menu_desc_hidechats);
            case "lock": return getString(R.string.menu_desc_lock);
            case "ads": return getString(R.string.menu_desc_ads);
            case "location": return getString(R.string.menu_desc_location);
            case "messages": return getString(R.string.menu_desc_messages);
            case "unsent": return getString(R.string.menu_desc_unsent);
            case "instants": return getString(R.string.menu_desc_instants);
            case "history": return getString(R.string.menu_desc_history);
            case "feed": return getString(R.string.menu_desc_feed);
            case "navigation": return getString(R.string.menu_desc_navigation);
            case "reels": return getString(R.string.menu_desc_reels);
            case "stories": return getString(R.string.menu_desc_stories);
            case "profiles": return getString(R.string.menu_desc_profiles);
            case "interactions": return getString(R.string.menu_desc_interactions);
            case "postmenu": return getString(R.string.menu_desc_postmenu);
            case "quality": return getString(R.string.menu_desc_quality);
            case "theme": return getString(R.string.menu_desc_theme);
            case "glass": return getString(R.string.ig_glass_menu_desc);
            case "distract": return getString(R.string.menu_desc_distract);
            case "app": return getString(R.string.menu_desc_app);
            case "dev": return getString(R.string.menu_desc_dev);
            default: return null;
        }
    }

    private FeatureItem createNav(String title, Runnable navAction) {
        FeatureItem item = new FeatureItem();
        item.type = FeatureItem.TYPE_CLICKABLE;
        item.title = title;
        item.onClick = navAction;
        item.isNav = true;
        return item;
    }

    private FeatureItem createNav(int iconRes, String title, Runnable navAction) {
        FeatureItem item = createNav(title, navAction);
        item.iconRes = iconRes;
        return item;
    }

    private FeatureItem createClickable(String title, Runnable onClick) {
        FeatureItem item = new FeatureItem();
        item.type = FeatureItem.TYPE_CLICKABLE;
        item.title = title;
        item.onClick = onClick;
        return item;
    }

    private FeatureItem createClickable(int iconRes, String title, Runnable onClick) {
        FeatureItem item = createClickable(title, onClick);
        item.iconRes = iconRes;
        return item;
    }

    /** Tools action row: normal title colour, a one-line description and an arrow. */
    private FeatureItem createTool(int iconRes, String title, String subtitle, Runnable onClick) {
        FeatureItem item = createNav(iconRes, title, onClick);
        item.subtitle = subtitle;
        return item;
    }

    /** Analyzer switches: keep track of the own lists, and the optional slow full update. */
    private FeatureItem ownAnalyzerSwitch(boolean full) {
        FeatureItem item = full
                ? createSwitchWithDependency(R.drawable.ic_ui_timer, getString(R.string.an_full_enable), "ownAnalyzerFullUpdate", "ownAnalyzer")
                : createSwitchWithCascadeOff(R.drawable.ic_ui_chart_analyzer, getString(R.string.an_enable), "ownAnalyzer", "ownAnalyzerFullUpdate");
        item.subtitle = getString(full ? R.string.an_full_enable_sub : R.string.an_enable_sub);
        return item;
    }

    /** Safe pacing for bulk actions (default ON); synced to Instagram like every other switch. */
    private FeatureItem safePacingSwitch() {
        FeatureItem item = createSwitch(R.drawable.ic_ui_timer, getString(R.string.ie_safe_pacing), "safePacing");
        item.subtitle = getString(R.string.ie_safe_pacing_hint);
        return item;
    }

    private FeatureItem autoFixesSwitch() {
        FeatureItem item = createSwitch(R.drawable.ic_ui_timer, getString(R.string.ie_auto_fixes), "autoFixes");
        item.subtitle = getString(R.string.ie_auto_fixes_hint);
        item.keywords = getString(R.string.qa_kw_auto_fixes);
        return item;
    }

    /** Asks Instagram for its report; explains plainly when it can't answer and why. */
    private void runPatchDiagnostics() {
        if (!isAdded()) return;
        if (diagnosticReply != null || diagnosticBusy) {
            IeToast.makeText(requireContext(), R.string.patch_diagnostics_running, Toast.LENGTH_SHORT).show();
            return;
        }
        Context ctx = requireContext();
        String target = HomeFragment.chosenInstagram(ctx);
        if (target == null) {
            GlassDialogs.builder(ctx).setTitle(R.string.patch_diagnostics_title)
                    .setMessage(R.string.patch_diagnostics_no_instagram)
                    .setPositiveButton(android.R.string.ok, null).show();
            return;
        }
        // The app doesn't talk to a copy that isn't trusted: no request would ever reach it.
        if (!ps.reso.instaeclipse.utils.ipc.CompanionBridge.isTrustedHost(ctx, target)) {
            GlassDialogs.builder(ctx).setTitle(R.string.patch_diagnostics_title)
                    .setMessage(ps.reso.instaeclipse.utils.ipc.CloneTrust.hasSharedKey(ctx, target)
                            ? R.string.patch_diagnostics_shared_key : R.string.patch_diagnostics_untrusted)
                    .setNeutralButton(R.string.clone_section, (d, w) -> openSection("app"))
                    .setPositiveButton(android.R.string.ok, null).show();
            return;
        }
        IeToast.makeText(ctx, R.string.patch_diagnostics_running, Toast.LENGTH_SHORT).show();
        diagnosticBusy = true;
        askDiagnostics(target, 10_000L, report -> {
            diagnosticBusy = false;
            showDiagnosticReport(report);
        }, () -> {
            diagnosticBusy = false;
            showNoReply(target);
        });
    }

    private boolean diagnosticBusy;

    /** One request; exactly one of the callbacks runs, on the main thread. */
    private void askDiagnostics(String target, long waitMs, java.util.function.Consumer<String> onReport, Runnable onSilence) {
        if (!isAdded()) return;
        if (diagnosticReply != null) diagnosticReply.cancel();
        final String nonce = ps.reso.instaeclipse.utils.core.IpcSecurity.newNonce();
        diagnosticNonce = nonce;
        Intent request = new Intent(ps.reso.instaeclipse.utils.core.CommonUtils.ACTION_REQUEST_DIAGNOSTICS)
                .setPackage(target)
                .putExtra(ps.reso.instaeclipse.utils.core.IpcSecurity.EXTRA_NONCE, nonce);
        final boolean[] over = {false};
        android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        Runnable silence = () -> {
            if (over[0]) return;
            over[0] = true;
            if (diagnosticReply != null) diagnosticReply.cancel();
            diagnosticReply = null;
            if (isAdded()) onSilence.run();
        };
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                if (over[0] || !ps.reso.instaeclipse.utils.core.IpcSecurity.nonceMatches(nonce, intent)) return;
                String report = intent.getStringExtra(ps.reso.instaeclipse.utils.core.CommonUtils.EXTRA_DIAGNOSTICS_REPORT);
                if (report == null || report.trim().isEmpty()) { silence.run(); return; }
                over[0] = true;
                main.removeCallbacks(silence);
                diagnosticReply = null;
                if (isAdded()) onReport.accept(report);
            }
        };
        diagnosticReply = ps.reso.instaeclipse.utils.core.IpcSecurity.requestReply(requireContext(), request,
                ps.reso.instaeclipse.utils.core.CommonUtils.ACTION_DIAGNOSTICS_REPLY, receiver);
        if (diagnosticReply == null) silence.run();
        else main.postDelayed(silence, waitMs);
    }

    /**
     * Instagram didn't answer: says whether it ever ran InstaEclipse (it leaves a report with the
     * app when it starts), offers that last report, and a restart that tries again by itself.
     */
    private void showNoReply(String target) {
        if (!isAdded()) return;
        Context ctx = requireContext();
        String last = ps.reso.instaeclipse.utils.core.DiagnosticsMemory.report(ctx, target);
        long at = ps.reso.instaeclipse.utils.core.DiagnosticsMemory.sentAt(ctx, target);
        String other = ps.reso.instaeclipse.utils.core.DiagnosticsMemory.newerCopy(ctx, target);
        StringBuilder message = new StringBuilder();
        if (last != null) {
            message.append(getString(R.string.patch_diagnostics_no_reply)).append("\n\n")
                    .append(getString(R.string.patch_diagnostics_last_report, when(at)));
        } else {
            message.append(getString(R.string.patch_diagnostics_never_heard));
        }
        if (other != null) {
            message.append("\n\n").append(getString(R.string.patch_diagnostics_other_copy,
                    appLabel(other), appLabel(target)));
        }
        com.google.android.material.dialog.MaterialAlertDialogBuilder b = GlassDialogs.builder(ctx)
                .setTitle(R.string.patch_diagnostics_title)
                .setMessage(message)
                .setPositiveButton(android.R.string.ok, null)
                .setNeutralButton(R.string.home_restart_instagram, (d, w) -> restartAndRetry(target));
        if (last != null) {
            b.setNegativeButton(R.string.patch_diagnostics_show_last, (d, w) -> showDiagnosticReport(
                    getString(R.string.patch_diagnostics_last_header, when(at)) + "\n\n" + last));
        }
        b.show();
    }

    private String when(long at) {
        return android.text.format.DateUtils.formatDateTime(requireContext(), at,
                android.text.format.DateUtils.FORMAT_SHOW_TIME | android.text.format.DateUtils.FORMAT_SHOW_DATE
                        | android.text.format.DateUtils.FORMAT_ABBREV_MONTH);
    }

    /** Restarts the chosen Instagram, waits until it answers again, then shows its report. */
    private void restartAndRetry(String target) {
        if (!isAdded()) return;
        Context ctx = requireContext();
        if (ctx.getPackageManager().getLaunchIntentForPackage(target) == null) {
            GlassDialogs.builder(ctx).setTitle(R.string.patch_diagnostics_title)
                    .setMessage(R.string.patch_diagnostics_cant_restart)
                    .setPositiveButton(android.R.string.ok, null).show();
            return;
        }
        diagnosticBusy = true;
        IeToast.makeText(ctx, R.string.patch_diagnostics_restarting, Toast.LENGTH_LONG).show();
        long deadline = android.os.SystemClock.elapsedRealtime() + 45_000L;
        InstagramTools.restart(ctx, target, () -> new android.os.Handler(android.os.Looper.getMainLooper())
                .postDelayed(() -> retryAfterRestart(target, deadline), 2_000L));
    }

    private void retryAfterRestart(String target, long deadline) {
        if (!isAdded()) { diagnosticBusy = false; return; }
        askDiagnostics(target, 3_000L, report -> {
            // Just started: wait until its hooks are all installed, so the report is complete.
            if (report.contains(ps.reso.instaeclipse.utils.core.DiagnosticsMemory.STILL_INSTALLING)
                    && android.os.SystemClock.elapsedRealtime() < deadline) {
                new android.os.Handler(android.os.Looper.getMainLooper())
                        .postDelayed(() -> retryAfterRestart(target, deadline), 2_000L);
                return;
            }
            diagnosticBusy = false;
            showDiagnosticReport(report);
        }, () -> {
            if (android.os.SystemClock.elapsedRealtime() < deadline) {
                new android.os.Handler(android.os.Looper.getMainLooper())
                        .postDelayed(() -> retryAfterRestart(target, deadline), 1_000L);
                return;
            }
            diagnosticBusy = false;
            GlassDialogs.builder(requireContext()).setTitle(R.string.patch_diagnostics_title)
                    .setMessage(R.string.patch_diagnostics_no_reply_after_restart)
                    .setPositiveButton(android.R.string.ok, null).show();
        });
    }

    private void showDiagnosticReport(String report) {
        if (!isAdded()) return;
        TextView body = new TextView(requireContext());
        body.setText(report);
        body.setTextIsSelectable(true);
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        float dd = getResources().getDisplayMetrics().density;
        body.setPadding(Math.round(16 * dd), Math.round(8 * dd), Math.round(16 * dd), Math.round(8 * dd));
        ScrollView scroll = new ScrollView(requireContext());
        scroll.addView(body);
        final String finalReport = report;
        GlassDialogs.builder(requireContext()).setTitle(R.string.patch_diagnostics_title).setView(scroll)
                .setNegativeButton(R.string.logging_copy, (dialog, which) -> {
                    android.content.ClipboardManager clipboard = (android.content.ClipboardManager)
                            requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
                    if (clipboard != null) {
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("InstaEclipse diagnostics", finalReport));
                        IeToast.makeText(requireContext(), R.string.patch_diagnostics_copied, Toast.LENGTH_SHORT).show();
                    }
                })
                .setNeutralButton(R.string.patch_diagnostics_share, (dialog, which) -> {
                    Intent share = new Intent(Intent.ACTION_SEND);
                    share.setType("text/plain");
                    share.putExtra(Intent.EXTRA_TEXT, finalReport);
                    startActivity(Intent.createChooser(share, getString(R.string.patch_diagnostics_title)));
                })
                .setPositiveButton(android.R.string.ok, null).show();
    }

    private FeatureItem createSwitch(String title, String prefKey) {
        FeatureItem item = new FeatureItem();
        item.type = FeatureItem.TYPE_SWITCH;
        item.title = ps.reso.instaeclipse.utils.feature.RestartRequired.withNote(
                title, prefKey, getString(R.string.ig_feat_restart_needed));
        item.prefKey = prefKey;
        item.isNew = NEW_FLAGS.contains(prefKey);
        return item;
    }

    // ── "New" pills: shown until the row has been on screen once (see NewSeen) ──

    /** Pills drawn in the list on screen now: they stay until the user leaves it. */
    private final Set<String> pillsShown = new HashSet<>();
    private final Set<String> seenPending = new HashSet<>();
    private final Runnable sendSeen = this::sendSeen;

    private String seenNew() {
        return localCache == null ? "" : localCache.getString(ps.reso.instaeclipse.utils.feature.NewSeen.KEY, "");
    }

    /** A switch's pill while unseen, a section's while it holds an unseen one; marks a shown switch seen. */
    private boolean showsPill(FeatureItem item) {
        if (!item.isNew) return false;
        String pillKey = item.prefKey != null ? item.prefKey
                : item.category != null ? "nav:" + item.category.key : null;
        if (pillKey == null) return true;
        if (pillsShown.contains(pillKey)) return true;
        if (item.prefKey != null && ps.reso.instaeclipse.utils.feature.NewSeen.isSeen(seenNew(), item.prefKey)) return false;
        pillsShown.add(pillKey);
        if (item.prefKey != null) markSeen(item.prefKey);
        return true;
    }

    private void markSeen(String key) {
        if (localCache == null) return;
        String next = ps.reso.instaeclipse.utils.feature.NewSeen.add(seenNew(), java.util.Collections.singleton(key));
        if (next == null) return;
        localCache.edit().putString(ps.reso.instaeclipse.utils.feature.NewSeen.KEY, next).apply();
        seenPending.add(key);
        searchHandler.removeCallbacks(sendSeen);
        searchHandler.postDelayed(sendSeen, 600); // one message for a whole screen of rows
    }

    /** Tells Instagram (its menu drops the same pills); it merges, so nothing it saw is lost. */
    private void sendSeen() {
        Context ctx = getContext();
        if (ctx == null || seenPending.isEmpty()) return;
        seenPending.clear();
        Intent b = new Intent("ps.reso.instaeclipse.ACTION_UPDATE_PREF_STRING");
        b.putExtra("key", ps.reso.instaeclipse.utils.feature.NewSeen.KEY);
        b.putExtra("value", seenNew());
        ps.reso.instaeclipse.utils.core.CommonUtils.broadcastToInstagram(ctx, b);
        makeLocalCacheWorldReadable();
    }

    /** Switches added in this release (catalog entries carry their own "since"). */
    private static final java.util.Set<String> NEW_FLAGS = ps.reso.instaeclipse.utils.feature.NewSeen.NEW_FLAGS;

    private FeatureItem createSwitch(int iconRes, String title, String prefKey) {
        FeatureItem item = createSwitch(title, prefKey);
        item.iconRes = iconRes;
        return item;
    }

    private FeatureItem createSwitchWithDependency(String title, String prefKey, String dependsOn) {
        FeatureItem item = createSwitch(title, prefKey);
        item.dependsOn = dependsOn;
        return item;
    }

    private FeatureItem createSwitchWithDependency(int iconRes, String title, String prefKey, String dependsOn) {
        FeatureItem item = createSwitchWithDependency(title, prefKey, dependsOn);
        item.iconRes = iconRes;
        return item;
    }

    private FeatureItem createSwitchWithCascadeOff(String title, String prefKey, String cascadeOffKey) {
        FeatureItem item = createSwitch(title, prefKey);
        item.cascadeOffKey = cascadeOffKey;
        return item;
    }

    private FeatureItem createSwitchWithCascadeOff(int iconRes, String title, String prefKey, String cascadeOffKey) {
        FeatureItem item = createSwitchWithCascadeOff(title, prefKey, cascadeOffKey);
        item.iconRes = iconRes;
        return item;
    }

    private FeatureItem createMasterSwitch(String title, List<String> childKeys) {
        FeatureItem item = new FeatureItem();
        item.type = FeatureItem.TYPE_MASTER_SWITCH;
        item.title = title;
        item.childKeys = childKeys;
        return item;
    }

    // =========================================================
    // MENUS
    // =========================================================

    private static final int GROUP_APPEARANCE = 0, GROUP_PRIVACY = 1, GROUP_MEDIA = 2, GROUP_SOCIAL = 3, GROUP_TOOLS = 4, GROUP_FIX = 5;
    /** Searchable category that is not listed on the main menu (reached from inside another sub-menu). */
    private static final int GROUP_HIDDEN = -1;

    /** Builds a sub-menu's definitions (section header Strings + List of FeatureItem) without showing it. */
    private interface DefsBuilder {
        List<Object> build();
    }

    /** One sub-menu: used for the main-menu nav row, its "N on" count, and global search. */
    static final class Category {
        final String key;
        final int group;
        final int iconRes;
        final String title;
        final DefsBuilder builder;
        final Runnable loader;

        Category(String key, int group, int iconRes, String title, DefsBuilder builder, Runnable loader) {
            this.key = key;
            this.group = group;
            this.iconRes = iconRes;
            this.title = title;
            this.builder = builder;
            this.loader = loader;
        }
    }

    /** All sub-menus, in main-menu order. Grouped to match the in-IG dialog: Appearance / Privacy / Media / Social / Tools. */
    private List<Category> getCategories() {
        List<Category> c = new ArrayList<>();
        c.add(new Category("theme", GROUP_APPEARANCE, R.drawable.ic_palette, getString(R.string.ig_dialog_menu_theme), this::buildThemeDefs, this::loadThemeMenu));
        c.add(new Category("glass", GROUP_APPEARANCE, R.drawable.ic_sparkle, getString(R.string.ig_glass_liquid), this::buildGlassDefs, this::loadGlassMenu));
        c.add(new Category("feed", GROUP_APPEARANCE, R.drawable.ic_sparkle, getString(R.string.menu_feed), this::buildFeedDefs, this::loadFeedMenu));
        c.add(new Category("navigation", GROUP_APPEARANCE, R.drawable.ic_tune, getString(R.string.menu_navigation), this::buildNavigationDefs, this::loadNavigationMenu));
        c.add(new Category("reels", GROUP_APPEARANCE, R.drawable.ic_movie, getString(R.string.menu_reels), this::buildReelsDefs, this::loadReelsMenu));
        c.add(new Category("stories", GROUP_APPEARANCE, R.drawable.ic_story_ring, getString(R.string.menu_stories), this::buildStoriesDefs, this::loadStoriesMenu));

        c.add(new Category("ghost", GROUP_PRIVACY, R.drawable.ic_eye, getString(R.string.ig_dialog_menu_ghost_settings), this::buildGhostDefs, this::loadGhostMenu));
        c.add(new Category("messages", GROUP_PRIVACY, R.drawable.ic_chat, getString(R.string.menu_messages), this::buildMessagesDefs, this::loadMessagesMenu));
        c.add(new Category("unsent", GROUP_PRIVACY, R.drawable.ic_ui_delete, getString(R.string.ig_dialog_unsent_title), this::buildUnsentDefs, this::loadUnsentMenu));
        c.add(new Category("hidechats", GROUP_PRIVACY, R.drawable.ic_eye_off, getString(R.string.ig_hide_chats_title), this::buildHideChatsDefs, this::loadHideChatsMenu));
        c.add(new Category("lock", GROUP_PRIVACY, R.drawable.ic_shield, getString(R.string.ig_dialog_misc_lock_section), this::buildLockDefs, this::loadLockMenu));
        c.add(new Category("ads", GROUP_PRIVACY, R.drawable.ic_block, getString(R.string.menu_ads_tracking), this::buildAdsDefs, this::loadAdsMenu));
        c.add(new Category("location", GROUP_PRIVACY, R.drawable.ic_pin, getString(R.string.ig_dialog_menu_location), this::buildLocationDefs, this::loadLocationMenu));
        c.add(new Category("distract", GROUP_PRIVACY, R.drawable.ic_notification, getString(R.string.ig_dialog_menu_distraction_free), this::buildDistractionDefs, this::loadDistractionMenu));

        c.add(new Category("downloader", GROUP_MEDIA, R.drawable.ic_download, getString(R.string.ig_dialog_menu_downloader), this::buildDownloaderDefs, this::loadDownloaderMenu));
        c.add(new Category("instants", GROUP_MEDIA, R.drawable.ic_sparkle, getString(R.string.menu_instants), this::buildInstantsDefs, this::loadInstantsMenu));
        c.add(new Category("history", GROUP_MEDIA, R.drawable.ic_timer, getString(R.string.menu_history), this::buildHistoryDefs, this::loadHistoryMenu));
        c.add(new Category("postmenu", GROUP_MEDIA, R.drawable.ic_save, getString(R.string.menu_post_menu), this::buildPostMenuDefs, this::loadPostMenuMenu));
        c.add(new Category("quality", GROUP_MEDIA, R.drawable.ic_ui_gauge, getString(R.string.menu_quality), this::buildQualityDefs, this::loadQualityMenu));
        c.add(new Category("interactions", GROUP_SOCIAL, R.drawable.ic_heart, getString(R.string.menu_likes_comments), this::buildInteractionsDefs, this::loadInteractionsMenu));
        c.add(new Category("profiles", GROUP_SOCIAL, R.drawable.ic_ui_person, getString(R.string.menu_profiles), this::buildProfilesDefs, this::loadProfilesMenu));

        c.add(new Category("app", GROUP_TOOLS, R.drawable.ic_settings_gear, getString(R.string.menu_app), this::buildAppDefs, this::loadAppMenu));
        c.add(new Category("dev", GROUP_TOOLS, R.drawable.ic_ui_terminal, getString(R.string.ig_dialog_menu_dev_options), this::buildDevDefs, this::loadDevMenu));

        // Quick toggles live inside Ghost Mode; searchable, but not a main-menu row.
        c.add(new Category("qt", GROUP_HIDDEN, R.drawable.ic_tune, getString(R.string.ig_dialog_section_quick_toggle), this::buildQuickTogglesDefs, this::loadQuickTogglesMenu));
        // Only for search: the main list has its own Appearance row.
        c.add(new Category("appstyle", GROUP_APPEARANCE, R.drawable.ic_ui_layers_tray, getString(R.string.feat_appstyle_title), this::buildAppStyleDefs, this::openAppearanceSettings));
        // Only for search: the main list shows these rows itself, or they live on other tabs.
        c.add(new Category("fix", GROUP_HIDDEN, R.drawable.ic_settings_gear, getString(R.string.qa_fix_problems), () -> buildFixDefs(false), this::loadMainMenu));
        c.add(new Category("shortcuts", GROUP_HIDDEN, R.drawable.ic_settings_gear, getString(R.string.feat_group_tools), this::buildShortcutDefs, this::loadMainMenu));
        return c;
    }


    /** Scroll state of the main list, saved when a section opens and restored on Back. */
    private int[] mainListState;

    /** Rotation/relaunch: reopen the sub-menu that was open (see onSaveInstanceState). */
    private void restoreInitialMenu(@Nullable String menu) {
        if (menu == null || "main".equals(menu)) {
            loadMainMenu();
            return;
        }
        switch (menu) {
            case "dev": loadDevMenu(); break;
            case "ghost": loadGhostMenu(); break;
            case "messages": loadMessagesMenu(); break;
            case "unsent": loadUnsentMenu(); break;
            case "instants": loadInstantsMenu(); break;
            case "history": loadHistoryMenu(); break;
            case "qt": loadQuickTogglesMenu(); break;
            case "ads": loadAdsMenu(); break;
            case "feed": loadFeedMenu(); break;
            case "distract": loadDistractionMenu(); break;
            case "navigation": loadNavigationMenu(); break;
            case "interactions": loadInteractionsMenu(); break;
            case "profiles": loadProfilesMenu(); break;
            case "app": loadAppMenu(); break;
            case "lock": loadLockMenu(); break;
            case "hidechats": loadHideChatsMenu(); break;
            case "location": loadLocationMenu(); break;
            case "theme": loadThemeMenu(); break;
            case "glass": loadGlassMenu(); break;
            case "reels": loadReelsMenu(); break;
            case "stories": loadStoriesMenu(); break;
            case "quality": loadQualityMenu(); break;
            case "downloader": loadDownloaderMenu(); break;
            case "postmenu": loadPostMenuMenu(); break;
            case "backup": loadBackupMenu(); break;
            default: loadMainMenu(); break;
        }
    }

    /** One step back: quick toggles open from Ghost mode, everything else from the main list. */
    private void leaveSection() {
        if ("qt".equals(currentMenu)) loadGhostMenu();
        else loadMainMenu();
    }

    private void loadMainMenu() {
        final boolean fromSection = !"main".equals(currentMenu);
        final int[] saved = mainListState;
        if (fromSection && saved != null) {
            showMenu("main", getString(R.string.features), buildMainDefs(), true, saved[0], saved[1]);
        } else {
            showMenu("main", getString(R.string.features), buildMainDefs());
        }
        if (!fromSection) mainListState = null;
    }

    private List<Object> buildMainDefs() {
        List<Object> defs = new ArrayList<>();
        int[] groupTitles = {
                R.string.feat_group_appearance, R.string.feat_group_privacy,
                R.string.feat_group_media, R.string.feat_group_social, R.string.feat_group_tools,
                R.string.qa_fix_problems
        };
        List<Category> categories = getCategories();
        for (int g = 0; g < groupTitles.length; g++) {
            List<FeatureItem> rows = new ArrayList<>();
            for (Category cat : categories) {
                if (cat.group != g || "appstyle".equals(cat.key)) continue;
                FeatureItem nav = createNav(cat.title, cat.loader);
                nav.menuIcon = menuIcon(cat.key);
                nav.category = cat;
                applyCategorySubtitle(nav);
                rows.add(nav);
            }
            if (g == GROUP_TOOLS) {
                rows.add(menuRow(R.drawable.m3_save, R.string.ig_dialog_section_backup_restore, this::loadBackupMenu));
                rows.add(menuRow(R.drawable.m3_moon, R.string.feat_appstyle_title, this::openAppearanceSettings));
                rows.add(menuRow(R.drawable.m3_restart, R.string.home_restart_instagram, this::restartInstagram));
                rows.add(menuRow(R.drawable.m3_info, R.string.help_about_credits, this::showAboutDialog));
            }
            if (g == GROUP_FIX) rows.addAll(flattenItems(buildFixDefs(true)));
            defs.add(getString(groupTitles[g]));
            defs.add(rows);
        }
        return defs;
    }

    /** Fix problems: DexKit cache and crash reports. Icons only on the main list. */
    private List<Object> buildFixDefs(boolean icons) {
        FeatureItem dexkit = menuRow(icons ? R.drawable.m3_broom : 0, R.string.igtool_dexkit,
                () -> InstagramTools.clearDexKitCache(requireContext()));
        dexkit.subtitle = getString(R.string.igtool_dexkit_sub);
        dexkit.keywords = getString(R.string.qa_kw_dexkit);
        FeatureItem crashes = menuRow(icons ? R.drawable.m3_warn : 0, R.string.igtool_crashes,
                () -> InstagramTools.saveCrashReports(requireContext()));
        crashes.subtitle = getString(R.string.igtool_crashes_sub);
        crashes.keywords = getString(R.string.qa_kw_crashes);
        FeatureItem raw = menuRow(icons ? R.drawable.m3_shield : 0, R.string.ie_crash_raw, this::toggleRawCrashFile);
        raw.subtitle = rawCrashSubtitle();
        raw.keywords = getString(R.string.qa_kw_crashes);
        List<Object> defs = new ArrayList<>();
        defs.add(Arrays.asList(dexkit, crashes, raw));
        return defs;
    }

    /**
     * Search only: the main screens outside Features (Patch, Updates, Get Instagram, Set up,
     * Logs, Default links) and the Tools rows of the main list, so "patch" or "update" finds them.
     */
    private List<Object> buildShortcutDefs() {
        List<FeatureItem> rows = new ArrayList<>();
        rows.add(shortcut(R.string.patch_title, R.string.qa_kw_patch,
                () -> startActivity(new Intent(requireContext(), ps.reso.instaeclipse.utils.patcher.PatcherActivity.class))));
        if (ps.reso.instaeclipse.utils.update.UpdateSource.available()) {
            rows.add(shortcut(R.string.about_updates, R.string.qa_kw_updates,
                    () -> startActivity(new Intent(requireContext(), ps.reso.instaeclipse.utils.update.UpdateManagerActivity.class))));
        }
        rows.add(shortcut(R.string.get_title, R.string.qa_kw_get,
                () -> startActivity(new Intent(requireContext(), ps.reso.instaeclipse.ui.screens.GetInstagramActivity.class))));
        rows.add(shortcut(R.string.setup_title, R.string.qa_kw_setup,
                () -> startActivity(new Intent(requireContext(), ps.reso.instaeclipse.ui.screens.SetupActivity.class))));
        rows.add(shortcut(R.string.logging, R.string.qa_kw_logs, () -> {
            if (getActivity() instanceof ps.reso.instaeclipse.MainActivity) {
                ((ps.reso.instaeclipse.MainActivity) getActivity()).selectTab(R.id.nav_logs);
            }
        }));
        rows.add(shortcut(R.string.links_title, R.string.qa_kw_links,
                () -> startActivity(new Intent(requireContext(), ps.reso.instaeclipse.ui.screens.DefaultLinksActivity.class))));
        rows.add(createNav(getString(R.string.ig_dialog_section_backup_restore), this::loadBackupMenu));
        rows.add(createNav(getString(R.string.home_restart_instagram), this::restartInstagram));
        rows.add(createNav(getString(R.string.help_about_credits), this::showAboutDialog));
        List<Object> defs = new ArrayList<>();
        defs.add(rows);
        return defs;
    }

    private FeatureItem shortcut(int title, int keywords, Runnable open) {
        FeatureItem item = createNav(getString(title), open);
        item.keywords = getString(keywords);
        return item;
    }

    private FeatureItem menuRow(int icon, int title, Runnable action) {
        FeatureItem item = createNav(getString(title), action);
        item.menuIcon = icon;
        return item;
    }

    private static int menuIcon(String key) {
        switch (key) {
            case "theme": return R.drawable.m3_paint;
            case "glass": return R.drawable.m3_sliders;
            case "feed": return R.drawable.m3_feed;
            case "navigation": return R.drawable.m3_home;
            case "reels": return R.drawable.m3_reel;
            case "stories": return R.drawable.m3_story;
            case "ghost": return R.drawable.m3_eye;
            case "messages": return R.drawable.m3_chat;
            case "unsent": return R.drawable.m3_undo;
            case "instants": return R.drawable.m3_bolt;
            case "history": return R.drawable.m3_history;
            case "hidechats": return R.drawable.m3_user;
            case "lock": return R.drawable.m3_lock;
            case "ads": return R.drawable.m3_block;
            case "location": return R.drawable.m3_pin;
            case "distract": return R.drawable.m3_moon;
            case "downloader": return R.drawable.m3_down;
            case "postmenu": return R.drawable.m3_share;
            case "quality": return R.drawable.m3_sliders;
            case "interactions": return R.drawable.m3_heart;
            case "profiles": return R.drawable.m3_user;
            case "dev": return R.drawable.m3_code;
            default: return R.drawable.m3_tune;
        }
    }

    private void loadBackupMenu() {
        FeatureItem backup = createNav(getString(R.string.ig_dialog_backup_settings), this::backupSettings);
        backup.subtitle = getString(R.string.tool_backup_sub);
        FeatureItem restore = createNav(getString(R.string.ig_dialog_restore_settings), this::restoreSettings);
        restore.subtitle = getString(R.string.tool_restore_sub);
        List<Object> defs = new ArrayList<>();
        defs.add(Arrays.asList(backup, restore));
        showMenu("backup", getString(R.string.ig_dialog_section_backup_restore), defs);
    }

    /** Opens a section from another screen, also before this tab has been shown. */
    public void openSection(@NonNull String key) {
        if (fragmentView == null) currentMenu = key;
        else restoreInitialMenu(key);
    }

    /** Group header the next shown page scrolls to and highlights; see {@link #openSectionAt}. */
    @Nullable private String pendingFocusHeader;

    /**
     * Opens a section scrolled to one of its groups (by its header text), whose rows then
     * light up briefly, so a jump from Home lands on what it is about.
     */
    public void openSectionAt(@NonNull String key, @NonNull String header) {
        pendingFocusHeader = header;
        if (fragmentView != null && key.equals(currentMenu)) {
            focusPendingHeader();
            return;
        }
        openSection(key);
    }

    /** Scrolls to {@link #pendingFocusHeader} on the shown page and flashes the rows under it. */
    private void focusPendingHeader() {
        String header = pendingFocusHeader;
        if (header == null || adapter == null || recyclerFeatures == null) return;
        pendingFocusHeader = null;
        int at = -1;
        for (int i = 0; i < adapter.items.size(); i++) {
            FeatureItem fi = adapter.items.get(i);
            if (fi.type == FeatureItem.TYPE_HEADER && header.equals(fi.title)) { at = i; break; }
        }
        if (at < 0) return;
        int end = at + 1;
        while (end < adapter.items.size() && adapter.items.get(end).type != FeatureItem.TYPE_HEADER
                && adapter.items.get(end).type != FeatureItem.TYPE_SPACER) end++;
        final int first = at + 1, last = end - 1;
        if (recyclerFeatures.getLayoutManager() instanceof androidx.recyclerview.widget.LinearLayoutManager lm) {
            lm.scrollToPositionWithOffset(at, Math.round(8 * getResources().getDisplayMetrics().density));
        }
        // Once the rows are laid out at their new place, light them up twice in the accent color.
        recyclerFeatures.postDelayed(() -> {
            if (!isAdded() || recyclerFeatures == null) return;
            int accent = com.google.android.material.color.MaterialColors.getColor(recyclerFeatures,
                    androidx.appcompat.R.attr.colorPrimary, 0xFF6750A4);
            for (int i = first; i <= last; i++) {
                RecyclerView.ViewHolder vh = recyclerFeatures.findViewHolderForAdapterPosition(i);
                if (vh != null) flashRow(vh.itemView, accent);
            }
        }, 350);
    }

    private static void flashRow(View row, int accent) {
        android.graphics.drawable.GradientDrawable glow = new android.graphics.drawable.GradientDrawable();
        glow.setColor(accent);
        glow.setCornerRadius(20 * row.getResources().getDisplayMetrics().density);
        glow.setBounds(0, 0, row.getWidth(), row.getHeight());
        glow.setAlpha(0);
        row.getOverlay().add(glow);
        android.animation.ValueAnimator va = android.animation.ValueAnimator.ofInt(0, 70, 0, 70, 0);
        va.setDuration(1600);
        va.addUpdateListener(a -> glow.setAlpha((int) a.getAnimatedValue()));
        va.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator a) { row.getOverlay().remove(glow); }
        });
        va.start();
    }

    /** Flattens a builder's definitions into its FeatureItems (section headers dropped). */
    private static List<FeatureItem> flattenItems(List<Object> defs) {
        List<FeatureItem> out = new ArrayList<>();
        for (Object def : defs) {
            if (def instanceof List) {
                for (Object o : (List<?>) def) {
                    if (o instanceof FeatureItem) out.add((FeatureItem) o);
                }
            }
        }
        return out;
    }

    /**
     * "N on" at the end of a section's row: the plain switches in it that are on,
     * each key once and "enable all" rows not at all. Nothing is shown when none are.
     */
    private void applyCategorySubtitle(FeatureItem nav) {
        Category cat = nav.category;
        if (cat == null) return;
        Set<String> seen = new HashSet<>();
        int on = 0;
        String seenNew = seenNew();
        nav.isNew = false;
        for (FeatureItem fi : flattenItems(cat.builder.build())) {
            // The section keeps its pill while it holds a new switch the user hasn't seen.
            if (fi.isNew && fi.prefKey != null && !ps.reso.instaeclipse.utils.feature.NewSeen.isSeen(seenNew, fi.prefKey)) nav.isNew = true;
            if (fi.type != FeatureItem.TYPE_SWITCH || fi.prefKey == null || !seen.add(fi.prefKey)) continue;
            if (getCurrentState(fi.prefKey) && !unsupported.contains(fi.prefKey)) on++;
        }
        // Ghost mode counts its protections only, like its page header, so the two agree:
        // options that tune a protection (and greyed ones) are not protections of their own.
        if ("ghost".equals(cat.key)) on = ghostActiveCount();
        nav.end = on > 0 ? getString(R.string.features_on, on) : null;
        // A changed tab order is a choice, not a switch, so the count leaves it out.
        nav.subtitle = "navigation".equals(cat.key)
                && ps.reso.instaeclipse.mods.ui.DistractionFreeUIHook.isCustomTabOrder(localCache.getString("navTabOrder", ""))
                ? getString(R.string.nav_tab_order_changed) : null;
    }

    /** Recomputes the category counts when the main menu is showing, then rebinds the visible rows. */
    private void refreshVisibleMenu() {
        if (adapter == null || localCache == null || !isAdded()) return;
        readSupport();
        if ("main".equals(currentMenu)) {
            for (FeatureItem fi : adapter.items) {
                if (fi.category != null) applyCategorySubtitle(fi);
            }
        }
        adapter.notifyDataSetChanged();
    }

    // =========================================================
    // SEARCH
    // =========================================================

    private boolean isSearching() {
        return etSearch != null && etSearch.getText() != null && etSearch.getText().toString().trim().length() > 0;
    }

    /** Clears the search field without re-rendering (used when navigating away from the main menu). */
    private void clearSearchSilently() {
        if (etSearch == null) return;
        if (etSearch.getText() != null && etSearch.getText().length() > 0) {
            suppressSearchWatcher = true;
            etSearch.setText("");
            suppressSearchWatcher = false;
        }
        if (etSearch.hasFocus()) {
            etSearch.clearFocus();
            hideKeyboard();
        }
    }

    private void hideKeyboard() {
        if (etSearch == null) return;
        InputMethodManager imm = (InputMethodManager) requireContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(etSearch.getWindowToken(), 0);
    }

    /**
     * Searches every switch / clickable row of every sub-menu. Rows come straight from the same
     * builders the sub-menus use, so toggling here goes through the exact same staging, dependsOn,
     * cascade-off and locked-by-extreme logic. A query matching a category name lists all its rows.
     */
    private void runSearch(String raw) {
        String q = raw == null ? "" : raw.trim();
        if (q.isEmpty()) {
            loadMainMenu();
            return;
        }
        List<Object> defs = new ArrayList<>();
        for (Category cat : getCategories()) {
            boolean categoryMatch = ps.reso.instaeclipse.utils.dialog.MenuSearch.matches(q, cat.title, "");
            List<FeatureItem> hits = new ArrayList<>();
            List<FeatureItem> items;
            try { items = flattenItems(cat.builder.build()); } catch (Throwable t) { continue; } // one broken section must not kill the search
            for (FeatureItem fi : items) {
                if (fi.type != FeatureItem.TYPE_SWITCH && fi.type != FeatureItem.TYPE_CLICKABLE) continue;
                if (fi.title == null) continue;
                String label = fi.keywords == null ? fi.title : fi.title + " " + fi.keywords;
                if (categoryMatch || ps.reso.instaeclipse.utils.dialog.MenuSearch.matches(q, label, cat.title)) hits.add(fi);
            }
            if (!hits.isEmpty()) {
                defs.add(cat.title);
                defs.add(hits);
            }
        }
        if (defs.isEmpty()) {
            FeatureItem empty = new FeatureItem();
            empty.type = FeatureItem.TYPE_EMPTY;
            empty.title = getString(R.string.feat_search_no_results);
            empty.subtitle = getString(R.string.feat_search_empty_body);
            defs.add(empty);
        }
        showMenu("main", getString(R.string.features), defs, false);
    }

    private void loadDevMenu() {
        showMenu("dev", getString(R.string.ig_dialog_section_dev_options), buildDevDefs());
    }

    private List<Object> buildDevDefs() {
        List<Object> defs = new ArrayList<>();

        defs.add(getString(R.string.feat_features));
        defs.add(Arrays.asList(createSwitch(R.drawable.ic_tune, getString(R.string.ig_dialog_dev_enable), "isDevEnabled")));

        defs.add(getString(R.string.feat_config));
        defs.add(Arrays.asList(
                createClickable(R.drawable.ic_download, getString(R.string.ig_dialog_dev_import), this::importDevConfig),
                createClickable(R.drawable.ic_upload, getString(R.string.ig_dialog_dev_export), this::exportDevConfig),
                createClickable(R.drawable.ic_restart, getString(R.string.ig_dialog_dev_restore_default_config), this::restoreDefaultConfig)
        ));

        defs.add(getString(R.string.feat_options));
        defs.add(Arrays.asList(
                createSwitch(R.drawable.ic_ui_cancel, getString(R.string.ig_dialog_dev_remove_build_expired), "removeBuildExpiredPopup")));

        return defs;
    }


    /**
     * Ghost protections that are on and work on this Instagram. Both the Ghost mode row's
     * "N on" and its page header ("All protections off") use this.
     */
    private int ghostActiveCount() {
        return ps.reso.instaeclipse.utils.ghost.GhostPolicy.activeProtectionCount(
                key -> getCurrentState(key) && !unsupported.contains(key));
    }

    private String ghostStatusSubtitle() {
        int active = ghostActiveCount();
        int total = ps.reso.instaeclipse.utils.ghost.GhostPolicy.PROTECTION_KEYS.size();
        String status = active > 0
                ? getString(R.string.ig_ghost_status_active, active, total)
                : getString(R.string.ig_ghost_status_none);
        return status + " · " + getString(R.string.ig_ghost_star_hint);
    }

    private void updateGhostHeaderSubtitle() {
        if ("ghost".equals(currentMenu) && tvHeaderSubtitle != null) {
            tvHeaderSubtitle.setText(ghostStatusSubtitle());
            tvHeaderSubtitle.setVisibility(View.VISIBLE);
        }
    }

    private FeatureItem withQuickStar(FeatureItem item) {
        item.quickToggleKey = ps.reso.instaeclipse.utils.ghost.GhostPolicy.quickToggleKeyFor(item.prefKey);
        return item;
    }

    private FeatureItem ghostChildSwitch(int iconRes, int titleRes, int hintRes, String prefKey, String parentKey) {
        FeatureItem item = createSwitch(iconRes, getString(titleRes), prefKey);
        item.requiresAnyOf = java.util.Collections.singletonList(parentKey);
        item.subtitle = getString(hintRes);
        return item;
    }

    private void loadGhostMenu() {
        showMenu("ghost", getString(R.string.ig_dialog_section_ghost_mode), buildGhostDefs());
    }

    private List<Object> buildGhostDefs() {
        List<Object> defs = new ArrayList<>();

        defs.add(Arrays.asList(
                createMasterSwitch(getString(R.string.ig_dialog_enable_disable_all),
                        ps.reso.instaeclipse.utils.feature.FeatureFlags.GHOST_MASTER_KEYS),
                createNav(R.drawable.ic_tune, getString(R.string.ig_dialog_customize_quick_toggle), this::loadQuickTogglesMenu)
        ));

        defs.add(getString(R.string.ig_ghost_group_activity));
        defs.add(Arrays.asList(
                withQuickStar(createSwitch(R.drawable.ic_ui_eye_off, getString(R.string.ig_dialog_misc_spoof_last_seen), "spoofLastSeen")),
                createExtrasSwitch("airplaneMode")
        ));

        defs.add(getString(R.string.ig_ghost_group_messages));
        FeatureItem secretVoice = withQuickStar(createSwitch(R.drawable.ic_mic, getString(R.string.ig_dialog_ghost_secret_voice), "secretVoiceNotes"));
        secretVoice.subtitle = getString(R.string.ig_dialog_ghost_secret_voice_hint);
        FeatureItem blendVisits = withQuickStar(createSwitch(R.drawable.ic_ui_chat, getString(R.string.ig_dialog_ghost_hide_blend_visits), "hideBlendVisits"));
        blendVisits.subtitle = getString(R.string.ig_dialog_ghost_hide_blend_visits_hint);
        defs.add(Arrays.asList(
                withQuickStar(createSwitch(R.drawable.ic_eye_off, getString(R.string.ig_dialog_ghost_hide_dm_seen), "isGhostSeen")),
                ghostChildSwitch(R.drawable.ic_eye, R.string.ig_dialog_ghost_mark_read_local, R.string.ig_dialog_ghost_mark_read_local_hint, "markSeenReadLocally", "isGhostSeen"),
                ghostChildSwitch(R.drawable.ic_chat, R.string.ig_dialog_ghost_seen_after_reply, R.string.ig_feat_mark_read_after_reply_hint, "markReadAfterReply", "isGhostSeen"),
                ghostChildSwitch(R.drawable.ic_chat, R.string.ig_dialog_ghost_seen_after_reacting, R.string.ig_dialog_ghost_seen_after_reacting_hint, "seenAfterReacting", "isGhostSeen"),
                ghostChildSwitch(R.drawable.ic_eye, R.string.ig_dialog_ghost_mark_chat_read, R.string.ig_dialog_ghost_mark_chat_read_hint, "markChatRead", "isGhostSeen"),
                ghostChildSwitch(R.drawable.ic_eye, R.string.ig_dialog_ghost_mark_read_eye, R.string.ig_dialog_ghost_mark_read_eye_hint, "markReadEyeButton", "isGhostSeen"),
                createSwitch(R.drawable.ic_eye, getString(R.string.ig_dialog_ghost_read_receipt_chats), "readReceiptChats"),
                withQuickStar(createSwitch(R.drawable.ic_chat, getString(R.string.ig_dialog_ghost_hide_typing), "isGhostTyping")),
                secretVoice,
                blendVisits
        ));

        defs.add(getString(R.string.ig_ghost_group_stories_live));
        defs.add(Arrays.asList(
                withQuickStar(createSwitch(R.drawable.ic_story_ring, getString(R.string.ig_dialog_ghost_hide_story_views), "isGhostStory")),
                ghostChildSwitch(R.drawable.ic_story_ring, R.string.ig_dialog_ghost_story_seen_interaction, R.string.ig_dialog_ghost_story_seen_interaction_hint, "storySeenAfterInteraction", "isGhostStory"),
                withQuickStar(createSwitch(R.drawable.ic_live, getString(R.string.ig_dialog_ghost_hide_live_presence), "isGhostLive"))
        ));

        defs.add(getString(R.string.ig_ghost_group_screenshots));
        defs.add(Arrays.asList(
                withQuickStar(withInfo(createSwitch(R.drawable.ic_camera, getString(R.string.ig_dialog_ghost_bypass_screenshot), "isGhostScreenshot"), R.string.ig_dialog_ghost_screenshots_info)),
                withQuickStar(withInfo(createSwitch(R.drawable.ic_camera, getString(R.string.ig_dialog_ghost_allow_screenshots_dms), "allowScreenshots"), R.string.ig_dialog_ghost_allow_screenshots_info))
        ));

        defs.add(getString(R.string.ig_ghost_group_view_once));
        FeatureItem unlimitedReplays = withQuickStar(createSwitch(R.drawable.ic_eye, getString(R.string.ig_dialog_ghost_unlimited_replays), "unlimitedViewOnceReplays"));
        unlimitedReplays.subtitle = getString(R.string.ig_dialog_ghost_unlimited_replays_hint);
        defs.add(Arrays.asList(
                withQuickStar(withInfo(createSwitch(R.drawable.ic_eye_off, getString(R.string.ig_dialog_ghost_hide_view_once), "isGhostViewOnce"), R.string.ie_info_hide_view_once)),
                unlimitedReplays,
                withQuickStar(withInfo(createSwitch(R.drawable.ic_eye, getString(R.string.ig_dialog_ghost_permanent_view_once), "permanentViewMode"), R.string.ie_info_permanent_view))
        ));

        return defs;
    }


    /** A switch for an {@link ps.reso.instaeclipse.utils.feature.ExtrasFeatures} flag, with its label and icon. */
    private FeatureItem createExtrasSwitch(String flag) {
        ps.reso.instaeclipse.utils.feature.ExtrasFeatures.Entry e = ps.reso.instaeclipse.utils.feature.ExtrasFeatures.entry(flag);
        if (e == null) throw new IllegalArgumentException("Not an Extras flag: " + flag);
        return createSwitch(e.icon, getString(e.label), flag);
    }

    /** Incoming call blocker: who may call, and the account list the two list modes use. */
    @android.annotation.SuppressLint("ResourceType") // the choices use their position as id
    private void showCallBlockerDialog() {
        int[] modes = {R.string.ig_call_block_mode_everyone, R.string.ig_call_block_mode_nobody,
                R.string.ig_call_block_mode_only, R.string.ig_call_block_mode_except};
        android.widget.LinearLayout box = dialogBox();
        android.widget.RadioGroup group = new android.widget.RadioGroup(requireContext());
        int current = Math.max(0, Math.min(modes.length - 1, localCache.getInt("callBlockMode", 0)));
        for (int i = 0; i < modes.length; i++) {
            android.widget.RadioButton option = new android.widget.RadioButton(requireContext());
            option.setId(i + 1);
            option.setText(modes[i]);
            group.addView(option);
        }
        group.check(current + 1);
        box.addView(group);
        android.widget.EditText accounts = linesInput(R.string.ig_call_block_accounts_hint, "callBlockAccounts");
        box.addView(accounts);
        android.widget.ScrollView scroll = new android.widget.ScrollView(requireContext());
        scroll.addView(box);
        // setMessage and setView together: the note sits above the options.
        GlassDialogs.builder(requireContext()).setTitle(R.string.ig_call_block_title)
                .setMessage(R.string.ig_call_block_note).setView(scroll)
                .setPositiveButton(R.string.ig_profile_spoofer_save, (d, w) -> {
                    putStringPref("callBlockAccounts", accounts.getText().toString().trim());
                    putIntPref("callBlockMode", Math.max(0, group.getCheckedRadioButtonId() - 1));
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }
    private void loadMessagesMenu() {
        showMenu("messages", getString(R.string.menu_messages), buildMessagesDefs());
    }

    private List<Object> buildMessagesDefs() {
        List<Object> defs = new ArrayList<>();

        defs.add(getString(R.string.ie_msg_group_vanish));
        defs.add(Arrays.asList(
                withInfo(createSwitch(R.drawable.ic_timer, getString(R.string.ig_dialog_ghost_keep_disappearing), "keepEphemeralMessages"), R.string.ie_info_keep_disappearing)
        ));

        defs.add(getString(R.string.ie_msg_group_edits));
        defs.add(Arrays.asList(
                withInfo(createSwitch(R.drawable.ic_chat, getString(R.string.ig_dialog_ghost_edit_history), "keepEditHistory"), R.string.ie_info_edit_history)
        ));

        defs.add(getString(R.string.ie_msg_group_chat_tools));
        FeatureItem callBlocker = createClickable(R.drawable.ic_block, getString(R.string.ig_call_block_title), this::showCallBlockerDialog);
        callBlocker.supportKey = "callBlockMode";
        defs.add(Arrays.asList(
                createSwitch(R.drawable.ic_jump_first, getString(R.string.ig_dialog_ghost_jump_first), "jumpToFirstMessage"),
                withInfo(createSwitch(R.drawable.ic_ui_phone_check, getString(R.string.ig_call_confirm), "confirmCalls"), R.string.ie_info_confirm_calls),
                callBlocker,
                createSwitch(R.drawable.ic_chat, getString(R.string.ig_dialog_translate_messages), "translateMessages"),
                createSwitch(R.drawable.ic_chat, getString(R.string.ig_dialog_bulk_unsend), "bulkUnsend"),
                createSwitch(R.drawable.ic_ui_save, getString(R.string.ig_dialog_ghost_chat_export), "chatExport"),
                createSwitch(R.drawable.ic_mic, getString(R.string.ig_dialog_voice_messages_list), "voiceMessagesList")
        ));

        defs.add(getString(R.string.ie_msg_group_inbox));
        defs.add(Arrays.asList(
                createSwitch(R.drawable.ic_ui_eye_off, getString(R.string.ig_dialog_distraction_hide_notes_tray), "hideNotesTray"),
                withInfo(createSwitch(R.drawable.ic_ui_person, getString(R.string.ig_hide_dm_suggestions), "hideDmSuggestions"), R.string.ie_info_hide_dm_suggestions),
                createSwitch(R.drawable.ic_ui_chat, getString(R.string.ig_dialog_hide_dm_blend), "hideDmBlend"),
                createSwitch(R.drawable.ic_block, getString(R.string.ig_dialog_misc_hide_share_create_group), "hideShareCreateGroup")
        ));
        addCatalog(defs, ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_MESSAGES);

        return defs;
    }

    private void loadUnsentMenu() {
        showMenu("unsent", getString(R.string.ig_dialog_unsent_title), buildUnsentDefs());
    }

    private List<Object> buildUnsentDefs() {
        List<Object> defs = new ArrayList<>();
        defs.add(getString(R.string.ie_msg_group_unsend));
        defs.add(Arrays.asList(
                withInfo(createSwitch(R.drawable.ic_chat, getString(R.string.ig_dialog_ghost_keep_unsent), "keepUnsentMessages"), R.string.ie_info_keep_unsent),
                withInfo(createSwitch(R.drawable.ic_chat, getString(R.string.ie_keep_unsent_in_chat), "keepUnsentInChat"), R.string.ie_keep_unsent_in_chat_hint),
                createSwitch(R.drawable.ic_eye_off, getString(R.string.ie_hide_unsent_label), "hideUnsentLabel"),
                createSwitch(R.drawable.ic_delete, getString(R.string.ie_show_deleted_button), "showDeletedMessagesButton")
        ));

        addCatalog(defs, ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_UNSENT);
        return defs;
    }

    private void loadInstantsMenu() {
        showMenu("instants", getString(R.string.menu_instants), buildInstantsDefs());
    }

    private List<Object> buildInstantsDefs() {
        List<Object> defs = new ArrayList<>();
        defs.add(getString(R.string.feat_features));
        defs.add(Arrays.asList(
                createSwitch(R.drawable.ic_download, getString(R.string.ig_dialog_misc_save_instants), "saveInstants"),
                createSwitch(R.drawable.ic_timer, getString(R.string.ig_instant_history_title), "keepInstantHistory"),
                createSwitch(R.drawable.ic_upload, getString(R.string.ig_dialog_misc_upload_instants), "uploadInstants"),
                withInfo(createSwitch(R.drawable.ic_ui_bolt_off, getString(R.string.ig_hide_instants), "hideInstants"), R.string.ie_info_hide_instants)
        ));
        addCatalog(defs, ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_INSTANTS);
        return defs;
    }

    private void loadHistoryMenu() {
        showMenu("history", getString(R.string.menu_history), buildHistoryDefs());
    }

    private List<Object> buildHistoryDefs() {
        List<Object> defs = new ArrayList<>();
        addCatalog(defs, ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_HISTORY);
        return defs;
    }


    private void loadQuickTogglesMenu() {
        showMenu("qt", getString(R.string.ig_dialog_section_quick_toggle), buildQuickTogglesDefs());
    }

    private List<Object> buildQuickTogglesDefs() {
        List<Object> defs = new ArrayList<>();

        defs.add(getString(R.string.feat_features));
        defs.add(Arrays.asList(
                createMasterSwitch(getString(R.string.ig_dialog_enable_disable_all), Arrays.asList(
                        "quickToggleSpoofLastSeen", "quickToggleSeen", "quickToggleTyping",
                        "quickToggleSecretVoice", "quickToggleBlendVisits",
                        "quickToggleStory", "quickToggleLive",
                        "quickToggleScreenshot", "quickToggleAllowScreenshots",
                        "quickToggleViewOnce", "quickToggleUnlimitedReplays", "quickTogglePermanentView",
                        "quickToggleEphemeral"
                )),
                createSwitch(R.drawable.ic_ui_eye_off, getString(R.string.ig_dialog_quick_spoof_last_seen), "quickToggleSpoofLastSeen"),
                createSwitch(R.drawable.ic_eye_off, getString(R.string.ig_dialog_quick_hide_seen), "quickToggleSeen"),
                createSwitch(R.drawable.ic_chat, getString(R.string.ig_dialog_quick_hide_typing), "quickToggleTyping"),
                createSwitch(R.drawable.ic_mic, getString(R.string.ig_dialog_quick_secret_voice), "quickToggleSecretVoice"),
                createSwitch(R.drawable.ic_ui_chat, getString(R.string.ig_dialog_quick_hide_blend_visits), "quickToggleBlendVisits"),
                createSwitch(R.drawable.ic_story_ring, getString(R.string.ig_dialog_quick_hide_story_seen), "quickToggleStory"),
                createSwitch(R.drawable.ic_live, getString(R.string.ig_dialog_quick_hide_live_seen), "quickToggleLive"),
                createSwitch(R.drawable.ic_camera, getString(R.string.ig_dialog_quick_disable_screenshot), "quickToggleScreenshot"),
                createSwitch(R.drawable.ic_camera, getString(R.string.ig_dialog_quick_allow_screenshots), "quickToggleAllowScreenshots"),
                createSwitch(R.drawable.ic_eye_off, getString(R.string.ig_dialog_quick_hide_view_once), "quickToggleViewOnce"),
                createSwitch(R.drawable.ic_eye, getString(R.string.ig_dialog_quick_unlimited_replays), "quickToggleUnlimitedReplays"),
                createSwitch(R.drawable.ic_eye, getString(R.string.ig_dialog_quick_permanent_view), "quickTogglePermanentView"),
                createSwitch(R.drawable.ic_timer, getString(R.string.ig_dialog_quick_keep_ephemeral), "quickToggleEphemeral")
        ));

        return defs;
    }


    private void loadAdsMenu() {
        showMenu("ads", getString(R.string.menu_ads_tracking), buildAdsDefs());
    }

    private List<Object> buildAdsDefs() {
        List<Object> defs = new ArrayList<>();

        defs.add(getString(R.string.feat_features));
        defs.add(Arrays.asList(
                createMasterSwitch(getString(R.string.ig_dialog_enable_disable_all), Arrays.asList("isAdBlockEnabled", "isAnalyticsBlocked", "disableTrackingLinks")),
                createSwitch(R.drawable.ic_shield, getString(R.string.ig_dialog_ad_block_ads), "isAdBlockEnabled"),
                createSwitch(R.drawable.ic_shield, getString(R.string.ig_dialog_ad_block_analytics), "isAnalyticsBlocked"),
                createSwitch(R.drawable.ic_ui_shield, getString(R.string.ig_dialog_ad_disable_tracking), "disableTrackingLinks")
        ));
        // Outside the master switch: what Instagram keeps about your searches (#280)
        defs.add(getString(R.string.feat_options));
        defs.add(Arrays.asList(
                withInfo(createSwitch(R.drawable.ic_ui_search_off, getString(R.string.ig_disable_search_history), "disableSearchHistory"), R.string.ie_info_disable_search_history)
        ));

        return defs;
    }


    private void loadFeedMenu() {
        showMenu("feed", getString(R.string.menu_feed), buildFeedDefs());
    }

    private List<Object> buildFeedDefs() {
        List<Object> defs = new ArrayList<>();

        defs.add(getString(R.string.ig_dialog_menu_clean_feed));
        defs.add(Arrays.asList(
                createSwitch(R.drawable.ic_ui_funnel, getString(R.string.ig_dialog_clean_feed_hide_suggested), "hideSuggestionsInFeed"),
                createSwitch(R.drawable.ic_ui_at, getString(R.string.ig_dialog_clean_feed_hide_threads), "hideThreadsSuggestions"),
                createSwitch(R.drawable.ic_sparkle, getString(R.string.ig_dialog_clean_feed_hide_suggested_reels), "hideSuggestionsInReels"),
                createSwitch(R.drawable.ic_block, getString(R.string.ig_dialog_clean_feed_hide_paid), "hidePaidPartnerships"),
                createSwitch(R.drawable.ic_ui_heart, getString(R.string.ig_dialog_clean_feed_hide_liked), "hideLikedPosts"),
                createSwitch(R.drawable.ic_ui_chat, getString(R.string.ig_dialog_clean_feed_hide_community_notes), "hideCommunityNotes"),
                createSwitch(R.drawable.ic_ui_person, getString(R.string.ig_dialog_clean_feed_following_only), "followingOnlyFeed"),
                createSwitch(R.drawable.ic_ui_search_off, getString(R.string.ig_dialog_misc_disable_discover_people), "disableDiscoverPeople")
        ));

        defs.add(getString(R.string.ig_dialog_menu_explore));
        defs.add(Arrays.asList(
                createSwitch(R.drawable.ic_search, getString(R.string.ig_explore_hide_grid), "hideExploreGrid"),
                createSwitch(R.drawable.ic_search, getString(R.string.ig_explore_no_personalization), "exploreNoPersonalization"),
                createSwitch(R.drawable.ic_search, getString(R.string.ig_explore_hide_search_suggestions), "hideSearchSuggestions")
        ));

        defs.add(getString(R.string.feat_options));
        defs.add(Arrays.asList(
                createSwitch(R.drawable.ic_ui_expand_more, getString(R.string.ig_dialog_clean_feed_expand_captions), "expandCaptions"),
                createSwitch(R.drawable.ic_timer, getString(R.string.ig_dialog_misc_exact_timestamps), "exactTimestamps"),
                timestampFormatItem(),
                createSwitch(R.drawable.ic_search, getString(R.string.ig_dialog_misc_photo_zoom), "enablePhotoZoom"),
                createSwitch(R.drawable.ic_ui_block, getString(R.string.ig_dialog_misc_disable_video_autoplay), "disableVideoAutoPlay"),
                withInfo(createSwitch(R.drawable.ic_restart, getString(R.string.ig_confirm_refresh), "confirmFeedRefresh"), R.string.ie_info_confirm_refresh),
                createClickable(R.drawable.ic_sparkle, feedCornerText(), this::chooseFeedCorner),
                createSwitch(R.drawable.ic_sparkle, getString(R.string.sb_like_follows), "likeFollowsCharacters"),
                likeAnimItem()
        ));

        defs.add(getString(R.string.ig_dialog_feed_declutter));
        defs.add(Arrays.asList(
                createSwitch(R.drawable.ic_eye_off, getString(R.string.ig_feat_hide_feed_follow), "hideFeedFollowButton")
        ));

        defs.add(getString(R.string.ig_dialog_feed_video_controls));
        defs.add(Arrays.asList(
                createSwitch(R.drawable.ic_movie, getString(R.string.ig_dialog_feed_video_tap_pause), "feedVideoTapPause"),
                createSwitch(R.drawable.ic_movie, getString(R.string.ig_dialog_feed_video_seek_bar), "feedVideoSeekBar"),
                createSwitch(R.drawable.ic_movie, getString(R.string.ig_dialog_feed_video_hold_2x), "feedVideoHold2x"),
                createSwitch(R.drawable.ic_movie, getString(R.string.ig_dialog_feed_video_double_tap_skip), "feedVideoDoubleTapSkip"),
                createClickable(R.drawable.ic_timer, feedSkipText(), this::chooseFeedSkip)
        ));

        addCatalog(defs, ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_FEED);

        return defs;
    }


    private void loadDistractionMenu() {
        showMenu("distract", getString(R.string.ig_dialog_section_distraction_free), buildDistractionDefs());
    }

    private List<Object> buildDistractionDefs() {
        List<Object> defs = new ArrayList<>();

        List<String> distractionKeys = Arrays.asList(
                "disableStories", "disableFeed", "disableReels",
                "disableReelsExceptDM", "disableExplore", "disableComments"
        );

        // Extreme Mode: only enabled once the user has selected at least one feature
        FeatureItem extreme = createSwitch(R.drawable.ic_block, getString(R.string.ig_dialog_distraction_extreme_mode), "isExtremeMode");
        extreme.isExtreme = true;
        extreme.requiresAnyOf = distractionKeys;

        defs.add(getString(R.string.feat_danger_zone));
        defs.add(Arrays.asList(extreme, focusLockItem(), focusScheduleItem()));

        // Master switch and all feature toggles: locked once extreme mode is active
        FeatureItem masterSwitch = createMasterSwitch(getString(R.string.ig_dialog_enable_disable_all), distractionKeys);
        masterSwitch.disabledWhenTrue = "isExtremeMode";

        FeatureItem disableReels = createSwitchWithCascadeOff(R.drawable.ic_movie, getString(R.string.ig_dialog_distraction_disable_reels), "disableReels", "disableReelsExceptDM");
        disableReels.disabledWhenTrue = "isExtremeMode";

        FeatureItem disableReelsExceptDM = createSwitchWithDependency(R.drawable.ic_movie, getString(R.string.ig_dialog_distraction_disable_reels_except_dm), "disableReelsExceptDM", "disableReels");
        disableReelsExceptDM.disabledWhenTrue = "isExtremeMode";

        defs.add(getString(R.string.feat_features));
        defs.add(Arrays.asList(
                masterSwitch,
                createSwitchLockedByExtreme(R.drawable.ic_story_ring, getString(R.string.ig_dialog_distraction_disable_stories), "disableStories"),
                createSwitchLockedByExtreme(R.drawable.ic_block, getString(R.string.ig_dialog_distraction_disable_feed), "disableFeed"),
                disableReels,
                disableReelsExceptDM,
                createSwitchLockedByExtreme(R.drawable.ic_search, getString(R.string.ig_dialog_distraction_disable_explore), "disableExplore"),
                createSwitchLockedByExtreme(R.drawable.ic_chat, getString(R.string.ig_dialog_distraction_disable_comments), "disableComments")
        ));
        // Outside extreme mode: parts of the app removed (Meta AI, prompts, upsells)
        defs.add(getString(R.string.feat_options));
        defs.add(Arrays.asList(
                createSwitch(R.drawable.ic_ui_cancel, getString(R.string.ig_dialog_misc_remove_meta_ai), "removeMetaAI"),
                createExtrasSwitch("hideOnboardingPrompts"),
                createSwitch(R.drawable.ic_ui_block, getString(R.string.ig_dialog_clean_feed_hide_plus), "hidePlusUpsells")
        ));
        return defs;
    }


    /** Navigation (#238): hide and reorder the bottom-nav tabs, startup tab and gestures. */
    private void loadNavigationMenu() {
        showMenu("navigation", getString(R.string.menu_navigation), buildNavigationDefs());
    }

    private List<Object> buildNavigationDefs() {
        List<Object> defs = new ArrayList<>();

        defs.add(getString(R.string.menu_nav_tabs));
        defs.add(Arrays.asList(
                createSwitch(R.drawable.ic_block, getString(R.string.ig_nav_tab_home), "hideTabHome"),
                createSwitch(R.drawable.ic_block, getString(R.string.ig_nav_tab_reels), "hideTabReels"),
                createSwitch(R.drawable.ic_block, getString(R.string.ig_nav_tab_create), "hideTabCreate"),
                createSwitch(R.drawable.ic_block, getString(R.string.ig_nav_tab_messages), "hideTabMessages"),
                createSwitch(R.drawable.ic_block, getString(R.string.ig_nav_tab_activity), "hideTabActivity"),
                createSwitch(R.drawable.ic_block, getString(R.string.ig_nav_tab_profile), "hideTabProfile")
        ));

        defs.add(getString(R.string.menu_nav_order));
        defs.add(Arrays.asList(
                createClickable(R.drawable.ic_tune, getString(R.string.ig_nav_tab_order), this::showTabOrderDialog),
                createClickable(R.drawable.ic_tune, startupTabLabel(), this::showStartupTabDialog)
        ));

        defs.add(getString(R.string.menu_nav_gestures));
        defs.add(Arrays.asList(createExtrasSwitch("disableSwipeToCamera"),
                withInfo(createSwitch(R.drawable.ic_home, getString(R.string.ig_back_leaves_home), "backLeavesHome"), R.string.ie_info_back_leaves_home)));

        return defs;
    }


    /** #238: reorder the bottom-nav tabs (saved as the "navTabOrder" string pref). */
    private void showTabOrderDialog() {
        final String[] ids = ps.reso.instaeclipse.mods.ui.DistractionFreeUIHook.ORDERABLE_TABS;
        final java.util.Map<String, String> labels = new java.util.HashMap<>();
        labels.put("feed_tab", getString(R.string.ig_nav_name_home));
        labels.put("clips_tab", getString(R.string.ig_nav_name_reels));
        labels.put("search_tab", getString(R.string.ig_nav_name_search));
        labels.put("creation_tab", getString(R.string.ig_nav_name_create));
        labels.put("direct_tab", getString(R.string.ig_nav_name_messages));
        labels.put("news_tab", getString(R.string.ig_nav_name_activity));
        labels.put("profile_tab", getString(R.string.ig_nav_name_profile));
        final java.util.List<String> order = new java.util.ArrayList<>();
        for (String n : localCache.getString("navTabOrder", "").split(","))
            if (java.util.Arrays.asList(ids).contains(n.trim()) && !order.contains(n.trim())) order.add(n.trim());
        for (String n : ids) if (!order.contains(n)) order.add(n);

        final android.widget.LinearLayout list = new android.widget.LinearLayout(requireContext());
        list.setOrientation(android.widget.LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        list.setPadding(pad, pad / 2, pad, 0);
        final Runnable[] render = new Runnable[1];
        render[0] = () -> {
            list.removeAllViews();
            for (int i = 0; i < order.size(); i++) {
                final int idx = i;
                android.widget.LinearLayout row = new android.widget.LinearLayout(requireContext());
                row.setGravity(android.view.Gravity.CENTER_VERTICAL);
                android.widget.TextView name = new android.widget.TextView(requireContext());
                name.setText((i + 1) + ".  " + labels.get(order.get(i)));
                name.setTextSize(16);
                row.addView(name, new android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                for (final int dir : new int[]{-1, 1}) {
                    android.widget.Button b = new android.widget.Button(requireContext(), null, android.R.attr.borderlessButtonStyle);
                    b.setText(dir < 0 ? "↑" : "↓");
                    b.setEnabled(dir < 0 ? idx > 0 : idx < order.size() - 1);
                    b.setOnClickListener(v -> {
                        java.util.Collections.swap(order, idx, idx + dir);
                        render[0].run();
                    });
                    row.addView(b, new android.widget.LinearLayout.LayoutParams(
                            (int) (48 * getResources().getDisplayMetrics().density), ViewGroup.LayoutParams.WRAP_CONTENT));
                }
                list.addView(row);
            }
        };
        render[0].run();
        android.widget.TextView hint = new android.widget.TextView(requireContext());
        hint.setText(R.string.ig_nav_tab_order_hint);
        hint.setPadding(0, pad / 2, 0, 0);
        android.widget.LinearLayout box = new android.widget.LinearLayout(requireContext());
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.addView(list);
        box.addView(hint);
        box.setPadding(pad, 0, pad, 0);
        GlassDialogs.builder(requireContext())
                .setTitle(R.string.ig_nav_tab_order)
                .setView(box)
                .setPositiveButton(android.R.string.ok, (d, w) -> saveTabOrder(String.join(",", order)))
                .setNeutralButton(R.string.ig_nav_tab_order_reset, (d, w) -> saveTabOrder(""))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private String shareDomainLabel() {
        String d = localCache.getString("customShareDomain", "");
        return getString(R.string.ig_dialog_extras_share_domain) + "  ·  "
                + (d.isEmpty() ? getString(R.string.ig_dialog_extras_share_domain_off) : d);
    }

    /** Custom share domain (saved as the "customShareDomain" string pref). */
    private void showShareDomainDialog() {
        final android.widget.EditText input = new android.widget.EditText(requireContext());
        input.setSingleLine(true);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint("ddinstagram.com");
        input.setText(localCache.getString("customShareDomain", ""));
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        android.widget.FrameLayout box = new android.widget.FrameLayout(requireContext());
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(input);
        GlassDialogs.builder(requireContext())
                .setTitle(R.string.ig_dialog_extras_share_domain)
                .setMessage(R.string.ig_dialog_extras_share_domain_hint)
                .setView(box)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    String domain = ps.reso.instaeclipse.mods.ads.ShareDomain.normalize(input.getText().toString());
                    if (domain == null) {
                        ps.reso.instaeclipse.utils.toast.IeToast.makeText(requireContext(), R.string.ig_dialog_extras_share_domain_invalid,
                                android.widget.Toast.LENGTH_SHORT).show();
                        return;
                    }
                    localCache.edit().putString("customShareDomain", domain).commit();
                    makeLocalCacheWorldReadable();
                    Intent b = new Intent("ps.reso.instaeclipse.ACTION_UPDATE_PREF_STRING");
                    b.putExtra("key", "customShareDomain");
                    b.putExtra("value", domain);
                    ps.reso.instaeclipse.utils.core.CommonUtils.broadcastToInstagram(requireContext(), b);
                    loadAdsMenu();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private String[] startupTabNames() {
        return new String[]{
                getString(R.string.ig_dialog_extras_share_domain_off),
                getString(R.string.ig_nav_name_home),
                getString(R.string.ig_nav_name_reels),
                getString(R.string.ig_nav_name_messages),
                getString(R.string.ig_nav_name_search),
                getString(R.string.ig_nav_name_profile),
                getString(R.string.ig_nav_name_activity)};
    }

    /** Date format row: greyed out until "Show exact dates" is on (#265). */
    private FeatureItem timestampFormatItem() {
        FeatureItem item = createClickable(R.drawable.ic_ui_timer, getString(R.string.ig_timestamp_format) + "  ·  " + timestampFormatName(localCache.getString("exactTimestampFormat", "")),
                this::showTimestampFormatDialog);
        item.requiresAnyOf = Arrays.asList("exactTimestamps");
        return item;
    }

    private String timestampFormatName(String pattern) {
        String sample = ps.reso.instaeclipse.utils.text.TimestampFormat.format(pattern, new java.util.Date(), java.util.Locale.getDefault());
        return pattern.isEmpty() ? getString(R.string.ig_timestamp_format_default) + "  ·  " + sample : sample;
    }

    /** Presets shown as today's date in that format, plus a custom pattern with a live preview. */
    private void showTimestampFormatDialog() {
        String[] presets = ps.reso.instaeclipse.utils.text.TimestampFormat.PRESETS;
        String current = localCache.getString("exactTimestampFormat", "");
        String[] rows = new String[presets.length + 1];
        int checked = presets.length;
        for (int i = 0; i < presets.length; i++) {
            rows[i] = timestampFormatName(presets[i]);
            if (presets[i].equals(current)) checked = i;
        }
        rows[presets.length] = checked == presets.length
                ? getString(R.string.ig_timestamp_format_custom) + "  ·  " + timestampFormatName(current)
                : getString(R.string.ig_timestamp_format_custom);
        GlassDialogs.builder(requireContext())
                .setTitle(R.string.ig_timestamp_format)
                .setSingleChoiceItems(rows, checked, (d, which) -> {
                    d.dismiss();
                    if (which == presets.length) showCustomTimestampFormat();
                    else saveTimestampFormat(presets[which]);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showCustomTimestampFormat() {
        android.content.Context c = requireContext();
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        android.widget.LinearLayout box = new android.widget.LinearLayout(c);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, 0);
        final android.widget.EditText input = new android.widget.EditText(c);
        input.setSingleLine(true);
        String current = localCache.getString("exactTimestampFormat", "");
        input.setText(current.isEmpty() ? "yyyy-MM-dd HH:mm:ss" : current);
        final android.widget.TextView preview = new android.widget.TextView(c);
        preview.setPadding(0, pad / 2, 0, 0);
        preview.setTextSize(16);
        box.addView(input);
        box.addView(preview);
        Runnable update = () -> {
            String p = input.getText().toString();
            preview.setText(ps.reso.instaeclipse.utils.text.TimestampFormat.isValid(p) && !p.isEmpty()
                    ? ps.reso.instaeclipse.utils.text.TimestampFormat.format(p, new java.util.Date(), java.util.Locale.getDefault())
                    : getString(R.string.ig_timestamp_format_invalid));
        };
        input.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int n) {}
            public void onTextChanged(CharSequence s, int a, int b, int n) {}
            public void afterTextChanged(android.text.Editable s) { update.run(); }
        });
        update.run();
        GlassDialogs.builder(c)
                .setTitle(R.string.ig_timestamp_format_custom)
                .setMessage(R.string.ig_timestamp_format_custom_hint)
                .setView(box)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    String p = input.getText().toString().trim();
                    if (!ps.reso.instaeclipse.utils.text.TimestampFormat.isValid(p)) {
                        ps.reso.instaeclipse.utils.toast.IeToast.makeText(c, R.string.ig_timestamp_format_invalid,
                                android.widget.Toast.LENGTH_SHORT).show();
                        return;
                    }
                    saveTimestampFormat(p);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void saveTimestampFormat(String pattern) {
        localCache.edit().putString("exactTimestampFormat", pattern).commit();
        makeLocalCacheWorldReadable();
        Intent b = new Intent("ps.reso.instaeclipse.ACTION_UPDATE_PREF_STRING");
        b.putExtra("key", "exactTimestampFormat");
        b.putExtra("value", pattern);
        ps.reso.instaeclipse.utils.core.CommonUtils.broadcastToInstagram(requireContext(), b);
        loadFeedMenu();
    }

    private String startupTabLabel() {
        int i = Arrays.asList(ps.reso.instaeclipse.mods.ui.StartupTabHook.TABS).indexOf(localCache.getString("startupTab", ""));
        return getString(R.string.ig_dialog_extras_startup_tab) + "  ·  " + startupTabNames()[Math.max(i, 0)];
    }

    /** Which tab Instagram opens on (saved as the "startupTab" string pref). */
    private void showStartupTabDialog() {
        String[] tabs = ps.reso.instaeclipse.mods.ui.StartupTabHook.TABS;
        int current = Math.max(Arrays.asList(tabs).indexOf(localCache.getString("startupTab", "")), 0);
        GlassDialogs.builder(requireContext())
                .setTitle(R.string.ig_dialog_extras_startup_tab)
                .setSingleChoiceItems(startupTabNames(), current, (d, which) -> {
                    localCache.edit().putString("startupTab", tabs[which]).commit();
                    makeLocalCacheWorldReadable();
                    Intent b = new Intent("ps.reso.instaeclipse.ACTION_UPDATE_PREF_STRING");
                    b.putExtra("key", "startupTab");
                    b.putExtra("value", tabs[which]);
                    ps.reso.instaeclipse.utils.core.CommonUtils.broadcastToInstagram(requireContext(), b);
                    d.dismiss();
                    loadNavigationMenu();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void saveTabOrder(String value) {
        localCache.edit().putString("navTabOrder", value).commit();
        makeLocalCacheWorldReadable();
        Intent b = new Intent("ps.reso.instaeclipse.ACTION_UPDATE_PREF_STRING");
        b.putExtra("key", "navTabOrder");
        b.putExtra("value", value);
        ps.reso.instaeclipse.utils.core.CommonUtils.broadcastToInstagram(requireContext(), b);
    }

    private FeatureItem createSwitchLockedByExtreme(String title, String prefKey) {
        FeatureItem item = createSwitch(title, prefKey);
        item.disabledWhenTrue = "isExtremeMode";
        return item;
    }

    private FeatureItem createSwitchLockedByExtreme(int iconRes, String title, String prefKey) {
        FeatureItem item = createSwitchLockedByExtreme(title, prefKey);
        item.iconRes = iconRes;
        return item;
    }

    private void loadInteractionsMenu() {
        showMenu("interactions", getString(R.string.menu_likes_comments), buildInteractionsDefs());
    }

    private List<Object> buildInteractionsDefs() {
        List<Object> defs = new ArrayList<>();

        defs.add(getString(R.string.feat_features));
        defs.add(Arrays.asList(
                createSwitch(R.drawable.ic_heart, getString(R.string.ig_dialog_misc_disable_double_tap_like), "disableDoubleTapLike"),
                createSwitch(R.drawable.ic_heart, getString(R.string.ig_dialog_misc_like_undo), "likeUndo"),
                withInfo(createSwitch(R.drawable.ic_heart, getString(R.string.ig_confirm_likes), "confirmLikes"), R.string.ie_info_confirm_likes),
                createSwitch(R.drawable.ic_content_copy, getString(R.string.ig_dialog_misc_copy_comment), "enableCopyComment"),
                createSwitch(R.drawable.ic_search, getString(R.string.ig_dialog_misc_comment_search), "commentSearch"),
                createSwitch(R.drawable.ic_content_copy, getString(R.string.ig_dialog_misc_copy_caption), "enableCaptionCopy"),
                createSwitch(R.drawable.ic_block, getString(R.string.ig_dialog_misc_disable_repost), "disableRepost")
        ));

        return defs;
    }


    /** Catalog switches of {@code section} under a "More" header; same entries as the in-Instagram menu. */
    private void addCatalog(List<Object> defs, String section) {
        List<FeatureItem> items = new ArrayList<>();
        for (ps.reso.instaeclipse.utils.feature.FeatureCatalog.Entry e : ps.reso.instaeclipse.utils.feature.FeatureCatalog.section(section)) {
            if (e.type != ps.reso.instaeclipse.utils.feature.FeatureCatalog.Type.BOOL) continue; // value rows are edited in Instagram's menu
            FeatureItem item = e.parent == null
                    ? createSwitch(e.icon, getString(e.label), e.key)
                    : createSwitchWithDependency(e.icon, getString(e.label), e.key, e.parent);
            if (e.summary != 0) item.subtitle = getString(e.summary);
            item.isNew = e.isNew();
            items.add(item);
        }
        if (items.isEmpty()) return;
        defs.add(getString(R.string.cat_more_options));
        defs.add(items);
    }





    private void loadProfilesMenu() {
        showMenu("profiles", getString(R.string.menu_profiles), buildProfilesDefs());
    }

    private List<Object> buildProfilesDefs() {
        List<Object> defs = new ArrayList<>();

        defs.add(getString(R.string.feat_features));
        defs.add(Arrays.asList(
                withInfo(createSwitch(R.drawable.ic_content_copy, getString(R.string.ig_profile_menu_tools), "profileMenuTools"), R.string.ie_info_profile_menu_tools),
                withInfo(createSwitch(R.drawable.ic_heart, getString(R.string.ig_post_counts_feature), "postCountSpoof"), R.string.ig_post_counts_hint),
                withInfo(createSwitch(R.drawable.ic_eye, getString(R.string.ig_profile_spoofer), "profileSpoofer"), R.string.ig_profile_spoofer_note),
                profileSpoofItem(),
                withInfo(createSwitch(R.drawable.ic_search, getString(R.string.ig_profile_analyzer), "profileAnalyzer"), R.string.ie_info_profile_analyzer),
                createTool(R.drawable.ic_ui_chart_analyzer, getString(R.string.an_open), getString(R.string.an_open_sub),
                        () -> startActivity(new android.content.Intent(requireContext(),
                                ps.reso.instaeclipse.ui.analyzer.AnalyzerActivity.class))),
                ownAnalyzerSwitch(false),
                ownAnalyzerSwitch(true),
                withInfo(createSwitch(R.drawable.ic_notification, getString(R.string.ig_confirm_follows), "confirmFollows"), R.string.ie_info_confirm_follows),
                createSwitch(R.drawable.ic_notification, getString(R.string.ig_dialog_misc_profile_follows_label), "profileFollowsYouLabel"),
                createSwitch(R.drawable.ic_notification, getString(R.string.ig_dialog_fancy_bio_font), "fancyBioFont"),
                createSwitch(R.drawable.ic_block, getString(R.string.ig_dialog_hide_threads_button), "hideThreadsButton"),
                createSwitch(R.drawable.ic_notification, getString(R.string.ig_dialog_misc_show_follower_toast), "showFollowerToast"),
                createSwitch(R.drawable.ic_download, getString(R.string.ig_dialog_misc_follow_export), "followListExport"),
                createSwitch(R.drawable.ic_eye, getString(R.string.ig_feat_followers_history), "followersHistory"),
                createSwitch(R.drawable.ic_save, getString(R.string.ig_saved_on_profile), "savedOnProfile"),
                createSwitch(R.drawable.ic_story_ring, getString(R.string.ig_dialog_hide_profile_highlights), "hideProfileHighlights"),
                createSwitch(R.drawable.ic_block, getString(R.string.ig_dialog_hide_profile_banners), "hideProfileBanners")
        ));

        return defs;
    }


    private void loadAppMenu() {
        showMenu("app", getString(R.string.menu_app), buildAppDefs());
    }

    private List<Object> buildAppDefs() {
        List<Object> defs = new ArrayList<>();

        defs.add(getString(R.string.feat_features));
        defs.add(Arrays.asList(
                createExtrasSwitch("unlimitedAccounts"),
                createExtrasSwitch("fixNotificationRegistration"),
                safePacingSwitch(),
                createSwitch(R.drawable.ic_notification, getString(R.string.ig_notif_group_title), "groupNotifications"),
                createSwitch(R.drawable.ic_notification, getString(R.string.ig_notif_group_by_type), "groupNotificationsByType"),
                createSwitch(R.drawable.ic_notification, getString(R.string.ig_dialog_misc_show_feature_toasts), "showFeatureToasts"),
                createSwitch(R.drawable.ic_ui_external, getString(R.string.ig_dialog_open_links_externally), "openLinksExternally"),
                createSwitch(R.drawable.ic_timer, getString(R.string.ig_stop_background_heartbeat), "stopBackgroundHeartbeat"),
                createSwitch(R.drawable.ic_timer, getString(R.string.ig_stop_upload_alarm), "stopUploadAlarm"),
                createSwitch(R.drawable.ic_timer, getString(R.string.ig_stop_background_prefetch), "stopBackgroundPrefetch"),
                createClickable(R.drawable.ic_link, shareDomainLabel(), this::showShareDomainDialog)
        ));
        if (ps.reso.instaeclipse.ota.Ota.available()) {
            defs.add(getString(R.string.ie_updates));
            defs.add(Arrays.asList(autoFixesSwitch()));
        }
        // Copies not signed by Instagram get no downloads or settings until the user trusts their key.
        List<Object> clones = new ArrayList<>();
        for (String pkg : ps.reso.instaeclipse.utils.ipc.CloneTrust.installedClones(requireContext())) {
            FeatureItem clone = createNav(appLabel(pkg), () -> showCloneTrustDialog(pkg));
            clone.subtitle = ps.reso.instaeclipse.utils.patcher.OutdatedCopies.outdated(requireContext(), pkg)
                    ? getString(R.string.clone_outdated) : getString(cloneStatus(requireContext(), pkg));
            clones.add(clone);
        }
        if (!clones.isEmpty()) {
            defs.add(getString(R.string.clone_section));
            defs.add(clones);
        }
        // Auto-clear cache (mirrors the in-IG dialog's Tools section).
        defs.add(getString(R.string.ig_dialog_section_auto_clear_cache));
        defs.add(Arrays.asList(
                createSwitch(R.drawable.ic_timer, getString(R.string.ig_dialog_auto_clear_cache), "autoClearCache"),
                createClickable(R.drawable.ic_folder, getString(R.string.ig_dialog_auto_clear_cache_size, localCache.getInt("autoClearCacheSizeMb", 100)),
                        this::pickAutoClearSize)
        ));

        // Instagram-side patch diagnostics: the same row the Tools group carried before the
        // menu rebuild, next to the other Instagram-runtime actions.
        defs.add(getString(R.string.feat_group_tools));
        defs.add(Arrays.asList(
                createTool(R.drawable.ic_terminal, getString(R.string.tool_patch_diagnostics),
                        getString(R.string.tool_patch_diagnostics_sub), this::runPatchDiagnostics)
        ));

        return defs;
    }


    private boolean rawCrashFileWanted() {
        return localCache.getBoolean(ps.reso.instaeclipse.utils.crash.CrashReportProvider.PREF_RAW_ONCE, false);
    }

    /** For one report only: the raw file can hold private data, so it is never saved without asking. */
    private void toggleRawCrashFile() {
        if (rawCrashFileWanted()) {
            setRawCrashFile(false);
            return;
        }
        GlassDialogs.builder(requireContext()).setTitle(R.string.ie_crash_raw).setMessage(R.string.ie_crash_raw_warning)
                .setPositiveButton(R.string.ie_crash_raw_allow, (d, w) -> setRawCrashFile(true))
                .setNegativeButton(android.R.string.cancel, null).show();
    }

    private String rawCrashSubtitle() {
        return getString(rawCrashFileWanted() ? R.string.ie_crash_raw_on : R.string.ie_crash_raw_off);
    }

    private void setRawCrashFile(boolean on) {
        localCache.edit().putBoolean(ps.reso.instaeclipse.utils.crash.CrashReportProvider.PREF_RAW_ONCE, on).apply();
        // The row lives in Fix problems (main list or search results): update its state line in place.
        if (adapter == null) return;
        String title = getString(R.string.ie_crash_raw);
        for (FeatureItem fi : adapter.items) {
            if (title.equals(fi.title)) fi.subtitle = rawCrashSubtitle();
        }
        adapter.notifyDataSetChanged();
    }

    private String appLabel(String pkg) {
        try {
            android.content.pm.PackageManager pm = requireContext().getPackageManager();
            return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
        } catch (Exception e) { return pkg; }
    }

    private static int cloneStatus(Context ctx, String pkg) {
        if (ps.reso.instaeclipse.utils.ipc.CloneTrust.hasOwnKey(ctx, pkg)) return R.string.clone_own_key;
        if (ps.reso.instaeclipse.utils.ipc.CloneTrust.sharedAllowed(ctx, pkg)) return R.string.clone_shared_allowed;
        if (ps.reso.instaeclipse.utils.ipc.CloneTrust.isTrusted(ctx, pkg)) return R.string.clone_trusted;
        return ps.reso.instaeclipse.utils.ipc.CloneTrust.hasSharedKey(ctx, pkg)
                ? R.string.clone_shared_key : R.string.clone_untrusted;
    }

    private void refreshAppMenu() {
        if ("app".equals(currentMenu)) loadAppMenu();
    }

    private void showCloneTrustDialog(String pkg) {
        Context ctx = requireContext();
        if (ps.reso.instaeclipse.utils.ipc.CloneTrust.hasSharedKey(ctx, pkg)) {
            showSharedKeyDialog(pkg);
            return;
        }
        boolean trusted = ps.reso.instaeclipse.utils.ipc.CloneTrust.isTrusted(ctx, pkg);
        boolean ownKey = ps.reso.instaeclipse.utils.ipc.CloneTrust.hasOwnKey(ctx, pkg);
        String sha = ps.reso.instaeclipse.utils.ipc.CloneTrust.signerSha256(ctx, pkg);
        String message = getString(R.string.ie_clone_dialog, pkg, ps.reso.instaeclipse.utils.ipc.CloneTrust.pretty(sha));
        if (ownKey) message = getString(R.string.clone_own_key_dialog) + "\n\n" + message;
        if (ps.reso.instaeclipse.utils.patcher.OutdatedCopies.outdated(ctx, pkg)) message = getString(R.string.clone_outdated) + "\n\n" + message;
        MaterialAlertDialogBuilder b = GlassDialogs.builder(ctx)
                .setTitle(appLabel(pkg))
                .setMessage(message)
                .setNegativeButton(ownKey ? android.R.string.ok : android.R.string.cancel, null);
        if (ownKey) {
            // Nothing to approve: this phone's own key made it. It can still be patched again,
            // to get the InstaEclipse of this app into it.
            b.setPositiveButton(R.string.clone_patch_again, (d, w) -> startActivity(
                    new Intent(ctx, ps.reso.instaeclipse.utils.patcher.PatcherActivity.class)
                            .putExtra(ps.reso.instaeclipse.utils.patcher.PatcherActivity.EXTRA_USE_INSTALLED, true)
                            .putExtra(ps.reso.instaeclipse.utils.patcher.PatcherActivity.EXTRA_PACKAGE, pkg)));
        } else if (trusted) {
            b.setPositiveButton(R.string.ie_clone_untrust, (d, w) -> {
                ps.reso.instaeclipse.utils.ipc.CloneTrust.untrust(ctx, pkg);
                refreshAppMenu();
            });
        } else if (sha != null) {
            b.setPositiveButton(R.string.ie_clone_trust, (d, w) -> {
                boolean ok = ps.reso.instaeclipse.utils.ipc.CloneTrust.trust(ctx, pkg);
                ps.reso.instaeclipse.utils.toast.IeToast.makeText(ctx,
                        getString(ok ? R.string.ie_clone_trusted_toast : R.string.ie_clone_trust_failed), Toast.LENGTH_LONG).show();
                refreshAppMenu();
            });
        }
        b.show();
    }

    /**
     * A copy patched with LSPatch's public key. Patching it again here gives it this phone's own
     * key (trusted automatically). Allowing it anyway is opt-in and explained first.
     */
    private void showSharedKeyDialog(String pkg) {
        Context ctx = requireContext();
        boolean allowed = ps.reso.instaeclipse.utils.ipc.CloneTrust.sharedAllowed(ctx, pkg);
        MaterialAlertDialogBuilder b = GlassDialogs.builder(ctx)
                .setTitle(appLabel(pkg))
                .setMessage(allowed ? R.string.clone_shared_allowed_dialog : R.string.clone_shared_key_dialog)
                .setPositiveButton(R.string.clone_patch_again_recommended, (d, w) -> confirmRepatch(pkg))
                .setNegativeButton(android.R.string.cancel, null);
        if (allowed) {
            b.setNeutralButton(R.string.clone_stop_allowing, (d, w) -> {
                ps.reso.instaeclipse.utils.ipc.CloneTrust.untrust(ctx, pkg);
                refreshAppMenu();
            });
        } else {
            b.setNeutralButton(R.string.clone_allow_anyway, (d, w) -> confirmAllowShared(pkg));
        }
        androidx.appcompat.app.AlertDialog shown = b.show();
        // "Patch again with this phone's key (recommended)" is long: let it wrap, not cut off.
        android.widget.Button patch = shown.getButton(android.content.DialogInterface.BUTTON_POSITIVE);
        if (patch != null) {
            patch.setSingleLine(false);
            patch.setMaxLines(3);
        }
    }

    private void confirmRepatch(String pkg) {
        Context ctx = requireContext();
        GlassDialogs.builder(ctx)
                .setTitle(R.string.clone_patch_again)
                .setMessage(R.string.clone_repatch_warning)
                .setPositiveButton(R.string.clone_patch_again, (d, w) -> startActivity(
                        new Intent(ctx, ps.reso.instaeclipse.utils.patcher.PatcherActivity.class)
                                .putExtra(ps.reso.instaeclipse.utils.patcher.PatcherActivity.EXTRA_USE_INSTALLED, true)
                                .putExtra(ps.reso.instaeclipse.utils.patcher.PatcherActivity.EXTRA_PACKAGE, pkg)))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void confirmAllowShared(String pkg) {
        Context ctx = requireContext();
        GlassDialogs.builder(ctx)
                .setTitle(R.string.clone_allow_anyway)
                .setMessage(R.string.clone_allow_anyway_warning)
                .setPositiveButton(R.string.clone_allow_anyway_ok, (d, w) -> {
                    boolean ok = ps.reso.instaeclipse.utils.ipc.CloneTrust.allowShared(ctx, pkg);
                    ps.reso.instaeclipse.utils.toast.IeToast.makeText(ctx,
                            getString(ok ? R.string.ie_clone_trusted_toast : R.string.ie_clone_trust_failed), Toast.LENGTH_LONG).show();
                    refreshAppMenu();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void resetCrashFolder() {
        // Give the folder grant back (unless downloads still use it); it used to be kept forever
        // and count against the per-app limit of persisted grants.
        ps.reso.instaeclipse.utils.download.SafGrants.releaseReplaced(requireContext().getContentResolver(), localCache,
                localCache.getString(ps.reso.instaeclipse.utils.crash.CrashReportProvider.PREF_URI, ""),
                null, localCache.getString("downloaderCustomUri", ""));
        localCache.edit()
                .remove(ps.reso.instaeclipse.utils.crash.CrashReportProvider.PREF_URI)
                .remove(ps.reso.instaeclipse.utils.crash.CrashReportProvider.PREF_PATH)
                .commit();
        if ("app".equals(currentMenu)) loadAppMenu();
    }

    private void openInstagram() {
        Intent launch = requireContext().getPackageManager()
                .getLaunchIntentForPackage(ps.reso.instaeclipse.utils.core.CommonUtils.activeInstagramPackage(requireContext()));
        if (launch != null) startActivity(launch);
        else ps.reso.instaeclipse.utils.toast.IeToast.makeText(requireContext(),
                getString(R.string.not_installed_instagram), Toast.LENGTH_SHORT).show();
    }

    /** Saves a string setting locally and pushes it to Instagram. */
    private void putStringPref(String key, String value) {
        localCache.edit().putString(key, value).commit();
        makeLocalCacheWorldReadable();
        Intent b = new Intent("ps.reso.instaeclipse.ACTION_UPDATE_PREF_STRING");
        b.putExtra("key", key);
        b.putExtra("value", value);
        ps.reso.instaeclipse.utils.core.CommonUtils.broadcastToInstagram(requireContext(), b);
    }

    /** Saves a boolean setting locally and pushes it to Instagram. */
    private void putBoolPref(String key, boolean value) {
        localCache.edit().putBoolean(key, value).commit();
        makeLocalCacheWorldReadable();
        Intent b = new Intent("ps.reso.instaeclipse.ACTION_UPDATE_PREF");
        b.putExtra("key", key);
        b.putExtra("value", value);
        ps.reso.instaeclipse.utils.core.CommonUtils.broadcastToInstagram(requireContext(), b);
    }

    // ── Piko ports (batch 2): pickers ──────────────────────────────────────────















    /** One-line text setting (usernames list or package name). */
    private void editStringPref(int titleRes, int hintRes, String key, Runnable reload) {
        final android.widget.EditText input = new android.widget.EditText(requireContext());
        input.setSingleLine(true);
        input.setHint(hintRes);
        input.setText(localCache.getString(key, ""));
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        android.widget.FrameLayout box = new android.widget.FrameLayout(requireContext());
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(input);
        GlassDialogs.builder(requireContext())
                .setTitle(titleRes)
                .setView(box)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    String v = input.getText().toString().trim();
                    putStringPref(key, v);
                    reload.run();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    // ── Focus Lock (Piko port): Extreme Mode with an end time ──────────────────

    private long focusLockLeft() {
        return ps.reso.instaeclipse.utils.feature.FocusLock.until(localCache.getString("focusLockUntil", ""))
                - System.currentTimeMillis();
    }

    /** A finished lock releases Extreme Mode (the chosen switches stay as they are). */
    private void expireFocusLockLocal() {
        if (!ps.reso.instaeclipse.utils.feature.FocusLock.isExpired(
                localCache.getString("focusLockUntil", ""), System.currentTimeMillis())) return;
        putStringPref("focusLockUntil", "");
        putBoolPref("isExtremeMode", false);
    }

    /** Two switches; each one's number, and the break, show only while they matter. */
    private List<FeatureItem> reelsLimitItems() {
        boolean count = getCurrentState("reelsLimitByCount"), time = getCurrentState("reelsLimitByTime");
        List<FeatureItem> rows = new ArrayList<>();
        rows.add(limitSwitch(R.drawable.ic_movie, R.string.ig_reels_limit_by_count, "reelsLimitByCount"));
        if (count) rows.add(limitNumber(LimitDialogs.countLabel(requireContext(), localCache.getInt("reelsLimitCount", 30)),
                R.string.ig_reels_limit_count_label, "reelsLimitCount", 30, LimitDialogs.MAX_REELS));
        rows.add(limitSwitch(R.drawable.ic_ui_timer, R.string.ig_reels_limit_by_time, "reelsLimitByTime"));
        if (time) rows.add(limitNumber(LimitDialogs.minutesLabel(requireContext(), localCache.getInt("reelsLimitMinutes", 15)),
                R.string.ig_reels_limit_time_label, "reelsLimitMinutes", 15, LimitDialogs.MAX_MINUTES));
        if (count || time) rows.add(limitNumber(LimitDialogs.breakLabel(requireContext(), localCache.getInt("reelsBreakMinutes", 5)),
                R.string.ig_reels_break, "reelsBreakMinutes", 5, LimitDialogs.MAX_BREAK));
        return rows;
    }

    private FeatureItem limitSwitch(int icon, int label, String key) {
        FeatureItem item = createSwitch(icon, getString(label), key);
        item.localChecked = () -> getCurrentState(key);
        item.onLocalToggle = on -> {
            putBoolPref(key, on);
            // After the thumb has moved, else the new rows cut its slide short.
            if (getView() != null) getView().postDelayed(() -> {
                if (isAdded() && "reels".equals(currentMenu)) loadReelsMenu();
            }, 220);
        };
        return item;
    }

    private FeatureItem limitNumber(String label, int title, String key, int def, int max) {
        return createClickable(R.drawable.ic_tune, label, () ->
                LimitDialogs.number(requireContext(), title, !"reelsLimitCount".equals(key), localCache.getInt(key, def), max, 5, n -> {
                    putIntPref(key, n);
                    loadReelsMenu();
                }));
    }

    private FeatureItem focusScheduleItem() {
        String saved = localCache.getString("focusSchedule", "");
        return createClickable(R.drawable.ic_ui_timer, LimitDialogs.scheduleLabel(requireContext(), saved),
                () -> LimitDialogs.schedule(requireContext(), saved, s -> {
                    putStringPref("focusSchedule", s);
                    loadDistractionMenu();
                }));
    }

    private FeatureItem focusLockItem() {
        long left = focusLockLeft();
        boolean locked = getCurrentState("isExtremeMode") && left > 0;
        String title = getString(R.string.ig_focus_lock) + (locked ? "  ·  " + getString(R.string.ig_focus_lock_active,
                ps.reso.instaeclipse.utils.feature.FocusLock.format(left)) : "");
        return createClickable(R.drawable.ic_ui_timer, title, this::showFocusLockDialog);
    }

    private void showFocusLockDialog() {
        expireFocusLockLocal();
        if (getCurrentState("isExtremeMode")) {
            long left = focusLockLeft();
            if (left > 0) ps.reso.instaeclipse.utils.toast.IeToast.makeText(requireContext(), getString(R.string.ig_focus_lock_locked_toast,
                    ps.reso.instaeclipse.utils.feature.FocusLock.format(left)), Toast.LENGTH_SHORT).show();
            return;
        }
        boolean any = false;
        for (String k : Arrays.asList("disableStories", "disableFeed", "disableReels", "disableReelsExceptDM", "disableExplore", "disableComments"))
            if (getCurrentState(k)) { any = true; break; }
        if (!any) {
            ps.reso.instaeclipse.utils.toast.IeToast.makeText(requireContext(), getString(R.string.ig_focus_lock_none), Toast.LENGTH_SHORT).show();
            return;
        }
        long[] durations = ps.reso.instaeclipse.utils.feature.FocusLock.DURATIONS_MS;
        String[] labels = new String[durations.length];
        for (int i = 0; i < durations.length; i++) labels[i] = ps.reso.instaeclipse.utils.feature.FocusLock.format(durations[i]);
        GlassDialogs.builder(requireContext())
                .setTitle(R.string.ig_focus_lock_pick)
                .setItems(labels, (d, which) -> GlassDialogs.builder(requireContext())
                        .setTitle(R.string.ig_focus_lock)
                        .setMessage(getString(R.string.ig_focus_lock_confirm, labels[which]))
                        .setPositiveButton(R.string.ig_focus_lock_start, (d2, w2) -> {
                            putStringPref("focusLockUntil", ps.reso.instaeclipse.utils.feature.FocusLock.endFor(
                                    System.currentTimeMillis(), durations[which]));
                            putBoolPref("isDistractionFree", true);
                            putBoolPref("isExtremeMode", true);
                            loadDistractionMenu();
                        })
                        .setNegativeButton(R.string.ig_dialog_cancel, null)
                        .show())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** Saves an int setting locally and pushes it to Instagram. */
    private void putIntPref(String key, int value) {
        localCache.edit().putInt(key, value).commit();
        makeLocalCacheWorldReadable();
        Intent b = new Intent("ps.reso.instaeclipse.ACTION_UPDATE_PREF_INT");
        b.putExtra("key", key);
        b.putExtra("value", value);
        ps.reso.instaeclipse.utils.core.CommonUtils.broadcastToInstagram(requireContext(), b);
    }

    private void pickAutoClearSize() {
        // Same reachable presets as the in-IG dialog (IG's real cache is small).
        final int[] values = {50, 100, 200, 500};
        int current = localCache.getInt("autoClearCacheSizeMb", 100);
        String[] labels = new String[values.length];
        int sel = 0;
        for (int i = 0; i < values.length; i++) {
            labels[i] = values[i] + " MB";
            if (values[i] == current) sel = i;
        }
        GlassDialogs.builder(requireContext())
                .setTitle(getString(R.string.ig_dialog_section_auto_clear_cache))
                .setSingleChoiceItems(labels, sel, (dialog, which) -> {
                    putIntPref("autoClearCacheSizeMb", values[which]);
                    dialog.dismiss();
                    loadAppMenu();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** Lock (Privacy). Companion app only toggles the persisted flags - the passcode itself is set
     *  from inside Instagram (the module has no passcode field here). */
    private void loadLockMenu() {
        showMenu("lock", getString(R.string.ig_dialog_misc_lock_section), buildLockDefs());
    }

    private List<Object> buildLockDefs() {
        List<Object> defs = new ArrayList<>();

        defs.add(getString(R.string.feat_features));
        defs.add(Arrays.asList(
                createSwitch(R.drawable.ic_shield, getString(R.string.ig_dialog_misc_lock_dms), "lockDirectMessages"),
                createSwitch(R.drawable.ic_shield, getString(R.string.ig_dialog_misc_lock_dms_always), "lockDirectAlways"),
                createSwitch(R.drawable.ic_shield, getString(R.string.ig_dialog_misc_lock_whole_app), "lockWholeApp"),
                createSwitch(R.drawable.ic_shield, getString(R.string.ig_locked_coll_setting), "lockSavedCollections"),
                createSwitch(R.drawable.ic_shield, getString(R.string.ig_dialog_misc_lock_fingerprint), "lockUseFingerprint")
        ));

        // The passcode is set from inside Instagram (stored hashed in IG's own prefs), so the app
        // only points there; tapping opens Instagram.
        defs.add(Arrays.asList(
                createTool(R.drawable.ic_shield, getString(R.string.ig_dialog_misc_lock_dms_set),
                        getString(R.string.lock_code_set_in_ig), this::openInstagram)
        ));

        return defs;
    }


    /** Hide Specific Chats (Privacy). The companion app toggles the feature; hiding/unhiding a
     *  specific chat is done from inside Instagram. */
    private void loadHideChatsMenu() {
        showMenu("hidechats", getString(R.string.ig_hide_chats_title), buildHideChatsDefs());
    }

    private List<Object> buildHideChatsDefs() {
        List<Object> defs = new ArrayList<>();

        defs.add(getString(R.string.feat_features));
        defs.add(Arrays.asList(
                createSwitch(R.drawable.ic_eye_off, getString(R.string.ig_dialog_misc_hide_chats), "hideSpecificChats"),
                createSwitch(R.drawable.ic_eye_off, getString(R.string.ie_show_hide_button), "showHideChatButton")
        ));

        // Note: hiding/unhiding a specific chat is done from inside Instagram.

        return defs;
    }


    private void loadLocationMenu() {
        showMenu("location", getString(R.string.ig_dialog_section_location), buildLocationDefs());
    }

    private List<Object> buildLocationDefs() {
        List<Object> defs = new ArrayList<>();

        defs.add(getString(R.string.feat_features));
        defs.add(Arrays.asList(createSwitch(R.drawable.ic_pin, getString(R.string.ig_dialog_location_spoof_enable), "spoofLocation")));

        double lat = 0.0, lng = 0.0;
        try { lat = Double.parseDouble(localCache.getString("spoofLat", "0")); } catch (Throwable ignored) {}
        try { lng = Double.parseDouble(localCache.getString("spoofLng", "0")); } catch (Throwable ignored) {}
        String label = localCache.getString("spoofLabel", "");
        String place = !ps.reso.instaeclipse.mods.location.LocationPresets.valid(lat, lng)
                ? getString(R.string.ig_dialog_location_unset)
                : !label.isEmpty() ? label : ps.reso.instaeclipse.mods.location.LocationPresets.coords(lat, lng);

        final double curLat = lat, curLng = lng;
        defs.add(getString(R.string.ig_dialog_location_current_title));
        defs.add(Arrays.asList(createNav(R.drawable.ic_search, place, () -> {
            Intent i = new Intent(requireContext(), LocationPickerActivity.class);
            i.putExtra(LocationPickerActivity.EXTRA_LAT, curLat);
            i.putExtra(LocationPickerActivity.EXTRA_LNG, curLng);
            locationPickerLauncher.launch(i);
        })));

        List<ps.reso.instaeclipse.mods.location.LocationPresets.Preset> recent =
                ps.reso.instaeclipse.mods.location.LocationPresets.parse(localCache.getString("spoofRecent", ""));
        if (!recent.isEmpty()) {
            List<FeatureItem> rows = new ArrayList<>();
            for (ps.reso.instaeclipse.mods.location.LocationPresets.Preset p : recent) {
                rows.add(createNav(R.drawable.ic_timer, p.title(), () -> {
                    ps.reso.instaeclipse.mods.location.LocationPresets.applyFromCompanion(requireContext(), p);
                    ps.reso.instaeclipse.utils.toast.IeToast.makeText(requireContext(), R.string.ig_dialog_location_applied, Toast.LENGTH_SHORT).show();
                    loadLocationMenu();
                }));
            }
            defs.add(getString(R.string.ig_dialog_location_recent));
            defs.add(rows);
        }

        return defs;
    }


    private void loadGlassMenu() {
        showMenu("glass", getString(R.string.ig_glass_liquid), buildGlassDefs());
    }

    private GlassConfig.Snapshot currentGlassConfig() {
        return GlassConfig.parse(localCache.getString("glassConfigJson", ""), getCurrentState("liquidGlass"));
    }

    private String glassSummaryText() {
        GlassConfig.Snapshot snap = currentGlassConfig();
        String style = getString(ps.reso.instaeclipse.ui.kit.GlassStylePicker.styleNameRes(snap.global.style));
        int modeRes;
        switch (snap.navMode) {
            case EXPANDED: modeRes = R.string.ig_glass_nav_expanded; break;
            case COMPACT:  modeRes = R.string.ig_glass_nav_compact; break;
            case CLASSIC:  modeRes = R.string.ig_glass_nav_classic; break;
            case ADAPTIVE:
            default:       modeRes = R.string.ig_glass_nav_adaptive; break;
        }
        String pos = getString(snap.navPosition == GlassConfig.NavPosition.TOP
                ? R.string.ig_glass_nav_top : R.string.ig_glass_nav_bottom);
        return style + " \u00b7 " + getString(modeRes) + " \u00b7 " + pos;
    }

    private FeatureItem glassSurfaceSwitch(int labelRes, String prefKey) {
        FeatureItem item = createSwitch(R.drawable.ic_tune, getString(labelRes), prefKey);
        if (Build.VERSION.SDK_INT < 31) item.subtitle = getString(R.string.ig_glass_requires_android_12);
        return item;
    }

    private List<Object> buildGlassDefs() {
        List<Object> defs = new ArrayList<>();

        FeatureItem studio = createNav(getString(R.string.ig_glass_customize), () ->
                glassStudioLauncher.launch(new Intent(requireContext(), LiquidGlassStudioActivity.class)));
        studio.subtitle = glassSummaryText();
        defs.add(java.util.Collections.singletonList(studio));

        defs.add(getString(R.string.ig_glass_section_nav));
        FeatureItem tabBar = createSwitchWithCascadeOff(R.drawable.ic_tune, getString(R.string.ig_glass_tab_bar), "glassTabBar", "floatingTabBar");
        FeatureItem floating = createSwitchWithDependency(R.drawable.ic_tune, getString(R.string.ig_glass_floating), "floatingTabBar", "glassTabBar");
        floating.cascadeOffKey = "glassReelsBehind";
        FeatureItem reelsBehind = createSwitchWithDependency(R.drawable.ic_tune, getString(R.string.ig_glass_reels_behind), "glassReelsBehind", "floatingTabBar");
        defs.add(Arrays.asList(tabBar, floating, reelsBehind));

        defs.add(getString(R.string.ig_glass_section_top_bars));
        defs.add(Arrays.asList(
                glassSurfaceSwitch(R.string.ig_glass_top_bar, "glassTopBar"),
                glassSurfaceSwitch(R.string.ig_glass_explore_bar, "glassExploreBar"),
                glassSurfaceSwitch(R.string.ig_glass_profile_bar, "glassProfileBar")));

        defs.add(getString(R.string.ig_glass_section_stories));
        defs.add(Arrays.asList(
                glassSurfaceSwitch(R.string.ig_glass_chats, "glassChats"),
                glassSurfaceSwitch(R.string.ig_glass_story_bar, "glassStoryBar")));

        defs.add(getString(R.string.ig_glass_section_sheets));
        defs.add(Arrays.asList(
                glassSurfaceSwitch(R.string.ig_glass_sheets, "glassSheets"),
                glassSurfaceSwitch(R.string.ig_glass_menus, "glassMenus")));

        defs.add(getString(R.string.ig_glass_section_reels));
        defs.add(Arrays.asList(
                createSwitch(R.drawable.ic_tune, getString(R.string.ig_glass_reels_buttons), "glassReelsButtons")));

        return defs;
    }

    private void loadThemeMenu() {
        showMenu("theme", getString(R.string.theme_title), buildThemeDefs());
    }

    private List<Object> buildThemeDefs() {
        List<Object> defs = new ArrayList<>();

        defs.add(getString(R.string.ig_app_icon_title));
        defs.add(Arrays.asList(
                createSwitch(R.drawable.ic_palette, getString(R.string.ig_free_app_icons), "freeAppIcons")));

        defs.add(getString(R.string.ig_glass_tab_bar_section));
        defs.add(Arrays.asList(
                createSwitch(R.drawable.ic_tune, getString(R.string.ig_edge_to_edge), "edgeToEdge")));

        defs.add(getString(R.string.theme_section_colors));
        defs.add(Arrays.asList(
                createSwitch(R.drawable.ic_palette, getString(R.string.theme_enable), "customThemeEnabled"),
                createClickable(R.drawable.ic_palette, getString(R.string.theme_customize), () ->
                        themeCustomizerLauncher.launch(new Intent(requireContext(), ThemeCustomizerActivity.class))),
                // Follows the phone's mode, like the customizer and the in-IG dialog.
                isNightMode()
                        ? createClickable(R.drawable.ic_palette, getString(R.string.theme_dark_mode) + ": " + darkModeLabel(localCache.getInt("themePresetId", 1)),
                                this::pickDarkModeTheme)
                        : createClickable(R.drawable.ic_palette, getString(R.string.theme_light_mode) + ": " + lightModeLabel(localCache.getInt("themeLightPresetId", -1)),
                                this::pickLightModeTheme)
        ));

        // Theme extras: Material You accent + OLED surfaces layer on the custom theme; accent-only
        // recolor works on its own. The accent color itself is picked inside Instagram.
        defs.add(getString(R.string.theme_section_extras));
        defs.add(Arrays.asList(
                createSwitch(R.drawable.ic_palette, getString(R.string.theme_dynamic_accent), "themeDynamicAccent"),
                createSwitch(R.drawable.ic_palette, getString(R.string.theme_oled_surfaces), "themeOledSurfaces"),
                createSwitch(R.drawable.ic_palette, getString(R.string.theme_accent_only), "themeAccentOnly")
        ));

        // Fonts & Emoji now live under Custom Theme (mirrors the in-IG dialog). File pickers run
        // inside Instagram; here the companion app only toggles the flags.
        defs.add(getString(R.string.theme_section_fonts));
        defs.add(Arrays.asList(
                createSwitch(R.drawable.ic_ui_text_aa, getString(R.string.ig_dialog_misc_custom_font), "customFontEnabled"),
                createSwitch(R.drawable.ic_ui_sticker_face, getString(R.string.ig_dialog_misc_custom_emoji), "customEmojiEnabled")
        ));
        // Note: font & emoji files are picked from inside Instagram.

        defs.add(getString(R.string.anim_title));
        FeatureItem seekBarTint = createExtrasSwitch("reelSeekBarTint");
        if (Build.VERSION.SDK_INT < 33) seekBarTint.subtitle = getString(R.string.sb_needs_13);
        defs.add(Arrays.asList(animationsRow(), seekBarTint));

        return defs;
    }

    /** Opens Custom animations (the Characters), with the synced character's name. */
    private FeatureItem animationsRow() {
        FeatureItem row = createNav(getString(R.string.anim_title), () ->
                seekBarLauncher.launch(new Intent(requireContext(),
                        ps.reso.instaeclipse.ui.seekbar.SeekBarStudioActivity.class)));
        int sbStyle = Math.max(0, Math.min(ps.reso.instaeclipse.ui.seekbar.SeekBarArt.COUNT, localCache.getInt("reelSeekBarStyle", 0)));
        row.subtitle = getString(ps.reso.instaeclipse.ui.seekbar.SeekBarArt.NAMES[sbStyle]);
        return row;
    }


    /** Found by search; on the main list this is the Appearance row. */
    private List<Object> buildAppStyleDefs() {
        List<Object> defs = new ArrayList<>();
        defs.add(java.util.Collections.singletonList(createNav(getString(R.string.look_title), this::openAppearanceSettings)));
        return defs;
    }

    /** Theme, colours and text size of this app. */
    private void openAppearanceSettings() {
        startActivity(new Intent(requireContext(), AppearanceActivity.class));
    }

    private String lightModeLabel(int value) {
        if (value == 0) return getString(R.string.theme_light_same);
        if (value == -1) return getString(R.string.theme_light_stock);
        return ps.reso.instaeclipse.mods.ui.theme.ThemePresets.getDisplayName(requireContext(), value);
    }

    private boolean isNightMode() {
        return (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }

    private String darkModeLabel(int value) {
        if (value == 0) return getString(R.string.theme_section_custom);
        return ps.reso.instaeclipse.mods.ui.theme.ThemePresets.getDisplayName(requireContext(), value);
    }

    /** Dark-mode theme: one of the dark presets, or the custom palette when that is in use. */
    private void pickDarkModeTheme() {
        int current = localCache.getInt("themePresetId", 1);
        int[] presets = ps.reso.instaeclipse.ui.theme.CuratedPresets.filter(
                ps.reso.instaeclipse.mods.ui.theme.ThemePresets.darkModeChoices(), current);
        final int[] values;
        if (current == 0) {
            values = new int[presets.length + 1];
            System.arraycopy(presets, 0, values, 1, presets.length);
        } else {
            values = presets;
        }
        String customJson = localCache.getString("themePaletteJson", "");
        showThemeCards(R.string.theme_dark_mode, values, current, this::darkModeLabel,
                id -> ps.reso.instaeclipse.mods.ui.theme.ThemeSettingsHelper.resolveEffectivePalette(id, customJson),
                id -> {
                    putIntPref("themePresetId", id);
                    loadThemeMenu();
                });
    }

    /** Theme choice as preview cards (shared with the menu in Instagram); a tap picks and closes. */
    private void showThemeCards(int title, int[] values, int current, java.util.function.IntFunction<String> label,
                                java.util.function.IntFunction<ps.reso.instaeclipse.mods.ui.theme.IgThemePalette> palette,
                                java.util.function.IntConsumer onPick) {
        com.google.android.material.dialog.MaterialAlertDialogBuilder builder = GlassDialogs.builder(requireContext());
        Context dc = builder.getContext();
        int textColor = com.google.android.material.color.MaterialColors.getColor(dc,
                com.google.android.material.R.attr.colorOnSurface, 0xFF888888);
        androidx.appcompat.app.AlertDialog[] shown = new androidx.appcompat.app.AlertDialog[1];
        // Many themes: the cards scroll inside the dialog.
        android.widget.ScrollView scroll = new android.widget.ScrollView(dc);
        scroll.addView(ps.reso.instaeclipse.ui.kit.ThemePresetPicker.build(dc, values, current, label, palette,
                textColor, id -> {
                    if (shown[0] != null) shown[0].dismiss();
                    onPick.accept(id);
                }));
        shown[0] = builder
                .setTitle(getString(title))
                .setView(scroll)
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** Light-mode behaviour of the custom theme (#251). */
    private void pickLightModeTheme() {
        int current = localCache.getInt("themeLightPresetId", -1);
        final int[] values = ps.reso.instaeclipse.ui.theme.CuratedPresets.filter(
                ps.reso.instaeclipse.mods.ui.theme.ThemePresets.lightModeChoices(), current);
        int darkId = localCache.getInt("themePresetId", 1);
        String customJson = localCache.getString("themePaletteJson", "");
        showThemeCards(R.string.theme_light_mode, values, current, this::lightModeLabel,
                id -> ps.reso.instaeclipse.ui.kit.ThemePresetPicker.lightModePalette(id, darkId, customJson),
                value -> {
                    SharedPreferences.Editor ed = localCache.edit();
                    ed.putInt("themeLightPresetId", value);
                    ed.commit();
                    makeLocalCacheWorldReadable();

                    Intent b = new Intent("ps.reso.instaeclipse.ACTION_UPDATE_PREF_INT");
                    b.putExtra("key", "themeLightPresetId");
                    b.putExtra("value", value);
                    ps.reso.instaeclipse.utils.core.CommonUtils.broadcastToInstagram(requireContext(), b);

                    loadThemeMenu();
                });
    }

    private String qualityLabel(int h) {
        if (h == 360) return getString(R.string.ig_dialog_quality_360);
        if (h == 480) return getString(R.string.ig_dialog_quality_480);
        if (h == 720) return getString(R.string.ig_dialog_quality_720);
        if (h == 1080) return getString(R.string.ig_dialog_quality_1080);
        if (h == Integer.MAX_VALUE) return getString(R.string.ig_dialog_quality_max);
        return getString(R.string.ig_dialog_quality_auto);
    }

    private void loadReelsMenu() {
        showMenu("reels", getString(R.string.menu_reels), buildReelsDefs());
    }

    private void loadStoriesMenu() {
        showMenu("stories", getString(R.string.menu_stories), buildStoriesDefs());
    }

    private List<Object> buildReelsDefs() {
        List<Object> defs = new ArrayList<>();
        defs.add(Arrays.asList(
                createExtrasSwitch("reelsAutoScroll"),
                createExtrasSwitch("reelsLockScroll"),
                createSwitch(R.drawable.ic_movie, getString(R.string.ig_dialog_downloader_reel_scrubber), "forceReelScrubber"),
                createSwitch(R.drawable.ic_ui_timer, getString(R.string.ig_dialog_reels_hold_left_slow), "holdLeftSlowMotion"),
                createSwitch(R.drawable.ic_movie, getString(R.string.ig_dialog_downloader_offer_speed), "offerPlaybackSpeed"),
                createSwitch(R.drawable.ic_movie, getString(R.string.ig_background_play_title), "keepVideoPlayingBackground"),
                pipItem(),
                createExtrasSwitch("reelsBlurBars"),
                createExtrasSwitch("roundReelCorners")
        ));

        // The Characters live in Custom theme > Custom animations; Reels keeps a way there.
        defs.add(getString(R.string.anim_title));
        defs.add(Arrays.asList(animationsRow()));

        defs.add(getString(R.string.ig_reels_limit));
        defs.add(reelsLimitItems());

        defs.add(getString(R.string.ig_dialog_reels_clean_up));
        defs.add(Arrays.asList(
                createExtrasSwitch("reelsHideFollow"),
                createExtrasSwitch("reelsHideMetaAi"),
                createExtrasSwitch("reelsHidePills"),
                createExtrasSwitch("reelsHideCommentBar")
        ));
        defs.add(getString(R.string.ig_reels_filter_section));
        defs.add(Arrays.asList(
                createSwitch(R.drawable.ic_movie, getString(R.string.ig_reels_filter_caption), "hideReelsByCaption"),
                createClickable(R.drawable.ic_search, getString(R.string.ig_reels_filter_caption_title),
                        () -> editLinesPref(R.string.ig_reels_filter_caption_title, R.string.ig_reels_filter_caption_hint, "reelsBlockedWords")),
                createSwitch(R.drawable.ic_movie, getString(R.string.ig_reels_filter_language), "hideReelsByLanguage"),
                createClickable(R.drawable.ic_search, getString(R.string.ig_reels_filter_language_title),
                        () -> editLinesPref(R.string.ig_reels_filter_language_title, R.string.ig_reels_filter_language_hint, "reelsBlockedLanguages")),
                createSwitch(R.drawable.ic_movie, getString(R.string.ig_reels_filter_low_views), "hideLowViewReels"),
                createClickable(R.drawable.ic_movie, getString(R.string.ig_reels_filter_threshold_title), this::editReelThresholds)
        ));
        return defs;
    }


    /** Reels floating window: Instagram only opens it on Android 15+. */
    private FeatureItem pipItem() {
        FeatureItem item = createSwitch(R.drawable.ic_movie, getString(R.string.ig_video_pip_title), "videoPictureInPicture");
        if (Build.VERSION.SDK_INT < 35) item.subtitle = getString(R.string.requires_android_15);
        return item;
    }

    private android.widget.LinearLayout dialogBox() {
        android.widget.LinearLayout box = new android.widget.LinearLayout(requireContext());
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        return box;
    }

    private android.widget.EditText linesInput(int hintRes, String key) {
        android.widget.EditText input = new android.widget.EditText(requireContext());
        input.setSingleLine(false);
        input.setMinLines(3);
        input.setGravity(android.view.Gravity.TOP | android.view.Gravity.START);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setHint(hintRes);
        input.setText(localCache.getString(key, ""));
        return input;
    }

    /** Multi-line text setting (one entry per line). */
    private void editLinesPref(int titleRes, int hintRes, String key) {
        android.widget.EditText input = linesInput(hintRes, key);
        android.widget.LinearLayout box = dialogBox();
        box.addView(input);
        GlassDialogs.builder(requireContext()).setTitle(titleRes).setView(box)
                .setPositiveButton(R.string.ig_profile_spoofer_save, (d, w) -> putStringPref(key, input.getText().toString().trim()))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** Minimum view and like counts for the low-view reel filter (0 = ignore that count). */
    private void editReelThresholds() {
        String[] keys = {"reelMinViews", "reelMinLikes"};
        int[] hints = {R.string.ig_reels_filter_min_views, R.string.ig_reels_filter_min_likes};
        android.widget.EditText[] inputs = new android.widget.EditText[2];
        android.widget.LinearLayout box = dialogBox();
        for (int i = 0; i < 2; i++) {
            TextView label = new TextView(requireContext());
            label.setText(hints[i]);
            box.addView(label);
            inputs[i] = new android.widget.EditText(requireContext());
            inputs[i].setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
            inputs[i].setText(String.valueOf(localCache.getInt(keys[i], 0)));
            box.addView(inputs[i]);
        }
        GlassDialogs.builder(requireContext()).setTitle(R.string.ig_reels_filter_threshold_title).setView(box)
                .setPositiveButton(R.string.ig_profile_spoofer_save, (d, w) -> {
                    for (int i = 0; i < 2; i++) {
                        putIntPref(keys[i], Math.max(0, ps.reso.instaeclipse.utils.dialog.DialogUtils
                                .parseSpoofCount(inputs[i].getText().toString())));
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }
    private List<Object> buildStoriesDefs() {
        List<Object> defs = new ArrayList<>();
        defs.add(Arrays.asList(
                createSwitch(R.drawable.ic_story_ring, getString(R.string.ig_dialog_misc_disable_story_autoswipe), "disableStoryFlipping"),
                createSwitch(R.drawable.ic_at, getString(R.string.ig_dialog_misc_view_story_mentions), "enableStoryMentions"),
                createSwitch(R.drawable.ic_link, getString(R.string.ig_dialog_misc_story_links), "storyLinks"),
                createSwitch(R.drawable.ic_info, getString(R.string.ig_dialog_misc_story_info), "storyInfo"),
                createSwitch(R.drawable.ic_ui_person, getString(R.string.ig_dialog_misc_viewer_search), "storyViewerSearch"),
                createSwitch(R.drawable.ic_ui_person, getString(R.string.ig_dialog_clean_feed_hide_suggested_stories), "hideStorySuggestions"),
                createExtrasSwitch("hideStoriesTray")
        ));
        defs.add(Arrays.asList(
                createClickable(R.drawable.ic_story_ring, getString(R.string.ig_story_tray_size) + "  ·  " + localCache.getInt("storyTrayScale", 100) + "%",
                        this::chooseStoryTraySize),
                createClickable(R.drawable.ic_palette, storyRingColorText(), this::chooseStoryRingColor)
        ));

        return defs;
    }


    private void loadQualityMenu() {
        showMenu("quality", getString(R.string.menu_quality), buildQualityDefs());
    }

    private List<Object> buildQualityDefs() {
        List<Object> defs = new ArrayList<>();
        int current = localCache.getInt("forceReelQuality", 0);
        defs.add(Arrays.asList(
                createClickable(R.drawable.ic_movie, getString(R.string.ig_dialog_quality_force_reels) + ": " + qualityLabel(current), () -> pickQuality(current)),
                createExtrasSwitch("highResolutionImages"),
                createSwitch(R.drawable.ic_upload, getString(R.string.ig_dialog_max_upload_quality), "maxUploadQuality"),
                createClickable(R.drawable.ic_movie, spoofDeviceLabel(), this::showSpoofDeviceDialog)
        ));
        return defs;
    }


    private String[] spoofDeviceNames() {
        String[] ids = ps.reso.instaeclipse.mods.misc.DeviceSpoofHook.DEVICES;
        String[] names = new String[ids.length];
        for (int i = 0; i < ids.length; i++) {
            String n = ps.reso.instaeclipse.mods.misc.DeviceSpoofHook.deviceName(ids[i]);
            names[i] = n != null ? n : getString(R.string.ig_dialog_extras_share_domain_off);
        }
        return names;
    }

    private String spoofDeviceLabel() {
        int i = Arrays.asList(ps.reso.instaeclipse.mods.misc.DeviceSpoofHook.DEVICES).indexOf(localCache.getString("spoofDevice", ""));
        return getString(R.string.ig_spoof_device) + "  \u00b7  " + spoofDeviceNames()[Math.max(i, 0)];
    }

    private void showSpoofDeviceDialog() {
        String[] ids = ps.reso.instaeclipse.mods.misc.DeviceSpoofHook.DEVICES;
        int current = Math.max(Arrays.asList(ids).indexOf(localCache.getString("spoofDevice", "")), 0);
        GlassDialogs.builder(requireContext())
                .setTitle(R.string.ig_spoof_device)
                .setSingleChoiceItems(spoofDeviceNames(), current, (d, which) -> {
                    localCache.edit().putString("spoofDevice", ids[which]).commit();
                    makeLocalCacheWorldReadable();
                    Intent b = new Intent("ps.reso.instaeclipse.ACTION_UPDATE_PREF_STRING");
                    b.putExtra("key", "spoofDevice");
                    b.putExtra("value", ids[which]);
                    ps.reso.instaeclipse.utils.core.CommonUtils.broadcastToInstagram(requireContext(), b);
                    d.dismiss();
                    loadQualityMenu();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** The open spoofer editor, so a picked photo lands in it. */
    private ps.reso.instaeclipse.utils.dialog.ProfileSpoofEditor profileSpoofEditor;
    private final ActivityResultLauncher<String> profilePhotoLauncher =
            registerForActivityResult(new ActivityResultContracts.GetContent(), this::onProfilePhotoPicked);
    private FeatureItem withInfo(FeatureItem item, int infoRes) {
        item.info = getString(infoRes);
        return item;
    }
    private String feedSkipText() {
        int s = localCache.getInt("feedVideoSkipSeconds", 10);
        return getString(R.string.ig_feed_video_skip_seconds) + "  ·  " + s + "s";
    }

    private void chooseFeedSkip() {
        int[] secs = ps.reso.instaeclipse.utils.dialog.DialogUtils.FEED_SKIP_SECONDS;
        String[] labels = new String[secs.length];
        int current = localCache.getInt("feedVideoSkipSeconds", 10), selected = 0;
        for (int i = 0; i < secs.length; i++) {
            labels[i] = secs[i] + "s";
            if (secs[i] == current) selected = i;
        }
        GlassDialogs.builder(requireContext()).setTitle(R.string.ig_feed_video_skip_seconds)
                .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                    putIntPref("feedVideoSkipSeconds", secs[which]);
                    dialog.dismiss(); loadFeedMenu();
                }).setNegativeButton(android.R.string.cancel, null).show();
    }
    /** Instagram's own like animations, locked while the double-tap like follows Characters. */
    private FeatureItem likeAnimItem() {
        FeatureItem item = createClickable(R.drawable.ic_heart, likeAnimText(), this::chooseLikeAnimation);
        item.disabledWhenTrue = "likeFollowsCharacters";
        return item;
    }

    private String likeAnimText() {
        String v = localCache.getString("likeAnimation", ps.reso.instaeclipse.mods.feed.LikeAnimationHook.RANDOM);
        String value = !getCurrentState("customLikeAnimation") ? getString(R.string.feed_like_anim_default)
                : (v == null || v.isEmpty() || ps.reso.instaeclipse.mods.feed.LikeAnimationHook.RANDOM.equals(v))
                ? getString(R.string.feed_like_anim_random)
                : ps.reso.instaeclipse.utils.dialog.LikeAnimationPicker.name(requireContext(), v);
        return getString(R.string.feed_like_anim) + "  ·  " + value;
    }

    /** Like animation: Instagram's own, Random, or one of its animations (previews are in Instagram's menu). */
    private void chooseLikeAnimation() {
        String[] styles = ps.reso.instaeclipse.mods.feed.LikeAnimationHook.available();
        String[] labels = new String[styles.length + 2];
        labels[0] = getString(R.string.feed_like_anim_default);
        labels[1] = getString(R.string.feed_like_anim_random);
        String current = localCache.getString("likeAnimation", ps.reso.instaeclipse.mods.feed.LikeAnimationHook.RANDOM);
        int selected = getCurrentState("customLikeAnimation") ? 1 : 0;
        for (int i = 0; i < styles.length; i++) {
            labels[i + 2] = ps.reso.instaeclipse.utils.dialog.LikeAnimationPicker.name(requireContext(), styles[i]);
            if (selected == 1 && styles[i].equals(current)) selected = i + 2;
        }
        GlassDialogs.builder(requireContext()).setTitle(R.string.feed_like_anim)
                .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                    putBoolPref("customLikeAnimation", which != 0);
                    if (which != 0) putStringPref("likeAnimation",
                            which == 1 ? ps.reso.instaeclipse.mods.feed.LikeAnimationHook.RANDOM : styles[which - 2]);
                    dialog.dismiss(); loadFeedMenu();
                }).setNegativeButton(android.R.string.cancel, null).show();
    }

    private String feedCornerText() {
        int dp = localCache.getInt("feedCornerRadius", 0);
        return getString(R.string.ig_feed_corner_radius) + "  ·  "
                + (dp <= 0 ? getString(R.string.ig_dialog_extras_share_domain_off) : dp + " dp");
    }
    private void chooseFeedCorner() {
        int[] radii = ps.reso.instaeclipse.utils.dialog.DialogUtils.FEED_CORNER_RADII;
        String[] labels = new String[radii.length];
        int current = localCache.getInt("feedCornerRadius", 0), selected = 0;
        for (int i = 0; i < radii.length; i++) {
            labels[i] = radii[i] <= 0 ? getString(R.string.ig_dialog_extras_share_domain_off) : radii[i] + " dp";
            if (radii[i] == current) selected = i;
        }
        GlassDialogs.builder(requireContext()).setTitle(R.string.ig_feed_corner_radius)
                .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                    putIntPref("feedCornerRadius", radii[which]);
                    dialog.dismiss(); loadFeedMenu();
                }).setNegativeButton(android.R.string.cancel, null).show();
    }
    private String downloadModeLabel() {
        if (getCurrentState("downloaderUseOriginal")) return getString(R.string.ie_downloader_original);
        int ceiling = localCache.getInt("downloaderQualityMaxShortSide", 0);
        return ceiling <= 0 ? getString(R.string.ie_download_best) : getString(R.string.ie_download_ceiling, ceiling);
    }
    private FeatureItem profileSpoofItem() {
        FeatureItem item = createClickable(R.drawable.ic_tune, getString(R.string.ig_profile_spoofer_edit), this::showProfileSpoofDialog);
        item.requiresAnyOf = Arrays.asList("profileSpoofer");
        return item;
    }
    private void showProfileSpoofDialog() {
        Context c = requireContext();
        ps.reso.instaeclipse.utils.dialog.ProfileSpoofEditor.Values v = new ps.reso.instaeclipse.utils.dialog.ProfileSpoofEditor.Values();
        v.username = localCache.getString("spoofUsername", "");
        v.name = localCache.getString("spoofName", "");
        v.bio = localCache.getString("spoofBio", "");
        v.avatar = localCache.getString("spoofAvatar", "");
        v.targetId = localCache.getString("spoofTargetId", "");
        v.posts = localCache.getInt("spoofPosts", -1);
        v.followers = localCache.getInt("spoofFollowers", -1);
        v.following = localCache.getInt("spoofFollowing", -1);
        v.verified = localCache.getBoolean("spoofVerified", false);
        int text = com.google.android.material.color.MaterialColors.getColor(c, com.google.android.material.R.attr.colorOnSurface, Color.WHITE);
        int sub = com.google.android.material.color.MaterialColors.getColor(c, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY);
        int field = com.google.android.material.color.MaterialColors.getColor(c, com.google.android.material.R.attr.colorSurfaceContainerHighest, Color.DKGRAY);
        int accent = com.google.android.material.color.MaterialColors.getColor(c, androidx.appcompat.R.attr.colorPrimary, 0xFF0095F6);
        int border = com.google.android.material.color.MaterialColors.getColor(c, com.google.android.material.R.attr.colorOutlineVariant, 0x33808080);
        ps.reso.instaeclipse.utils.dialog.ProfileSpoofEditor editor = new ps.reso.instaeclipse.utils.dialog.ProfileSpoofEditor(c, v,
                new ps.reso.instaeclipse.utils.dialog.ProfileSpoofEditor.Palette(text, sub, field, accent, border),
                () -> profilePhotoLauncher.launch("image/*"), null, null);
        profileSpoofEditor = editor;
        android.widget.ScrollView scroll = new android.widget.ScrollView(c);
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        editor.view().setPadding(pad, pad / 2, pad, 0);
        scroll.addView(editor.view());
        GlassDialogs.builder(c)
                .setTitle(R.string.ig_profile_spoofer_editor_title)
                .setView(scroll)
                .setPositiveButton(R.string.ig_profile_spoofer_save, (d, w) -> saveProfileSpoof(v, editor.values()))
                .setNegativeButton(android.R.string.cancel, null)
                .setOnDismissListener(d -> { if (profileSpoofEditor == editor) profileSpoofEditor = null; })
                .show();
    }
    private void saveProfileSpoof(ps.reso.instaeclipse.utils.dialog.ProfileSpoofEditor.Values old,
                                  ps.reso.instaeclipse.utils.dialog.ProfileSpoofEditor.Values now) {
        if (!now.username.equals(old.username)) putStringPref("spoofUsername", now.username);
        if (!now.name.equals(old.name)) putStringPref("spoofName", now.name);
        if (!now.bio.equals(old.bio)) putStringPref("spoofBio", now.bio);
        if (!now.avatar.equals(old.avatar)) putStringPref("spoofAvatar", now.avatar);
        if (!now.targetId.equals(old.targetId)) {
            putStringPref("spoofTargetId", now.targetId);
            if (now.targetId.isEmpty())
                ps.reso.instaeclipse.utils.toast.IeToast.makeText(requireContext(),
                        getString(R.string.ig_profile_spoofer_restart_toast), Toast.LENGTH_LONG).show();
        }
        if (now.posts != old.posts) putIntPref("spoofPosts", now.posts);
        if (now.followers != old.followers) putIntPref("spoofFollowers", now.followers);
        if (now.following != old.following) putIntPref("spoofFollowing", now.following);
        if (now.verified != old.verified) putBoolPref("spoofVerified", now.verified);
    }
    private void onProfilePhotoPicked(Uri uri) {
        if (uri == null || !isAdded()) return;
        Context app = requireContext().getApplicationContext();
        if (!ps.reso.instaeclipse.utils.core.FilePick.acceptsImage(app, uri)) {
            ps.reso.instaeclipse.utils.core.FilePick.wrongFile(app, ".jpg / .png / .webp");
            return;
        }
        new Thread(() -> {
            String b64 = ps.reso.instaeclipse.utils.profile.SpoofAvatar.encode(app.getContentResolver(), uri);
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                if (b64 == null) {
                    ps.reso.instaeclipse.utils.toast.IeToast.makeText(app,
                            app.getString(R.string.ig_profile_spoofer_photo_failed), Toast.LENGTH_SHORT).show();
                } else if (profileSpoofEditor != null) {
                    profileSpoofEditor.setAvatar(b64);
                }
            });
        }, "IE-ProfilePhoto").start();
    }
    private void chooseStoryTraySize() {
        int[] sizes = ps.reso.instaeclipse.utils.dialog.DialogUtils.STORY_TRAY_SIZES;
        String[] labels = new String[sizes.length];
        int current = localCache.getInt("storyTrayScale", 100), selected = 0;
        for (int i = 0; i < sizes.length; i++) {
            labels[i] = sizes[i] + "%";
            if (sizes[i] == current) selected = i;
        }
        GlassDialogs.builder(requireContext()).setTitle(R.string.ig_story_tray_size)
                .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                    putIntPref("storyTrayScale", sizes[which]);
                    dialog.dismiss(); loadStoriesMenu();
                }).setNegativeButton(android.R.string.cancel, null).show();
    }
    private String storyRingColorText() {
        String v = localCache.getString("storyRingColor", "");
        return getString(R.string.ig_story_ring_color) + "  ·  "
                + (v.isEmpty() ? getString(R.string.ig_story_ring_default) : v.replace(",", " → "));
    }
    private void chooseStoryRingColor() {
        Context ctx = requireContext();
        String[] picked = {localCache.getString("storyRingColor", "")};
        int text = com.google.android.material.color.MaterialColors.getColor(ctx, com.google.android.material.R.attr.colorOnSurface, Color.WHITE);
        int sub = com.google.android.material.color.MaterialColors.getColor(ctx, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY);
        int field = com.google.android.material.color.MaterialColors.getColor(ctx, com.google.android.material.R.attr.colorSurfaceContainerHighest, Color.DKGRAY);
        int accent = com.google.android.material.color.MaterialColors.getColor(ctx, androidx.appcompat.R.attr.colorPrimary, 0xFF0095F6);
        View picker = ps.reso.instaeclipse.utils.dialog.RingColorPicker.build(ctx, picked[0],
                new ps.reso.instaeclipse.utils.dialog.RingColorPicker.Palette(text, sub, field, accent), v -> picked[0] = v);
        android.widget.ScrollView scroll = new android.widget.ScrollView(ctx);
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        picker.setPadding(pad, pad / 2, pad, 0);
        scroll.addView(picker);
        GlassDialogs.builder(ctx).setTitle(R.string.ig_story_ring_color)
                .setView(scroll)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    putStringPref("storyRingColor", picked[0]);
                    loadStoriesMenu();
                })
                .setNegativeButton(android.R.string.cancel, null).show();
    }

    private void pickQuality(int current) {
        String[] labels = {
                getString(R.string.ig_dialog_quality_auto), getString(R.string.ig_dialog_quality_360),
                getString(R.string.ig_dialog_quality_480), getString(R.string.ig_dialog_quality_720),
                getString(R.string.ig_dialog_quality_1080), getString(R.string.ig_dialog_quality_max)
        };
        int[] values = {0, 360, 480, 720, 1080, Integer.MAX_VALUE};

        int sel = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i] == current) { sel = i; break; }
        }

        GlassDialogs.builder(requireContext())
                .setTitle(getString(R.string.ig_dialog_quality_force_reels))
                .setSingleChoiceItems(labels, sel, (dialog, which) -> {
                    int value = values[which];
                    SharedPreferences.Editor ed = localCache.edit();
                    ed.putInt("forceReelQuality", value);
                    ed.commit();
                    makeLocalCacheWorldReadable();

                    Intent b = new Intent("ps.reso.instaeclipse.ACTION_UPDATE_PREF_INT");
                    b.putExtra("key", "forceReelQuality");
                    b.putExtra("value", value);
                    ps.reso.instaeclipse.utils.core.CommonUtils.broadcastToInstagram(requireContext(), b);

                    dialog.dismiss();
                    loadQualityMenu();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void loadDownloaderMenu() {
        showMenu("downloader", getString(R.string.ig_dialog_section_downloader), arrangeDownloader(buildDownloaderDefs()));
    }

    /**
     * Puts the Downloader's rows under the headings of the Downloader screen, with shorter names
     * that make sense under them. Rows this doesn't know go under "More", so none can get lost.
     */
    private List<Object> arrangeDownloader(List<Object> defs) {
        java.util.LinkedHashMap<String, FeatureItem> rows = new java.util.LinkedHashMap<>();
        List<FeatureItem> more = new ArrayList<>();
        String reset = getString(R.string.feat_downloader_reset_folder);
        for (FeatureItem item : flattenItems(defs)) {
            // Replaced by the card at the top and the row under "More".
            if (item.onClick != null && (reset.equals(item.title) || item.iconRes == R.drawable.ic_folder)) continue;
            if (item.type == FeatureItem.TYPE_MASTER_SWITCH) continue;
            if (item.prefKey != null) rows.put(item.prefKey, item);
            else if (getString(R.string.ie_download_quality).equals(item.title)) rows.put("quality", item);
            else more.add(item);
        }

        List<Object> out = new ArrayList<>();
        FeatureItem folder = new FeatureItem();
        folder.type = FeatureItem.TYPE_FOLDER;
        folder.title = ps.reso.instaeclipse.utils.core.CompanionPrefs.downloadFolder(requireContext());
        folder.onClick = this::pickDownloadFolder;
        out.add(folder);
        FeatureItem space = new FeatureItem();
        space.type = FeatureItem.TYPE_SPACER;
        out.add(space);

        // Media Center: everything downloaded, in the app
        FeatureItem keep = createSwitch(R.drawable.ic_ui_save, getString(R.string.mc_keep), "mediaCenter");
        keep.subtitle = getString(R.string.mc_keep_sub);
        FeatureItem byAccount = createSwitch(R.drawable.ic_ui_person, getString(R.string.mc_by_account), "mediaCenterByAccount");
        byAccount.subtitle = getString(R.string.mc_by_account_sub);
        out.add(getString(R.string.mc_section));
        out.add(new ArrayList<>(Arrays.asList(
                createTool(R.drawable.ic_ui_gallery, getString(R.string.mc_open), getString(R.string.mc_open_sub),
                        () -> startActivity(new android.content.Intent(requireContext(),
                                ps.reso.instaeclipse.ui.mediacenter.MediaCenterActivity.class))),
                keep, byAccount)));

        Object[][] sections = {
                {R.string.dl_where, "enablePostDownload", R.string.dl_posts, 0, "enableStoryDownload", R.string.dl_stories, 0,
                        "enableReelDownload", R.string.dl_reels, 0, "enableProfileDownload", R.string.dl_profiles, 0,
                        "download_buttons", R.string.dl_buttons, R.string.dl_buttons_sub,
                        "download_button_posts", R.string.dl_button_posts, R.string.dl_button_posts_sub,
                        "download_button_reels", R.string.dl_button_reels, R.string.dl_button_reels_sub,
                        "download_button_view_once", R.string.dl_button_view_once, R.string.dl_button_view_once_sub,
                        "profile_select", R.string.dl_profile_select, R.string.dl_profile_select_sub},
                {R.string.dl_chats, "enableDmMediaDownload", R.string.dl_media, 0, "enableVoiceDownload", R.string.dl_voice, 0,
                        "enableStickerDownload", R.string.dl_stickers, 0},
                {R.string.dl_quality, "quality", R.string.dl_video_quality, R.string.dl_video_quality_sub,
                        "downloaderCompatibility", R.string.dl_compat, R.string.dl_compat_sub,
                        "downloaderAllowFallback", R.string.dl_lower, R.string.dl_lower_sub,
                        "offerAudioDownload", R.string.dl_audio, R.string.dl_audio_sub,
                        "quick_carousel_download", R.string.dl_quick_carousel, R.string.dl_quick_carousel_sub,
                        "hold_reels_quality", R.string.dl_hold_reels, R.string.dl_hold_reels_sub,
                        "data_saver_mobile", R.string.dl_data_saver, R.string.dl_data_saver_sub,
                        "normal_hdr_brightness", R.string.dl_hdr, R.string.dl_hdr_sub},
                {R.string.dl_files, "downloaderUsernameFolder", R.string.dl_folder_each, 0,
                        "split_media_by_type", R.string.dl_split_type, R.string.dl_split_type_sub,
                        "downloaderAddTimestamp", R.string.dl_date, 0,
                        "keep_post_date", R.string.dl_post_date, R.string.dl_post_date_sub,
                        "download_collections", R.string.dl_collections, R.string.dl_collections_sub},
                {R.string.dl_keep, "cacheStories", R.string.dl_stories_kept, R.string.dl_stories_kept_sub}};
        for (Object[] section : sections) {
            List<FeatureItem> group = new ArrayList<>();
            for (int i = 1; i < section.length; i += 3) {
                FeatureItem item = rows.remove((String) section[i]);
                if (item == null) continue;
                if ("quality".equals(section[i])) {
                    item.end = item.subtitle; // the current choice
                    item.isNav = false;
                    item.subtitle = null;
                }
                String title = getString((Integer) section[i + 1]);
                item.title = item.prefKey == null ? title
                        : ps.reso.instaeclipse.utils.feature.RestartRequired.withNote(
                                title, item.prefKey, getString(R.string.ig_feat_restart_needed));
                if ((Integer) section[i + 2] != 0) item.subtitle = getString((Integer) section[i + 2]);
                group.add(item);
            }
            if (group.isEmpty()) continue;
            out.add(getString((Integer) section[0]));
            out.add(group);
        }
        more.addAll(0, rows.values());
        if (!localCache.getString("downloaderCustomPath", "").isEmpty()) {
            more.add(createClickable(getString(R.string.dl_reset), this::resetDownloadFolder));
        }
        if (!more.isEmpty()) {
            out.add(getString(R.string.dl_more));
            out.add(more);
        }
        return out;
    }

    private List<Object> buildDownloaderDefs() {
        List<Object> defs = new ArrayList<>();

        defs.add(getString(R.string.feat_features));
        defs.add(Arrays.asList(
                createMasterSwitch(getString(R.string.ig_dialog_enable_disable_all), Arrays.asList(
                        "enablePostDownload", "enableStoryDownload", "enableReelDownload", "enableProfileDownload"
                )),
                createSwitch(R.drawable.ic_ui_gallery, getString(R.string.ig_dialog_downloader_posts), "enablePostDownload"),
                createSwitch(R.drawable.ic_ui_story_ring, getString(R.string.ig_dialog_downloader_stories), "enableStoryDownload"),
                createSwitch(R.drawable.ic_ui_movie, getString(R.string.ig_dialog_downloader_reels), "enableReelDownload"),
                createSwitch(R.drawable.ic_ui_person, getString(R.string.ig_dialog_downloader_profiles), "enableProfileDownload")
        ));

        defs.add(getString(R.string.feat_options));
        defs.add(Arrays.asList(
                createSwitch(R.drawable.ic_folder, getString(R.string.ig_dialog_downloader_username_subfolder), "downloaderUsernameFolder"),
                createSwitch(R.drawable.ic_timer, getString(R.string.ig_dialog_downloader_add_timestamp), "downloaderAddTimestamp"),
                createSwitch(R.drawable.ic_download, getString(R.string.ig_dialog_downloader_voice), "enableVoiceDownload"),
                withInfo(createSwitch(R.drawable.ic_download, getString(R.string.ig_dialog_downloader_stickers), "enableStickerDownload"), R.string.ie_info_sticker_download),
                createSwitch(R.drawable.ic_download, getString(R.string.ig_dialog_downloader_dm_media), "enableDmMediaDownload"),
                createSwitch(R.drawable.ic_download, getString(R.string.ig_dialog_downloader_offer_audio), "offerAudioDownload"),
                createSwitch(R.drawable.ic_download, getString(R.string.ig_dialog_misc_cache_stories), "cacheStories")
        ));

        defs.add(getString(R.string.menu_quality));
        List<FeatureItem> quality = new ArrayList<>();
        quality.add(createTool(R.drawable.ic_download, getString(R.string.ie_download_quality),
                downloadModeLabel(), this::chooseDownloadQuality));
        // "Play everywhere" works in both modes (#309, #311); the lower-quality fallback only in Best.
        quality.add(createSwitch(R.drawable.ic_tune, getString(R.string.ie_download_compatibility), "downloaderCompatibility"));
        if (!getCurrentState("downloaderUseOriginal")) {
            quality.add(createSwitch(R.drawable.ic_download, getString(R.string.ie_download_fallback), "downloaderAllowFallback"));
        }
        defs.add(quality);

        String customPath = localCache.getString("downloaderCustomPath", "");
        String folderTitle = customPath.isEmpty()
                ? getString(R.string.feat_downloader_set_folder)
                : getString(R.string.feat_downloader_selected, customPath);

        defs.add(getString(R.string.feat_download_folder));
        defs.add(Arrays.asList(
                createClickable(R.drawable.ic_folder, folderTitle, this::pickDownloadFolder),
                createClickable(R.drawable.ic_delete, getString(R.string.feat_downloader_reset_folder), this::resetDownloadFolder)
        ));
        addCatalog(defs, ps.reso.instaeclipse.utils.feature.FeatureCatalog.S_DOWNLOADS);

        return defs;
    }


    /** One choice for both: Standard, or Best with no cap / up to a resolution. */
    private void chooseDownloadQuality() {
        int[] values = {-1, 0, 2160, 1440, 1080, 720, 480}; // -1 = Standard
        String[] labels = new String[values.length];
        boolean standard = getCurrentState("downloaderUseOriginal");
        int current = localCache.getInt("downloaderQualityMaxShortSide", 0), selected = 0;
        for (int i=0; i<values.length; i++) {
            labels[i] = values[i] < 0 ? getString(R.string.ie_downloader_original)
                    : values[i] == 0 ? getString(R.string.ie_download_best) : getString(R.string.ie_download_ceiling, values[i]);
            if (!standard && values[i] == current) selected = i;
        }
        GlassDialogs.builder(requireContext()).setTitle(R.string.ie_download_quality)
                .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                    putBoolPref("downloaderUseOriginal", values[which] < 0);
                    if (values[which] >= 0) putIntPref("downloaderQualityMaxShortSide", values[which]);
                    dialog.dismiss(); loadDownloaderMenu();
                }).setNegativeButton(android.R.string.cancel, null).show();
    }

    private void loadPostMenuMenu() {
        showMenu("postmenu", getString(R.string.menu_post_menu), buildPostMenuDefs());
    }

    private List<Object> buildPostMenuDefs() {
        List<Object> defs = new ArrayList<>();

        defs.add(getString(R.string.feat_features));
        defs.add(Arrays.asList(
                createSwitch(R.drawable.ic_ui_content_copy, getString(R.string.ig_dialog_downloader_copy_link), "copyMediaLink"),
                createSwitch(R.drawable.ic_content_copy, getString(R.string.ig_dialog_downloader_offer_copy_image), "offerCopyImage"),
                createSwitch(R.drawable.ic_ui_info, getString(R.string.ig_dialog_downloader_offer_media_info), "offerMediaInfo")
        ));

        return defs;
    }


    // =========================================================
    // TOOLS ACTIONS & HANDLERS
    // =========================================================

    /**
     * Makes the localCache SharedPreferences file world-readable so the module can
     * access it via XSharedPreferences on a cold Instagram start (when the sync
     * broadcast was never delivered because Instagram wasn't running at the time).
     * Apps are allowed to change permissions on their own files.
     */
    private void makeLocalCacheWorldReadable() {
        try {
            java.io.File prefsFile = new java.io.File(
                    requireContext().getApplicationInfo().dataDir + "/shared_prefs/instaeclipse_cache.xml");
            prefsFile.setReadable(true, false);
        } catch (Throwable ignored) {}
    }

    private void pickDownloadFolder() {
        dirPickerLauncher.launch(null);
    }

    private void resetDownloadFolder() {
        // Release the folder grant unless crash reports still use it (it used to be kept forever).
        ps.reso.instaeclipse.utils.download.SafGrants.releaseReplaced(requireContext().getContentResolver(), localCache,
                localCache.getString("downloaderCustomUri", ""), null,
                localCache.getString(ps.reso.instaeclipse.utils.crash.CrashReportProvider.PREF_URI, ""));
        SharedPreferences.Editor editor = localCache.edit();
        editor.remove("pathJustSetLocally");
        editor.putString("downloaderCustomUri", "");
        editor.putString("downloaderCustomPath", "");
        editor.commit();
        makeLocalCacheWorldReadable();

        Intent intentUri = new Intent("ps.reso.instaeclipse.ACTION_UPDATE_PREF_STRING");
        intentUri.putExtra("key", "downloaderCustomUri");
        intentUri.putExtra("value", "");
        ps.reso.instaeclipse.utils.core.CommonUtils.broadcastToInstagram(requireContext(), intentUri);

        Intent intentPath = new Intent("ps.reso.instaeclipse.ACTION_UPDATE_PREF_STRING");
        intentPath.putExtra("key", "downloaderCustomPath");
        intentPath.putExtra("value", "");
        ps.reso.instaeclipse.utils.core.CommonUtils.broadcastToInstagram(requireContext(), intentPath);

        ps.reso.instaeclipse.utils.toast.IeToast.makeText(requireContext(), getString(R.string.ig_toast_download_folder_reset), Toast.LENGTH_SHORT).show();

        if ("downloader".equals(currentMenu)) {
            loadDownloaderMenu();
        }
    }

    private void backupSettings() {
        try {
            JSONObject settings = new JSONObject();
            // Every known setting of any stored type (Boolean, Integer, String), not only switches;
            // sync stamps and device-specific / secret keys are left out (SettingsRestore).
            for (Map.Entry<String, Object> entry : ps.reso.instaeclipse.utils.backup.SettingsRestore
                    .backupEntries(localCache.getAll()).entrySet()) {
                settings.put(entry.getKey(), entry.getValue());
            }
            JSONObject root = new JSONObject();
            root.put("version", 1);
            root.put("settings", settings);
            Intent exportIntent = new Intent();
            exportIntent.setComponent(new ComponentName(requireContext(), "ps.reso.instaeclipse.mods.devops.config.JsonExportActivity"));
            exportIntent.putExtra("json_content", root.toString(2));
            exportIntent.putExtra("file_name", "instaeclipse_settings.json");
            startActivity(exportIntent);
        } catch (JSONException e) {
            ps.reso.instaeclipse.utils.toast.IeToast.makeText(requireContext(), e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void restoreSettings() {
        restoreFileLauncher.launch(ps.reso.instaeclipse.utils.core.FilePick.JSON_MIMES);
    }

    /** Same as the Home tab: Instagram quits itself and the app opens it again. It restarts the one picked on Home. */
    private void restartInstagram() {
        java.util.List<String> targets = InstagramTools.installedTargets(requireContext(), false);
        if (targets.isEmpty()) {
            ps.reso.instaeclipse.utils.toast.IeToast.makeText(requireContext(), getString(R.string.not_installed_instagram), Toast.LENGTH_SHORT).show();
            return;
        }
        String active = ps.reso.instaeclipse.utils.core.CommonUtils.activeInstagramPackage(requireContext());
        String pkg = active != null && targets.contains(active) ? active : targets.get(0);
        // Restarting kills the running app: confirm instead of doing it on one
        // tap, like the Home tab's restart button.
        ps.reso.instaeclipse.ui.glass.GlassDialogs.builder(requireContext())
                .setTitle(R.string.home_action_restart)
                .setMessage(R.string.home_restart_confirm)
                .setPositiveButton(android.R.string.ok, (dialog, which) ->
                        InstagramTools.restart(requireContext(), pkg, null))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void importDevConfig() {
        Intent importIntent = new Intent();
        importIntent.setComponent(new ComponentName(requireContext(), "ps.reso.instaeclipse.mods.devops.config.JsonImportActivity"));
        importIntent.putExtra("target_package", ps.reso.instaeclipse.utils.core.CommonUtils.activeInstagramPackage(requireContext()));
        startActivity(importIntent);
    }

    private void exportDevConfig() {
        final String nonce = ps.reso.instaeclipse.utils.core.IpcSecurity.newNonce();
        BroadcastReceiver configReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (!ps.reso.instaeclipse.utils.core.IpcSecurity.nonceMatches(nonce, intent)) return;
                if (configReply != null) { configReply.cancel(); configReply = null; }
                Activity activity = getActivity();
                if (activity == null || activity.isFinishing()) return;
                String error = intent.getStringExtra("error");
                if (error != null) {
                    ps.reso.instaeclipse.utils.toast.IeToast.makeText(activity, error, Toast.LENGTH_SHORT).show();
                    return;
                }
                String json = intent.getStringExtra("json_content");
                if (json == null || json.isEmpty()) {
                    ps.reso.instaeclipse.utils.toast.IeToast.makeText(activity, getString(R.string.export_no_config_data), Toast.LENGTH_SHORT).show();
                    return;
                }
                Intent exportIntent = new Intent();
                exportIntent.setComponent(new ComponentName(activity, "ps.reso.instaeclipse.mods.devops.config.JsonExportActivity"));
                exportIntent.putExtra("json_content", json);
                startActivity(exportIntent);
            }
        };
        IntentFilter filter = new IntentFilter("ps.reso.instaeclipse.ACTION_SEND_CONFIG");
        if (configReply != null) configReply.cancel();
        Intent request = new Intent("ps.reso.instaeclipse.ACTION_EXPORT_CONFIG");
        request.putExtra(ps.reso.instaeclipse.utils.core.IpcSecurity.EXTRA_NONCE, nonce);
        request.setPackage(ps.reso.instaeclipse.utils.core.CommonUtils.activeInstagramPackage(requireContext()));
        configReply = ps.reso.instaeclipse.utils.core.IpcSecurity.requestReply(requireContext(), request, "ps.reso.instaeclipse.ACTION_SEND_CONFIG", configReceiver);
    }

    private void restoreDefaultConfig() {
        GlassDialogs.builder(requireContext())
                .setTitle(getString(R.string.ig_dialog_dev_restore_default_config))
                .setMessage(getString(R.string.ig_dialog_dev_restore_default_config_confirm))
                .setPositiveButton(getString(R.string.ig_dialog_yes), (dialog, which) -> {
                    try (InputStream is = requireContext().getAssets().open("default_mc_overrides.json");
                         Scanner scanner = new Scanner(is, "UTF-8").useDelimiter("\\A")) {
                        String json = scanner.hasNext() ? scanner.next() : "";
                        if (json.isEmpty()) {
                            ps.reso.instaeclipse.utils.toast.IeToast.makeText(requireContext(), getString(R.string.ig_toast_config_import_failed), Toast.LENGTH_SHORT).show();
                            return;
                        }
                        Intent broadcast = new Intent("ps.reso.instaeclipse.ACTION_IMPORT_CONFIG");
                        broadcast.setPackage(ps.reso.instaeclipse.utils.core.CommonUtils.activeInstagramPackage(requireContext()));
                        broadcast.putExtra("json_content", json);
                        // Instagram restores its own copy: an over-the-air update may carry newer defaults than
                        // this app. Older module code ignores the flag and takes json_content.
                        broadcast.putExtra(ps.reso.instaeclipse.mods.devops.config.ConfigManager.EXTRA_RESTORE_DEFAULT, true);
                        ps.reso.instaeclipse.utils.core.CommonUtils.broadcastToInstagram(requireContext(), broadcast);
                        ps.reso.instaeclipse.utils.toast.IeToast.makeText(requireContext(), getString(R.string.ig_toast_default_config_restored), Toast.LENGTH_SHORT).show();
                    } catch (Exception e) {
                        ps.reso.instaeclipse.utils.toast.IeToast.makeText(requireContext(), e.getMessage(), Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(getString(R.string.ig_dialog_cancel), null)
                .show();
    }

    private void showAboutDialog() {
        startActivity(new Intent(requireContext(), ps.reso.instaeclipse.ui.screens.AboutActivity.class));
    }

    // =========================================================
    // STAGING LOGIC
    // =========================================================

    private boolean isDownloadFeature(String key) {
        return "enablePostDownload".equals(key) || "enableStoryDownload".equals(key)
                || "enableReelDownload".equals(key) || "enableProfileDownload".equals(key);
    }

    private boolean needsNotificationPermission() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(requireContext(), android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    private void requestNotificationPermission(String key) {
        pendingNotificationFeatureKey = key;
        GlassDialogs.builder(requireContext())
                .setTitle(R.string.feat_download_notifications_title)
                .setMessage(R.string.feat_download_notifications_body)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    if (notifPermLauncher != null) notifPermLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS);
                })
                .setNegativeButton(R.string.ig_dialog_cancel, (dialog, which) -> pendingNotificationFeatureKey = null)
                .setOnCancelListener(dialog -> pendingNotificationFeatureKey = null)
                .show();
    }

    /** A switch takes effect at once: saved here first, then sent to Instagram. */
    private void applySwitches(boolean isChecked, String... keys) {
        Map<String, Boolean> changed = new java.util.LinkedHashMap<>();
        for (String key : keys) {
            // A greyed switch keeps its saved state, also when "enable all" is used.
            if (getCurrentState(key) != isChecked && !unsupported.contains(key)) changed.put(key, isChecked);
        }
        if (changed.isEmpty()) return;
        SharedPreferences.Editor editor = localCache.edit();
        for (String key : changed.keySet()) editor.putBoolean(key, isChecked);
        // Instagram derives the Ghost Mode master state on its own, so it is only cached here.
        for (String key : ps.reso.instaeclipse.utils.feature.FeatureFlags.GHOST_MASTER_KEYS) {
            if (!changed.containsKey(key)) continue;
            editor.putBoolean("isGhostModeEnabled", ps.reso.instaeclipse.utils.feature.FeatureFlags.ghostMasterState(
                    k -> changed.containsKey(k) ? changed.get(k) : getCurrentState(k)));
            break;
        }
        editor.commit();
        for (String key : changed.keySet()) {
            ps.reso.instaeclipse.utils.core.CommonUtils.broadcastToInstagram(requireContext(),
                    new Intent("ps.reso.instaeclipse.ACTION_UPDATE_PREF").putExtra("key", key).putExtra("value", isChecked));
        }
        refreshVisibleMenu();
    }

    /** Applies a confirmed restore: writes first, then tells Instagram. */
    private void applyRestore(Map<String, Object> local, Map<String, Object> restored) {
        try {
            if (!isAdded() || localCache == null) return;
            SharedPreferences.Editor editor = localCache.edit();
            // Companion-only prefs (crash reports, pinned shortcuts): stored here, never broadcast.
            for (Map.Entry<String, Object> entry : local.entrySet()) {
                if (entry.getValue() instanceof Boolean) editor.putBoolean(entry.getKey(), (Boolean) entry.getValue());
                else editor.putString(entry.getKey(), (String) entry.getValue());
            }
            java.util.List<Intent> toBroadcast = new java.util.ArrayList<>();
            for (Map.Entry<String, Object> entry : restored.entrySet()) {
                String key = entry.getKey();
                Object val = entry.getValue();
                Intent intent = new Intent(ps.reso.instaeclipse.utils.backup.SettingsRestore.actionFor(val));
                intent.putExtra("key", key);
                if (val instanceof Boolean) {
                    editor.putBoolean(key, (Boolean) val);
                    intent.putExtra("value", (boolean) (Boolean) val);
                } else if (val instanceof Integer) {
                    editor.putInt(key, (Integer) val);
                    intent.putExtra("value", (int) (Integer) val);
                } else {
                    editor.putString(key, (String) val);
                    intent.putExtra("value", (String) val);
                }
                toBroadcast.add(intent);
            }
            // Write first, then tell Instagram: if the process dies right after, the
            // cache must already match what Instagram was told. No broadcast is
            // sent unless the write succeeded.
            if (!editor.commit()) {
                ps.reso.instaeclipse.utils.toast.IeToast.makeText(requireContext(), getString(R.string.restore_save_failed), Toast.LENGTH_SHORT).show();
                return;
            }
            for (Intent intent : toBroadcast) {
                ps.reso.instaeclipse.utils.core.CommonUtils.broadcastToInstagram(requireContext(), intent);
            }
            refreshVisibleMenu();
            ps.reso.instaeclipse.utils.toast.IeToast.makeText(requireContext(), getString(R.string.ig_toast_settings_restored), Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            ps.reso.instaeclipse.utils.toast.IeToast.makeText(requireContext(), e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private boolean getCurrentState(String prefKey) {
        if (prefKey == null) return false;
        return localCache.getBoolean(prefKey, ps.reso.instaeclipse.utils.feature.FeatureFlags.defaultOn(prefKey));
    }

    // =========================================================
    // LIFECYCLE BROADCAST REGISTRATION
    // =========================================================

    @Override
    public void onResume() {
        super.onResume();
        IntentFilter filter = new IntentFilter("ps.reso.instaeclipse.ACTION_SEND_PREFS");
        if (prefsReply != null) prefsReply.cancel();
        prefsNonce = ps.reso.instaeclipse.utils.core.IpcSecurity.newNonce();
        askedPackage = ps.reso.instaeclipse.utils.core.CommonUtils.activeInstagramPackage(requireContext());
        prefsReply = ps.reso.instaeclipse.utils.core.IpcSecurity.requestReply(requireContext(),
                new Intent("ps.reso.instaeclipse.ACTION_REQUEST_PREFS").setPackage(askedPackage)
                        .putExtra(ps.reso.instaeclipse.utils.core.IpcSecurity.EXTRA_NONCE, prefsNonce),
                "ps.reso.instaeclipse.ACTION_SEND_PREFS", prefsReceiver);
        // Prefs may have changed while away (e.g. toggled from inside Instagram): refresh counts
        refreshVisibleMenu();
    }

    @Override
    public void onDestroyView() {
        searchHandler.removeCallbacksAndMessages(null);
        fragmentView = null;
        super.onDestroyView();
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString("current_menu", currentMenu);
    }

    @Override
    public void onPause() {
        super.onPause();
        if (prefsReply != null) { prefsReply.cancel(); prefsReply = null; }
        if (configReply != null) { configReply.cancel(); configReply = null; }
        if (diagnosticReply != null) { diagnosticReply.cancel(); diagnosticReply = null; }
        searchHandler.removeCallbacks(sendSeen);
        sendSeen();
    }
}
