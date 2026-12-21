package ps.reso.instaeclipse.mods.ghost;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindClass;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.ClassMatcher;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.ClassData;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.utils.core.DexKitCache;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;
import ps.reso.instaeclipse.utils.core.SafeReflect;
import ps.reso.instaeclipse.utils.dialog.IeDialog;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.LogRedact;
import ps.reso.instaeclipse.utils.log.ModuleLog;
import ps.reso.instaeclipse.utils.toast.IeToast;

/**
 * Mark conversations as read from the DM inbox long-press menu ({@link FeatureFlags#markChatRead}).
 *
 * <p>Instagram's inbox long-press action enum already carries {@code MARK_AS_READ} and a localized
 * label in {@code DirectInboxThreadDialogController}, but leaves the action handler as a no-op and
 * omits the item under Ghost Mode. This hook:
 * <ol>
 *   <li>Adds {@code MARK_AS_READ} to the long-press action list while Ghost DM Seen and
 *       {@link FeatureFlags#markChatRead} are active.</li>
 *   <li>Intercepts {@code MARK_AS_READ} selection to send the DM seen receipt via
 *       {@link GhostDMSeenHook#sendSeenForThread} and clear the unread flag. When
 *       {@link FeatureFlags#permanentViewMode} is also on, prompts whether to keep view-once
 *       protections active or allow clearing them for that thread.</li>
 *   <li>Clears held-back seen state when the user explicitly picks {@code MARK_AS_UNREAD}.</li>
 * </ol>
 */
public final class GhostInboxMarkAsReadHook {

    private static final String TAG = "(InstaEclipse | InboxMarkRead) ";
    private static final String USER_SESSION = "com.instagram.common.session.UserSession";
    private static final String DTK = "com.instagram.model.direct.DirectThreadKey";

    private static final String CACHE_ENUM = "InboxMarkRead.enum";
    private static final String CACHE_DIALOG = "InboxMarkRead.dialog";
    private static final String CACHE_ACTION = "InboxMarkRead.action";
    private static final String CACHE_MARK_UNREAD = "InboxMarkRead.markUnread";

    public void install(DexKitBridge bridge, ClassLoader classLoader) {
        try {
            if (UnsentMessageResolver.current() == null && bridge != null) {
                try {
                    UnsentMessageResolver.resolve(bridge, classLoader);
                } catch (Throwable ignored) {}
            }

            Class<?> actionEnum = resolveActionEnum(bridge, classLoader);
            if (actionEnum == null || !actionEnum.isEnum()) {
                ModuleLog.line(TAG + "❌ inbox action enum not found");
                FeatureStatusTracker.setMissing("InboxMarkAsRead");
                return;
            }
            final Object markAsRead = enumByName(actionEnum, "MARK_AS_READ");
            final Object markAsUnread = enumByName(actionEnum, "MARK_AS_UNREAD");
            if (markAsRead == null) {
                ModuleLog.line(TAG + "❌ MARK_AS_READ constant missing on " + actionEnum.getName());
                FeatureStatusTracker.setMissing("InboxMarkAsRead");
                return;
            }

            Method dialogMethod = resolveDialogMethod(bridge, classLoader);
            Method actionMethod = resolveActionMethod(bridge, classLoader, actionEnum);
            if (dialogMethod == null || actionMethod == null) {
                ModuleLog.line(TAG + "❌ controller methods incomplete (dialog="
                        + (dialogMethod != null) + ", action=" + (actionMethod != null) + ")");
                FeatureStatusTracker.setMissing("InboxMarkAsRead");
                return;
            }
            Method markUnread = resolveMarkUnreadMethod(bridge, classLoader, actionMethod);
            if (markUnread != null) {
                GhostDMSeenHook.registerMarkUnreadMethod(markUnread);
            }

            final int listIdx = findParamIndex(dialogMethod, List.class);
            final int enumIdx = findParamIndex(actionMethod, actionEnum);
            final int dtkIdx = findParamIndexByName(actionMethod, DTK);
            final Class<?> controllerClass = actionMethod.getDeclaringClass();
            final int controllerArgIdx = findParamIndex(actionMethod, controllerClass);
            if (listIdx < 0 || enumIdx < 0 || dtkIdx < 0) {
                ModuleLog.line(TAG + "❌ unexpected parameter layout");
                FeatureStatusTracker.setMissing("InboxMarkAsRead");
                return;
            }

            XposedBridge.hookMethod(dialogMethod, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                    if (!FeatureFlags.isGhostSeen || !FeatureFlags.markChatRead) return;
                    if (param.args == null || listIdx >= param.args.length) return;
                    Object raw = param.args[listIdx];
                    if (!(raw instanceof List<?> list)) return;
                    if (list.contains(markAsRead)) return;
                    List<Object> updated = new ArrayList<>(list.size() + 1);
                    int insertAt = -1;
                    for (int i = 0; i < list.size(); i++) {
                        Object item = list.get(i);
                        updated.add(item);
                        if (item == markAsUnread) insertAt = i + 1;
                    }
                    if (insertAt >= 0) updated.add(insertAt, markAsRead);
                    else updated.add(0, markAsRead);
                    param.args[listIdx] = updated;
                }
            });

