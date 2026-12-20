package ps.reso.instaeclipse.mods.misc;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.mediacenter.MediaIndex;
import ps.reso.instaeclipse.mods.ui.ProfileSpoofHook;
import ps.reso.instaeclipse.utils.core.IgModels;
import ps.reso.instaeclipse.utils.core.SafeReflect;
import ps.reso.instaeclipse.utils.dialog.IeDialog;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.ModuleLog;
import ps.reso.instaeclipse.utils.users.UserUtils;

/**
 * Analyzer, Instagram's side: passes on what Instagram already shows you about your own account,
 * and nothing else. It never sends a request of its own.
 * <ul>
 *   <li>Counts: your follower and following numbers as your own profile reads them (the User
 *   model getters ProfileSpoofHook already hooks).</li>
 *   <li>Lists: while your own Followers or Following tab is open (FollowListFragment, found by
 *   FollowListExportHook), the people Instagram loaded into it, top first, once the list stops
 *   growing. Only when you scrolled it to the end yourself is it a full list.</li>
 *   <li>Your follows and unfollows: at Instagram's own follow sender (FollowConfirmHook), with
 *   the exact time.</li>
 *   <li>Full update (opt-in, off by default): Instagram's own list pager asked for the next page
 *   at a human pace (several seconds apart), on screen, a few times a day at most, stopping at the
 *   first page that doesn't arrive.</li>
 * </ul>
 * Everything goes to the companion's Analyzer (MediaIndexProvider "an_" calls) and stays there.
 */
public final class OwnAnalyzer {

    private static final String TAG = "(InstaEclipse | Analyzer) ";
    private static final String PILL_TAG = "ie_own_full_update";
    private static final Handler H = new Handler(Looper.getMainLooper());
    private static final int CHUNK = 500;
    /** Full update: pages at least this far apart, plus up to JITTER more. */
    static final long PAGE_DELAY_MS = 4000, PAGE_JITTER_MS = 3000;
    /** Full update: at most this many pages a run, and a day per account (all runs together). */
    static final int MAX_PAGES = 120, PAGES_PER_DAY = 120;

    private static volatile String ownName, ownPic;
    private static volatile int followers = -1, following = -1;
    private static volatile long lastCountsSent;
    private static volatile String sentCounts;
    private static final Map<View, Boolean> watched = java.util.Collections.synchronizedMap(new WeakHashMap<>());

    private OwnAnalyzer() {}

    /** Called once in Instagram's process: tells the Media Center who is downloading. */
    public static void install() {
        MediaIndex.setAccount(new MediaIndex.Account() {
            @Override public String id() { return ProfileSpoofHook.selfId(); }
            @Override public String name() { return ownName; }
        });
    }

    /** FollowConfirmHook and FollowListExportHook found what the Analyzer needs. */
    static void ready() {
        FeatureStatusTracker.setHooked("OwnAnalyzer");
    }

    // ---- counts ----

    /** A count getter of a User ran: {@code which} 0 = followers, 1 = following. */
    public static void count(Object user, int which, Object value) {
        if (!FeatureFlags.ownAnalyzer || which > 1 || !(value instanceof Number n) || !ProfileSpoofHook.isOwn(user)) return;
        int v = (int) Math.min(n.longValue(), Integer.MAX_VALUE);
        if (which == 0) followers = v; else following = v;
        if (ownName == null) {
            try { ownName = UserUtils.callUsernameGetter(user); } catch (Throwable ignored) {}
        }
        if (ownPic == null) {
            try { ownPic = IgModels.readString(user, "profile_pic_url"); } catch (Throwable ignored) {}
            if (ownPic == null && !loggedNoPic) { loggedNoPic = true; ModuleLog.line(TAG + "own picture not on the profile model yet"); }
            else if (ownPic != null) ModuleLog.line(TAG + "own picture found");
        }
        if (!loggedGetter) { loggedGetter = true; ModuleLog.line(TAG + "counts from the profile model"); }
        sendCounts();
    }

    private static volatile boolean loggedGetter, loggedTabs, loggedNoPic;

    /** Instagram read a User's picture link: yours is kept for the Analyzer header (sent once). */
    public static void picture(Object user, Object value) {
        if (ownPic != null || !FeatureFlags.ownAnalyzer || !(value instanceof String url) || !ProfileSpoofHook.isOwn(user)) return;
        picture(url);
    }

