package ps.reso.instaeclipse.mods.ui;

import android.annotation.SuppressLint;
import android.app.Activity;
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
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.ImageView;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine;
import ps.reso.instaeclipse.mods.ui.theme.IgThemeEngine;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Glass in DM chats, like Instagram on iOS: the messages scroll under the chat header, which is
 * drawn as glass fading into the chat, with the header's buttons (back, call, video...) each in a
 * round glass drop; the message bar is a glass capsule over the messages.
 *
 * The chat on Instagram 459 ({@code thread_fragment_container}): the chat background, then the
 * header {@code direct_thread_header}, then {@code direct_thread_content_below_action_bar} (the
 * messages and, at its bottom, {@code message_composer_bar}) placed below the header. Here the
 * header is brought to the front and the content moved up under it; the header gets a
 * {@link GlassTopBarHook.TopGlass} background (a blurred copy of what is behind it). Instagram's
 * own capsule behind the text field ({@code blurred_text_area_background}) is hidden and gets a
 * glass drawable that blurs the messages behind it. Redrawn only when the chat draws a new frame.
 *
 * Android 12+ with hardware drawing. Glass style (liquid or frosted) follows the Liquid glass
 * setting. View ids only. Main thread only.
 */
public final class GlassChatHook {
    private static final String TAG = "(InstaEclipse | GlassChat) ";
    private static final java.util.Set<View> watched =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    private static final java.util.Map<View, Chat> chats = new java.util.WeakHashMap<>();
    private static int headerId, contentId, rightButtonsId, leftButtonId, textAreaId;
    private static boolean idsResolved, layoutLogged;
    private static int backgroundAttr = -1;
    /** The chat header found last; looked for again only once it has left the window. */
    private static WeakReference<View> lastHeader = new WeakReference<>(null);

    private GlassChatHook() {}

    static boolean on() { return FeatureFlags.glassChats && Build.VERSION.SDK_INT >= 31; }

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
                textAreaId = a.getResources().getIdentifier("blurred_text_area_background", "id", pkg);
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

    /** One open chat and what was changed in it. */
    private static final class Chat {
        final WeakReference<View> headerRef, contentRef;
        final Drawable headerOriginal;
        final HeaderGlass glass;
        int marginWas = -1;
        WeakReference<ImageView> areaRef = new WeakReference<>(null);
        Drawable areaBackground;
        int areaAlpha = 255;
        PillGlass pill;
        boolean restored, logged, fillsLogged;
        final java.util.Map<View, Drawable> cleared = new java.util.WeakHashMap<>();
        final ViewTreeObserver.OnPreDrawListener pre;

        Chat(View header, View content) {
            headerRef = new WeakReference<>(header);
            contentRef = new WeakReference<>(content);
            headerOriginal = header.getBackground();
            float d = header.getResources().getDisplayMetrics().density;
            glass = new HeaderGlass(header, headerOriginal, pageColor(header), d);
            pre = this::beforeDraw;
            header.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View v) { v.getViewTreeObserver().addOnPreDrawListener(pre); }
                @Override public void onViewDetachedFromWindow(View v) { v.getViewTreeObserver().removeOnPreDrawListener(pre); }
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
            if (!logged) {
                logged = true;
                ModuleLog.line(TAG + "chat on: header " + header.getHeight() + "px, content top " + content.getTop()
                        + " (was " + marginWas + ")");
            }
            if (textAreaId != 0) {
                ImageView area = areaRef.get();
                if (area == null || !area.isAttachedToWindow()) {
                    View v = content.findViewById(textAreaId);
                    if (v instanceof ImageView iv) {
                        area = iv;
                        areaRef = new WeakReference<>(iv);
                        areaBackground = iv.getBackground();
                        areaAlpha = iv.getImageAlpha();
                        pill = new PillGlass(iv, pageColor(iv), iv.getResources().getDisplayMetrics().density);
                    }
                }
                if (area != null && pill != null) {
                    if (area.getBackground() != pill) area.setBackground(pill);
                    if (area.getImageAlpha() != 0) area.setImageAlpha(0);
                    clearFills(area);
                }
            }
        }

