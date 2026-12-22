package ps.reso.instaeclipse.mods.direct;

import android.content.Context;

import org.luckypray.dexkit.DexKitBridge;

import java.lang.reflect.Method;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.TimeZone;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.compat.AndroidAppHelper;
import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.utils.core.JitGuard;
import ps.reso.instaeclipse.utils.feature.FeatureCatalog;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Exact active time ("Active at 15:42" instead of "Active 2h ago") and accurate active status (no
 * "Active now" for the minutes after someone left). Only the labels Instagram already shows change.
 */
public final class ActiveTimeHook {
    private static final String TAG = "(InstaEclipse | ActiveTime): ";
    private static final int MINUTE_MS = 60_000;

    public void install(DexKitBridge bridge, ClassLoader cl) {
        Method activeNow = Presence.resolve(bridge, cl);
        Method label = activeNow == null ? null : Presence.labels(activeNow.getDeclaringClass());
        if (label == null) {
            FeatureStatusTracker.setMissing("ActiveTime");
            ModuleLog.line(TAG + "❌ status labels not found");
            return;
        }
        XposedBridge.hookMethod(activeNow, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                JitGuard.tick(p.method);
                // Our own questions come with a moment that isn't now; leave those alone.
                if (FeatureCatalog.on("accurate_active_status")
                        && Math.abs((long) p.args[1] - System.currentTimeMillis()) < MINUTE_MS && p.args[0] != null) p.args[1] = Presence.FAR;
            }
        });
        XposedBridge.hookMethod(label, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) throws Throwable {
                JitGuard.tick(p.method);
                boolean exact = FeatureCatalog.on("exact_active_time"), accurate = FeatureCatalog.on("accurate_active_status");
                if (!exact && !accurate || !(p.getResult() instanceof String) || !(p.args[1] instanceof List<?> l) || l.isEmpty()) return;
                Object state = l.get(0);
                if (!Presence.isState(state) || Presence.online(state)) return;
                long now = System.currentTimeMillis(), last = Presence.lastActive(state);
                if (last == 0) return;
                String text = text(now, last, exact, accurate);
                if (text != null) p.setResult(text);
            }
        });
        FeatureStatusTracker.setHooked("ActiveTime");
        ModuleLog.line(TAG + "✅ hooked");
    }

    /** The new label, or null to keep Instagram's. */
    private static String text(long now, long last, boolean exact, boolean accurate) {
        Context ctx = AndroidAppHelper.currentApplication();
        boolean grace = now - last <= Presence.GRACE_MS; // Instagram still says "Active now"
        if (ctx == null || grace && !accurate) return null;
        if (!exact) return grace ? I18n.t(ctx, R.string.active_minutes_ago, Math.max(1, (int) ((now - last) / MINUTE_MS))) : null;
        int days = daysAgo(now, last, TimeZone.getDefault());
        if (days > 1) return null;
        String clock = android.text.format.DateFormat.getTimeFormat(ctx).format(new Date(last));
        return I18n.t(ctx, days == 0 ? R.string.active_at : R.string.active_yesterday_at, clock);
    }

    /** 0 today, 1 yesterday, 2 for anything older, by the calendar of {@code zone}. */
    static int daysAgo(long now, long then, TimeZone zone) {
        Calendar day = Calendar.getInstance(zone);
        day.setTimeInMillis(now);
        for (int i = 0; i < 2; i++) {
            day.set(Calendar.HOUR_OF_DAY, 0);
            day.set(Calendar.MINUTE, 0);
            day.set(Calendar.SECOND, 0);
            day.set(Calendar.MILLISECOND, 0);
            if (then >= day.getTimeInMillis()) return i;
            day.add(Calendar.DAY_OF_YEAR, -1);
        }
        return 2;
    }
}
