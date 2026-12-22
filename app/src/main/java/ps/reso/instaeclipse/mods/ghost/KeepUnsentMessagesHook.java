package ps.reso.instaeclipse.mods.ghost;
import ps.reso.instaeclipse.utils.core.DexKitQueryCache;

import android.annotation.SuppressLint;
import android.view.View;
import android.view.ViewGroup;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.utils.core.DexKitCache;
import ps.reso.instaeclipse.utils.core.StringTables;
import ps.reso.instaeclipse.utils.feature.FeatureCatalog;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.feature.FeatureStatusTracker;
import ps.reso.instaeclipse.utils.ghost.ThreadNames;
import ps.reso.instaeclipse.utils.ghost.UnsentMedia;
import ps.reso.instaeclipse.utils.ghost.UnsentNotifier;
import ps.reso.instaeclipse.utils.ghost.CurrentConversation;
import ps.reso.instaeclipse.utils.ghost.UnsentRetentionState;
import ps.reso.instaeclipse.utils.ghost.UnsentEvents;
import ps.reso.instaeclipse.mods.ui.UIHookManager;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * Unsent messages log (anti-unsend). GitHub issue #25.
 *
 * <p>When the other party unsends a DM (or you delete one), Instagram removes it locally through the
 * DirectThreadStore remove primitive (X/08ci.Glz(DirectThreadKey,String,String)V -> Gm0(...,boolean)V
 * on 452). Right before that runs, the message is looked up in its thread entry and its text is
 * saved to {@link ps.reso.instaeclipse.utils.ghost.UnsentLog}, read back by the "Unsent messages"
 * viewer and the in-thread button. Instagram then removes the message as usual.
 *
 * <p>History-only remains the default. Optional in-chat retention requires a verified different
 * sender in the removing store's account and a compatible reconcile binding. It is session-only;
 * own or unresolved deletions always keep Instagram's normal removal behavior.
 *
 * <p>Robustness: no obfuscated X.* names are hardcoded. The store is anchored by its "Posted
 * RemoveThreadEvent..." string; the thread entry class by its reconcile's "...deleted locally or
 * not" string. The message is matched by scanning its String fields for the removed id, and its
 * body is the longest human-looking String in its object graph.
 */
public class KeepUnsentMessagesHook {

    private static final String[] STORE_ANCHORS = {
            "Posted RemoveThreadEvent with null thread_id for threadKey = ",
            "Entry should exist before function call"
    };
    private static final String RECONCILE_ANCHOR =
            " is not in cache, may need to double check if this message is deleted locally or not";
    private static final String DTK = "com.instagram.model.direct.DirectThreadKey";
    private static final String CACHE_KEY = "KeepUnsent_remove";
    private static final UnsentRetentionState retained = new UnsentRetentionState();
    private UnsentMessageResolver ownership;
    private boolean retentionReady;

    private static volatile Boolean markerShown;

    public static void onSettingsChanged() {
        if (!FeatureFlags.keepUnsentMessages || !FeatureFlags.keepUnsentInChat) retained.clear();
        // Redraw the "Unsent" marks only when their visibility actually flips (#222).
        boolean shown = UnsentMarkerHook.enabled();
        if (markerShown != null && markerShown != shown) UnsentMarkerHook.refreshVisible();
        markerShown = shown;
    }

    /** Extract the thread id string from a DirectThreadKey (first non-empty String field). */
    private static String threadIdOf(Object dtk) {
        if (dtk == null) return null;
        try {
            for (Class<?> c = dtk.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field f : c.getDeclaredFields()) {
                    if (f.getType() != String.class || Modifier.isStatic(f.getModifiers())) continue;
                    f.setAccessible(true);
                    Object v = f.get(dtk);
                    if (v instanceof String && !((String) v).isEmpty()) return (String) v;
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    /** Thread id of the DM thread currently in the foreground (set on thread open). Used by the
     *  in-thread unsent button to show only THIS chat's log. */
    public static volatile String currentThreadId = null;

    private static final ThreadLocal<Boolean> DELETING_FOR_ME = new ThreadLocal<>();
    private static final String DELETE_ANCHOR =
            "deleteMessages - attempting to delete message with null id or pending state";

    private static boolean userDeletedLocally() {
        return DELETING_FOR_ME.get() == Boolean.TRUE;
    }

    /** Instagram's own delete for you action removes through this method, so removals inside it are not unsends. */
    private static void hookLocalDelete(DexKitBridge bridge, ClassLoader classLoader) {
        XC_MethodHook mark = new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) { DELETING_FOR_ME.set(Boolean.TRUE); }
            @Override protected void afterHookedMethod(MethodHookParam param) { DELETING_FOR_ME.remove(); }
        };
        try {
            List<Method> found = DexKitCache.isCacheValid() ? DexKitCache.loadMethods("KeepUnsent_localDelete", classLoader) : null;
            if (found == null || found.isEmpty()) {
                found = new java.util.ArrayList<>();
                for (MethodData md : DexKitQueryCache.findMethod(bridge, FindMethod.create()
                        .matcher(MethodMatcher.create().usingStrings(DELETE_ANCHOR)))) {
                    found.add(md.getMethodInstance(classLoader));
                }
                if (!found.isEmpty()) DexKitCache.saveMethods("KeepUnsent_localDelete", found);
            }
            for (Method m : found) XposedBridge.hookMethod(m, mark);
            ModuleLog.line("(InstaEclipse | KeepUnsent) local delete hooked " + found.size());
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | KeepUnsent) local delete lookup failed: " + t.getMessage());
        }
    }
    public void install(DexKitBridge bridge, ClassLoader classLoader) {
        hookLocalDelete(bridge, classLoader);
        CurrentConversation.install(bridge, classLoader);
        ownership = UnsentMessageResolver.resolve(bridge, classLoader);
        if (ownership != null) {
            disappearing = DisappearingMark.resolve(bridge, classLoader, ownership.entryType(), ownership.messageType());
            retentionReady = hookReconcile(bridge, classLoader);
        }
        if (retentionReady) {
            installMarker(bridge, classLoader);
            FeatureStatusTracker.setHooked("HideUnsentLabel");
        } else {
            FeatureStatusTracker.setBroken("HideUnsentLabel", "messages can't be kept in the chat on this Instagram version");
        }
        ModuleLog.line("(InstaEclipse | KeepUnsent) sender binding=" + (ownership != null)
                + "; optional in-chat binding=" + retentionReady);
        resolveEntryClass(bridge, classLoader);
        hookServerEvents(bridge, classLoader);
        hookRemovePrimitive(bridge, classLoader);
        hookCurrentThread(bridge, classLoader);
    }

