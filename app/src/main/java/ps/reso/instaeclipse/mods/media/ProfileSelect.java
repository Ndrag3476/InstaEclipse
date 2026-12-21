package ps.reso.instaeclipse.mods.media;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedHelpers;
import ps.reso.instaeclipse.utils.core.IgModels;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.ModuleLog;
import ps.reso.instaeclipse.utils.ui.ResIds;

/**
 * Select several posts on a profile and download them (part of the download buttons).
 *
 * <p>A check button goes into the profile action bar ({@code right_action_bar_buttons}). In select
 * mode every grid cell on screen ({@code image_button}, posts and Reels tabs) gets a layer on top
 * that takes the tap, dims the cell and draws a tick when it's picked. A bar at the bottom shows
 * the count with Select all (every post seen so far), Cancel and Download. Leaving the profile ends
 * the mode.
 *
 * <p>A cell's post is read from the view itself (its fields or tag) or, for the posts tab where a
 * row holds three cells, from the row's view holder in column order.
 */
public final class ProfileSelect {

    private static final String TAG = "(InstaEclipse | ProfileSelect) ";
    private static final String BTN_TAG = "ie_profile_select_btn";
    private static final String LAYER_TAG = "ie_profile_select_layer";
    private static final String FRAGMENT = "com.instagram.profile.fragment.UserDetailFragment";
    private static final int MAX = 100;
    private static final long SPACING_MS = 700;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** Profiles with a layout listener, each with the token of its one listener. */
    private static final Map<View, Object> WATCHED = new WeakHashMap<>();

    /** The one select session (one profile on screen at a time). */
    private static Session session;

    private ProfileSelect() {}

    static final String KEY = "profile_select";

    static boolean on() {
        return ps.reso.instaeclipse.utils.feature.FeatureCatalog.on(KEY);
    }

