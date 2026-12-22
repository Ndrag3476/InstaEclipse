package ps.reso.instaeclipse.utils.toast;

import android.app.ActivityManager;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.Xposed.Module;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * The module's toast: a rounded card in the IeDialog palette (dark / light) with the InstaEclipse
 * mark on the left, faded and slid up as it appears. Drop-in for Toast.makeText(…).show(), safe
 * to call from any thread and from both Instagram's process and the companion app.
 */
public final class IeToast {

    private final Context ctx;
    private final CharSequence text;
    private final int duration;

    private IeToast(Context ctx, CharSequence text, int duration) {
        this.ctx = ctx;
        this.text = text;
        this.duration = duration;
    }

    public static IeToast makeText(Context ctx, CharSequence text, int duration) {
        return new IeToast(ctx, text, duration);
    }

    private CharSequence actionText;
    private Runnable action;
    private Runnable onDismiss;
    private long actionTimeoutMs;

    /**
     * A card with a button (e.g. "Restart") that stays on the current screen until the button or
     * the card is tapped. Needs a screen of this process; without one nothing is shown.
     */
    public static IeToast withAction(Context ctx, CharSequence text, CharSequence actionText,
                                     Runnable action, Runnable onDismiss) {
        return withAction(ctx, text, actionText, action, onDismiss, 0);
    }

    /** Same as {@link #withAction}, auto-dismissing after {@code timeoutMs} when positive. */
    public static IeToast withAction(Context ctx, CharSequence text, CharSequence actionText,
                                     Runnable action, Runnable onDismiss, long timeoutMs) {
        IeToast t = new IeToast(ctx, text, Toast.LENGTH_LONG);
        t.actionText = actionText;
        t.action = action;
        t.onDismiss = onDismiss;
        t.actionTimeoutMs = timeoutMs;
        return t;
    }

    /** Removes a card with a button shown by {@link #withAction} from the screen, if it is there. */
    public static void hideAction(android.app.Activity screen) {
        try {
            android.view.ViewGroup decor = (android.view.ViewGroup) screen.getWindow().getDecorView();
            android.view.View old = decor.findViewWithTag(ACTION_TAG);
            if (old != null) decor.removeView(old);
        } catch (Throwable ignored) {}
    }

    public static IeToast makeText(Context ctx, int resId, int duration) {
        CharSequence t;
        try { t = ctx.getText(resId); } catch (Throwable e) { t = ""; }
        return new IeToast(ctx, t, duration);
    }

    /** Toasts sent by the companion app, shown here in Instagram's process (see {@link #relayFromCompanion}). */
    public static final String ACTION_RELAY = "ps.reso.instaeclipse.ACTION_TOAST";
    public static final String EXTRA_TEXT = "text";
    public static final String EXTRA_LONG = "long";

    /**
     * Companion side: a toast from the companion's background service can only be a plain grey
     * one on Android 11+. Instagram is usually what is on screen, so each trusted Instagram (the
     * official app or an approved clone) is asked to show the InstaEclipse toast instead; if none
     * answers (closed, in the background, older build) the companion shows its own as before.
     */
    public static void relayFromCompanion(Context ctx, CharSequence text, int duration) {
        if (ctx == null || text == null || text.length() == 0) return;
        Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        relay(app, text, duration, ps.reso.instaeclipse.utils.core.CommonUtils.SUPPORTED_PACKAGES.iterator());
    }

    private static void relay(Context app, CharSequence text, int duration, java.util.Iterator<String> hosts) {
        while (hosts.hasNext()) {
            String host = hosts.next();
            try {
                if (!ps.reso.instaeclipse.utils.ipc.CompanionBridge.isTrustedHost(app, host)) continue;
                android.content.Intent relay = new android.content.Intent(ACTION_RELAY).setPackage(host)
                        .putExtra(EXTRA_TEXT, text.toString())
                        .putExtra(EXTRA_LONG, duration == Toast.LENGTH_LONG);
                app.sendOrderedBroadcast(relay, null, new android.content.BroadcastReceiver() {
                    @Override public void onReceive(Context c, android.content.Intent i) {
                        if (getResultCode() != 1) relay(app, text, duration, hosts);
                    }
                }, new Handler(Looper.getMainLooper()), 0, null, null);
                return;
            } catch (Throwable ignored) {}
        }
        makeText(app, text, duration).show();
    }

