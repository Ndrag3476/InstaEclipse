package ps.reso.instaeclipse.utils.update;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.method.LinkMovementMethod;
import android.text.style.URLSpan;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.text.DateFormat;
import java.util.Date;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.ui.glass.Appearance;
import ps.reso.instaeclipse.ui.glass.GlassDialogs;
import ps.reso.instaeclipse.ui.kit.Row;
import ps.reso.instaeclipse.ui.kit.RowGroup;
import ps.reso.instaeclipse.ui.kit.SubScreenActivity;
import ps.reso.instaeclipse.ui.kit.Ui;
import ps.reso.instaeclipse.utils.core.CompanionPrefs;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;

/**
 * In-app update manager (Requirement #6, A11): installed vs latest version, stable/prerelease
 * channel, the release changelog shown before any download, verified download with progress and
 * cancel, and a user-confirmed install through the system installer. The Releases page stays
 * available as the manual fallback in every state.
 */
public class UpdateManagerActivity extends SubScreenActivity implements UpdateController.Listener {

    private UpdateController controller;
    private TextView installed, latest, status, detail, changelog, changelogTitle;
    private RowGroup changelogCard;
    private Row channelRow;
    private LinearProgressIndicator progress;
    private MaterialButton primary;
    private boolean awaitingPermission;
    private static final String STATE_AWAITING_PERMISSION = "awaiting_permission";
    /** Over-the-air fixes; the same key the Features tab uses. */
    private static final String AUTO_FIXES = "autoFixes";

    @NonNull @Override
    protected CharSequence title() {
        return getString(R.string.update_title);
    }

    @Override
    protected void build(@NonNull LinearLayout screen, @Nullable Bundle savedInstanceState) {
        if (!UpdateSource.available()) {
            // Nothing in the app leads here without a repository to ask.
            finish();
            return;
        }
        controller = UpdateController.get(this);

        // Status block in a 1.0 RowGroup
        RowGroup statusGroup = Ui.section(screen, null);
        LinearLayout statusBox = new LinearLayout(this);
        statusBox.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 20);
        statusBox.setPadding(p, p, p, p);

        status = Ui.text(this, R.style.TextAppearance_IE_M3_Status, "");
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        statusBox.addView(status, Ui.matchWrap());

        installed = Ui.text(this, R.style.TextAppearance_IE_M3_Support, "");
        LinearLayout.LayoutParams insLp = Ui.matchWrap();
        insLp.topMargin = Ui.dp(this, 8);
        statusBox.addView(installed, insLp);

        latest = Ui.text(this, R.style.TextAppearance_IE_M3_Support, "");
        LinearLayout.LayoutParams latLp = Ui.matchWrap();
        latLp.topMargin = Ui.dp(this, 4);
        statusBox.addView(latest, latLp);

        detail = Ui.text(this, R.style.TextAppearance_IE_M3_Support, "");
        LinearLayout.LayoutParams detLp = Ui.matchWrap();
        detLp.topMargin = Ui.dp(this, 4);
        statusBox.addView(detail, detLp);

        progress = new LinearProgressIndicator(this);
        progress.setContentDescription(getString(R.string.update_downloading_cd));
        progress.setVisibility(View.GONE);
        LinearLayout.LayoutParams progLp = Ui.matchWrap();
        progLp.topMargin = Ui.dp(this, 16);
        statusBox.addView(progress, progLp);

