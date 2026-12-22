package ps.reso.instaeclipse.utils.ghost;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.os.Build;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.compat.AndroidAppHelper;
import ps.reso.instaeclipse.utils.feature.FeatureCatalog;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/** "Notify me when someone unsends": one notice per chat, replaced by the next one of the same chat. */
public final class UnsentNotifier {
    private static final String CHANNEL = "instaeclipse_unsent", TAG = "instaeclipse_unsent";
    private static final int ICON_DP = 24;

    private UnsentNotifier() {}

    /** Whether the notice may show the text; not while the list itself is locked. */
    static boolean showsText() { return !FeatureCatalog.on("unsent_lock"); }

    public static void unsent(String threadId, String name, String text) {
        if (!FeatureCatalog.on("unsent_notify")) return;
        Context ctx = AndroidAppHelper.currentApplication();
        if (ctx == null) return;
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            Notification.Builder b;
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(new NotificationChannel(CHANNEL,
                        I18n.t(ctx, R.string.ig_dialog_unsent_title), NotificationManager.IMPORTANCE_DEFAULT));
                b = new Notification.Builder(ctx, CHANNEL);
            } else b = new Notification.Builder(ctx);
            String title = name == null || name.isEmpty() ? I18n.t(ctx, R.string.unsent_notice_someone)
                    : I18n.t(ctx, R.string.unsent_notice_title, name);
            b.setContentTitle(title).setAutoCancel(true).setCategory(Notification.CATEGORY_MESSAGE)
                    .setVisibility(Notification.VISIBILITY_PRIVATE);
            if (showsText()) b.setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text));
            Icon icon = icon(ctx);
            if (icon != null) b.setSmallIcon(icon); else b.setSmallIcon(android.R.drawable.stat_notify_chat);
            Intent open = ctx.getPackageManager().getLaunchIntentForPackage(ctx.getPackageName());
            if (open != null) b.setContentIntent(PendingIntent.getActivity(ctx, 0, open, PendingIntent.FLAG_IMMUTABLE));
            nm.notify(TAG, threadId == null ? 0 : threadId.hashCode(), b.build());
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | UnsentNotifier) " + t.getClass().getSimpleName());
        }
    }

    private static Icon icon(Context ctx) {
        try {
            Drawable logo = I18n.moduleResources(ctx).getDrawable(R.drawable.ic_logo, null);
            int size = Math.round(ICON_DP * ctx.getResources().getDisplayMetrics().density);
            Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            logo.setBounds(0, 0, size, size);
            logo.draw(new Canvas(bitmap));
            return Icon.createWithBitmap(bitmap);
        } catch (Throwable t) { return null; }
    }
}
