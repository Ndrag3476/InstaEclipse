package ps.reso.instaeclipse.mods.ui;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.utils.core.SettingsManager;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.ModuleLog;
import ps.reso.instaeclipse.utils.toast.IeToast;

/**
 * One-time tip in Instagram: "Hold the Search tab to open the InstaEclipse menu". Shown once, the
 * first time the main screen is up with its tab bar, and never again once the menu has been opened.
 * Only a card at the bottom: Instagram stays usable under it. Never throws.
 */
public final class MenuHoldTip {

    /** Set once the tip was shown or the menu was opened. "__" keeps it out of the companion sync. */
    public static final String KEY_SHOWN = "__menuHoldTipShown";

    private static final long FIRST_TRY_MS = 2500;
    private static final long RETRY_MS = 2500;
    private static final int MAX_TRIES = 6;
    private static final long SHOW_FOR_MS = 10000;
    /** The card IeToast keeps for one with a button (the feature summary uses it too). */
    private static final String ACTION_CARD_TAG = "ps.reso.instaeclipse.toast.action";

    private static volatile boolean scheduled;

    private MenuHoldTip() {}

    /** The menu was opened: the tip has nothing left to teach. */
    public static void markMenuOpened(Context context) {
        try {
            SharedPreferences p = prefs(context);
            if (p != null && !p.getBoolean(KEY_SHOWN, false)) p.edit().putBoolean(KEY_SHOWN, true).apply();
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | Tip) could not save the menu tip state: " + t);
        }
    }

    /** From the main activity's start: shows the tip a moment later, once per install. */
    public static void maybeSchedule(Activity activity) {
        try {
            if (scheduled) return;
            SharedPreferences p = prefs(activity);
            if (p == null || p.getBoolean(KEY_SHOWN, false)) return;
            scheduled = true;
            java.lang.ref.WeakReference<Activity> host = new java.lang.ref.WeakReference<>(activity);
            new Handler(Looper.getMainLooper()).postDelayed(() -> tryShow(host, 1), FIRST_TRY_MS);
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | Tip) menu tip not scheduled: " + t);
        }
    }

    private static void tryShow(java.lang.ref.WeakReference<Activity> host, int attempt) {
        try {
            Activity activity = UIHookManager.getLastResumedActivity();
            if (activity == null) activity = host.get();
            if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
            SharedPreferences p = prefs(activity);
            if (p == null || p.getBoolean(KEY_SHOWN, false)) return;
            // Wait for the tab bar on screen and for another card with a button (the feature
            // summary) to go, so the two don't stack.
            boolean ready = activity.hasWindowFocus() && searchTabShown(activity)
                    && activity.getWindow().getDecorView().findViewWithTag(ACTION_CARD_TAG) == null;
            if (!ready) {
                if (attempt < MAX_TRIES) {
                    new Handler(Looper.getMainLooper()).postDelayed(() -> tryShow(host, attempt + 1), RETRY_MS);
                }
                return;
            }
            p.edit().putBoolean(KEY_SHOWN, true).apply();
            final Activity screen = activity;
            ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
                IeToast.withAction(screen, I18n.t(screen, R.string.ig_tip_menu_hold),
                        I18n.t(screen, R.string.ig_tip_got_it), () -> { }, null, SHOW_FOR_MS).show();
            });
            ModuleLog.line("(InstaEclipse | Tip) showed the menu tip");
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | Tip) menu tip failed: " + t);
        }
    }

    /** The Search tab (or the Search button of the top bar) is on screen. */
    @android.annotation.SuppressLint("DiscouragedApi")
    private static boolean searchTabShown(Activity activity) {
        int id = activity.getResources().getIdentifier("search_tab", "id", activity.getPackageName());
        View v = id != 0 ? activity.findViewById(id) : null;
        if (v == null) {
            id = activity.getResources().getIdentifier("action_bar_end_action_buttons", "id", activity.getPackageName());
            v = id != 0 ? activity.findViewById(id) : null;
        }
        return v != null && v.isShown();
    }

    private static SharedPreferences prefs(Context context) {
        if (context == null) return null;
        Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        return app.getSharedPreferences(SettingsManager.PREF_NAME, Context.MODE_PRIVATE);
    }
}
