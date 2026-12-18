package ps.reso.instaeclipse.utils.ipc;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * A receiver inside Instagram for the companion's commands. Android checks that the sender holds our
 * permission; this checks, at every command, that the permission is still ours ({@link CompanionTrust}).
 */
public abstract class CompanionReceiver extends BroadcastReceiver {
    @Override public final void onReceive(Context context, Intent intent) {
        if (intent != null && CompanionTrust.isGenuine(context)) onCommand(context, intent);
    }

    protected abstract void onCommand(Context context, Intent intent);
}
