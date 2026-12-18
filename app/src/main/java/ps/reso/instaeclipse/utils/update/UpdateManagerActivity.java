package ps.reso.instaeclipse.utils.update;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.method.LinkMovementMethod;
import android.text.style.URLSpan;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.button.MaterialButton;
import ps.reso.instaeclipse.ui.glass.GlassDialogs;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.text.DateFormat;
import java.util.Date;

import ps.reso.instaeclipse.R;

/**
 * In-app update manager (Requirement #6, A11): installed vs latest version, stable/prerelease
 * channel, the release changelog shown before any download, verified download with progress and
 * cancel, and a user-confirmed install through the system installer. The Releases page stays
 * available as the manual fallback in every state.
 */
public class UpdateManagerActivity extends AppCompatActivity implements UpdateController.Listener {

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(ps.reso.instaeclipse.ui.glass.Appearance.wrapBase(base));
    }
    private UpdateController controller;
    private TextView installed, latest, status, detail, changelog;
    private View changelogTitle, changelogCard, secondary;
    private MaterialSwitch channel;
    private LinearProgressIndicator progress;
    private MaterialButton primary;
    private boolean awaitingPermission;
    private static final String STATE_AWAITING_PERMISSION = "awaiting_permission";

    @Override protected void onCreate(Bundle savedInstanceState) {
        ps.reso.instaeclipse.ui.glass.Appearance.applyNightMode(this);
        ps.reso.instaeclipse.ui.glass.Appearance.applyTheme(this);
        super.onCreate(savedInstanceState);
        ps.reso.instaeclipse.ui.glass.Appearance.apply(this);
        if (!UpdateSource.available()) {
            // Nothing in the app leads here without a repository to ask.
            finish();
            return;
        }
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_update_manager);
        ps.reso.instaeclipse.ui.glass.Appearance.applySystemBars(this);
        installed = findViewById(R.id.update_installed);
        latest = findViewById(R.id.update_latest);
        status = findViewById(R.id.update_status);
        detail = findViewById(R.id.update_detail);
        changelogTitle = findViewById(R.id.update_changelog_title);
        changelogCard = findViewById(R.id.update_changelog_card);
        changelog = findViewById(R.id.update_changelog);
        channel = findViewById(R.id.update_channel_switch);
        progress = findViewById(R.id.update_progress);
        primary = findViewById(R.id.update_primary);
        secondary = findViewById(R.id.update_secondary);
        changelog.setMovementMethod(LinkMovementMethod.getInstance());
        findViewById(R.id.update_back).setOnClickListener(v -> finish());

        View content = findViewById(R.id.update_content);
        View back = findViewById(R.id.update_back);
        int baseTop = content.getPaddingTop(), baseBottom = content.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.update_root), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            content.setPadding(content.getPaddingLeft(), baseTop + bars.top, content.getPaddingRight(), baseBottom + bars.bottom);
            v.setPadding(bars.left, 0, bars.right, 0);
            ((android.view.ViewGroup.MarginLayoutParams) back.getLayoutParams()).topMargin = bars.top + Math.round(8 * getResources().getDisplayMetrics().density);
            back.requestLayout();
            return insets;
        });

        controller = UpdateController.get(this);
        channel.setChecked(controller.includePrerelease());
        View row = findViewById(R.id.update_channel_row);
        row.setOnClickListener(v -> {
            channel.setChecked(!channel.isChecked());
            controller.setIncludePrerelease(channel.isChecked());
        });
        row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(android.widget.Switch.class.getName());
                info.setCheckable(true);
                info.setChecked(channel.isChecked());
            }
        });
        secondary.setOnClickListener(v -> openExternal(target() != null && target().htmlUrl != null ? target().htmlUrl : UpdateSource.pageUrl()));
        if (savedInstanceState != null) {
            awaitingPermission = savedInstanceState.getBoolean(STATE_AWAITING_PERMISSION, false);
        }
        // Run the check in IDLE/FAILED/UNAVAILABLE even after a process-death
        // restore (savedInstanceState != null), or the screen would sit stuck.
        if (controller.state == UpdateController.State.IDLE
                || controller.state == UpdateController.State.FAILED || controller.state == UpdateController.State.UNAVAILABLE)
            controller.check(0);
    }

    @Override protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_AWAITING_PERMISSION, awaitingPermission);
    }

    @Override protected void onStart() { super.onStart(); if (controller != null) controller.setListener(this); }

    @Override protected void onStop() { if (controller != null) controller.setListener(null); super.onStop(); }

    @Override protected void onResume() {
        super.onResume();
        // Back from "Install unknown apps": continue only if the user granted it.
        if (awaitingPermission && controller != null && controller.state == UpdateController.State.READY) {
            awaitingPermission = false;
            if (UpdateInstaller.canInstall(this)) install();
        }
    }

    private ReleaseInfo target() { return controller.target; }

    @Override public void onUpdateState(UpdateController c) {
        installed.setText(getString(R.string.update_installed, c.installedVersion()));
        ReleaseInfo t = c.target;
        // Both lines would say the same once you have the newest one.
        boolean known = t != null && c.state != UpdateController.State.UP_TO_DATE;
        latest.setVisibility(known ? View.VISIBLE : View.GONE);
        if (known) latest.setText(getString(t.prerelease ? R.string.update_latest_pre : R.string.update_latest, t.version));
        boolean notes = t != null && !t.body.isEmpty();
        changelogTitle.setVisibility(notes ? View.VISIBLE : View.GONE);
        changelogCard.setVisibility(notes ? View.VISIBLE : View.GONE);
        changelog.setText(notes ? SafeMarkdown.render(t.body, Math.round(8 * getResources().getDisplayMetrics().density)) : "");
        guardLinks(changelog);
        progress.setVisibility(c.state == UpdateController.State.DOWNLOADING ? View.VISIBLE : View.GONE);
        if (c.state == UpdateController.State.DOWNLOADING) {
            if (c.total > 0) { progress.setIndeterminate(false); progress.setProgressCompat((int) (c.done * 100 / c.total), true); }
            else progress.setIndeterminate(true);
        }
        status.setText(statusText(c));
        String more = detailText(c);
        detail.setText(more);
        detail.setVisibility(more.isEmpty() ? View.GONE : View.VISIBLE);
        primary.setEnabled(true);
        primary.setIconResource(icon(c));
        switch (c.state) {
            case CHECKING:
                primary.setText(R.string.update_checking); primary.setEnabled(false); primary.setOnClickListener(null); break;
            case AVAILABLE:
                if (t != null && t.installable()) { primary.setText(R.string.update_download); primary.setOnClickListener(v -> c.download()); }
                else {
                    // No verified in-app download for this release: the honest
                    // primary action is the Releases page, not another check.
                    primary.setText(R.string.update_open_releases);
                    primary.setOnClickListener(v -> openExternal(t != null && t.htmlUrl != null ? t.htmlUrl : UpdateSource.pageUrl()));
                }
                break;
            case DOWNLOADING:
                primary.setText(R.string.update_cancel); primary.setOnClickListener(v -> c.cancelDownload()); break;
            case READY:
                primary.setText(R.string.update_install); primary.setOnClickListener(v -> install()); break;
            case FAILED:
                primary.setText(R.string.update_retry);
                primary.setOnClickListener(v -> { if (t != null && t.installable()) c.download(); else c.check(0); });
                break;
            default:
                primary.setText(R.string.update_check); primary.setOnClickListener(v -> c.check(0)); break;
        }
    }

    private String statusText(UpdateController c) {
        String base;
        switch (c.state) {
            case CHECKING: base = getString(R.string.update_status_checking); break;
            case UP_TO_DATE: base = getString(R.string.update_status_up_to_date); break;
            case AVAILABLE:
                base = c.target != null && !c.target.installable() ? getString(R.string.update_status_page_only)
                        : getString(R.string.update_status_available);
                break;
            case DOWNLOADING:
                base = c.total > 0 ? getString(R.string.update_status_downloading, mb(c.done), mb(c.total))
                        : getString(R.string.update_status_downloading_unknown, mb(c.done));
                break;
            case READY: base = getString(R.string.update_status_ready); break;
            case FAILED: base = failureText(c.failure); break;
            case UNAVAILABLE: base = getString(R.string.update_status_unavailable); break;
            default: base = ""; break;
        }
        return base;
    }

    private static int icon(UpdateController c) {
        switch (c.state) {
            case AVAILABLE: return c.target != null && c.target.installable() ? R.drawable.m3_down : R.drawable.m3_open;
            case DOWNLOADING: return R.drawable.m3_close;
            case READY: return R.drawable.m3_check;
            default: return R.drawable.m3_restart;
        }
    }

    /** When the list was read, or why it is an older one. */
    private String detailText(UpdateController c) {
        UpdateRepository.Result r = c.result;
        String base = "";
        if (r != null && c.state != UpdateController.State.CHECKING) {
            switch (r.source) {
                case CACHE_OFFLINE: base = getString(R.string.update_src_offline, when(r.fetchedAt)); break;
                case CACHE_RATE_LIMITED: base = getString(R.string.update_src_rate_limited,
                        r.rateLimitResetSec > 0 ? when(r.rateLimitResetSec * 1000) : "?"); break;
                case LEGACY_VERSION_JSON: base = getString(R.string.update_src_legacy); break;
                case NETWORK: case CACHE_FRESH: case CACHE_NOT_MODIFIED:
                    if (r.fetchedAt > 0) base = getString(R.string.update_last_checked, when(r.fetchedAt));
                    break;
                default: break;
            }
        }
        return base;
    }

    private String failureText(ApkDownloader.Failure f) {
        switch (f) {
            case LOW_STORAGE: return getString(R.string.update_err_storage);
            case TOO_LARGE: return getString(R.string.update_err_too_large);
            case NO_CHECKSUM: return getString(R.string.update_err_no_checksum);
            case CHECKSUM_MISMATCH: return getString(R.string.update_err_checksum);
            case INVALID_APK: return getString(R.string.update_err_invalid);
            case WRONG_PACKAGE: return getString(R.string.update_err_package);
            case DOWNGRADE: return getString(R.string.update_err_downgrade);
            case SIGNATURE_MISMATCH: return getString(R.string.update_err_signature);
            case BLOCKED_HOST: return getString(R.string.update_err_host);
            default: return getString(R.string.update_err_network);
        }
    }

    private void install() {
        switch (UpdateInstaller.install(this, controller.apk)) {
            case NEEDS_PERMISSION:
                GlassDialogs.builder(this)
                        .setTitle(R.string.update_perm_title)
                        .setMessage(R.string.update_perm_message)
                        .setPositiveButton(R.string.update_perm_open, (d, w) -> {
                            awaitingPermission = true;
                            if (!UpdateInstaller.openPermissionSettings(this)) {
                                awaitingPermission = false;
                                status.setText(R.string.update_err_no_installer);
                            }
                        })
                        .setNegativeButton(R.string.ig_update_later, null)
                        .show();
                break;
            case NO_INSTALLER: status.setText(R.string.update_err_no_installer); break;
            case MISSING_FILE: controller.state = UpdateController.State.AVAILABLE; onUpdateState(controller); break;
            default: break;
        }
    }

    /** Changelog links: only https, and always in the external browser. */
    private void guardLinks(TextView tv) {
        CharSequence text = tv.getText();
        if (!(text instanceof android.text.Spannable)) return;
        android.text.Spannable sp = (android.text.Spannable) text;
        for (URLSpan u : sp.getSpans(0, sp.length(), URLSpan.class)) {
            int a = sp.getSpanStart(u), b = sp.getSpanEnd(u);
            sp.removeSpan(u);
            final String url = u.getURL();
            if (!UrlPolicy.isSafeExternalLink(url)) continue;
            sp.setSpan(new URLSpan(url) {
                @Override public void onClick(View widget) { openExternal(url); }
            }, a, b, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    private void openExternal(String url) {
        if (!UrlPolicy.isSafeExternalLink(url)) return;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE));
        } catch (ActivityNotFoundException e) {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("InstaEclipse", url));
            status.setText(R.string.community_no_browser);
        }
    }

    private static String mb(long bytes) { return String.format(java.util.Locale.getDefault(), "%.1f MB", bytes / 1048576.0); }

    private String when(long ms) { return DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(new Date(ms)); }
}
