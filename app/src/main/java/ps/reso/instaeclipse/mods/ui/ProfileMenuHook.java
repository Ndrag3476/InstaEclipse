package ps.reso.instaeclipse.mods.ui;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.query.matchers.ParameterMatcher;
import org.luckypray.dexkit.query.matchers.ParametersMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.utils.core.DexKitCache;
import ps.reso.instaeclipse.utils.core.IgModels;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;
import ps.reso.instaeclipse.utils.core.SafeReflect;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.ModuleLog;
import ps.reso.instaeclipse.xposedcompat.XC_MethodHook;
import ps.reso.instaeclipse.xposedcompat.XposedBridge;

/**
 * Profile ⋮ menu extras: Copy username, Copy bio, Download all posts (profileMenuTools) and
 * Analyze profile (profileAnalyzer, see ProfileAnalyzer).
 *
 * <p>Architecture follows HushGram's ProfileExtras design (GPL-3.0; see third-party/HushGram/NOTICE.md):
 * hook the profile action bar binder and its call sites in the profile screen, keep per-bar state
 * (right row + shown account), and put our own button first in the bar's right row. Its tap
 * opens a PopupMenu with Copy username / Copy bio / Download all / Analyze profile. This is
 * presentation-independent, unlike injecting rows into whatever menu surface Instagram shows.
 * The username/bio come from the shown User model (bio getter found by the field name's hash).
 */
public final class ProfileMenuHook {

    private static final String TAG = "(InstaEclipse | ProfileMenu) ";
    private static final String ROW_TAG = "ie_profile_menu_row";
    private static Method bioGetter;

