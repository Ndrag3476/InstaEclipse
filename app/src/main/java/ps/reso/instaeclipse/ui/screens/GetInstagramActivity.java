package ps.reso.instaeclipse.ui.screens;

import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.WindowManager;
import android.widget.LinearLayout;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.io.File;
import java.io.IOException;
import java.util.List;

import ps.reso.instaeclipse.BuildConfig;
import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.ui.glass.GlassDialogs;
import ps.reso.instaeclipse.ui.kit.Row;
import ps.reso.instaeclipse.ui.kit.RowGroup;
import ps.reso.instaeclipse.ui.kit.SubScreenActivity;
import ps.reso.instaeclipse.ui.kit.Ui;
import ps.reso.instaeclipse.utils.core.CommonUtils;
import ps.reso.instaeclipse.utils.core.ExportBrand;
import ps.reso.instaeclipse.utils.core.IgCompat;
import ps.reso.instaeclipse.utils.ipc.CompanionBridge;
import ps.reso.instaeclipse.utils.log.ModuleLog;
import ps.reso.instaeclipse.utils.patcher.InstallProblem;
import ps.reso.instaeclipse.utils.patcher.InstagramFile;
import ps.reso.instaeclipse.utils.patcher.InstagramSignature;
import ps.reso.instaeclipse.utils.patcher.OutdatedCopies;
import ps.reso.instaeclipse.utils.patcher.PatcherActivity;
import ps.reso.instaeclipse.utils.patcher.SessionInstaller;

/**
 * The tested Instagram: its page on APKMirror opens in the browser, and a file downloaded there
 * is checked and installed here. This app never downloads Instagram itself.
 */
public final class GetInstagramActivity extends SubScreenActivity implements SessionInstaller.Listener {

    private Row fileRow;
    private MaterialButton choose;
    private LinearProgressIndicator bar;
    private Row versionRow;
    private String tested;
    /** The file that was just checked; kept while the old Instagram is being removed. */
    private InstagramFile ready;
    private boolean waitingForRemoval;
    private final ps.reso.instaeclipse.utils.patcher.InstallPermission permission =
            new ps.reso.instaeclipse.utils.patcher.InstallPermission(this);
    private boolean busy;
    private String installing = "";

