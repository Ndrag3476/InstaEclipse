package ps.reso.instaeclipse.mods.ghost;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.Toast;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Supplier;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.utils.dialog.IeDialog;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.ModuleLog;
import ps.reso.instaeclipse.utils.toast.IeToast;

/**
 * One module button in the DM thread header (next to the back arrow) whose popup lists the
 * thread actions (unsent messages, export, jump to first, hide chat). Each feature registers its
 * entry with {@link #add}; a separate 40dp button per feature pushed the chat name off the header.
 */
final class ThreadHeaderMenu {
    static final String TAG = "ie_thread_menu";
    /** The menu's rows in order: what you do with the messages, then how this chat behaves. */
    private static final String[][] GROUPS = {
            {"mark_read", "unsent", "jump", "voice", "export"},
            {"read", "blockcalls", "pin", "alerts", "sound", "hide"}};
    private static WeakReference<IeDialog> openMenu = new WeakReference<>(null);

    /** menu button -> key -> entry; weak so a closed thread's views can go */
    private static final Map<View, Map<String, Entry>> entries = new WeakHashMap<>();

    /** Where the button sits ("Options button"); hidden leaves holding the chat's name. */
    private static final int PLACE_BOX = 1, PLACE_HIDDEN = 2;

    private static int place() { return ps.reso.instaeclipse.utils.feature.FeatureCatalog.num("chat_options_place"); }

    record Entry(Supplier<CharSequence> label, Runnable action) {}

    private ThreadHeaderMenu() {}

    /** Fallback entries for when the thread header is not a View hierarchy (IG 457 Compose). */
    private static final Map<Activity, Map<String, Entry>> fallbackEntries = new WeakHashMap<>();

    /** True if the open thread's menu already lists {@code key}. */
    static boolean has(Activity a, String key) {
        View btn = a.getWindow().getDecorView().findViewWithTag(TAG);
        Map<String, Entry> m = btn != null ? entries.get(btn) : null;
        if (m != null && m.containsKey(key)) return true;
        // Registered before the header was drawn (a chat opened from a link): it can have its button now.
        if (btn == null && header(a) != null && place() != PLACE_HIDDEN) return false;
        Map<String, Entry> f = fallbackEntries.get(a);
        return f != null && f.containsKey(key);
    }

    /** Adds (or replaces) an entry, creating the menu button if needed. Falls back to the
     *  long-press-header gesture on builds whose thread header has no View (457 Compose). */
    static boolean add(Activity a, String key, CharSequence label, Runnable action) {
        return add(a, key, () -> label, action);
    }