        /**
         * The text field's row lies over the capsule with its own light fill: cleared (the row
         * and, one level down, the text area) so the glass shows. Put back with the rest.
         */
        private void clearFills(View area) {
            if (!(area.getParent() instanceof ViewGroup p)) return;
            for (int i = p.indexOfChild(area) + 1; i < p.getChildCount(); i++) {
                View s = p.getChildAt(i);
                clearFill(s);
                if (s instanceof ViewGroup g) for (int j = 0; j < g.getChildCount(); j++) clearFill(g.getChildAt(j));
            }
        }

        private void clearFill(View v) {
            Drawable d = v.getBackground();
            if (d == null || d == pill) return;
            if (!fillsLogged) {
                fillsLogged = true;
                ModuleLog.line(TAG + "capsule fill cleared on " + v.getClass().getSimpleName() + ": " + d.getClass().getSimpleName());
            }
            cleared.put(v, d);
            v.setBackground(null);
        }

        /** Before each frame: the glass follows the messages; everything goes back when the flag goes off. */
        private boolean beforeDraw() {
            try {
                View header = headerRef.get();
                if (header == null) return true;
                if (!on()) { restore(); return true; }
                if (!header.isShown()) return true;
                header.invalidate();
                ImageView area = areaRef.get();
                if (area != null && area.isShown()) area.invalidate();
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
                if (header != null) {
                    header.getViewTreeObserver().removeOnPreDrawListener(pre);
                    if (header.getBackground() == glass) header.setBackground(headerOriginal);
                }
                if (content != null && marginWas > 0 && content.getLayoutParams() instanceof ViewGroup.MarginLayoutParams lp) {
                    lp.topMargin = marginWas;
                    content.setLayoutParams(lp);
                }
                for (java.util.Map.Entry<View, Drawable> e : new java.util.HashMap<>(cleared).entrySet())
                    if (e.getKey() != null && e.getKey().getBackground() == null) e.getKey().setBackground(e.getValue());
                cleared.clear();
                ImageView area = areaRef.get();
                if (area != null) {
                    if (area.getBackground() == pill) area.setBackground(areaBackground);
                    area.setImageAlpha(areaAlpha);
                }
                ModuleLog.line(TAG + "off, chat put back");
            } catch (Throwable t) {
                ModuleLog.line(TAG + "⚠️ restore: " + t);
            }
        }
    }

    /**
     * The header's background: a glass copy of the chat behind it fading into the messages, and a
     * round glass drop behind each button.
     */
    private static final class HeaderGlass extends Drawable {
        private final GlassTopBarHook.TopGlass glass;
        private final WeakReference<View> host;
        private final Drawable original;
        private final float density;
        private final int color;
        private final RectF drop = new RectF();
        private final int[] loc = new int[2], other = new int[2];

        HeaderGlass(View header, Drawable original, int color, float density) {
            this.host = new WeakReference<>(header);
            this.original = original;
            this.density = density;
            this.color = color;
            glass = new GlassTopBarHook.TopGlass(header, header, null, color, null, density);
            glass.gate = GlassChatHook::on;
            // A light veil: the strip behind the clock above the header shows the chat as it is,
            // so a dark header would leave a seam under it.
            glass.veilAlpha = dark(color) ? 0.22f : 0.30f;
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
            if (v instanceof ViewGroup g) {
                for (int i = 0; i < g.getChildCount(); i++) {
                    View ch = g.getChildAt(i);
                    if (ch.getVisibility() != View.VISIBLE) continue;
                    if (ch.getId() == rightButtonsId && rightButtonsId != 0 && ch instanceof ViewGroup r) {
                        for (int j = 0; j < r.getChildCount(); j++) drop(c, r.getChildAt(j), dark);
                    } else if (ch instanceof ImageView && ch.isClickable()) {
                        drop(c, ch, dark);
                    }
                }
            }
        }

        /** A round glass drop centred on a button. */
        private void drop(Canvas c, View b, boolean dark) {
            if (b.getVisibility() != View.VISIBLE || b.getWidth() == 0 || b.getAlpha() <= 0f) return;
            b.getLocationInWindow(other);
            float cx = other[0] - loc[0] + b.getWidth() / 2f, cy = other[1] - loc[1] + b.getHeight() / 2f;
            float r = Math.min(23f * density, Math.min(b.getWidth(), b.getHeight()) / 2f - 2f * density);
            if (r <= 0) return;
            drop.set(cx - r, cy - r, cx + r, cy + r);
            GlassLook.bubble(c, drop, density, dark);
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
            float radius = rect.height() / 2f;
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