    // ── What the server says was unsent ─────────────────────────────────────────
    private static final String DELTA_ANCHOR = "Failed to parse value as DirectMessage. op=";
    private static final String PUSH_ANCHOR = "direct_v2_delete_item";

    /** The message delta processor (add / replace / remove of /direct_v2/threads/T/items/I) and the delete push. */
    private static void hookServerEvents(DexKitBridge bridge, ClassLoader loader) {
        List<Method> deltas = methodsUsing(bridge, loader, "KeepUnsent_delta", DELTA_ANCHOR, null);
        for (Method m : deltas) XposedBridge.hookMethod(m, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if (!FeatureFlags.keepUnsentMessages) return;
                String[] removed = removedByDelta(param.args);
                if (removed != null) UnsentEvents.confirm(removed[0], removed[1], "delta");
            }
        });
        UnsentEvents.deltasBound = !deltas.isEmpty();
        List<Method> pushes = methodsUsing(bridge, loader, "KeepUnsent_push", PUSH_ANCHOR,
                "com.instagram.common.notifications.push.intf.PushChannelType");
        for (Method m : pushes) XposedBridge.hookMethod(m, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if (!FeatureFlags.keepUnsentMessages || param.args.length == 0 || param.args[0] == null) return;
                List<String> texts = strings(param.args[0]);
                if (!texts.contains(PUSH_ANCHOR)) return;
                for (String link : texts) {
                    String[] removed = UnsentEvents.pushedRemoval(PUSH_ANCHOR, link);
                    if (removed != null) { UnsentEvents.confirm(removed[0], removed[1], "push"); return; }
                }
            }
        });
        ModuleLog.line("(InstaEclipse | KeepUnsent) server unsend events: deltas=" + deltas.size() + " push=" + pushes.size());
    }

    /** [thread, item] when a delta removes a chat message: its op object holds "remove" and the item's path. */
    static String[] removedByDelta(Object[] args) {
        if (args == null) return null;
        for (Object arg : args) {
            if (arg == null || arg instanceof java.util.Map || arg instanceof List || arg instanceof String) continue;
            List<String> texts = strings(arg);
            if (!texts.contains("remove")) continue;
            for (String path : texts) {
                String[] removed = UnsentEvents.removedItem("remove", path);
                if (removed != null) return removed;
            }
        }
        return null;
    }

    private static List<String> strings(Object obj) {
        List<String> out = new java.util.ArrayList<>();
        for (Class<?> c = obj.getClass(); c != null && c != Object.class; c = c.getSuperclass())
            for (Field f : c.getDeclaredFields()) {
                if (f.getType() != String.class || Modifier.isStatic(f.getModifiers())) continue;
                try {
                    f.setAccessible(true);
                    Object v = f.get(obj);
                    if (v != null) out.add((String) v);
                } catch (Throwable ignored) { }
            }
        return out;
    }

    private static List<Method> methodsUsing(DexKitBridge bridge, ClassLoader loader, String key, String anchor, String paramType) {
        List<Method> found = DexKitCache.isCacheValid() ? DexKitCache.loadMethods(key, loader) : null;
        if (found != null && !found.isEmpty()) return found;
        found = new java.util.ArrayList<>();
        try {
            List<MethodData> users = StringTables.withoutTables(DexKitQueryCache.findMethod(bridge, FindMethod.create()
                    .matcher(MethodMatcher.create().usingStrings(anchor))));
            if (users.isEmpty()) users = StringTables.findUsers(bridge, anchor);
            for (MethodData md : users) {
                try {
                    Method m = md.getMethodInstance(loader);
                    if (Modifier.isAbstract(m.getModifiers())) continue;
                    if (paramType != null) {
                        boolean has = false;
                        for (Class<?> p : m.getParameterTypes()) if (p.getName().equals(paramType)) has = true;
                        if (!has || m.getParameterTypes().length == 0 || m.getParameterTypes()[0].isPrimitive()) continue;
                    }
                    found.add(m);
                } catch (Throwable ignored) { }
            }
            if (!found.isEmpty()) DexKitCache.saveMethods(key, found);
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | KeepUnsent) " + key + " lookup failed");
        }
        return found;
    }

    /** A removal Instagram made by itself (refresh, takedown, expiry) is not an unsend once the server's events can be seen. */
    private static boolean serverSaidUnsent(Object[] args, String identity) {
        if (!UnsentEvents.deltasBound) return true;
        if (UnsentEvents.isConfirmed(identity)) return true;
        for (Object a : args) if (a instanceof String && UnsentEvents.isConfirmed((String) a)) return true;
        return false;
    }

    /** Track the open thread: the (DirectThreadKey, boolean)->void "igThreadIgid" method fires
     *  when a thread becomes visible; stash its DirectThreadKey id. */
    private void hookCurrentThread(DexKitBridge bridge, ClassLoader classLoader) {
        // Version-proof source: the resumed thread fragment's DirectThreadKey. On IG 451 the
        // "igThreadIgid" string below no longer sits on a (DirectThreadKey, boolean) method.
        ps.reso.instaeclipse.utils.ghost.CurrentThreadTracker.install(classLoader);
        ps.reso.instaeclipse.utils.ghost.CurrentThreadTracker.addListener((activity, id) -> {
            currentThreadId = id;
            rememberThreadName(id, activity);
        });
        try {
            List<MethodData> methods = DexKitQueryCache.findMethod(bridge, FindMethod.create()
                    .matcher(MethodMatcher.create()
                            .usingStrings("igThreadIgid")
                            .paramTypes("com.instagram.model.direct.DirectThreadKey", "boolean")));
            XC_MethodHook hook = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                    if (param.args.length > 0) {
                        String id = threadIdOf(param.args[0]);
                        Object flag = param.args.length > 1 ? param.args[1] : null;
                        // Only treat flag==true as "thread entered/visible" to avoid background sync
                        // overwriting the current thread with other threads' ids.
                        if (id != null && Boolean.TRUE.equals(flag)) {
                            currentThreadId = id;
                            rememberThreadName(id);
                        }
                    }
                }
            };
            int n = 0;
            for (MethodData md : methods) {
                try { XposedBridge.hookMethod(md.getMethodInstance(classLoader), hook); n++; }
                catch (Throwable ignored) {}
            }
            ModuleLog.line("(InstaEclipse | KeepUnsent) current-thread tracker hooked " + n + " method(s)");
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | KeepUnsent) ⚠️ current-thread tracker: " + t.getMessage());
        }
    }

    /** Resolve the open thread's display name (username) shortly after it becomes visible and
     *  persist it as threadId -> name, so the Unsent Messages folders can label chats by username
     *  instead of an opaque id. Posted with a delay so the thread header has laid out. */
    private static void rememberThreadName(final String threadId) {
        rememberThreadName(threadId, null);
    }

    /** @param host the activity hosting the thread (ModalActivity or the main one), if known. */
    private static void rememberThreadName(final String threadId, final android.app.Activity host) {
        try {
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                try {
                    if (!threadId.equals(currentThreadId)) return; // user moved on
                    // The header on screen belongs to the resumed thread fragment; an id reported
                    // by a background sync must not take that chat's name.
                    String open = ps.reso.instaeclipse.utils.ghost.CurrentThreadTracker.currentThreadId();
                    if (open != null && !open.equals(threadId)) return;
                    android.app.Activity a = host != null ? host : UIHookManager.getCurrentActivity();
                    if (a == null) return;
                    View root = a.getWindow() != null ? a.getWindow().getDecorView() : null;
                    if (!(root instanceof ViewGroup)) return;
                    String name = findThreadName(a, (ViewGroup) root);
                    if (name != null) ThreadNames.put(threadId, name);
                } catch (Throwable ignored) {}
            }, 600);
        } catch (Throwable ignored) {}
    }

    /** Resolve the DM thread's display name. Prefer the stable header title view
     *  (com.instagram.android:id/header_title - a Button/TextView holding e.g. "just abdul"), since
     *  the display name can contain spaces the handle regex would reject; fall back to the
     *  handle-token scan only if that view is absent. */
    @SuppressLint("DiscouragedApi")
    private static String findThreadName(android.app.Activity a, ViewGroup root) {
        // Only ever read the DM thread header: a whole-window scan picked up message words
        // ("New", "Finished") and other chats' names.
        int headerId = a.getResources().getIdentifier("direct_thread_header", "id", a.getPackageName());
        View header = headerId != 0 ? root.findViewById(headerId) : null;
        if (!(header instanceof ViewGroup headerGroup)) return null;
        root = headerGroup;
        try {
            int titleId = a.getResources().getIdentifier("header_title", "id", a.getPackageName());
            if (titleId != 0) {
                View t = root.findViewById(titleId);
                if (t instanceof android.widget.TextView tv) {
                    CharSequence cs = tv.getText();
                    if (cs != null) {
                        String s = cs.toString().trim();
                        if (!s.isEmpty()) return s;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return findHandle(root);
    }

    /** Depth-first scan for a handle-like TextView token (@username style: letters/digits/._), the
     *  DM thread header's title. Bounded so it stays cheap on a large view tree. Requires at least
     *  one letter so a stray all-digit token (timestamp, count) is never mistaken for a name. */
    private static String findHandle(ViewGroup vg) {
        java.util.ArrayDeque<View> stack = new java.util.ArrayDeque<>();
        stack.push(vg);
        int visited = 0;
        while (!stack.isEmpty() && visited < 400) {
            View v = stack.pop();
            visited++;
            if (v instanceof android.widget.TextView) {
                CharSequence cs = ((android.widget.TextView) v).getText();
                if (cs != null) {
                    String s = cs.toString().trim();
                    // handle-like AND contains at least one letter (never an all-digit count/time)
                    if (s.matches("[a-zA-Z0-9._]{2,30}") && s.matches(".*[a-zA-Z].*")) return s;
                }
            } else if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) stack.push(g.getChildAt(i));
            }
        }
        return null;
    }

    private Object ownerOf(Object store) { return ownership == null ? store : ownership.ownerOf(store); }

    /** Tells disappearing messages apart: they leave a chat by themselves. Null = not found, then nothing is inferred. */
    private DisappearingMark disappearing;

    /**
     * Messages of the other person that a fresh page from the server no longer has: unsent while this
     * account was not connected. The remove method is never called for those.
     *
     * @return ids of the messages to put back, empty when nothing is kept in the chat
     */
    /** Lines Instagram writes itself ("named the group", calls, placeholders): they come and go without anybody unsending. */
    static boolean isNotice(org.json.JSONObject message) {
        String type = message == null ? "" : message.optString("item_type", "");
        return type.equals("action_log") || type.equals("video_call_event") || type.endsWith("placeholder");
    }

    private final ReplacedChats chats = new ReplacedChats();

    private String chatOf(Object entry) {
        String account = ownership.accountOf(entry), thread = account == null ? null : threadIdOfEntry(entry);
        return thread == null ? null : account + ":" + thread;
    }

    private void rememberChat(Object entry) {
        try {
            if (FeatureFlags.keepUnsentMessages && !ownership.messagesOf(entry).isEmpty()) chats.remember(chatOf(entry), entry);
        } catch (Throwable ignored) { }
    }

    /** What the previous object of this chat had and the page that fills the new, still empty one lacks. */
    private List<Object> missingAfterReplacement(Object entry, List<?> page) {
        try {
            if (!ownership.messagesOf(entry).isEmpty()) return Collections.emptyList();
            Object old = chats.before(chatOf(entry), entry);
            return old == null ? Collections.emptyList() : ReplacedChats.missing(ownership.messagesOf(old), page,
                    ownership::identityOf, ownership.order(), System.currentTimeMillis());
        } catch (Throwable ignored) { return Collections.emptyList(); }
    }

    private Set<String> keepMissing(Object entry, List<Object> missing) {
        Set<String> keep = new LinkedHashSet<>();
        if (disappearing == null) return keep;
        List<Object> candidates = new java.util.ArrayList<>();
        List<UnsentMessageResolver.Selection> selections = new java.util.ArrayList<>();
        int unconfirmed = 0;
        for (Object message : missing) {
            UnsentMessageResolver.Selection gone = ownership.describe(entry, message);
            if (gone == null || gone.own || disappearing.test(message) || BulkUnsend.isOwnUnsend(gone.identity())
                    || isNotice(ChatExportHook.toJson(message))) continue;
            boolean told = UnsentEvents.isConfirmed(gone.identity());
            // With the server's events in view, a message that only left the cache is a trim, not an unsend.
            if (UnsentEvents.deltasBound && !told) { unconfirmed++; continue; }
            candidates.add(message);
            selections.add(gone);
        }
        if (unconfirmed > 0)
            ModuleLog.line("(InstaEclipse | KeepUnsent) " + unconfirmed + " missing message(s) without an unsend from the server, not kept");
        if (!UnsentEvents.deltasBound && isReloadNotUnsend(candidates.size())) {
            ModuleLog.line("(InstaEclipse | KeepUnsent) ignored " + candidates.size() + " missing message(s): a reload, not unsends");
            return keep;
        }
        for (int i = 0; i < candidates.size(); i++) {
            Object message = candidates.get(i);
            UnsentMessageResolver.Selection gone = selections.get(i);
            String thread = threadIdOfEntry(entry);
            logMessage(message, thread, gone.identity(), gone.accountId + ":" + thread + ":" + gone.identity());
            if (FeatureFlags.keepUnsentInChat && retained.protect(entry, ownership.ownerOfEntry(entry), gone.accountId,
                    thread, gone.identity(), gone.senderId, message)) keep.add(gone.identity());
        }
        return keep;
    }

    /** More received messages than this vanishing at once is Instagram reloading the chat, not people unsending. */
    static final int MAX_UNSENT_AT_ONCE = 10;

    static boolean isReloadNotUnsend(int count) { return count > MAX_UNSENT_AT_ONCE; }

    /** The part of {@code before} that is no longer in {@code after}, by identity. */
    static List<Object> missingFrom(List<Object> before, List<Object> after) {
        return missingFrom(before, after, message -> null);
    }

    /** As above, but a new object for a message that is still there (same id) is not missing either. */
    static List<Object> missingFrom(List<Object> before, List<Object> after, java.util.function.Function<Object, String> id) {
        Set<Object> left = Collections.newSetFromMap(new IdentityHashMap<>());
        left.addAll(after);
        Set<String> ids = new java.util.HashSet<>();
        for (Object message : after) {
            String known = message == null ? null : id.apply(message);
            if (known != null) ids.add(known);
        }
        List<Object> missing = new java.util.ArrayList<>();
        for (Object message : before) {
            if (message == null || left.contains(message)) continue;
            String known = id.apply(message);
            if (known == null || !ids.contains(known)) missing.add(message);
        }
        return missing;
    }

    /** The chat an entry belongs to: its DirectThreadKey comes from the entry or from one of its fields. */
    static String threadIdOfEntry(Object entry) {
        try {
            Object key = keyFrom(entry);
            for (Class<?> c = entry.getClass(); key == null && c != null && c != Object.class; c = c.getSuperclass())
                for (Field f : c.getDeclaredFields()) {
                    if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
                    f.setAccessible(true);
                    if ((key = keyFrom(f.get(entry))) != null) break;
                }
            return CurrentConversation.threadIdOfKey(key);
        } catch (Throwable ignored) { return null; }
    }

    private static Object keyFrom(Object owner) throws Exception {
        if (owner == null) return null;
        for (Class<?> c = owner.getClass(); c != null && c != Object.class; c = c.getSuperclass())
            for (Method m : c.getDeclaredMethods())
                if (m.getParameterCount() == 0 && !Modifier.isStatic(m.getModifiers()) && m.getReturnType().getName().equals(DTK)) {
                    m.setAccessible(true);
                    return m.invoke(owner);
                }
        return null;
    }

    // ── Removal: log the message's text, then let Instagram remove it ───────────
    private void hookRemovePrimitive(DexKitBridge bridge, ClassLoader classLoader) {
        XC_MethodHook hook = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) { ps.reso.instaeclipse.utils.core.JitGuard.tick(param.method);
                onSettingsChanged();
                if (!FeatureFlags.keepUnsentMessages || param.args.length == 0) return;
                // Bulk actions are excluded regardless of optional native sender discovery.
                for (Object arg : param.args) if (arg instanceof String id && BulkUnsend.isOwnUnsend(id)) {
                    retained.clearStore(ownerOf(param.thisObject));
                    return;
                }
                UnsentMessageResolver.Selection selected = ownership == null || param.args.length < 3 ? null
                        : ownership.lookup(param.thisObject, param.args[0],
                        param.args[1] instanceof String ? (String) param.args[1] : null,
                        param.args[2] instanceof String ? (String) param.args[2] : null);
                if (userDeletedLocally()) {
                    if (selected != null) retained.forget(selected.threadEntry, selected.identity());
                    else retained.clearStore(ownerOf(param.thisObject));
                    return;
                }
                if (selected != null && selected.own) {
                    retained.forget(selected.threadEntry, selected.identity());
                    // Our own message is only listed when asked for; it always leaves the chat.
                    if (FeatureCatalog.on("unsent_own")) {
                        String thread = CurrentConversation.threadIdOfKey(param.args[0]);
                        logMessage(selected.message, thread, selected.identity(), selected.accountId + ":" + thread + ":" + selected.identity(), true);
                    }
                    return;
                }
                if (!serverSaidUnsent(param.args, selected == null ? null : selected.identity())) {
                    ModuleLog.line("(InstaEclipse | KeepUnsent) removal without an unsend from the server, not logged");
                    return;
                }
                if (selected != null) {
                    String thread = CurrentConversation.threadIdOfKey(param.args[0]);
                    logMessage(selected.message, thread, selected.identity(), selected.accountId + ":" + thread + ":" + selected.identity());
                    if (FeatureFlags.keepUnsentInChat && retentionReady
                            && retained.protect(selected.threadEntry, ownerOf(param.thisObject), selected.accountId,
                            thread, selected.identity(), selected.senderId, selected.message)) {
                        param.setResult(null);
                        UnsentMarkerHook.refreshVisible(); // the row may already be on screen
                    }
                    return;
                }
                // Unknown ownership is history-only, preserving the upstream logger fallback.
                // Do not let a previously retained object reappear after this unresolved removal.
                retained.clearStore(ownerOf(param.thisObject));
                String threadId = threadIdOf(param.args[0]);
                for (Object a : param.args) {
                    if (a instanceof String && ((String) a).length() >= 6) logRemoved(param.thisObject, param.args[0], threadId, (String) a);
                }
            }
        };

        if (DexKitCache.isCacheValid()) {
            List<Method> cached = DexKitCache.loadMethods(CACHE_KEY, classLoader);
            if (cached != null && !cached.isEmpty()) {
                for (Method m : cached) XposedBridge.hookMethod(m, hook);
                FeatureStatusTracker.setHooked("KeepUnsentMessages");
                ModuleLog.line("(InstaEclipse | KeepUnsent) ✅ remove hooked (cached) " + cached.size());
                return;
            }
        }

        try {
            LinkedHashSet<Class<?>> stores = new LinkedHashSet<>();
            for (String anchor : STORE_ANCHORS) {
                List<MethodData> users = StringTables.withoutTables(DexKitQueryCache.findMethod(bridge, FindMethod.create()
                        .matcher(MethodMatcher.create().usingStrings(anchor))));
                // 457+: the anchor lives in a shared string table (DirectThreadStoreImpl.H2v loads it by index).
                if (users.isEmpty()) users = StringTables.findUsers(bridge, anchor);
                for (MethodData md : users) {
                    try { stores.add(md.getMethodInstance(classLoader).getDeclaringClass()); } catch (Throwable ignored) {}
                }
                if (!stores.isEmpty()) break;
            }
            java.util.List<Method> hooked = new java.util.ArrayList<>();
            for (Class<?> store : stores) {
                for (Method m : store.getDeclaredMethods()) {
                    if (m.getReturnType() != void.class || !Modifier.isSynchronized(m.getModifiers())) continue;
                    Class<?>[] p = m.getParameterTypes();
                    boolean r3 = p.length == 3 && p[0].getName().equals(DTK) && p[1] == String.class && p[2] == String.class;
                    boolean r4 = p.length == 4 && p[0].getName().equals(DTK) && p[1] == String.class && p[2] == String.class && p[3] == boolean.class;
                    if (!r3 && !r4) continue;
                    try {
                        m.setAccessible(true);
                        XposedBridge.hookMethod(m, hook);
                        hooked.add(m);
                        ModuleLog.line("(InstaEclipse | KeepUnsent) ✅ remove hook → " + store.getName() + "." + m.getName() + " (" + p.length + "-arg)");
                    } catch (Throwable t) { ModuleLog.line("(InstaEclipse | KeepUnsent) ⚠️ " + t.getMessage()); }
                }
                if (!hooked.isEmpty()) break;
            }
            if (hooked.isEmpty()) { ModuleLog.line("(InstaEclipse | KeepUnsent) ❌ remove primitive not found"); if (!retentionReady) FeatureStatusTracker.setMissing("KeepUnsentMessages"); return; }
            DexKitCache.saveMethods(CACHE_KEY, hooked);
            FeatureStatusTracker.setHooked("KeepUnsentMessages");
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | KeepUnsent) ❌ remove: " + t);
        }
    }

    /** Optional, session-only reconcile protection; refuse ambiguous or unrelated entry classes. */
    private boolean hookReconcile(DexKitBridge bridge, ClassLoader loader) {
        try {
            Set<Method> candidates = new LinkedHashSet<>();
            for (MethodData data : DexKitQueryCache.findMethod(bridge, FindMethod.create().matcher(
                    MethodMatcher.create().usingStrings(RECONCILE_ANCHOR)))) {
                Class<?> owner = data.getMethodInstance(loader).getDeclaringClass();
                if (owner != ownership.entryType()) continue;
                for (Method method : owner.getDeclaredMethods()) {
                    Class<?>[] parameters = method.getParameterTypes();
                    if (!Modifier.isStatic(method.getModifiers()) || method.getReturnType() != void.class
                            || parameters.length != 6 || parameters[0] != owner) continue;
                    boolean lists = true;
                    for (int i = 1; i < parameters.length; i++)
                        if (!List.class.isAssignableFrom(parameters[i])) lists = false;
                    if (lists) candidates.add(method);
                }
            }
            if (candidates.size() != 1) return false;
            Method method = candidates.iterator().next();
            method.setAccessible(true);
            final Class<?> owner = method.getDeclaringClass(); // a static synchronized method locks its class
            XposedBridge.hookMethod(method, new XC_MethodHook() {
                // (entry, cached part of the chat, page from the server, added, removed, changed), same on 452 and 459.
                private final ThreadLocal<List<Object>> cached = new ThreadLocal<>();
                private final ThreadLocal<List<Object>> replaced = new ThreadLocal<>();

                @Override @SuppressWarnings("unchecked")
                protected void beforeHookedMethod(MethodHookParam param) {
                    cached.remove();
                    replaced.remove();
                    if (!FeatureFlags.keepUnsentMessages || !(param.args[1] instanceof List) || !(param.args[2] instanceof List<?> page)
                            || page.isEmpty()) return;
                    cached.set(new java.util.ArrayList<>((List<Object>) param.args[1]));
                    replaced.set(missingAfterReplacement(param.args[0], page));
                }

                @Override @SuppressWarnings("unchecked")
                protected void afterHookedMethod(MethodHookParam param) {
                    onSettingsChanged();
                    List<Object> before = cached.get(), gone = replaced.get();
                    cached.remove();
                    replaced.remove();
                    if (!FeatureFlags.keepUnsentMessages || param.hasThrowable()) return;
                    Object[] args = param.args;
                    if (args == null || args.length != 6 || args[0] == null) return;
                    try {
                        synchronized (args[0]) {
                            Set<String> missing = Collections.emptySet();
                            if (before != null) {
                                List<Object> dropped = missingFrom(before, (List<Object>) args[1], ownership::identityOf);
                                // Only what the server's page covers: the rest was trimmed from the cache, not unsent.
                                List<Object> left = ReplacedChats.withinPage(dropped, (List<?>) args[2],
                                        ownership::identityOf, ownership.order(), System.currentTimeMillis());
                                if (!dropped.isEmpty() || gone != null && !gone.isEmpty())
                                    ModuleLog.line("(InstaEclipse | KeepUnsent) refresh: " + dropped.size() + " left the cached chat, "
                                            + left.size() + " inside the server's page of " + ((List<?>) args[2]).size()
                                            + ", " + (gone == null ? 0 : gone.size()) + " missing from a replaced chat");
                                if (gone != null) left.addAll(gone);
                                missing = keepMissing(args[0], left);
                            }
                            rememberChat(args[0]);
                            if (!FeatureFlags.keepUnsentInChat) return;
                            List<Object> live = findLiveList(args);
                            // 459 hands over a part of the chat instead of the stored list itself.
                            Set<String> only = live == null ? missing : null;
                            if (live == null) {
                                if (missing.isEmpty()) return;
                                live = (List<Object>) args[1];
                            }
                            java.util.List<List<Object>> deltas = new java.util.ArrayList<>();
                            for (int i = 1; i < args.length; i++)
                                if (args[i] instanceof List && args[i] != live) deltas.add((List<Object>) args[i]);
                            // The hook runs after Instagram let go of its own lock on the reconcile; take it again
                            // so the sync thread never reads the chat while a kept message goes back in.
                            synchronized (owner) {
                                retained.reconcile(args[0], live, deltas, new UnsentRetentionState.Validator() {
                                    public String identity(Object message) { return ownership.identityOf(message); }
                                    public int insertionIndex(UnsentRetentionState.Record record, List<Object> messages) {
                                        return ownership.insertionIndex(messages, record.message);
                                    }
                                    public boolean received(UnsentRetentionState.Record record, Object candidate) {
                                        return ownership.stillReceived(record.store, args[0], candidate,
                                                record.accountId, record.messageId, record.senderId);
                                    }
                                }, only);
                            }
                            if (!missing.isEmpty()) {
                                ModuleLog.line("(InstaEclipse | KeepUnsent) kept " + missing.size() + " message(s) missing from the server's page");
                                UnsentMarkerHook.refreshVisible();
                            }
                        }
                    } catch (Throwable failure) {
                        ModuleLog.line("(InstaEclipse | KeepUnsent) optional reconcile declined incompatible data");
                    }
                }
            });
            // Chats loaded from Instagram's own storage
            for (java.lang.reflect.Constructor<?> created : ownership.entryType().getDeclaredConstructors())
                XposedBridge.hookMethod(created, new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam param) {
                        if (!param.hasThrowable()) rememberChat(param.thisObject);
                    }
                });
            return true;
        } catch (Throwable failure) {
            ModuleLog.line("(InstaEclipse | KeepUnsent) optional reconcile binding unavailable");
            return false;
        }
    }

    /** The live list must be the unique list argument also owned by this native thread entry. */
    @SuppressWarnings("unchecked")
    static List<Object> findLiveList(Object[] args) throws IllegalAccessException {
        if (args == null || args.length < 2 || args[0] == null) return null;
        Set<Object> fields = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Class<?> type = args[0].getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || !List.class.isAssignableFrom(field.getType())) continue;
                field.setAccessible(true);
                Object value = field.get(args[0]);
                if (value != null) fields.add(value);
            }
        }
        Set<Object> matches = Collections.newSetFromMap(new IdentityHashMap<>());
        for (int i = 1; i < args.length; i++) if (args[i] instanceof List && fields.contains(args[i])) matches.add(args[i]);
        return matches.size() == 1 ? (List<Object>) matches.iterator().next() : null;
    }

    // ── Thread entry lookup ──────────────────────────────────────────────────────
    /** The per-thread entry class (01eV on 452), which holds the thread's loaded messages. */
    private static Class<?> entryClass;

    /** The entry class declares the reconcile anchored by RECONCILE_ANCHOR. */
    private static void resolveEntryClass(DexKitBridge bridge, ClassLoader classLoader) {
        try {
            for (MethodData md : DexKitQueryCache.findMethod(bridge, FindMethod.create()
                    .matcher(MethodMatcher.create().usingStrings(RECONCILE_ANCHOR)))) {
                entryClass = md.getMethodInstance(classLoader).getDeclaringClass();
                ModuleLog.line("(InstaEclipse | KeepUnsent) ✅ thread entry → " + entryClass.getName());
                return;
            }
            ModuleLog.line("(InstaEclipse | KeepUnsent) ❌ thread entry not found");
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | KeepUnsent) ❌ thread entry: " + t);
        }
    }

    /** Ids already logged; the 3-arg remove calls the 4-arg one, so each removal is seen twice. */
    private static final Set<String> loggedIds = Collections.synchronizedSet(new LinkedHashSet<String>() {
        @Override public boolean add(String e) {
            if (size() >= 500) { java.util.Iterator<String> it = iterator(); if (it.hasNext()) { it.next(); it.remove(); } }
            return super.add(e);
        }
    });

    /** Finds message {@code id} in the store's entry for {@code threadKey} and logs its text. */
    @SuppressWarnings("unchecked")
    private static void logRemoved(Object store, Object threadKey, String threadId, String id) {
        if (entryClass == null || store == null || threadKey == null
                || loggedIds.contains("unresolved:" + threadId + ":" + id)) return;
        if (BulkUnsend.isOwnUnsend(id)) return; // our own bulk unsend, not the other side's
        try {
            Object entry = null;
            for (Method m : store.getClass().getDeclaredMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (p.length == 1 && p[0].getName().equals(DTK) && m.getReturnType() == entryClass) {
                    m.setAccessible(true);
                    entry = m.invoke(store, threadKey);
                    break;
                }
            }
            if (entry == null) return;
            for (Field f : entryClass.getDeclaredFields()) {
                if (!List.class.isAssignableFrom(f.getType()) || Modifier.isStatic(f.getModifiers())) continue;
                f.setAccessible(true);
                Object v = f.get(entry);
                if (!(v instanceof List)) continue;
                synchronized (v) {
                    for (Object msg : (List<Object>) v) {
                        if (!carriesId(msg, id, 0, Collections.newSetFromMap(new IdentityHashMap<>()))) continue;
                        logMessage(msg, threadId, id, "unresolved:" + threadId + ":" + id);
                        return;
                    }
                }
            }
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | KeepUnsent) local history lookup unavailable");
        }
    }

    private static void logMessage(Object message, String threadId, String messageId, String identity) {
        logMessage(message, threadId, messageId, identity, false);
    }

    private static void logMessage(Object message, String threadId, String messageId, String identity, boolean own) {
        if (loggedIds.contains(identity)) return;
        org.json.JSONObject json = ChatExportHook.toJson(message);
        boolean known = json != null && json.length() > 0;
        String body = known ? ChatExportHook.describe(json) : bodyOf(message);
        if (body == null) return;
        loggedIds.add(identity);
        if (known && !UnsentMedia.keeps(UnsentMedia.kind(json))) return; // this kind is switched off
        String name = ThreadNames.resolve(threadId);
        boolean added = ps.reso.instaeclipse.utils.ghost.UnsentLog.add(threadId, messageId, name, body, own);
        durableIdsDirty = true; // the durable-mark cache picks up this new entry
        if (added && known) saveMedia(json, messageId);
        if (added && !own) UnsentNotifier.unsent(threadId, name, body);
        ModuleLog.line("(InstaEclipse | KeepUnsent) saved local history entry; thread resolved=" + (threadId != null));
    }

    /** Photos, videos, voice messages and GIFs; view-once media is not touched. */
    private static void saveMedia(org.json.JSONObject json, String messageId) {
        String type = json.optString("item_type", "");
        if (!FeatureCatalog.on("unsent_media")
                || !type.equals("media") && !type.equals("voice_media") && !type.equals("animated_media")) return;
        try {
            String[] media = ChatExportHook.mediaForMessage(json, type);
            if (media != null) UnsentMedia.save(messageId, media[0], media[2]);
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | KeepUnsent) media address not read");
        }
    }

    /** Fallback when Instagram's serializer was not found: the longest human-looking String in the
     *  message's object graph. It has to skip single lower-case words and all-caps texts. */
    private static String bodyOf(Object msg) {
        String[] best = new String[1];
        findBody(msg, 0, Collections.newSetFromMap(new IdentityHashMap<>()), best);
        return best[0];
    }

    private static void findBody(Object obj, int depth, Set<Object> seen, String[] best) {
        if (obj == null || depth > 3 || !seen.add(obj)) return;
        String cn = obj.getClass().getName();
        if (!cn.startsWith("X.") && !cn.startsWith("com.instagram.")) return;
        for (Class<?> c = obj.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                f.setAccessible(true);
                Object v;
                try { v = f.get(obj); } catch (Throwable e) { continue; }
                if (v instanceof String) {
                    String s = (String) v;
                    if (looksLikeBody(s) && (best[0] == null || s.length() > best[0].length())) best[0] = s;
                } else if (v != null && !f.getType().isPrimitive()) {
                    findBody(v, depth + 1, seen, best);
                }
            }
        }
    }

    private static boolean looksLikeBody(String s) {
        if (s == null || s.length() < 2) return false;
        if (s.startsWith("mid.") || s.contains("://") || s.contains("cdn")) return false;
        if (s.matches("[0-9]+") || s.matches("[a-z0-9_]+")) return false;   // ids / snake_case tokens
        // Reject enum/type tokens: strings with letters that are ALL uppercase (TEXT, ACTION_LOG,
        // RAVEN_MEDIA, EXPIRING_MEDIA, LINK, …). Real message text is not all-caps.
        if (s.equals(s.toUpperCase(java.util.Locale.ROOT)) && !s.equals(s.toLowerCase(java.util.Locale.ROOT))) return false;
        boolean hasLetter = false;
        for (int i = 0; i < s.length(); i++) if (Character.isLetter(s.charAt(i))) { hasLetter = true; break; }
        return hasLetter;
    }

    /** True when {@code id} is one of the message's String fields (depth-limited). */
    private static boolean carriesId(Object obj, String id, int depth, Set<Object> seen) {
        if (obj == null || depth > 3 || !seen.add(obj)) return false;
        String cn = obj.getClass().getName();
        if (!cn.startsWith("X.") && !cn.startsWith("com.instagram.")) return false;
        for (Class<?> c = obj.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                f.setAccessible(true);
                Object v;
                try { v = f.get(obj); } catch (Throwable e) { continue; }
                if (id.equals(v)) return true;
                if (v != null && !(v instanceof String) && !f.getType().isPrimitive() && carriesId(v, id, depth + 1, seen)) return true;
            }
        }
        return false;
    }

    /** "Unsent" mark on the rows of retained messages (#222). Matched by message id against the
     *  session retention set, and - so the mark survives a refresh/restart that wiped that set but
     *  left the bubble in IG's cache - by body text against this thread's durable UnsentLog. */
    private void installMarker(DexKitBridge bridge, ClassLoader classLoader) {
        final UnsentMessageResolver resolver = ownership;
        UnsentMarkerHook.install(bridge, classLoader, resolver.messageType(), new UnsentMarkerHook.Matcher() {
            @Override public boolean any() {
                return retained.size() > 0 || !durableIds().isEmpty();
            }
            @Override public boolean retained(Object message) {
                String id = resolver.identityOf(message);
                if (id == null) return false;
                if (retained.containsMessage(id)) return true;
                // Durable fallback: a kept bubble whose session record is gone (post-restart) is
                // still marked when its message id is in the saved unsent history.
                return durableIds().contains(id);
            }
        });
    }

    // All saved unsent message ids, cached and rebuilt when a new one is logged. Lets the "Unsent"
    // mark re-apply after a restart by exact message id (globally unique, so no cross-thread false
    // positive and no dependency on the flaky current-thread id) without a per-row disk read.
    private static volatile java.util.Set<String> durableIdsCache;
    private static volatile boolean durableIdsDirty = true;

    private static java.util.Set<String> durableIds() {
        if (!FeatureFlags.keepUnsentMessages || !FeatureFlags.keepUnsentInChat) return Collections.emptySet();
        java.util.Set<String> cached = durableIdsCache;
        if (cached != null && !durableIdsDirty) return cached;
        java.util.Set<String> set = new java.util.HashSet<>();
        try {
            for (ps.reso.instaeclipse.utils.ghost.UnsentLog.Entry e
                    : ps.reso.instaeclipse.utils.ghost.UnsentLog.getAll())
                if (e.id != null && !e.id.isEmpty()) set.add(e.id);
        } catch (Throwable ignored) {}
        durableIdsCache = set;
        durableIdsDirty = false;
        return set;
    }
}
