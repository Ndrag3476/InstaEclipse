package ps.reso.instaeclipse.mods.feed;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.view.View;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

import ps.reso.instaeclipse.xposedcompat.XC_MethodHook;
import ps.reso.instaeclipse.xposedcompat.XposedBridge;
import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.utils.dialog.IeDialog;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Ask before refreshing the feed (#278): pulling Home, Explore or Reels down past the refresh
 * point asks "Refresh the feed?" first.
 *
 * <p>Home and Explore refresh through RefreshableNestedScrollingParent (a named class). Its
 * setListener(listener) stores the one-method listener it calls when a pull passes the refresh
 * point; that stored listener is wrapped when a pull starts. On the home feed (source
 * "main_feed_fragment_pull_to_refresh", or the container holding the story tray) and on Explore
 * (inside layout_recyclerview_parent_container with the explore_action_bar), the call is held
 * behind the dialog: Refresh runs it, Cancel ends the spinner with setRefreshing(false). Other
 * lists using the same container refresh as before.
 *
 * <p>Reels refresh through ClipsSwipeRefreshLayout (named, an androidx SwipeRefreshLayout): its
 * setOnRefreshListener listener is wrapped the same way when a touch or nested pull starts, and
 * only asks when the user touched it in the last few seconds (a refresh Instagram starts by
 * itself goes through).
 */
public final class FeedRefreshConfirmHook {

    private static final String TAG = "(InstaEclipse | RefreshConfirm) ";
    private static final String CONTAINER = "com.instagram.ui.widget.refresh.RefreshableNestedScrollingParent";
    private static final String CLIPS_REFRESH = "instagram.features.clips.viewer.ui.ClipsSwipeRefreshLayout";
    private static final String HOME_SOURCE = "main_feed_fragment_pull_to_refresh";

    private static int trayId = -1;
    private static int exploreParentId = -1;
    private static int exploreBarId = -1;
    /** RefreshableNestedScrollingParent's source identifier (setSourceIdentifier), if found. */
    private static volatile java.lang.reflect.Field sourceField;
    private static final java.util.Map<View, Long> clipsTouch =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private static volatile boolean askPending;

    private FeedRefreshConfirmHook() {}

    public static void install(ClassLoader cl) {
        installContainer(cl);
        installClips(cl);
    }

    private static void installContainer(ClassLoader cl) {
        try {
            Class<?> container = cl.loadClass(CONTAINER);
            Method set = null;
            for (Method m : ps.reso.instaeclipse.utils.core.SafeReflect.methods(container)) {
                if (m.getName().equals("setListener") && m.getParameterCount() == 1
                        && m.getParameterTypes()[0].isInterface() && ps.reso.instaeclipse.utils.core.SafeReflect.methods(m.getParameterTypes()[0]).length == 1) {
                    set = m;
                }
            }
            if (set == null) {
                ModuleLog.line(TAG + "❌ setListener not found");
                FeatureStatusTracker.setMissing("ConfirmFeedRefresh");
                return;
            }
            final Method setRefreshing = container.getMethod("setRefreshing", boolean.class);
            // setListener is a one-line setter that compiled callers inline, so the stored listener
            // is wrapped instead, when Android starts a pull (onNestedScrollAccepted: a framework
            // callback, always a real call).
            final Class<?> type = set.getParameterTypes()[0];
            java.lang.reflect.Field field = null;
            for (java.lang.reflect.Field f : ps.reso.instaeclipse.utils.core.SafeReflect.fields(container)) if (f.getType() == type) field = f;
            if (field == null) {
                ModuleLog.line(TAG + "❌ listener field not found");
                FeatureStatusTracker.setMissing("ConfirmFeedRefresh");
                return;
            }
            field.setAccessible(true);
            final java.lang.reflect.Field listenerField = field;
            for (java.lang.reflect.Field f : ps.reso.instaeclipse.utils.core.SafeReflect.fields(container)) {
                if (f.getType() == String.class && !java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                    f.setAccessible(true);
                    sourceField = f;
                    break;
                }
            }
            XposedBridge.hookMethod(container.getMethod("onNestedScrollAccepted", View.class, View.class, int.class), new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                    try {
                        View view = (View) param.thisObject;
                        Object listener = listenerField.get(view);
                        if (listener == null || Proxy.isProxyClass(listener.getClass())) return;
                        listenerField.set(view, wrap(type, listener, view, setRefreshing, false));
                    } catch (Throwable ignored) {}
                }
            });
            FeatureStatusTracker.setHooked("ConfirmFeedRefresh");
            ModuleLog.line(TAG + "✅ hooked " + CONTAINER);
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ " + t);
        }
    }

    /** Reels: the SwipeRefreshLayout listener, wrapped when a pull may start. */
    private static void installClips(ClassLoader cl) {
        try {
            Class<?> clips = cl.loadClass(CLIPS_REFRESH);
            Method setListener = null;
            for (Method m : clips.getMethods()) {
                if (m.getName().equals("setOnRefreshListener") && m.getParameterCount() == 1
                        && m.getParameterTypes()[0].isInterface()) setListener = m;
            }
            if (setListener == null) {
                ModuleLog.line(TAG + "⚠️ Reels: setOnRefreshListener not found");
                return;
            }
            final Class<?> type = setListener.getParameterTypes()[0];
            java.lang.reflect.Field field = null;
            for (Class<?> c = clips; c != null && field == null; c = c.getSuperclass()) {
                for (java.lang.reflect.Field f : c.getDeclaredFields()) if (f.getType() == type) field = f;
            }
            if (field == null) {
                ModuleLog.line(TAG + "⚠️ Reels: listener field not found");
                return;
            }
            field.setAccessible(true);
            final java.lang.reflect.Field listenerField = field;
            final Method setRefreshing = clips.getMethod("setRefreshing", boolean.class);
            XC_MethodHook wrapper = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                    try {
                        View view = (View) param.thisObject;
                        clipsTouch.put(view, android.os.SystemClock.uptimeMillis());
                        Object listener = listenerField.get(view);
                        if (listener == null || Proxy.isProxyClass(listener.getClass())) return;
                        listenerField.set(view, wrap(type, listener, view, setRefreshing, true));
                    } catch (Throwable ignored) {}
                }
            };
            XposedBridge.hookMethod(clips.getDeclaredMethod("onInterceptTouchEvent", android.view.MotionEvent.class), wrapper);
            XposedBridge.hookMethod(clips.getDeclaredMethod("onNestedScrollAccepted", View.class, View.class, int.class), wrapper);
            ModuleLog.line(TAG + "✅ hooked " + CLIPS_REFRESH);
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ Reels: " + t);
        }
    }

    /** The listener, behind the dialog on Home, Explore and Reels. */
    private static Object wrap(Class<?> type, Object listener, View view, Method setRefreshing, boolean reels) {
        return Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
            if (method.getDeclaringClass() == Object.class) {
                if (method.getName().equals("equals")) return proxy == args[0];
                if (method.getName().equals("hashCode")) return System.identityHashCode(proxy);
                return "IeRefreshConfirm";
            }
            if (FeatureFlags.confirmFeedRefresh && (reels ? touchedRecently(view) : isHomeFeed(view) || isExplore(view))) {
                ask(view, () -> invoke(method, listener, args), () -> {
                    try { setRefreshing.invoke(view, false); } catch (Throwable ignored) {}
                });
                return null;
            }
            return invoke(method, listener, args);
        });
    }

    private static Object invoke(Method m, Object target, Object[] args) {
        try {
            return m.invoke(target, args);
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ refresh: " + t);
            return null;
        }
    }

    private static boolean touchedRecently(View view) {
        Long t = clipsTouch.get(view);
        return t != null && android.os.SystemClock.uptimeMillis() - t < 5000;
    }

    /**
     * The home feed's container: Instagram tags it "main_feed_fragment_pull_to_refresh", and it
     * holds the story tray; other lists using the class don't.
     */
    @SuppressLint("DiscouragedApi")
    public static boolean isHomeFeed(View container) {
        java.lang.reflect.Field f = sourceField;
        if (f != null) {
            try {
                if (HOME_SOURCE.equals(f.get(container))) return true;
            } catch (Throwable ignored) {}
        }
        if (trayId == -1) {
            trayId = container.getResources().getIdentifier("reels_tray_container", "id", container.getContext().getPackageName());
        }
        return trayId != 0 && container.findViewById(trayId) != null;
    }

    /** Explore: the container sits in layout_recyclerview_parent_container next to explore_action_bar. */
    @SuppressLint("DiscouragedApi")
    public static boolean isExplore(View container) {
        if (exploreParentId == -1) {
            String pkg = container.getContext().getPackageName();
            exploreParentId = container.getResources().getIdentifier("layout_recyclerview_parent_container", "id", pkg);
            exploreBarId = container.getResources().getIdentifier("explore_action_bar", "id", pkg);
        }
        if (exploreParentId == 0 || exploreBarId == 0) return false;
        for (View v = container; v != null; v = v.getParent() instanceof View p ? p : null) {
            if (v.getId() == exploreParentId) return v.findViewById(exploreBarId) != null;
        }
        return container.findViewById(exploreBarId) != null;
    }

    private static void ask(View view, Runnable refresh, Runnable cancel) {
        boolean alreadyPending;
        synchronized (FeedRefreshConfirmHook.class) {
            alreadyPending = askPending;
            if (!alreadyPending) askPending = true;
        }
        if (alreadyPending) { cancel.run(); return; } // one dialog at a time; end this spinner
        Context ctx = view.getContext();
        for (Context c = ctx; c instanceof android.content.ContextWrapper w; c = w.getBaseContext()) {
            if (c instanceof Activity) { ctx = c; break; }
        }
        try {
            // Anything but Refresh (Cancel, ✕, back, a tap outside) ends the spinner.
            final boolean[] refreshed = {false};
            IeDialog dlg = new IeDialog(ctx).title(I18n.t(ctx, R.string.ig_confirm_refresh_question))
                    .onDismiss(() -> {
                        askPending = false;
                        if (!refreshed[0]) cancel.run();
                    });
            dlg.secondary(ctx.getString(android.R.string.cancel), null);
            dlg.primary(I18n.t(ctx, R.string.ig_confirm_refresh_action), () -> {
                refreshed[0] = true;
                refresh.run();
            });
            dlg.show();
        } catch (Throwable t) {
            askPending = false;
            ModuleLog.line(TAG + "⚠️ dialog: " + t);
            refresh.run();
        }
    }
}
