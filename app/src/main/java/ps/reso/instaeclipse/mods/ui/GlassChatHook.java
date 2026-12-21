package ps.reso.instaeclipse.mods.ui;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RecordingCanvas;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.DrawableContainer;
import android.graphics.drawable.DrawableWrapper;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Map;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine;
import ps.reso.instaeclipse.mods.ui.theme.IgThemeEngine;
import ps.reso.instaeclipse.utils.core.JitGuard;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Glass in DM chats: messages scroll under a glass chat header reaching seamlessly under the
 * status bar, with uniform round glass drops behind buttons, glass capsules behind floating title
 * pills, and a live glass message composer capsule — all powered by {@link GlassConfig} and
 * {@link GlassLook} ({@link GlassConfig.Surface#CHATS}).
 */
public final class GlassChatHook {
    private static final String TAG = "(InstaEclipse | GlassChat) ";
    private static final String[] AVATAR_NAMES = {
            "header_avatar", "header_avatar_view", "floating_header_avatar",
            "floating_header_faceswarm", "floating_header_group_photo_faceswarm",
            "header_faceswarm", "header_group_photo_faceswarm", "header_event_cover"
    };
    private static final java.util.Set<View> watched =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    private static final Map<View, Chat> chats = new java.util.WeakHashMap<>();
    private static int headerId, contentId, rightButtonsId, leftButtonId, backButtonId;
    private static int textAreaId, textAreaContainerId, composerContainerId;
    private static int businessBarId, bannerContainerId, lazyHostId;
    private static final int[] avatarIds = new int[AVATAR_NAMES.length];
    private static boolean idsResolved, layoutLogged;
    private static int backgroundAttr = -1;
    private static WeakReference<View> lastHeader = new WeakReference<>(null);
    private static final java.util.Set<Integer> loggedHeaderHeights = new java.util.HashSet<>();

    private GlassChatHook() {}

    /** The Chat whose message list is {@code rv}, or null. */
    private static Chat chatForList(View rv) {
        if (rv == null) return null;
        for (Chat c : chats.values()) {
            if (c.restored) continue;
            if (c.messageListRef.get() == rv || c.paddedListRef.get() == rv) return c;
        }
        return null;
    }

    /**
     * Instagram's older View chat list (DirectMessageListLinearLayoutManager) follows the newest
     * message itself: after each layout its "scroll bottom into viewport" helper pulls the newest
     * row up, but only when it sticks out less than 50dp, and its top-aligned row is sized against
     * the list's top padding. With Glass chats the list gets extra top padding (it runs under the
     * glass header), so this hooks two spots of that layout manager:
     * <ul>
     *   <li>the private "top padding to keep" getter adds our padding, so Instagram sizes its
     *       top-aligned row as if the padding were its own;</li>
     *   <li>after a layout, if the chat sat at the bottom just before it and the newest row now
     *       ends below the list's visible area (or behind the glass message bar), the list
     *       scrolls it fully into view, like Instagram does for small overflows.</li>
     * </ul>
     */
    static final class ListFollow {
        private static final String LM = "instagram.features.direct.messagethread.DirectMessageListLinearLayoutManager";
        private static volatile boolean tried;
        private static final Map<Object, Boolean> atBottomBefore = new java.util.WeakHashMap<>();
        private static boolean padLogged, layoutLogged, followLogged;

        static void install(View list) {
            if (tried || list == null) return;
            tried = true;
            try {
                Class<?> lm = Class.forName(LM, false, list.getClass().getClassLoader());
                // androidx names are minified on newer Instagram builds: match by shape.
                Method padGetter = null, layout = null, completed = null;
                for (Method m : lm.getDeclaredMethods()) {
                    int mod = m.getModifiers();
                    Class<?>[] p = m.getParameterTypes();
                    if (Modifier.isStatic(mod)) continue;
                    if (m.getReturnType() == int.class && p.length == 0 && Modifier.isPrivate(mod)) {
                        if (padGetter != null) { padGetter = null; break; }
                        padGetter = m;
                    }
                }
                for (Method m : lm.getDeclaredMethods()) {
                    Class<?>[] p = m.getParameterTypes();
                    if (Modifier.isStatic(m.getModifiers()) || m.getReturnType() != void.class || p.length != 2) continue;
                    if (p[0].isPrimitive() || p[1].isPrimitive() || View.class.isAssignableFrom(p[0])
                            || View.class.isAssignableFrom(p[1]) || p[0] == p[1]) continue;
                    if (p[0].getName().startsWith("java.") || p[1].getName().startsWith("java.")) continue;
                    if (layout != null) { layout = null; break; }
                    layout = m;
                }
                if (layout != null) {
                    Class<?> state = layout.getParameterTypes()[1];
                    for (Method m : lm.getDeclaredMethods()) {
                        Class<?>[] p = m.getParameterTypes();
                        if (Modifier.isStatic(m.getModifiers()) || m.getReturnType() != void.class
                                || p.length != 1 || p[0] != state) continue;
                        if (completed != null) { completed = null; break; }
                        completed = m;
                    }
                }
                int hooked = 0;
                if (padGetter != null) {
                    XposedBridge.hookMethod(padGetter, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            JitGuard.tick(param.method);
                            if (param.getResult() instanceof Integer r) param.setResult(topPad(param.thisObject, r));
                        }
                    });
                    hooked++;
                }
                if (layout != null && completed != null) {
                    XposedBridge.hookMethod(layout, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            JitGuard.tick(param.method);
                            before(param.thisObject);
                        }
                    });
                    XposedBridge.hookMethod(completed, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            JitGuard.tick(param.method);
                            after(param.thisObject);
                        }
                    });
                    hooked += 2;
                }
                ModuleLog.line(TAG + "message list follow: " + hooked + "/3 hooks on " + lm.getSimpleName()
                        + " (padding " + (padGetter != null ? padGetter.getName() : "-")
                        + ", layout " + (layout != null ? layout.getName() : "-")
                        + ", done " + (completed != null ? completed.getName() : "-") + ")");
            } catch (ClassNotFoundException e) {
                ModuleLog.line(TAG + "message list follow: no " + LM.substring(LM.lastIndexOf('.') + 1));
            } catch (Throwable t) {
                ModuleLog.line(TAG + "⚠️ message list follow: " + t);
            }
        }

        private static java.lang.reflect.Field lmField;

        /** The layout manager object of a RecyclerView (field found once by value). */
        private static Object lmOf(View rv) {
            try {
                java.lang.reflect.Field f = lmField;
                if (f != null && f.getDeclaringClass().isInstance(rv)) return f.get(rv);
                for (Class<?> c = rv.getClass(); c != null && c != View.class; c = c.getSuperclass()) {
                    if (!c.getName().equals("androidx.recyclerview.widget.RecyclerView")) continue;
                    for (java.lang.reflect.Field x : c.getDeclaredFields()) {
                        if (x.getType().isPrimitive() || Modifier.isStatic(x.getModifiers())) continue;
                        x.setAccessible(true);
                        Object v = x.get(rv);
                        if (v != null && v.getClass().getName().equals(LM)) {
                            lmField = x;
                            return v;
                        }
                    }
                }
            } catch (Throwable ignored) {}
            return null;
        }

        /** The chat message list this layout manager lays out. */
        private static ViewGroup listOf(Object lm) {
            for (Chat c : chats.values()) {
                if (c.restored) continue;
                ViewGroup rv = c.messageListRef.get();
                if (rv != null && rv.isAttachedToWindow() && lmOf(rv) == lm) return rv;
            }
            return null;
        }

        private static int topPad(Object lm, int result) {
            try {
                if (result != 0) return result;
                ViewGroup rv = listOf(lm);
                Chat c = chatForList(rv);
                if (c == null || c.paddedListRef.get() != rv || c.listPadApplied <= 0) return result;
                if (!padLogged) {
                    padLogged = true;
                    ModuleLog.line(TAG + "message list top row sized for the glass header (" + c.listPadApplied + "px)");
                }
                return Math.min(c.listPadApplied, rv.getPaddingTop());
            } catch (Throwable t) {
                return result;
            }
        }

        /** Bottom of the area where a message row is really visible, in list coordinates. */
        private static int visibleBottom(ViewGroup rv, Chat c) {
            int bottom = rv.getHeight() - rv.getPaddingBottom();
            View bar = c != null ? c.pillTargetRef.get() : null;
            if (bar != null && bar.isShown() && bar.getHeight() > 0) {
                int[] at = new int[2];
                rv.getLocationInWindow(at);
                int top = at[1];
                bar.getLocationInWindow(at);
                int barTop = at[1] - top;
                if (barTop > 0 && barTop < bottom) bottom = barTop;
            }
            return bottom;
        }

        /** The lowest row (the newest message in Instagram's reversed list), or null. */
        private static View lowest(ViewGroup rv) {
            View low = null;
            for (int i = 0; i < rv.getChildCount(); i++) {
                View ch = rv.getChildAt(i);
                if (ch.getVisibility() != View.VISIBLE || ch.getHeight() <= 0) continue;
                if (low == null || ch.getBottom() > low.getBottom()) low = ch;
            }
            return low;
        }

        private static void before(Object lm) {
            try {
                if (!on() || atBottomBefore.containsKey(lm)) return;
                ViewGroup rv = listOf(lm);
                Chat c = chatForList(rv);
                if (c == null) return;
                View low = lowest(rv);
                if (low == null) return;
                int slop = Math.round(24 * rv.getResources().getDisplayMetrics().density);
                atBottomBefore.put(lm, low.getBottom() <= rv.getHeight() - rv.getPaddingBottom() + slop);
            } catch (Throwable ignored) {}
        }

        private static void after(Object lm) {
            Boolean wasAtBottom = atBottomBefore.remove(lm);
            try {
                if (!on()) return;
                ViewGroup rv = listOf(lm);
                Chat c = chatForList(rv);
                if (c == null) return;
                View newest = lowest(rv);
                if (newest == null) return;
                int bottom = newest.getBottom();
                if (newest.getLayoutParams() instanceof ViewGroup.MarginLayoutParams m) bottom += m.bottomMargin;
                int visible = visibleBottom(rv, c);
                int over = bottom - visible;
                if (!layoutLogged) {
                    layoutLogged = true;
                    ModuleLog.line(TAG + "message list " + rv.getHeight() + "px, padding " + rv.getPaddingTop()
                            + "/" + rv.getPaddingBottom() + ", newest row ends at " + bottom + ", visible to " + visible
                            + (wasAtBottom == null ? "" : wasAtBottom ? ", at bottom" : ", scrolled up"));
                }
                if (over <= 0 || !Boolean.TRUE.equals(wasAtBottom)) return;
                // A row taller than the visible area keeps its top in view instead.
                int room = newest.getTop() - rv.getPaddingTop();
                int dy = Math.min(over, Math.max(0, room));
                if (dy <= 0) return;
                final ViewGroup list = rv;
                final int scroll = dy;
                list.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                    @Override
                    public boolean onPreDraw() {
                        list.getViewTreeObserver().removeOnPreDrawListener(this);
                        try { list.scrollBy(0, scroll); } catch (Throwable ignored) {}
                        return true;
                    }
                });
                if (!followLogged) {
                    followLogged = true;
                    ModuleLog.line(TAG + "newest message ended " + over + "px below the visible chat, scrolled it up");
                }
            } catch (Throwable t) {
                ModuleLog.line(TAG + "⚠️ message list follow: " + t);
            }
        }
    }

    /**
     * Instagram's newer chat header is drawn by Compose: round back / "..." buttons and a title box
     * (avatar, name, "Active now"). Their fill and rim come from one small colour helper that
     * only this header uses (IG 459: X.0awq.A01(tint, themeColour, textColorPrimary) returning an
     * object with two packed Compose colours, A01 = fill and A00 = rim). With Glass chats the solid
     * grey fill is swapped for the same translucent glass tint as our chat drops, so the frosted
     * header shows through. Nothing changes when the helper isn't there.
     */
    static final class HeaderTint {
        // helper, method, tint arg, result, header colours class, its shadow colour field, drawer class
        private static final String[][] SPOTS = {{"X.0awq", "A01", "X.04pZ", "X.0YYd", "X.0tP0", "A05", "X.15cz"}};

        /**
         * The buttons and title box also draw a soft drop shadow (a colour in the header colours
         * object), which shows through as a dark blob once the fill is see-through. The drawers
         * that take that object get the shadow colour cleared first.
         */
        private static int hookShadow(ClassLoader cl, String coloursName, String shadowField, String drawerName) {
            int n = 0;
            try {
                Class<?> colours = Class.forName(coloursName, false, cl);
                java.lang.reflect.Field shadow = colours.getDeclaredField(shadowField);
                if (shadow.getType() != long.class) return 0;
                shadow.setAccessible(true);
                Class<?> drawer = Class.forName(drawerName, false, cl);
                for (Method m : drawer.getDeclaredMethods()) {
                    int at = -1;
                    Class<?>[] p = m.getParameterTypes();
                    for (int i = 0; i < p.length; i++) if (p[i] == colours) at = i;
                    if (at < 0 || !Modifier.isStatic(m.getModifiers())) continue;
                    final int arg = at;
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (!on() || param.args[arg] == null) return;
                            try { shadow.setLong(param.args[arg], 0L); } catch (Throwable ignored) {}
                        }
                    });
                    n++;
                }
            } catch (Throwable ignored) {}
            return n;
        }
        private static volatile boolean tried;
        private static boolean logged;

        static void install(ClassLoader cl) {
            if (tried || cl == null) return;
            tried = true;
            for (String[] s : SPOTS) {
                try {
                    Class<?> owner = Class.forName(s[0], false, cl);
                    Class<?> tint = Class.forName(s[2], false, cl);
                    Method m = owner.getDeclaredMethod(s[1], tint, long.class, long.class);
                    if (!Modifier.isStatic(m.getModifiers()) || !m.getReturnType().getName().equals(s[3])) continue;
                    java.lang.reflect.Field fill = m.getReturnType().getDeclaredField("A01");
                    java.lang.reflect.Field rim = m.getReturnType().getDeclaredField("A00");
                    if (fill.getType() != long.class || rim.getType() != long.class) continue;
                    fill.setAccessible(true);
                    rim.setAccessible(true);
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            JitGuard.tick(param.method);
                            if (!on() || param.getResult() == null) return;
                            try {
                                int text = argb((Long) param.args[2]);
                                boolean dark = GlassLook.luminance(text) >= 0.5f;
                                fill.setLong(param.getResult(), packed(fillColour(dark)));
                                rim.setLong(param.getResult(), packed(rimColour(dark)));
                                if (!logged) {
                                    logged = true;
                                    ModuleLog.line(TAG + "compose header buttons on glass (" + (dark ? "dark" : "light") + ")");
                                }
                            } catch (Throwable ignored) {}
                        }
                    });
                    ModuleLog.line(TAG + "compose header tint hook on " + s[0] + "." + s[1]
                            + ", shadow off in " + hookShadow(cl, s[4], s[5], s[6]) + " drawers");
                    return;
                } catch (Throwable ignored) {}
            }
            ModuleLog.line(TAG + "compose header tint: no colour helper on this Instagram");
        }

        /** Same fill as {@link GlassLook#chatDrop} for the active chat glass style. */
        private static int fillColour(boolean dark) {
            GlassConfig.Params p = GlassConfig.resolve(GlassConfig.Surface.CHATS);
            float t = p.tint / 100f;
            if (p.style == GlassConfig.Style.SOLID) return dark ? 0xFF282C34 : 0xFFE9EDF2;
            float a = p.style == GlassConfig.Style.CLEAR
                    ? (dark ? 0.08f + 0.18f * t : 0.22f + 0.25f * t)
                    : p.style == GlassConfig.Style.FROSTED
                    ? (dark ? 0.24f + 0.34f * t : 0.42f + 0.34f * t)
                    : (dark ? 0.10f + 0.24f * t : 0.28f + 0.32f * t);
            int rgb = p.tintMode == GlassConfig.TintMode.NEUTRAL ? (dark ? 0x1E222A : 0xF5F7FB) : 0xFFFFFF;
            return (Math.round(255 * a) << 24) | rgb;
        }

        private static int rimColour(boolean dark) {
            GlassConfig.Params p = GlassConfig.resolve(GlassConfig.Surface.CHATS);
            float a = (dark ? 0.22f : 0.55f) * (p.edgeHighlight > 0 ? p.edgeFactor() : 0f);
            return (Math.round(255 * Math.min(1f, a)) << 24) | 0xFFFFFF;
        }

        /** Compose Color: sRGB colours keep ARGB in the high 32 bits (colour space id 0). */
        private static long packed(int argb) {
            return ((long) argb & 0xFFFFFFFFL) << 32;
        }

        private static int argb(long composeColour) {
            if ((composeColour & 0x3FL) == 0) return (int) (composeColour >>> 32);
            return Color.WHITE;
        }
    }

    static boolean on() { return FeatureFlags.glassChats && Build.VERSION.SDK_INT >= 31; }

    /**
     * Instagram's newer chat header (IG 459/460, e.g. a new chat or the AI chat) is one ComposeView:
     * its round back / "..." buttons and the name pill under the avatar are Compose fills, so the
     * View code above can't clear them. Compose draws those fills with Canvas.drawRoundRect while
     * the header's AndroidComposeView records its drawing, and with a custom theme the
     * Paint.setColor recolour turns them into solid theme-coloured circles over the glass header.
     * While that header records, each neutral fully rounded fill of button / pill size is drawn
     * as a glass drop instead (same look as the classic header's drops), in place, so it sits
     * exactly where Instagram puts it. Icons, text, the avatar image and accent buttons are left
     * alone. Compose keeps the recorded drawing, so this costs nothing per frame.
     */
    static final class ComposeHeaderFills {
        private static final String ACV = "androidx.compose.ui.platform.AndroidComposeView";
        private static volatile boolean tried;
        private static final Thread MAIN = android.os.Looper.getMainLooper().getThread();
        private static final Map<View, Boolean> isHeader = new java.util.WeakHashMap<>();
        private static final RectF rect = new RectF();
        private static final Paint pillBase = new Paint(Paint.ANTI_ALIAS_FLAG);
        private static int depth;
        private static boolean drawing;
        private static boolean curDark;
        private static int curColor;
        private static float curDensity, curMaxW;
        private static GlassConfig.Params curParams;
        private static int logBudget = 3, emptyDraws;
        private static boolean seenFill;
        private static StringBuilder logSb;
        private static int replaced, kept;

        static void install(ClassLoader cl) {
            if (tried || cl == null) return;
            tried = true;
            try {
                Class<?> acv = Class.forName(ACV, false, cl);
                XposedBridge.hookMethod(acv.getDeclaredMethod("dispatchDraw", Canvas.class), new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!on() || !(param.thisObject instanceof View v) || Thread.currentThread() != MAIN) return;
                        if (!isHeaderCompose(v)) return;
                        JitGuard.tick(param.method);
                        if (depth++ == 0) begin(v);
                        param.setObjectExtra("ie_hdr", Boolean.TRUE);
                    }

                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (param.getObjectExtra("ie_hdr") == null) return;
                        if (depth > 0 && --depth == 0) end();
                    }
                });
                Class<?> rc;
                try { rc = Class.forName("android.graphics.BaseRecordingCanvas"); }
                catch (Throwable t) { rc = RecordingCanvas.class; }
                Method rr = rc.getDeclaredMethod("drawRoundRect", float.class, float.class, float.class,
                        float.class, float.class, float.class, Paint.class);
                XposedBridge.hookMethod(rr, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (depth == 0 || drawing || Thread.currentThread() != MAIN) return;
                        JitGuard.tick(param.method);
                        if (swap((Canvas) param.thisObject, param.args)) param.setResult(null);
                    }
                });
                Method rt = rc.getDeclaredMethod("drawRect", float.class, float.class, float.class,
                        float.class, Paint.class);
                XposedBridge.hookMethod(rt, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (depth == 0 || drawing || Thread.currentThread() != MAIN) return;
                        JitGuard.tick(param.method);
                        if (swap((Canvas) param.thisObject, param.args)) param.setResult(null);
                    }
                });
                ModuleLog.line(TAG + "compose header fills hooked (" + rc.getSimpleName() + " drawRoundRect/drawRect)");
            } catch (Throwable t) {
                ModuleLog.line(TAG + "⚠️ compose header fills: " + t);
            }
        }

        /** The AndroidComposeView sits inside direct_thread_header (a few levels down). */
        private static boolean isHeaderCompose(View v) {
            Boolean known = isHeader.get(v);
            if (known != null) return known;
            if (headerId == 0 || v.getParent() == null) return false; // not attached yet: ask again later
            boolean found = false;
            ViewParent p = v.getParent();
            for (int i = 0; i < 6 && p instanceof View pv; i++, p = pv.getParent()) {
                if (pv.getId() == headerId) { found = true; break; }
            }
            isHeader.put(v, found);
            return found;
        }

        private static void begin(View v) {
            int eff = rawPageColor(v);
            if (IgThemeEngine.isActive()) {
                try { eff = IgColorRemapEngine.remap(eff); } catch (Throwable ignored) {}
            }
            curColor = eff | 0xFF000000;
            curDark = dark(curColor);
            curParams = GlassConfig.resolve(GlassConfig.Surface.CHATS);
            curDensity = v.getResources().getDisplayMetrics().density;
            curMaxW = v.getWidth() * 0.85f;
            replaced = kept = 0;
            logSb = logBudget > 0 ? new StringBuilder() : null;
        }

        private static void end() {
            if (logSb != null && (replaced > 0 || kept > 0)) {
                logBudget--;
                seenFill = true;
                ModuleLog.line(TAG + "compose header: " + replaced + " round fill(s) drawn as glass, "
                        + kept + " left as is:" + logSb);
            } else if (!seenFill && ++emptyDraws == 6) {
                ModuleLog.line(TAG + "compose header: no button / pill fills seen in 6 draws (drawn some other way)");
            }
            logSb = null;
        }

        /** Draws a glass drop instead of a neutral button / pill fill; true when it did. */
        private static boolean swap(Canvas c, Object[] a) {
            boolean roundRect = a.length == 7;
            if (!(a[a.length - 1] instanceof Paint paint) || paint.getStyle() != Paint.Style.FILL
                    || paint.getShader() != null) return false;
            int color = paint.getColor();
            // faint fills are press / hover overlays (also over the avatar): leave them
            if ((color >>> 24) < 0x40) return false;
            float l = (Float) a[0], t = (Float) a[1], r = (Float) a[2], b = (Float) a[3];
            float w = r - l, h = b - t, s = Math.min(w, h), d = curDensity;
            if (s < 24f * d || s > 64f * d || w > curMaxW) return false;
            float rx, ry;
            if (roundRect) {
                rx = (Float) a[4];
                ry = (Float) a[5];
                // circles and pills only (fully or nearly fully rounded), not cards
                if (Math.min(rx, ry) < s * 0.25f) return false;
            } else {
                // a plain rect here is a fill clipped round by its layer (clip(CircleShape)
                // then background): only button / pill shapes
                if (h > 48f * d && w > h * 1.15f) return false;
                rx = ry = s / 2f;
            }
            boolean accent = saturated(color);
            if (logSb != null && logSb.length() < 400) {
                logSb.append(' ').append(Math.round(w / d)).append('x').append(Math.round(h / d))
                        .append("dp").append(roundRect ? " round #" : " rect #")
                        .append(Integer.toHexString(color)).append(accent ? " kept" : "");
            }
            if (accent) { kept++; return false; }
            replaced++;
            rect.set(l, t, r, b);
            float rad = Math.min(Math.min(rx, ry), s / 2f);
            // A name chip (pill) sits over the bottom of the avatar on the new header: Instagram's
            // fill is opaque there, so give the glass an opaque page-colour base or the avatar
            // shows through the chip and the two look merged.
            boolean pill = w > h * 1.3f;
            drawing = true;
            try {
                if (pill) {
                    pillBase.setColor(curColor);
                    c.drawRoundRect(rect, rad, rad, pillBase);
                }
                IgColorRemapEngine.withBypass(() ->
                        GlassLook.chatDrop(c, rect, rad, d, curDark, curColor, curParams));
            } finally {
                drawing = false;
            }
            return true;
        }

        /** Accent buttons (blue "Follow", red badges) keep Instagram's own fill. */
        private static boolean saturated(int color) {
            int r = (color >> 16) & 0xFF, g = (color >> 8) & 0xFF, b = color & 0xFF;
            int max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
            return max > 60 && (max - min) / (float) max >= 0.6f;
        }
    }

    /** True while an active lifted chat holds {@code window}'s transparent status bar. */
    public static boolean ownsWindow(Object window) {
        if (!on() || window == null || chats.isEmpty()) return false;
        for (Chat c : chats.values()) {
            if (c.restored || !c.lifted || c.windowRef.get() != window) continue;
            View h = c.headerRef.get();
            if (h != null && h.isAttachedToWindow() && h.isShown()) return true;
        }
        return false;
    }

    /** True while an active lifted chat holds {@code container}'s top inset (so EdgeToEdge leaves it). */
    static boolean ownsContainer(View container) {
        if (!on() || container == null || chats.isEmpty()) return false;
        for (Chat c : chats.values()) {
            if (c.restored || !c.lifted) continue;
            if (c.insetRef.get() == container) return true;
            if (c.coordinated != null && c.coordinated.get() == container) return true;
        }
        return false;
    }

    /** Called on every activity resume (UIHookManager.setupHooks) and on live toggle. */
    @SuppressLint("DiscouragedApi")
    public static void watchActivity(Activity a) {
        if (a == null || !on()) return;
        try {
            HeaderTint.install(a.getClassLoader());
            if (!idsResolved) {
                String pkg = a.getPackageName();
                headerId = a.getResources().getIdentifier("direct_thread_header", "id", pkg);
                contentId = a.getResources().getIdentifier("direct_thread_content_below_action_bar", "id", pkg);
                rightButtonsId = a.getResources().getIdentifier("header_right_buttons", "id", pkg);
                leftButtonId = a.getResources().getIdentifier("header_left_button", "id", pkg);
                backButtonId = a.getResources().getIdentifier("header_back_button", "id", pkg);
                textAreaId = a.getResources().getIdentifier("blurred_text_area_background", "id", pkg);
                textAreaContainerId = a.getResources().getIdentifier("row_thread_composer_textarea_container", "id", pkg);
                composerContainerId = a.getResources().getIdentifier("row_thread_composer_container", "id", pkg);
                businessBarId = a.getResources().getIdentifier("direct_thread_business_chat_action_bar", "id", pkg);
                bannerContainerId = a.getResources().getIdentifier("banner_container", "id", pkg);
                lazyHostId = a.getResources().getIdentifier("direct_thread_lazy_column_host", "id", pkg);
                for (int i = 0; i < AVATAR_NAMES.length; i++)
                    avatarIds[i] = a.getResources().getIdentifier(AVATAR_NAMES[i], "id", pkg);
                idsResolved = true;
            }
            if (headerId == 0 || contentId == 0) return;
            // before any chat opens: Compose keeps a header's first recording
            ComposeHeaderFills.install(a.getClassLoader());
            View root = a.getWindow().getDecorView();
            if (watched.add(root)) {
                root.getViewTreeObserver().addOnGlobalLayoutListener(() -> find(root));
            }
            find(root);
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ watch: " + t);
        }
    }

    private static void find(View root) {
        if (!on()) return;
        try {
            View known = lastHeader.get();
            if (known != null && known.isAttachedToWindow() && known.isShown()
                    && known.getRootView() == root.getRootView()) {
                Chat c = chats.get(known);
                if (c != null) c.keep();
                return;
            }
            View header = root.findViewById(headerId);
            if (header == null || header.getHeight() == 0 || !(header.getParent() instanceof ViewGroup frame)) return;
            View content = frame.findViewById(contentId);
            if (content == null || content.getParent() != frame) {
                if (!layoutLogged) {
                    layoutLogged = true;
                    ModuleLog.line(TAG + "chat content not next to the header: "
                            + (content == null ? "-" : content.getParent().getClass().getSimpleName()));
                }
                return;
            }
            lastHeader = new WeakReference<>(header);
            Chat c = chats.get(header);
            if (c == null) {
                c = new Chat(header, content);
                chats.put(header, c);
            }
            c.keep();
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ find: " + t);
        }
    }

    @SuppressLint("DiscouragedApi")
    static int rawPageColor(View v) {
        int c = Color.WHITE;
        try {
            TypedValue tv = new TypedValue();
            if (backgroundAttr == -1)
                backgroundAttr = v.getResources().getIdentifier("igds_color_primary_background", "attr", v.getContext().getPackageName());
            if (backgroundAttr != 0 && v.getContext().getTheme().resolveAttribute(backgroundAttr, tv, true)) {
                if (tv.type >= TypedValue.TYPE_FIRST_COLOR_INT && tv.type <= TypedValue.TYPE_LAST_COLOR_INT) c = tv.data;
                else if (tv.resourceId != 0) c = v.getContext().getColor(tv.resourceId);
            }
        } catch (Throwable ignored) {}
        return c | 0xFF000000;
    }

    static int pageColor(View v) {
        int c = rawPageColor(v);
        if (IgThemeEngine.isActive()) {
            try { c = IgColorRemapEngine.remap(c); } catch (Throwable ignored) {}
        }
        return c | 0xFF000000;
    }

    static boolean dark(int c) {
        return GlassLook.luminance(c) < 0.5f;
    }

    private static Activity activityOf(Context ctx) {
        while (ctx instanceof ContextWrapper w) {
            if (ctx instanceof Activity a) return a;
            ctx = w.getBaseContext();
        }
        return ctx instanceof Activity a ? a : null;
    }

    private static String viewName(View v) {
        int id = v.getId();
        if (id != View.NO_ID) {
            try { return v.getResources().getResourceEntryName(id); } catch (Throwable ignored) {}
        }
        return v.getClass().getSimpleName();
    }

    /**
     * Per-class answers of {@link #isCompose} and the class part of {@link #isAvatar}: the header
     * drops walk the header on every draw, and getSimpleName() allocates each time.
     */
    private static final Map<Class<?>, Boolean> composeClasses = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<Class<?>, Boolean> avatarClasses = new java.util.concurrent.ConcurrentHashMap<>();

    private static boolean isCompose(View v) {
        Class<?> c = v.getClass();
        Boolean known = composeClasses.get(c);
        if (known == null) {
            String n = c.getName();
            known = n.endsWith("ComposeView") || n.contains("AndroidComposeView");
            composeClasses.put(c, known);
        }
        return known;
    }

    private static boolean hasComposeDescendant(View v, int depth) {
        if (isCompose(v)) return true;
        if (!(v instanceof ViewGroup g) || depth > 4) return false;
        for (int i = 0; i < g.getChildCount(); i++) {
            View ch = g.getChildAt(i);
            if (ch.getVisibility() == View.VISIBLE && hasComposeDescendant(ch, depth + 1)) return true;
        }
        return false;
    }

    private static boolean isAvatar(View v) {
        int id = v.getId();
        if (id != View.NO_ID) {
            for (int aid : avatarIds) if (aid != 0 && aid == id) return true;
        }
        Class<?> c = v.getClass();
        Boolean known = avatarClasses.get(c);
        if (known == null) {
            String n = c.getSimpleName();
            known = n.contains("Avatar") || n.contains("ProfileImage")
                    || n.contains("GradientSpinner") || n.contains("FaceSwarm");
            avatarClasses.put(c, known);
        }
        return known;
    }

    private static boolean hasTextDescendant(View v, int depth) {
        if (v instanceof TextView tv && tv.getText() != null && tv.getText().length() > 0) return true;
        if (!(v instanceof ViewGroup g) || depth > 4) return false;
        for (int i = 0; i < g.getChildCount(); i++) {
            View ch = g.getChildAt(i);
            if (ch.getVisibility() == View.VISIBLE && hasTextDescendant(ch, depth + 1)) return true;
        }
        return false;
    }

    private static boolean hasAvatarDescendant(View v, int depth) {
        if (isAvatar(v)) return true;
        if (!(v instanceof ViewGroup g) || depth > 4) return false;
        for (int i = 0; i < g.getChildCount(); i++) {
            if (hasAvatarDescendant(g.getChildAt(i), depth + 1)) return true;
        }
        return false;
    }

    /**
     * True when {@code d} paints a visible surface fill (including StateListDrawable /
     * DrawableContainer, MaterialShapeDrawable, custom rounded pill drawables, ripples, layers).
     */
    private static boolean hasVisibleFill(Drawable d) {
        if (d == null) return false;
        if (d instanceof HeaderGlass || d instanceof PillGlass || d instanceof ButtonGlass) return false;
        if (d instanceof ColorDrawable cd) return Color.alpha(cd.getColor()) > 0;
        if (d instanceof GradientDrawable gd) {
            if (gd.getColor() != null) return Color.alpha(gd.getColor().getDefaultColor()) > 0;
            return true;
        }
        if (d instanceof ShapeDrawable) return true;
        if (d instanceof DrawableContainer dc) {
            Drawable cur = dc.getCurrent();
            return cur != null && cur != d && hasVisibleFill(cur);
        }
        if (Build.VERSION.SDK_INT >= 23 && d instanceof DrawableWrapper dw) {
            Drawable inner = dw.getDrawable();
            return inner != null && inner != d && hasVisibleFill(inner);
        }
        if (d instanceof RippleDrawable rd) {
            for (int i = 0; i < rd.getNumberOfLayers(); i++) {
                if (rd.getId(i) != android.R.id.mask && hasVisibleFill(rd.getDrawable(i))) return true;
            }
            return false;
        }
        if (d instanceof LayerDrawable ld) {
            for (int i = 0; i < ld.getNumberOfLayers(); i++) {
                if (hasVisibleFill(ld.getDrawable(i))) return true;
            }
            return false;
        }
        String cn = d.getClass().getName();
        if (cn.contains("MaterialShape") || cn.contains("Rounded") || cn.contains("Pill") || cn.contains("Circle")) {
            return true;
        }
        // Any custom Instagram opaque/translucent shape drawable (skip empty/zero-alpha ones).
        return d.getAlpha() > 0 && d.getOpacity() != PixelFormat.TRANSPARENT;
    }

    private static final class Chat {
        final WeakReference<View> headerRef, contentRef;
        final Drawable headerOriginal;
        final HeaderGlass glass;
        int marginWas = -1, bottomWas;
        WeakReference<View> pillTargetRef = new WeakReference<>(null);
        Drawable pillOriginalBg;
        boolean pillIsImage;
        int areaAlpha = 255;
        PillGlass pill;
        boolean restored, logged, capsuleLogged, liftLogged, pathLogged;
        final java.util.Set<View> menuButtons = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
        WeakReference<View> insetRef = new WeakReference<>(null);
        int insetWas, headerInset, headerPadWas, headerHeightWas = Integer.MIN_VALUE;
        boolean lifted, insetMargin;
        WeakReference<View> coordinated;
        int[] padWas;
        WeakReference<Window> windowRef = new WeakReference<>(null);
        int statusBarColorWas;
        boolean statusBarChanged;
        final Map<View, Integer> shiftedSiblings = new java.util.WeakHashMap<>();
        final Map<View, Drawable> capsuleCleared = new java.util.WeakHashMap<>();
        final Map<View, Drawable> headerCleared = new java.util.WeakHashMap<>();
        final Map<View, ColorStateList> headerTintCleared = new java.util.WeakHashMap<>();
        final java.util.Set<View> headerPills = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
        // Business CTA action bar (Inquire / View profile) + message list top padding
        WeakReference<View> businessBarRef = new WeakReference<>(null);
        Drawable businessBarOriginalBg;
        final Map<View, Drawable> businessBarCleared = new java.util.WeakHashMap<>();
        int businessBarMarginWas, businessBarMarginApplied;
        GlassTopBarHook.TopGlass businessGlass;
        WeakReference<ViewGroup> messageListRef = new WeakReference<>(null);
        WeakReference<ViewGroup> paddedListRef = new WeakReference<>(null);
        int listPadTopWas, listPadApplied;
        boolean listClipWas;
        WeakReference<View> shiftedBannerRef = new WeakReference<>(null);
        int bannerMarginWas, bannerMarginApplied;
        // Idle-invalidation guard: avoids 120Hz self-loops while keeping both RecyclerView and Compose chats smooth
        private final int[] sigAt = new int[2];
        private int lastSig = Integer.MIN_VALUE;
        private int settleFrames = 4;
        private boolean selfInvalidated;
        final ViewTreeObserver.OnPreDrawListener pre;
        final ViewTreeObserver.OnScrollChangedListener onScroll;

        Chat(View header, View content) {
            headerRef = new WeakReference<>(header);
            contentRef = new WeakReference<>(content);
            headerOriginal = header.getBackground();
            float d = header.getResources().getDisplayMetrics().density;
            glass = new HeaderGlass(header, headerOriginal, rawPageColor(header), d, headerPills);
            pre = this::beforeDraw;
            onScroll = () -> {
                if (restored || !on()) return;
                settleFrames = 3;
                View h = headerRef.get();
                if (h != null && h.isShown()) h.invalidate();
                View bb = businessBarRef.get();
                if (bb != null && bb.isShown()) bb.invalidate();
                View target = pillTargetRef.get();
                if (target != null && target.isShown()) target.invalidate();
            };
            header.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View v) {
                    if (restored || !on()) return;
                    v.getViewTreeObserver().addOnPreDrawListener(pre);
                    v.getViewTreeObserver().addOnScrollChangedListener(onScroll);
                }
                @Override public void onViewDetachedFromWindow(View v) {
                    v.getViewTreeObserver().removeOnPreDrawListener(pre);
                    v.getViewTreeObserver().removeOnScrollChangedListener(onScroll);
                    unlift();
                }
            });
            if (header.isAttachedToWindow()) {
                header.getViewTreeObserver().addOnPreDrawListener(pre);
                header.getViewTreeObserver().addOnScrollChangedListener(onScroll);
            }
            GlassLive.register(header, this::refreshLive);
        }

        void refreshLive() {
            View header = headerRef.get();
            if (header == null) return;
            if (!on()) {
                restore();
                return;
            }
            glass.invalidateEffect();
            if (businessGlass != null) businessGlass.invalidateEffect();
            if (pill != null) pill.invalidateEffect();
            settleFrames = 3;
            header.invalidate();
            View bb = businessBarRef.get();
            if (bb != null && bb.isAttachedToWindow()) bb.invalidate();
            View target = pillTargetRef.get();
            if (target != null && target.isAttachedToWindow()) target.invalidate();
        }

        void keep() {
            if (restored) return;
            View header = headerRef.get(), content = contentRef.get();
            if (header == null || content == null) return;
            if (!(header.getParent() instanceof ViewGroup frame)) return;
            if (frame.getChildAt(frame.getChildCount() - 1) != header) header.bringToFront();
            if (header.getBackground() != glass) header.setBackground(glass);
            if (content.getLayoutParams() instanceof ViewGroup.MarginLayoutParams lp) {
                // Instagram's header layout listener resets the content's top margin to the header
                // height in every layout, so zeroing it started a new layout each frame (the chat
                // redrew at 60 fps even when idle). Keep its margin. The Compose message list
                // already runs under the header by itself (its host sits at minus the header
                // height); older list chats are pulled up with a translation and a matching
                // negative bottom margin instead.
                if (listAlreadyUnderHeader(content)) {
                    unpull(content);
                } else {
                    if (lp.topMargin > 0 && (lp.topMargin != marginWas || lp.bottomMargin != bottomWas - lp.topMargin)) {
                        if (marginWas <= 0) bottomWas = lp.bottomMargin;
                        marginWas = lp.topMargin;
                        lp.bottomMargin = bottomWas - marginWas;
                        content.setLayoutParams(lp);
                    }
                    if (marginWas > 0 && content.getTranslationY() != -marginWas) {
                        content.setTranslationY(-marginWas);
                        ModuleLog.line(TAG + "chat content pulled up under the header: " + marginWas + "px");
                    }
                }
            } else if (!logged) {
                logged = true;
                ModuleLog.line(TAG + "chat content has no margin to move: " + content.getLayoutParams().getClass().getSimpleName());
            }
            boolean compose = hasComposeDescendant(header, 0);
            glass.composeHeader = compose;
            if (!pathLogged) {
                pathLogged = true;
                ModuleLog.line(TAG + "header path: " + (compose
                        ? "compose (ComposeView header, round fills drawn as glass in Compose)"
                        : "classic (View header, drops behind header_left_button / header_right_buttons)"));
            }
            if (compose) {
                if (lifted) unlift();
            } else {
                lift(header, frame, content);
                if (lifted && headerInset > 0) shiftSiblings(frame, header, content);
            }
            int extraBarH = syncBusinessBar(frame, header);
            syncContentTopClearance(content, header, extraBarH);
            styleHeader(header, compose);
            if (!logged) {
                logged = true;
                ListFollow.install(content);
                ModuleLog.line(TAG + "chat on: header " + header.getHeight() + "px, content top " + content.getTop()
                        + " (was " + marginWas + ")");
            }
            updateCapsule(content);
            settleFrames = Math.max(settleFrames, 2);
        }

        /**
         * Handles Instagram's business/creator action bar ("Inquire" / "View profile") that sits
         * directly below the chat header: keeps it flush below the header, gives it a matching
         * seamless glass backdrop, and removes the hard seam between header and action bar.
         */
        private int syncBusinessBar(ViewGroup frame, View header) {
            if (businessBarId == 0) return 0;
            View bb = frame.findViewById(businessBarId);
            if (bb == null || bb instanceof android.view.ViewStub || bb.getParent() != frame
                    || bb.getVisibility() != View.VISIBLE || bb.getHeight() <= 0) {
                restoreBusinessBar();
                glass.setSeamlessBottom(false);
                return 0;
            }
            if (businessBarRef.get() != bb) {
                restoreBusinessBar();
                businessBarRef = new WeakReference<>(bb);
                businessBarOriginalBg = bb.getBackground();
                businessBarMarginApplied = 0;
                float d = bb.getResources().getDisplayMetrics().density;
                businessGlass = new GlassTopBarHook.TopGlass(bb, bb, null, rawPageColor(bb),
                        businessBarOriginalBg, d, GlassConfig.Surface.CHATS);
                businessGlass.gate = GlassChatHook::on;
                businessGlass.veilScale = 0.72f;
                businessGlass.fadeFraction = 0.30f;
            }
            // Ensure the action bar sits cleanly below the lifted header (not hidden under it).
            if (bb.getLayoutParams() instanceof ViewGroup.MarginLayoutParams lp) {
                int wantTop = header.getHeight();
                if (wantTop > 0 && lp.topMargin < wantTop) {
                    if (businessBarMarginApplied == 0) businessBarMarginWas = lp.topMargin;
                    lp.topMargin = wantTop;
                    businessBarMarginApplied = wantTop;
                    bb.setLayoutParams(lp);
                }
            }
            // Keep action bar in front of messages (just below header).
            if (frame.indexOfChild(bb) < frame.indexOfChild(contentRef.get())) {
                bb.bringToFront();
                header.bringToFront();
            }
            if (bb.getBackground() != businessGlass) bb.setBackground(businessGlass);
            if (bb instanceof ViewGroup bg && bb.getWidth() > 0) clearBusinessBarWrappers(bg, bb.getWidth(), 0);
            glass.setSeamlessBottom(true);
            return bb.getHeight();
        }

        /**
         * Clears full-width opaque ColorDrawable backgrounds on non-clickable wrapper layouts inside
         * the business action bar while leaving individual button pills ("Inquire", "View profile") intact.
         */
        private void clearBusinessBarWrappers(ViewGroup g, int barWidth, int depth) {
            if (depth > 2) return;
            for (int i = 0; i < g.getChildCount(); i++) {
                View ch = g.getChildAt(i);
                if (!(ch instanceof ViewGroup sub) || ch.getVisibility() != View.VISIBLE || ch.isClickable()) continue;
                if (ch.getWidth() >= Math.round(barWidth * 0.9f)) {
                    Drawable bg = ch.getBackground();
                    if (bg instanceof ColorDrawable cd && Color.alpha(cd.getColor()) > 0) {
                        if (!businessBarCleared.containsKey(ch)) businessBarCleared.put(ch, bg);
                        ch.setBackground(null);
                    }
                    clearBusinessBarWrappers(sub, barWidth, depth + 1);
                }
            }
        }

        private void restoreBusinessBar() {
            for (Map.Entry<View, Drawable> e : new java.util.HashMap<>(businessBarCleared).entrySet()) {
                if (e.getKey() != null && e.getKey().getBackground() == null) e.getKey().setBackground(e.getValue());
            }
            businessBarCleared.clear();
            View old = businessBarRef.get();
            if (old != null) {
                if (old.getBackground() == businessGlass) old.setBackground(businessBarOriginalBg);
                if (businessBarMarginApplied > 0 && old.getLayoutParams() instanceof ViewGroup.MarginLayoutParams lp
                        && lp.topMargin == businessBarMarginApplied) {
                    lp.topMargin = businessBarMarginWas;
                    old.setLayoutParams(lp);
                }
            }
            businessBarRef = new WeakReference<>(null);
            businessBarOriginalBg = null;
            businessBarMarginApplied = 0;
            businessGlass = null;
        }

        /**
         * Tracks the scrollable message RecyclerView (when view-based) and, when we zeroed
         * {@code content.topMargin} or a business CTA bar sits over the thread, pads the list so
         * the top message rests cleanly below the header + action bar while still scrolling behind
         * the glass.
         */
        private void syncContentTopClearance(View content, View header, int businessBarH) {
            if (!(content instanceof ViewGroup cg)) return;
            // Always resolve the main message RecyclerView (if view-based) so beforeDraw tracks its scroll.
            ViewGroup msgList = messageListRef.get();
            if (msgList == null || !msgList.isAttachedToWindow()) {
                msgList = findMessageRecyclerView(cg, cg.getHeight() / 2, 0);
                if (msgList != null) {
                    messageListRef = new WeakReference<>(msgList);
                    ListFollow.install(msgList);
                }
            }

            // Shift top banner container below the header when we pulled content up under it.
            if (bannerContainerId != 0 && marginWas > 0) {
                View banner = cg.findViewById(bannerContainerId);
                if (banner != null && banner.getVisibility() == View.VISIBLE
                        && banner.getLayoutParams() instanceof ViewGroup.MarginLayoutParams blp) {
                    int wantBannerShift = header.getHeight() + businessBarH;
                    if (shiftedBannerRef.get() != banner) {
                        shiftedBannerRef = new WeakReference<>(banner);
                        bannerMarginWas = blp.topMargin;
                        bannerMarginApplied = 0;
                    }
                    if (wantBannerShift > 0 && bannerMarginApplied != wantBannerShift) {
                        blp.topMargin = bannerMarginWas + wantBannerShift;
                        banner.setLayoutParams(blp);
                        bannerMarginApplied = wantBannerShift;
                    }
                }
            }

            // Compute extra top clearance needed for the message RecyclerView.
            int extraTop = 0;
            if (marginWas > 0) extraTop += marginWas + (lifted ? headerInset : 0);
            if (businessBarH > 0) extraTop += businessBarH;
            if (extraTop <= 0) {
                restoreListPadding();
                return;
            }

            ViewGroup list = paddedListRef.get();
            if (list == null || !list.isAttachedToWindow()) {
                list = msgList;
                if (list == null) return;
                paddedListRef = new WeakReference<>(list);
                listPadTopWas = list.getPaddingTop();
                listClipWas = list.getClipToPadding();
                listPadApplied = 0;
            }
            // Only apply if Instagram hasn't already shifted the list above 0 (e.g. Compose lazy column).
            if (list.getTop() < 0) return;
            if (list.getClipToPadding()) list.setClipToPadding(false);
            int curPad = list.getPaddingTop();
            int basePad = (listPadApplied > 0 && curPad == listPadTopWas + listPadApplied) ? listPadTopWas : curPad;
            int wantPad = basePad + extraTop;
            if (curPad != wantPad) {
                listPadTopWas = basePad;
                listPadApplied = extraTop;
                list.setPadding(list.getPaddingLeft(), wantPad, list.getPaddingRight(), list.getPaddingBottom());
            }
        }

        /** Undoes the pull-up of the chat content (translation and negative bottom margin). */
        private void unpull(View content) {
            if (marginWas <= 0) return;
            content.setTranslationY(0f);
            if (content.getLayoutParams() instanceof ViewGroup.MarginLayoutParams lp) {
                lp.bottomMargin = bottomWas;
                content.setLayoutParams(lp);
            }
            marginWas = -1;
        }

        private void restoreListPadding() {
            ViewGroup list = paddedListRef.get();
            if (list != null && listPadApplied > 0 && list.getPaddingTop() == listPadTopWas + listPadApplied) {
                list.setPadding(list.getPaddingLeft(), listPadTopWas, list.getPaddingRight(), list.getPaddingBottom());
                list.setClipToPadding(listClipWas);
            }
            paddedListRef = new WeakReference<>(null);
            listPadApplied = 0;
        }

        /** True when Instagram's Compose message list already starts above the content (under the header). */
        private boolean listAlreadyUnderHeader(View content) {
            if (lazyHostId == 0) return false;
            View host = content.findViewById(lazyHostId);
            if (host == null || host.getVisibility() != View.VISIBLE || host.getHeight() <= 0) return false;
            int[] a = new int[2], b = new int[2];
            host.getLocationInWindow(a);
            content.getLocationInWindow(b);
            return a[1] < b[1];
        }

        private ViewGroup findMessageRecyclerView(ViewGroup g, int minHeight, int depth) {
            if (depth > 6) return null;
            for (int i = 0; i < g.getChildCount(); i++) {
                View ch = g.getChildAt(i);
                if (ch.getVisibility() != View.VISIBLE || ch.getHeight() <= 0) continue;
                String cn = ch.getClass().getName();
                if (cn.contains("RecyclerView") && ch instanceof ViewGroup vg && ch.getHeight() > minHeight) {
                    return vg;
                }
                if (ch instanceof ViewGroup sub && !isCompose(ch)) {
                    ViewGroup found = findMessageRecyclerView(sub, minHeight, depth + 1);
                    if (found != null) return found;
                }
            }
            return null;
        }

        private void styleHeader(View header, boolean compose) {
            if (!(header instanceof ViewGroup g) || header.getWidth() == 0) return;
            int hBucket = header.getHeight() / 20;
            if (loggedHeaderHeights.size() < 4 && loggedHeaderHeights.add(hBucket)) {
                StringBuilder sb = new StringBuilder();
                describeTree(g, 0, sb);
                ModuleLog.line(TAG + "header tree (" + header.getHeight() + "px):" + sb);
            }
            if (compose) {
                styleMenuButton(header);
                return;
            }
            float d = header.getResources().getDisplayMetrics().density;
            scanHeader(g, header, d, 0);
        }

        /**
         * Compose header: our menu button floats over the ComposeView, so a drop drawn by the
         * header background would sit under Compose's top gradient. It gets its own glass drop.
         */
        private void styleMenuButton(View header) {
            View btn = header.findViewWithTag("ie_thread_menu");
            if (btn == null || btn.getWidth() == 0 || btn.getBackground() instanceof ButtonGlass) return;
            btn.setBackground(new ButtonGlass(btn, btn.getBackground()));
            menuButtons.add(btn);
        }

        private void describeTree(View v, int depth, StringBuilder sb) {
            if (depth > 5 || sb.length() > 900) return;
            if (depth > 0) {
                sb.append(' ');
                for (int k = 1; k < depth; k++) sb.append('>');
                sb.append(viewName(v)).append('(').append(v.getClass().getSimpleName())
                        .append(' ').append(v.getWidth()).append('x').append(v.getHeight());
                Drawable bg = v.getBackground();
                if (bg != null) sb.append(" bg=").append(bg.getClass().getSimpleName());
                if (v.getBackgroundTintList() != null) sb.append("+tint");
                if (v.getVisibility() != View.VISIBLE) sb.append(" vis=").append(v.getVisibility());
                sb.append(')');
            }
            if (isCompose(v)) return;
            if (v instanceof ViewGroup g) {
                for (int i = 0; i < g.getChildCount(); i++) describeTree(g.getChildAt(i), depth + 1, sb);
            }
        }

        private void scanHeader(ViewGroup g, View header, float d, int depth) {
            if (depth > 7) return;
            for (int i = 0; i < g.getChildCount(); i++) {
                View ch = g.getChildAt(i);
                if (ch.getVisibility() != View.VISIBLE || ch.getWidth() == 0 || ch.getHeight() == 0) continue;
                if (isCompose(ch) || isAvatar(ch)) continue;

                if (rightButtonsId != 0 && ch.getId() == rightButtonsId && ch instanceof ViewGroup r) {
                    for (int j = 0; j < r.getChildCount(); j++) {
                        View b = r.getChildAt(j);
                        if (b.getVisibility() == View.VISIBLE && b.getWidth() >= 24f * d) clearHeaderBgTree(b, 0);
                    }
                    continue;
                }

                // Floating rounded title pill (e.g. "test >" in Instagram's newer round chat header).
                Drawable bg = ch.getBackground();
                boolean pillBg = hasVisibleFill(bg) || ch.getBackgroundTintList() != null || headerPills.contains(ch);
                if (pillBg && ch.getWidth() > ch.getHeight() * 1.1f
                        && ch.getHeight() >= 22f * d && ch.getHeight() <= 64f * d
                        && ch.getWidth() < header.getWidth() * 0.85f
                        && hasTextDescendant(ch, 0) && !hasAvatarDescendant(ch, 0)) {
                    clearHeaderBg(ch);
                    headerPills.add(ch);
                    // Clear any matching inner fill on immediate text wrapper too.
                    if (ch instanceof ViewGroup pg) {
                        for (int k = 0; k < pg.getChildCount(); k++) clearHeaderBg(pg.getChildAt(k));
                    }
                    continue;
                }

                // Round button (back, injected menu button, or clickable square icon button).
                if (isHeaderButton(ch, d)) {
                    clearHeaderBgTree(ch, 0);
                    continue;
                }

                if (ch instanceof ViewGroup sub) scanHeader(sub, header, d, depth + 1);
            }
        }

        private void clearHeaderBgTree(View v, int depth) {
            clearHeaderBg(v);
            if (v instanceof ViewGroup g && depth < 2) {
                for (int i = 0; i < g.getChildCount(); i++) {
                    View c = g.getChildAt(i);
                    if (!isAvatar(c)) clearHeaderBgTree(c, depth + 1);
                }
            }
        }

        private void clearHeaderBg(View v) {
            Drawable bg = v.getBackground();
            if (bg != null && (hasVisibleFill(bg) || v.getBackgroundTintList() != null)) {
                if (!headerCleared.containsKey(v)) headerCleared.put(v, bg);
                v.setBackground(null);
            }
            ColorStateList tint = v.getBackgroundTintList();
            if (tint != null) {
                if (!headerTintCleared.containsKey(v)) headerTintCleared.put(v, tint);
                v.setBackgroundTintList(null);
            }
        }

        private void updateCapsule(View content) {
            ImageView area = null;
            if (textAreaId != 0) {
                View v = content.findViewById(textAreaId);
                if (v instanceof ImageView iv) area = iv;
            }
            boolean areaVisible = area != null && area.isShown()
                    && area.getWidth() > 0 && area.getHeight() > 0 && area.getAlpha() > 0.01f;
            View target = areaVisible ? area : findVisibleComposerRow(content, area);
            if (target == null) return;

            View current = pillTargetRef.get();
            if (current != target || pill == null) {
                restoreCapsule();
                pillTargetRef = new WeakReference<>(target);
                pillOriginalBg = target.getBackground();
                pillIsImage = target == area;
                if (pillIsImage) areaAlpha = area.getImageAlpha();
                pill = new PillGlass(target, pageColor(target), target.getResources().getDisplayMetrics().density);
                if (!capsuleLogged) {
                    capsuleLogged = true;
                    String blurState = area == null ? "absent"
                            : (areaVisible ? "shown" : "hidden " + area.getWidth() + "x" + area.getHeight());
                    ModuleLog.line(TAG + "capsule glass on " + viewName(target)
                            + " (" + target.getWidth() + "x" + target.getHeight() + ", blur=" + blurState + ")");
                }
            }

            if (target.getBackground() != pill) target.setBackground(pill);
            if (pillIsImage && target instanceof ImageView iv) {
                if (iv.getImageAlpha() != 0) iv.setImageAlpha(0);
                clearComposerFills(iv);
            } else if (target instanceof ViewGroup g) {
                int minW = Math.round(target.getWidth() * 0.85f);
                for (int i = 0; i < g.getChildCount(); i++) {
                    View ch = g.getChildAt(i);
                    if (ch.getWidth() >= minW) clearCapsuleFill(ch);
                }
            }
        }

        private View findVisibleComposerRow(View content, View area) {
            View fallback = null;
            if (area != null && area.getParent() instanceof ViewGroup p) {
                for (int i = p.indexOfChild(area) + 1; i < p.getChildCount(); i++) {
                    View s = p.getChildAt(i);
                    if (!s.isShown() || s.getWidth() <= 0 || s.getHeight() <= 0) continue;
                    if (s.getBackground() != null) return s;
                    if (fallback == null) fallback = s;
                }
            }
            if (textAreaContainerId != 0) {
                View tc = content.findViewById(textAreaContainerId);
                if (tc != null && tc.isShown() && tc.getWidth() > 0 && tc.getHeight() > 0) {
                    if (tc.getBackground() != null || fallback == null) return tc;
                }
            }
            if (composerContainerId != 0) {
                View cc = content.findViewById(composerContainerId);
                if (cc instanceof ViewGroup g) {
                    for (int i = 0; i < g.getChildCount(); i++) {
                        View s = g.getChildAt(i);
                        if (s == area || !s.isShown() || s.getWidth() <= 0 || s.getHeight() <= 0) continue;
                        if (s.getBackground() != null) return s;
                        if (fallback == null) fallback = s;
                    }
                }
            }
            return fallback;
        }

        private void clearComposerFills(View area) {
            if (!(area.getParent() instanceof ViewGroup p)) return;
            int minW = Math.round(area.getWidth() * 0.85f);
            for (int i = p.indexOfChild(area) + 1; i < p.getChildCount(); i++) {
                View s = p.getChildAt(i);
                if (s.getWidth() >= minW) clearCapsuleFill(s);
                if (s instanceof ViewGroup g) {
                    for (int j = 0; j < g.getChildCount(); j++) {
                        View ch = g.getChildAt(j);
                        if (ch.getWidth() >= minW) clearCapsuleFill(ch);
                    }
                }
            }
        }

        private void clearCapsuleFill(View v) {
            Drawable d = v.getBackground();
            if (d == null || d == pill) return;
            if (!capsuleCleared.containsKey(v)) capsuleCleared.put(v, d);
            v.setBackground(null);
        }

        private void restoreCapsule() {
            for (Map.Entry<View, Drawable> e : new java.util.HashMap<>(capsuleCleared).entrySet()) {
                if (e.getKey() != null && e.getKey().getBackground() == null) e.getKey().setBackground(e.getValue());
            }
            capsuleCleared.clear();
            View target = pillTargetRef.get();
            if (target != null) {
                if (target.getBackground() == pill) target.setBackground(pillOriginalBg);
                if (pillIsImage && target instanceof ImageView iv) iv.setImageAlpha(areaAlpha);
            }
            pillTargetRef = new WeakReference<>(null);
            pillOriginalBg = null;
            pillIsImage = false;
            pill = null;
        }

        private void lift(View header, ViewGroup frame, View content) {
            if (lifted) return;
            int[] at = new int[2];
            header.getLocationInWindow(at);
            int inset = at[1];
            float d = header.getResources().getDisplayMetrics().density;
            int maxInset = Math.max(header.getHeight(), Math.round(96f * d));
            if (inset <= 0 || inset > maxInset) return;
            View holder = null;
            boolean margin = false;
            StringBuilder seen = new StringBuilder();
            for (ViewParent p = frame; p instanceof View pv; p = pv.getParent()) {
                if (pv.getPaddingTop() == inset) { holder = pv; break; }
                if (pv.getLayoutParams() instanceof ViewGroup.MarginLayoutParams m && m.topMargin == inset) {
                    holder = pv;
                    margin = true;
                    break;
                }
                seen.append(' ').append(pv.getClass().getSimpleName()).append('@').append(pv.getTop())
                        .append('/').append(pv.getPaddingTop()).append('/').append(pv.getTranslationY());
                if (pv.getId() == android.R.id.content) break;
            }
            if (holder == null && coordinated == null) {
                for (ViewParent p = frame; p instanceof View pv; p = pv.getParent()) {
                    if (pv.getParent() instanceof View parent && parent.getClass().getName().contains("Coordinator")
                            && !pv.getFitsSystemWindows() && pv.getTop() == inset && pv.getPaddingTop() == 0) {
                        if (hasInsetsListener(pv)) break;
                        coordinated = new WeakReference<>(pv);
                        padWas = new int[]{pv.getPaddingLeft(), pv.getPaddingTop(), pv.getPaddingRight(), pv.getPaddingBottom()};
                        pv.setOnApplyWindowInsetsListener((v, in) -> {
                            v.setPadding(in.getSystemWindowInsetLeft(), 0, in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
                            return in;
                        });
                        pv.setFitsSystemWindows(true);
                        pv.requestApplyInsets();
                        ModuleLog.line(TAG + "page keeps the insets itself: " + pv.getClass().getSimpleName());
                        liftHeader(header, inset);
                        shiftSiblings(frame, header, content);
                        return;
                    }
                    if (pv.getId() == android.R.id.content) break;
                }
            }
            if (holder == null) {
                if (!liftLogged) {
                    liftLogged = true;
                    ModuleLog.line(TAG + "no view keeps the " + inset + "px under the clock, header not lifted:" + seen);
                }
                return;
            }
            insetMargin = margin;
            insetRef = new WeakReference<>(holder);
            insetWas = inset;
            setTop(holder, 0);
            liftHeader(header, inset);
            shiftSiblings(frame, header, content);
            ModuleLog.line(TAG + "header lifted under the clock: " + inset + "px from " + holder.getClass().getSimpleName());
        }

        private void liftHeader(View header, int inset) {
            ViewGroup.LayoutParams lp = header.getLayoutParams();
            headerPadWas = header.getPaddingTop();
            headerHeightWas = lp.height;
            headerInset = inset;
            header.setPadding(header.getPaddingLeft(), headerPadWas + inset, header.getPaddingRight(), header.getPaddingBottom());
            if (lp.height > 0) {
                lp.height += inset;
                header.setLayoutParams(lp);
            }
            Activity a = activityOf(header.getContext());
            lifted = true;
            if (a != null && a.getWindow() != null) {
                Window w = a.getWindow();
                windowRef = new WeakReference<>(w);
                if (w.getStatusBarColor() != Color.TRANSPARENT) {
                    statusBarColorWas = w.getStatusBarColor();
                    statusBarChanged = true;
                    w.setStatusBarColor(Color.TRANSPARENT);
                }
                if (Build.VERSION.SDK_INT >= 29 && w.isStatusBarContrastEnforced()) {
                    w.setStatusBarContrastEnforced(false);
                }
            }
        }

        private void shiftSiblings(ViewGroup frame, View header, View content) {
            for (int i = 0; i < frame.getChildCount(); i++) {
                View s = frame.getChildAt(i);
                if (s == header || s == content) continue;
                if (!(s.getLayoutParams() instanceof ViewGroup.MarginLayoutParams lp)) continue;
                if (lp instanceof FrameLayout.LayoutParams flp) {
                    int vg = flp.gravity & Gravity.VERTICAL_GRAVITY_MASK;
                    if (vg == Gravity.BOTTOM || vg == Gravity.CENTER_VERTICAL) continue;
                }
                Integer orig = shiftedSiblings.get(s);
                if (orig != null) {
                    if (lp.topMargin == orig) {
                        lp.topMargin = orig + headerInset;
                        s.setLayoutParams(lp);
                    }
                } else if (lp.topMargin > 0 && lp.height != ViewGroup.LayoutParams.MATCH_PARENT) {
                    shiftedSiblings.put(s, lp.topMargin);
                    lp.topMargin += headerInset;
                    s.setLayoutParams(lp);
                }
            }
        }

        private boolean hasInsetsListener(View v) {
            try {
                java.lang.reflect.Field f = View.class.getDeclaredField("mListenerInfo");
                f.setAccessible(true);
                Object info = f.get(v);
                if (info == null) return false;
                java.lang.reflect.Field l = info.getClass().getDeclaredField("mOnApplyWindowInsetsListener");
                l.setAccessible(true);
                if (l.get(info) == null) return false;
            } catch (Throwable t) {
                ModuleLog.line(TAG + "insets listener unknown: " + t);
            }
            ModuleLog.line(TAG + "page has its own insets listener, header not lifted");
            return true;
        }

        private int top(View v) {
            if (!insetMargin) return v.getPaddingTop();
            return v.getLayoutParams() instanceof ViewGroup.MarginLayoutParams m ? m.topMargin : -1;
        }

        private void setTop(View v, int value) {
            if (!insetMargin) {
                v.setPadding(v.getPaddingLeft(), value, v.getPaddingRight(), v.getPaddingBottom());
            } else if (v.getLayoutParams() instanceof ViewGroup.MarginLayoutParams m) {
                m.topMargin = value;
                v.setLayoutParams(m);
            }
        }

        private void unlift() {
            if (lifted) {
                lifted = false;
                View holder = insetRef.get(), header = headerRef.get();
                if (holder != null && top(holder) == 0) setTop(holder, insetWas);
                if (header != null) {
                    header.setPadding(header.getPaddingLeft(), headerPadWas, header.getPaddingRight(), header.getPaddingBottom());
                    ViewGroup.LayoutParams lp = header.getLayoutParams();
                    if (headerHeightWas > 0 && lp != null && lp.height != headerHeightWas) {
                        lp.height = headerHeightWas;
                        header.setLayoutParams(lp);
                    }
                }
                for (Map.Entry<View, Integer> e : new java.util.HashMap<>(shiftedSiblings).entrySet()) {
                    View s = e.getKey();
                    int orig = e.getValue();
                    if (s != null && s.getLayoutParams() instanceof ViewGroup.MarginLayoutParams lp
                            && lp.topMargin == orig + headerInset) {
                        lp.topMargin = orig;
                        s.setLayoutParams(lp);
                    }
                }
                shiftedSiblings.clear();
                if (statusBarChanged) {
                    statusBarChanged = false;
                    Window w = windowRef.get();
                    if (w != null && w.getStatusBarColor() == Color.TRANSPARENT) w.setStatusBarColor(statusBarColorWas);
                }
            }
            View page = coordinated != null ? coordinated.get() : null;
            if (page != null) {
                coordinated = null;
                page.setOnApplyWindowInsetsListener(null);
                page.setFitsSystemWindows(false);
                page.setPadding(padWas[0], padWas[1], padWas[2], padWas[3]);
                page.requestApplyInsets();
            }
        }

        private boolean beforeDraw() {
            try {
                View header = headerRef.get();
                if (header == null) return true;
                if (!on()) { restore(); return true; }
                if (!header.isShown()) return true;
                if (lifted) {
                    View holder = insetRef.get();
                    if (holder != null && top(holder) == insetWas) setTop(holder, 0);
                    Window w = windowRef.get();
                    if (w != null && w.getStatusBarColor() != Color.TRANSPARENT) {
                        w.setStatusBarColor(Color.TRANSPARENT);
                    }
                }
                View bb = businessBarRef.get();
                View target = pillTargetRef.get();
                ViewGroup list = messageListRef.get();
                boolean needDraw = false;
                if (list != null && list.isAttachedToWindow()) {
                    header.getLocationInWindow(sigAt);
                    int sig = sigAt[1] * 31 + header.getHeight();
                    if (bb != null && bb.isShown()) sig = sig * 31 + bb.getHeight();
                    if (list.getChildCount() > 0) {
                        sig = sig * 31 + list.getChildCount();
                        sig = sig * 31 + list.getChildAt(0).getTop();
                        sig = sig * 31 + list.getChildAt(list.getChildCount() - 1).getBottom();
                    }
                    if (target != null && target.isShown()) {
                        target.getLocationInWindow(sigAt);
                        sig = sig * 31 + sigAt[1] + target.getHeight();
                    }
                    if (sig != lastSig || settleFrames > 0) {
                        lastSig = sig;
                        if (settleFrames > 0) settleFrames--;
                        needDraw = true;
                    }
                } else {
                    // Compose chat (direct_thread_lazy_column_host): redraw once per external
                    // scroll/animation frame, never self-looping when the chat is idle.
                    if (selfInvalidated && settleFrames == 0) {
                        selfInvalidated = false;
                    } else {
                        if (settleFrames > 0) settleFrames--;
                        selfInvalidated = true;
                        needDraw = true;
                    }
                }
                if (needDraw) {
                    header.invalidate();
                    if (bb != null && bb.isShown()) bb.invalidate();
                    if (target != null && target.isShown()) target.invalidate();
                }
            } catch (Throwable t) {
                ModuleLog.line(TAG + "⚠️ " + t);
            }
            return true;
        }

        private void restore() {
            if (restored) return;
            restored = true;
            try {
                View header = headerRef.get(), content = contentRef.get();
                unlift();
                if (header != null) {
                    header.getViewTreeObserver().removeOnPreDrawListener(pre);
                    header.getViewTreeObserver().removeOnScrollChangedListener(onScroll);
                    if (header.getBackground() == glass) header.setBackground(headerOriginal);
                    if (lastHeader.get() == header) lastHeader = new WeakReference<>(null);
                }
                restoreBusinessBar();
                restoreListPadding();
                View banner = shiftedBannerRef.get();
                if (banner != null && bannerMarginApplied > 0
                        && banner.getLayoutParams() instanceof ViewGroup.MarginLayoutParams blp
                        && blp.topMargin == bannerMarginWas + bannerMarginApplied) {
                    blp.topMargin = bannerMarginWas;
                    banner.setLayoutParams(blp);
                }
                if (content != null) unpull(content);
                for (Map.Entry<View, Drawable> e : new java.util.HashMap<>(headerCleared).entrySet()) {
                    if (e.getKey() != null && e.getKey().getBackground() == null) e.getKey().setBackground(e.getValue());
                }
                for (Map.Entry<View, ColorStateList> e : new java.util.HashMap<>(headerTintCleared).entrySet()) {
                    if (e.getKey() != null) e.getKey().setBackgroundTintList(e.getValue());
                }
                for (View b : new java.util.ArrayList<>(menuButtons)) {
                    if (b != null && b.getBackground() instanceof ButtonGlass bg) b.setBackground(bg.original);
                }
                menuButtons.clear();
                headerCleared.clear();
                headerTintCleared.clear();
                headerPills.clear();
                restoreCapsule();
                chats.values().remove(this);
                ModuleLog.line(TAG + "off, chat put back");
            } catch (Throwable t) {
                ModuleLog.line(TAG + "⚠️ restore: " + t);
            }
        }
    }

    private static boolean isHeaderButton(View v, float d) {
        if (isAvatar(v) || isCompose(v)) return false;
        int w = v.getWidth(), h = v.getHeight();
        if (w < Math.round(24f * d) || h < Math.round(24f * d)) return false;
        if (w > Math.round(72f * d) || h > Math.round(72f * d)) return false;
        int id = v.getId();
        if ((leftButtonId != 0 && id == leftButtonId) || (backButtonId != 0 && id == backButtonId)) return true;
        if ("ie_thread_menu".equals(v.getTag())) return true;
        if (v instanceof ImageView && (v.isClickable() || v.getBackground() != null)) return true;
        if (v instanceof ViewGroup && v.isClickable()
                && Math.max(w, h) <= Math.min(w, h) * 1.4f
                && !hasTextDescendant(v, 0) && !hasAvatarDescendant(v, 0)) {
            return true;
        }
        return false;
    }

    /** Chat header background: glass backdrop + uniform round glass drops + floating title pills. */
    private static final class HeaderGlass extends Drawable {
        private final GlassTopBarHook.TopGlass glass;
        private final WeakReference<View> host;
        private final Drawable original;
        private final float density;
        private final int color;
        private final java.util.Set<View> pills;
        private final RectF drop = new RectF();
        private final int[] loc = new int[2], other = new int[2];
        private final float[] drawnX = new float[16], drawnY = new float[16];
        private int drawnCount;
        /** Compose header: its buttons are glassed inside Compose, no drops from here. */
        boolean composeHeader;

        HeaderGlass(View header, Drawable original, int color, float density, java.util.Set<View> pills) {
            this.host = new WeakReference<>(header);
            this.original = original;
            this.density = density;
            this.color = color;
            this.pills = pills;
            glass = new GlassTopBarHook.TopGlass(header, header, null, color, null, density, GlassConfig.Surface.CHATS);
            glass.gate = GlassChatHook::on;
            glass.veilScale = 0.72f;
            glass.fadeFraction = 0.26f;
        }

        void invalidateEffect() {
            glass.invalidateEffect();
        }

        void setSeamlessBottom(boolean seamless) {
            float want = seamless ? 0f : 0.26f;
            if (glass.fadeFraction != want) {
                glass.fadeFraction = want;
                View v = host.get();
                if (v != null) v.invalidate();
            }
        }

        @Override
        protected void onBoundsChange(Rect b) {
            glass.setBounds(b);
            if (original != null) original.setBounds(b);
        }

        @Override
        public void draw(Canvas c) {
            View v = host.get();
            if (v == null || !on() || !c.isHardwareAccelerated()) {
                if (original != null) original.draw(c);
                return;
            }
            glass.draw(c);
            GlassConfig.Params p = GlassConfig.resolve(GlassConfig.Surface.CHATS);
            int eff = color;
            if (IgThemeEngine.isActive()) {
                try { eff = IgColorRemapEngine.remap(eff); } catch (Throwable ignored) {}
            }
            boolean dark = dark(eff);
            v.getLocationInWindow(loc);
            drawnCount = 0;
            if (composeHeader) return;
            if (v instanceof ViewGroup g) drawDrops(c, g, dark, eff, p, 0);
            for (View pillView : pills) drawPill(c, pillView, dark, eff, p);
        }

        private void drawDrops(Canvas c, ViewGroup g, boolean dark, int effColor, GlassConfig.Params p, int depth) {
            if (depth > 7) return;
            for (int i = 0; i < g.getChildCount(); i++) {
                View ch = g.getChildAt(i);
                if (ch.getVisibility() != View.VISIBLE || ch.getWidth() == 0 || ch.getAlpha() <= 0f) continue;
                if (isCompose(ch) || isAvatar(ch) || pills.contains(ch)) continue;
                if (rightButtonsId != 0 && ch.getId() == rightButtonsId && ch instanceof ViewGroup r) {
                    for (int j = 0; j < r.getChildCount(); j++) drop(c, r.getChildAt(j), dark, effColor, p);
                } else if (isHeaderButton(ch, density)) {
                    drop(c, ch, dark, effColor, p);
                } else if (ch instanceof ViewGroup sub) {
                    drawDrops(c, sub, dark, effColor, p, depth + 1);
                }
            }
        }

        private void drop(Canvas c, View b, boolean dark, int effColor, GlassConfig.Params p) {
            if (b.getVisibility() != View.VISIBLE || b.getWidth() == 0 || b.getAlpha() <= 0f) return;
            if (b.getWidth() < 24f * density) return;
            b.getLocationInWindow(other);
            float cx = other[0] - loc[0] + b.getWidth() / 2f;
            float cy = other[1] - loc[1] + b.getHeight() / 2f;
            float tol = 12f * density;
            for (int i = 0; i < drawnCount; i++) {
                if (Math.abs(drawnX[i] - cx) < tol && Math.abs(drawnY[i] - cy) < tol) return;
            }
            if (drawnCount < drawnX.length) {
                drawnX[drawnCount] = cx;
                drawnY[drawnCount] = cy;
                drawnCount++;
            }
            float r = 20f * density;
            drop.set(cx - r, cy - r, cx + r, cy + r);
            GlassLook.chatDrop(c, drop, r, density, dark, effColor, p);
        }

        private void drawPill(Canvas c, View pv, boolean dark, int effColor, GlassConfig.Params p) {
            if (pv == null || !pv.isAttachedToWindow() || pv.getVisibility() != View.VISIBLE
                    || pv.getWidth() == 0 || pv.getHeight() == 0 || pv.getAlpha() <= 0f) return;
            pv.getLocationInWindow(other);
            float x = other[0] - loc[0], y = other[1] - loc[1];
            drop.set(x, y, x + pv.getWidth(), y + pv.getHeight());
            GlassLook.chatDrop(c, drop, drop.height() / 2f, density, dark, effColor, p);
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Our menu button over the Compose header: a glass drop the size of the button. */
    private static final class ButtonGlass extends Drawable {
        private final WeakReference<View> host;
        final Drawable original;
        private final RectF r = new RectF();

        ButtonGlass(View host, Drawable original) {
            this.host = new WeakReference<>(host);
            this.original = original;
        }

        @Override
        protected void onBoundsChange(Rect b) {
            if (original != null) original.setBounds(b);
        }

        @Override
        public void draw(Canvas c) {
            View v = host.get();
            if (v == null || !on() || !c.isHardwareAccelerated()) {
                if (original != null) original.draw(c);
                return;
            }
            int eff = rawPageColor(v);
            if (IgThemeEngine.isActive()) {
                try { eff = IgColorRemapEngine.remap(eff); } catch (Throwable ignored) {}
            }
            eff |= 0xFF000000;
            r.set(getBounds());
            float d = v.getResources().getDisplayMetrics().density;
            GlassLook.chatDrop(c, r, Math.min(r.width(), r.height()) / 2f, d, dark(eff), eff,
                    GlassConfig.resolve(GlassConfig.Surface.CHATS));
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Message composer capsule: live global/chat-override glass over messages. */
    private static final class PillGlass extends Drawable {
        private final WeakReference<View> host;
        private final int color;
        private final float density;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final int[] loc = new int[2], other = new int[2];
        private Object clipNode, blurNode, lensShader;
        private int effectKey = Integer.MIN_VALUE;
        private boolean drawing, failedLogged;

        PillGlass(View host, int color, float density) {
            this.host = new WeakReference<>(host);
            this.color = color;
            this.density = density;
        }

        void invalidateEffect() {
            effectKey = Integer.MIN_VALUE;
        }

        @Override
        public void draw(Canvas c) {
            View v = host.get();
            Rect b = getBounds();
            if (v == null || !on() || b.isEmpty() || drawing) return;
            rect.set(b);
            float radius = Math.min(rect.height() / 2f, 26f * density);
            GlassConfig.Params p = GlassConfig.resolve(GlassConfig.Surface.CHATS);
            boolean dark = dark(color);
            int tintRgb = GlassLook.resolveTintColor(color, dark, p);
            boolean solidStyle = p.style == GlassConfig.Style.SOLID;

            if (p.shadow > 0) GlassLook.shadow(c, rect, radius, density, dark, p);

            boolean blurred = false;
            if (!solidStyle && GlassLook.needsBackdrop(p) && c.isHardwareAccelerated()) {
                drawing = true;
                try {
                    blurred = blur(c, b, v, radius, p);
                } catch (Throwable t) {
                    if (!failedLogged) {
                        failedLogged = true;
                        ModuleLog.line(TAG + "⚠️ capsule: " + t);
                    }
                } finally {
                    drawing = false;
                }
            }
            float a = p.tintAlpha(dark, !solidStyle && (blurred || !GlassLook.needsBackdrop(p)));
            fill.setColor((tintRgb & 0x00FFFFFF) | (Math.round(255 * a) << 24));
            c.drawRoundRect(rect, radius, radius, fill);
            if (!solidStyle && p.tint > 0 && (p.tintMode == GlassConfig.TintMode.AUTO || p.tintMode == GlassConfig.TintMode.NEUTRAL)) {
                int liftA = Math.round((dark ? 0x16 : 0x0A) * (p.tint / 100f));
                fill.setColor((liftA << 24) | (dark ? 0x00FFFFFF : 0x00000000));
                c.drawRoundRect(rect, radius, radius, fill);
            }
            if (p.glassGlow > 0 && !solidStyle) GlassLook.glow(c, rect, radius, density, dark, p);
            if (p.edgeHighlight > 0) GlassLook.rim(c, rect, radius, density, dark, p);
        }

        @android.annotation.TargetApi(31)
        private boolean blur(Canvas c, Rect b, View v, float radius, GlassConfig.Params p) {
            int w = b.width(), h = b.height();
            if (clipNode == null) {
                clipNode = new RenderNode("ie_chat_clip");
                blurNode = new RenderNode("ie_chat_blur");
            }
            RenderNode clip = (RenderNode) clipNode, blur = (RenderNode) blurNode;
            boolean lens = GlassLook.usesLens(p);
            int m = Math.round(GlassLook.MARGIN_DP * density);
            int key = (p.effectFingerprint() * 31) ^ (lens ? 1 : 0);
            boolean moved = false;
            if (lens) {
                if (lensShader == null) lensShader = GlassLook.newLens();
                moved = GlassLook.setUniforms(lensShader, m, w, h, radius, density, p);
            }
            if (key != effectKey || moved) {
                RenderEffect fx;
                try {
                    fx = GlassLook.effect(p, density, lens ? lensShader : null);
                } catch (Throwable t) {
                    GlassLook.broken = true;
                    ModuleLog.line(TAG + "⚠️ lens: " + t);
                    return false;
                }
                blur.setRenderEffect(fx);
                effectKey = key;
            }
            int bw = w + 2 * m, bh = h + 2 * m;
            v.getLocationInWindow(loc);
            float ox = loc[0] + b.left - m, oy = loc[1] + b.top - m;
            blur.setPosition(0, 0, bw, bh);
            RecordingCanvas rc = blur.beginRecording(bw, bh);
            try {
                rc.drawColor(color);
                GlassLook.drawBehindPath(rc, v, ox, oy, bw, bh, other);
            } finally {
                blur.endRecording();
            }
            clip.setPosition(b.left, b.top, b.right, b.bottom);
            Outline o = new Outline();
            o.setRoundRect(0, 0, w, h, radius);
            clip.setOutline(o);
            clip.setClipToOutline(true);
            RecordingCanvas cc = clip.beginRecording(w, h);
            try {
                cc.translate(-m, -m);
                cc.drawRenderNode(blur);
            } finally {
                clip.endRecording();
            }
            c.drawRenderNode(clip);
            return true;
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