        primary = Ui.button(this, getString(R.string.update_check), true, () -> { });
        primary.setMinHeight(Ui.dp(this, 56));
        primary.setIconResource(R.drawable.m3_restart);
        primary.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_START);
        primary.setIconSize(Ui.dp(this, 18));
        LinearLayout.LayoutParams priLp = Ui.matchWrap();
        priLp.topMargin = Ui.dp(this, 20);
        statusBox.addView(primary, priLp);

        statusGroup.addView(statusBox, Ui.matchWrap());

        // Channel & fallback links in a grouped block
        RowGroup actions = Ui.section(screen, null);
        channelRow = new Row(this)
                .title(R.string.update_channel_prerelease)
                .support(R.string.update_channel_prerelease_sub)
                .toggle(controller.includePrerelease(), on -> controller.setIncludePrerelease(on));
        actions.addView(channelRow, Ui.matchWrap());
        if (ps.reso.instaeclipse.ota.Ota.available()) {
            // The same switch as Features > App & account: same key, saved and sent to Instagram the same way.
            android.content.SharedPreferences prefs = CompanionPrefs.get(this);
            actions.addView(new Row(this)
                    .title(R.string.ie_auto_fixes)
                    .support(R.string.ie_auto_fixes_hint)
                    .toggle(prefs.getBoolean(AUTO_FIXES, FeatureFlags.defaultOn(AUTO_FIXES)),
                            on -> CompanionPrefs.setFeature(this, AUTO_FIXES, on)), Ui.matchWrap());
            int fix = fixInUse();
            actions.addView(new Row(this)
                    .title(R.string.qa_fix_in_use)
                    .end(fix > 0 ? ps.reso.instaeclipse.ota.OtaVersion.name(fix) : getString(R.string.qa_fix_none)),
                    Ui.matchWrap());
        }
        actions.addView(new Row(this)
                .icon(R.drawable.m3_open)
                .title(R.string.update_open_releases)
                .opens(() -> openExternal(target() != null && target().htmlUrl != null
                        ? target().htmlUrl : UpdateSource.pageUrl())), Ui.matchWrap());

        // Changelog (untrusted Markdown, safe subset)
        changelogTitle = Ui.label(this, getString(R.string.update_changelog));
        LinearLayout.LayoutParams ctlp = Ui.matchWrap();
        ctlp.topMargin = Ui.dp(this, 20);
        changelogTitle.setVisibility(View.GONE);
        screen.addView(changelogTitle, ctlp);

        changelogCard = Ui.group(this);
        changelogCard.setVisibility(View.GONE);
        changelog = Ui.text(this, R.style.TextAppearance_IE_M3_Note, "");
        changelog.setTextColor(Appearance.color(this, com.google.android.material.R.attr.colorOnSurface));
        changelog.setLineSpacing(0f, 1.15f);
        changelog.setTextIsSelectable(true);
        changelog.setMovementMethod(LinkMovementMethod.getInstance());
        changelog.setPadding(p, p, p, p);
        changelogCard.addView(changelog, Ui.matchWrap());
        screen.addView(changelogCard, Ui.matchWrap());

        if (savedInstanceState != null) {
            awaitingPermission = savedInstanceState.getBoolean(STATE_AWAITING_PERMISSION, false);
        }
        if (controller.state == UpdateController.State.IDLE
                || controller.state == UpdateController.State.FAILED
                || controller.state == UpdateController.State.UNAVAILABLE) {
            controller.check(0);
        }
    }

    @Override protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_AWAITING_PERMISSION, awaitingPermission);
    }

    @Override protected void onStart() { super.onStart(); if (controller != null) controller.setListener(this); }

    @Override protected void onStop() { if (controller != null) controller.setListener(null); super.onStop(); }

    @Override protected void onResume() {
        super.onResume();
        if (awaitingPermission && controller != null && controller.state == UpdateController.State.READY) {
            awaitingPermission = false;
            if (UpdateInstaller.canInstall(this)) install();
        }
    }

    private ReleaseInfo target() { return controller.target; }

    @Override public void onUpdateState(UpdateController c) {
        if (installed == null) return;
        installed.setText(getString(R.string.update_installed, c.installedVersion()));
        if (channelRow != null) channelRow.setChecked(c.includePrerelease());
        ReleaseInfo t = c.target;
        boolean known = t != null && c.state != UpdateController.State.UP_TO_DATE;
        latest.setVisibility(known ? View.VISIBLE : View.GONE);
        if (known) latest.setText(getString(t.prerelease ? R.string.update_latest_pre : R.string.update_latest, t.version));
        boolean notes = t != null && !t.body.isEmpty();
        changelogTitle.setVisibility(notes ? View.VISIBLE : View.GONE);
        changelogCard.setVisibility(notes ? View.VISIBLE : View.GONE);
        changelog.setText(notes ? SafeMarkdown.render(t.body, Ui.dp(this, 8)) : "");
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
        switch (c.state) {
            case CHECKING: return getString(R.string.update_status_checking);
            case UP_TO_DATE: return getString(R.string.update_status_up_to_date);
            case AVAILABLE:
                return c.target != null && !c.target.installable() ? getString(R.string.update_status_page_only)
                        : getString(R.string.update_status_available);
            case DOWNLOADING:
                return c.total > 0 ? getString(R.string.update_status_downloading, mb(c.done), mb(c.total))
                        : getString(R.string.update_status_downloading_unknown, mb(c.done));
            case READY: return getString(R.string.update_status_ready);
            case FAILED: return failureText(c.failure);
            case UNAVAILABLE: return getString(R.string.update_status_unavailable);
            default: return "";
        }
    }

    private static int icon(UpdateController c) {
        switch (c.state) {
            case AVAILABLE: return c.target != null && c.target.installable() ? R.drawable.m3_down : R.drawable.m3_open;
            case DOWNLOADING: return R.drawable.m3_close;
            case READY: return R.drawable.m3_check;
            default: return R.drawable.m3_restart;
        }
    }

    private String detailText(UpdateController c) {
        UpdateRepository.Result r = c.result;
        if (r != null && c.state != UpdateController.State.CHECKING) {
            switch (r.source) {
                case CACHE_OFFLINE: return getString(R.string.update_src_offline, when(r.fetchedAt));
                case CACHE_RATE_LIMITED: return getString(R.string.update_src_rate_limited,
                        r.rateLimitResetSec > 0 ? when(r.rateLimitResetSec * 1000) : "?");
                case LEGACY_VERSION_JSON: return getString(R.string.update_src_legacy);
                case NETWORK: case CACHE_FRESH: case CACHE_NOT_MODIFIED:
                    if (r.fetchedAt > 0) return getString(R.string.update_last_checked, when(r.fetchedAt));
                    break;
                default: break;
            }
        }
        return "";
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

    /**
     * The fix (over-the-air update) Instagram last said it runs on top of this app version, or 0.
     * Read the way {@link CompanionPrefs#version} reads it.
     */
    private int fixInUse() {
        android.content.SharedPreferences p = getSharedPreferences("ota_seen", MODE_PRIVATE);
        return p.getInt("app", 0) == ps.reso.instaeclipse.BuildConfig.VERSION_CODE ? p.getInt("ota", 0) : 0;
    }

    private static String mb(long bytes) { return String.format(java.util.Locale.getDefault(), "%.1f MB", bytes / 1048576.0); }

    private String when(long ms) { return DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(new Date(ms)); }
}
