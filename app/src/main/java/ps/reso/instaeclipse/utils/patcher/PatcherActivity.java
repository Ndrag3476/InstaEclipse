package ps.reso.instaeclipse.utils.patcher;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.documentfile.provider.DocumentFile;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.ui.glass.GlassDialogs;
import ps.reso.instaeclipse.ui.kit.Row;
import ps.reso.instaeclipse.ui.kit.RowGroup;
import ps.reso.instaeclipse.ui.kit.SubScreenActivity;
import ps.reso.instaeclipse.ui.kit.Ui;
import ps.reso.instaeclipse.ui.screens.DefaultLinksActivity;
import ps.reso.instaeclipse.ui.screens.GetInstagramActivity;
import ps.reso.instaeclipse.utils.ipc.CloneTrust;
import ps.reso.instaeclipse.utils.links.AppLinks;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Builds InstaEclipse into the Instagram file the user picks and installs the result, for phones
 * without root. Installing starts with a tap here; Android asks too unless root or Shizuku is on.
 * An Instagram that can't be updated is only removed after a warning and Android's own question.
 */
public final class PatcherActivity extends SubScreenActivity implements SessionInstaller.Listener {
    private static final String STATE_SOURCE_URI = "patcher_source_uri";
    private static final String STATE_SOURCE_NAME = "patcher_source_name";
    private static final String STATE_OUTPUT_URI = "patcher_output_uri";
    private static final String STATE_PATCHED_PATH = "patcher_patched_path";
    private static final String STATE_PATCHED_PKG = "patcher_patched_pkg";
    private static final String STATE_PATCHED_CODE = "patcher_patched_code";
    private static final String STATE_FROM_PHONE = "patcher_from_phone";
    /** Starts with the Instagram on this phone picked. */
    public static final String EXTRA_USE_INSTALLED = "use_installed";
    /** With {@link #EXTRA_USE_INSTALLED}: the copy to patch again, when it isn't the one that opens links. */
    public static final String EXTRA_PACKAGE = "package";
    private static final String PREFS = "instaeclipse_patcher";
    private static final String KEY_BACKED_UP = "keyBackedUp";

    private Row fileRow, phoneRow, keepRow, problemRow, saveRow, allowRow, keyRow, restoreRow;
    private MaterialButton pickButton, phoneButton, goButton, problemButton, saveButton, keyButton, restoreButton;
    private LinearProgressIndicator bar;
    private TextView steps;

    private Uri sourceUri;
    private String sourceName;
    private Uri outputFolder;
    private File patchedApk;
    private String patchedPackage;
    private long patchedCode;
    /** The Instagram on this phone; null until it was read. */
    @Nullable private InstalledInstagram phone;
    private boolean phoneUsable;
    /** Patch the installed one instead of a picked file. */
    private boolean fromPhone;
    private boolean wasPatched;
    private boolean saving;
    @Nullable private String keySha;
    private boolean keyBroken;
    @Nullable private char[] keyPassword;
    private ApkPatchWorker worker;
    private boolean installing;
    private boolean waitingForRemoval;
    private boolean installed;
    /** Finished steps, then the current one on the last line. */
    private final List<String> log = new ArrayList<>();

