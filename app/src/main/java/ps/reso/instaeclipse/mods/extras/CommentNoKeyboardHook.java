package ps.reso.instaeclipse.mods.extras;

import android.content.Context;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.TextView;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.WeakHashMap;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.utils.feature.FeatureCatalog;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Open comments without the keyboard: opening the comments sheet leaves the comment box
 * unfocused; tapping the box still brings up the keyboard.
 *
 * <p>Idea from MyInsta (CommentComposer): the comment box is Instagram's EditText with the
 * resource id {@code layout_comment_thread_edittext_multiline} (also in IG 459). Only Android
 * framework methods are hooked, so nothing has to be found in Instagram's code:
 * <ul>
 *   <li>{@code TextView.onFocusChanged}: the box taking focus by itself while the sheet opens
 *       loses it again, and the keyboard is hidden;</li>
 *   <li>{@code InputMethodManager.showSoftInput}: a keyboard request for the box while it opens
 *       is refused.</li>
 * </ul>
 * "While it opens" is the first second after the box is first seen (reset when it leaves the
 * screen), so Reply and later focus requests still open the keyboard. A tap on the box is always
 * let through: the box's own TextView.onTouchEvent is then on the call stack.
 */
public final class CommentNoKeyboardHook {

    public static final String KEY = "comments_without_keyboard";
    private static final String TAG = "(InstaEclipse | CommentNoKeyboard) ";
    private static final String[] FIELDS = {"layout_comment_thread_edittext_multiline", "layout_comment_thread_edittext"};
    private static final long OPENING_MS = 1000;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Map<View, Long> FIRST_SEEN = new WeakHashMap<>();
    private static final Map<Integer, Boolean> ID_IS_FIELD = new java.util.concurrent.ConcurrentHashMap<>();

    public void install() {
        int hooked = 0;
        try {
            Method focus = TextView.class.getDeclaredMethod("onFocusChanged", boolean.class, int.class, Rect.class);
            XposedBridge.hookMethod(focus, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                    if (!(Boolean) param.args[0] || !FeatureCatalog.on(KEY)) return;
                    try {
                        View v = (View) param.thisObject;
                        if (!isField(v) || !opening(v) || userTap()) return;
                        ModuleLog.line(TAG + "comment box focused while opening, keyboard kept closed");
                        MAIN.post(() -> dismiss(v));
                        // Instagram may ask for the keyboard a little later: hide it again unless the box was tapped meanwhile
                        MAIN.postDelayed(() -> { if (!v.hasFocus()) hide(v); }, 250);
                        MAIN.postDelayed(() -> { if (!v.hasFocus()) hide(v); }, 600);
                    } catch (Throwable t) {
                        ModuleLog.line(TAG + "⚠️ focus: " + t);
                    }
                }
            });
            hooked++;
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ TextView.onFocusChanged: " + t);
        }

        XC_MethodHook showHook = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                if (!FeatureCatalog.on(KEY) || !(param.args[0] instanceof View v)) return;
                try {
                    if (!isField(v) || !opening(v) || userTap()) return;
                    ModuleLog.line(TAG + "keyboard request for the comment box while opening, refused");
                    param.setResult(false);
                    MAIN.post(() -> dismiss(v));
                } catch (Throwable t) {
                    ModuleLog.line(TAG + "⚠️ showSoftInput: " + t);
                }
            }
        };
        for (Method m : InputMethodManager.class.getDeclaredMethods()) {
            if (!m.getName().equals("showSoftInput")) continue;
            Class<?>[] p = m.getParameterTypes();
            if (p.length < 2 || p[0] != View.class || m.getReturnType() != boolean.class) continue;
            if (!java.lang.reflect.Modifier.isPublic(m.getModifiers())) continue;
            try {
                XposedBridge.hookMethod(m, showHook);
                hooked++;
            } catch (Throwable t) {
                ModuleLog.line(TAG + "⚠️ showSoftInput" + java.util.Arrays.toString(p) + ": " + t);
            }
        }

        if (hooked > 0) {
            FeatureStatusTracker.setHooked("CommentNoKeyboard");
            ModuleLog.line(TAG + "✅ hooked " + hooked + " framework method(s)");
        } else {
            FeatureStatusTracker.setMissing("CommentNoKeyboard");
        }
    }

    /** Whether {@code v} is Instagram's comment box (resource entry name, cached per id). */
    private static boolean isField(View v) {
        int id = v.getId();
        if (id == View.NO_ID || (id >>> 24) == 0x01) return false; // no id, or an android:id
        Boolean known = ID_IS_FIELD.get(id);
        if (known != null) return known;
        boolean match = false;
        try {
            String name = v.getResources().getResourceEntryName(id);
            for (String f : FIELDS) if (f.equals(name)) { match = true; break; }
        } catch (Throwable ignored) { }
        ID_IS_FIELD.put(id, match);
        return match;
    }

    /** True during the first second after this box was first seen (it is opening). */
    private static boolean opening(View v) {
        long now = SystemClock.uptimeMillis();
        Long first;
        synchronized (FIRST_SEEN) {
            first = FIRST_SEEN.get(v);
            if (first == null) {
                FIRST_SEEN.put(v, now);
                first = now;
                v.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                    @Override public void onViewAttachedToWindow(View view) { }
                    @Override public void onViewDetachedFromWindow(View view) {
                        // the sheet closed: the next opening starts a new window
                        synchronized (FIRST_SEEN) { FIRST_SEEN.remove(view); }
                        view.removeOnAttachStateChangeListener(this);
                    }
                });
            }
        }
        return now - first <= OPENING_MS;
    }

    /** The person tapped a text box: its TextView.onTouchEvent is running. */
    private static boolean userTap() {
        for (StackTraceElement e : Thread.currentThread().getStackTrace()) {
            if ("onTouchEvent".equals(e.getMethodName()) && e.getClassName().equals("android.widget.TextView")) return true;
            if (e.getClassName().equals("android.widget.Editor") && e.getMethodName().startsWith("onTouch")) return true;
        }
        return false;
    }

    private static void dismiss(View v) {
        try {
            if (v.hasFocus()) v.clearFocus();
        } catch (Throwable ignored) { }
        hide(v);
    }

    private static void hide(View v) {
        try {
            InputMethodManager imm = (InputMethodManager) v.getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null && v.getWindowToken() != null) imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
        } catch (Throwable ignored) { }
    }
}
