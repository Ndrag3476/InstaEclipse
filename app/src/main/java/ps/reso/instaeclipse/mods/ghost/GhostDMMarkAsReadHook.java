package ps.reso.instaeclipse.mods.ghost;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import ps.reso.instaeclipse.compat.XModuleResources;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.Toast;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.compat.XposedHelpers;
import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.mods.ui.UIHookManager;
import ps.reso.instaeclipse.mods.ui.utils.LifecycleHookUtil;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.ghost.CurrentThreadTracker;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.ModuleLog;

public class GhostDMMarkAsReadHook {

    private static final String GHOST_BTN_TAG = "ie_ghost_seen_btn";
    private static final String THREAD_MENU_KEY = "mark_read";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile String sModuleSourceDir;
    private final String moduleSourceDir;

    public GhostDMMarkAsReadHook(String moduleSourceDir) {
        this.moduleSourceDir = moduleSourceDir;
        sModuleSourceDir = moduleSourceDir;
    }

    // Cached once on first use - resource IDs are constant for a given app install.
    private static volatile int sCachedHeaderId = 0;
    private static volatile int sCachedContainerId = 0;
    private static volatile int sCachedThreadContainerId = 0;
    private static final java.util.Set<View> pendingHeaderDecors =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    public void install(ClassLoader classLoader) {
        // Open-thread id for replaying the held-back "Seen" (GhostDMSeenHook.sendHeldBackSeen).
        CurrentThreadTracker.install(classLoader);
        CurrentThreadTracker.addListener((activity, threadId) -> scheduleThreadMenuSync(activity));
        CurrentThreadTracker.addScreenListener(root -> {
            if (!FeatureFlags.isGhostSeen || !FeatureFlags.markChatRead || root == null) return;
            Activity a = unwrapActivity(root.getContext());
            if (a != null) registerOnHeaderVisible(a);
        });
        for (String act : new String[]{"com.instagram.modal.ModalActivity",
                "com.instagram.mainactivity.InstagramMainActivity"}) {
            try {
                LifecycleHookUtil.hookAfter(classLoader, act, "onResume", (a, param) -> {
                    a.runOnUiThread(() -> registerOnHeaderVisible(a));
                });
            } catch (Throwable t) {
                ModuleLog.line("(InstaEclipse | GhostMarkRead) ⚠️ hook " + act + ": " + t);
            }
        }
        try {
            XposedHelpers.findAndHookMethod(View.class, "onAttachedToWindow", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                    // Bail immediately if Hide DM seen is off - this hook fires for every
                    // view attachment in the entire app, so the fast path must be trivial.
                    if (!FeatureFlags.isGhostSeen) return;
                    if (!FeatureFlags.markReadEyeButton && !FeatureFlags.markChatRead) return;

                    View view = (View) param.thisObject;
                    int id = view.getId();
                    if (id == 0 || id == View.NO_ID) return;

                    // Cached, including "not found" (a miss used to be looked up on every attach).
                    Context ctx = view.getContext();
                    sCachedHeaderId = ps.reso.instaeclipse.utils.ui.ResIds.id(ctx, "direct_thread_header");
                    sCachedContainerId = ps.reso.instaeclipse.utils.ui.ResIds.id(ctx, "row_thread_composer_buttons_container");
                    sCachedThreadContainerId = ps.reso.instaeclipse.utils.ui.ResIds.id(ctx, "message_thread_container");

                    if (id == sCachedHeaderId && FeatureFlags.markChatRead) {
                        Activity a = unwrapActivity(ctx);
                        if (a != null) view.post(() -> syncThreadMenuIfInChat(a));
                        return;
                    }
                    if (!FeatureFlags.markReadEyeButton) return;
                    if (id == sCachedContainerId) {
                        if (!(view.getParent() instanceof ViewGroup parent)) return;
                        injectIndependentButton(parent, view);
                    } else if (id == sCachedThreadContainerId && view instanceof FrameLayout frame) {
                        // Compose composer (459+): no composer button row to sit in, so the eye
                        // floats over the bottom right of the message list instead.
                        frame.postDelayed(() -> injectFloatingButton(frame), 600);
                    }
                }
            });
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse): Ghost hook failed: " + t.getMessage());
        }
    }

    private static Activity unwrapActivity(Context ctx) {
        Context c = ctx;
        int guard = 0;
        while (c instanceof android.content.ContextWrapper && !(c instanceof Activity) && guard++ < 10) {
            c = ((android.content.ContextWrapper) c).getBaseContext();
        }
        return c instanceof Activity ? (Activity) c : UIHookManager.getCurrentActivity();
    }

    /** Registers "Mark as read" into ThreadHeaderMenu once direct_thread_header becomes visible. */
    private static void registerOnHeaderVisible(Activity a) {
        if (a == null || a.isFinishing() || a.isDestroyed() || a.getWindow() == null) return;
        if (!FeatureFlags.isGhostSeen || !FeatureFlags.markChatRead) {
            ThreadHeaderMenu.remove(a, THREAD_MENU_KEY);
            return;
        }
        if (tryAddHeaderEntry(a)) return;
        View decor = a.getWindow().getDecorView();
        if (!pendingHeaderDecors.add(decor)) return;
        decor.getViewTreeObserver().addOnGlobalLayoutListener(new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                if (a.isFinishing() || a.isDestroyed() || !FeatureFlags.isGhostSeen || !FeatureFlags.markChatRead
                        || tryAddHeaderEntry(a)) {
                    pendingHeaderDecors.remove(decor);
                    try { decor.getViewTreeObserver().removeOnGlobalLayoutListener(this); } catch (Throwable ignored) {}
                }
            }
        });
    }

    private static boolean tryAddHeaderEntry(Activity a) {
        int headerId = ps.reso.instaeclipse.utils.ui.ResIds.id(a, "direct_thread_header");
        View header = headerId != 0 ? a.findViewById(headerId) : null;
        if (header == null || !header.isShown()) return false;
        return addThreadMenuEntry(a, false);
    }

    /** Updates the live DM chat's eye button and chat-actions menu entry after a settings change. */
    public static void refreshCurrentActivity() {
        Activity a = UIHookManager.getCurrentActivity();
        if (a == null || a.isFinishing() || a.isDestroyed()) return;
        a.runOnUiThread(() -> {
            try {
                syncThreadMenuIfInChat(a);
                if (a.getWindow() == null) return;
                View decor = a.getWindow().getDecorView();
                if (!FeatureFlags.isGhostSeen || !FeatureFlags.markReadEyeButton) {
                    removeEyeButtons(decor);
                } else if (decor.findViewWithTag(GHOST_BTN_TAG) == null) {
                    int containerId = ps.reso.instaeclipse.utils.ui.ResIds.id(a, "row_thread_composer_buttons_container");
                    View composer = containerId != 0 ? decor.findViewById(containerId) : null;
                    if (composer != null && composer.isShown() && composer.getParent() instanceof ViewGroup parent) {
                        injectIndependentButtonStatic(parent, sModuleSourceDir);
                    } else {
                        int threadId = ps.reso.instaeclipse.utils.ui.ResIds.id(a, "message_thread_container");
                        View thread = threadId != 0 ? decor.findViewById(threadId) : null;
                        if (thread instanceof FrameLayout frame && frame.isShown()) {
                            injectFloatingButtonStatic(frame, sModuleSourceDir);
                        }
                    }
                }
            } catch (Throwable t) {
                ModuleLog.line("(InstaEclipse | GhostMarkRead) ⚠️ refresh: " + t);
            }
        });
    }

    private static void removeEyeButtons(View root) {
        View existing;
        while ((existing = root.findViewWithTag(GHOST_BTN_TAG)) != null) {
            if (!(existing.getParent() instanceof ViewGroup parent)) break;
            existing.setOnClickListener(null);
            parent.removeView(existing);
        }
    }

    private static void scheduleThreadMenuSync(Activity activity) {
        if (activity == null) return;
        if (!FeatureFlags.isGhostSeen || !FeatureFlags.markChatRead) {
            activity.runOnUiThread(() -> ThreadHeaderMenu.remove(activity, THREAD_MENU_KEY));
            return;
        }
        final int[] tries = {0};
        MAIN.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                if (!FeatureFlags.isGhostSeen || !FeatureFlags.markChatRead) {
                    ThreadHeaderMenu.remove(activity, THREAD_MENU_KEY);
                    return;
                }
                if (addThreadMenuEntry(activity, tries[0] >= 4)) return;
                if (++tries[0] < 12) MAIN.postDelayed(this, 300);
            }
        }, 250);
    }

    private static void syncThreadMenuIfInChat(Activity a) {
        if (a == null || a.isFinishing() || a.isDestroyed()) return;
        if (!FeatureFlags.isGhostSeen || !FeatureFlags.markChatRead) {
            ThreadHeaderMenu.remove(a, THREAD_MENU_KEY);
            return;
        }
        int headerId = ps.reso.instaeclipse.utils.ui.ResIds.id(a, "direct_thread_header");
        View header = headerId != 0 ? a.findViewById(headerId) : null;
        if (header != null && header.isShown()) {
            addThreadMenuEntry(a, false);
        }
    }

    private static boolean addThreadMenuEntry(Activity a, boolean allowComposeFallback) {
        if (ThreadHeaderMenu.has(a, THREAD_MENU_KEY)) return true;
        int headerId = ps.reso.instaeclipse.utils.ui.ResIds.id(a, "direct_thread_header");
        View header = headerId != 0 ? a.findViewById(headerId) : null;
        if (header == null && !allowComposeFallback) return false;
        return ThreadHeaderMenu.add(a, THREAD_MENU_KEY,
                I18n.t(a, R.string.ig_thread_menu_mark_read),
                () -> triggerMarkAsRead(a));
    }

    static void triggerMarkAsRead(Activity a) {
        if (a == null || a.getWindow() == null) return;
        triggerSeenLogicStatic(a.getWindow().getDecorView());
    }

    private void injectFloatingButton(FrameLayout frame) {
        injectFloatingButtonStatic(frame, moduleSourceDir);
    }

    private static void injectFloatingButtonStatic(FrameLayout frame, String sourceDir) {
        if (!frame.isAttachedToWindow() || !FeatureFlags.isGhostSeen || !FeatureFlags.markReadEyeButton) return;
        if (frame.getRootView().findViewWithTag(GHOST_BTN_TAG) != null) return;
        Context ctx = frame.getContext();
        boolean dark = (ctx.getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        int rawAccent = ps.reso.instaeclipse.mods.ui.theme.IgThemeEngine.accentOr(dark ? 0xFFFFB1C2 : 0xFF9A3D58);
        int bgColor = dark ? 0xEB1C2126 : 0xF5FFF8F8;
        int accent = ps.reso.instaeclipse.utils.ui.Contrast.ratio(rawAccent, bgColor | 0xFF000000) >= 3.0
                ? rawAccent : (dark ? 0xFFFFB1C2 : 0xFF9A3D58);
        ImageButton ghostBtn = newEyeButtonStatic(ctx, sourceDir, accent);
        ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            bg.setColor(bgColor);
            bg.setStroke(Math.max(1, dpStatic(ctx, 1)), dark ? 0x33FFFFFF : 0x1F000000);
            ghostBtn.setBackground(bg);
        });
        int pad = dpStatic(ctx, 13);
        ghostBtn.setPadding(pad, pad, pad, pad);
        ghostBtn.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        ghostBtn.setElevation(dpStatic(ctx, 4));
        int size = dpStatic(ctx, 48);
        int baseBottom = dpStatic(ctx, 76);
        int bottomInset = 0;
        try {
            android.view.WindowInsets ins = frame.getRootWindowInsets();
            if (ins != null) {
                bottomInset = android.os.Build.VERSION.SDK_INT >= 30
                        ? ins.getInsets(android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.ime()).bottom
                        : ins.getSystemWindowInsetBottom();
            }
        } catch (Throwable ignored) {}
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size, Gravity.BOTTOM | Gravity.END);
        lp.setMarginEnd(dpStatic(ctx, 14));
        lp.bottomMargin = baseBottom + bottomInset;
        ghostBtn.setLayoutParams(lp);
        ghostBtn.setOnApplyWindowInsetsListener((v, insets) -> {
            int b = android.os.Build.VERSION.SDK_INT >= 30
                    ? insets.getInsets(android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.ime()).bottom
                    : insets.getSystemWindowInsetBottom();
            if (v.getLayoutParams() instanceof FrameLayout.LayoutParams flp) {
                flp.bottomMargin = baseBottom + b;
                v.setLayoutParams(flp);
            }
            return insets;
        });
        ghostBtn.setOnClickListener(v -> triggerSeenLogicStatic(frame));
        frame.addView(ghostBtn);
        ghostBtn.requestApplyInsets();
    }

    private static ImageButton newEyeButtonStatic(Context ctx, String sourceDir, int tint) {
        ImageButton ghostBtn = new ImageButton(ctx);
        ghostBtn.setTag(GHOST_BTN_TAG);
        ghostBtn.setContentDescription(I18n.t(ctx, R.string.ig_thread_menu_mark_read));
        boolean dark = (ctx.getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        // The original two-colour eye (outline + blue pupil), drawn in its own colours: no tint.
        int eyeRes = dark ? R.drawable.ic_dm_eye : R.drawable.ic_dm_eye_light;
        // Keep the theme colour remap off the eye so the pupil stays blue.
        ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.markModuleDialogView(ghostBtn);
        Drawable icon = ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(
                () -> I18n.drawable(ctx, eyeRes));
        if (icon == null) {
            try {
                @SuppressLint("UseCompatLoadingForDrawables") Drawable legacy =
                        XModuleResources.createInstance(sourceDir, null).getDrawable(eyeRes, null);
                icon = legacy;
            } catch (Exception ignored) {}
        }
        if (icon != null) {
            Drawable eye = icon;
            ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
                ghostBtn.setImageTintList(null);
                ghostBtn.setImageDrawable(eye);
            });
        } else {
            ghostBtn.setImageResource(android.R.drawable.ic_menu_view);
            ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> ghostBtn.setColorFilter(tint));
        }
        ghostBtn.setBackground(null);
        return ghostBtn;
    }

    private void injectIndependentButton(ViewGroup parent, View originalContainer) {
        injectIndependentButtonStatic(parent, moduleSourceDir);
    }

    private static void injectIndependentButtonStatic(ViewGroup parent, String sourceDir) {
        if (!FeatureFlags.isGhostSeen || !FeatureFlags.markReadEyeButton) return;
        if (parent.findViewWithTag(GHOST_BTN_TAG) != null) return;
        // A floating eye added before this composer row attached is replaced by the inline one.
        View floating = parent.getRootView().findViewWithTag(GHOST_BTN_TAG);
        if (floating != null && floating.getParent() instanceof ViewGroup fp) fp.removeView(floating);

        Context ctx = parent.getContext();
        boolean dark = (ctx.getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        int tint = ps.reso.instaeclipse.mods.ui.theme.IgThemeEngine.accentOr(dark ? 0xFFFFB1C2 : 0xFF9A3D58);
        ImageButton ghostBtn = newEyeButtonStatic(ctx, sourceDir, tint);
        int pad = dpStatic(ctx, 12);
        ghostBtn.setPadding(pad, pad, pad, pad);
        ghostBtn.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);

        int size = dpStatic(ctx, 48);

        // We use FrameLayout params because most Instagram composer parents are FrameLayouts
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size);
        lp.gravity = Gravity.CENTER_VERTICAL | Gravity.START;
        lp.setMarginStart(dpStatic(ctx, 4));

        ghostBtn.setLayoutParams(lp);
        ghostBtn.setOnClickListener(v -> triggerSeenLogicStatic(parent));

        parent.post(() -> {
            // The container may have been re-inflated or detached while posted, and it
            // can have fewer than 3 children on some IG versions: clamp instead of
            // throwing IndexOutOfBoundsException on the main thread.
            if (!FeatureFlags.isGhostSeen || !FeatureFlags.markReadEyeButton) return;
            if (!parent.isAttachedToWindow() || parent.findViewWithTag(GHOST_BTN_TAG) != null) return;
            parent.addView(ghostBtn, Math.min(3, parent.getChildCount()));
        });
    }

    private static void triggerSeenLogicStatic(View view) {
        try {
            Context ctx = view.getContext();
            View root = view.getRootView();

            // The chat is already read on this phone, so Instagram may not call the seen
            // sender again on scroll: send the held-back "Seen" for it directly.
            GhostDMSeenHook.sendHeldBackSeen(ps.reso.instaeclipse.utils.ghost.CurrentThreadTracker.currentThreadId());

            // Short tap feel, like the old eye button.
            ps.reso.instaeclipse.mods.ui.utils.VibrationUtil.vibrate(ctx);

            int listId = ps.reso.instaeclipse.utils.ui.ResIds.id(ctx, "message_list");
            View messageList = listId == 0 ? null : root.findViewById(listId);
            if (messageList instanceof ViewGroup group && messageList.isShown()) {
                // scrollBy with a large value is capped synchronously by RecyclerView's
                // LayoutManager to the actual bottom
                group.scrollBy(0, 100_000);

                // Let seen through for this scroll only; the user's setting is never written.
                ps.reso.instaeclipse.utils.ghost.GhostSeenBypass.Window window =
                        ps.reso.instaeclipse.utils.ghost.GhostSeenBypass.begin();
                try {
                    group.scrollBy(0, -200);
                } catch (RuntimeException e) {
                    window.close();
                    throw e;
                }

                view.postDelayed(() -> {
                    try {
                        group.scrollBy(0, 200);
                    } finally {
                        window.close();
                    }
                }, 300);
            } else {
                // 459+: the messages are a Compose list, which has no scrollBy. A few quick
                // upward flings bring the newest message into view.
                int lazyId = ps.reso.instaeclipse.utils.ui.ResIds.id(ctx, "direct_thread_lazy_column_host");
                View lazy = lazyId == 0 ? null : root.findViewById(lazyId);
                if (lazy != null) flingToLatest(lazy, 6);
            }
            ps.reso.instaeclipse.utils.toast.IeToast.makeText(ctx, I18n.t(ctx, R.string.ig_toast_seen_sent), Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            ModuleLog.line("(InstaEclipse): mark as read failed: " + e);
        }
    }

    /**
     * Sends up to {@code times} fast upward swipes to the list, 150 ms apart, each only while the
     * list can still scroll towards the newest message: a swipe up at the bottom would turn on
     * disappearing messages in this chat.
     */
    static void flingToLatest(View host, int times) {
        View list = host instanceof ViewGroup g && g.getChildCount() > 0 ? g.getChildAt(0) : host;
        if (times <= 0 || !list.isAttachedToWindow() || list.getHeight() <= 0) return;
        if (!list.canScrollVertically(1)) return;
        float x = list.getWidth() * 0.5f;
        float fromY = list.getHeight() * 0.7f;
        float toY = list.getHeight() * 0.3f;
        long down = android.os.SystemClock.uptimeMillis();
        int steps = 5;
        dispatch(list, down, down, android.view.MotionEvent.ACTION_DOWN, x, fromY);
        for (int i = 1; i <= steps; i++) {
            dispatch(list, down, down + i * 8L, android.view.MotionEvent.ACTION_MOVE, x, fromY + (toY - fromY) * i / steps);
        }
        dispatch(list, down, down + steps * 8L, android.view.MotionEvent.ACTION_UP, x, toY);
        host.postDelayed(() -> flingToLatest(host, times - 1), 150);
    }

    private static void dispatch(View v, long down, long at, int action, float x, float y) {
        android.view.MotionEvent e = android.view.MotionEvent.obtain(down, at, action, x, y, 0);
        e.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
        v.dispatchTouchEvent(e);
        e.recycle();
    }

    private static int dpStatic(Context ctx, int v) {
        return (int) (v * ctx.getResources().getDisplayMetrics().density);
    }
}