    static void install(ClassLoader cl) {
        try {
            XposedHelpers.findAndHookMethod(cl.loadClass("androidx.fragment.app.Fragment"), "onResume", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                    if (!on() || !isProfileFragment(param.thisObject)) return;
                    View root;
                    try { root = (View) param.thisObject.getClass().getMethod("getView").invoke(param.thisObject); }
                    catch (Throwable t) { return; }
                    if (root == null) return;
                    root.postDelayed(() -> inject(root), 500);
                    // IG rebuilds the action bar buttons (dropping ours): add again when missing
                    if (!WATCHED.containsKey(root)) watch(root);
                }
            });
            ModuleLog.line(TAG + "installed");
            ps.reso.instaeclipse.utils.feature.FeatureStatusTracker.setHooked("ProfileSelect");
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ " + t);
        }
    }

    /**
     * Adds the button again after a layout that dropped it. The listener sits on the window, so it
     * holds the profile weakly and leaves once that profile is gone (one per profile otherwise
     * piles up, each looking through its profile on every layout of every screen).
     */
    private static void watch(View profile) {
        java.lang.ref.WeakReference<View> ref = new java.lang.ref.WeakReference<>(profile);
        Object token = new Object();
        WATCHED.put(profile, token);
        ViewTreeObserver vto = profile.getViewTreeObserver();
        vto.addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override public void onGlobalLayout() {
                View root = ref.get();
                if (root == null || WATCHED.get(root) != token) {
                    if (vto.isAlive()) vto.removeOnGlobalLayoutListener(this);
                    return;
                }
                if (on() && root.isShown() && root.findViewWithTag(BTN_TAG) == null) inject(root);
            }
        });
        profile.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { }
            @Override public void onViewDetachedFromWindow(View v) {
                if (WATCHED.get(v) == token) WATCHED.remove(v);
                v.removeOnAttachStateChangeListener(this);
            }
        });
    }

    private static boolean isProfileFragment(Object f) {
        for (Class<?> c = f.getClass(); c != null && c != Object.class; c = c.getSuperclass())
            if (c.getName().equals(FRAGMENT)) return true;
        return false;
    }

    private static void inject(View root) {
        try {
            Context ctx = root.getContext();
            int rightId = ResIds.id(ctx, "right_action_bar_buttons");
            if (rightId == 0 || !(root.findViewById(rightId) instanceof ViewGroup bar)
                    || bar.findViewWithTag(BTN_TAG) != null) return;
            int icon = ResIds.drawable(ctx, "instagram_circle_check_outline_24");
            if (icon == 0) return;
            ImageView btn = new ImageView(ctx);
            btn.setTag(BTN_TAG);
            btn.setImageResource(icon);
            ImageView sib = null;
            for (int i = 0; i < bar.getChildCount() && sib == null; i++)
                if (bar.getChildAt(i) instanceof ImageView iv) sib = iv;
            if (sib != null && sib.getImageTintList() != null) btn.setImageTintList(sib.getImageTintList());
            else if (sib != null && sib.getColorFilter() != null) btn.setColorFilter(sib.getColorFilter());
            else btn.setColorFilter(textColor(ctx));
            btn.setScaleType(ImageView.ScaleType.CENTER);
            btn.setContentDescription(I18n.t(ctx, R.string.dl_select_posts));
            int w = (int) (48 * ctx.getResources().getDisplayMetrics().density);
            btn.setLayoutParams(new LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.MATCH_PARENT));
            btn.setOnClickListener(v -> toggle(root));
            bar.addView(btn, 0);
            ModuleLog.line(TAG + "button added");
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ inject: " + t);
        }
    }

    private static int textColor(Context ctx) {
        TypedValue tv = new TypedValue();
        if (ctx.getTheme().resolveAttribute(android.R.attr.textColorPrimary, tv, true)) {
            try { return ctx.getResources().getColorStateList(tv.resourceId, ctx.getTheme()).getDefaultColor(); }
            catch (Throwable ignored) { if (tv.data != 0) return tv.data; }
        }
        return Color.WHITE;
    }

    private static void toggle(View root) {
        if (session != null) { session.end(); return; }
        if (!(InlineDownloadButtons.activityOf(root) instanceof Activity a)) return;
        if (!hasSelectableMedia(root)) {
            ps.reso.instaeclipse.utils.toast.IeToast.makeText(
                    a, I18n.t(a, R.string.ig_profile_dl_none), Toast.LENGTH_SHORT).show();
            return;
        }
        session = new Session(a, root);
        session.start();
    }

    /** True if the active profile tab has at least one selectable media cell on screen. */
    static boolean hasSelectableMedia(View root) {
        if (root == null) return false;
        int cellId = ResIds.id(root.getContext(), "image_button");
        int clipId = ResIds.id(root.getContext(), "preview_clip_thumbnail");
        if (cellId == 0 && clipId == 0) return false;
        int[] rootLoc = new int[2];
        root.getLocationOnScreen(rootLoc);
        int rootLeft = rootLoc[0];
        int rootRight = rootLeft + root.getWidth();
        int[] loc = new int[2];
        ArrayDeque<View> st = new ArrayDeque<>();
        st.push(root);
        while (!st.isEmpty()) {
            View v = st.pop();
            if (v.getVisibility() != View.VISIBLE) continue;
            int id = v.getId();
            if ((id == cellId && cellId != 0) || (id == clipId && clipId != 0)) {
                if (v.getWidth() > 0 && v.getHeight() > 0 && v.getParent() instanceof ViewGroup) {
                    v.getLocationOnScreen(loc);
                    boolean inHorizontalBounds = rootRight <= rootLeft
                            || (loc[0] + v.getWidth() > rootLeft && loc[0] < rootRight);
                    if (inHorizontalBounds && mediaOfCell(v) != null) return true;
                }
                continue;
            }
            if (v instanceof ViewGroup g) {
                for (int i = 0; i < g.getChildCount(); i++) st.push(g.getChildAt(i));
            }
        }
        return false;
    }

    // ---- session ------------------------------------------------------------

    private static final class Session {
        final Activity activity;
        final View profileRoot;
        /** Selected posts by id, in the order they were picked. */
        final Map<String, Object> picked = new LinkedHashMap<>();
        /** Every post seen in a cell during this session, for Select all. */
        final Map<String, Object> seen = new LinkedHashMap<>();
        final List<View> layers = new ArrayList<>();
        FrameLayout bar;
        TextView count;
        ViewTreeObserver.OnPreDrawListener decorate;
        boolean ended;

        Session(Activity a, View root) { activity = a; profileRoot = root; }

        void start() {
            ViewGroup content = activity.findViewById(android.R.id.content);
            if (content == null) { session = null; return; }
            buildBar(content);
            decorate = () -> {
                if (ended) return true;
                if (!profileRoot.isAttachedToWindow() || !profileRoot.isShown()) { end(); return true; }
                decorateCells(profileRoot);
                return true;
            };
            profileRoot.getViewTreeObserver().addOnPreDrawListener(decorate);
            decorateCells(profileRoot);
            profileRoot.invalidate();
            ModuleLog.line(TAG + "select mode on");
        }

        void end() {
            if (ended) return;
            ended = true;
            if (session == this) session = null;
            try { profileRoot.getViewTreeObserver().removeOnPreDrawListener(decorate); } catch (Throwable ignored) {}
            for (View l : layers) if (l.getParent() instanceof ViewGroup g) g.removeView(l);
            layers.clear();
            if (bar != null && bar.getParent() instanceof ViewGroup g) g.removeView(bar);
        }

        /** Puts a tap layer on every grid cell on screen that doesn't have one yet. */
        void decorateCells(View root) {
            int cellId = ResIds.id(root.getContext(), "image_button");
            int clipId = ResIds.id(root.getContext(), "preview_clip_thumbnail");
            ArrayDeque<View> st = new ArrayDeque<>();
            st.push(root);
            while (!st.isEmpty()) {
                View v = st.pop();
                if (v.getVisibility() != View.VISIBLE) continue;
                int id = v.getId();
                if ((id == cellId && cellId != 0) || (id == clipId && clipId != 0)) {
                    if (v.getParent() instanceof ViewGroup cell) layer(cell, v);
                    continue;
                }
                if (v instanceof ViewGroup g) for (int i = 0; i < g.getChildCount(); i++) st.push(g.getChildAt(i));
            }
        }

        void layer(ViewGroup cell, View image) {
            Object media = mediaOfCell(image);
            CellLayer l = cell.findViewWithTag(LAYER_TAG);
            if (l == null) {
                l = new CellLayer(cell.getContext());
                l.setTag(LAYER_TAG);
                cell.addView(l, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                layers.add(l);
            }
            String id = media == null ? null : idOf(media);
            if (id != null) seen.put(id, media);
            if (l.mediaId == null ? id != null : !l.mediaId.equals(id)) {
                l.mediaId = id;
                l.invalidate();
            }
            final CellLayer layer = l;
            l.setOnClickListener(v -> {
                if (layer.mediaId == null) return;
                if (picked.remove(layer.mediaId) == null) {
                    if (picked.size() >= MAX) {
                        toast(I18n.t(activity, R.string.dl_select_max, MAX));
                        return;
                    }
                    Object m = seen.get(layer.mediaId);
                    if (m != null) picked.put(layer.mediaId, m);
                }
                refresh();
            });
        }

        void refresh() {
            for (View l : layers) l.invalidate();
            if (count != null) count.setText(I18n.t(activity, R.string.dl_select_count, picked.size()));
        }

        void buildBar(ViewGroup content) {
            ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            Context c = activity;
            float d = c.getResources().getDisplayMetrics().density;
            boolean dark = isDark(c);
            int bgColor = dark ? 0xF51C2126 : 0xF7FFF8F8;
            int tonalBg = dark ? 0xFF272D34 : 0xFFEEDCE0;
            int borderColor = dark ? 0x33FFFFFF : 0x1F000000;
            int textColor = dark ? 0xFFF5F5F5 : 0xFF111111;
            int subColor = dark ? 0xFFB4BAC0 : 0xFF524345;
            int accent = accentOf(dark);
            int onAccent = ps.reso.instaeclipse.utils.ui.Contrast.on(accent);

            bar = new FrameLayout(c);
            ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.markModuleDialogView(bar);
            LinearLayout container = new LinearLayout(c);
            container.setOrientation(LinearLayout.VERTICAL);
            container.setPadding((int) (14 * d), (int) (6 * d), (int) (14 * d), (int) (12 * d));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(bgColor);
            bg.setCornerRadius(28 * d);
            bg.setStroke(Math.max(1, (int) d), borderColor);
            container.setBackground(bg);
            container.setClickable(true);

            LinearLayout header = new LinearLayout(c);
            header.setOrientation(LinearLayout.HORIZONTAL);
            header.setGravity(Gravity.CENTER_VERTICAL);

            count = new TextView(c);
            count.setTextColor(textColor);
            count.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            count.setTypeface(Typeface.DEFAULT_BOLD);
            count.setSingleLine(true);
            count.setEllipsize(android.text.TextUtils.TruncateAt.END);
            count.setPadding((int) (6 * d), 0, (int) (8 * d), 0);
            header.addView(count, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            header.addView(closeAction(c, d, subColor, v -> end()));

            LinearLayout actions = new LinearLayout(c);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            actions.setGravity(Gravity.CENTER_VERTICAL);
            TextView selectAll = pillAction(c, I18n.t(c, R.string.dl_select_all),
                    textColor, tonalBg, borderColor, v -> {
                for (Map.Entry<String, Object> e : seen.entrySet()) {
                    if (picked.size() >= MAX) break;
                    picked.put(e.getKey(), e.getValue());
                }
                refresh();
            });
            LinearLayout.LayoutParams salp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            salp.setMarginEnd((int) (8 * d));
            actions.addView(selectAll, salp);

            TextView dl = pillAction(c, I18n.t(c, R.string.ig_dl_title),
                    onAccent, accent, Color.TRANSPARENT, v -> download());
            actions.addView(dl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            container.addView(header, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            alp.topMargin = (int) (4 * d);
            container.addView(actions, alp);

            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
            int side = (int) (12 * d);
            int leftInset = horizontalInset(content, true);
            int rightInset = horizontalInset(content, false);
            lp.setMargins(side + leftInset, 0, side + rightInset, bottomGap(content, d));
            bar.addView(container, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            bar.setElevation(4 * d);
            content.addView(bar, lp);
            refresh();
            });
        }

        View closeAction(Context c, float d, int tint, View.OnClickListener click) {
            int size = (int) (48 * d);
            android.graphics.drawable.Drawable ic = I18n.drawable(c, R.drawable.m3_close);
            View btn;
            if (ic != null) {
                ImageView iv = new ImageView(c);
                iv.setImageDrawable(ic);
                iv.setImageTintList(android.content.res.ColorStateList.valueOf(tint));
                iv.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                int pad = (int) (14 * d);
                iv.setPadding(pad, pad, pad, pad);
                btn = iv;
            } else {
                TextView tv = new TextView(c);
                tv.setText("×");
                tv.setTextColor(tint);
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
                tv.setGravity(Gravity.CENTER);
                btn = tv;
            }
            btn.setContentDescription(c.getString(android.R.string.cancel));
            btn.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override
                public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setClassName(Button.class.getName());
                }
            });
            btn.setOnClickListener(click);
            btn.setLayoutParams(new LinearLayout.LayoutParams(size, size));
            return btn;
        }

        /** Space under the bar: keep it above Instagram's tab bar or system navigation bar. */
        int bottomGap(ViewGroup content, float d) {
            int gap = (int) (12 * d);
            int tabId = ResIds.id(activity, "tab_bar");
            View tabs = tabId == 0 ? null : activity.findViewById(tabId);
            if (tabs != null && tabs.isShown()) {
                int[] t = new int[2], c = new int[2];
                tabs.getLocationInWindow(t);
                content.getLocationInWindow(c);
                int fromBottom = c[1] + content.getHeight() - t[1];
                if (fromBottom > 0) return gap + fromBottom;
            }
            return gap + bottomInset(content);
        }

        int bottomInset(View v) {
            try {
                WindowInsets insets = v.getRootWindowInsets();
                if (insets == null) return 0;
                if (Build.VERSION.SDK_INT >= 30) {
                    return insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()).bottom;
                }
                return insets.getSystemWindowInsetBottom();
            } catch (Throwable ignored) {
                return 0;
            }
        }

        int horizontalInset(View v, boolean left) {
            try {
                WindowInsets insets = v.getRootWindowInsets();
                if (insets == null) return 0;
                if (Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                    return left ? i.left : i.right;
                }
                return left ? insets.getSystemWindowInsetLeft() : insets.getSystemWindowInsetRight();
            } catch (Throwable ignored) {
                return 0;
            }
        }

        TextView pillAction(Context c, String label, int textColor, int fillColor, int strokeColor,
                            View.OnClickListener click) {
            float d = c.getResources().getDisplayMetrics().density;
            TextView t = new TextView(c);
            t.setText(label);
            t.setTextColor(textColor);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            t.setGravity(Gravity.CENTER);
            t.setSingleLine(true);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            t.setMinHeight((int) (48 * d));
            t.setMinWidth((int) (48 * d));
            t.setPadding((int) (14 * d), (int) (10 * d), (int) (14 * d), (int) (10 * d));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(fillColor);
            bg.setCornerRadius(24 * d);
            if (strokeColor != Color.TRANSPARENT) bg.setStroke(Math.max(1, (int) d), strokeColor);
            t.setBackground(bg);
            t.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override
                public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setClassName(Button.class.getName());
                }
            });
            t.setOnClickListener(click);
            return t;
        }

        static boolean isDark(Context c) {
            return (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                    == Configuration.UI_MODE_NIGHT_YES;
        }

        static int accentOf(boolean dark) {
            return ps.reso.instaeclipse.mods.ui.theme.IgThemeEngine.accentOr(dark ? 0xFFFFB1C2 : 0xFF9A3D58);
        }

        void download() {
            if (picked.isEmpty()) { toast(I18n.t(activity, R.string.dl_select_none)); return; }
            List<Object> medias = new ArrayList<>(picked.values());
            end();
            toast(I18n.t(activity, R.string.ig_profile_dl_started, medias.size()));
            ModuleLog.line(TAG + "downloading " + medias.size());
            for (int i = 0; i < medias.size(); i++) {
                final Object media = medias.get(i);
                MAIN.postDelayed(() -> {
                    try {
                        SelectedMediaDownloads.Captured c = SelectedMediaDownloads.capture(activity, media, "post");
                        if (c.children.isEmpty()) SelectedMediaDownloads.start(activity, c, c.video != null, true);
                        else for (SelectedMediaDownloads.Captured child : c.children)
                            SelectedMediaDownloads.start(activity, child, child.video != null, true);
                    } catch (Throwable t) {
                        ModuleLog.line(TAG + "skip: " + t.getClass().getSimpleName());
                    }
                }, i * SPACING_MS);
            }
        }

        void toast(String s) {
            ps.reso.instaeclipse.utils.toast.IeToast.makeText(activity, s, Toast.LENGTH_SHORT).show();
        }

        /** The tap layer over a cell: dims and ticks it when picked. */
        final class CellLayer extends View {
            String mediaId;
            final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
            final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);

            CellLayer(Context c) {
                super(c);
                setClickable(true);
                stroke.setStyle(Paint.Style.STROKE);
                stroke.setColor(Color.WHITE);
                stroke.setStrokeCap(Paint.Cap.ROUND);
                stroke.setStrokeJoin(Paint.Join.ROUND);
            }

            @Override protected void onDraw(Canvas canvas) {
                float d = getResources().getDisplayMetrics().density;
                boolean on = mediaId != null && picked.containsKey(mediaId);
                if (on) canvas.drawColor(0x66000000);
                float r = 11 * d, cx = 10 * d + r, cy = 10 * d + r;
                if (on) {
                    int accent = accentOf(isDark(getContext()));
                    int checkColor = ps.reso.instaeclipse.utils.ui.Contrast.on(accent);
                    fill.setColor(accent);
                    canvas.drawCircle(cx, cy, r, fill);
                    stroke.setColor(checkColor);
                    stroke.setStrokeWidth(2.2f * d);
                    android.graphics.Path p = new android.graphics.Path();
                    p.moveTo(cx - r * 0.42f, cy);
                    p.lineTo(cx - r * 0.1f, cy + r * 0.34f);
                    p.lineTo(cx + r * 0.46f, cy - r * 0.32f);
                    canvas.drawPath(p, stroke);
                    stroke.setColor(0xCCFFFFFF);
                    stroke.setStrokeWidth(1.5f * d);
                    canvas.drawCircle(cx, cy, r, stroke);
                } else {
                    fill.setColor(0x44000000);
                    canvas.drawCircle(cx, cy, r, fill);
                    stroke.setColor(Color.WHITE);
                    stroke.setStrokeWidth(2 * d);
                    canvas.drawCircle(cx, cy, r, stroke);
                }
            }
        }
    }

    // ---- cell -> post -------------------------------------------------------

    private static final Set<String> LOGGED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** The post shown in a grid cell, or null. */
    static Object mediaOfCell(View image) {
        View v = image;
        for (int up = 0; up < 3 && v != null; up++) {
            Object m = findMedia(v.getTag(), 2);
            if (m == null) m = findMediaInView(v);
            if (m != null) { logOnce("cell: from view " + up); return m; }
            v = v.getParent() instanceof View p ? p : null;
        }
        // Posts tab: a row of three cells, one view holder per row.
        View cell = image;
        View row = image.getParent() instanceof View p ? p : null;
        while (row != null && !isRecyclerView(row.getParent() == null ? null : row.getParent().getClass())) {
            cell = row;
            row = row.getParent() instanceof View p2 ? p2 : null;
        }
        if (row == null || !(row.getParent() instanceof ViewGroup rv)) return null;
        Object holder;
        try { holder = rv.getClass().getMethod("getChildViewHolder", View.class).invoke(rv, row); }
        catch (Throwable t) { return null; }
        List<Object> medias = new ArrayList<>();
        collectMedia(holder, 3, medias, Collections.newSetFromMap(new IdentityHashMap<>()));
        if (medias.isEmpty()) { logOnce("cell: no media in holder " + (holder == null ? null : holder.getClass().getName())); return null; }
        int column = columnOf(row, image);
        logOnce("cell: holder " + medias.size() + " media(s)");
        if (medias.size() == 1) return medias.get(0);
        return column >= 0 && column < medias.size() ? medias.get(column) : null;
    }

    private static void logOnce(String m) { if (LOGGED.add(m)) ModuleLog.line(TAG + m); }

    /** Index of the cell holding {@code image} among the row's cells, left to right. */
    private static int columnOf(View row, View image) {
        int cellId = image.getId();
        List<View> cells = new ArrayList<>();
        ArrayDeque<View> st = new ArrayDeque<>();
        st.push(row);
        while (!st.isEmpty()) {
            View v = st.pop();
            if (v.getId() == cellId) { cells.add(v); continue; }
            if (v instanceof ViewGroup g) for (int i = 0; i < g.getChildCount(); i++) st.push(g.getChildAt(i));
        }
        final boolean rtl = row.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        cells.sort((a, b) -> {
            int[] la = new int[2], lb = new int[2];
            a.getLocationInWindow(la);
            b.getLocationInWindow(lb);
            return rtl ? Integer.compare(lb[0], la[0]) : Integer.compare(la[0], lb[0]);
        });
        return cells.indexOf(image);
    }

    private static boolean isRecyclerView(Class<?> c) {
        for (; c != null; c = c.getSuperclass()) if (c.getName().equals("androidx.recyclerview.widget.RecyclerView")) return true;
        return false;
    }

    private static Object findMediaInView(View v) {
        for (Class<?> c = v.getClass(); c != null && !c.getName().startsWith("android."); c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive() || View.class.isAssignableFrom(f.getType())) continue;
                try {
                    f.setAccessible(true);
                    Object m = findMedia(f.get(v), 1);
                    if (m != null) return m;
                } catch (Throwable ignored) {}
            }
        }
        return null;
    }

    private static Object findMedia(Object o, int depth) {
        if (o == null) return null;
        if (IgModels.isMedia(o)) return o;
        if (depth <= 0) return null;
        String n = o.getClass().getName();
        if (!(n.startsWith("X.") || n.startsWith("com.instagram."))) return null;
        for (Class<?> c = o.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive() || View.class.isAssignableFrom(f.getType())) continue;
                try {
                    f.setAccessible(true);
                    Object m = findMedia(f.get(o), depth - 1);
                    if (m != null) return m;
                } catch (Throwable ignored) {}
            }
        }
        return null;
    }

    /** All posts reachable from a view holder, in field order (each once). */
    private static void collectMedia(Object o, int depth, List<Object> out, Set<Object> seen) {
        if (o == null || !seen.add(o)) return;
        if (IgModels.isMedia(o)) { if (!out.contains(o)) out.add(o); return; }
        if (depth <= 0) return;
        if (o instanceof List<?> list) {
            for (Object x : new ArrayList<>(list)) collectMedia(x, depth - 1, out, seen);
            return;
        }
        if (o instanceof Object[] arr) {
            for (Object x : arr) collectMedia(x, depth - 1, out, seen);
            return;
        }
        String n = o.getClass().getName();
        if (!(n.startsWith("X.") || n.startsWith("com.instagram."))) return;
        for (Class<?> c = o.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive() || View.class.isAssignableFrom(f.getType())) continue;
                try {
                    f.setAccessible(true);
                    collectMedia(f.get(o), depth - 1, out, seen);
                } catch (Throwable ignored) {}
            }
        }
    }

    private static String idOf(Object media) {
        try {
            Object id = media.getClass().getMethod("getId").invoke(media);
            if (id instanceof String s && !s.isEmpty()) return s;
        } catch (Throwable ignored) {}
        return "obj" + System.identityHashCode(media);
    }
}
