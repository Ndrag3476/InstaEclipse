package ps.reso.instaeclipse.utils.update;

import android.app.Activity;
import android.content.Intent;

import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;

import ps.reso.instaeclipse.ui.glass.GlassDialogs;

import java.lang.ref.WeakReference;

import ps.reso.instaeclipse.R;

/**
 * Background check whenever the companion returns to the foreground. Uses the cache for 6 hours
 * to avoid excess traffic, never shows network errors to users, and respects the reminder policy.
 */
public final class UpdateChecker {
    static final long STARTUP_MAX_AGE_MS = 6L * 60 * 60 * 1000;

    private UpdateChecker() {}

    public static void onAppStart(Activity activity) {
        if (!UpdateSource.available()) return;
        UpdateController c = UpdateController.get(activity);
        c.cleanIfIdle();
        WeakReference<Activity> ref = new WeakReference<>(activity);
        // Start the check before attaching the listener. setListener() immediately emits the
        // current state; attaching first would consume an old UP_TO_DATE state and detach before
        // the refreshed network result arrived, silently missing a newly published release.
        // Do not replace a verified READY download with a metadata-only check when the user
        // returns from Update Manager without installing yet.
        if (c.state != UpdateController.State.READY) c.check(STARTUP_MAX_AGE_MS);
        c.setListener(new UpdateController.Listener() {
            @Override public void onUpdateState(UpdateController ctl) {
                if (ctl.state == UpdateController.State.CHECKING || ctl.state == UpdateController.State.IDLE) return;
                Activity a = ref.get();
                if (a == null || a.isFinishing() || a.isDestroyed()
                        || !(a instanceof LifecycleOwner)
                        || !((LifecycleOwner) a).getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED)) return;
                ctl.setListener(null);
                if (ctl.state == UpdateController.State.AVAILABLE && ctl.shouldAutoPrompt(ctl.target)) prompt(a, ctl);
            }
        });
    }

    private static void prompt(Activity a, UpdateController c) {
        ReleaseInfo r = c.target;
        // Count the prompt as shown before opening it. Returning from Update Manager must not
        // immediately stack the same dialog again; a newer release still bypasses this snooze.
        c.snooze(r.version);
        GlassDialogs.builder(a)
                .setTitle(R.string.ig_update_title)
                .setMessage(a.getString(R.string.ig_update_message, r.version + (r.prerelease ? " (" + a.getString(R.string.update_prerelease_tag) + ")" : "")))
                .setPositiveButton(R.string.ig_update_button, (d, w) -> a.startActivity(new Intent(a, UpdateManagerActivity.class)))
                .setNegativeButton(R.string.ig_update_later, null)
                .show();
    }
}
