package ps.reso.instaeclipse.ui.analyzer;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import java.util.Map;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.analyzer.AnalyzerSettings;
import ps.reso.instaeclipse.analyzer.AnalyzerStore;

/**
 * The Analyzer's notifications: "a full update is available" (opt-in) and the update reminder.
 * A loose alarm about twice a day looks at the update log; it only ever tells, never starts an
 * update. Set again whenever the Analyzer opens or Instagram reports to it (no boot permission).
 */
public final class AnalyzerReminder extends BroadcastReceiver {

    private static final String CHANNEL = "ie_analyzer";
    private static final int ID = 27_120;
    private static volatile boolean scheduled;

    @Override
    public void onReceive(Context ctx, Intent intent) {
        PendingResult pending = goAsync();
        new Thread(() -> {
            try { check(ctx.getApplicationContext()); } catch (Throwable ignored) { } finally { pending.finish(); }
        }, "IE-AnalyzerReminder").start();
    }

    /** Sets the alarm once per process (it repeats by itself). */
    public static void schedule(Context ctx) {
        if (scheduled) return;
        scheduled = true;
        Context app = ctx.getApplicationContext();
        boolean wanted = AnalyzerSettings.on(app, AnalyzerSettings.NOTIFY_FULL) || AnalyzerSettings.reminderDays(app) > 0;
        AlarmManager am = app.getSystemService(AlarmManager.class);
        if (am == null) return;
        PendingIntent pi = PendingIntent.getBroadcast(app, 0, new Intent(app, AnalyzerReminder.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        if (!wanted) { am.cancel(pi); return; }
        am.setInexactRepeating(AlarmManager.RTC, System.currentTimeMillis() + AlarmManager.INTERVAL_HOUR,
                AlarmManager.INTERVAL_HALF_DAY, pi);
    }

    /** Settings changed: set the alarm again (or cancel it). */
    public static void reschedule(Context ctx) {
        scheduled = false;
        schedule(ctx);
    }

    static void check(Context ctx) {
        boolean notifyFull = AnalyzerSettings.on(ctx, AnalyzerSettings.NOTIFY_FULL);
        int days = AnalyzerSettings.reminderDays(ctx);
        if (!notifyFull && days <= 0) return;
        if (!ps.reso.instaeclipse.utils.core.CommonUtils.companionCache(ctx).getBoolean("ownAnalyzer", false)) return;
        AnalyzerStore store = AnalyzerStore.get(ctx);
        SharedPreferences told = AnalyzerSettings.prefs(ctx);
        long now = System.currentTimeMillis();
        for (Map.Entry<String, String[]> e : store.accounts().entrySet()) {
            String account = e.getKey();
            long last = store.lastFullUpdate(account);
            String fullKey = "told_full_" + account, remindKey = "told_remind_" + account;
            boolean fullOff = !ps.reso.instaeclipse.utils.core.CommonUtils.companionCache(ctx).getBoolean("ownAnalyzerFullUpdate", false);
            if (notifyFull && !fullOff && last > 0 && AnalyzerSettings.fullAvailable(last, now)
                    && told.getLong(fullKey, 0) != last) {
                told.edit().putLong(fullKey, last).apply();
                post(ctx, account, R.string.an_notify_full);
                return;
            }
            if (AnalyzerSettings.reminderDue(days, last, now) && now - told.getLong(remindKey, 0) >= days * ps.reso.instaeclipse.analyzer.AnalyzerLogic.DAY
                    && store.counts(account).size() > 0) {
                told.edit().putLong(remindKey, now).apply();
                post(ctx, account, R.string.an_notify_reminder);
                return;
            }
        }
    }

    private static void post(Context ctx, String account, int title) {
        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) return;
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null)
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, ctx.getString(R.string.an_notify_channel),
                    NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent open = PendingIntent.getActivity(ctx, 1, new Intent(ctx, AnalyzerActivity.class)
                .putExtra(AnalyzerActivity.EXTRA_ACCOUNT, account).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(ctx, CHANNEL) : new Notification.Builder(ctx);
        b.setSmallIcon(R.drawable.ic_ui_chart_analyzer)
                .setContentTitle(ctx.getString(title))
                .setContentText(ctx.getString(R.string.an_notify_text))
                .setContentIntent(open)
                .setAutoCancel(true);
        try { nm.notify(ID, b.build()); } catch (Throwable ignored) { }
    }
}