    private final ActivityResultLauncher<String[]> sourcePicker = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri == null) return;
                if (!ps.reso.instaeclipse.utils.core.FilePick.accepts(this, uri, ps.reso.instaeclipse.utils.core.FilePick.APP_EXTS)) {
                    ps.reso.instaeclipse.utils.core.FilePick.wrongFile(this, ".apk / .apkm / .apks / .xapk");
                    return;
                }
                sourceUri = uri;
                sourceName = nameOf(uri);
                fromPhone = false;
                forgetPatched();
            });

    private final InstallPermission permission = new InstallPermission(this);

    private final ActivityResultLauncher<String> copySaver = registerForActivityResult(
            new ActivityResultContracts.CreateDocument("application/octet-stream"), this::saveCopy);

    private final ActivityResultLauncher<String> keySaver = registerForActivityResult(
            new ActivityResultContracts.CreateDocument("application/x-pkcs12"), this::writeKey);

    private final ActivityResultLauncher<String[]> keyPicker = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null && !ps.reso.instaeclipse.utils.core.FilePick.accepts(this, uri, ps.reso.instaeclipse.utils.core.FilePick.KEY_EXTS)) {
                    ps.reso.instaeclipse.utils.core.FilePick.wrongFile(this, ".p12");
                    return;
                }
                if (uri != null) askPassword(R.string.key_restore, R.string.key_password_old, 1, pw -> readKey(uri, pw));
            });

    private final ActivityResultLauncher<Uri> folderPicker = registerForActivityResult(
            new ActivityResultContracts.OpenDocumentTree(), uri -> {
                if (uri != null) {
                    try {
                        getContentResolver().takePersistableUriPermission(uri,
                                Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                    } catch (RuntimeException ignored) { }
                    outputFolder = uri;
                }
                refresh();
            });

    private final ApkPatchWorker.Listener patching = new ApkPatchWorker.Listener() {
        @Override public void onProgress(int statusRes, float fraction) {
            showBar(fraction < 0 ? -1 : Math.round(Math.min(1f, fraction) * 100));
            // A bundle goes through the same steps for every part; say each one once.
            String line = getString(statusRes);
            if (!log.contains(line)) step(line);
        }

        @Override public void onSuccess(File apk, String packageName, String versionName, long versionCode,
                                        boolean saved) {
            patchedApk = apk;
            patchedPackage = packageName;
            patchedCode = versionCode;
            worker = null;
            step(getString(R.string.patch_ready, versionName));
            if (!saved) step(getString(R.string.patch_not_saved));
            readPhone(null);
            refresh();
            // With a folder chosen, the file is in it; installing is then the user's next tap.
            if (outputFolder == null) installPatched();
        }

        @Override public void onFailure(int statusRes, String detail) {
            worker = null;
            step(getString(R.string.patch_stopped));
            boolean space = statusRes == R.string.patcher_err_space;
            problem(R.string.patch_stopped, space ? getString(statusRes, detail)
                            : detail == null || detail.isEmpty() ? getString(statusRes)
                            : getString(R.string.patcher_status_failed_detail, getString(statusRes), detail),
                    space ? InstallProblem.Next.FREE_SPACE
                            : statusRes == R.string.patcher_status_failed
                            || statusRes == R.string.patcher_status_verify_failed ? InstallProblem.Next.TRY_AGAIN
                            : statusRes == R.string.patcher_status_module_missing ? InstallProblem.Next.NONE
                            : InstallProblem.Next.OTHER_FILE);
            refresh();
        }

        @Override public void onMod(String packageName, String signer) {
            worker = null;
            step(getString(R.string.patch_stopped));
            refresh();
            GlassDialogs.builder(PatcherActivity.this).setTitle(R.string.patch_mod_title)
                    .setMessage(getString(R.string.patch_mod, packageName, CloneTrust.pretty(signer)))
                    .setPositiveButton(R.string.patch_mod_ok, (d, w) -> startPatching(signer))
                    .setNegativeButton(R.string.ui_cancel, null).show();
        }

        @Override public void onCancelled() {
            worker = null;
            step(getString(R.string.patcher_status_cancelled));
            refresh();
        }
    };

    @NonNull @Override protected CharSequence title() { return getString(R.string.patch_title); }

    @Override protected CharSequence note() { return getString(R.string.patch_note); }

    @Override
    protected void build(@NonNull LinearLayout screen, @Nullable Bundle state) {
        if (state != null) restore(state);

        RowGroup top = Ui.section(screen, null);
        fileRow = new Row(this).title(R.string.patch_file);
        pickButton = fileRow.button("", false, this::pickFile);
        top.addView(fileRow);
        phoneRow = new Row(this).title(R.string.patch_use_phone);
        phoneButton = phoneRow.button(getString(R.string.patch_use), false, () -> {
            fromPhone = true;
            forgetPatched();
        });
        phoneRow.setVisibility(View.GONE);
        top.addView(phoneRow);
        Row get = new Row(this).title(R.string.patch_no_file).support(R.string.patch_no_file_sub);
        get.button(getString(R.string.patch_get), false,
                () -> startActivity(new Intent(this, GetInstagramActivity.class)));
        top.addView(get);
        keepRow = new Row(this).title(R.string.patch_keep).toggle(outputFolder != null, on -> {
            if (!on) {
                outputFolder = null;
                refresh();
            } else {
                try {
                    folderPicker.launch(null);
                } catch (android.content.ActivityNotFoundException e) {
                    Ui.toast(this, R.string.ig_toast_no_app_to_open);
                    refresh();
                }
            }
        });
        top.addView(keepRow);

        // Read before patching: what changes the first time (sign-in, links).
        RowGroup before = Ui.section(screen, getString(R.string.patch_before));
        Ui.note(before, getString(R.string.patch_before_body));
        before.addView(new Row(this).title(R.string.links_title)
                .opens(() -> startActivity(new Intent(this, DefaultLinksActivity.class))));

        goButton = Ui.mainAction(screen, "", this::go);

        RowGroup progress = Ui.section(screen, getString(R.string.patch_progress));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 16);
        box.setPadding(p, p, p, p);
        bar = new LinearProgressIndicator(this);
        bar.setVisibility(View.GONE);
        LinearLayout.LayoutParams blp = Ui.matchWrap();
        blp.bottomMargin = Ui.dp(this, 12);
        box.addView(bar, blp);
        steps = Ui.text(this, R.style.TextAppearance_IE_M3_Note, "");
        steps.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        box.addView(steps, Ui.matchWrap());
        progress.addView(box, Ui.matchWrap());
        problemRow = new Row(this);
        problemRow.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        problemButton = problemRow.button("", true, () -> { });
        problemRow.setVisibility(View.GONE);
        progress.addView(problemRow);
        saveRow = new Row(this).title(R.string.patch_save_copy);
        saveButton = saveRow.button(getString(R.string.patch_save), false, () -> {
            if (patchedApk != null) launch(copySaver, patchedApk.getName());
        });
        progress.addView(saveRow);
        allowRow = new Row(this).title(R.string.patch_allow).support(R.string.patch_allow_sub);
        allowRow.button(getString(R.string.patch_allow_button), true, this::allow);
        progress.addView(allowRow);

        RowGroup keys = Ui.section(screen, getString(R.string.key_section));
        keyRow = new Row(this).title(R.string.key_title);
        keyButton = keyRow.button(getString(R.string.key_back_up), false, () ->
                askPassword(R.string.key_title, R.string.key_password_new, PatchKey.MIN_PASSWORD, pw -> {
                    keyPassword = pw;
                    launch(keySaver, "InstaEclipse-key.p12");
                }));
        keys.addView(keyRow);
        restoreRow = new Row(this).title(R.string.key_restore).support(R.string.key_restore_sub);
        restoreButton = restoreRow.button(getString(R.string.ui_choose), false,
                () -> launch(keyPicker, ps.reso.instaeclipse.utils.core.FilePick.KEY_MIMES));
        keys.addView(restoreRow);

        if (state == null) fromPhone = getIntent().getBooleanExtra(EXTRA_USE_INSTALLED, false);
        if (patchedApk != null) say(getString(R.string.patch_ready_earlier));
        refresh();
    }

    private void restore(Bundle state) {
        String uri = state.getString(STATE_SOURCE_URI);
        sourceUri = uri == null ? null : Uri.parse(uri);
        sourceName = state.getString(STATE_SOURCE_NAME);
        String out = state.getString(STATE_OUTPUT_URI);
        outputFolder = out == null ? null : Uri.parse(out);
        String path = state.getString(STATE_PATCHED_PATH);
        patchedApk = path == null ? null : new File(path);
        if (patchedApk != null && !patchedApk.isFile()) patchedApk = null;
        patchedPackage = state.getString(STATE_PATCHED_PKG);
        patchedCode = state.getLong(STATE_PATCHED_CODE);
        fromPhone = state.getBoolean(STATE_FROM_PHONE);
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        out.putString(STATE_SOURCE_URI, sourceUri == null ? null : sourceUri.toString());
        out.putString(STATE_SOURCE_NAME, sourceName);
        out.putString(STATE_OUTPUT_URI, outputFolder == null ? null : outputFolder.toString());
        out.putString(STATE_PATCHED_PATH, patchedApk == null ? null : patchedApk.getAbsolutePath());
        out.putString(STATE_PATCHED_PKG, patchedPackage);
        out.putLong(STATE_PATCHED_CODE, patchedCode);
        out.putBoolean(STATE_FROM_PHONE, fromPhone);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
        boolean removed = waitingForRemoval;
        waitingForRemoval = false;
        readPhone(null);
        if (installing) {
            SessionInstaller.ifUnanswered(this, () -> {
                if (isFinishing() || isDestroyed()) return;
                installing = false;
                step(getString(R.string.patch_not_installed));
                refresh();
            });
        }
        // The button may have been used meanwhile, so never start a second install.
        if (removed) Removal.await(this, patchedPackage, () -> { if (!installing && !installed) installPatched(); });
    }

    /** Reads the installed Instagram and the signing key off the main thread, then redraws. */
    private void readPhone(@Nullable Runnable then) {
        android.content.Context app = getApplicationContext();
        String patched = patchedPackage;
        String asked = getIntent().getStringExtra(EXTRA_PACKAGE);
        String requested = asked != null && ps.reso.instaeclipse.utils.core.CommonUtils.SUPPORTED_PACKAGES.contains(asked) ? asked : null;
        new Thread(() -> {
            String pkg = patched != null ? patched : requested != null ? requested : AppLinks.instagram(app);
            InstalledInstagram ig = InstalledInstagram.read(app, pkg == null ? InstagramSignature.PACKAGE : pkg);
            boolean usable = InstalledInstagram.usable(app, ig);
            String sha = null;
            boolean broken = false;
            try {
                PatchKey key = PatchKey.load(InstalledInstagram.keyDir(app));
                if (key != null) sha = key.sha256();
            } catch (IOException e) {
                broken = true;
            }
            String mine = sha;
            boolean bad = broken;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                phone = ig;
                phoneUsable = usable;
                keySha = mine;
                keyBroken = bad;
                if (fromPhone && !usable) fromPhone = false;
                refresh();
                if (then != null) then.run();
            });
        }, "ie-patch-phone").start();
    }

    private void forgetPatched() {
        patchedApk = null;
        patchedPackage = null;
        installed = false;
        noProblem();
        say(null);
        refresh();
    }

    private void pickFile() {
        launch(sourcePicker, ps.reso.instaeclipse.utils.core.FilePick.APP_MIMES);
    }

    private <T> void launch(ActivityResultLauncher<T> launcher, T input) {
        try {
            launcher.launch(input);
        } catch (android.content.ActivityNotFoundException e) {
            Ui.toast(this, R.string.ig_toast_no_app_to_open);
        }
    }

    @Override
    protected void onDestroy() {
        SessionInstaller.forget(this);
        if (worker != null) worker.shutdown();
        worker = null;
        super.onDestroy();
    }

    // ------------------------------------------------------------------ steps

    private void go() {
        if (worker != null) {
            worker.cancel();
            step(getString(R.string.patcher_status_cancelling));
            goButton.setEnabled(false);
        } else if (installed) {
            Intent launch = getPackageManager().getLaunchIntentForPackage(patchedPackage);
            if (launch != null) Ui.start(this, launch);
        } else if (patchedApk != null) {
            installPatched();
        } else if (sourceUri != null || fromPhone) {
            startPatching(null);
        }
    }

    /** @param allowed signer of a mod the user accepted after the warning, else null */
    private void startPatching(@Nullable String allowed) {
        if (worker != null || isFinishing()) return;
        patchedPackage = null;
        installed = false;
        noProblem();
        say(getString(R.string.patcher_status_copying));
        worker = new ApkPatchWorker(this, patching).allow(allowed);
        refresh();
        showBar(-1);
        if (fromPhone && phone != null) worker.startInstalled(phone.pkg, phone.version, outputFolder);
        else worker.start(sourceUri, sourceName, outputFolder);
    }

    private void installPatched() {
        if (patchedApk == null || !patchedApk.isFile()) {
            patchedApk = null;
            say(getString(R.string.patcher_err_no_output));
            refresh();
            return;
        }
        noProblem();
        permission.then(this::checkAndInstall);
    }

    private void checkAndInstall() {
        // Read again: the user may have changed something since the screen opened.
        readPhone(() -> {
            InstalledInstagram.Fit fit = phone.fit(patchedCode);
            if (fit == InstalledInstagram.Fit.OK) install();
            else askToRemove(fit == InstalledInstagram.Fit.NEWER ? R.string.get_remove_newer
                    : phone.maker == InstalledInstagram.Maker.META ? R.string.patch_remove_body
                    : R.string.patch_remove_other);
        });
    }

    /** Android won't replace it, and only the user may remove it: here first, then Android asks again. */
    private void askToRemove(int why) {
        GlassDialogs.builder(this).setTitle(R.string.get_remove_title).setMessage(why)
                .setPositiveButton(R.string.get_remove, (d, w) -> {
                    waitingForRemoval = true;
                    Ui.start(this, new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + patchedPackage)));
                })
                .setNegativeButton(R.string.ui_cancel, null).show();
    }

    private void install() {
        if (patchedApk == null || installing) return;
        installing = true;
        wasPatched = phone != null && phone.patched();
        step(getString(R.string.patch_installing_now));
        refresh();
        showBar(-1);
        File source = patchedApk;
        File parts = new File(getCacheDir(), "patcher-install");
        new Thread(() -> {
            try {
                if (SessionInstaller.install(this, unpack(source, parts), this)) {
                    runOnUiThread(() -> { if (installing) step(getString(R.string.patch_confirm)); });
                }
            } catch (IOException | RuntimeException e) {
                ModuleLog.line("[patcher] could not hand the patched Instagram to Android", e);
                runOnUiThread(() -> onResult(new InstallProblem(InstallProblem.Kind.NO_SPACE, e.getMessage())));
            }
            InstagramFile.clear(parts);
        }, "ie-patch-install").start();
    }

    /** A patched bundle is installed as its parts; a single apk as it is. */
    private static List<File> unpack(File patched, File parts) throws IOException {
        if (!PatchTargetValidator.isBundleFileName(patched.getName())) return Collections.singletonList(patched);
        InstagramFile.clear(parts);
        if (!parts.isDirectory() && !parts.mkdirs()) throw new IOException("no work folder");
        List<File> out = new ArrayList<>();
        Set<String> used = new HashSet<>();
        List<String> entries = PatchInputInspector.bundleApkEntries(PatchInputInspector.entryNames(patched));
        String base = PatchInputInspector.pickBaseEntry(entries);
        for (String entry : InstagramFile.entriesFor(entries, base, android.os.Build.SUPPORTED_ABIS)) {
            File part = new File(parts, PatchInputInspector.stagedPatcherFileName(entry, entry.equals(base), used));
            PatchInputInspector.extractEntry(patched, entry, part);
            out.add(part);
        }
        return out;
    }

    @Override
    public void onProgress(int percent) {
        runOnUiThread(() -> {
            showBar(percent);
            step(getString(R.string.patch_installing, percent));
        });
    }

    @Override
    public void onResult(@Nullable InstallProblem problem) {
        if (isFinishing() || isDestroyed()) return;
        installing = false;
        installed = problem == null;
        if (problem == null) {
            step(getString(wasPatched ? R.string.patch_updated : R.string.patch_installed));
        } else {
            step(getString(R.string.patch_not_installed));
            problem(R.string.patch_not_installed, problem.text(this), problem.kind.next);
        }
        readPhone(() -> {
            // Only this phone has the key it is signed with, so there is nothing to ask.
            if (installed && phone.maker == InstalledInstagram.Maker.THIS_PHONE
                    && CloneTrust.trust(this, phone.pkg)) refresh();
        });
        refresh();
    }

    /** What went wrong, and one button for what to do about it. */
    private void problem(int title, String text, InstallProblem.Next next) {
        problemRow.title(title).support(text);
        problemRow.setVisibility(View.VISIBLE);
        problemButton.setVisibility(next == InstallProblem.Next.NONE ? View.GONE : View.VISIBLE);
        switch (next) {
            case REMOVE_OLD:
                problemButton.setText(R.string.get_remove);
                problemButton.setOnClickListener(v -> askToRemove(phone != null
                        && phone.fit(patchedCode) == InstalledInstagram.Fit.NEWER ? R.string.get_remove_newer
                        : phone != null && phone.maker == InstalledInstagram.Maker.META ? R.string.patch_remove_body
                        : R.string.patch_remove_other));
                break;
            case OTHER_FILE:
                problemButton.setText(R.string.patch_next_file);
                problemButton.setOnClickListener(v -> pickFile());
                break;
            case FREE_SPACE:
                problemButton.setText(R.string.patch_next_space);
                problemButton.setOnClickListener(v -> Ui.start(this,
                        new Intent(android.provider.Settings.ACTION_INTERNAL_STORAGE_SETTINGS)));
                break;
            default:
                problemButton.setText(R.string.ui_try_again);
                problemButton.setOnClickListener(v -> go());
        }
    }

    private void noProblem() {
        if (problemRow != null) problemRow.setVisibility(View.GONE);
    }

    // ------------------------------------------------------------------ saving

    private void saveCopy(@Nullable Uri to) {
        File from = patchedApk;
        if (to == null || from == null) return;
        saving = true;
        refresh();
        new Thread(() -> {
            boolean ok = false;
            try (java.io.InputStream in = new java.io.FileInputStream(from);
                 java.io.OutputStream out = getContentResolver().openOutputStream(to)) {
                PatchInputInspector.copyStream(in, out);
                ok = true;
            } catch (IOException | RuntimeException e) {
                ModuleLog.line("[patcher] could not save a copy", e);
            }
            boolean done = ok;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                saving = false;
                step(getString(done ? R.string.patch_saved : R.string.get_err_space));
                refresh();
            });
        }, "ie-patch-save").start();
    }

    private interface OnPassword { void use(char[] password); }

    private void askPassword(int title, int message, int shortest, OnPassword then) {
        TextInputLayout field = new TextInputLayout(this);
        field.setHint(getString(R.string.key_password));
        field.setEndIconMode(TextInputLayout.END_ICON_PASSWORD_TOGGLE);
        TextInputEditText text = new TextInputEditText(field.getContext());
        text.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        field.addView(text);
        android.widget.FrameLayout box = new android.widget.FrameLayout(this);
        int side = Ui.dp(this, 24);
        box.setPadding(side, Ui.dp(this, 8), side, 0);
        box.addView(field);
        androidx.appcompat.app.AlertDialog dialog = GlassDialogs.builder(this).setTitle(title).setMessage(message)
                .setView(box).setPositiveButton(android.R.string.ok, null)
                .setNegativeButton(R.string.ui_cancel, null).show();
        // Set here so a short password keeps the dialog open.
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
            CharSequence typed = text.getText() == null ? "" : text.getText();
            if (typed.length() < shortest) {
                field.setError(getString(R.string.key_password_short, shortest));
                return;
            }
            char[] password = new char[typed.length()];
            for (int i = 0; i < password.length; i++) password[i] = typed.charAt(i);
            dialog.dismiss();
            then.use(password);
        });
    }

    private void writeKey(@Nullable Uri to) {
        char[] password = keyPassword;
        keyPassword = null;
        if (to == null || password == null) return;
        new Thread(() -> {
            boolean ok = false;
            try (java.io.OutputStream out = getContentResolver().openOutputStream(to)) {
                PatchKey key = PatchKey.load(InstalledInstagram.keyDir(this));
                key.write(out, password);
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_BACKED_UP, key.sha256()).apply();
                ok = true;
            } catch (IOException | RuntimeException e) {
                ModuleLog.line("[patcher] could not back up the key", e);
            }
            boolean done = ok;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                Ui.toast(this, done ? R.string.key_saved : R.string.key_failed);
                refresh();
            });
        }, "ie-key-save").start();
    }

    private void readKey(Uri from, char[] password) {
        new Thread(() -> {
            PatchKey key = null;
            try (java.io.InputStream in = getContentResolver().openInputStream(from)) {
                key = PatchKey.read(in, password);
                if (PatchKey.SHARED_SHA256.equals(key.sha256())) throw new IOException("this key is public");
            } catch (IOException | RuntimeException e) {
                ModuleLog.line("[patcher] could not read the key backup", e);
            }
            PatchKey read = key;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (read == null) {
                    Ui.toast(this, R.string.key_wrong);
                } else if (phone != null && phone.maker == InstalledInstagram.Maker.THIS_PHONE
                        && !read.sha256().equals(keySha)) {
                    GlassDialogs.builder(this).setTitle(R.string.key_replace_title).setMessage(R.string.key_replace)
                            .setPositiveButton(R.string.key_replace_ok, (d, w) -> useKey(read))
                            .setNegativeButton(R.string.ui_cancel, null).show();
                } else {
                    useKey(read);
                }
            });
        }, "ie-key-read").start();
    }

    private void useKey(PatchKey key) {
        try {
            key.save(InstalledInstagram.keyDir(this));
        } catch (IOException e) {
            ModuleLog.line("[patcher] could not keep the restored key", e);
            Ui.toast(this, R.string.key_failed);
            return;
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_BACKED_UP, key.sha256()).apply();
        Ui.toast(this, R.string.key_restored);
        // Anything patched before carries the other key.
        if (!key.sha256().equals(keySha)) forgetPatched();
        readPhone(null);
    }

    private void allow() {
        if (patchedPackage == null) return;
        step(getString(CloneTrust.trust(this, patchedPackage)
                ? R.string.patcher_trust_done : R.string.patcher_trust_failed));
        refresh();
    }

    // ------------------------------------------------------------------ view

    /** Starts the list of steps over; null empties it. */
    private void say(@Nullable String line) {
        log.clear();
        if (line != null) log.add(line);
        showSteps();
    }

    /** Adds a step, or updates the last one when only its percentage moved. */
    private void step(String line) {
        String last = log.isEmpty() ? "" : log.get(log.size() - 1);
        if (last.equals(line)) return;
        if (!last.isEmpty() && last.replaceAll("\\d+", "").equals(line.replaceAll("\\d+", ""))) {
            log.set(log.size() - 1, line);
        } else {
            log.add(line);
        }
        showSteps();
    }

    private void showSteps() {
        if (steps == null) return;
        steps.setText(log.isEmpty() ? getString(R.string.patch_idle) : String.join("\n", log));
    }

    private void showBar(int percent) {
        if (percent < 0 != bar.isIndeterminate()) {
            // The indicator refuses to change mode while it is shown.
            bar.setVisibility(View.GONE);
            bar.setIndeterminate(percent < 0);
        }
        if (percent >= 0) bar.setProgressCompat(percent, true);
        bar.setVisibility(View.VISIBLE);
    }

    private void refresh() {
        if (fileRow == null) return;
        boolean running = worker != null, busy = running || installing;
        fileRow.support(fromPhone && phone != null ? getString(R.string.patch_file_phone, phone.version)
                : sourceUri == null ? getString(phone != null && phone.maker == InstalledInstagram.Maker.SHARED_KEY
                ? R.string.patch_old_key : R.string.patch_file_none)
                : sourceName == null ? sourceUri.getLastPathSegment() : sourceName);
        pickButton.setText(sourceUri == null ? R.string.ui_choose : R.string.ui_change);
        pickButton.setEnabled(!busy);
        phoneRow.setVisibility(phoneUsable && !fromPhone ? View.VISIBLE : View.GONE);
        if (phone != null) {
            phoneRow.support(getString(phone.maker == InstalledInstagram.Maker.META
                    ? R.string.patch_use_phone_meta : R.string.patch_use_phone_again, phone.version));
        }
        phoneButton.setEnabled(!busy);
        saveRow.setVisibility(patchedApk != null && !running ? View.VISIBLE : View.GONE);
        if (patchedApk != null) {
            saveRow.support(getString(R.string.patch_save_copy_sub,
                    android.text.format.Formatter.formatShortFileSize(this, patchedApk.length())));
        }
        saveButton.setEnabled(!busy && !saving);
        keyRow.support(keyBroken ? R.string.key_broken : keySha == null ? R.string.key_none
                : keySha.equals(getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_BACKED_UP, null))
                ? R.string.key_saved : R.string.key_not_saved);
        keyButton.setEnabled(keySha != null && !busy);
        restoreButton.setEnabled(!busy);
        keepRow.setChecked(outputFolder != null);
        keepRow.setEnabled(!busy);
        String folder = folderName();
        keepRow.support(folder == null ? null : getString(R.string.patch_keep_in, folder));
        goButton.setText(running ? R.string.patch_cancel
                : installed ? R.string.home_open_instagram
                : patchedApk != null ? R.string.patch_install_again
                : outputFolder != null ? R.string.patch_only : R.string.patch_go);
        goButton.setEnabled(!installing && !saving && (running || sourceUri != null || patchedApk != null
                || fromPhone && phone != null));
        if (!busy) bar.setVisibility(View.GONE);
        allowRow.setVisibility(!busy && patchedPackage != null && !CloneTrust.hasSharedKey(this, patchedPackage)
                && CloneTrust.installedClones(this).contains(patchedPackage)
                && !CloneTrust.isTrusted(this, patchedPackage) ? View.VISIBLE : View.GONE);
        if (busy) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        showSteps();
    }

    @Nullable
    private String folderName() {
        if (outputFolder == null) return null;
        try {
            DocumentFile doc = DocumentFile.fromTreeUri(this, outputFolder);
            return doc == null ? null : doc.getName();
        } catch (RuntimeException e) {
            return null;
        }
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