    public void install(DexKitBridge bridge, ClassLoader cl) {
        IgModels.ensure(bridge, cl);
        try {
            bioGetter = DexKitCache.isCacheValid() ? DexKitCache.loadMethod("ProfileBioGetter", cl) : null;
            if (bioGetter == null) {
                for (MethodData md : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                        .declaredClass(IgModels.userClassName()).paramCount(0).returnType("java.lang.String")
                        .usingNumbers("biography".hashCode())))) {
                    bioGetter = md.getMethodInstance(cl);
                    bioGetter.setAccessible(true);
                    DexKitCache.saveMethod("ProfileBioGetter", bioGetter);
                    break;
                }
            }
            boolean hooked = false;
            try {
                hooked = hookProfileBar(bridge, cl);
            } catch (Throwable t) {
                ModuleLog.line(TAG + "❌ bar hooks: " + t);
            }
            if (hooked) {
                FeatureStatusTracker.setHooked("ProfileMenuTools");
            } else if (wantedNow()) {
                FeatureStatusTracker.setBroken("ProfileMenuTools");
            }
            ModuleLog.line(TAG + "✅ installed, bio getter=" + (bioGetter != null ? bioGetter.getName() : "none")
                    + ", flags tools=" + FeatureFlags.profileMenuTools + " analyzer=" + FeatureFlags.profileAnalyzer
                    + " ownAnalyzer=" + (FeatureFlags.ownAnalyzer && FeatureFlags.ownAnalyzerProfileButton)
                    + ", barHooked=" + hooked);
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ " + t);
        }
    }

    // ---- Profile action-bar extras (button beside the ⋮, own popup) ----
    // Architecture following HushGram's ProfileExtras: hook the ProfileActionBar
    // binder (bar + right row + session), hook its call sites in the profile
    // screen (screen -> UserDetailViewModel -> User), then put our own button
    // first in the bar's right row. Tap shows a PopupMenu with the actions.
    // Presentation-independent: works whatever menu Instagram shows for ⋮.

    private static final String PROFILE_ACTION_BAR = "com.instagram.profile.actionbar.ProfileActionBar";
    private static final String USER_DETAIL = "com.instagram.profile.fragment.UserDetailFragment";
    private static final String USER_DETAIL_MODEL = "com.instagram.profile.fragment.UserDetailViewModel";
    private static final String IG_LINEAR_LAYOUT = "com.instagram.common.ui.base.IgLinearLayout";
    private static final String RIGHT_ROW_FIELD = "A07";

    private static final class BarState {
        volatile java.lang.ref.WeakReference<ViewGroup> rowRef;
        volatile Object user;
        volatile int generation;
        volatile java.lang.ref.WeakReference<View> buttonRef;
        volatile String lastMissName;
        volatile long lastMissAtMs;
    }

    private static final java.util.Map<View, BarState> BAR_STATES =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    private static BarState stateOf(View bar) {
        synchronized (BAR_STATES) {
            BarState s = BAR_STATES.get(bar);
            if (s == null) {
                s = new BarState();
                BAR_STATES.put(bar, s);
            }
            return s;
        }
    }

    private static boolean wantedNow() {
        return FeatureFlags.profileMenuTools
                || FeatureFlags.profileAnalyzer
                || FeatureFlags.profileSpoofer
                || (FeatureFlags.ownAnalyzer && FeatureFlags.ownAnalyzerProfileButton)
                || ps.reso.instaeclipse.mods.media.ProfileSelect.available();
    }

    private static boolean hookProfileBar(DexKitBridge bridge, ClassLoader cl) {
        // Row filler shape:
        // Pre-460: static void(Activity, Context, UserSession, IgLinearLayout, IgLinearLayout, <model>, List, Function1)
        // 460+:    static void(Activity, Context, UserSession, IgLinearLayout, IgLinearLayout, <model>, List)
        // The 6th parameter type is an obfuscated per-build name, so that slot is a wildcard (null matcher).
        List<MethodData> fills = DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                .returnType("void")
                .params(ParametersMatcher.create().params(java.util.Arrays.asList(
                        ParameterMatcher.create().type("android.app.Activity"),
                        ParameterMatcher.create().type("android.content.Context"),
                        ParameterMatcher.create().type("com.instagram.common.session.UserSession"),
                        ParameterMatcher.create().type("com.instagram.common.ui.base.IgLinearLayout"),
                        ParameterMatcher.create().type("com.instagram.common.ui.base.IgLinearLayout"),
                        null,
                        ParameterMatcher.create().type("java.util.List"),
                        ParameterMatcher.create().type("kotlin.jvm.functions.Function1"))))));
        if (fills.isEmpty()) {
            fills = DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                    .returnType("void")
                    .params(ParametersMatcher.create().params(java.util.Arrays.asList(
                            ParameterMatcher.create().type("android.app.Activity"),
                            ParameterMatcher.create().type("android.content.Context"),
                            ParameterMatcher.create().type("com.instagram.common.session.UserSession"),
                            ParameterMatcher.create().type("com.instagram.common.ui.base.IgLinearLayout"),
                            ParameterMatcher.create().type("com.instagram.common.ui.base.IgLinearLayout"),
                            null,
                            ParameterMatcher.create().type("java.util.List"))))));
        }
        if (fills.isEmpty()) {
            ModuleLog.line(TAG + "❌ row filler not found");
            return false;
        }
        MethodData fill = fills.get(0);
        List<MethodData> binders = DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                .declaredClass(PROFILE_ACTION_BAR)
                .addInvoke(MethodMatcher.create().declaredClass(fill.getClassName()).name(fill.getName()))
                .returnType("void")));
        Method binderMethod = null;
        for (MethodData md : binders) {
            try {
                Method m = md.getMethodInstance(cl);
                if (!Modifier.isStatic(m.getModifiers())) { binderMethod = m; break; }
            } catch (Throwable ignored) { }
        }
        if (binderMethod == null) {
            ModuleLog.line(TAG + "❌ ProfileActionBar binder not found");
            return false;
        }
        final Method binderFinal = binderMethod;
        XposedBridge.hookMethod(binderFinal, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                try {
                    if (param.thisObject instanceof View bar) {
                        Object session = param.args != null && param.args.length > 0 ? param.args[0] : null;
                        bound(bar, session);
                    }
                } catch (Throwable t) {
                    ModuleLog.line(TAG + "⚠️ bound: " + t);
                }
            }
        });
        List<MethodData> callers = DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(MethodMatcher.create()
                .addInvoke(MethodMatcher.create().declaredClass(PROFILE_ACTION_BAR).name(binderFinal.getName()))));
        int n = 0;
        for (MethodData md : callers) {
            try {
                Method cm = md.getMethodInstance(cl);
                XposedBridge.hookMethod(cm, new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                        try {
                            screenAfter(param);
                        } catch (Throwable t) {
                            ModuleLog.line(TAG + "⚠️ screen: " + t);
                        }
                    }
                });
                n++;
            } catch (Throwable ignored) { }
        }
        ModuleLog.line(TAG + "✅ bar binder=" + binderFinal.getName() + " callers=" + n);
        return n > 0;
    }

    private static void bound(View bar, Object session) {
        ViewGroup row = rightRowOf(bar);
        if (row == null) {
            ModuleLog.line(TAG + "bound: right row not found on bar");
            return;
        }
        BarState s = stateOf(bar);
        int gen;
        synchronized (s) {
            s.generation++;
            gen = s.generation;
            s.user = null;
            s.rowRef = new java.lang.ref.WeakReference<>(row);
        }
        bar.post(() -> place(bar, gen));
    }

    /** Re-place every known bar's button (called after pref toggles sync in). */
    public static void refreshAllBars() {
        java.util.List<View> bars;
        synchronized (BAR_STATES) {
            bars = new java.util.ArrayList<>(BAR_STATES.keySet());
        }
        for (View bar : bars) {
            if (bar != null) bar.post(() -> place(bar, -1));
        }
    }

    private static volatile boolean loggedUnresolved;

    private static void screenAfter(XC_MethodHook.MethodHookParam param) {
        // Reflection reads are thread-safe; view work below is marshalled to main.
        Object screen = resolveScreen(param);
        Object barObj = screen != null ? fieldValueOfType(screen, PROFILE_ACTION_BAR) : null;
        if (!(barObj instanceof View bar)) {
            // Instagram calls this about twice a second on some screens: say it once.
            if (!loggedUnresolved) {
                loggedUnresolved = true;
                ModuleLog.line(TAG + "screen: resolved=" + (screen != null) + " bar=" + (barObj != null) + " (logged once)");
            }
            return;
        }
        Object model = fieldValueOfType(screen, USER_DETAIL_MODEL);
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            bar.post(() -> finishScreen(bar, model));
        } else {
            finishScreen(bar, model);
        }
    }

    private static void finishScreen(View bar, Object model) {
        BarState s = stateOf(bar);
        String via = "none";
        try {
            Activity a = activityOf(bar);
            String preferred = barUsername(bar, a);
            s.user = readUser(model, preferred);
            if (s.user != null) {
                via = "model";
            } else if (preferred != null) {
                long now = android.os.SystemClock.elapsedRealtime();
                boolean missCached = preferred.equals(s.lastMissName) && now - s.lastMissAtMs < 30_000;
                if (!missCached) {
                    s.user = findUser(a, preferred);
                    if (s.user != null) {
                        via = "findUser";
                    } else {
                        s.lastMissName = preferred;
                        s.lastMissAtMs = now;
                    }
                }
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ finishScreen: " + t);
        } finally {
            ModuleLog.line(TAG + "screen: model=" + (model != null) + " user=" + (s.user != null) + " via=" + via);
            place(bar, -1);
        }
    }

    private static Object resolveScreen(XC_MethodHook.MethodHookParam param) {
        Object self = param.thisObject;
        if (self != null && self.getClass().getName().equals(USER_DETAIL)) return self;
        if (param.args != null) {
            for (Object a : param.args) {
                if (a != null && a.getClass().getName().equals(USER_DETAIL)) return a;
            }
        }
        if (self != null) {
            Object byType = fieldValueOfType(self, USER_DETAIL);
            if (byType != null) return byType;
            // Synthetic delegate callers hold the screen in an Object-typed field.
            for (Class<?> c = self.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field f : SafeReflect.fields(c)) {
                    if (Modifier.isStatic(f.getModifiers())) continue;
                    try {
                        f.setAccessible(true);
                        Object v = f.get(self);
                        if (v != null && v.getClass().getName().equals(USER_DETAIL)) return v;
                    } catch (Throwable ignored) { }
                }
            }
        }
        return null;
    }

    /** The account a profile screen's view model shows: direct User field, else
     *  LiveData-style holder (getValue()) field, else holder's User field.
     *  When the header username is known, the candidate matching it wins. */
    private static Object readUser(Object model, String preferredUsername) {
        if (model == null) return null;
        java.util.List<Object> candidates = new java.util.ArrayList<>();
        Object direct = fieldValueOfType(model, IgModels.userClassName());
        if (direct != null) candidates.add(direct);
        for (Class<?> c = model.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : SafeReflect.fields(c)) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                Object v;
                try {
                    f.setAccessible(true);
                    v = f.get(model);
                } catch (Throwable ignored) { continue; }
                if (v == null) continue;
                if (IgModels.isUserClass(v.getClass().getName())) {
                    if (!candidates.contains(v)) candidates.add(v);
                    continue;
                }
                // Only probe getValue() on types that could hold a User (avoids
                // invoking arbitrary getters on unrelated field objects).
                if (!typeHasUserField(v.getClass())) continue;
                Method gv = findNoArgMethod(v.getClass(), "getValue");
                if (gv == null) continue;
                Object holder;
                try {
                    holder = gv.invoke(v);
                } catch (Throwable ignored) { continue; }
                if (holder == null) continue;
                if (IgModels.isUserClass(holder.getClass().getName())) {
                    if (!candidates.contains(holder)) candidates.add(holder);
                    continue;
                }
                Object u = fieldValueOfType(holder, IgModels.userClassName());
                if (u != null && !candidates.contains(u)) candidates.add(u);
            }
        }
        if (candidates.isEmpty()) {
            // 458+: the User sits deeper, inside the model's state flow
            List<Object> found = new java.util.ArrayList<>();
            ps.reso.instaeclipse.mods.media.ProfilePicDownloadHook.collectUsers(model, 3,
                    Collections.newSetFromMap(new IdentityHashMap<>()), found);
            if (found.size() == 1) return found.get(0);
            if (preferredUsername == null || preferredUsername.isEmpty()) return null;
            for (Object cand : found) if (preferredUsername.equals(invokeUsername(cand))) return cand;
            return null;
        }
        if (preferredUsername != null && !preferredUsername.isEmpty()) {
            for (Object cand : candidates) {
                if (preferredUsername.equals(invokeUsername(cand))) return cand;
            }
        }
        // With the title known, your own User is not the profile on screen (only the spoofer renames yours).
        Object first = candidates.get(0);
        boolean mine = preferredUsername != null && !preferredUsername.isEmpty() && !FeatureFlags.profileSpoofer
                && ProfileSpoofHook.isOwn(first) && invokeUsername(first) != null;
        return mine ? null : first;
    }

    /** Type-level check: does this class (or a field type of it, one level) hold a User? */
    private static boolean typeHasUserField(Class<?> cls) {
        for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : SafeReflect.fields(c)) {
                Class<?> t = f.getType();
                if (IgModels.isUserClass(t.getName())) return true;
                for (Class<?> d = t; d != null && d != Object.class; d = d.getSuperclass()) {
                    for (Field hf : SafeReflect.fields(d)) {
                        if (IgModels.isUserClass(hf.getType().getName())) return true;
                    }
                }
            }
        }
        return false;
    }

    private static ViewGroup rightRowOf(View bar) {
        try {
            for (Class<?> c = bar.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                try {
                    Field f = c.getDeclaredField(RIGHT_ROW_FIELD);
                    f.setAccessible(true);
                    Object v = f.get(bar);
                    if (v instanceof ViewGroup g) return g;
                } catch (NoSuchFieldException ignored) { }
            }
        } catch (Throwable ignored) { }
        ViewGroup fallback = null;
        for (Class<?> c = bar.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : SafeReflect.fields(c)) {
                if (Modifier.isStatic(f.getModifiers()) || !f.getType().getName().equals(IG_LINEAR_LAYOUT)) continue;
                try {
                    f.setAccessible(true);
                    Object v = f.get(bar);
                    if (v instanceof ViewGroup g) {
                        if (containsClickableImage(g)) {
                            ModuleLog.line(TAG + "right row fallback field=" + f.getName());
                            return g;
                        }
                        if (fallback == null) fallback = g;
                    }
                } catch (Throwable ignored) { }
            }
        }
        return fallback;
    }

    private static boolean containsClickableImage(View v) {
        if (v instanceof ImageView iv && iv.isClickable()) return true;
        if (v instanceof ViewGroup g) {
            for (int i = 0; i < g.getChildCount(); i++) if (containsClickableImage(g.getChildAt(i))) return true;
        }
        return false;
    }

    private static void place(View bar) {
        place(bar, -1);
    }

    private static void place(View bar, int gen) {
        BarState s = stateOf(bar);
        synchronized (s) {
            try {
                if (gen >= 0 && gen != s.generation) return;
                ViewGroup row = s.rowRef != null ? s.rowRef.get() : null;
                if (row == null) return;
                // Remove our tracked button from wherever it currently lives
                // (row may have been re-inflated) and sweep duplicates in row.
                View tracked = s.buttonRef != null ? s.buttonRef.get() : null;
                if (tracked != null && tracked.getParent() instanceof ViewGroup oldParent) {
                    oldParent.removeView(tracked);
                }
                if (!wantedNow()) {
                    if (tracked != null && tracked.getParent() instanceof ViewGroup p) p.removeView(tracked);
                    s.buttonRef = null;
                    return;
                }
                // Wait for the bar's layout: the right row can be collapsed and the
                // visible action row only has its final size after layout.
                bar.post(() -> placeNow(bar, s, row));
            } catch (Throwable t) {
                ModuleLog.line(TAG + "⚠️ place: " + t);
            }
        }
    }

    /**
     * Runs after layout: puts the button in the right row, or in the visible action
     * row when IG keeps the right row collapsed (457). The user is resolved lazily on
     * click, so the button shows on every profile screen, own profile included.
     */
    private static void placeNow(View bar, BarState s, ViewGroup row) {
        try {
            if (!wantedNow() || !bar.isAttachedToWindow()) return;
            ViewGroup target = row;
            if (target == null || !target.isShown() || target.getHeight() == 0) {
                ViewGroup visible = findVisibleActionRow(bar);
                if (visible != null) target = visible;
            }
            if (target == null) return;
            for (int i = target.getChildCount() - 1; i >= 0; i--) {
                if (target.getChildAt(i) instanceof ExtrasButton) target.removeViewAt(i);
            }
            View anchor = target.getChildCount() > 0 ? target.getChildAt(0) : null;
            View btn = createButton(target.getContext(), bar, anchor);
            target.addView(btn, 0, params(target));
            s.buttonRef = new java.lang.ref.WeakReference<>(btn);
            ModuleLog.line(TAG + "✅ extras button placed");
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ place: " + t);
        }
    }

    /**
     * The visible row holding the big Follow/Message pill buttons, or null. Structural
     * signature only (IG draws the labels itself on 457): a shown row 36–72dp tall,
     * below the toolbar, near full width, with >=2 children wider than 80dp. Depth- and
     * budget-limited DFS - this runs on the main thread during profile layout.
     */
    private static ViewGroup findVisibleActionRow(View bar) {
        float d = bar.getResources().getDisplayMetrics().density;
        int screenW = bar.getResources().getDisplayMetrics().widthPixels;
        java.util.ArrayDeque<Object[]> stack = new java.util.ArrayDeque<>();
        stack.push(new Object[]{bar, 0});
        int seen = 0;
        while (!stack.isEmpty() && seen++ < 1200) {
            Object[] top = stack.pop();
            View v = (View) top[0];
            int depth = top[1] instanceof Integer i ? i : 0;
            if (v instanceof ViewGroup g) {
                if (g.isShown() && g.getHeight() > 0 && depth <= 5) {
                    float hDp = g.getHeight() / d;
                    if (hDp >= 36 && hDp <= 72 && g.getChildCount() >= 2 && g.getWidth() > 0.7f * screenW) {
                        int[] loc = new int[2];
                        g.getLocationOnScreen(loc);
                        if (loc[1] > 120 * d) {
                            int wide = 0;
                            for (int i = 0; i < g.getChildCount(); i++)
                                if (g.getChildAt(i).getWidth() > 80 * d) wide++;
                            if (wide >= 2) return g;
                        }
                    }
                }
                if (depth < 6) {
                    for (int i = g.getChildCount() - 1; i >= 0; i--)
                        stack.push(new Object[]{g.getChildAt(i), depth + 1});
                }
            }
        }
        return null;
    }

    private static ViewGroup.LayoutParams params(ViewGroup row) {
        if (row instanceof LinearLayout) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.gravity = android.view.Gravity.CENTER_VERTICAL;
            return lp;
        }
        return new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static View createButton(Context context, View bar, View neighbor) {
        ExtrasButton button = new ExtrasButton(context);
        button.setImageDrawable(new CircledChevronDrawable(
                context.getResources().getDisplayMetrics().density, iconColor(context, neighbor)));
        button.setScaleType(ImageView.ScaleType.CENTER);
        if (neighbor != null) {
            button.setPadding(neighbor.getPaddingLeft(), neighbor.getPaddingTop(),
                    neighbor.getPaddingRight(), neighbor.getPaddingBottom());
        } else {
            int p = Math.round(10 * context.getResources().getDisplayMetrics().density);
            button.setPadding(p, p, p, p);
        }
        button.setClickable(true);
        button.setFocusable(true);
        button.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        android.util.TypedValue ripple = new android.util.TypedValue();
        if (context.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true)
                && ripple.resourceId != 0) {
            button.setBackgroundResource(ripple.resourceId);
        }
        button.setContentDescription(I18n.t(context, R.string.ig_pa_actions));
        java.lang.ref.WeakReference<View> owner = new java.lang.ref.WeakReference<>(bar);
        button.setOnClickListener(v -> press(v, owner.get()));
        return button;
    }

    // SoonBlockedPrivateApi rationale (mColor below): this cosmetic tint read is
    // best-effort inside try/catch(Throwable) and falls through to the theme-colour
    // fallback, so a future private-API block only loses the exact neighbour tint.
    @SuppressLint("SoonBlockedPrivateApi")
    private static int iconColor(Context context, View neighbor) {
        ImageView iv = neighbor instanceof ImageView image ? image : firstImage(neighbor);
        if (iv != null) {
            try {
                if (iv.getImageTintList() != null) return iv.getImageTintList().getDefaultColor();
            } catch (Throwable ignored) { }
            try {
                if (iv.getColorFilter() != null) {
                    android.graphics.PorterDuffColorFilter cf =
                            (android.graphics.PorterDuffColorFilter) iv.getColorFilter();
                    // Best-effort only (see method rationale): wrapped in try/catch below.
                    java.lang.reflect.Field f = cf.getClass().getDeclaredField("mColor");
                    f.setAccessible(true);
                    return f.getInt(cf);
                }
            } catch (Throwable ignored) { }
        }
        android.util.TypedValue tv = new android.util.TypedValue();
        if (context.getTheme().resolveAttribute(android.R.attr.textColorPrimary, tv, true)
                && tv.type >= android.util.TypedValue.TYPE_FIRST_COLOR_INT
                && tv.type <= android.util.TypedValue.TYPE_LAST_COLOR_INT) {
            return tv.data;
        }
        boolean night = (context.getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        return night ? android.graphics.Color.WHITE : android.graphics.Color.BLACK;
    }

    private static ImageView firstImage(View v) {
        if (v instanceof ImageView iv) return iv;
        if (v instanceof ViewGroup g) {
            for (int i = 0; i < g.getChildCount(); i++) {
                ImageView found = firstImage(g.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static java.lang.ref.WeakReference<android.widget.PopupWindow> activePopup;

    private static final class ActionItem {
        final int iconRes;
        final CharSequence label;
        final Runnable action;

        ActionItem(int iconRes, CharSequence label, Runnable action) {
            this.iconRes = iconRes;
            this.label = label;
            this.action = action;
        }
    }

    private static void press(View button, View bar) {
        try {
            if (button == null || bar == null) return;
            android.widget.PopupWindow prev = activePopup != null ? activePopup.get() : null;
            if (prev != null && prev.isShowing()) {
                prev.dismiss();
                return;
            }
            BarState s = stateOf(bar);
            if (!wantedNow()) return;
            Activity a = activityOf(button);
            if (a == null || a.isFinishing() || a.isDestroyed()
                    || !button.isAttachedToWindow() || button.getWindowToken() == null) return;
            String barName = barUsername(bar, a);
            Object user = s.user;
            if (user != null && barName != null && !ProfileSpoofHook.isOwn(user)) {
                String cachedName = invokeUsername(user);
                if (cachedName != null && !barName.equals(cachedName)) user = null;
            }
            if (user == null && barName != null) {
                user = findUser(a, barName);
                s.user = user;
            }
            final Object userFinal = user;
            String username = user != null ? invokeUsername(user) : null;
            if (username == null || username.isEmpty()) username = barName;
            final String usernameFinal = username;
            final boolean isOwn = (userFinal != null && ProfileSpoofHook.selfId() != null)
                    ? ProfileSpoofHook.isOwn(userFinal)
                    : ProfileSpoofHook.ownProfileOnScreen(bar);

            java.util.List<ActionItem> items = new java.util.ArrayList<>();
            if (isOwn && FeatureFlags.ownAnalyzer && FeatureFlags.ownAnalyzerProfileButton) {
                items.add(new ActionItem(
                        R.drawable.ic_ui_chart_analyzer,
                        I18n.t(a, R.string.an_profile_button),
                        () -> ps.reso.instaeclipse.mods.misc.OwnAnalyzer.openOwnAnalyzer(a)));
            }
            // Either Analyzer switch is enough on someone else's profile.
            if (isOwn ? FeatureFlags.profileAnalyzer && !FeatureFlags.ownAnalyzer
                    : FeatureFlags.profileAnalyzer || FeatureFlags.ownAnalyzer) {
                items.add(new ActionItem(
                        R.drawable.ic_ui_chart_analyzer,
                        I18n.t(a, R.string.ig_pa_analyze),
                        () -> ps.reso.instaeclipse.mods.misc.ProfileAnalyzer.start(a, bar, userFinal, usernameFinal)));
                Runnable log = ps.reso.instaeclipse.mods.misc.ProfileAnalyzer.savedLog(a, userFinal);
                if (log != null) items.add(new ActionItem(
                        R.drawable.ic_ui_logs, I18n.t(a, R.string.ig_pa_log), log));
            }
            if (FeatureFlags.profileMenuTools) {
                if (usernameFinal != null && !usernameFinal.isEmpty()) {
                    items.add(new ActionItem(
                            R.drawable.ic_ui_at,
                            I18n.t(a, R.string.ig_profile_copy_username),
                            () -> copy(a, usernameFinal)));
                }
                String bio = bioOf(userFinal);
                if (bio != null && !bio.isEmpty()) {
                    final String bioText = bio;
                    items.add(new ActionItem(
                            R.drawable.ic_ui_content_copy,
                            I18n.t(a, R.string.ig_profile_copy_bio),
                            () -> copy(a, bioText)));
                    if (ps.reso.instaeclipse.utils.feature.FeatureCatalog.on("select_text")) {
                        items.add(new ActionItem(
                                R.drawable.ic_ui_text_aa,
                                I18n.t(a, R.string.feed_select_bio),
                                () -> ps.reso.instaeclipse.utils.dialog.TextSelectDialog.show(a, bioText)));
                    }
                }
                if (usernameFinal != null && !usernameFinal.isEmpty()) {
                    items.add(new ActionItem(
                            R.drawable.ic_ui_download,
                            I18n.t(a, R.string.ig_profile_download_all),
                            () -> ps.reso.instaeclipse.mods.media.ProfileDownloadAll.start(a, usernameFinal, postCount(userFinal, bar))));
                }
            }
            if (ps.reso.instaeclipse.mods.media.ProfileSelect.available()) {
                items.add(new ActionItem(
                        R.drawable.ic_ui_check_circle,
                        I18n.t(a, R.string.dl_select_posts),
                        () -> ps.reso.instaeclipse.mods.media.ProfileSelect.toggleFrom(bar)));
            }
            if (FeatureFlags.profileSpoofer && userFinal != null && !isOwn) {
                items.add(new ActionItem(
                        R.drawable.ic_ui_person,
                        I18n.t(a, R.string.ig_profile_spoofer_use_profile),
                        () -> {
                            boolean ok = ProfileSpoofHook.copyProfile(a, userFinal, usernameFinal, bioOf(userFinal));
                            ps.reso.instaeclipse.utils.toast.IeToast.makeText(a, I18n.t(a, ok
                                    ? R.string.ig_profile_spoofer_copied : R.string.ig_profile_spoofer_copy_missing),
                                    Toast.LENGTH_SHORT).show();
                        }));
            }
            if (items.isEmpty()) {
                ps.reso.instaeclipse.utils.toast.IeToast.makeText(a,
                        I18n.t(a, R.string.ig_pa_nothing), Toast.LENGTH_SHORT).show();
                return;
            }
            showDropdownMenu(a, button, usernameFinal, items);
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ press: " + t);
        }
    }

    private static int moduleColor(Context ctx, int resId, int fallback) {
        return ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            try {
                return I18n.moduleResources(ctx).getColor(resId, null);
            } catch (Throwable ignored) {
                return fallback;
            }
        });
    }

    private static boolean animationsOn(Context ctx) {
        try {
            return android.provider.Settings.Global.getFloat(
                    ctx.getContentResolver(), android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f;
        } catch (Throwable ignored) {
            return true;
        }
    }

    @SuppressLint("RtlHardcoded")
    private static void showDropdownMenu(Activity a, View anchor, String username, java.util.List<ActionItem> items) {
        final float d = a.getResources().getDisplayMetrics().density;
        final int screenW = a.getResources().getDisplayMetrics().widthPixels;
        final int screenH = a.getResources().getDisplayMetrics().heightPixels;
        final boolean dark = (a.getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;

        final int surfaceColor = moduleColor(a, dark ? R.color.ie_surface_low : R.color.ie_light_surface,
                dark ? 0xFF221B1C : 0xFFFFF8F8);
        final int tileColor = moduleColor(a, dark ? R.color.ie_surface_highest : R.color.ie_light_surface_low,
                dark ? 0xFF393031 : 0xFFF8EAEC);
        final int onSurface = moduleColor(a, dark ? R.color.ie_on_surface : R.color.ie_light_on_surface,
                dark ? 0xFFF3DFE1 : 0xFF22191B);
        final int onSurfaceVariant = moduleColor(a, dark ? R.color.ie_on_surface_variant : R.color.ie_light_on_surface_variant,
                dark ? 0xFFCFB8BB : 0xFF665154);
        final int outlineVariant = moduleColor(a, dark ? R.color.ie_outline_variant : R.color.ie_light_outline_variant,
                dark ? 0xFF524345 : 0xFFD6C2C5);
        final int separatorColor = (onSurfaceVariant & 0x00FFFFFF) | 0x33000000;
        final int rippleColor = (onSurface & 0x00FFFFFF) | 0x24000000;

        final int menuWidth = Math.min(Math.round(276 * d), Math.max(Math.round(200 * d), screenW - Math.round(32 * d)));
        final int shadowPad = Math.round(12 * d);
        final int maxListHeight = Math.round(screenH * 0.65f);
        final float cornerRadius = 24f * d;

        final android.widget.FrameLayout wrapper = new android.widget.FrameLayout(a);
        wrapper.setPadding(shadowPad, shadowPad, shadowPad, shadowPad);
        wrapper.setClipToPadding(false);
        wrapper.setClipChildren(false);
        wrapper.setLayoutDirection(anchor.getLayoutDirection());
        ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.markModuleDialogView(wrapper);

        final LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setLayoutDirection(anchor.getLayoutDirection());
        ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.markModuleDialogView(card);
        card.setElevation(10f * d);
        card.setClipToOutline(true);
        card.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), cornerRadius);
            }
        });

        final android.widget.PopupWindow popup = new android.widget.PopupWindow(
                wrapper,
                menuWidth + shadowPad * 2,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                true);
        popup.setOutsideTouchable(true);
        popup.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
        popup.setInputMethodMode(android.widget.PopupWindow.INPUT_METHOD_NOT_NEEDED);

        ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            android.graphics.drawable.GradientDrawable cardBg = new android.graphics.drawable.GradientDrawable();
            cardBg.setColor(surfaceColor);
            cardBg.setCornerRadius(cornerRadius);
            cardBg.setStroke(Math.max(1, Math.round(1f * d)), outlineVariant);
            card.setBackground(cardBg);

            String headerText = username != null && !username.isEmpty()
                    ? "@" + username : I18n.t(a, R.string.ig_pa_actions);
            TextView header = new TextView(a);
            header.setText(headerText);
            header.setTextColor(onSurfaceVariant);
            header.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13);
            header.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
            header.setSingleLine(true);
            header.setEllipsize(android.text.TextUtils.TruncateAt.END);
            header.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
            header.setPaddingRelative(Math.round(16 * d), Math.round(14 * d), Math.round(16 * d), Math.round(10 * d));
            card.addView(header, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            View headerDivider = new View(a);
            headerDivider.setBackgroundColor(separatorColor);
            card.addView(headerDivider, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(0.75f * d))));

            android.widget.ScrollView scroll = new android.widget.ScrollView(a) {
                @Override
                protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                    int capped = MeasureSpec.makeMeasureSpec(maxListHeight, MeasureSpec.AT_MOST);
                    super.onMeasure(widthMeasureSpec, capped);
                }
            };
            scroll.setVerticalScrollBarEnabled(false);
            scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);

            LinearLayout rows = new LinearLayout(a);
            rows.setOrientation(LinearLayout.VERTICAL);
            rows.setLayoutDirection(anchor.getLayoutDirection());
            rows.setPadding(0, Math.round(4 * d), 0, Math.round(4 * d));

            int tileSize = Math.round(36 * d);
            int iconSize = Math.round(20 * d);
            float tileRadius = 11f * d;
            int dividerInsetStart = Math.round((14 + 36 + 12) * d);
            int dividerInsetEnd = Math.round(14 * d);

            for (int i = 0; i < items.size(); i++) {
                final ActionItem item = items.get(i);
                LinearLayout row = new LinearLayout(a);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(android.view.Gravity.CENTER_VERTICAL);
                row.setMinimumHeight(Math.round(52 * d));
                row.setPaddingRelative(Math.round(14 * d), Math.round(8 * d), Math.round(16 * d), Math.round(8 * d));
                row.setClickable(true);
                row.setFocusable(true);
                row.setBackground(new android.graphics.drawable.RippleDrawable(
                        android.content.res.ColorStateList.valueOf(rippleColor),
                        null,
                        new android.graphics.drawable.ColorDrawable(android.graphics.Color.WHITE)));
                row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                    @Override
                    public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                        super.onInitializeAccessibilityNodeInfo(host, info);
                        info.setClassName(android.widget.Button.class.getName());
                    }
                });

                android.widget.FrameLayout tile = new android.widget.FrameLayout(a);
                android.graphics.drawable.GradientDrawable tileBg = new android.graphics.drawable.GradientDrawable();
                tileBg.setColor(tileColor);
                tileBg.setCornerRadius(tileRadius);
                tile.setBackground(tileBg);
                Drawable ic = ps.reso.instaeclipse.utils.dialog.DialogUtils.moduleIcon(item.iconRes, onSurfaceVariant);
                if (ic != null) {
                    ImageView iv = new ImageView(a);
                    iv.setImageDrawable(ic);
                    iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    iv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    tile.addView(iv, new android.widget.FrameLayout.LayoutParams(
                            iconSize, iconSize, android.view.Gravity.CENTER));
                }
                row.addView(tile, new LinearLayout.LayoutParams(tileSize, tileSize));

                TextView label = new TextView(a);
                label.setText(item.label);
                label.setTextColor(onSurface);
                label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15);
                label.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
                label.setMaxLines(2);
                label.setEllipsize(android.text.TextUtils.TruncateAt.END);
                label.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
                LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                llp.setMarginStart(Math.round(12 * d));
                row.addView(label, llp);

                row.setOnClickListener(v -> {
                    popup.dismiss();
                    try {
                        item.action.run();
                    } catch (Throwable t) {
                        ModuleLog.line(TAG + "⚠️ press action: " + t);
                    }
                });
                rows.addView(row, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

                if (i < items.size() - 1) {
                    View sep = new View(a);
                    sep.setBackgroundColor(separatorColor);
                    LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(0.75f * d)));
                    slp.setMarginStart(dividerInsetStart);
                    slp.setMarginEnd(dividerInsetEnd);
                    rows.addView(sep, slp);
                }
            }
            scroll.addView(rows, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            card.addView(scroll, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        });

        wrapper.addView(card, new android.widget.FrameLayout.LayoutParams(
                menuWidth, ViewGroup.LayoutParams.WRAP_CONTENT));

        int[] loc = new int[2];
        anchor.getLocationOnScreen(loc);
        boolean rtl = anchor.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        int margin = Math.round(12 * d);
        int desiredX = rtl ? (loc[0] + anchor.getWidth() - menuWidth) : loc[0];
        int clampedX = Math.max(margin, Math.min(desiredX, screenW - menuWidth - margin));
        int desiredY = loc[1] + anchor.getHeight() + Math.round(4 * d);
        int popupX = Math.max(0, clampedX - shadowPad);
        int popupY = Math.max(0, desiredY - shadowPad);

        final boolean animate = animationsOn(a);
        popup.setOnDismissListener(() -> {
            if (activePopup != null && activePopup.get() == popup) activePopup = null;
            if (animate) anchor.animate().rotation(0f).setDuration(150).start();
            else anchor.setRotation(0f);
        });
        activePopup = new java.lang.ref.WeakReference<>(popup);
        popup.showAtLocation(anchor, android.view.Gravity.TOP | android.view.Gravity.LEFT, popupX, popupY);

        if (animate) {
            anchor.animate().rotation(180f).setDuration(150).start();
            card.setAlpha(0f);
            card.setScaleY(0.95f);
            card.setPivotY(0f);
            card.animate().alpha(1f).scaleY(1f).setDuration(140).start();
        } else {
            anchor.setRotation(180f);
        }
    }

    /**
     * The profile's post count: from its User model, else from the "posts" number in the
     * profile header that holds {@code bar} (the own profile's model often has no count).
     * -1 when unknown.
     */
    private static int postCount(Object user, View bar) {
        int n = mediaCount(user);
        if (n < 0) n = headerPostCount(bar);
        return n;
    }

    private static final String[] POST_COUNT_IDS = {
            "profile_header_familiar_post_count_value",
            "row_profile_header_textview_post_count"
    };

    /** The "posts" number of the profile header around {@code bar}, -1 when not found. */
    static int headerPostCount(View bar) {
        if (bar == null) return -1;
        try {
            android.content.res.Resources res = bar.getResources();
            String pkg = bar.getContext().getPackageName();
            int[] ids = new int[POST_COUNT_IDS.length];
            for (int i = 0; i < ids.length; i++) ids[i] = resolveId(res, pkg, POST_COUNT_IDS[i]);
            // Walk up from the bar to the first container that holds a shown post count, so a
            // profile still loaded behind this one isn't read.
            View cur = bar;
            for (int up = 0; up < 14 && cur != null; up++) {
                for (int id : ids) {
                    if (id == 0) continue;
                    View v = cur.findViewById(id);
                    if (v instanceof TextView tv && tv.isShown()) return parseCount(tv.getText());
                }
                cur = cur.getParent() instanceof View p ? p : null;
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ header post count: " + t);
        }
        return -1;
    }

    /** "0" → 0, "1,234" → 1234, "12.5K" → a positive number; -1 when it isn't a count. */
    static int parseCount(CharSequence text) {
        if (text == null) return -1;
        String t = text.toString().trim();
        if (t.isEmpty()) return -1;
        boolean digit = false, nonZero = false;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (Character.isDigit(c)) {
                digit = true;
                if (Character.digit(c, 10) != 0) nonZero = true;
            }
        }
        if (!digit) return -1;
        if (!nonZero) return 0;
        String plain = t.replaceAll("[\\s,.\u00A0\u202F'’]", "");
        if (plain.matches("\\d{1,9}")) return Integer.parseInt(plain);
        return Integer.MAX_VALUE; // abbreviated (12.5K, 1M): more than zero is all that matters
    }

    /** The profile's post count from its User model, -1 when unknown. */
    private static int mediaCount(Object user) {
        if (user == null) return -1;
        try {
            Object v = ps.reso.instaeclipse.utils.core.IgModels.read(user, "media_count");
            return v instanceof Number n ? n.intValue() : -1;
        } catch (Throwable ignored) {
            return -1;
        }
    }

    /** The bio from the User model: typed getter, else the generic accessor of 458+; null when empty. */
    private static String bioOf(Object user) {
        String bio = null;
        if (bioGetter != null && user != null) {
            try {
                Object b = bioGetter.invoke(user);
                if (b != null) bio = String.valueOf(b);
            } catch (Throwable ignored) { }
        }
        if ((bio == null || bio.isEmpty()) && user != null) {
            bio = IgModels.readString(user, "biography");
            if (bio == null || bio.isEmpty()) bio = IgModels.readString(user, "bio");
        }
        return bio;
    }

    private static String invokeUsername(Object user) {
        // Validated chain (typed getter -> field read -> method scan), same as
        // the rest of the module; null when nothing looks like a username.
        return ps.reso.instaeclipse.utils.users.UserUtils.callUsernameGetter(user);
    }

    private static Object fieldValueOfType(Object holder, String typeName) {
        if (holder == null) return null;
        for (Class<?> c = holder.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : SafeReflect.fields(c)) {
                if (Modifier.isStatic(f.getModifiers()) || !f.getType().getName().equals(typeName)) continue;
                try {
                    f.setAccessible(true);
                    Object v = f.get(holder);
                    if (v != null) return v;
                } catch (Throwable ignored) { }
            }
        }
        return null;
    }

    private static Method findNoArgMethod(Class<?> cls, String name) {
        for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                Method m = c.getDeclaredMethod(name);
                m.setAccessible(true);
                return m;
            } catch (NoSuchMethodException ignored) { }
        }
        return null;
    }

    // AppCompatCustomView rationale: this marker subclass is created programmatically
    // in the host process, never inflated from XML and never uses app:tint attributes,
    // so the framework ImageView base is deliberate and avoids pulling AppCompat
    // theme/attribute loading into the host app for a plain tinted button.
    @SuppressLint("AppCompatCustomView")
    private static final class ExtrasButton extends ImageView {
        ExtrasButton(Context context) {
            super(context);
        }
    }

    /** Circled downward chevron (24dp grid), drawn in the bar icon colour. */
    private static final class CircledChevronDrawable extends Drawable {
        private final float unit;
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

        CircledChevronDrawable(float density, int color) {
            unit = density;
            paint.setColor(color);
            paint.setStrokeWidth(1.8f * density);
            paint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            paint.setStyle(android.graphics.Paint.Style.STROKE);
        }

        @Override
        public void draw(android.graphics.Canvas canvas) {
            android.graphics.Rect b = getBounds();
            float x = b.exactCenterX();
            float y = b.exactCenterY();
            canvas.drawCircle(x, y, 9 * unit, paint);
            canvas.drawLine(x - 4 * unit, y - 1.5f * unit, x, y + 2.5f * unit, paint);
            canvas.drawLine(x, y + 2.5f * unit, x + 4 * unit, y - 1.5f * unit, paint);
        }

        @Override
        public int getIntrinsicWidth() {
            return Math.round(24 * unit);
        }

        @Override
        public int getIntrinsicHeight() {
            return Math.round(24 * unit);
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
            invalidateSelf();
        }

        @Override
        public void setColorFilter(android.graphics.ColorFilter filter) {
            paint.setColorFilter(filter);
            invalidateSelf();
        }

        @Override
        public int getOpacity() {
            return android.graphics.PixelFormat.TRANSLUCENT;
        }
    }

    private static Activity activityOf(View v) {
        if (v != null) {
            Activity a = unwrapActivity(v.getContext());
            if (a != null) return a;
            View root = v.getRootView();
            if (root != null) {
                a = unwrapActivity(root.getContext());
                if (a != null) return a;
            }
            for (android.view.ViewParent p = v.getParent(); p instanceof View pv; p = pv.getParent()) {
                a = unwrapActivity(pv.getContext());
                if (a != null) return a;
            }
        }
        return UIHookManager.getLastResumedActivity();
    }

    private static Activity unwrapActivity(Context c) {
        while (c instanceof android.content.ContextWrapper w) {
            if (c instanceof Activity act) return act;
            Context base = w.getBaseContext();
            if (base == null || base == c) break;
            c = base;
        }
        return null;
    }

    private static final String IG_STOCK_PKG = "com.instagram.android";

    @SuppressLint("DiscouragedApi")
    private static int resolveId(android.content.res.Resources r, String pkg, String name) {
        int id = r.getIdentifier(name, "id", pkg);
        if (id == 0 && !IG_STOCK_PKG.equals(pkg)) id = r.getIdentifier(name, "id", IG_STOCK_PKG);
        return id;
    }

    /** Username shown directly in {@code bar}'s action bar title, falling back to {@link #profileUsername(Activity)}. */
    private static String barUsername(View bar, Activity a) {
        if (bar != null) {
            try {
                int titleId = resolveId(bar.getResources(), bar.getContext().getPackageName(), "action_bar_title");
                View t = titleId != 0 ? bar.findViewById(titleId) : null;
                if (t instanceof TextView tv && tv.getText() != null) {
                    String s = tv.getText().toString().trim();
                    if (!s.isEmpty()) return s;
                }
            } catch (Throwable ignored) { }
        }
        return profileUsername(a);
    }

    /** The open profile's username (its header title), or null when no profile is on screen. */
    @SuppressLint("DiscouragedApi")
    public static String profileUsername(Activity a) {
        if (a == null) return null;
        android.content.res.Resources r = a.getResources();
        String pkg = a.getPackageName();
        int header = resolveId(r, pkg, "profile_header_container");
        int title = resolveId(r, pkg, "action_bar_title");
        int bar = resolveId(r, pkg, "profile_action_bar");
        if (header == 0 || title == 0) return null;
        // Profiles stay in the view tree behind other tabs (isShown still true), so both the
        // header and the profile action bar's title must really be on screen.
        View root = a.getWindow().getDecorView();
        if (onScreen(root, header, 0) == null) return null;
        View t = onScreen(root, title, bar);
        if (!(t instanceof TextView tv) || tv.getText() == null) return null;
        String s = tv.getText().toString().trim();
        return s.isEmpty() ? null : s;
    }

    /** A view with {@code id} visible on screen, inside a view with {@code ancestorId} if set. */
    private static View onScreen(View root, int id, int ancestorId) {
        java.util.ArrayDeque<View> st = new java.util.ArrayDeque<>();
        st.push(root);
        android.graphics.Rect rect = new android.graphics.Rect();
        while (!st.isEmpty()) {
            View v = st.pop();
            if (!v.isShown()) continue;
            if (v.getId() == id && v.getGlobalVisibleRect(rect) && rect.width() > 0 && rect.height() > 0
                    && (ancestorId == 0 || hasAncestor(v, ancestorId))) return v;
            if (v instanceof ViewGroup g) for (int i = 0; i < g.getChildCount(); i++) st.push(g.getChildAt(i));
        }
        return null;
    }

    private static boolean hasAncestor(View v, int id) {
        for (Object p = v.getParent(); p instanceof View pv; p = pv.getParent()) if (pv.getId() == id) return true;
        return false;
    }

    /** The bio from the profile's User model: a User reachable from the shown fragments whose
     *  username matches the header. */

    /**
     * Breadth-first from the shown lists' adapters (and the activity) through the Instagram objects
     * they hold (lists, maps, Kotlin flows, ViewModels), nearest first, for a User with this
     * username. Instagram's androidx is obfuscated, so fragments can't be listed by name.
     */
    public static Object findUser(Activity a, String username) {
        Method name = ps.reso.instaeclipse.utils.users.UserUtils.userUsernameGetter;
        if (name == null || a == null) return null;
        Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        java.util.ArrayDeque<Object[]> queue = new java.util.ArrayDeque<>();
        // Roots: the adapters of the shown lists (the profile header and grid are RecyclerViews),
        // then the activity itself.
        java.util.ArrayDeque<View> views = new java.util.ArrayDeque<>();
        views.push(a.getWindow().getDecorView());
        while (!views.isEmpty()) {
            View v = views.pop();
            if (!v.isShown()) continue;
            if (isA(v.getClass(), "androidx.recyclerview.widget.RecyclerView")) queue.add(new Object[]{call(v, "getAdapter"), 0});
            if (v instanceof ViewGroup g) for (int i = 0; i < g.getChildCount(); i++) views.push(g.getChildAt(i));
        }
        queue.add(new Object[]{a, 0});
        int visited = 0;
        while (!queue.isEmpty() && visited++ < 40_000) {
            Object[] e = queue.poll();
            Object o = e[0];
            int depth = (int) e[1];
            if (o == null || !seen.add(o)) continue;
            String cn = o.getClass().getName();
            if (IgModels.isUserClass(cn)) {
                try { if (username.equals(name.invoke(o))) return o; } catch (Throwable ignored) { }
                continue;
            }
            if (depth >= 8) continue;
            if (o instanceof java.util.Map<?, ?> m) {
                try { for (Object v : m.values()) queue.add(new Object[]{v, depth + 1}); } catch (Throwable ignored) { }
                continue;
            }
            if (o instanceof java.util.Collection<?> col) {
                try { int n = 0; for (Object v : col) { if (n++ > 200) break; queue.add(new Object[]{v, depth + 1}); } } catch (Throwable ignored) { }
                continue;
            }
            if (o instanceof Object[] arr) {
                for (int i = 0; i < Math.min(arr.length, 200); i++) queue.add(new Object[]{arr[i], depth + 1});
                continue;
            }
            if (!(cn.startsWith("X.") || cn.startsWith("com.instagram.") || o == a || cn.startsWith("kotlinx.coroutines.flow.")
                    || isA(o.getClass(), "androidx.lifecycle.ViewModel"))) continue;
            for (Class<?> c = o.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                String n = c.getName();
                if (n.startsWith("android.") || n.startsWith("java.") || (n.startsWith("androidx.") && !n.startsWith("androidx.lifecycle.ViewModel")
                        && !n.startsWith("androidx.recyclerview.") && !n.startsWith("androidx.fragment.app.FragmentActivity"))) break;
                for (Field f : SafeReflect.fields(c)) {
                    if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive() || f.getType() == String.class) continue;
                    try {
                        f.setAccessible(true);
                        queue.add(new Object[]{f.get(o), depth + 1});
                    } catch (Throwable ignored) { }
                }
            }
        }
        return null;
    }

    // Instagram's androidx classes come from its own class loader, so they are matched by name.
    private static Object call(Object o, String method) {
        try { return o == null ? null : o.getClass().getMethod(method).invoke(o); } catch (Throwable t) { return null; }
    }

    private static boolean isA(Class<?> c, String name) {
        for (; c != null; c = c.getSuperclass()) if (c.getName().equals(name)) return true;
        return false;
    }

    private static void copy(Context ctx, String text) {
        ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null) return;
        cm.setPrimaryClip(ClipData.newPlainText("InstaEclipse", text));
        ps.reso.instaeclipse.utils.toast.IeToast.makeText(ctx, I18n.t(ctx, R.string.ig_toast_comment_copied), Toast.LENGTH_SHORT).show();
    }


}
