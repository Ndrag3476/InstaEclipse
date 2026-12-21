package ps.reso.instaeclipse.mods.misc;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;

import ps.reso.instaeclipse.utils.core.IgModels;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.Adapter;
import android.widget.FrameLayout;
import android.widget.HeaderViewListAdapter;
import android.widget.TextView;
import android.widget.Toast;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Date;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.ModuleLog;
import ps.reso.instaeclipse.utils.users.UserUtils;

/**
 * Export a followers / following list to CSV (#224).
 *
 * FollowListFragment = class whose method uses "Invalid entry type for FollowListFragment"
 * (X.0D9r on 452, X.0D96 on 451). After its onViewCreated a small "Export CSV" pill is added;
 * on tap, every com.instagram.user.model.User held by the list's adapter (the ListView inside
 * the fragment) is written as username,full_name,id. No scrolling: on tap, IG's own list pager
 * (X.0DRF on 452: fragment field with isLoading(), next max_id in its String field) is asked for the
 * next page until there is no next_max_id - IG sends the API requests and parses each page into the
 * adapter - then every user in the adapter's row lists is written (so the profile owner and the
 * logged-in user, held in plain fields, are left out). A progress dialog keeps the user on the list
 * (IG's pager only runs while it is open); "Stop & save" ends early.
 *
 * Followers history: on your own Followers tab a "Followers history" pill loads the whole list the
 * same way and hands it to FollowersHistory (compared with the last check: who unfollowed / followed).
 * Own Followers tab = the fragment's FollowListFragment.FollowListData argument holds the FOLLOWERS
 * entry of IG's list-type enum (constant names are kept) and a String equal to your user id, which is
 * the part after ':' of the IgSessionManager.SESSION_TOKEN_KEY argument. Only a list that loaded to
 * the end (no next_max_id, not stopped) is compared.
 */
public class FollowListExportHook {

    private static final String TAG = "(InstaEclipse | FollowExport) ";
    private static Method fullNameGetter;
    private static volatile boolean loading;