    public void show() {
        if (ctx == null || text == null || text.length() == 0) return;
        Runnable r = () -> {
            try {
                android.app.Activity screen = screen(ctx);
                if (action != null) { if (screen != null) showOn(screen); return; }
                if (screen != null) showOn(screen);
                else if (inForeground()) showNow();
                else Toast.makeText(ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx,
                        text, duration).show();
            } catch (Throwable t) {
                ModuleLog.line("(InstaEclipse | Toast) fallback: " + t);
                try { Toast.makeText(ctx, text, duration).show(); } catch (Throwable ignored) {}
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) r.run();
        else new Handler(Looper.getMainLooper()).post(r);
    }

    private void showNow() {
        Context app = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        float d = app.getResources().getDisplayMetrics().density;
        boolean dark = (app.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        if ("ps.reso.instaeclipse".equals(app.getPackageName())) {
            // The companion lets the user override System/Light/Dark; follow that theme.
            dark = ps.reso.instaeclipse.ui.glass.Appearance.isNight(app);
        }
        int bg = dark ? 0xF21C2126 : 0xF7FFF8F8;
        int fg = dark ? 0xFFF5F5F5 : 0xFF111111;
        int stroke = dark ? 0x26FFFFFF : 0x1A000000;
        int accent = ps.reso.instaeclipse.mods.ui.theme.IgThemeEngine.accentOr(dark ? 0xFFB72A55 : 0xFF9A3D58);
        if (!"ps.reso.instaeclipse".equals(app.getPackageName())
                && ps.reso.instaeclipse.mods.ui.theme.ModuleUiColors.fullPalette() != null) {
            // Inside Instagram with a custom theme on: the theme's colours (ModuleUiColors).
            ps.reso.instaeclipse.mods.ui.theme.ModuleUiColors ui =
                    ps.reso.instaeclipse.mods.ui.theme.ModuleUiColors.of(dark);
            bg = (0xF2000000 | (ui.bg & 0x00FFFFFF));
            fg = ui.text;
            stroke = ui.line;
            accent = ui.accent;
        }

        LinearLayout card = card(app, d, bg, fg, stroke, accent);

        // A little room so the elevation shadow isn't clipped by the toast window.
        LinearLayout root = new LinearLayout(app);
        int m = (int) (8 * d);
        root.setPadding(m, m, m, m);
        root.addView(card);

        Toast toast = new Toast(app);
        toast.setView(root);
        toast.setDuration(duration == Toast.LENGTH_LONG ? Toast.LENGTH_LONG : Toast.LENGTH_SHORT);
        toast.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, 0, (int) (96 * d));
        card.setAlpha(0f);
        card.setTranslationY(14 * d);
        toast.show();
        // Animate only once the toast window is attached, otherwise the
        // animation runs on a detached view and the card can stick at alpha 0.
        card.animate().alpha(1f).translationY(0f).setDuration(220).start();
    }

    /**
     * Android 11+ silently drops custom-view toasts from a process that isn't in the foreground
     * (e.g. the companion app's DownloadSaveService while Instagram is on screen), so those get a
     * plain text toast instead.
     */
    public static boolean inForeground() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return true;
        try {
            ActivityManager.RunningAppProcessInfo info = new ActivityManager.RunningAppProcessInfo();
            ActivityManager.getMyMemoryState(info);
            return info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
        } catch (Throwable t) {
            return true;
        }
    }

    /** Module drawable: from our own APK inside Instagram, from resources in the companion app. */
    private static Drawable moduleDrawable(Context c, int res) {
        try {
            if ("ps.reso.instaeclipse".equals(c.getPackageName())) return c.getDrawable(res);
            if (Module.moduleSourceDir == null) return null;
            return ps.reso.instaeclipse.compat.XModuleResources.createInstance(Module.moduleSourceDir, null)
                    .getDrawable(res, null);
        } catch (Throwable t) {
            return null;
        }
    }

