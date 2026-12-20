package ps.reso.instaeclipse.mods.ui;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine;
import ps.reso.instaeclipse.mods.ui.theme.IgThemeEngine;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Glass in DM chats, like Instagram on iOS: the messages scroll under the chat header, which is
 * drawn as glass reaching up under the clock and fading into the chat, with the header's buttons
 * (back, call, video...) each in a uniform round glass drop; the message bar is a glass capsule
 * over the messages.
 *
 * The chat on Instagram 459/460 ({@code thread_fragment_container}): the chat background, then the
 * header {@code direct_thread_header}, optional banners (e.g. business chat CTA buttons), then
 * {@code direct_thread_content_below_action_bar} (the messages and, at its bottom,
 * {@code message_composer_bar}) placed below the header. Here the header is brought to the front,
 * lifted under the status bar in one piece, and the content moved up under it; sibling banners
 * shift down with the status bar inset so they never overlap the header. The header gets a
 * {@link GlassTopBarHook.TopGlass} background (a blurred copy of what is behind it) plus sleek
 * round glass drops behind buttons (and glass pills behind floating title pills). For the message
 * bar, Instagram's {@code blurred_text_area_background} is used on wallpaper themes and hidden on
 * plain themes, where the sibling {@code IgLinearLayout} carries the capsule: the glass binds to
 * whichever view is actually visible so plain-theme chats never lose their capsule.
 *
 * Android 12+ with hardware drawing. Glass style (liquid or frosted) follows the Liquid glass
 * setting. View ids only. Main thread only.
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
    private static final int[] avatarIds = new int[AVATAR_NAMES.length];
    private static boolean idsResolved, layoutLogged;
    private static int backgroundAttr = -1;
    /** The chat header found last; looked for again only once it has left the window. */
    private static WeakReference<View> lastHeader = new WeakReference<>(null);

    private GlassChatHook() {}

    static boolean on() { return FeatureFlags.glassChats && Build.VERSION.SDK_INT >= 31; }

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

    /** Called on every activity resume (UIHookManager.setupHooks). */
    @SuppressLint("DiscouragedApi")
    public static void watchActivity(Activity a) {
        if (a == null || !on()) return;
        try {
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
                for (int i = 0; i < AVATAR_NAMES.length; i++)
                    avatarIds[i] = a.getResources().getIdentifier(AVATAR_NAMES[i], "id", pkg);
                idsResolved = true;
            }
            if (headerId == 0 || contentId == 0) return;
            View root = a.getWindow().getDecorView();
            if (!watched.add(root)) return;
            root.getViewTreeObserver().addOnGlobalLayoutListener(() -> find(root));
            find(root);
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ watch: " + t);
        }
    }

    private static void find(View root) {
        if (!on()) return;
        try {
            View known = lastHeader.get();
            if (known != null && known.isAttachedToWindow() && known.getRootView() == root.getRootView()) {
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

    /** Instagram's page colour in the current mode. */
    @SuppressLint("DiscouragedApi")
    static int pageColor(View v) {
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
        if (IgThemeEngine.isActive()) {
            try { c = IgColorRemapEngine.remap(c); } catch (Throwable ignored) {}
        }
        return c | 0xFF000000;
    }

    static boolean dark(int c) {
        return (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f < 0.5f;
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

    private static boolean isCompose(View v) {
        String n = v.getClass().getName();
        return n.endsWith("ComposeView") || n.contains("AndroidComposeView");
    }

    private static boolean isAvatar(View v) {
        int id = v.getId();
        if (id != View.NO_ID) {
            for (int aid : avatarIds) if (aid != 0 && aid == id) return true;
        }
        String n = v.getClass().getSimpleName();
        return n.contains("Avatar") || n.contains("ProfileImage")
                || n.contains("GradientSpinner") || n.contains("FaceSwarm");
    }

    private static boolean hasTextDescendant(View v, int depth) {
        if (v instanceof TextView) return true;
        if (!(v instanceof ViewGroup g) || depth > 3) return false;
        for (int i = 0; i < g.getChildCount(); i++) {
            View ch = g.getChildAt(i);
            if (ch.getVisibility() == View.VISIBLE && hasTextDescendant(ch, depth + 1)) return true;
        }
        return false;
    }

    private static boolean hasAvatarDescendant(View v, int depth) {
        if (isAvatar(v)) return true;
        if (!(v instanceof ViewGroup g) || depth > 3) return false;
        for (int i = 0; i < g.getChildCount(); i++) {
            if (hasAvatarDescendant(g.getChildAt(i), depth + 1)) return true;
        }
        return false;
    }

    /** True when {@code d} paints a visible fill (solid, gradient, shape, or a ripple wrapping one). */
    private static boolean hasVisibleFill(Drawable d) {
        if (d == null) return false;
        if (d instanceof HeaderGlass || d instanceof PillGlass) return false;
        if (d instanceof ColorDrawable cd) return Color.alpha(cd.getColor()) > 0;
        if (d instanceof GradientDrawable gd) {
            if (gd.getColor() != null) return Color.alpha(gd.getColor().getDefaultColor()) > 0;
            return true;
        }
        if (d instanceof ShapeDrawable) return true;
        if (Build.VERSION.SDK_INT >= 23 && d instanceof DrawableWrapper dw) return hasVisibleFill(dw.getDrawable());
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
        return false;
    }

    /** One open chat and what was changed in it. */
    private static final class Chat {
        final WeakReference<View> headerRef, contentRef;
        final Drawable headerOriginal;
        final HeaderGlass glass;
        int marginWas = -1;
        WeakReference<View> pillTargetRef = new WeakReference<>(null);
        Drawable pillOriginalBg;
        boolean pillIsImage;
        int areaAlpha = 255;
        PillGlass pill;
        boolean restored, logged, headerTreeLogged, capsuleLogged, liftLogged;
        /** The view that keeps the chat below the clock (its top padding or margin), while the header is lifted. */
        WeakReference<View> insetRef = new WeakReference<>(null);
        int insetWas, headerInset, headerPadWas, headerHeightWas = Integer.MIN_VALUE;
        boolean lifted, insetMargin;
        /** The page whose CoordinatorLayout kept it below the clock, and its padding before. */
        WeakReference<View> coordinated;
        int[] padWas;
        /** Window status bar colour saved while lifted on a modal activity. */
        WeakReference<Window> windowRef = new WeakReference<>(null);
        int statusBarColorWas;
        boolean statusBarChanged;
        /** Sibling banners in thread_fragment_container shifted down by headerInset so they stay below the header. */
        final Map<View, Integer> shiftedSiblings = new java.util.WeakHashMap<>();
        /** Opaque fills cleared in the composer capsule (restored when target changes or feature turns off). */
        final Map<View, Drawable> capsuleCleared = new java.util.WeakHashMap<>();
        /** Opaque fills cleared on header buttons/pills (restored when feature turns off). */
        final Map<View, Drawable> headerCleared = new java.util.WeakHashMap<>();
        /** Title pill views inside the header that should receive a liquid glass capsule behind them. */
        final java.util.Set<View> headerPills = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
        final ViewTreeObserver.OnPreDrawListener pre;

        Chat(View header, View content) {
            headerRef = new WeakReference<>(header);
            contentRef = new WeakReference<>(content);
            headerOriginal = header.getBackground();
            float d = header.getResources().getDisplayMetrics().density;
            glass = new HeaderGlass(header, headerOriginal, pageColor(header), d, headerPills);
            pre = this::beforeDraw;
            header.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View v) { v.getViewTreeObserver().addOnPreDrawListener(pre); }
                @Override public void onViewDetachedFromWindow(View v) {
                    v.getViewTreeObserver().removeOnPreDrawListener(pre);
                    // Another page (details, a profile) may use the same container: give its room back.
                    unlift();
                }
            });
            if (header.isAttachedToWindow()) header.getViewTreeObserver().addOnPreDrawListener(pre);
        }

        /** After a layout: the header on top with its glass, the messages under it, the glass capsule. */
        void keep() {
            if (restored) return;
            View header = headerRef.get(), content = contentRef.get();
            if (header == null || content == null) return;
            if (!(header.getParent() instanceof ViewGroup frame)) return;
            if (frame.getChildAt(frame.getChildCount() - 1) != header) header.bringToFront();
            if (header.getBackground() != glass) header.setBackground(glass);
            if (content.getLayoutParams() instanceof ViewGroup.MarginLayoutParams lp) {
                if (lp.topMargin > 0) {
                    marginWas = lp.topMargin;
                    lp.topMargin = 0;
                    content.setLayoutParams(lp);
                }
            } else if (!logged) {
                logged = true;
                ModuleLog.line(TAG + "chat content has no margin to move: " + content.getLayoutParams().getClass().getSimpleName());
            }
            lift(header, frame, content);
            if (lifted && headerInset > 0) shiftSiblings(frame, header, content);
            styleHeader(header);
            if (!logged) {
                logged = true;
                ModuleLog.line(TAG + "chat on: header " + header.getHeight() + "px, content top " + content.getTop()
                        + " (was " + marginWas + ")");
            }
            updateCapsule(content);
        }

        /**
         * Inspects the header for buttons and floating title pills (Instagram's newer round header).
         * Clears opaque fills Instagram paints on them so our glass drops/pills show cleanly.
         */
        private void styleHeader(View header) {
            if (!(header instanceof ViewGroup g) || header.getWidth() == 0) return;
            if (!headerTreeLogged) {
                headerTreeLogged = true;
                StringBuilder sb = new StringBuilder();
                describeTree(g, 0, sb);
                ModuleLog.line(TAG + "header tree (" + header.getHeight() + "px):" + sb);
            }
            float d = header.getResources().getDisplayMetrics().density;
            scanHeader(g, header, d, 0);
        }

        private void describeTree(View v, int depth, StringBuilder sb) {
            if (depth > 3 || sb.length() > 600) return;
            if (depth > 0) {
                sb.append(' ');
                for (int k = 1; k < depth; k++) sb.append('>');
                sb.append(viewName(v)).append('(').append(v.getClass().getSimpleName())
                        .append(' ').append(v.getWidth()).append('x').append(v.getHeight());
                Drawable bg = v.getBackground();
                if (bg != null) sb.append(" bg=").append(bg.getClass().getSimpleName());
                if (v.getVisibility() != View.VISIBLE) sb.append(" vis=").append(v.getVisibility());
                sb.append(')');
            }
            if (isCompose(v)) return;
            if (v instanceof ViewGroup g) {
                for (int i = 0; i < g.getChildCount(); i++) describeTree(g.getChildAt(i), depth + 1, sb);
            }
        }

        private void scanHeader(ViewGroup g, View header, float d, int depth) {
            if (depth > 4) return;
            for (int i = 0; i < g.getChildCount(); i++) {
                View ch = g.getChildAt(i);
                if (ch.getVisibility() != View.VISIBLE || ch.getWidth() == 0 || ch.getHeight() == 0) continue;
                if (isCompose(ch) || isAvatar(ch)) continue;

                // Right-buttons group: clear solid fills on its child buttons (drops drawn in HeaderGlass).
                if (rightButtonsId != 0 && ch.getId() == rightButtonsId && ch instanceof ViewGroup r) {
                    for (int j = 0; j < r.getChildCount(); j++) {
                        View b = r.getChildAt(j);
                        if (b.getVisibility() == View.VISIBLE && b.getWidth() >= 24f * d) clearHeaderBg(b);
                    }
                    continue;
                }

                // A floating rounded pill holding text (like Instagram's round header "name >" pill).
                Drawable bg = ch.getBackground();
                boolean pillBg = hasVisibleFill(bg) || headerPills.contains(ch);
                if (pillBg && ch.getWidth() > ch.getHeight() * 1.15f
                        && ch.getHeight() >= 24f * d && ch.getHeight() <= 60f * d
                        && ch.getWidth() < header.getWidth() * 0.82f
                        && hasTextDescendant(ch, 0) && !hasAvatarDescendant(ch, 0)) {
                    clearHeaderBg(ch);
                    headerPills.add(ch);
                    continue;
                }

                // A round button (back, injected menu button, or clickable square icon button).
                if (isHeaderButton(ch, d)) {
                    clearHeaderBg(ch);
                    continue;
                }

                if (ch instanceof ViewGroup sub) scanHeader(sub, header, d, depth + 1);
            }
        }

        private void clearHeaderBg(View v) {
            Drawable bg = v.getBackground();
            if (!hasVisibleFill(bg)) return;
            if (!headerCleared.containsKey(v)) headerCleared.put(v, bg);
            v.setBackground(null);
        }

        /**
         * Binds the glass capsule to the composer bar: {@code blurred_text_area_background} when
         * Instagram shows it (wallpaper themes), or the visible capsule row ({@code IgLinearLayout}
         * / {@code row_thread_composer_textarea_container}) on plain-theme chats where that image is
         * hidden. Switches cleanly if the theme changes while the chat is open.
         */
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
                // Only clear a full-width inner wrapper fill (never narrow camera/send/icon buttons).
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

        /**
         * The text field's row lies over {@code blurred_text_area_background} with its own fill:
         * cleared (the full-width row and, one level down, the full-width text area) so the glass
         * shows through, while narrow icon buttons keep theirs.
         */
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

        /**
         * The chat starts below the clock: a view above the header keeps that room as top padding
         * (or its CoordinatorLayout places it there), so the strip behind the clock stays a flat
         * band over the glass. Here that room goes to the header instead (taller by as much, its
         * buttons where they were), so the glass reaches the top of the screen like on iOS and the
         * messages run under the clock too. Put back as soon as the chat leaves.
         */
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
                // A CoordinatorLayout places the page below the clock by itself (a child that
                // doesn't fit system windows is moved by the insets). The page is marked as fitting
                // them so it isn't moved, and keeps the same room at the sides and the bottom as
                // padding, but none at the top: that goes to the header. The insets still reach
                // the chat inside unchanged (Instagram lifts the message bar over the keyboard).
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

        /** The header taller by the room under the clock, its buttons where they were. */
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
            if (a != null && a.getWindow() != null) {
                Window w = a.getWindow();
                if (w.getStatusBarColor() != Color.TRANSPARENT) {
                    windowRef = new WeakReference<>(w);
                    statusBarColorWas = w.getStatusBarColor();
                    statusBarChanged = true;
                    w.setStatusBarColor(Color.TRANSPARENT);
                }
            }
            lifted = true;
        }

        /**
         * Banners placed below the header inside {@code thread_fragment_container} (such as the
         * business chat Inquire / View profile bar) keep their own {@code topMargin = headerHeight}.
         * When the chat moves up under the clock, shift them down by the same inset so they stay
         * below the header instead of jumping on top of its buttons.
         */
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

        /** Whether the page already has its own insets listener (then it is left alone). */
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

        /** The room the holder keeps above the chat: its top padding or its top margin. */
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
            // Last: the page goes back to being placed by its CoordinatorLayout, without padding.
            View page = coordinated != null ? coordinated.get() : null;
            if (page != null) {
                coordinated = null;
                page.setOnApplyWindowInsetsListener(null);
                page.setFitsSystemWindows(false);
                page.setPadding(padWas[0], padWas[1], padWas[2], padWas[3]);
                page.requestApplyInsets();
            }
        }

        /** Before each frame: the glass follows the messages; everything goes back when the flag goes off. */
        private boolean beforeDraw() {
            try {
                View header = headerRef.get();
                if (header == null) return true;
                if (!on()) { restore(); return true; }
                if (!header.isShown()) return true;
                if (lifted) {
                    // Instagram hands the room under the clock out again when the insets change
                    // (keyboard, rotation): keep it with the header.
                    View holder = insetRef.get();
                    if (holder != null && top(holder) == insetWas) setTop(holder, 0);
                }
                header.invalidate();
                View target = pillTargetRef.get();
                if (target != null && target.isShown()) target.invalidate();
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
                    if (header.getBackground() == glass) header.setBackground(headerOriginal);
                }
                if (content != null && marginWas > 0 && content.getLayoutParams() instanceof ViewGroup.MarginLayoutParams lp) {
                    lp.topMargin = marginWas;
                    content.setLayoutParams(lp);
                }
                for (Map.Entry<View, Drawable> e : new java.util.HashMap<>(headerCleared).entrySet()) {
                    if (e.getKey() != null && e.getKey().getBackground() == null) e.getKey().setBackground(e.getValue());
                }
                headerCleared.clear();
                headerPills.clear();
                restoreCapsule();
                ModuleLog.line(TAG + "off, chat put back");
            } catch (Throwable t) {
                ModuleLog.line(TAG + "⚠️ restore: " + t);
            }
        }
    }

    /** True for a circular icon button inside the chat header (back, menu, action icon), excluding avatars. */
    private static boolean isHeaderButton(View v, float d) {
        if (isAvatar(v) || isCompose(v)) return false;
        int w = v.getWidth(), h = v.getHeight();
        if (w < Math.round(24f * d) || h < Math.round(24f * d)) return false;
        if (w > Math.round(72f * d) || h > Math.round(72f * d)) return false;
        int id = v.getId();
        if ((leftButtonId != 0 && id == leftButtonId) || (backButtonId != 0 && id == backButtonId)) return true;
        if ("ie_thread_menu".equals(v.getTag())) return true;
        if (v instanceof ImageView && v.isClickable()) return true;
        if (v instanceof ViewGroup && v.isClickable()
                && Math.max(w, h) <= Math.min(w, h) * 1.4f
                && !hasTextDescendant(v, 0) && !hasAvatarDescendant(v, 0)) {
            return true;
        }
        return false;
    }

    /**
     * The header's background: a glass copy of the chat behind it fading into the messages, a
     * uniform round glass drop behind each button, and a glass capsule behind any floating title pill.
     */
    private static final class HeaderGlass extends Drawable {
        private final GlassTopBarHook.TopGlass glass;
        private final WeakReference<View> host;
        private final Drawable original;
        private final float density;
        private final int color;
        private final java.util.Set<View> pills;
        private final RectF drop = new RectF();
        private final int[] loc = new int[2], other = new int[2];
        /** Centres already drawn this frame, so a button and its wrapper never draw two drops. */
        private final float[] drawnX = new float[16], drawnY = new float[16];
        private int drawnCount;

        HeaderGlass(View header, Drawable original, int color, float density, java.util.Set<View> pills) {
            this.host = new WeakReference<>(header);
            this.original = original;
            this.density = density;
            this.color = color;
            this.pills = pills;
            glass = new GlassTopBarHook.TopGlass(header, header, null, color, null, density);
            glass.gate = GlassChatHook::on;
            // Keep the blur full strength behind the clock, buttons and chat name, fading softly
            // across only the bottom strip so scrolled text behind the header stays blurred.
            glass.veilAlpha = dark(color) ? 0.28f : 0.36f;
            glass.fadeFraction = 0.26f;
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
            boolean dark = dark(color);
            v.getLocationInWindow(loc);
            drawnCount = 0;
            if (v instanceof ViewGroup g) drawDrops(c, g, dark, 0);
            for (View p : pills) drawPill(c, p, dark);
        }

        private void drawDrops(Canvas c, ViewGroup g, boolean dark, int depth) {
            if (depth > 4) return;
            for (int i = 0; i < g.getChildCount(); i++) {
                View ch = g.getChildAt(i);
                if (ch.getVisibility() != View.VISIBLE || ch.getWidth() == 0 || ch.getAlpha() <= 0f) continue;
                if (isCompose(ch) || isAvatar(ch) || pills.contains(ch)) continue;
                if (rightButtonsId != 0 && ch.getId() == rightButtonsId && ch instanceof ViewGroup r) {
                    for (int j = 0; j < r.getChildCount(); j++) drop(c, r.getChildAt(j), dark);
                } else if (isHeaderButton(ch, density)) {
                    drop(c, ch, dark);
                } else if (ch instanceof ViewGroup sub) {
                    drawDrops(c, sub, dark, depth + 1);
                }
            }
        }

        /** A uniform sleek round glass drop centred on a button. */
        private void drop(Canvas c, View b, boolean dark) {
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
            // One sleek size for every button (40dp diameter -> clean 8dp gap on 48dp button spacing).
            float r = 20f * density;
            drop.set(cx - r, cy - r, cx + r, cy + r);
            GlassLook.chatDrop(c, drop, r, density, dark);
        }

        /** A liquid glass capsule behind a floating title pill (Instagram's newer round header). */
        private void drawPill(Canvas c, View p, boolean dark) {
            if (p == null || !p.isAttachedToWindow() || p.getVisibility() != View.VISIBLE
                    || p.getWidth() == 0 || p.getHeight() == 0 || p.getAlpha() <= 0f) return;
            p.getLocationInWindow(other);
            float x = other[0] - loc[0], y = other[1] - loc[1];
            drop.set(x, y, x + p.getWidth(), y + p.getHeight());
            GlassLook.chatDrop(c, drop, drop.height() / 2f, density, dark);
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** The message bar's capsule: the messages behind it, blurred (and bent, liquid), under a veil. */
    private static final class PillGlass extends Drawable {
        private final WeakReference<View> host;
        private final int color;
        private final float density;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final int[] loc = new int[2], other = new int[2];
        private Object clipNode, blurNode, lensShader;
        private int effectKey = -1;
        private boolean drawing, failedLogged;

        PillGlass(View host, int color, float density) {
            this.host = new WeakReference<>(host);
            this.color = color;
            this.density = density;
        }

        @Override
        public void draw(Canvas c) {
            View v = host.get();
            Rect b = getBounds();
            if (v == null || !on() || b.isEmpty() || drawing) return;
            rect.set(b);
            float radius = Math.min(rect.height() / 2f, 26f * density);
            boolean dark = dark(color);
            boolean liquid = FeatureFlags.liquidGlass;
            boolean blurred = false;
            if (c.isHardwareAccelerated()) {
                drawing = true;
                try {
                    blurred = blur(c, b, v, radius, liquid);
                } catch (Throwable t) {
                    if (!failedLogged) {
                        failedLogged = true;
                        ModuleLog.line(TAG + "⚠️ capsule: " + t);
                    }
                } finally {
                    drawing = false;
                }
            }
            float a = GlassLook.tint(liquid, dark, blurred);
            fill.setColor((color & 0x00FFFFFF) | (Math.round(255 * a) << 24));
            c.drawRoundRect(rect, radius, radius, fill);
            // Keep the capsule clearly readable as glass over both plain dark and plain white chats.
            fill.setColor(dark ? 0x1CFFFFFF : 0x0A000000);
            c.drawRoundRect(rect, radius, radius, fill);
            if (liquid) GlassLook.rim(c, rect, radius, density, dark);
            else GlassLook.edge(c, rect, radius, density, dark);
        }

        @android.annotation.TargetApi(31)
        private boolean blur(Canvas c, Rect b, View v, float radius, boolean liquid) {
            int w = b.width(), h = b.height();
            if (clipNode == null) {
                clipNode = new RenderNode("ie_chat_clip");
                blurNode = new RenderNode("ie_chat_blur");
            }
            RenderNode clip = (RenderNode) clipNode, blur = (RenderNode) blurNode;
            boolean lens = liquid && GlassLook.lensAvailable();
            int m = Math.round(GlassLook.MARGIN_DP * density);
            int key = !liquid ? 0 : lens ? 1 : 2;
            boolean moved = false;
            if (lens) {
                if (lensShader == null) lensShader = GlassLook.newLens();
                moved = GlassLook.setUniforms(lensShader, m, w, h, radius, density);
            }
            if (key != effectKey || moved) {
                RenderEffect fx;
                try {
                    fx = GlassLook.effect(liquid, density, lensShader);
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
                drawBehind(rc, v, ox, oy, bw, bh);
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

        /** Everything drawn before {@code target}, level by level up to the content view. */
        private void drawBehind(Canvas rc, View target, float ox, float oy, int bw, int bh) {
            List<View> path = new ArrayList<>();
            View cur = target;
            while (cur != null) {
                path.add(0, cur);
                if (cur.getId() == android.R.id.content) break;
                ViewParent p = cur.getParent();
                cur = p instanceof View pv ? pv : null;
            }
            for (int level = 0; level + 1 < path.size(); level++) {
                if (!(path.get(level) instanceof ViewGroup parent)) return;
                int idx = parent.indexOfChild(path.get(level + 1));
                for (int i = 0; i < idx; i++) {
                    View s = parent.getChildAt(i);
                    if (s.getVisibility() != View.VISIBLE || s.getAlpha() <= 0f || s.getWidth() == 0) continue;
                    s.getLocationInWindow(other);
                    float dx = other[0] - ox, dy = other[1] - oy;
                    if (dx >= bw || dy >= bh || dx + s.getWidth() <= 0 || dy + s.getHeight() <= 0) continue;
                    int save = rc.save();
                    rc.translate(dx - s.getScrollX(), dy - s.getScrollY());
                    GlassLook.drawSkippingVideo(rc, s);
                    rc.restoreToCount(save);
                }
            }
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