    public void install(DexKitBridge bridge, ClassLoader cl) {
        try {
            Class<?> frag = findFragment(bridge, cl);
            if (frag == null) { ModuleLog.line(TAG + "❌ FollowListFragment not found"); FeatureStatusTracker.setMissing("FollowListExport"); FeatureStatusTracker.setMissing("FollowersHistory"); return; }
            for (MethodData md : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                    .declaredClass(IgModels.userClassName()).paramCount(0).returnType("java.lang.String").usingNumbers(-1677176261)))) {
                fullNameGetter = md.getMethodInstance(cl); // "full_name".hashCode()
                break;
            }
            Method ovc = null;
            for (Class<?> c = frag; c != null && ovc == null; c = c.getSuperclass()) {
                try { ovc = c.getDeclaredMethod("onViewCreated", View.class, android.os.Bundle.class); } catch (NoSuchMethodException ignored) {}
            }
            if (ovc == null) { ModuleLog.line(TAG + "❌ onViewCreated not found"); FeatureStatusTracker.setMissing("FollowListExport"); FeatureStatusTracker.setMissing("FollowersHistory"); return; }
            fragClass = frag;
            XposedBridge.hookMethod(ovc, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                    if ((!FeatureFlags.followListExport && !FeatureFlags.followersHistory && !FeatureFlags.profileAnalyzer
                            && !FeatureFlags.ownAnalyzer) || !fragClass.isInstance(param.thisObject)) return;
                    if (param.args[0] instanceof View root) {
                        live.put(param.thisObject, root);
                        Object frag = param.thisObject;
                        root.post(() -> {
                            if (FeatureFlags.ownAnalyzer) OwnAnalyzer.watchList(root, frag);
                            if (FeatureFlags.profileAnalyzer) {
                                ListInfo info = listInfo(frag);
                                if (info != null) {
                                    ps.reso.instaeclipse.utils.users.WatchlistStore.setSelf(root.getContext().getApplicationContext(), info.self);
                                }
                            }
                            ensureUnifiedPill(root);
                        });
                    }
                }
            });
            try { findPager(bridge, cl); } catch (Throwable t) { ModuleLog.line(TAG + "⚠️ pager: " + t); }
            ModuleLog.line(TAG + "✅ " + frag.getName() + " fullName=" + (fullNameGetter != null));
            FeatureStatusTracker.setHooked("FollowListExport");
            FeatureStatusTracker.setHooked("FollowersHistory");
            FeatureStatusTracker.setHooked("ProfileAnalyzer");
            OwnAnalyzer.ready();
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ " + t);
        }
    }

    /** IG <= 452: the only user of "Invalid entry type for FollowListFragment". IG 457 throws a
     *  generic "Invalid entry type" there, so fall back to the fragment's own analytics/arguments
     *  strings, keeping only a Fragment subclass that declares onViewCreated (the arguments
     *  builder X.0E7E uses the same strings). */
    /** Old anchor (substring match, IG <= 452) first, then the exact 457 strings. */
    static final String LEGACY_ANCHOR = "Invalid entry type for FollowListFragment";
    static final String[] EXACT_ANCHORS = {"FollowListFragment", "FollowListFragment.LazyLoading"};

    private static Class<?> findFragment(DexKitBridge bridge, ClassLoader cl) throws Throwable {
        for (MethodData md : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                .usingStrings(LEGACY_ANCHOR)))) {
            return cl.loadClass(md.getClassName());
        }
        Class<?> fragmentBase = cl.loadClass("androidx.fragment.app.Fragment");
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String anchor : EXACT_ANCHORS) {
            for (MethodData md : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                    .usingEqStrings(List.of(anchor))))) {
                if (!seen.add(md.getClassName())) continue;
                Class<?> c;
                try { c = cl.loadClass(md.getClassName()); } catch (Throwable t) { continue; }
                if (!fragmentBase.isAssignableFrom(c)) continue;
                try { c.getDeclaredMethod("onViewCreated", View.class, android.os.Bundle.class); }
                catch (NoSuchMethodException e) { continue; }
                return c;
            }
        }
        return null;
    }

    /** Live list fragments → their root view (followers / following / mutual tabs each have one). */
    private static final Map<Object, View> live = Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /** The tab whose list is on screen right now. The tab pager keeps neighbouring tabs attached
     *  (isShown() is true for them too), so take the one with the largest on-screen area. */
    static Object[] visibleList() {
        Object[] best = null;
        long bestArea = 0;
        android.graphics.Rect rc = new android.graphics.Rect();
        synchronized (live) {
            for (Map.Entry<Object, View> e : live.entrySet()) {
                View r = e.getValue();
                if (r == null || !r.isShown() || findList(r) == null || !r.getGlobalVisibleRect(rc)) continue;
                long area = (long) rc.width() * rc.height();
                if (area > bestArea) { bestArea = area; best = new Object[]{e.getKey(), r}; }
            }
        }
        return best;
    }

    private static final String UNIFIED_PILL_TAG = "ie_follow_actions";

    /** Single 1.0 floating pill for follow-list tools (Export CSV, Followers history, Analyze, Full update). */
    private static void ensureUnifiedPill(View root) {
        if (!FeatureFlags.followListExport && !FeatureFlags.followersHistory
                && !FeatureFlags.profileAnalyzer
                && !(FeatureFlags.ownAnalyzer && FeatureFlags.ownAnalyzerFullUpdate)) return;
        View host = root;
        while (host != null && !(host instanceof FrameLayout)) host = host.getParent() instanceof View p ? p : null;
        if (!(host instanceof FrameLayout g) || g.findViewWithTag(UNIFIED_PILL_TAG) != null) return;

        android.content.Context ctx = root.getContext();
        float d = ctx.getResources().getDisplayMetrics().density;
        boolean dark = (ctx.getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        int surface = dark ? 0xF51C2126 : 0xF7FFF8F8;
        int border = dark ? 0x33FFFFFF : 0x1F000000;
        int textCol = dark ? 0xFFF5F5F5 : 0xFF111111;
        int accent = ps.reso.instaeclipse.mods.ui.theme.IgThemeEngine.accentOr(dark ? 0xFFFFB1C2 : 0xFF9A3D58);

        boolean onlyExport = FeatureFlags.followListExport && !FeatureFlags.followersHistory
                && !FeatureFlags.profileAnalyzer && !(FeatureFlags.ownAnalyzer && FeatureFlags.ownAnalyzerFullUpdate);
        int iconRes = onlyExport ? R.drawable.m3_save : R.drawable.m3_tune;
        String label = I18n.t(ctx, onlyExport ? R.string.ig_follow_export : R.string.ig_follow_list_tools);

        android.widget.LinearLayout pill = new android.widget.LinearLayout(ctx);
        ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.markModuleDialogView(pill);
        pill.setTag(UNIFIED_PILL_TAG);
        pill.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setMinimumHeight((int) (48 * d));
        pill.setPadding((int) (16 * d), (int) (10 * d), (int) (18 * d), (int) (10 * d));
        ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(surface);
            bg.setCornerRadius(24 * d);
            bg.setStroke(Math.max(1, (int) d), border);
            pill.setBackground(bg);
            android.graphics.drawable.Drawable ic = I18n.drawable(ctx, iconRes);
            if (ic != null) {
                android.widget.ImageView iv = new android.widget.ImageView(ctx);
                iv.setImageDrawable(ic);
                iv.setImageTintList(android.content.res.ColorStateList.valueOf(accent));
                iv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                android.widget.LinearLayout.LayoutParams ilp =
                        new android.widget.LinearLayout.LayoutParams((int) (20 * d), (int) (20 * d));
                ilp.setMarginEnd((int) (8 * d));
                pill.addView(iv, ilp);
            }
            TextView tv = new TextView(ctx);
            tv.setText(label);
            tv.setTextColor(textCol);
            tv.setTextSize(14);
            tv.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            pill.addView(tv);
        });
        pill.setElevation(4 * d);
        pill.setClickable(true);
        pill.setFocusable(true);

        pill.setOnClickListener(v -> openUnifiedActions(v));

        int baseBottom = (int) (16 * d);
        int baseEnd = (int) (16 * d);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
        lp.bottomMargin = baseBottom + bottomInsetOf(g);
        lp.setMarginEnd(baseEnd);
        final boolean isRtl = ctx.getResources().getConfiguration().getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        pill.setOnApplyWindowInsetsListener((v, insets) -> {
            int bottom = 0, left = 0, right = 0;
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(
                        android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
                bottom = bars.bottom;
                left = bars.left;
                right = bars.right;
            } else {
                bottom = insets.getSystemWindowInsetBottom();
                left = insets.getSystemWindowInsetLeft();
                right = insets.getSystemWindowInsetRight();
            }
            if (v.getLayoutParams() instanceof FrameLayout.LayoutParams flp) {
                flp.bottomMargin = baseBottom + bottom;
                flp.setMarginEnd(baseEnd + (isRtl ? left : right));
                v.setLayoutParams(flp);
            }
            return insets;
        });
        g.addView(pill, lp);
        pill.bringToFront();
        pill.requestApplyInsets();
    }

    private static int bottomInsetOf(View v) {
        try {
            android.view.WindowInsets insets = v.getRootWindowInsets();
            if (insets == null) return 0;
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                return insets.getInsets(android.view.WindowInsets.Type.systemBars()
                        | android.view.WindowInsets.Type.displayCutout()).bottom;
            }
            return insets.getSystemWindowInsetBottom();
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static void openUnifiedActions(View trigger) {
        if (loading) { loading = false; return; }
        android.content.Context ctx = trigger.getContext();
        Object[] vis = visibleList();
        if (vis == null) {
            ps.reso.instaeclipse.utils.toast.IeToast.makeText(ctx, I18n.t(ctx, R.string.ig_follow_export_none), Toast.LENGTH_SHORT).show();
            return;
        }
        Object frag = vis[0];
        View listRoot = (View) vis[1];
        ListInfo info = listInfo(frag);
        String ownFollowersSelf = FeatureFlags.followersHistory ? ownFollowersOf(frag) : null;

        java.util.ArrayList<CharSequence> labels = new java.util.ArrayList<>();
        java.util.ArrayList<Integer> icons = new java.util.ArrayList<>();
        java.util.ArrayList<Runnable> actions = new java.util.ArrayList<>();

        if (FeatureFlags.followListExport) {
            labels.add(I18n.t(ctx, R.string.ig_follow_export));
            icons.add(R.drawable.m3_save);
            actions.add(() -> loadAll(listRoot, frag, R.string.ig_follow_export, complete -> export(listRoot, frag)));
        }
        if (ownFollowersSelf != null) {
            final String selfId = ownFollowersSelf;
            labels.add(I18n.t(ctx, R.string.ig_followers_history));
            icons.add(R.drawable.m3_users);
            actions.add(() -> loadAll(listRoot, frag, R.string.ig_followers_history, complete -> checkHistory(listRoot, selfId, complete)));
        }
        if (FeatureFlags.profileAnalyzer && info != null && info.type != null) {
            labels.add(I18n.t(ctx, R.string.ig_pa_analyze));
            icons.add(R.drawable.ic_ui_chart_analyzer);
            actions.add(() -> ProfileAnalyzer.startFromList(trigger, info));
        }
        if (FeatureFlags.ownAnalyzer && FeatureFlags.ownAnalyzerFullUpdate
                && info != null && info.type != null && info.self != null && info.self.equals(info.owner)) {
            labels.add(I18n.t(ctx, R.string.an_full_update));
            icons.add(R.drawable.m3_restart);
            actions.add(() -> OwnAnalyzer.triggerFullUpdate(ctx));
        }

        if (actions.isEmpty()) {
            int msg = FeatureFlags.followersHistory
                    ? R.string.ig_followers_history_wrong_tab : R.string.ig_pa_wrong_tab;
            ps.reso.instaeclipse.utils.toast.IeToast.makeText(ctx, I18n.t(ctx, msg), Toast.LENGTH_SHORT).show();
            return;
        }
        if (actions.size() == 1) {
            actions.get(0).run();
            return;
        }
        int[] iconArr = new int[icons.size()];
        for (int i = 0; i < icons.size(); i++) iconArr[i] = icons.get(i);
        new ps.reso.instaeclipse.utils.dialog.IeDialog(ctx)
                .title(I18n.t(ctx, R.string.ig_follow_list_tools))
                .choicesWithIcons(labels.toArray(new CharSequence[0]), iconArr, -1,
                        which -> actions.get(which).run())
                .show();
    }

    // ---- Paging: drive IG's own pager (no scrolling) and read every parsed page response ----

    private static Class<?> fragClass;
    private static Field pagerField, nextMaxIdField;
    private static Method pagerIsLoading, pagerLoadMore;

    /** IG's own list pager: fragment field whose class has isLoading() and keeps the next max_id in a
     *  String field; its "load more if idle" method (no-arg void, checks the lifecycle first) sends the
     *  next /friendships/<id>/following|followers/ page request. */
    private static void findPager(DexKitBridge bridge, ClassLoader cl) throws Throwable {
        // pager = fragment field whose class has isLoading() and keeps the next max_id in a String field
        for (Class<?> c = fragClass; c != null && pagerField == null; c = c.getSuperclass())
            for (Field f : c.getDeclaredFields()) {
                try {
                    Method il = f.getType().getDeclaredMethod("isLoading");
                    if (il.getReturnType() != boolean.class) continue;
                    for (Field sf : f.getType().getDeclaredFields())
                        if (sf.getType() == String.class && !Modifier.isStatic(sf.getModifiers())) { sf.setAccessible(true); nextMaxIdField = sf; }
                    if (nextMaxIdField == null) continue;
                    f.setAccessible(true);
                    pagerField = f;
                    pagerIsLoading = il;
                    break;
                } catch (NoSuchMethodException ignored) {}
            }
        if (pagerField != null) {
            // "load more if idle": the no-arg void method that checks the lifecycle first
            for (MethodData md : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                    .declaredClass(pagerField.getType().getName()).paramCount(0).returnType("void")
                    .addInvoke(MethodMatcher.create().name("getLifecycle"))))) {
                pagerLoadMore = md.getMethodInstance(cl);
                break;
            }
        }
        ModuleLog.line(TAG + "pager=" + (pagerField != null ? pagerField.getType().getName() : null)
                + " loadMore=" + (pagerLoadMore != null ? pagerLoadMore.getName() : null));
    }

    /** Ask IG's pager for the next page until next_max_id is gone, then run {@code done} (true when
     *  the list loaded to the end). The pager only works while the list screen is resumed, so a
     *  non-cancelable progress dialog keeps the user here; its button (or a second tap on the pill)
     *  stops early. */
    private static void loadAll(View root, Object frag, int titleRes, java.util.function.Consumer<Boolean> done) {
        loadAll(root, frag, I18n.t(root.getContext(), titleRes), done);
    }

    static void loadAll(View root, Object frag, CharSequence title, java.util.function.Consumer<Boolean> done) {
        Object pager = null;
        try { if (pagerField != null) pager = pagerField.get(frag); } catch (Throwable ignored) {}
        if (pager == null || pagerLoadMore == null) { done.accept(false); return; }
        loading = true;
        final Object pg = pager;
        Handler h = new Handler(Looper.getMainLooper());
        ps.reso.instaeclipse.utils.dialog.IeDialog dlg = progressDialog(root.getContext(), title);
        new Runnable() {
            int idle = 0, ticks = 0;
            long idleSince = 0;
            int lastN = -1;
            final long t0 = android.os.SystemClock.uptimeMillis();
            boolean first = true;
            boolean stopped = false;
            @Override public void run() {
                boolean more = false;
                try {
                    // isLoading() is the footer-spinner flag (true while more pages exist), so don't gate
                    // on it: the load-more method itself skips when a request is in flight or failed.
                    more = nextMaxIdField.get(pg) != null;
                    if (more) pagerLoadMore.invoke(pg);
                    if (first) { first = false; ModuleLog.line(TAG + "pager start: more=" + more); }
                } catch (Throwable t) {
                    ModuleLog.line(TAG + "⚠️ pager: " + t);
                    loading = false;
                    stopped = true;
                }
                // the end: no next page for a full second (the pager can clear it for a moment)
                long now = android.os.SystemClock.uptimeMillis();
                if (more) idleSince = 0; else if (idleSince == 0) idleSince = now;
                idle = idleSince != 0 && now - idleSince >= 1000 ? 2 : 0;
                ticks++;
                AbsListView lv = findList(root);
                int n = lv != null && lv.getAdapter() != null ? lv.getAdapter().getCount() : 0;
                if (dlg != null && n != lastN) dlg.message(I18n.t(root.getContext(), R.string.ig_follow_export_loading, n));
                lastN = n;
                if (!loading || idle >= 2 || !root.isAttachedToWindow()) {
                    // complete = the pager ran out of pages on its own (not stopped, still on screen)
                    boolean complete = loading && idle >= 2 && !stopped && root.isAttachedToWindow();
                    ModuleLog.line(TAG + "loadAll: rows=" + n + " ticks=" + ticks + " ms=" + (android.os.SystemClock.uptimeMillis() - t0) + " complete=" + complete);
                    loading = false;
                    try { if (dlg != null) dlg.dismiss(); } catch (Throwable ignored) {}
                    done.accept(complete);
                    return;
                }
                // ask again soon: the pager skips the call while a page is still on its way, so
                // the next page goes out right after the last one arrives (like a fast scroll)
                h.postDelayed(this, 150);
            }
        }.run();
    }

    /**
     * Analyzer full update: like {@link #loadAll}, but at a person's pace. One page is asked for,
     * then nothing for {@code delayMs} plus up to {@code jitterMs}; at most {@code maxPages} pages.
     * A page that doesn't arrive (an error, a limit, a check by Instagram) ends it at once, as
     * incomplete: it is never asked for again in a loop.
     */
    /** The last paced run: how many pages it asked for, and whether it stopped for safety. */
    static volatile int lastPacedPages;
    static volatile boolean lastPacedSafetyStop;

    static void loadAllPaced(View root, Object frag, CharSequence title, long delayMs, long jitterMs, int maxPages,
                             java.util.function.Consumer<Boolean> done) {
        Object pager = null;
        try { if (pagerField != null) pager = pagerField.get(frag); } catch (Throwable ignored) {}
        if (pager == null || pagerLoadMore == null) { done.accept(false); return; }
        loading = true;
        lastPacedPages = 0;
        lastPacedSafetyStop = false;
        final Object pg = pager;
        Handler h = new Handler(Looper.getMainLooper());
        java.util.Random random = new java.util.Random();
        ps.reso.instaeclipse.utils.dialog.IeDialog dlg = progressDialog(root.getContext(), title);
        new Runnable() {
            int pages = 0, rowsBefore = -1, waits = 0;
            boolean asked = false;
            @Override public void run() {
                boolean finished = false, complete = false;
                try {
                    int rows = rowCount(root);
                    Object next = nextMaxIdField.get(pg);
                    android.app.Activity front = ps.reso.instaeclipse.mods.ui.UIHookManager.getCurrentActivity();
                    String frontName = front != null ? front.getClass().getName().toLowerCase(java.util.Locale.ROOT) : "";
                    if (frontName.contains("challenge") || frontName.contains("checkpoint") || frontName.contains("loggedout")) {
                        // Instagram asks the user to confirm something: stop at once and stay stopped
                        ModuleLog.line(TAG + "paced: Instagram check on screen, stopping");
                        lastPacedSafetyStop = true;
                        finished = true;
                    } else if (!loading || !root.isAttachedToWindow()) finished = true;
                    else if (next == null) {
                        finished = true;
                        complete = true;
                    } else if (asked && rows <= rowsBefore) {
                        // the page hasn't arrived: wait a little, then stop for good
                        if (++waits >= 3) {
                            ModuleLog.line(TAG + "paced: page " + pages + " did not arrive, stopping");
                            lastPacedSafetyStop = true;
                            finished = true;
                        }
                    } else if (pages >= maxPages) {
                        finished = true;
                    } else {
                        waits = 0;
                        rowsBefore = rows;
                        asked = true;
                        pages++;
                        pagerLoadMore.invoke(pg);
                    }
                    if (dlg != null) dlg.message(I18n.t(root.getContext(), R.string.ig_follow_export_loading, rows));
                } catch (Throwable t) {
                    ModuleLog.line(TAG + "paced: " + t.getClass().getSimpleName());
                    finished = true;
                }
                if (finished) {
                    loading = false;
                    try { if (dlg != null) dlg.dismiss(); } catch (Throwable ignored) {}
                    ModuleLog.line(TAG + "paced: " + pages + " pages, complete=" + complete);
                    lastPacedPages = pages;
                    done.accept(complete);
                    return;
                }
                long wait = waits > 0 ? 2500 : delayMs + (long) (random.nextDouble() * jitterMs);
                // a longer break now and then, as a person reading the list would take
                if (waits == 0 && pages > 0 && pages % (8 + random.nextInt(5)) == 0) wait += 20_000 + random.nextInt(20_000);
                h.postDelayed(this, wait);
            }
        }.run();
    }

    /** How many rows the list's adapter holds now (cheap; no walk through the users). */
    static int rowCount(View root) {
        AbsListView lv = findList(root);
        return lv != null && lv.getAdapter() != null ? lv.getAdapter().getCount() : 0;
    }

    /** True when Instagram's pager for this tab has no next page (the list is loaded to its end). */
    static boolean atEnd(Object frag) {
        try {
            Object pager = pagerField != null ? pagerField.get(frag) : null;
            return pager != null && nextMaxIdField != null && nextMaxIdField.get(pager) == null;
        } catch (Throwable t) {
            return false;
        }
    }

    private static void writeCsv(android.content.Context ctx, Map<String, String[]> users, String file) {
        try {
            StringBuilder csv = new StringBuilder("username,full_name,id\n");
            for (String[] u : users.values()) csv.append(q(u[0])).append(',').append(q(u[1])).append(',').append(q(u[2])).append('\n');
            csv.append(ps.reso.instaeclipse.utils.core.ExportBrand.csvFooter());
            try (OutputStream out = ps.reso.instaeclipse.mods.media.FeedVideoDownloadHook.openExport(ctx, file, "text/csv")) {
                out.write(new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF}); // UTF-8 BOM for Excel
                out.write(csv.toString().getBytes(StandardCharsets.UTF_8));
            }
            ModuleLog.line(TAG + "exported " + users.size() + " users");
            new Handler(Looper.getMainLooper()).post(() ->
                    ps.reso.instaeclipse.utils.toast.IeToast.makeText(ctx, I18n.t(ctx, R.string.ig_follow_export_done, users.size(), file), Toast.LENGTH_LONG).show());
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ export: " + t);
        }
    }

    private static ps.reso.instaeclipse.utils.dialog.IeDialog progressDialog(android.content.Context c, int titleRes) {
        return progressDialog(c, I18n.t(c, titleRes));
    }

    private static ps.reso.instaeclipse.utils.dialog.IeDialog progressDialog(android.content.Context c, CharSequence title) {
        try {
            // the Activity that hosts the list (UIHookManager's current one can be a different, hidden one)
            android.content.Context ctx = c;
            while (!(ctx instanceof Activity) && ctx instanceof android.content.ContextWrapper w && w.getBaseContext() != null) ctx = w.getBaseContext();
            if (!(ctx instanceof Activity)) {
                Activity act = ps.reso.instaeclipse.mods.ui.UIHookManager.getCurrentActivity();
                ctx = act != null ? act : c;
            }
            ps.reso.instaeclipse.utils.dialog.IeDialog d = new ps.reso.instaeclipse.utils.dialog.IeDialog(ctx)
                    .title(title.toString())
                    .message(I18n.t(ctx, R.string.ig_follow_export_loading, 0))
                    .cancelable(false); // leaving the list would stop IG's pager
            android.widget.ProgressBar bar = new android.widget.ProgressBar(d.ctx, null, android.R.attr.progressBarStyleHorizontal);
            bar.setIndeterminate(true);
            ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(
                    () -> bar.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(d.accent)));
            d.view(bar);
            d.primary(I18n.t(ctx, R.string.ig_follow_export_stop), () -> loading = false);
            d.onClose(() -> loading = false);
            d.show();
            ModuleLog.line(TAG + "progress dialog on " + ctx.getClass().getName());
            return d;
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ dialog: " + t);
            return null;
        }
    }

    /** Every user of the pages IG has received, as held by the list's adapter. */
    static Map<String, String[]> listUsers(View root) {
        AbsListView list = findList(root);
        Adapter ad = list != null ? list.getAdapter() : null;
        if (ad instanceof HeaderViewListAdapter h) ad = h.getWrappedAdapter();
        if (ad == null) return new LinkedHashMap<>();
        // The list's own rows first: users in a list the adapter holds directly. "Suggested for you"
        // sits in a separate helper object of the adapter, so it is left out. Another layout
        // that finds nobody this way keeps the wider walk used before.
        Map<String, String[]> rows = collect(ad, true, true);
        return !rows.isEmpty() ? rows : collect(ad, true, false);
    }

    /** Only users in a list the adapter holds directly: the list's own rows, never the wider walk. */
    static Map<String, String[]> listRows(View root) {
        AbsListView list = findList(root);
        Adapter ad = list != null ? list.getAdapter() : null;
        if (ad instanceof HeaderViewListAdapter h) ad = h.getWrappedAdapter();
        return ad != null ? collect(ad, true, true) : new LinkedHashMap<>();
    }

    private static void export(View root, Object frag) {
        Map<String, String[]> users = listUsers(root);
        if (users.isEmpty()) {
            ps.reso.instaeclipse.utils.toast.IeToast.makeText(root.getContext(), I18n.t(root.getContext(), R.string.ig_follow_export_none), Toast.LENGTH_SHORT).show();
            return;
        }
        Activity act = ps.reso.instaeclipse.mods.ui.UIHookManager.getCurrentActivity();
        android.content.Context ctx = act != null ? act : root.getContext();
        String file = "follow_list_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".csv";
        new Thread(() -> writeCsv(ctx, users, file)).start();
    }

    // ---- Followers history ----

    /** Your user id when {@code frag} is your own Followers tab, else null. */
    private static String ownFollowersOf(Object frag) {
        try {
            android.os.Bundle b = (android.os.Bundle) frag.getClass().getMethod("getArguments").invoke(frag);
            if (b == null) return null;
            Object token = b.get("IgSessionManager.SESSION_TOKEN_KEY");
            Object data = b.get("FollowListFragment.FollowListData");
            if (!(token instanceof String t) || data == null) return null;
            String self = t.substring(t.lastIndexOf(':') + 1);
            boolean followers = false, own = false;
            for (Field f : data.getClass().getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                f.setAccessible(true);
                Object v = f.get(data);
                if (v instanceof Enum<?> e && e.name().equals("FOLLOWERS")) followers = true;
                if (self.equals(v)) own = true;
            }
            return followers && own && self.matches("\\d+") ? self : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void checkHistory(View root, String self, boolean complete) {
        Activity act = ps.reso.instaeclipse.mods.ui.UIHookManager.getCurrentActivity();
        android.content.Context ctx = act != null ? act : root.getContext();
        // Only the list's own rows: under an empty or short list Instagram shows "Suggested for
        // you", and those accounts are not followers. The exact count on the Followers tab says
        // how many there should be (0 means an empty list really is the whole list).
        int[] tabs = OwnAnalyzer.readTabCounts(root);
        int count = tabs != null ? tabs[0] : -1;
        Map<String, String[]> found = OwnAnalyzer.ownRows(root, count);
        Map<String, String[]> list = found != null ? found : new LinkedHashMap<>();
        boolean whole = complete && found != null
                && (count < 0 ? !list.isEmpty() : OwnAnalyzer.isComplete(count, list.size()));
        Map<String, String[]> users = new LinkedHashMap<>();
        for (Map.Entry<String, String[]> e : list.entrySet()) {
            String id = e.getValue()[2];
            if (id != null) users.put(id, new String[]{e.getValue()[0], e.getValue()[1]});
        }
        new Thread(() -> {
            ps.reso.instaeclipse.utils.users.FollowersHistory.State state =
                    ps.reso.instaeclipse.utils.users.FollowersHistory.load(ctx, self);
            ps.reso.instaeclipse.utils.users.FollowersHistory.Result result = null;
            String error = null;
            if (whole) {
                OwnAnalyzer.wholeFollowers(ctx, self, list);
                result = ps.reso.instaeclipse.utils.users.FollowersHistory.apply(state, users, System.currentTimeMillis());
                try {
                    ps.reso.instaeclipse.utils.users.FollowersHistory.save(ctx, self, state);
                } catch (Throwable t) {
                    error = t.toString();
                    ModuleLog.line(TAG + "❌ history save: " + t);
                }
                ModuleLog.line(TAG + "history: " + users.size() + " followers, " + result.added.size() + " new events"
                        + (result.first ? " (first check)" : ""));
            } else {
                ModuleLog.line(TAG + "history: list incomplete (" + users.size() + " of " + count + "), not compared");
            }
            final ps.reso.instaeclipse.utils.users.FollowersHistory.Result r = result;
            final String err = error;
            new Handler(Looper.getMainLooper()).post(() -> showHistory(ctx, self, state, r, whole, err));
        }).start();
    }

    private static void showHistory(android.content.Context ctx, String self,
                                    ps.reso.instaeclipse.utils.users.FollowersHistory.State state,
                                    ps.reso.instaeclipse.utils.users.FollowersHistory.Result r,
                                    boolean compared, String error) {
        try {
            java.text.DateFormat df = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT);
            ps.reso.instaeclipse.utils.dialog.IeDialog dlg = new ps.reso.instaeclipse.utils.dialog.IeDialog(ctx)
                    .title(I18n.t(ctx, R.string.ig_followers_history));
            String head;
            if (!compared) head = I18n.t(ctx, R.string.ig_followers_history_partial);
            else if (r.first) head = I18n.t(ctx, R.string.ig_followers_history_first, r.count);
            else {
                int lost = 0, gained = 0;
                for (ps.reso.instaeclipse.utils.users.FollowersHistory.Event e : r.added)
                    if (ps.reso.instaeclipse.utils.users.FollowersHistory.LOST.equals(e.type)) lost++; else gained++;
                head = I18n.t(ctx, R.string.ig_followers_history_changes, df.format(new Date(r.previousCheck)), lost, gained);
            }
            int weekLost = 0, weekGained = 0;
            long weekAgo = System.currentTimeMillis() - 7L * 24 * 3_600_000L;
            for (ps.reso.instaeclipse.utils.users.FollowersHistory.Event e : state.events) {
                if (e.ts < weekAgo) continue;
                if (ps.reso.instaeclipse.utils.users.FollowersHistory.LOST.equals(e.type)) weekLost++; else weekGained++;
            }
            if (!state.events.isEmpty()) head += "\n" + I18n.t(ctx, R.string.ig_followers_history_week, weekLost, weekGained);
            if (state.lastCheck > 0)
                head += "\n" + I18n.t(ctx, R.string.ig_followers_history_summary, state.users.size(), df.format(new Date(state.lastCheck)));
            if (error != null) head += "\n⚠️ " + error;
            dlg.message(head);

            ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            if (state.events.isEmpty()) {
                TextView empty = new TextView(dlg.ctx);
                empty.setText(I18n.t(ctx, R.string.ig_followers_history_empty));
                empty.setTextColor(dlg.sub);
                empty.setTextSize(14);
                dlg.view(empty);
            } else {
                int lostCol = dlg.dark ? 0xFFFF6B60 : 0xFFBA1A1A;
                int gainedCol = dlg.dark ? 0xFF4CC38A : 0xFF1F7A4D;
                android.widget.LinearLayout rows = new android.widget.LinearLayout(dlg.ctx);
                rows.setOrientation(android.widget.LinearLayout.VERTICAL);
                int shown = 0;
                for (ps.reso.instaeclipse.utils.users.FollowersHistory.Event e : state.events) {
                    if (shown++ >= 300) break;
                    boolean lost = ps.reso.instaeclipse.utils.users.FollowersHistory.LOST.equals(e.type);
                    android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder();
                    sb.append(lost ? "− " : "+ ");
                    sb.append("@").append(e.username != null ? e.username : e.id);
                    sb.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, sb.length(), 0);
                    if (e.fullName != null && !e.fullName.isEmpty()) sb.append("  ").append(e.fullName);
                    int start = sb.length();
                    sb.append("\n").append(I18n.t(ctx, lost ? R.string.ig_followers_history_unfollowed : R.string.ig_followers_history_followed))
                            .append(" · ").append(df.format(new Date(e.ts)));
                    sb.setSpan(new android.text.style.ForegroundColorSpan(lost ? lostCol : gainedCol), start, sb.length(), 0);
                    sb.setSpan(new android.text.style.RelativeSizeSpan(0.85f), start, sb.length(), 0);
                    TextView row = new TextView(dlg.ctx);
                    row.setText(sb);
                    row.setTextColor(dlg.text);
                    row.setTextSize(14);
                    row.setPadding(0, dlg.dp(6), 0, dlg.dp(6));
                    row.setTextIsSelectable(true);
                    rows.addView(row);
                }
                dlg.view(rows);
                TextView note = new TextView(dlg.ctx);
                note.setText(I18n.t(ctx, R.string.ig_followers_history_note));
                note.setTextColor(dlg.sub);
                note.setTextSize(12);
                dlg.view(note);
            }
            });
            if (state.lastCheck > 0) {
                dlg.secondary(I18n.t(ctx, R.string.ig_followers_history_clear), () ->
                        new Thread(() -> ps.reso.instaeclipse.utils.users.FollowersHistory.clear(ctx, self)).start());
            }
            dlg.show();
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ history dialog: " + t);
        }
    }

    private static String q(String s) {
        if (s == null) return "";
        return s.contains(",") || s.contains("\"") || s.contains("\n") ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }

    private static AbsListView findList(View root) {
        ArrayDeque<View> st = new ArrayDeque<>();
        st.push(root);
        while (!st.isEmpty()) {
            View v = st.pop();
            if (v instanceof AbsListView l && l.isShown()) return l;
            if (v instanceof ViewGroup g) for (int i = 0; i < g.getChildCount(); i++) st.push(g.getChildAt(i));
        }
        return null;
    }

    /** id → {username, full name, id} for every User reachable from the adapter, in order. */
    private static Map<String, String[]> collect(Object adapter, boolean rowsOnly, boolean adapterListsOnly) {
        Map<String, String[]> out = new LinkedHashMap<>();
        Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        ArrayDeque<Object[]> q = new ArrayDeque<>();
        q.add(new Object[]{adapter, 0, false}); // {object, depth, reached through a List/Map (= a row)}
        while (!q.isEmpty() && seen.size() < 20000) {
            Object[] e = q.poll();
            Object o = e[0];
            int d = (int) e[1];
            boolean row = (boolean) e[2];
            if (o == null || !seen.add(o)) continue;
            if (o instanceof List<?> l) { for (Object it : l) q.add(new Object[]{it, d + 1, true}); continue; }
            if (o instanceof Map<?, ?> m) { for (Object it : m.values()) q.add(new Object[]{it, d + 1, true}); continue; }
            if (IgModels.isUserClass(o.getClass().getName())) {
                if (rowsOnly && !row) continue; // the profile owner / logged-in user held in plain fields, not a list row
                String u = UserUtils.callUsernameGetter(o);
                String id = userId(o);
                String full = null;
                try { full = fullNameGetter != null ? (String) fullNameGetter.invoke(o) : IgModels.readString(o, "full_name"); } catch (Throwable ignored) {}
                String pic = null;
                if (u != null && FeatureFlags.ownAnalyzer) {
                    try { pic = IgModels.readString(o, "profile_pic_url"); } catch (Throwable ignored) {}
                }
                if (u != null) out.putIfAbsent(id != null ? id : u, new String[]{u, full, id, pic});
                continue;
            }
            if (d >= 4) continue;
            // Only the adapter itself and list rows are opened: not helper objects such as the
            // suggestions section or the session's user cache.
            if (adapterListsOnly && d > 0 && !row) continue;
            String n = o.getClass().getName();
            if (!n.startsWith("X.") && !n.startsWith("com.instagram.")) continue;
            for (Class<?> k = o.getClass(); k != null && k != Object.class; k = k.getSuperclass())
                for (Field f : k.getDeclaredFields()) {
                    if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive() || f.getType() == String.class
                            || android.content.Context.class.isAssignableFrom(f.getType()) || View.class.isAssignableFrom(f.getType())) continue;
                    try { f.setAccessible(true); q.add(new Object[]{f.get(o), d + 1, row}); } catch (Throwable ignored) {}
                }
        }
        return out;
    }


    // ---- Whose list, which tab (Profile analyzer; Port) ----

    static final String FOLLOWERS = "FOLLOWERS", FOLLOWING = "FOLLOWING";

    static boolean isLoading() { return loading; }

    static void stopLoading() { loading = false; }

    /** A list fragment's arguments: the logged-in user, the profile whose list it is, and the tab. */
    static final class ListInfo {
        String self;
        String owner;
        String type;
        String username;
        Object frag;
    }

    static ListInfo listInfo(Object frag) {
        try {
            android.os.Bundle b = (android.os.Bundle) frag.getClass().getMethod("getArguments").invoke(frag);
            if (b == null) return null;
            Object token = b.get("IgSessionManager.SESSION_TOKEN_KEY");
            Object data = b.get("FollowListFragment.FollowListData");
            if (data == null) return null;
            ListInfo info = new ListInfo();
            info.frag = frag;
            if (token instanceof String tk) {
                String s = tk.substring(tk.lastIndexOf(':') + 1);
                if (s.matches("\\d+")) info.self = s;
            }
            Object un = b.get("FollowListFragment.Username");
            if (un instanceof String u && !u.isEmpty()) info.username = u;
            for (Field f : ps.reso.instaeclipse.utils.core.SafeReflect.fields(data.getClass())) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                f.setAccessible(true);
                Object v = f.get(data);
                if (v instanceof Enum<?> e) {
                    String n = e.name();
                    if (n.equals("FOLLOWERS") || n.equals("SELF_FOLLOWERS")) info.type = FOLLOWERS;
                    else if (n.equals("FOLLOWING") || n.equals("FOLLOWING_SIMPLIFIED") || n.equals("SELF_FOLLOWING")) info.type = FOLLOWING;
                } else if (v instanceof String s && s.matches("\\d+") && info.owner == null) info.owner = s;
            }
            return info.owner != null ? info : null;
        } catch (Throwable t) {
            return null;
        }
    }

    static boolean showTab(Object frag, String type) {
        try {
            Object parent = null;
            for (Class<?> c = frag.getClass(); c != null && parent == null; c = c.getSuperclass())
                try {
                    Field pf = c.getDeclaredField("mParentFragment");
                    pf.setAccessible(true);
                    parent = pf.get(frag);
                } catch (NoSuchFieldException ignored) {}
            if (parent == null) return false;
            Object pager = null;
            java.util.List<?> tabs = null;
            for (Class<?> c = parent.getClass(); c != null && c != Object.class; c = c.getSuperclass())
                for (Field f : ps.reso.instaeclipse.utils.core.SafeReflect.fields(c)) {
                    if (Modifier.isStatic(f.getModifiers())) continue;
                    f.setAccessible(true);
                    Object v = f.get(parent);
                    if (v instanceof View vp && pager == null) {
                        for (Class<?> k = vp.getClass(); k != null; k = k.getSuperclass())
                            if (k.getName().equals("androidx.viewpager2.widget.ViewPager2")) { pager = vp; break; }
                    } else if (v instanceof java.util.List<?> l && tabs == null && isTabList(l)) tabs = l;
                }
            if (pager == null || tabs == null) return false;
            for (int i = 0; i < tabs.size(); i++) {
                String n = ((Enum<?>) tabs.get(i)).name();
                boolean match = FOLLOWERS.equals(type) ? n.equals("FOLLOWERS") || n.equals("SELF_FOLLOWERS")
                        : n.equals("FOLLOWING") || n.equals("FOLLOWING_SIMPLIFIED") || n.equals("SELF_FOLLOWING");
                if (match) {
                    pager.getClass().getMethod("setCurrentItem", int.class).invoke(pager, i);
                    return true;
                }
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "\u26a0\ufe0f tab: " + t);
        }
        return false;
    }

    private static boolean isTabList(java.util.List<?> l) {
        boolean tab = false;
        for (Object o : l) {
            if (!(o instanceof Enum<?> e)) return false;
            if (e.name().startsWith("FOLLOW")) tab = true;
        }
        return tab;
    }

    public static String idOf(Object user) { return userId(user); }

    private static String userId(Object user) {
        for (Field f : user.getClass().getDeclaredFields()) {
            if (f.getType() != String.class || Modifier.isStatic(f.getModifiers()) || !Modifier.isFinal(f.getModifiers())) continue;
            try { f.setAccessible(true); Object v = f.get(user); if (v instanceof String s && s.matches("\\d+")) return s; } catch (Throwable ignored) {}
        }
        Object pk = IgModels.read(user, "pk"); // builds where no field holds it directly
        return pk != null && pk.toString().matches("\\d+") ? pk.toString() : null;
    }
}
