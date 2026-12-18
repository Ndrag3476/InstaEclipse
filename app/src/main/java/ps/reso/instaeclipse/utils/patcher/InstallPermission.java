package ps.reso.instaeclipse.utils.patcher;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;

import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.ui.kit.Ui;
import ps.reso.instaeclipse.ui.glass.GlassDialogs;

/**
 * Android's "install unknown apps" switch. Asked for before anything is removed: when Android asks
 * in the middle of an install it drops that install, and the old Instagram would already be gone.
 * Create it as a field, root and Shizuku never need it.
 */
public final class InstallPermission {
    private final ComponentActivity screen;
    private final ActivityResultLauncher<Intent> settings;
    private Runnable next;

    public InstallPermission(ComponentActivity screen) {
        this.screen = screen;
        settings = screen.registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), r -> {
            Runnable go = next;
            next = null;
            if (go != null && allowed()) go.run();
        });
    }

    private boolean allowed() {
        return InstallWay.now(screen) != InstallWay.ANDROID || screen.getPackageManager().canRequestPackageInstalls();
    }

    /** Runs {@code go} now, or after the user turned the switch on. Nothing happens if they don't. */
    public void then(Runnable go) {
        if (allowed()) {
            go.run();
            return;
        }
        GlassDialogs.builder(screen).setTitle(R.string.install_allow_title).setMessage(R.string.install_allow)
                .setPositiveButton(R.string.install_allow_open, (d, w) -> {
                    next = go;
                    try {
                        settings.launch(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + screen.getPackageName())));
                    } catch (ActivityNotFoundException e) {
                        Ui.toast(screen, R.string.ig_toast_no_app_to_open);
                    }
                })
                .setNegativeButton(R.string.ui_cancel, null).show();
    }
}
