package ps.reso.instaeclipse.mods.ghost;

import ps.reso.instaeclipse.utils.toast.IeToast;

import android.app.Activity;
import android.content.res.Configuration;
import android.graphics.Color;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Map;
import java.util.WeakHashMap;
import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.compat.XposedHelpers;
import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.utils.dialog.DialogUtils;
import ps.reso.instaeclipse.utils.feature.FeatureCatalog;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.ghost.AlertPeople;
import ps.reso.instaeclipse.utils.ghost.CurrentConversation;
import ps.reso.instaeclipse.utils.ghost.PinnedThreads;
import ps.reso.instaeclipse.utils.ghost.HiddenThreads;
import ps.reso.instaeclipse.utils.ghost.HeaderGestureBinding;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.ModuleLog;
import ps.reso.instaeclipse.utils.ui.ResIds;

/** One owner for optional shortcuts and the non-destructive title gesture. */
public final class ConversationMenuHook {
    private static final String HIDE = "ie_hidechat_btn", UNSENT = "ie_unsent_btn";
    private static final int BUTTON_SIZE_DP = 40; // header shortcut button size
    private static final int BUTTON_PAD_DP = 9; // header shortcut button padding
    private static final Map<Activity, Registration> registrations = new WeakHashMap<>();
    private static final Map<View, WeakReference<Registration>> titles = new WeakHashMap<>();
    private static boolean installed;