    private static void picture(String url) {
        if (ownPic != null || !FeatureFlags.ownAnalyzer || MediaIndex.pictureLink(url) == null) return;
        ownPic = url;
        ModuleLog.line(TAG + "own picture found");
        if (followers >= 0 && following >= 0) { sendCounts(); return; }
        Context ctx = ps.reso.instaeclipse.compat.AndroidAppHelper.currentApplication();
        if (ctx == null) return;
        Bundle b = new Bundle(); // counts not known yet: the picture alone (the store keeps counts only when given)
        b.putString("pic", url);
        MediaIndex.report(ctx, "an_counts", b);
    }

    /** Sends both counts once they are known: on a change, or every 30 minutes. */
    private static void sendCounts() {
        int f = followers, g = following;
        if (f < 0 || g < 0) return;
        String key = f + "/" + g + "/" + (ownName != null) + "/" + (ownPic != null); // a picture found later is sent at once
        long now = System.currentTimeMillis();
        if (key.equals(sentCounts) && now - lastCountsSent < 30 * 60_000L) return;
        sentCounts = key;
        lastCountsSent = now;
        Context ctx = ps.reso.instaeclipse.compat.AndroidAppHelper.currentApplication();
        if (ctx == null) return;
        Bundle b = new Bundle();
        b.putInt("followers", f);
        b.putInt("following", g);
        if (ownPic != null && ownPic.startsWith("https://") && ownPic.length() < 2048) b.putString("pic", ownPic);
        MediaIndex.report(ctx, "an_counts", b);
    }

    // ---- your follows and unfollows ----

    /** Instagram's follow sender ran with {@code args} (and the action was not held back). */
    static void action(Object[] args) {
        if (!FeatureFlags.ownAnalyzer || args == null) return;
        try {
            String path = actionPath(args);
            boolean follow;
            if ("create".equals(path)) follow = true;
            else if ("destroy".equals(path)) follow = false;
            else return; // requests, removals, blocks: not a follow of yours
            Object user = null;
            for (Object a : args) if (IgModels.isUser(a)) { user = a; break; }
            String uid = user != null ? FollowListExportHook.idOf(user) : null;
            if (uid == null) return;
            Context ctx = ps.reso.instaeclipse.compat.AndroidAppHelper.currentApplication();
            if (ctx == null) return;
            Bundle b = new Bundle();
            b.putString("uid", uid);
            b.putBoolean("follow", follow);
            b.putLong("ts", System.currentTimeMillis());
            String name = UserUtils.callUsernameGetter(user);
            if (name != null) b.putString("username", name);
            String full = IgModels.readString(user, "full_name");
            if (full != null) b.putString("fullName", full);
            MediaIndex.report(ctx, "an_action", b);
            ModuleLog.line(TAG + "own " + (follow ? "follow" : "unfollow") + " noted");
        } catch (Throwable t) {
            ModuleLog.line(TAG + "action: " + t.getClass().getSimpleName());
        }
    }

