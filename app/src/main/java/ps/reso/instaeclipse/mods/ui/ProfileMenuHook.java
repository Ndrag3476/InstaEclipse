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
            } else if (FeatureFlags.profileMenuTools || FeatureFlags.profileAnalyzer || FeatureFlags.profileSpoofer) {
                FeatureStatusTracker.setBroken("ProfileMenuTools");
            }
            ModuleLog.line(TAG + "✅ installed, bio getter=" + (bioGetter != null ? bioGetter.getName() : "none")
                    + ", flags tools=" + FeatureFlags.profileMenuTools + " analyzer=" + FeatureFlags.profileAnalyzer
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
        return FeatureFlags.profileMenuTools || FeatureFlags.profileAnalyzer || FeatureFlags.profileSpoofer;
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
            Activity a = activityOf(bar.getContext());
            String preferred = profileUsername(a);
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
        return candidates.get(0);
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

    private static void press(View button, View bar) {
        try {
            if (button == null || bar == null) return;
            BarState s = stateOf(bar);
            if (!wantedNow()) return;
            Activity a = activityOf(button.getContext());
            if (a == null || a.isFinishing() || a.isDestroyed()
                    || !button.isAttachedToWindow() || button.getWindowToken() == null) return;
            Object user = s.user;
            if (user == null) {
                user = findUser(a, profileUsername(a));
                s.user = user;
            }
            final Object userFinal = user;
            String username = user != null ? invokeUsername(user) : null;
            if (username == null) username = profileUsername(a);
            final String usernameFinal = username;
            java.util.List<CharSequence> labels = new java.util.ArrayList<>();
            java.util.List<Integer> icons = new java.util.ArrayList<>();
            java.util.List<Runnable> actions = new java.util.ArrayList<>();
            if (FeatureFlags.profileMenuTools) {
                if (username != null && !username.isEmpty()) {
                    labels.add(I18n.t(a, R.string.ig_profile_copy_username));
                    icons.add(R.drawable.m3_copy);
                    actions.add(() -> copy(a, usernameFinal));
                }
                String bio = bioOf(userFinal);
                if (bio != null && !bio.isEmpty()) {
                    final String bioText = bio;
                    labels.add(I18n.t(a, R.string.ig_profile_copy_bio));
                    icons.add(R.drawable.m3_copy);
                    actions.add(() -> copy(a, bioText));
                    if (ps.reso.instaeclipse.utils.feature.FeatureCatalog.on("select_text")) {
                        labels.add(I18n.t(a, R.string.feed_select_bio));
                        icons.add(R.drawable.ic_ui_text_aa);
                        actions.add(() -> ps.reso.instaeclipse.utils.dialog.TextSelectDialog.show(a, bioText));
                    }
                }
                if (username != null && !username.isEmpty()) {
                    labels.add(I18n.t(a, R.string.ig_profile_download_all));
                    icons.add(R.drawable.m3_save);
                    actions.add(() -> ps.reso.instaeclipse.mods.media.ProfileDownloadAll.start(a, usernameFinal));
                }
            }
            if (FeatureFlags.profileSpoofer && userFinal != null && !ProfileSpoofHook.isOwn(userFinal)) {
                labels.add(I18n.t(a, R.string.ig_profile_spoofer_use_profile));
                icons.add(R.drawable.m3_user);
                actions.add(() -> {
                    boolean ok = ProfileSpoofHook.copyProfile(a, userFinal, usernameFinal, bioOf(userFinal));
                    ps.reso.instaeclipse.utils.toast.IeToast.makeText(a, I18n.t(a, ok
                            ? R.string.ig_profile_spoofer_copied : R.string.ig_profile_spoofer_copy_missing),
                            Toast.LENGTH_SHORT).show();
                });
            }
            if (FeatureFlags.profileAnalyzer && userFinal != null) {
                labels.add(I18n.t(a, R.string.ig_pa_analyze));
                icons.add(R.drawable.ic_ui_chart_analyzer);
                actions.add(() -> ps.reso.instaeclipse.mods.misc.ProfileAnalyzer.start(a, userFinal, usernameFinal));
            }
            if (labels.isEmpty()) {
                ps.reso.instaeclipse.utils.toast.IeToast.makeText(a,
                        I18n.t(a, R.string.ig_pa_nothing), Toast.LENGTH_SHORT).show();
                return;
            }
            int[] iconArr = new int[icons.size()];
            for (int i = 0; i < icons.size(); i++) iconArr[i] = icons.get(i);
            String title = usernameFinal != null && !usernameFinal.isEmpty()
                    ? "@" + usernameFinal : I18n.t(a, R.string.ig_pa_actions);
            new ps.reso.instaeclipse.utils.dialog.IeDialog(a)
                    .title(title)
                    .choicesWithIcons(labels.toArray(new CharSequence[0]), iconArr, -1, which -> {
                        try {
                            actions.get(which).run();
                        } catch (Throwable t) {
                            ModuleLog.line(TAG + "⚠️ press action: " + t);
                        }
                    })
                    .show();
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ press: " + t);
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

    private static Activity activityOf(Context c) {
        while (c instanceof android.content.ContextWrapper w) {
            if (c instanceof Activity act) return act;
            c = w.getBaseContext();
        }
        return UIHookManager.getCurrentActivity();
    }

    /** The open profile's username (its header title), or null when no profile is on screen. */
    @SuppressLint("DiscouragedApi")
    public static String profileUsername(Activity a) {
        if (a == null) return null;
        android.content.res.Resources r = a.getResources();
        String pkg = a.getPackageName();
        int header = r.getIdentifier("profile_header_container", "id", pkg);
        int title = r.getIdentifier("action_bar_title", "id", pkg);
        int bar = r.getIdentifier("profile_action_bar", "id", pkg);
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
