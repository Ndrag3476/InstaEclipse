package ps.reso.instaeclipse.mediacenter;

import android.content.Context;
import android.content.Intent;

import org.json.JSONObject;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What a failed download needs to be tried again from the Media Center, kept in the companion's
 * private index only while its media links can still work: Instagram's links are signed and end
 * at the time in their {@code oe=} parameter, and are never kept longer than {@link #MAX_KEEP}.
 */
public final class MediaRetry {

    public static final long MAX_KEEP = 6 * 3_600_000L;
    private static final Pattern OE = Pattern.compile("[?&]oe=([0-9A-Fa-f]{6,10})(?:&|$)");

    private MediaRetry() {}

    /** Until when a link may be tried (ms): its own end, at most {@link #MAX_KEEP} from {@code now}. */
    public static long until(long now, String... urls) {
        long end = now + MAX_KEEP;
        for (String u : urls) {
            if (u == null) continue;
            Matcher m = OE.matcher(u);
            if (m.find()) {
                try {
                    long t = Long.parseLong(m.group(1).toLowerCase(Locale.ROOT), 16) * 1000L;
                    if (t > 0 && t < end) end = t;
                } catch (NumberFormatException ignored) { }
            }
        }
        return end;
    }

    /** A selected-media request (DownloadRequest JSON). */
    public static String ofRequest(String requestJson) {
        try {
            return new JSONObject().put("kind", "request").put("json", requestJson).toString();
        } catch (Exception e) {
            return null;
        }
    }

    /** A single-file download's intent extras (the companion's own save service intent). */
    public static String ofExtras(Intent intent) {
        try {
            JSONObject o = new JSONObject().put("kind", "legacy");
            for (String k : new String[]{"url", "audioUrl", "fallbackUrl", "filename", "mimeType", "username"}) {
                String v = intent.getStringExtra(k);
                if (v != null) o.put(k, v);
            }
            if (intent.getBooleanExtra("extractAudio", false)) o.put("extractAudio", true);
            if (intent.hasExtra("trimStartMs")) o.put("trimStartMs", intent.getLongExtra("trimStartMs", 0));
            if (intent.hasExtra("trimDurationMs")) o.put("trimDurationMs", intent.getLongExtra("trimDurationMs", -1));
            return o.toString();
        } catch (Exception e) {
            return null;
        }
    }

    /** The save service intent that tries {@code retry} again, or null when it can't be read. */
    public static Intent intent(Context ctx, String retry) {
        try {
            JSONObject o = new JSONObject(retry);
            Intent i = new Intent().setClassName(ctx, "ps.reso.instaeclipse.mods.media.DownloadSaveService");
            if ("request".equals(o.optString("kind"))) {
                i.putExtra("selectedDownloadRequest", o.getString("json"));
                return i;
            }
            for (String k : new String[]{"url", "audioUrl", "fallbackUrl", "filename", "mimeType", "username"})
                if (o.has(k)) i.putExtra(k, o.getString(k));
            if (o.optBoolean("extractAudio")) i.putExtra("extractAudio", true);
            if (o.has("trimStartMs")) i.putExtra("trimStartMs", o.getLong("trimStartMs"));
            if (o.has("trimDurationMs")) i.putExtra("trimDurationMs", o.getLong("trimDurationMs"));
            return i.getStringExtra("url") != null && i.getStringExtra("filename") != null ? i : null;
        } catch (Exception e) {
            return null;
        }
    }
}
