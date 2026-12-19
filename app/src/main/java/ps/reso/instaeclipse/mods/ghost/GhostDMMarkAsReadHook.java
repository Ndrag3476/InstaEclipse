package ps.reso.instaeclipse.mods.ghost;

import android.annotation.SuppressLint;
import android.content.Context;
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
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.ModuleLog;

public class GhostDMMarkAsReadHook {

    private static final String GHOST_BTN_TAG = "ie_ghost_seen_btn";
    private final String moduleSourceDir;

    public GhostDMMarkAsReadHook(String moduleSourceDir) {
        this.moduleSourceDir = moduleSourceDir;
    }

    // Cached once on first use - resource IDs are constant for a given app install.
    private static volatile int sCachedContainerId = 0;
    private static volatile int sCachedThreadContainerId = 0;

    public void install(ClassLoader classLoader) {
        // Open-thread id for replaying the held-back "Seen" (GhostDMSeenHook.sendHeldBackSeen).
        ps.reso.instaeclipse.utils.ghost.CurrentThreadTracker.install(classLoader);
        try {
            XposedHelpers.findAndHookMethod(View.class, "onAttachedToWindow", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                    // Bail immediately if the feature is off - this hook fires for every
                    // view attachment in the entire app, so the fast path must be trivial.
                    if (!FeatureFlags.isGhostSeen) return;

                    View view = (View) param.thisObject;

                    // Cached, including "not found" (a miss used to be looked up on every attach).
                    sCachedContainerId = ps.reso.instaeclipse.utils.ui.ResIds.id(view.getContext(), "row_thread_composer_buttons_container");
                    sCachedThreadContainerId = ps.reso.instaeclipse.utils.ui.ResIds.id(view.getContext(), "message_thread_container");

                    int id = view.getId();
                    if (id == 0 || id == View.NO_ID) return;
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

    private void injectFloatingButton(FrameLayout frame) {
        if (!frame.isAttachedToWindow() || !FeatureFlags.isGhostSeen) return;
        if (frame.getRootView().findViewWithTag(GHOST_BTN_TAG) != null) return;
        Context ctx = frame.getContext();
        ImageButton ghostBtn = newEyeButton(ctx);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        bg.setColor(0x99000000);
        ghostBtn.setBackground(bg);
        int pad = dp(ctx, 8);
        ghostBtn.setPadding(pad, pad, pad, pad);
        ghostBtn.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        ghostBtn.setColorFilter(Color.WHITE);
        int size = dp(ctx, 40);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size, Gravity.BOTTOM | Gravity.END);
        lp.setMargins(0, 0, dp(ctx, 12), dp(ctx, 96));
        ghostBtn.setLayoutParams(lp);
        ghostBtn.setOnClickListener(v -> triggerSeenLogic(frame));
        frame.addView(ghostBtn);
    }

    private ImageButton newEyeButton(Context ctx) {
        ImageButton ghostBtn = new ImageButton(ctx);
        ghostBtn.setTag(GHOST_BTN_TAG);
        ghostBtn.setContentDescription(I18n.t(ctx, R.string.ig_toast_seen_sent));
        try {
            @SuppressLint("UseCompatLoadingForDrawables") Drawable icon = XModuleResources.createInstance(moduleSourceDir, null)
                    .getDrawable(R.drawable.ic_eye, null);
            ghostBtn.setImageDrawable(icon);
        } catch (Exception e) {
            ghostBtn.setImageResource(android.R.drawable.ic_menu_view);
            ghostBtn.setColorFilter(Color.WHITE);
        }
        ghostBtn.setBackground(null);
        return ghostBtn;
    }

    private void injectIndependentButton(ViewGroup parent, View originalContainer) {
        if (parent.findViewWithTag(GHOST_BTN_TAG) != null) return;
        // A floating eye added before this composer row attached is replaced by the inline one.
        View floating = parent.getRootView().findViewWithTag(GHOST_BTN_TAG);
        if (floating != null && floating.getParent() instanceof ViewGroup fp) fp.removeView(floating);

        Context ctx = parent.getContext();
        ImageButton ghostBtn = newEyeButton(ctx);

        int size = dp(ctx, 35);

        // We use FrameLayout params because most Instagram composer parents are FrameLayouts
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size);

        // POSITION: Left side, slightly elevated so it doesn't block the text input or mic
        lp.gravity = Gravity.CENTER_VERTICAL | Gravity.START;
        lp.setMargins(dp(ctx, 5), 25, 0, 0);

        ghostBtn.setLayoutParams(lp);
        ghostBtn.setOnClickListener(v -> triggerSeenLogic(parent));

        parent.post(() -> {
            // The container may have been re-inflated or detached while posted, and it
            // can have fewer than 3 children on some IG versions: clamp instead of
            // throwing IndexOutOfBoundsException on the main thread.
            if (!parent.isAttachedToWindow() || parent.findViewWithTag(GHOST_BTN_TAG) != null) return;
            parent.addView(ghostBtn, Math.min(3, parent.getChildCount()));
        });
    }

    private void triggerSeenLogic(View view) {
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

    private int dp(Context ctx, int v) {
        return (int) (v * ctx.getResources().getDisplayMetrics().density);
    }
}