    /** The rounded card with the InstaEclipse mark, in the given colours. */
    private LinearLayout card(Context app, float d, int bg, int fg, int stroke, int accent) {
        return ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.withBypass(() -> {
        LinearLayout card = new LinearLayout(app);
        ps.reso.instaeclipse.mods.ui.theme.IgColorRemapEngine.markModuleDialogView(card);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPaddingRelative((int) (12 * d), (int) (10 * d), (int) (18 * d), (int) (10 * d));
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(bg);
        shape.setCornerRadius(22 * d);
        shape.setStroke(Math.max(1, (int) d), stroke);
        card.setBackground(shape);
        card.setElevation(6 * d);

        // Accent badge with the InstaEclipse mark.
        int onAccent = ps.reso.instaeclipse.utils.ui.Contrast.on(accent);
        ImageView mark = new ImageView(app);
        GradientDrawable badge = new GradientDrawable();
        badge.setShape(GradientDrawable.OVAL);
        badge.setColor(accent);
        mark.setBackground(badge);
        Drawable logo = moduleDrawable(app, R.drawable.ic_logo);
        if (logo != null) {
            logo = logo.mutate();
            logo.setTint(onAccent);
            mark.setImageDrawable(logo);
        }
        int pad = (int) (5 * d);
        mark.setPadding(pad, pad, pad, pad);
        int size = (int) (28 * d);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(size, size);
        mlp.setMarginEnd((int) (10 * d));
        card.addView(mark, mlp);

        TextView tv = new TextView(app);
        tv.setText(text);
        tv.setTextColor(fg);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tv.setMaxLines(4);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setMaxWidth((int) (app.getResources().getDisplayMetrics().widthPixels * 0.78f));
        card.addView(tv);
        if (action != null) {
            tv.setMaxLines(3);
            tv.setMaxWidth((int) (app.getResources().getDisplayMetrics().widthPixels * 0.55f));
            TextView button = new TextView(app);
            button.setText(actionText);
            button.setTextColor(onAccent);
            button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            button.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            button.setSingleLine(true);
            button.setGravity(Gravity.CENTER);
            button.setMinHeight((int) (40 * d));
            int bh = (int) (14 * d), bv = (int) (8 * d);
            button.setPadding(bh, bv, bh, bv);
            GradientDrawable pill = new GradientDrawable();
            pill.setColor(accent);
            pill.setCornerRadius(20 * d);
            button.setBackground(pill);
            button.setContentDescription(actionText);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            blp.setMarginStart((int) (12 * d));
            card.addView(button, blp);
            card.setPaddingRelative((int) (12 * d), (int) (8 * d), (int) (8 * d), (int) (8 * d));
        }
        return card;
        });
    }

    private static final String TAG = "ps.reso.instaeclipse.toast";
    private static final String ACTION_TAG = "ps.reso.instaeclipse.toast.action";

