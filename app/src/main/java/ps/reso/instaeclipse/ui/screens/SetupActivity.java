package ps.reso.instaeclipse.ui.screens;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.ui.glass.GlassDialogs;
import ps.reso.instaeclipse.ui.kit.Row;
import ps.reso.instaeclipse.ui.kit.RowGroup;
import ps.reso.instaeclipse.ui.kit.SubScreenActivity;
import ps.reso.instaeclipse.ui.kit.Ui;
import ps.reso.instaeclipse.utils.core.CommonUtils;
import ps.reso.instaeclipse.utils.core.RemotePrefsMirror;
import ps.reso.instaeclipse.utils.links.AppLinks;
import ps.reso.instaeclipse.utils.links.ShizukuShell;
import ps.reso.instaeclipse.utils.patcher.InstallWay;
import ps.reso.instaeclipse.utils.patcher.InstalledInstagram;
import ps.reso.instaeclipse.utils.patcher.PatcherActivity;
import ps.reso.instaeclipse.utils.patcher.SetupAdvice;
import ps.reso.instaeclipse.utils.root.RootAccess;
import ps.reso.instaeclipse.utils.root.RootStatus;

/** Looks at the phone, recommends one way to get InstaEclipse running, and lists the others. */
public final class SetupActivity extends SubScreenActivity {
    private static final String VECTOR = "https://github.com/JingMatrix/LSPosed/releases/latest";

    @Nullable private InstalledInstagram instagram;
    @Nullable private SetupAdvice advice;
    private boolean hasSu;

    @NonNull @Override protected CharSequence title() { return getString(R.string.setup_title); }

    @Override
    protected void build(@NonNull LinearLayout screen, @Nullable Bundle state) {
        RowGroup top = Ui.section(screen, getString(R.string.setup_for_you));
        if (instagram == null || advice == null) {
            top.addView(new Row(this).title(R.string.setup_checking));
            return;
        }
        recommend(top);

        RowGroup phone = Ui.section(screen, getString(R.string.setup_phone));
        phone.addView(new Row(this).title(R.string.setup_instagram).support(instagramText()));
        phone.addView(rootRow());
        phone.addView(shizukuRow());

        RowGroup other = Ui.section(screen, getString(R.string.setup_other));
        boolean again = advice == SetupAdvice.PATCH_AGAIN || advice == SetupAdvice.NEW_KEY;
        if (advice == SetupAdvice.PATCH || advice == SetupAdvice.PATCHED || again) {
            other.addView(new Row(this).title(R.string.setup_framework_other).support(R.string.setup_framework_other_sub)
                    .opens(() -> Ui.openUrl(this, VECTOR)));
        }
        if (advice != SetupAdvice.PATCH && !again) {
            other.addView(new Row(this).title(R.string.setup_patch).support(R.string.setup_patch_other_sub)
                    .opens(() -> patch(false)));
        }
        if (advice != SetupAdvice.GET_INSTAGRAM) {
            other.addView(new Row(this).title(R.string.get_title).support(R.string.home_get_sub)
                    .opens(this::getInstagram));
        }
    }

    private void recommend(RowGroup top) {
        Row row = new Row(this);
        switch (advice) {
            case READY: row.title(R.string.setup_ready).support(R.string.setup_ready_sub); break;
            case PATCHED: row.title(R.string.setup_patched).support(R.string.setup_patched_sub); break;
            case GET_INSTAGRAM:
                row.title(R.string.setup_get).support(R.string.setup_get_sub)
                        .button(getString(R.string.setup_start), true, this::getInstagram);
                break;
            case USE_FRAMEWORK:
                row.title(R.string.setup_framework).support(R.string.setup_framework_sub)
                        .button(getString(R.string.setup_framework_get), false, () -> Ui.openUrl(this, VECTOR));
                break;
            case NEW_KEY:
                row.title(R.string.setup_new_key).support(R.string.setup_new_key_sub)
                        .button(getString(R.string.setup_start), true, () -> patch(true));
                break;
            case PATCH_AGAIN:
                row.title(R.string.setup_again).support(R.string.setup_again_sub)
                        .button(getString(R.string.setup_start), true, () -> patch(true));
                break;
            default:
                row.title(R.string.setup_patch).support(R.string.setup_patch_sub)
                        .button(getString(R.string.setup_start), true, () -> patch(false));
        }
        top.addView(row);
    }

    private String instagramText() {
        switch (instagram.maker) {
            case NONE: return getString(R.string.get_none);
            case META: return getString(R.string.setup_by_meta, instagram.version);
            case OTHER: return getString(R.string.setup_by_other, instagram.version);
            default: return getString(R.string.setup_by_us, instagram.version);
        }
    }

    private Row rootRow() {
        Row row = new Row(this).title(R.string.setup_root);
        if (InstallWay.now(this) == InstallWay.ROOT) return row.support(R.string.setup_root_on);
        if (!hasSu) return row.support(R.string.setup_root_none);
        row.support(R.string.setup_root_off).button(getString(R.string.setup_root_use), false, this::askRoot);
        return row;
    }

    private Row shizukuRow() {
        Row row = new Row(this).title(R.string.links_shizuku);
        if (ShizukuShell.allowed()) {
            return row.support(InstallWay.now(this) == InstallWay.ROOT
                    ? R.string.setup_shizuku_spare : R.string.setup_shizuku_on);
        }
        if (ShizukuShell.running()) {
            row.support(R.string.setup_shizuku_ask).button(getString(R.string.setup_allow), false, () ->
                    ShizukuShell.ask(ok -> runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        if (!ok) Ui.toast(this, R.string.links_shizuku_denied);
                        rebuild();
                    })));
        } else if (ShizukuShell.installed(this)) {
            row.support(R.string.setup_shizuku_stopped).button(getString(R.string.ui_open), false, () -> {
                Intent open = AppLinks.openShizuku(this);
                if (open != null) Ui.start(this, open);
            });
        } else {
            row.support(R.string.setup_shizuku_none);
        }
        return row;
    }

    private void askRoot() {
        GlassDialogs.builder(this).setTitle(R.string.links_root_title).setMessage(R.string.setup_root_ask)
                .setPositiveButton(R.string.links_root_ok, (d, w) -> {
                    RootAccess.setEnabled(this, true);
                    RootAccess.checkAsync(this, status -> {
                        if (status != RootStatus.GRANTED) {
                            RootAccess.setEnabled(this, false);
                            if (!isFinishing()) Ui.toast(this, R.string.links_root_denied);
                        }
                        if (!isFinishing() && !isDestroyed()) rebuild();
                    });
                })
                .setNegativeButton(R.string.ui_cancel, null).show();
    }

    private void patch(boolean again) {
        startActivity(new Intent(this, PatcherActivity.class).putExtra(PatcherActivity.EXTRA_USE_INSTALLED, again));
    }

    private void getInstagram() {
        startActivity(new Intent(this, GetInstagramActivity.class));
    }

    @Override
    protected void onResume() {
        super.onResume();
        Context app = getApplicationContext();
        new Thread(() -> {
            String pkg = AppLinks.instagram(app);
            InstalledInstagram found = InstalledInstagram.read(app, pkg == null ? CommonUtils.IG_PACKAGE_NAME : pkg);
            boolean su = AppLinks.hasSu();
            SetupAdvice what = SetupAdvice.of(RemotePrefsMirror.isConnected(), su || RootAccess.isEnabled(app), found);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                instagram = found;
                hasSu = su;
                advice = what;
                rebuild();
            });
        }, "ie-setup").start();
    }
}
