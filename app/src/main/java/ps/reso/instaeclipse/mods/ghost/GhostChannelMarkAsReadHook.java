package ps.reso.instaeclipse.mods.ghost;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import ps.reso.instaeclipse.compat.XC_MethodHook;
import ps.reso.instaeclipse.compat.XposedBridge;
import ps.reso.instaeclipse.compat.XposedHelpers;
import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.utils.feature.FeatureFlags;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.ModuleLog;

public class GhostChannelMarkAsReadHook {

    private static final String CHANNEL_TAG = "ie_channel_seen";

    // Cached once on first use - resource IDs are constant for a given app install.
    private static volatile int sCachedSeenStateId = 0;
    private static volatile int sCachedHeaderButtonsId = 0;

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
                    Context context = view.getContext();

                    // Cached, including "not found" (a miss used to be looked up on every attach).
                    sCachedSeenStateId = ps.reso.instaeclipse.utils.ui.ResIds.id(context, "seen_state_text");

                    if (sCachedSeenStateId == 0 || view.getId() != sCachedSeenStateId) return;
                    if (!(view instanceof TextView seenTextView)) return;

                    sCachedHeaderButtonsId = ps.reso.instaeclipse.utils.ui.ResIds.id(context, "header_right_buttons");

                    if (sCachedHeaderButtonsId != 0) {
                        View container = view.getRootView().findViewById(sCachedHeaderButtonsId);
                        if (container instanceof ViewGroup viewGroup) {
                            for (int i = 0; i < viewGroup.getChildCount(); i++) {
                                CharSequence description = viewGroup.getChildAt(i).getContentDescription();
                                if (description != null) {
                                    String descStr = description.toString().toLowerCase(java.util.Locale.ROOT);
                                    if (descStr.contains("audio call") ||
                                            descStr.contains("video call") ||
                                            descStr.contains("blend")) {
                                        return;
                                    }
                                }
                            }
                        }
                    }
                    updateChannelSeen(seenTextView);
                }
            });
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse): Channel seen hook failed: " + t.getMessage());
        }
    }

    private void updateChannelSeen(TextView textView) {
        // Prevent multiple listeners/updates
        if (textView.getTag() != null && textView.getTag().equals(CHANNEL_TAG)) return;
        textView.setTag(CHANNEL_TAG);

        // Make it look interactive
        textView.setTextColor(Color.CYAN); // Distinguish it as a "modded" element

        textView.setOnClickListener(v -> {
            triggerChannelSeen(textView);
        });

        // Optional: Append a ghost emoji to indicate it's modded
        String currentText = textView.getText().toString();
        if (!currentText.contains("👻")) {
            textView.setText(currentText + " 👻");
        }
    }

    private void triggerChannelSeen(View view) {
        try {
            Context ctx = view.getContext();
            @SuppressLint("DiscouragedApi")
            int messageListId = ctx.getResources().getIdentifier("message_list", "id", ctx.getPackageName());

            View root = view.getRootView();
            View messageList = root.findViewById(messageListId);

            // The channel is already read on this phone, so Instagram may not call the seen
            // sender again on scroll: send the held-back "Seen" for it directly.
            GhostDMSeenHook.sendHeldBackSeen(ps.reso.instaeclipse.utils.ghost.CurrentThreadTracker.currentThreadId());

            if (messageList instanceof ViewGroup group) {
                group.scrollBy(0, 100_000);

                // Let seen through for this scroll only; the user's setting is never written.
                ps.reso.instaeclipse.utils.ghost.GhostSeenBypass.Window window =
                        ps.reso.instaeclipse.utils.ghost.GhostSeenBypass.begin();
                try {
                    group.scrollBy(0, -300);
                } catch (RuntimeException e) {
                    window.close();
                    throw e;
                }

                view.postDelayed(() -> {
                    try {
                        group.scrollBy(0, 300);
                    } finally {
                        window.close();
                    }
                    ps.reso.instaeclipse.utils.toast.IeToast.makeText(ctx, I18n.t(ctx, R.string.ig_toast_channel_seen_sent), Toast.LENGTH_SHORT).show();
                }, 400);
            }
        } catch (Exception e) {
            ModuleLog.line("(InstaEclipse): mark as read failed: " + e);
        }
    }
}