package ps.reso.instaeclipse.utils.ghost;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;

import ps.reso.instaeclipse.compat.AndroidAppHelper;
import ps.reso.instaeclipse.utils.feature.FeatureCatalog;

/** Chats pinned on this phone only ("Pin more chats"), per account, the newest pin first. */
public final class PinnedThreads {
    private static final String FILE = "ie_pinned_chats";

    private PinnedThreads() {}

    private static SharedPreferences prefs() {
        Context ctx = AndroidAppHelper.currentApplication();
        return ctx == null ? null : ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static List<String> all(String account) {
        SharedPreferences p = prefs();
        String saved = p == null || account == null || !FeatureCatalog.on("pin_more_chats") ? "" : p.getString(account, "");
        return saved.isEmpty() ? new ArrayList<>() : new ArrayList<>(Arrays.asList(saved.split("\n")));
    }

    public static boolean isPinned(String account, String thread) { return thread != null && all(account).contains(thread); }

    public static void set(String account, String thread, boolean pinned) {
        SharedPreferences p = prefs();
        if (p == null || account == null || thread == null) return;
        List<String> now = all(account);
        now.remove(thread);
        if (pinned) now.add(0, thread);
        p.edit().putString(account, String.join("\n", now)).apply();
    }

    /** {@code rows} with the pinned chats in front, or the same list when nothing moves. */
    public static List<Object> order(List<?> rows, List<String> pinned, Function<Object, String> id) {
        Object[] first = new Object[pinned.size()];
        List<Object> rest = new ArrayList<>(rows.size());
        for (Object row : rows) {
            String thread = id.apply(row);
            int at = thread == null ? -1 : pinned.indexOf(thread);
            if (at >= 0 && first[at] == null) first[at] = row; else rest.add(row);
        }
        List<Object> out = new ArrayList<>(rows.size());
        for (Object row : first) if (row != null) out.add(row);
        out.addAll(rest);
        return out;
    }
}