    /** The action enum carries Instagram's path segment: "create" (follow), "destroy" (unfollow). */
    static String actionPath(Object[] args) {
        for (Object a : args) {
            if (!(a instanceof Enum<?>)) continue;
            for (Field f : SafeReflect.fields(a.getClass())) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType() != String.class) continue;
                try {
                    f.setAccessible(true);
                    Object v = f.get(a);
                    if (v instanceof String s && actionOf(s) != null) return s;
                } catch (Throwable ignored) { }
            }
        }
        return null;
    }

    /** "create" / "destroy" are the follow / unfollow actions; anything else is not. */
    static Boolean actionOf(String path) {
        if ("create".equals(path)) return Boolean.TRUE;
        if ("destroy".equals(path)) return Boolean.FALSE;
        return null;
    }

    // ---- your lists, as Instagram shows them ----

    /** Your own Followers / Following tab was created: watch what it loads while it is on screen. */
    static void watchList(View root, Object frag) {
        if (!FeatureFlags.ownAnalyzer || watched.containsKey(root)) return;
        FollowListExportHook.ListInfo info = FollowListExportHook.listInfo(frag);
        if (info == null || info.type == null || info.self == null || !info.self.equals(info.owner)) return;
        watched.put(root, Boolean.TRUE);
        String list = FollowListExportHook.FOLLOWERS.equals(info.type) ? "followers" : "following";
        if (FeatureFlags.ownAnalyzerFullUpdate) addFullUpdatePill(root, frag, info.self, list);
        new Runnable() {
            int lastCount = -1, sentCount = -1, stable;
            @Override public void run() {
                if (!root.isAttachedToWindow() || !FeatureFlags.ownAnalyzer) { watched.remove(root); return; }
                if (root.isShown() && !FollowListExportHook.isLoading() && !searching(root)) {
                    if (ownName == null) ownName = listTitle(root);
                    tabCounts(root);
                    int n = FollowListExportHook.rowCount(root);
                    if (n != lastCount) { lastCount = n; stable = 0; }
                    else if (++stable == 1 && n != sentCount
                            && (n > 0 || ("followers".equals(list) ? followers : following) == 0)) {
                        sentCount = n;
                        Map<String, String[]> users = ownRows(root, list);
                        if (users != null) send(root.getContext(), info.self, list, users,
                                FollowListExportHook.atEnd(frag) && looksComplete(list, users.size()), "look");
                    }
                }
                H.postDelayed(this, 2000);
            }
        }.run();
    }

    /**
     * The follow list's tabs say "N followers" and "N following" (Followers first). Instagram 459
     * no longer reads the counts through the User getters on your own profile, so these exact
     * numbers stand in; a shortened one ("1.2K") is not used.
     */
    static void tabCounts(View root) {
        int[] c = readTabCounts(root);
        if (c == null) return;
        followers = c[0];
        following = c[1];
        if (!loggedTabs) { loggedTabs = true; ModuleLog.line(TAG + "counts from the list tabs"); }
        sendCounts();
    }

    /** {followers, following} from the follow list's tabs, or null when not both are exact numbers. */
    static int[] readTabCounts(View root) {
        View top = root.getRootView();
        int titleId = top.getResources().getIdentifier("title", "id", top.getContext().getPackageName());
        if (titleId == 0) return null;
        List<Integer> found = new ArrayList<>();
        ArrayDeque<View> st = new ArrayDeque<>();
        st.push(top);
        List<View> order = new ArrayList<>();
        while (!st.isEmpty()) {
            View v = st.pop();
            order.add(v);
            if (v instanceof ViewGroup g) for (int i = g.getChildCount() - 1; i >= 0; i--) st.push(g.getChildAt(i));
        }
        for (View v : order) {
            if (v.getId() != titleId || !(v instanceof android.widget.TextView t) || !t.isShown()) continue;
            int n = ps.reso.instaeclipse.analyzer.AnalyzerLogic.exactCount(t.getText());
            if (n < 0) continue;
            found.add(n);
            if (found.size() == 2) break;
        }
        return found.size() < 2 ? null : new int[]{found.get(0), found.get(1)};
    }

    /** The list's own search box has text: the rows are search results, not the list. */
    private static boolean searching(View root) {
        View top = root.getRootView();
        ArrayDeque<View> st = new ArrayDeque<>();
        st.push(root);
        if (top != null && top != root) st.push(top);
        while (!st.isEmpty()) {
            View v = st.pop();
            if (v instanceof EditText e && e.isShown() && e.getText() != null && e.getText().length() > 0) return true;
            if (v instanceof ViewGroup g) for (int i = 0; i < g.getChildCount(); i++) st.push(g.getChildAt(i));
        }
        return false;
    }

    /**
     * A list scrolled to its end only counts as your whole list when it holds about as many people
     * as your profile says (Instagram leaves out some deactivated accounts).
     */
    static boolean looksComplete(String list, int rows) {
        int count = "followers".equals(list) ? followers : following;
        return isComplete(count, rows);
    }

    /** Your own list's screen title: your username. */
    private static String listTitle(View root) {
        View top = root.getRootView();
        int id = top.getResources().getIdentifier("action_bar_title", "id", top.getContext().getPackageName());
        View t = id != 0 ? top.findViewById(id) : null;
        if (!(t instanceof android.widget.TextView tv) || tv.getText() == null) return null;
        String s = tv.getText().toString().trim();
        return s.matches("[A-Za-z0-9._]{1,30}") ? s : null;
    }

    static boolean isComplete(int count, int rows) {
        if (count == 0) return rows == 0;
        if (count < 0 || rows <= 0) return false;
        // the same small slack Instagram's own lists need; a bigger gap never counts as whole,
        // and many more rows than the count means other people (suggestions) got mixed in
        int slack = Math.max(3, count / 100);
        return rows >= count - slack && rows <= count + slack;
    }

    /**
     * The people of your own list on screen, or null when they can't be told apart from others.
     * An empty list shows "Suggested for you" under it, and the wider walk would take those
     * accounts for followers, so the exact tab count decides: a count of 0 means nobody, the
     * wider walk is only used when the count is known and it finds no more than that, and rows
     * well over the count are not used at all.
     */
    static Map<String, String[]> ownRows(View root, String list) {
        return ownRows(root, "followers".equals(list) ? followers : following);
    }

    /** {@link #ownRows(View, String)} for a list whose exact count is {@code count} (-1: not known). */
    static Map<String, String[]> ownRows(View root, int count) {
        if (count == 0) return new java.util.LinkedHashMap<>();
        Map<String, String[]> rows = FollowListExportHook.listRows(root);
        if (rows.isEmpty()) {
            if (count < 0) return null;
            rows = FollowListExportHook.listUsers(root);
            if (rows.size() > count) return null;
        }
        if (count > 0 && rows.size() > count + Math.max(3, count / 100)) {
            if (!loggedExtra) { loggedExtra = true; ModuleLog.line(TAG + "more rows than the count, not used"); }
            return null;
        }
        return rows;
    }

    private static volatile boolean loggedExtra;

    /** Sends the people of a list, top first, in parts the binder takes. */
    static void send(Context c, String self, String list, Map<String, String[]> users, boolean complete, String why) {
        Context ctx = c.getApplicationContext() != null ? c.getApplicationContext() : c;
        List<String[]> rows = new ArrayList<>();
        for (String[] u : users.values()) if (u.length > 2 && u[2] != null && !u[2].equals(self)) rows.add(u);
        if (rows.isEmpty() && !complete) return;
        String session = Long.toString(System.nanoTime(), 36) + Integer.toString((int) (Math.random() * 1e6), 36);
        for (int from = 0; from <= rows.size(); from += CHUNK) {
            int to = Math.min(rows.size(), from + CHUNK);
            int n = to - from;
            String[] ids = new String[n], names = new String[n], full = new String[n], pics = new String[n];
            for (int i = 0; i < n; i++) {
                String[] u = rows.get(from + i);
                ids[i] = u[2];
                names[i] = u[0];
                full[i] = u[1];
                pics[i] = u.length > 3 ? u[3] : null;
            }
            Bundle b = new Bundle();
            b.putString("account", self);
            b.putString("list", list);
            b.putString("session", session);
            b.putStringArray("ids", ids);
            b.putStringArray("usernames", names);
            b.putStringArray("names", full);
            b.putStringArray("pics", pics);
            boolean last = to >= rows.size();
            b.putBoolean("last", last);
            b.putBoolean("complete", complete);
            MediaIndex.report(ctx, "an_list", b);
            if (last) break;
        }
        ModuleLog.line(TAG + list + " " + why + ": " + rows.size() + (complete ? " (whole list)" : ""));
    }

    // ---- full update (opt-in) ----

    private static void addFullUpdatePill(View root, Object frag, String self, String list) {
        root.post(() -> {
            View host = root;
            while (host != null && !(host instanceof FrameLayout)) host = host.getParent() instanceof View p ? p : null;
            if (!(host instanceof FrameLayout g) || g.findViewWithTag(PILL_TAG) != null) return;
            float d = root.getResources().getDisplayMetrics().density;
            TextView pill = new TextView(root.getContext());
            pill.setTag(PILL_TAG);
            pill.setText("↻ " + I18n.t(root.getContext(), R.string.an_full_update));
            pill.setTextColor(Color.WHITE);
            pill.setTextSize(13);
            int ph = (int) (14 * d), pv = (int) (8 * d);
            pill.setPadding(ph, pv, ph, pv);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xEE30A46C);
            bg.setCornerRadius(18 * d);
            pill.setBackground(bg);
            pill.setElevation(20 * d);
            pill.setOnClickListener(v -> askFullUpdate(v.getContext(), root, frag, self, list));
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START);
            lp.bottomMargin = (int) (24 * d);
            lp.leftMargin = (int) (16 * d);
            g.addView(pill, lp);
            pill.bringToFront();
        });
    }

    private static void askFullUpdate(Context ctx, View root, Object frag, String self, String list) {
        if (FollowListExportHook.isLoading()) { FollowListExportHook.stopLoading(); return; }
        if (OwnUpdate.running()) return;
        try {
            IeDialog dlg = new IeDialog(ctx).title(I18n.t(ctx, R.string.an_full_update))
                    .message(I18n.t(ctx, R.string.an_full_update_warning));
            dlg.secondary(ctx.getString(android.R.string.cancel), () -> { });
            dlg.primary(I18n.t(ctx, R.string.an_full_update_start), () -> OwnUpdate.startFromList(ctx));
            dlg.show();
        } catch (Throwable t) {
            ModuleLog.line(TAG + "dialog: " + t);
        }
    }

    // ---- the Analyzer button on your own profile ----

    private static final String PROFILE_TAG = "ie_own_analyzer_button";

    /** A fragment resumed (ProfileSpoofHook's Fragment.performResume hook): your profile gets its button. */
    public static void resumed(Object frag) {
        // your own profile tab is an obfuscated fragment (UserDetailFragment is other profiles):
        // any fragment whose view holds the profile header's counts row
        if (!FeatureFlags.ownAnalyzer || !FeatureFlags.ownAnalyzerProfileButton || frag == null) return;
        try {
            Object v = frag.getClass().getMethod("getView").invoke(frag);
            if (!(v instanceof View root)) return;
            // the header binds a moment after resume; look twice
            // someone else's profile (your own tab is another fragment; yours opened from
            // elsewhere can be this one too, the click tells them apart)
            boolean other = USER_DETAIL.equals(frag.getClass().getName());
            if (other && !FeatureFlags.profileAnalyzer) return;
            Object shown = other ? frag : null;
            H.postDelayed(() -> profileButton(root, shown), 700);
            H.postDelayed(() -> profileButton(root, shown), 2500);
        } catch (Throwable t) {
            if (!loggedButton) { loggedButton = true; ModuleLog.line(TAG + "profile button: " + t.getClass().getSimpleName()); }
        }
    }

    private static volatile boolean loggedButton;
    private static int metricsId;

    private static final String USER_DETAIL = "com.instagram.profile.fragment.UserDetailFragment";

    @android.annotation.SuppressLint("DiscouragedApi")
    static void profileButton(View root, Object otherFrag) {
        boolean other = otherFrag != null;
        if (!root.isAttachedToWindow()) return;
        // the top bar of your own profile (next to Threads and the menu): a row of icons, so
        // nothing of Instagram's gets squeezed (the counts row loses its labels)
        if (metricsId == 0) metricsId = root.getResources().getIdentifier("right_action_bar_buttons", "id", root.getContext().getPackageName());
        // someone else's profile: its own top bar (yours stays loaded behind it)
        View bar = metricsId == 0 ? null : other ? root.findViewById(metricsId) : root.getRootView().findViewById(metricsId);
        if (!(bar instanceof android.widget.LinearLayout row)) return;
        if (!row.isShown() || (!other && !ProfileSpoofHook.ownProfileOnScreen(row))) return;
        if (!other && ownPic == null) headerPicture(root);
        if (row.findViewWithTag(PROFILE_TAG) != null) return;
        Context ctx = row.getContext();
        float d = ctx.getResources().getDisplayMetrics().density;
        android.widget.ImageView b = new android.widget.ImageView(ctx);
        b.setTag(PROFILE_TAG);
        try {
            b.setImageDrawable(ps.reso.instaeclipse.compat.XModuleResources
                    .createInstance(ps.reso.instaeclipse.Xposed.Module.moduleSourceDir, null)
                    .getDrawable(R.drawable.ic_ui_chart_analyzer, null)); // the module's own picture, not Instagram's
        } catch (Throwable t) {
            return;
        }
        boolean dark = (ctx.getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        b.setImageTintList(android.content.res.ColorStateList.valueOf(dark ? Color.WHITE : Color.BLACK));
        int p = Math.round(7 * d);
        b.setPadding(p, p, p, p);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(dark ? 0x33FFFFFF : 0x14000000);
        b.setBackground(bg);
        b.setContentDescription(I18n.t(ctx, other ? R.string.ig_pa_analyze : R.string.an_profile_button));
        java.lang.ref.WeakReference<Object> fragRef = new java.lang.ref.WeakReference<>(otherFrag);
        b.setOnClickListener(v -> {
            if (other && analyzeShownProfile(v, fragRef.get())) return;
            Bundle extras = new Bundle();
            String self = ProfileSpoofHook.selfId();
            if (self != null && self.matches("\\d{1,32}")) extras.putString("account", self);
            ps.reso.instaeclipse.utils.core.ModuleActivityLauncher.launch(v.getContext(),
                    ps.reso.instaeclipse.utils.ipc.BrokerPayload.ANALYZER, extras);
        });
        int size = Math.round(36 * d);
        android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(size, size);
        lp.gravity = Gravity.CENTER_VERTICAL;
        lp.setMarginStart(Math.round(10 * d)); // room from the account name beside it
        lp.setMarginEnd(Math.round(8 * d));
        row.addView(b, 0, lp);
        ModuleLog.line(TAG + "profile button added");
    }

    /**
     * The button on someone else's profile analyzes that profile (Profile analyzer). False when
     * the profile is yours after all, so the button opens your Analyzer instead.
     */
    private static boolean analyzeShownProfile(View v, Object frag) {
        try {
            Context c = v.getContext();
            while (!(c instanceof android.app.Activity) && c instanceof android.content.ContextWrapper w) c = w.getBaseContext();
            android.app.Activity a = c instanceof android.app.Activity act ? act
                    : ps.reso.instaeclipse.mods.ui.UIHookManager.getCurrentActivity();
            if (a == null) return false;
            String name = ps.reso.instaeclipse.mods.ui.ProfileMenuHook.profileUsername(a);
            Object user = frag != null ? ps.reso.instaeclipse.mods.ui.ProfileFollowsYouHook.viewedUser(frag) : null;
            if (user == null && name != null) user = ps.reso.instaeclipse.mods.ui.ProfileMenuHook.findUser(a, name);
            if (name == null && user != null) name = UserUtils.callUsernameGetter(user);
            String id = user != null ? FollowListExportHook.idOf(user) : null;
            String self = ProfileSpoofHook.selfId();
            if (id != null && id.equals(self)) return false;
            if (!FeatureFlags.profileAnalyzer) {
                // Profile analyzer was turned off: not your Analyzer either, the button just goes
                v.setVisibility(View.GONE);
                return true;
            }
            ProfileAnalyzer.start(a, user, name);
            return true;
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ analyze profile: " + t);
            return false;
        }
    }

    private static int avatarFrameId;

    /**
     * Your picture link from the picture in your profile header (Instagram's image view keeps the
     * link it shows): newer Instagram builds don't read it from your User model.
     */
    private static void headerPicture(View root) {
        try {
            if (avatarFrameId == 0) avatarFrameId = root.getResources().getIdentifier("row_profile_header_imageview_frame_layout", "id",
                    root.getContext().getPackageName());
            View frame = avatarFrameId != 0 ? root.getRootView().findViewById(avatarFrameId) : null;
            if (frame == null) return;
            java.util.ArrayDeque<View> views = new java.util.ArrayDeque<>();
            views.add(frame);
            while (!views.isEmpty()) {
                View v = views.poll();
                if (v instanceof android.widget.ImageView) {
                    String url = linkIn(v, 0, new java.util.IdentityHashMap<>());
                    if (url != null) { picture(url); return; }
                }
                if (v instanceof android.view.ViewGroup g) for (int i = 0; i < g.getChildCount(); i++) views.add(g.getChildAt(i));
            }
        } catch (Throwable ignored) { }
    }

    /** A picture link held in {@code o}'s fields, at most two objects deep. */
    private static String linkIn(Object o, int depth, java.util.Map<Object, Boolean> seen) {
        if (o == null || seen.put(o, Boolean.TRUE) != null) return null;
        for (Class<?> k = o.getClass(); k != null && k != Object.class && k != View.class; k = k.getSuperclass()) {
            for (java.lang.reflect.Field f : k.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
                Object v;
                try { f.setAccessible(true); v = f.get(o); } catch (Throwable t) { continue; }
                if (v instanceof String str) {
                    if (MediaIndex.pictureLink(str) != null) return str;
                } else if (depth < 2 && v != null && !(v instanceof View) && !(v instanceof android.graphics.Bitmap)
                        && !(v instanceof android.graphics.drawable.Drawable) && !(v instanceof Context)
                        && v.getClass().getName().startsWith("X.")) {
                    String in = linkIn(v, depth + 1, seen);
                    if (in != null) return in;
                }
            }
        }
        return null;
    }

    /** Followers history checked your whole Followers list: the Analyzer gets it too. */
    static void wholeFollowers(Context ctx, String self, Map<String, String[]> users) {
        if (!FeatureFlags.ownAnalyzer || self == null) return;
        if (!isComplete(followers, users.size()) && followers >= 0) return;
        send(ctx, self, "followers", users, true, "followers history");
    }
}