            XposedBridge.hookMethod(actionMethod, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                    if (param.args == null || enumIdx >= param.args.length || dtkIdx >= param.args.length) return;
                    Object picked = param.args[enumIdx];
                    if (picked == null) return;
                    Object threadKey = param.args[dtkIdx];
                    String threadId = threadIdOfKey(threadKey);

                    if (picked == markAsUnread) {
                        GhostDMSeenHook.forgetThread(threadId);
                        return;
                    }
                    if (picked != markAsRead) return;
                    if (!FeatureFlags.isGhostSeen || !FeatureFlags.markChatRead) return;

                    param.setResult(null);
                    Object controller = param.thisObject != null
                            ? param.thisObject
                            : (controllerArgIdx >= 0 && controllerArgIdx < param.args.length
                                    ? param.args[controllerArgIdx] : null);
                    Object session = findTypedFieldValue(controller, USER_SESSION);
                    Context ctx = findContext(controller, param.args);

                    if (FeatureFlags.permanentViewMode && ctx != null) {
                        showViewOnceConfirmDialog(ctx, session, threadKey, threadId);
                    } else {
                        performMarkAsRead(ctx, session, threadKey, threadId, false);
                    }
                }
            });

            FeatureStatusTracker.setHooked("InboxMarkAsRead");
            ModuleLog.line(TAG + "✅ Hooked " + controllerClass.getName()
                    + " (dialog=" + dialogMethod.getName() + ", action=" + actionMethod.getName() + ")");
        } catch (Throwable t) {
            ModuleLog.line(TAG + "❌ " + t.getMessage());
            FeatureStatusTracker.setBroken("InboxMarkAsRead", String.valueOf(t));
        }
    }

    private static void showViewOnceConfirmDialog(
            Context ctx, Object session, Object threadKey, String threadId) {
        Runnable show = () -> {
            try {
                Activity activity = unwrapActivity(ctx);
                Context dialogCtx = activity != null ? activity : ctx;
                CharSequence[] choices = new CharSequence[] {
                        I18n.t(dialogCtx, R.string.ig_inbox_mark_read_keep_vo),
                        I18n.t(dialogCtx, R.string.ig_inbox_mark_read_clear_vo)
                };
                IeDialog dlg = new IeDialog(dialogCtx)
                        .title(I18n.t(dialogCtx, R.string.ig_inbox_mark_read_confirm_title))
                        .message(I18n.t(dialogCtx, R.string.ig_inbox_mark_read_confirm_message))
                        .choices(choices, -1, idx -> performMarkAsRead(
                                dialogCtx, session, threadKey, threadId, idx == 1));
                dlg.secondary(I18n.t(dialogCtx, R.string.ig_dialog_cancel), null);
                dlg.show();
            } catch (Throwable t) {
                ModuleLog.line(TAG + "⚠️ confirm dialog failed, keeping view-once safe: " + t.getMessage());
                performMarkAsRead(ctx, session, threadKey, threadId, false);
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) show.run();
        else new Handler(Looper.getMainLooper()).post(show);
    }

    private static void performMarkAsRead(
            Context ctx, Object session, Object threadKey, String threadId, boolean allowVisualClear) {
        if (allowVisualClear && threadId != null) {
            GhostVisualReadBypass.allowThread(threadId);
        }
        boolean sent = GhostDMSeenHook.sendSeenForThread(session, threadKey, threadId);
        boolean cleared = GhostDMSeenHook.markThreadUnread(session, threadKey, false);
        boolean ok = sent || cleared;
        ModuleLog.line(TAG + "mark-as-read thread=" + LogRedact.id(threadId)
                + " sent=" + sent + " cleared=" + cleared + " visualClear=" + allowVisualClear);
        if (ctx != null) {
            int msg = ok ? R.string.ig_inbox_mark_read_done : R.string.ig_inbox_mark_read_failed;
            IeToast.makeText(ctx, I18n.t(ctx, msg), Toast.LENGTH_SHORT).show();
        }
    }

    // -------------------------------------------------------------------------
    // DexKit resolution
    // -------------------------------------------------------------------------

    private static Class<?> resolveActionEnum(DexKitBridge bridge, ClassLoader cl) {
        if (DexKitCache.isCacheValid()) {
            String name = DexKitCache.loadString(CACHE_ENUM);
            if (name != null) {
                try {
                    Class<?> c = Class.forName(name, false, cl);
                    if (c.isEnum()) return c;
                } catch (Throwable ignored) {}
            }
        }
        if (bridge == null) return null;
        try {
            List<ClassData> hits = DexKitQueryCache.findClass(bridge, FindClass.create()
                    .matcher(ClassMatcher.create()
                            .usingStrings("MARK_AS_READ", "MARK_AS_UNREAD", "REPLAY_VISUAL_MESSAGE")));
            for (ClassData cd : hits) {
                try {
                    Class<?> c = Class.forName(cd.getName(), false, cl);
                    if (c.isEnum() && enumByName(c, "MARK_AS_READ") != null) {
                        DexKitCache.saveString(CACHE_ENUM, c.getName());
                        return c;
                    }
                } catch (Throwable ignored) {}
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ enum lookup: " + t.getMessage());
        }
        return null;
    }

    private static Method resolveDialogMethod(DexKitBridge bridge, ClassLoader cl) {
        if (DexKitCache.isCacheValid()) {
            Method cached = DexKitCache.loadMethod(CACHE_DIALOG, cl);
            if (cached != null && findParamIndex(cached, List.class) >= 0) return cached;
        }
        if (bridge == null) return null;
        try {
            List<MethodData> hits = DexKitQueryCache.findMethod(bridge, FindMethod.create()
                    .matcher(MethodMatcher.create()
                            .usingStrings("DirectInboxThreadDialogController", "long_press_overlay_creation_failed")));
            for (MethodData md : hits) {
                if (!md.isMethod()) continue;
                try {
                    Method m = md.getMethodInstance(cl);
                    if (findParamIndex(m, List.class) >= 0) {
                        DexKitCache.saveMethod(CACHE_DIALOG, m);
                        return m;
                    }
                } catch (Throwable ignored) {}
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ dialog lookup: " + t.getMessage());
        }
        return null;
    }

    private static Method resolveActionMethod(DexKitBridge bridge, ClassLoader cl, Class<?> actionEnum) {
        if (DexKitCache.isCacheValid()) {
            Method cached = DexKitCache.loadMethod(CACHE_ACTION, cl);
            if (cached != null
                    && findParamIndex(cached, actionEnum) >= 0
                    && findParamIndexByName(cached, DTK) >= 0) {
                return cached;
            }
        }
        if (bridge == null) return null;
        try {
            List<MethodData> hits = DexKitQueryCache.findMethod(bridge, FindMethod.create()
                    .matcher(MethodMatcher.create()
                            .usingStrings("inbox_thread_long_press", "thread_mark_unread")));
            for (MethodData md : hits) {
                if (!md.isMethod()) continue;
                try {
                    Method m = md.getMethodInstance(cl);
                    if (findParamIndex(m, actionEnum) >= 0 && findParamIndexByName(m, DTK) >= 0) {
                        DexKitCache.saveMethod(CACHE_ACTION, m);
                        return m;
                    }
                } catch (Throwable ignored) {}
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ action lookup: " + t.getMessage());
        }
        return null;
    }

    private static Method resolveMarkUnreadMethod(DexKitBridge bridge, ClassLoader cl, Method actionMethod) {
        Class<?> senderClass = GhostDMSeenHook.senderDeclaringClass();
        if (DexKitCache.isCacheValid()) {
            Method cached = DexKitCache.loadMethod(CACHE_MARK_UNREAD, cl);
            if (cached != null && isMarkUnreadShape(cached, senderClass)) return cached;
        }
        if (bridge == null || actionMethod == null) return null;
        try {
            List<MethodData> hits = DexKitQueryCache.findMethod(bridge, FindMethod.create()
                    .matcher(MethodMatcher.create()
                            .declaredClass(actionMethod.getDeclaringClass().getName())
                            .name(actionMethod.getName())
                            .usingStrings("inbox_thread_long_press", "thread_mark_unread")));
            for (MethodData md : hits) {
                Method match = null;
                int count = 0;
                for (MethodData inv : md.getInvokes()) {
                    if (!inv.isMethod()) continue;
                    try {
                        Method m = inv.getMethodInstance(cl);
                        if (isMarkUnreadShape(m, senderClass)) {
                            if (match == null || !match.equals(m)) {
                                match = m;
                                count++;
                            }
                        }
                    } catch (Throwable ignored) {}
                }
                if (count == 1 && match != null) {
                    DexKitCache.saveMethod(CACHE_MARK_UNREAD, match);
                    ModuleLog.line(TAG + "✅ Resolved markUnread helper "
                            + match.getDeclaringClass().getName() + "." + match.getName());
                    return match;
                }
            }
        } catch (Throwable t) {
            ModuleLog.line(TAG + "⚠️ markUnread lookup: " + t.getMessage());
        }
        return null;
    }

    private static boolean isMarkUnreadShape(Method m, Class<?> senderClass) {
        if (senderClass != null && m.getDeclaringClass() != senderClass) return false;
        if (!Modifier.isStatic(m.getModifiers()) || m.getReturnType() != void.class) return false;
        Class<?>[] p = m.getParameterTypes();
        return p.length == 3
                && USER_SESSION.equals(p[0].getName())
                && DTK.equals(p[1].getName())
                && p[2] == boolean.class;
    }

    // -------------------------------------------------------------------------
    // Reflection helpers
    // -------------------------------------------------------------------------

    private static Object enumByName(Class<?> enumClass, String name) {
        Object[] constants = enumClass.getEnumConstants();
        if (constants == null) return null;
        for (Object c : constants) {
            if (c instanceof Enum<?> e && name.equals(e.name())) return c;
        }
        return null;
    }

    private static int findParamIndex(Method m, Class<?> exact) {
        Class<?>[] p = m.getParameterTypes();
        for (int i = 0; i < p.length; i++) {
            if (p[i] == exact) return i;
        }
        return -1;
    }

    private static int findParamIndexByName(Method m, String name) {
        Class<?>[] p = m.getParameterTypes();
        for (int i = 0; i < p.length; i++) {
            if (name.equals(p[i].getName())) return i;
        }
        return -1;
    }

    private static Object findTypedFieldValue(Object owner, String typeName) {
        if (owner == null) return null;
        for (Class<?> c = owner.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : SafeReflect.fields(c)) {
                if (!Modifier.isStatic(f.getModifiers()) && typeName.equals(f.getType().getName())) {
                    try {
                        f.setAccessible(true);
                        Object v = f.get(owner);
                        if (v != null) return v;
                    } catch (Throwable ignored) {}
                }
            }
        }
        return null;
    }

    private static Context findContext(Object controller, Object[] args) {
        if (controller != null) {
            for (Class<?> c = controller.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field f : SafeReflect.fields(c)) {
                    if (Modifier.isStatic(f.getModifiers())) continue;
                    if (Context.class.isAssignableFrom(f.getType())) {
                        try {
                            f.setAccessible(true);
                            Object v = f.get(controller);
                            if (v instanceof Context ctx) return ctx;
                        } catch (Throwable ignored) {}
                    }
                }
            }
        }
        if (args != null) {
            for (Object a : args) {
                if (a instanceof Context ctx) return ctx;
                if (a instanceof android.view.View v && v.getContext() != null) return v.getContext();
            }
        }
        return null;
    }

    private static Activity unwrapActivity(Context ctx) {
        Context c = ctx;
        while (c instanceof ContextWrapper w) {
            if (c instanceof Activity a) return a;
            c = w.getBaseContext();
        }
        return c instanceof Activity a ? a : null;
    }

    private static String threadIdOfKey(Object dtk) {
        if (dtk == null) return null;
        for (Class<?> c = dtk.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : SafeReflect.fields(c)) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType() != String.class) continue;
                try {
                    f.setAccessible(true);
                    Object v = f.get(dtk);
                    if (v instanceof String s && !s.isEmpty()) return s;
                } catch (Throwable ignored) {}
            }
        }
        return null;
    }
}