    private final ActivityResultLauncher<String[]> picker = registerForActivityResult(
            new ActivityResultContracts.OpenDocument() {
                /** Starts in Download, where browsers save; "Recent" is often empty with this filter. */
                @NonNull @Override
                public Intent createIntent(@NonNull android.content.Context context, @NonNull String[] types) {
                    return super.createIntent(context, types)
                            .addCategory(Intent.CATEGORY_OPENABLE)
                            .putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI,
                                    android.provider.DocumentsContract.buildDocumentUri(
                                            "com.android.externalstorage.documents", "primary:Download"));
                }
            }, this::picked);

    @NonNull @Override protected CharSequence title() { return getString(R.string.get_title); }

    @Override
    protected void build(@NonNull LinearLayout screen, @Nullable Bundle state) {
        tested = IgCompat.recommendedFor(installedVersion());
        RowGroup top = Ui.section(screen, getString(R.string.get_tested_with, BuildConfig.VERSION_NAME));
        versionRow = new Row(this).title(IgCompat.isAlpha(tested) ? getString(R.string.get_alpha, tested) : tested);
        versionRow.button(getString(R.string.get_apkmirror), true,
                        () -> Ui.openUrl(this, ExportBrand.apkMirrorUrl(tested)))
                .setContentDescription(getString(R.string.get_apkmirror_desc));
        top.addView(versionRow);
        fileRow = new Row(this).title(R.string.get_install_file).support(R.string.get_install_file_sub);
        fileRow.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        choose = fileRow.button(getString(R.string.ui_choose), false, this::choose);
        top.addView(fileRow);
        bar = new LinearProgressIndicator(this);
        bar.setIndeterminate(true);
        bar.setVisibility(android.view.View.GONE);
        LinearLayout.LayoutParams lp = Ui.matchWrap();
        lp.setMargins(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), 0);
        screen.addView(bar, lp);

        RowGroup after = Ui.section(screen, getString(R.string.get_after));
        after.addView(new Row(this).icon(R.drawable.m3_link).title(R.string.links_title)
                .support(R.string.get_links_sub)
                .opens(() -> startActivity(new Intent(this, DefaultLinksActivity.class))));
        after.addView(new Row(this).icon(R.drawable.m3_block).title(R.string.get_play)
                .support(R.string.get_play_sub).opens(this::playStore));
        after.addView(new Row(this).icon(R.drawable.m3_lock).title(R.string.patch_title)
                .support(R.string.home_patch_sub)
                .opens(() -> startActivity(new Intent(this, PatcherActivity.class))));
        showVersion();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (busy) SessionInstaller.ifUnanswered(this, () -> done(getString(R.string.patch_not_installed)));
        showVersion();
        if (waitingForRemoval) {
            waitingForRemoval = false;
            ps.reso.instaeclipse.utils.patcher.Removal.await(this,
                    ps.reso.instaeclipse.utils.patcher.InstagramSignature.PACKAGE, () -> {
                        showVersion();
                        if (ready != null && !busy) install(ready);
                    });
        }
    }

    @Override
    protected void onDestroy() {
        SessionInstaller.forget(this);
        if (isFinishing() && !busy) InstagramFile.clear(work());
        super.onDestroy();
    }

    private File work() {
        return new File(getCacheDir(), "get-instagram");
    }

    @Nullable
    private String installedVersion() {
        try {
            PackageInfo p = getPackageManager().getPackageInfo(InstagramSignature.PACKAGE, 0);
            return p.versionName == null ? "?" : p.versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    private long installedCode() {
        try {
            return getPackageManager().getPackageInfo(InstagramSignature.PACKAGE, 0).getLongVersionCode();
        } catch (PackageManager.NameNotFoundException e) {
            return -1;
        }
    }

    private void showVersion() {
        if (versionRow == null) return;
        String have = installedVersion();
        if (have != null) {
            versionRow.support(have.equals(tested) ? getString(R.string.get_you_have_same)
                    : getString(R.string.get_you_have, have));
            return;
        }
        versionRow.support(getString(R.string.get_none));
        // No official Instagram, but maybe a patched copy under another name.
        android.content.Context app = getApplicationContext();
        Row row = versionRow;
        new Thread(() -> {
            List<String> copies = OutdatedCopies.patched(app);
            if (copies.isEmpty()) return;
            String label = CommonUtils.getVariantLabel(copies.get(0));
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || versionRow != row || installedVersion() != null) return;
                row.support(getString(R.string.qa_get_patched_copy, label));
            });
        }, "ie-get-copies").start();
    }

    /**
     * What Android calls Instagram files: .apk has a type of its own, .apkm, .apks and .xapk have none
     * and count as plain data, or as zip when the browser said so. Hides pictures, videos and PDFs.
     */
    private static final String[] APP_FILES = {
            "application/vnd.android.package-archive", "application/octet-stream",
            "application/zip", "application/x-zip-compressed", "application/x-zip",
    };

    private void choose() {
        try {
            picker.launch(APP_FILES);
        } catch (android.content.ActivityNotFoundException e) {
            Ui.toast(this, R.string.ig_toast_no_app_to_open);
        }
    }

    private void picked(@Nullable Uri uri) {
        if (uri == null || busy) return;
        if (!ps.reso.instaeclipse.utils.core.FilePick.accepts(this, uri, ps.reso.instaeclipse.utils.core.FilePick.APP_EXTS)) {
            ps.reso.instaeclipse.utils.core.FilePick.wrongFile(this, ".apk / .apkm / .apks / .xapk");
            return;
        }
        setBusy(true);
        fileRow.support(R.string.get_checking);
        String name = nameOf(uri);
        File work = work();
        new Thread(() -> {
            InstagramFile file = null;
            int problem = 0;
            try {
                file = InstagramFile.open(getApplicationContext(), uri, name, work);
            } catch (InstagramFile.Refused e) {
                problem = e.message;
            } catch (IOException | RuntimeException e) {
                ModuleLog.line("[install] could not read the picked file", e);
                problem = R.string.get_err_space;
            }
            InstagramFile ok = file;
            int message = problem;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (ok == null) {
                    InstagramFile.clear(work);
                    setBusy(false);
                    fileRow.support(message);
                } else {
                    setBusy(false);
                    fileRow.support(R.string.install_allow_title);
                    permission.then(() -> checkAndInstall(ok));
                }
            });
        }, "ie-get-check").start();
    }

    private void checkAndInstall(InstagramFile ok) {
        if (installedVersion() != null && !CompanionBridge.isOfficialHostSigner(this)) {
            askToRemove(ok, R.string.get_remove_body);
        } else if (installedCode() > ok.versionCode) {
            askToRemove(ok, R.string.get_remove_newer);
        } else {
            install(ok);
        }
    }

    /** Android won't replace an app with another signature, nor a newer version with an older one. */
    private void askToRemove(InstagramFile file, int why) {
        setBusy(false);
        ready = file;
        fileRow.support(R.string.get_remove_title);
        GlassDialogs.builder(this).setTitle(R.string.get_remove_title).setMessage(why)
                .setPositiveButton(R.string.get_remove, (d, w) -> {
                    waitingForRemoval = true;
                    Ui.start(this, new Intent(Intent.ACTION_DELETE,
                            Uri.parse("package:" + InstagramSignature.PACKAGE)));
                })
                .setNegativeButton(R.string.ui_cancel, null).show();
    }

    private void install(InstagramFile file) {
        ready = null;
        installing = file.version;
        setBusy(true);
        new Thread(() -> {
            try {
                if (SessionInstaller.install(this, file.apks, this)) {
                    runOnUiThread(() -> fileRow.support(R.string.get_confirm));
                }
            } catch (IOException | RuntimeException e) {
                ModuleLog.line("[install] could not hand Instagram to Android", e);
                runOnUiThread(() -> done(getString(R.string.get_err_space)));
            }
            // Android has its own copy once the session is closed.
            InstagramFile.clear(work());
        }, "ie-get-install").start();
    }

    @Override
    public void onProgress(int percent) {
        runOnUiThread(() -> {
            bar.setIndeterminate(false);
            bar.setProgressCompat(percent, true);
            fileRow.support(getString(R.string.get_installing, installing, percent));
        });
    }

    @Override
    public void onResult(@Nullable InstallProblem problem) {
        done(problem == null ? null : problem.text(this));
    }

    private void done(@Nullable String message) {
        if (isFinishing() || isDestroyed()) return;
        setBusy(false);
        showVersion();
        fileRow.support(message == null ? getString(R.string.get_done, installing) : message);
    }

    private void setBusy(boolean on) {
        busy = on;
        choose.setEnabled(!on);
        bar.setVisibility(android.view.View.GONE);
        bar.setIndeterminate(true);
        bar.setVisibility(on ? android.view.View.VISIBLE : android.view.View.GONE);
        if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private void playStore() {
        GlassDialogs.builder(this).setTitle(R.string.get_play_how_title).setMessage(R.string.get_play_how)
                .setPositiveButton(R.string.ui_open, (d, w) -> {
                    Intent store = new Intent(Intent.ACTION_VIEW,
                            Uri.parse("market://details?id=" + InstagramSignature.PACKAGE))
                            .setPackage("com.android.vending");
                    Ui.start(this, store);
                })
                .setNegativeButton(R.string.ui_cancel, null).show();
    }

    @Nullable
    private String nameOf(Uri uri) {
        try (android.database.Cursor c = getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (RuntimeException ignored) { }
        return uri.getLastPathSegment();
    }
}