    /** Same, with a label that is read each time the menu opens (it says what the tap will do). */
    static boolean add(Activity a, String key, Supplier<CharSequence> label, Runnable action) {
        try {
            View btn = a.getWindow().getDecorView().findViewWithTag(TAG);
            if (btn == null) btn = createButton(a);
            if (btn == null) {
                Map<String, Entry> f = fallbackEntries.get(a);
                if (f == null) fallbackEntries.put(a, f = new LinkedHashMap<>());
                f.put(key, new Entry(label, action));
                installHeaderLongPress(a);
                return true;
            }
            Map<String, Entry> m = entries.get(btn);
            if (m == null) entries.put(btn, m = new LinkedHashMap<>());
            m.put(key, new Entry(label, action));
            lastEntries.put(a, m);
            return true;
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | ThreadMenu) ⚠️ add " + key + ": " + t);
            return false;
        }
    }

    /** Removes an entry from the open thread's menu, removing the button itself if empty. */
    static void remove(Activity a, String key) {
        if (a == null || key == null) return;
        try {
            Map<String, Entry> f = fallbackEntries.get(a);
            if (f != null) {
                f.remove(key);
                if (f.isEmpty()) fallbackEntries.remove(a);
            }
            Map<String, Entry> kept = lastEntries.get(a);
            if (kept != null) kept.remove(key);
            if (a.getWindow() == null) return;
            View btn = a.getWindow().getDecorView().findViewWithTag(TAG);
            if (btn == null) return;
            Map<String, Entry> m = entries.get(btn);
            if (m == null) return;
            m.remove(key);
            if (m.isEmpty()) {
                entries.remove(btn);
                lastEntries.remove(a);
                if (btn.getParent() instanceof ViewGroup parent) parent.removeView(btn);
            }
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | ThreadMenu) ⚠️ remove " + key + ": " + t);
        }
    }

    private static final java.util.Set<Activity> longPressInstalled =
            java.util.Collections.newSetFromMap(new WeakHashMap<>());

    private static boolean sLongPressHooked = false;

    /** Long-press on the thread header title area opens the same menu (Compose fallback).
     *  One global dispatchTouchEvent hook; it only acts for activities with fallback entries. */
    private static void installHeaderLongPress(Activity a) {
        if (!longPressInstalled.add(a)) return;
        if (sLongPressHooked) return;
        sLongPressHooked = true;
        try {
            ps.reso.instaeclipse.compat.XposedBridge.hookMethod(
                    android.app.Activity.class.getMethod("dispatchTouchEvent", android.view.MotionEvent.class),
                    new ps.reso.instaeclipse.compat.XC_MethodHook() {
                        private long downAt;
                        private float downX, downY;
                        private Activity downActivity;

                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                            if (!(param.thisObject instanceof Activity a) || !(param.args[0] instanceof android.view.MotionEvent ev)) return;
                            if (!fallbackEntries.containsKey(a)) return;
                            float d = a.getResources().getDisplayMetrics().density;
                            int act = ev.getActionMasked();
                            if (act == android.view.MotionEvent.ACTION_DOWN) {
                                downAt = ev.getDownTime(); downX = ev.getX(); downY = ev.getY();
                            } else if (act == android.view.MotionEvent.ACTION_UP) {
                                long held = ev.getEventTime() - downAt;
                                float dx = Math.abs(ev.getX() - downX), dy = Math.abs(ev.getY() - downY);
                                // Header band: below the status bar, clear of the back button
                                // (left ~56dp) and the call buttons (right ~120dp).
                                if (held >= 550 && dx < 18 * d && dy < 18 * d
                                        && downY > 24 * d && downY < 92 * d
                                        && downX > 56 * d && downX < a.getWindow().getDecorView().getWidth() - 120 * d
                                        && (ps.reso.instaeclipse.utils.ghost.CurrentThreadTracker.currentThreadId() != null
                                            || ps.reso.instaeclipse.utils.ghost.CurrentConversation.resolve(a) != null)) {
                                    Map<String, Entry> f = fallbackEntries.get(a);
                                    if (f != null && !f.isEmpty()) {
                                        param.setResult(true);
                                        open(a);
                                    }
                                }
                            }
                        }
                    });
            ModuleLog.line("(InstaEclipse | ThreadMenu) header long-press fallback installed");
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | ThreadMenu) ⚠️ long-press install: " + t);
        }
    }

    /**
     * Opens the chat's menu: everything the features registered, plus Hide this chat and View
     * deleted messages, which are worked out now for the chat that is open now.
     */
    static void open(Activity a) {
        if (a == null || a.isFinishing() || a.isDestroyed() || a.getWindow() == null) return;
        IeDialog shown = openMenu.get();
        if (shown != null && shown.isShowing()) return;
        View btn = a.getWindow().getDecorView().findViewWithTag(TAG);
        Map<String, Entry> m = new LinkedHashMap<>();
        Map<String, Entry> f = fallbackEntries.get(a);
        if (f != null) m.putAll(f);
        Map<String, Entry> own = btn != null ? entries.get(btn) : null;
        if (own != null) m.putAll(own);
        m.keySet().removeIf(k -> !enabled(k));
        ConversationMenuHook.fill(a, m);
        if (m.isEmpty()) {
            IeToast.makeText(a, I18n.t(a, R.string.ie_chat_features_disabled), Toast.LENGTH_LONG).show();
            return;
        }
        IeDialog menu = new IeDialog(a).title(I18n.t(a, R.string.ig_thread_menu));
        for (String[] keys : GROUPS) {
            List<Entry> list = new ArrayList<>();
            List<Integer> icons = new ArrayList<>();
            for (String k : keys) {
                Entry e = m.get(k);
                if (e == null) continue;
                list.add(e);
                icons.add(icon(k));
            }
            if (list.isEmpty()) continue;
            CharSequence[] labels = new CharSequence[list.size()];
            int[] pics = new int[list.size()];
            for (int i = 0; i < pics.length; i++) {
                labels[i] = list.get(i).label().get();
                pics[i] = icons.get(i);
            }
            menu.group(labels, null, pics, -1, which -> {
                try { list.get(which).action().run(); }
                catch (Throwable t) { ModuleLog.line("(InstaEclipse | ThreadMenu) ⚠️ action: " + t); }
            });
        }
        openMenu = new WeakReference<>(menu);
        menu.show().setOwnerActivity(a);
    }

    /** Closes the menu when its screen goes away. */
    static void close(Activity a) {
        IeDialog shown = openMenu.get();
        if (shown != null && shown.dialog().getOwnerActivity() == a) shown.dismiss();
    }

    /** A feature switched off while the chat was open has no row any more. */
    private static boolean enabled(String key) {
        return switch (key) {
            case "mark_read" -> FeatureFlags.isGhostSeen && FeatureFlags.markChatRead;
            case "jump" -> FeatureFlags.jumpToFirstMessage;
            case "voice" -> FeatureFlags.voiceMessagesList;
            case "export" -> FeatureFlags.chatExport;
            case "read" -> FeatureFlags.readReceiptChats;
            default -> true;
        };
    }

    private static int icon(String key) {
        return switch (key) {
            case "mark_read" -> R.drawable.ic_ui_check_circle;
            case "unsent" -> R.drawable.ic_ui_delete;
            case "jump" -> R.drawable.ic_ui_jump_first;
            case "voice" -> R.drawable.ic_mic;
            case "export" -> R.drawable.ic_ui_download;
            case "read" -> R.drawable.ic_ui_eye;
            case "blockcalls" -> R.drawable.ic_ui_block;
            case "hide" -> R.drawable.ic_ui_eye_off;
            case "pin" -> R.drawable.ic_ui_pin;
            case "alerts", "sound" -> R.drawable.ic_ui_notification;
            default -> R.drawable.ic_ui_chat;
        };
    }

    @SuppressLint("DiscouragedApi")
    private static View header(Activity a) {
        int id = ps.reso.instaeclipse.utils.ui.ResIds.id(a, "direct_thread_header");
        return id == 0 ? null : a.findViewById(id);
    }

    @SuppressLint("DiscouragedApi")
    private static View createButton(Activity a) {
        String pkg = a.getPackageName();
        View header = header(a);
        if (header == null || place() == PLACE_HIDDEN) return null;
        if (place() == PLACE_BOX) {
            View made = createBoxButton(a);
            if (made != null) return made;
        }
        ViewGroup target;
        int insertAt;
        // The chat's own back button; older versions use the one of the shared title bar.
        View back = null;
        for (String name : new String[]{"header_left_button", "action_bar_button_back"}) {
            int id = ps.reso.instaeclipse.utils.ui.ResIds.id(a, name);
            if (back == null && id != 0) back = (name.startsWith("header") ? header : a.getWindow().getDecorView()).findViewById(id);
        }
        android.widget.FrameLayout over = back == null ? composeHolder(header) : null;
        if (over != null) {
            target = over;
            insertAt = over.getChildCount();
        } else if (back != null && back.getParent() instanceof ViewGroup g) {
            target = g;
            int bi = g.indexOfChild(back);
            // visually to the right of the back arrow: after it in LTR, before it in RTL
            insertAt = g.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? bi : bi + 1;
        } else if (header instanceof ViewGroup g) {
            target = g;
            insertAt = 0;
        } else return null;

        android.widget.ImageView btn = new android.widget.ImageView(a);
        btn.setTag(TAG);
        boolean night = (a.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        android.graphics.drawable.Drawable icon =
                ps.reso.instaeclipse.utils.dialog.DialogUtils.moduleIcon(R.drawable.ic_tune, night ? Color.WHITE : Color.BLACK);
        if (icon != null) btn.setImageDrawable(icon);
        btn.setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);
        float d = a.getResources().getDisplayMetrics().density;
        int pad = (int) (9 * d);
        btn.setPadding(pad, pad, pad, pad);
        btn.setContentDescription(I18n.t(a, R.string.ig_thread_menu));
        int sz = (int) (40 * d);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(sz, sz);
        lp.gravity = Gravity.CENTER_VERTICAL;
        btn.setLayoutParams(lp);
        btn.setOnClickListener(v -> open(activityOf(v)));
        if (over != null) {
            round(a, btn);
            lineUpWithComposeBack(over, btn);
        } else if (back != null) match(btn, back);
        keep(a, btn);
        try { target.addView(btn, Math.min(insertAt, target.getChildCount())); }
        catch (Throwable t) { target.addView(btn); }
        ModuleLog.line("(InstaEclipse | ThreadMenu) ✅ button injected in " + target.getClass().getSimpleName());
        return btn;
    }

    /** The button inside the message box, in front of Instagram's own; null while there is no box. */
    @SuppressLint("DiscouragedApi")
    private static View createBoxButton(Activity a) {
        LinearLayout row = null;
        for (String name : new String[]{"row_thread_composer_buttons_container", "row_thread_composer_container", "message_composer_bar"}) {
            int id = ps.reso.instaeclipse.utils.ui.ResIds.id(a, name);
            View box = id == 0 ? null : a.findViewById(id);
            if (row == null && box != null && box.isShown()) row = horizontalRow(box, 0);
        }
        if (row == null) return null;
        boolean night = (a.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        android.widget.ImageView btn = new android.widget.ImageView(a);
        btn.setTag(TAG);
        android.graphics.drawable.Drawable icon =
                ps.reso.instaeclipse.utils.dialog.DialogUtils.moduleIcon(R.drawable.ic_tune, night ? Color.WHITE : Color.BLACK);
        if (icon != null) btn.setImageDrawable(icon);
        btn.setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);
        float d = a.getResources().getDisplayMetrics().density;
        int pad = (int) (8 * d), size = (int) (40 * d);
        btn.setPadding(pad, pad, pad, pad);
        btn.setContentDescription(I18n.t(a, R.string.ig_thread_menu));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
        lp.gravity = Gravity.CENTER_VERTICAL;
        btn.setOnClickListener(v -> open(activityOf(v)));
        keep(a, btn);
        row.addView(btn, 0, lp);
        ModuleLog.line("(InstaEclipse | ThreadMenu) ✅ button in the message box");
        return btn;
    }

    /** The first horizontal row with a text field in it. */
    private static LinearLayout horizontalRow(View v, int depth) {
        if (!(v instanceof ViewGroup g) || depth > 6) return null;
        if (g instanceof LinearLayout l && l.getOrientation() == LinearLayout.HORIZONTAL)
            for (int i = 0; i < l.getChildCount(); i++) if (hasField(l.getChildAt(i), 0)) return l;
        for (int i = 0; i < g.getChildCount(); i++) {
            LinearLayout found = horizontalRow(g.getChildAt(i), depth + 1);
            if (found != null) return found;
        }
        return null;
    }

    private static boolean hasField(View v, int depth) {
        if (v instanceof android.widget.EditText) return true;
        if (v instanceof ViewGroup g && depth < 3)
            for (int i = 0; i < g.getChildCount(); i++) if (hasField(g.getChildAt(i), depth + 1)) return true;
        return false;
    }

    /** activity -> the last button's entries, kept while the chat is away so the button can come back. */
    private static final Map<Activity, Map<String, Entry>> lastEntries = new WeakHashMap<>();
    private static final Map<Activity, WeakReference<View>> lastButton = new WeakHashMap<>();
    private static final java.util.Set<View> watchedDecors =
            java.util.Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * Instagram rebuilds the chat's header when it comes back from a profile, the details page or
     * after its fragment is made again, and our button goes with it. Every time the header is
     * there again without our button, make the button again with the same menu.
     */
    private static void keep(Activity a, View btn) {
        lastButton.put(a, new WeakReference<>(btn));
        btn.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(@androidx.annotation.NonNull View v) {}
            @Override public void onViewDetachedFromWindow(@androidx.annotation.NonNull View v) {
                Map<String, Entry> current = entries.get(btn);
                if (current != null && !current.isEmpty()) lastEntries.put(a, current);
                if (a.getWindow() != null) a.getWindow().getDecorView().postDelayed(() -> restore(a), 300);
            }
        });
        if (a.getWindow() == null) return;
        View decor = a.getWindow().getDecorView();
        if (!watchedDecors.add(decor)) return;
        // No time limit: the chat can come back after any time on the other page.
        decor.getViewTreeObserver().addOnGlobalLayoutListener(new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
            long last;
            boolean queued;
            @Override public void onGlobalLayout() {
                if (a.isDestroyed()) {
                    try { decor.getViewTreeObserver().removeOnGlobalLayoutListener(this); } catch (Throwable ignored) {}
                    return;
                }
                WeakReference<View> ref = lastButton.get(a);
                View b = ref != null ? ref.get() : null;
                if (b != null && b.isAttachedToWindow()) return;
                Map<String, Entry> live = lastEntries.get(a);
                if (live == null || live.isEmpty()) return;
                long now = android.os.SystemClock.uptimeMillis();
                if (now - last >= 250) { last = now; restore(a); return; }
                if (queued) return;
                queued = true;
                decor.postDelayed(() -> { queued = false; last = android.os.SystemClock.uptimeMillis(); restore(a); }, 300);
            }
        });
    }

    /** Puts the button back if the chat's header is shown without it. */
    private static void restore(Activity a) {
        try {
            Map<String, Entry> live = lastEntries.get(a);
            if (live == null || live.isEmpty() || a.isFinishing() || a.isDestroyed() || a.getWindow() == null) return;
            View decor = a.getWindow().getDecorView();
            if (!decor.isAttachedToWindow()) return;
            View existing = decor.findViewWithTag(TAG);
            if (existing != null) {
                // Someone made it already (a feature re-registered): give it the rest of the menu.
                Map<String, Entry> m = entries.get(existing);
                if (m == null) entries.put(existing, m = new LinkedHashMap<>());
                for (Map.Entry<String, Entry> e : live.entrySet()) m.putIfAbsent(e.getKey(), e.getValue());
                lastEntries.put(a, m);
                lastButton.put(a, new WeakReference<>(existing));
                return;
            }
            View h = header(a);
            if (h == null || !h.isShown()) return;
            View fresh = createButton(a);
            if (fresh != null) {
                entries.put(fresh, live);
                ModuleLog.line("(InstaEclipse | ThreadMenu) button back after the chat was shown again");
            }
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | ThreadMenu) ⚠️ restore: " + t);
        }
    }

    /**
     * Instagram's newest chat header is drawn by Compose: no back button View to sit next to. Ours
     * floats over it instead of going in front of it, which pushed the whole header aside.
     */
    private static android.widget.FrameLayout composeHolder(View header) {
        if (!(header instanceof ViewGroup h)) return null;
        for (int i = 0; i < h.getChildCount(); i++)
            if (h.getChildAt(i) instanceof android.widget.FrameLayout f && f.getChildCount() > 0
                    && f.getChildAt(0).getClass().getName().endsWith("ComposeView")) return f;
        return null;
    }

    /**
     * The look of that header's round buttons: 48dp circles, 14dp from the edge and 6dp from the
     * top. Ours goes right after the back button, in the room Instagram keeps free for it.
     */
    private static void round(Activity a, android.widget.ImageView btn) {
        float d = a.getResources().getDisplayMetrics().density;
        boolean night = (a.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        if (ps.reso.instaeclipse.mods.ui.theme.IgThemeEngine.themeEnabled()
                && !ps.reso.instaeclipse.mods.ui.theme.IgThemeEngine.isAccentOnlyMode()) {
            ps.reso.instaeclipse.mods.ui.theme.IgThemePalette pal = ps.reso.instaeclipse.mods.ui.theme.IgThemeEngine.getActivePalette();
            if (pal != null) {
                int bgc = pal.background;
                double lum = (((bgc >> 16) & 0xFF) * 0.299d + ((bgc >> 8) & 0xFF) * 0.587d + (bgc & 0xFF) * 0.114d) / 255.0d;
                night = lum < 0.5d;
            }
        }
        final boolean isDarkHeader = night;
        int sz = Math.round(48 * d), pad = Math.round(12 * d);
        android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(sz, sz, Gravity.TOP | Gravity.START);
        lp.setMarginStart(Math.round(66 * d));
        lp.topMargin = Math.round(6 * d);
        btn.setLayoutParams(lp);
        btn.setPadding(pad, pad, pad, pad);
        ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            android.graphics.drawable.GradientDrawable circle = new android.graphics.drawable.GradientDrawable();
            circle.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            circle.setColor(isDarkHeader ? 0x26FFFFFF : 0x14000000);
            btn.setBackground(new android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(isDarkHeader ? 0x33FFFFFF : 0x22000000), circle, null));
        });
        android.graphics.drawable.Drawable icon =
                ps.reso.instaeclipse.utils.dialog.DialogUtils.moduleIcon(R.drawable.ic_tune, isDarkHeader ? Color.WHITE : Color.BLACK);
        if (icon != null) btn.setImageDrawable(icon);
    }

    /**
     * The Compose header's back button moves with the status bar height and the header layout
     * (291px or 344px tall headers were both seen), so fixed margins put ours off its line. Read
     * the back button's bounds from the header's accessibility tree (Compose has no View for it)
     * and sit ours next to it: same size, same centre line, a small gap after it.
     */
    private static void lineUpWithComposeBack(android.widget.FrameLayout over, android.widget.ImageView btn) {
        final boolean[] logged = {false};
        Runnable align = () -> {
            if (!btn.isAttachedToWindow() || btn.getParent() != over || over.getWidth() == 0) return;
            android.graphics.RectF back = composeBackRect(over);
            if (back == null) return;
            float d = over.getResources().getDisplayMetrics().density;
            boolean rtl = over.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
            int sz = Math.round(Math.max(36 * d, Math.min(56 * d, back.height())));
            int gap = Math.round(8 * d);
            int start = Math.round(rtl ? over.getWidth() - back.left + gap : back.right + gap);
            int top = Math.round(back.centerY() - sz / 2f);
            if (start < 0 || top < 0) return;
            if (!(btn.getLayoutParams() instanceof android.widget.FrameLayout.LayoutParams lp)) return;
            if (lp.width == sz && lp.height == sz && lp.getMarginStart() == start && lp.topMargin == top) return;
            lp.width = sz;
            lp.height = sz;
            lp.setMarginStart(start);
            lp.topMargin = top;
            int pad = Math.round(sz / 4f);
            btn.setPadding(pad, pad, pad, pad);
            btn.setLayoutParams(lp);
            if (!logged[0]) {
                logged[0] = true;
                ModuleLog.line("(InstaEclipse | ThreadMenu) lined up with the Compose back button: "
                        + Math.round(back.width() / d) + "x" + Math.round(back.height() / d) + "dp at y "
                        + Math.round(back.top / d) + "dp, ours " + Math.round(sz / d) + "dp");
            }
        };
        View.OnLayoutChangeListener onLayout = (v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) v.post(align);
        };
        over.addOnLayoutChangeListener(onLayout);
        btn.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(@androidx.annotation.NonNull View v) {}
            @Override public void onViewDetachedFromWindow(@androidx.annotation.NonNull View v) {
                over.removeOnLayoutChangeListener(onLayout);
            }
        });
        // Compose fills its semantics in after the first frames
        btn.post(align);
        btn.postDelayed(align, 300);
        btn.postDelayed(() -> {
            align.run();
            if (!logged[0] && btn.isAttachedToWindow())
                ModuleLog.line("(InstaEclipse | ThreadMenu) no Compose back button found, button keeps its fixed spot");
        }, 1000);
    }

    private static java.lang.reflect.Method childIdMethod;

    /** Back button bounds in {@code over}'s coordinates: the start-most round clickable node. */
    @SuppressLint("SoonBlockedPrivateApi") // guarded; the fixed margins stay when blocked
    private static android.graphics.RectF composeBackRect(android.widget.FrameLayout over) {
        View acv = null;
        if (over.getChildAt(0) instanceof ViewGroup cv && cv.getChildCount() > 0) acv = cv.getChildAt(0);
        if (acv == null) return null;
        try {
            android.view.accessibility.AccessibilityNodeProvider p = acv.getAccessibilityNodeProvider();
            if (p == null) return null;
            if (childIdMethod == null) {
                childIdMethod = android.view.accessibility.AccessibilityNodeInfo.class.getDeclaredMethod("getChildId", int.class);
                childIdMethod.setAccessible(true);
            }
            float d = over.getResources().getDisplayMetrics().density;
            int[] at = new int[2];
            over.getLocationOnScreen(at);
            int w = over.getWidth(), h = over.getHeight();
            boolean rtl = over.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
            android.graphics.Rect r = new android.graphics.Rect();
            android.graphics.RectF best = null;
            java.util.ArrayDeque<Integer> q = new java.util.ArrayDeque<>();
            java.util.Set<Integer> seen = new java.util.HashSet<>();
            q.add(View.NO_ID);
            int nodes = 0;
            while (!q.isEmpty() && nodes < 120) {
                int id = q.poll();
                if (!seen.add(id)) continue;
                android.view.accessibility.AccessibilityNodeInfo n = p.createAccessibilityNodeInfo(id);
                if (n == null) continue;
                nodes++;
                if (id != View.NO_ID && n.isClickable()) {
                    n.getBoundsInScreen(r);
                    float l = r.left - at[0], t = r.top - at[1], rt = r.right - at[0], b = r.bottom - at[1];
                    float bw = rt - l, bh = b - t, cx = (l + rt) / 2f;
                    boolean round = bw >= 28 * d && bw <= 72 * d && bh >= 28 * d && bh <= 72 * d
                            && Math.max(bw, bh) <= Math.min(bw, bh) * 1.4f;
                    boolean atStart = rtl ? cx > w * 0.7f : cx < w * 0.3f;
                    if (round && atStart && t >= 0 && b <= h
                            && (best == null || (rtl ? rt > best.right : l < best.left)))
                        best = new android.graphics.RectF(l, t, rt, b);
                }
                for (int i = 0; i < n.getChildCount(); i++)
                    q.add((int) (((long) childIdMethod.invoke(n, i)) >> 32));
            }
            return best;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Same line and same look as Instagram's back button. Its newer chat header has round buttons
     * that don't sit in the middle of the header.
     */
    private static void match(View btn, View back) {
        android.graphics.drawable.Drawable round = back.getBackground();
        if (round != null && !(round instanceof android.graphics.drawable.RippleDrawable)
                && !(round instanceof android.graphics.drawable.StateListDrawable) && round.getConstantState() != null)
            btn.setBackground(round.getConstantState().newDrawable(btn.getResources()).mutate());
        View.OnLayoutChangeListener line = (v, l, t, r, b, ol, ot, or, ob) -> {
            if (btn.getParent() != back.getParent() || back.getHeight() == 0 || btn.getHeight() == 0) return;
            float y = (back.getTop() + back.getBottom() - btn.getTop() - btn.getBottom()) / 2f;
            if (btn.getTranslationY() != y) btn.setTranslationY(y);
        };
        btn.addOnLayoutChangeListener(line);
        back.addOnLayoutChangeListener(line);
    }

    private static Activity activityOf(View v) {
        android.content.Context c = v.getContext();
        while (c instanceof android.content.ContextWrapper w && !(c instanceof Activity)) c = w.getBaseContext();
        return c instanceof Activity a ? a : null;
    }
}
