package ps.reso.instaeclipse.utils.ghost;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import ps.reso.instaeclipse.compat.AndroidAppHelper;
import ps.reso.instaeclipse.utils.feature.FeatureCatalog;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * A notification sound of its own for a chat. Android keeps sounds on channels, so each chosen sound
 * gets one, and a message of that chat is posted there instead of in Instagram's direct channel.
 */
public final class ChatSounds {
    /** Where Instagram's notification says which screen it opens. */
    private static final String ACTION = "com.instagram.android.igns.logging.ig_action";
    private static final String FILE = "ie_chat_sounds", CHANNEL = "instaeclipse_chat_";
    private static final Pattern THREAD = Pattern.compile("(?:^|://)direct(?:_v2|-thread)?/?[?].*?(?:thread_id|\\bid)=([0-9]{6,})");
    private static Ringtone playing;

    private ChatSounds() {}

    private static SharedPreferences prefs(Context ctx) { return ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE); }

    /** The chat a notification belongs to, from the address it opens; null for anything else. */
    static String threadOf(String action) {
        Matcher m = action == null ? null : THREAD.matcher(action);
        return m != null && m.find() ? m.group(1) : null;
    }

    /** The chosen sound of a chat, or null for Instagram's own. */
    public static Uri get(Context ctx, String thread) {
        String uri = thread == null ? null : prefs(ctx).getString(thread, null);
        return uri == null ? null : Uri.parse(uri);
    }

    public static void set(Context ctx, String thread, Uri sound) {
        SharedPreferences.Editor e = prefs(ctx).edit();
        if (sound == null) e.remove(thread); else e.putString(thread, sound.toString());
        e.apply();
    }

    /** The same notification on the channel with the chat's sound, or {@code original}. */
    public static Notification route(Notification original) {
        if (Build.VERSION.SDK_INT < 26 || original == null || original.extras == null || !FeatureCatalog.on("conversation_sounds")) return original;
        try {
            Context ctx = AndroidAppHelper.currentApplication();
            String thread = threadOf(original.extras.getString(ACTION));
            Uri sound = ctx == null || thread == null ? null : get(ctx, thread);
            if (sound == null) return original;
            return Notification.Builder.recoverBuilder(ctx, original).setChannelId(channel(ctx, original.getChannelId(), sound)).build();
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | ChatSounds): " + t.getClass().getSimpleName());
            return original;
        }
    }

    private static String channel(Context ctx, String like, Uri sound) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        String id = CHANNEL + Integer.toHexString(sound.toString().hashCode());
        if (nm.getNotificationChannel(id) != null) return id;
        NotificationChannel base = like == null ? null : nm.getNotificationChannel(like);
        NotificationChannel made = new NotificationChannel(id, title(ctx, sound),
                base == null || base.getImportance() < NotificationManager.IMPORTANCE_DEFAULT ? NotificationManager.IMPORTANCE_HIGH : base.getImportance());
        made.enableVibration(base == null || base.shouldVibrate());
        made.setSound(sound, new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
        nm.createNotificationChannel(made);
        return id;
    }

    public static String title(Context ctx, Uri sound) {
        try {
            Ringtone r = RingtoneManager.getRingtone(ctx, sound);
            return r == null ? "InstaEclipse" : r.getTitle(ctx);
        } catch (Throwable t) { return "InstaEclipse"; }
    }

    /** Lets the person hear a sound before choosing it. */
    public static synchronized void preview(Context ctx, Uri sound) {
        stop();
        try {
            playing = RingtoneManager.getRingtone(ctx, sound);
            if (playing != null) playing.play();
        } catch (Throwable ignored) {}
    }

    public static synchronized void stop() {
        try { if (playing != null) playing.stop(); } catch (Throwable ignored) {}
        playing = null;
    }
}