    public static synchronized void install() {
        if (installed) return;
        installed = true;
        // Hook the actual superclass callback; inherited methods and renamed Activities work too.
        XposedBridge.hookAllMethods(Activity.class, "onPostResume", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                Activity a = (Activity) p.thisObject;
                if (!ps.reso.instaeclipse.utils.core.CommonUtils.SUPPORTED_PACKAGES.contains(a.getPackageName())) return;
                register(a);
            }
        });
        XC_MethodHook release = new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                ThreadHeaderMenu.close((Activity) p.thisObject);
                Registration r = registrations.remove((Activity) p.thisObject);
                if (r != null) r.release();
            }
        };
        XposedBridge.hookAllMethods(Activity.class, "onPause", release);
        XposedBridge.hookAllMethods(Activity.class, "onDestroy", release);
        // No replacement native click/long-click listener is ever installed.
        XposedBridge.hookAllMethods(View.class, "performLongClick", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                View v = (View) p.thisObject;
                WeakReference<Registration> ref = titles.get(v);
                Registration registration = ref == null ? null : ref.get();
                if (registration == null || !registration.gesture.accepts(v)) return;
                Activity a = registration.activity.get();
                if (a == null) return;
                show(a);
                p.setResult(true);
            }
        });
    }

    public static void refreshAll() {
        for (Registration r : new ArrayList<>(registrations.values())) {
            Activity a = r.activity.get();
            if (a != null) a.runOnUiThread(r::scan);
        }
    }

    private static void register(Activity a) {
        Registration old = registrations.remove(a);
        if (old != null) old.release();
        if (a.isFinishing() || a.isDestroyed() || a.getWindow() == null) return;
        Registration r = new Registration(a);
        registrations.put(a, r);
        a.getWindow().getDecorView().getViewTreeObserver().addOnGlobalLayoutListener(r);
        r.scan();
    }

    private static boolean hasNativeLongClick(View v) {
        try {
            Object info = XposedHelpers.getObjectField(v, "mListenerInfo");
            return info != null && XposedHelpers.getObjectField(info, "mOnLongClickListener") != null;
        } catch (Throwable ignored) { return true; } // Uninspectable listener: preserve native behavior.
    }

    private static View find(Activity a, String name) {
        int id = ResIds.id(a, name);
        return id == 0 ? null : a.findViewById(id);
    }

    private static View findInHeader(Activity a, View header, String name) {
        int id = ResIds.id(a, name);
        return id == 0 ? null : header.findViewById(id);
    }

    private static boolean inside(View child, View ancestor) {
        for (View v = child; v != null; v = v.getParent() instanceof View ? (View) v.getParent() : null)
            if (v == ancestor) return true;
        return false;
    }

    private static final class Registration implements ViewTreeObserver.OnGlobalLayoutListener {
        final WeakReference<Activity> activity;
        final WeakReference<View> decor;
        /** A shortcut may be in this window: only then is it worth looking for one to take out. */
        boolean mayHaveShortcut;
        /** The header whose menu was last given our rows, and which rows those were. */
        WeakReference<View> menuHeader = new WeakReference<>(null);
        int menuRows;
        final HeaderGestureBinding<View> gesture = new HeaderGestureBinding<>(
                new HeaderGestureBinding.Access<View>() {
                    @Override public View parent(View view) {
                        return view.getParent() instanceof View ? (View) view.getParent() : null;
                    }
                    @Override public boolean clickable(View view) { return view.isClickable(); }
                    @Override public boolean longClickable(View view) { return view.isLongClickable(); }
                    @Override public boolean nativeLongClick(View view) { return hasNativeLongClick(view); }
                    @Override public boolean usable(View view) {
                        return view.isAttachedToWindow() && view.isShown();
                    }
                    @Override public void setLongClickable(View view, boolean value) { view.setLongClickable(value); }
                }, new HeaderGestureBinding.Observer<View>() {
                    @Override public void acquired(View view) { titles.put(view, new WeakReference<>(Registration.this)); }
                    @Override public void released(View view) { titles.remove(view); }
                });
        Registration(Activity a) {
            activity = new WeakReference<>(a);
            decor = new WeakReference<>(a.getWindow().getDecorView());
        }
        @Override public void onGlobalLayout() { scan(); }
        void scan() {
            Activity a = activity.get();
            View root = decor.get();
            if (a == null || root == null || a.isDestroyed() || a.isFinishing()) { release(); return; }
            View header = find(a, "direct_thread_header");
            if (header == null || !header.isShown()) {
                releaseTitleReference();
                // Runs on every layout of every screen: no walk of the whole window unless needed.
                if (mayHaveShortcut) {
                    remove(root, HIDE); remove(root, UNSENT);
                    mayHaveShortcut = false;
                }
                return;
            }
            mayHaveShortcut = true;
            syncMenu(a, header);
            View next = findInHeader(a, header, "header_title");
            if (next == null) next = findInHeader(a, header, "thread_title");
            if (next == null) next = findInHeader(a, header, "action_bar_title");
            // The helper claims the existing native tap target without replacing any listener.
            gesture.update(next, header, FeatureFlags.hideSpecificChats || FeatureFlags.keepUnsentMessages
                    || hasExtras() || FeatureCatalog.num("chat_options_place") != 0);
            shortcut(a, root, header, HIDE,
                    FeatureFlags.hideSpecificChats && FeatureFlags.showHideChatButton,
                    R.drawable.ic_eye_off, R.string.ie_hide_this_chat);
            shortcut(a, root, header, UNSENT,
                    FeatureFlags.keepUnsentMessages && FeatureFlags.showDeletedMessagesButton,
                    R.drawable.ic_delete, R.string.ie_view_deleted_for_chat);
        }
        /** The chat menu has its button as soon as one of these is on, whatever else is. */
        void syncMenu(Activity a, View header) {
            boolean extras = hasExtras();
            int rows = (extras ? 8 : 0) | (FeatureFlags.keepUnsentMessages ? 1 : 0) | (FeatureFlags.hideSpecificChats ? 2 : 0)
                    | (FeatureFlags.voiceMessagesList ? 4 : 0);
            if (menuHeader.get() == header && menuRows == rows) return;
            menuHeader = new WeakReference<>(header);
            menuRows = rows;
            // Only the row's place: fill() gives it its label and action when the menu opens.
            if ((rows & 1) != 0) ThreadHeaderMenu.add(a, "unsent", "", () -> {}); else ThreadHeaderMenu.remove(a, "unsent");
            if ((rows & 2) != 0) ThreadHeaderMenu.add(a, "hide", "", () -> {}); else ThreadHeaderMenu.remove(a, "hide");
            if (extras) ThreadHeaderMenu.add(a, "pin", "", () -> {}); else ThreadHeaderMenu.remove(a, "pin");
            // 459's chat never reaches the thread tracker that adds this row elsewhere.
            if ((rows & 4) != 0) VoiceMessagesHook.addToHeaderMenu(a); else ThreadHeaderMenu.remove(a, "voice");
        }
        void releaseTitleReference() { gesture.release(); }
        void release() {
            releaseTitleReference();
            View root = decor.get();
            if (root != null) {
                ViewTreeObserver observer = root.getViewTreeObserver();
                if (observer.isAlive()) observer.removeOnGlobalLayoutListener(this);
                remove(root, HIDE); remove(root, UNSENT);
            }
        }
    }

    private static void remove(View root, String tag) {
        View existing;
        while ((existing = root.findViewWithTag(tag)) != null) {
            if (!(existing.getParent() instanceof ViewGroup)) return;
            existing.setOnClickListener(null);
            ((ViewGroup) existing.getParent()).removeView(existing);
        }
    }

    private static void shortcut(Activity a, View root, View header, String tag,
                                 boolean show, int iconRes, int labelRes) {
        if (!show) { remove(root, tag); return; }
        if (root.findViewWithTag(tag) != null) return;
        View targetView = findInHeader(a, header, "header_right_buttons");
        if (targetView == null) targetView = findInHeader(a, header, "action_bar_end_action_buttons");
        if (!(targetView instanceof LinearLayout)) {
            View back = findInHeader(a, header, "header_left_button");
            if (back == null) back = findInHeader(a, header, "action_bar_button_back");
            targetView = back != null && back.getParent() instanceof LinearLayout
                    ? (View) back.getParent() : null;
        }
        if (!(targetView instanceof LinearLayout) || !targetView.isShown() || !inside(targetView, header)) return;
        LinearLayout target = (LinearLayout) targetView;
        int color = (a.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES ? Color.WHITE : Color.BLACK;
        android.graphics.drawable.Drawable icon = DialogUtils.moduleIcon(iconRes, color);
        if (icon == null) return; // Never create an invisible focus/click target.
        ImageView button = new ImageView(a);
        button.setTag(tag);
        button.setImageDrawable(icon);
        button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int size = Math.round(BUTTON_SIZE_DP * a.getResources().getDisplayMetrics().density);
        int pad = Math.round(BUTTON_PAD_DP * a.getResources().getDisplayMetrics().density);
        button.setPadding(pad, pad, pad, pad);
        button.setContentDescription(I18n.t(a, labelRes));
        button.setFocusable(true);
        button.setOnClickListener(v -> {
            if (UNSENT.equals(tag)) showDeleted(a); else show(a);
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
        // Centre it like IG's own buttons; a taller row would leave it stuck to the top.
        lp.gravity = android.view.Gravity.CENTER_VERTICAL;
        target.addView(button, lp);
    }

    /** Everything our menu offers for the open chat (also reached by holding the chat's name). */
    public static void show(Activity a) {
        ThreadHeaderMenu.open(a);
    }

    /** Puts View deleted messages and Hide / Unhide this chat into the menu that is about to open. */
    static void fill(Activity a, Map<String, ThreadHeaderMenu.Entry> menu) {
        menu.remove("unsent");
        menu.remove("hide");
        for (String key : new String[]{"pin", "alerts", "sound"}) menu.remove(key);
        CurrentConversation.Snapshot snapshot = CurrentConversation.resolve(a);
        boolean hidden = snapshot != null && HiddenThreads.isHidden(snapshot.accountId, snapshot.threadId);
        if (FeatureFlags.keepUnsentMessages)
            menu.put("unsent", new ThreadHeaderMenu.Entry(() -> I18n.t(a, R.string.ie_view_deleted_for_chat), () -> {
                if (snapshot == null) message(a, R.string.ig_hide_chat_no_thread);
                else if (!CurrentConversation.revalidate(a, snapshot)) message(a, R.string.ie_chat_changed);
                else DialogUtils.showThreadUnsent(a, snapshot.threadId, chatTitle(a));
            }));
        if (snapshot != null) extras(a, menu, snapshot);
        if (FeatureFlags.hideSpecificChats || hidden)
            menu.put("hide", new ThreadHeaderMenu.Entry(
                    () -> I18n.t(a, hidden ? R.string.ie_unhide_this_chat : R.string.ie_hide_this_chat),
                    () -> setHidden(a, snapshot, !hidden)));
    }

    /** Pin on this phone, alerts from this person and the chat's own sound. */
    private static void extras(Activity a, Map<String, ThreadHeaderMenu.Entry> menu, CurrentConversation.Snapshot chat) {
        if (FeatureCatalog.on("pin_more_chats")) {
            boolean pinned = PinnedThreads.isPinned(chat.accountId, chat.threadId);
            menu.put("pin", new ThreadHeaderMenu.Entry(() -> I18n.t(a, pinned ? R.string.chat_unpin : R.string.chat_pin), () -> {
                if (!CurrentConversation.revalidate(a, chat)) { message(a, R.string.ie_chat_changed); return; }
                PinnedThreads.set(chat.accountId, chat.threadId, !pinned);
                HideChatsHook.refreshAccount(chat.accountId);
                message(a, pinned ? R.string.chat_unpinned : R.string.chat_pinned);
            }));
        }
        if (FeatureCatalog.on("typing_alerts") || FeatureCatalog.on("online_alerts")) {
            String[] names = {chatTitle(a), ps.reso.instaeclipse.utils.ghost.ThreadNames.resolve(chat.threadId), chat.threadId};
            boolean on = AlertPeople.wants(names);
            menu.put("alerts", new ThreadHeaderMenu.Entry(() -> I18n.t(a, on ? R.string.chat_alerts_off : R.string.chat_alerts_on), () -> {
                AlertPeople.set(!on, names);
                message(a, on ? R.string.chat_alerts_now_off : R.string.chat_alerts_now_on);
            }));
        }
        if (FeatureCatalog.on("conversation_sounds"))
            menu.put("sound", new ThreadHeaderMenu.Entry(() -> I18n.t(a, R.string.chat_sound), () -> DialogUtils.showChatSound(a, chat.threadId)));
    }

    /** Whether the chat menu has something to offer from the switches above. */
    private static boolean hasExtras() {
        return FeatureCatalog.on("pin_more_chats") || FeatureCatalog.on("typing_alerts") || FeatureCatalog.on("online_alerts")
                || FeatureCatalog.on("conversation_sounds");
    }

    private static void setHidden(Activity a, CurrentConversation.Snapshot snapshot, boolean hide) {
        if (snapshot == null) { message(a, R.string.ig_hide_chat_no_thread); return; }
        if (!CurrentConversation.revalidate(a, snapshot)) { message(a, R.string.ie_chat_changed); return; }
        ps.reso.instaeclipse.utils.ghost.HiddenThreadStore.Result result =
                HiddenThreads.setHidden(snapshot.accountId, snapshot.threadId, chatTitle(a), hide);
        if (!result.success) { message(a, R.string.ie_hidden_save_failed); return; }
        HideChatsHook.refreshAccount(snapshot.accountId);
        message(a, hide ? R.string.ig_hide_chat_hidden : R.string.ig_hide_chat_unhidden);
        if (hide) a.onBackPressed();
    }

    private static void showDeleted(Activity a) {
        CurrentConversation.Snapshot snapshot = CurrentConversation.resolve(a);
        if (!FeatureFlags.keepUnsentMessages || snapshot == null
                || !CurrentConversation.revalidate(a, snapshot)) {
            message(a, R.string.ig_hide_chat_no_thread); return;
        }
        DialogUtils.showThreadUnsent(a, snapshot.threadId, chatTitle(a));
    }

    private static void message(Activity a, int resource) {
        if (a != null) IeToast.makeText(a, I18n.t(a, resource), Toast.LENGTH_LONG).show();
    }

    /** The open chat's name from its header, so lists are titled by person, not thread id. */
    static String chatTitle(Activity a) {
        View title = find(a, "header_title");
        if (title == null) title = find(a, "thread_title");
        String shown = title instanceof TextView ? ((TextView) title).getText().toString().trim() : "";
        if (!shown.isEmpty()) return shown;
        // Instagram's newer header is drawn by Compose and has no title View to read.
        CurrentConversation.Snapshot snapshot = CurrentConversation.resolve(a);
        return snapshot == null ? "" : ps.reso.instaeclipse.utils.ghost.ThreadNames.resolve(snapshot.threadId);
    }
}
