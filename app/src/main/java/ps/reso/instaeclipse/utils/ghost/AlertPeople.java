package ps.reso.instaeclipse.utils.ghost;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import ps.reso.instaeclipse.compat.AndroidAppHelper;
import ps.reso.instaeclipse.utils.feature.FeatureCatalog;

/** Who typing and online alerts come from: everyone except muted people, or only the chosen ones. */
public final class AlertPeople {
    private static final String FILE = "ie_alert_people", CHOSEN = "chosen", MUTED = "muted";

    private AlertPeople() {}

    private static SharedPreferences prefs() {
        Context ctx = AndroidAppHelper.currentApplication();
        return ctx == null ? null : ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    private static boolean onlyChosen() { return FeatureCatalog.on("alerts_chosen_only"); }

    /** Any of {@code names} (a username, a chat's title or its id) decides. */
    public static boolean wants(String... names) {
        SharedPreferences p = prefs();
        if (p == null) return !onlyChosen();
        Set<String> list = p.getStringSet(onlyChosen() ? CHOSEN : MUTED, java.util.Collections.emptySet());
        return wants(list, onlyChosen(), names);
    }

    static boolean wants(Set<String> list, boolean chosenOnly, String... names) {
        for (String name : names) if (name != null && list.contains(key(name))) return chosenOnly;
        return !chosenOnly;
    }

    public static void set(boolean alerts, String... names) {
        SharedPreferences p = prefs();
        if (p == null) return;
        String file = onlyChosen() ? CHOSEN : MUTED;
        Set<String> list = new HashSet<>(p.getStringSet(file, java.util.Collections.emptySet()));
        for (String name : names) if (name != null && !name.isEmpty()) {
            if (alerts == onlyChosen()) list.add(key(name)); else list.remove(key(name));
        }
        p.edit().putStringSet(file, list).apply();
    }

    private static String key(String name) { return name.trim().toLowerCase(Locale.ROOT); }
}