    /**
     * Shows the card inside the current screen's window: no toast window, so Android never drops
     * or greys it, and it sits above the navigation bar and keyboard. Tap to dismiss; it reads out
     * with TalkBack, and only fades when animations are on.
     */
    private void showOn(android.app.Activity screen) {
        Context app = screen;
        float d = app.getResources().getDisplayMetrics().density;
        boolean dark = (app.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        if ("ps.reso.instaeclipse".equals(app.getPackageName())) {
            // The companion lets the user override System/Light/Dark; follow that theme.
            dark = ps.reso.instaeclipse.ui.glass.Appearance.isNight(app);
        }
        int bg = dark ? 0xF21C2126 : 0xF7FFF8F8;
        int fg = dark ? 0xFFF5F5F5 : 0xFF111111;
        int stroke = dark ? 0x26FFFFFF : 0x1A000000;
        int accent = ps.reso.instaeclipse.mods.ui.theme.IgThemeEngine.accentOr(dark ? 0xFFB72A55 : 0xFF9A3D58);
        if (!"ps.reso.instaeclipse".equals(app.getPackageName())
                && ps.reso.instaeclipse.mods.ui.theme.ModuleUiColors.fullPalette() != null) {
            // Inside Instagram with a custom theme on: the theme's colours (ModuleUiColors).
            ps.reso.instaeclipse.mods.ui.theme.ModuleUiColors ui =
                    ps.reso.instaeclipse.mods.ui.theme.ModuleUiColors.of(dark);
            bg = (0xF2000000 | (ui.bg & 0x00FFFFFF));
            fg = ui.text;
            stroke = ui.line;
            accent = ui.accent;
        }

        android.view.ViewGroup decor = (android.view.ViewGroup) screen.getWindow().getDecorView();
        String tag = action != null ? ACTION_TAG : TAG;
        android.view.View old = decor.findViewWithTag(tag);
        if (old != null) decor.removeView(old);
        LinearLayout card = card(app, d, bg, fg, stroke, accent);
        card.setTag(tag);
        card.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        String otherTag = action != null ? TAG : ACTION_TAG;
        android.view.View other = decor.findViewWithTag(otherTag);
        int stackOffset = (other != null && other.getParent() != null)
                ? Math.max((int) (68 * d), other.getHeight() + (int) (10 * d)) : 0;
        lp.bottomMargin = bottomInset(decor) + (int) (88 * d) + stackOffset;
        lp.leftMargin = lp.rightMargin = (int) (16 * d);
        decor.addView(card, lp);
        boolean motion = android.animation.ValueAnimator.areAnimatorsEnabled();
        if (motion) {
            card.setAlpha(0f);
            card.setTranslationY(14 * d);
            card.animate().alpha(1f).translationY(0f).setDuration(220).start();
        }
        card.announceForAccessibility(text);
        Runnable gone = () -> {
            if (card.getParent() == null) return;
            if (motion) card.animate().alpha(0f).translationY(14 * d).setDuration(180)
                    .withEndAction(() -> decor.removeView(card)).start();
            else decor.removeView(card);
        };
        if (action != null) {
            // Stays until the user answers (or optional timeout expires): the button runs the
            // action, a tap on the card dismisses.
            android.view.View button = card.getChildAt(card.getChildCount() - 1);
            Runnable act = action, dismissed = onDismiss;
            boolean[] finished = {false};
            Runnable finishDismiss = () -> {
                if (finished[0]) return;
                finished[0] = true;
                gone.run();
                if (dismissed != null) dismissed.run();
            };
            button.setOnClickListener(v -> {
                if (finished[0]) return;
                finished[0] = true;
                card.removeCallbacks(finishDismiss);
                decor.removeView(card);
                act.run();
            });
            card.setOnClickListener(v -> {
                card.removeCallbacks(finishDismiss);
                finishDismiss.run();
            });
            if (actionTimeoutMs > 0) card.postDelayed(finishDismiss, actionTimeoutMs);
            return;
        }
        card.setOnClickListener(v -> gone.run());
        card.postDelayed(gone, duration == Toast.LENGTH_LONG ? 4000 : 2500);
    }

    /** Navigation bar or keyboard, whichever is taller. */
    private static int bottomInset(android.view.View decor) {
        try {
            android.view.WindowInsets insets = decor.getRootWindowInsets();
            if (insets == null) return 0;
            if (Build.VERSION.SDK_INT >= 30) {
                return insets.getInsets(android.view.WindowInsets.Type.systemBars()
                        | android.view.WindowInsets.Type.ime()).bottom;
            }
            return insets.getSystemWindowInsetBottom();
        } catch (Throwable t) {
            return 0;
        }
    }

    /** The screen to draw on: the given activity, else the resumed one of this process. */
    private static android.app.Activity screen(Context ctx) {
        Context c = ctx;
        while (c instanceof android.content.ContextWrapper) {
            if (c instanceof android.app.Activity) {
                android.app.Activity a = (android.app.Activity) c;
                if (usable(a)) return a;
                break;
            }
            c = ((android.content.ContextWrapper) c).getBaseContext();
        }
        try {
            Class<?> thread = Class.forName("android.app.ActivityThread");
            Object current = thread.getMethod("currentActivityThread").invoke(null);
            java.lang.reflect.Field field = thread.getDeclaredField("mActivities");
            field.setAccessible(true);
            Object map = field.get(current);
            if (!(map instanceof java.util.Map)) return null;
            for (Object record : ((java.util.Map<?, ?>) map).values()) {
                java.lang.reflect.Field paused = record.getClass().getDeclaredField("paused");
                paused.setAccessible(true);
                if (paused.getBoolean(record)) continue;
                java.lang.reflect.Field field2 = record.getClass().getDeclaredField("activity");
                field2.setAccessible(true);
                android.app.Activity a = (android.app.Activity) field2.get(record);
                if (a != null && usable(a)) return a;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static boolean usable(android.app.Activity a) {
        return !a.isFinishing() && !a.isDestroyed() && a.getWindow() != null
                && a.getWindow().getDecorView().getWindowToken() != null;
    }
}
