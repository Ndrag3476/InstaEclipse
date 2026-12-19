package ps.reso.instaeclipse.utils.dialog;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.EditText;
import android.widget.Toast;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.utils.i18n.I18n;
import ps.reso.instaeclipse.utils.log.ModuleLog;

/**
 * "Select text": shows a text read-only but selectable, so part of a comment, caption or bio can
 * be copied. Copy selected copies the marked part (all of it when nothing is marked), Copy all the
 * whole text. Shared by the comment, caption and profile menus.
 */
public final class TextSelectDialog {

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private TextSelectDialog() {}

    public static void show(Context ctx, String text) {
        if (ctx == null || text == null || text.isEmpty()) return;
        MAIN.post(() -> {
            try {
                IeDialog dlg = new IeDialog(ctx).title(I18n.t(ctx, R.string.ig_comment_select_title));
                final EditText et = dlg.selectableText(text, 12);
                dlg.secondary(I18n.t(ctx, R.string.ig_mention_copy_all), () -> copy(ctx, text));
                dlg.primary(I18n.t(ctx, R.string.ig_comment_copy_selected), () -> {
                    int s = Math.min(et.getSelectionStart(), et.getSelectionEnd());
                    int e = Math.max(et.getSelectionStart(), et.getSelectionEnd());
                    copy(ctx, (s >= 0 && e > s && e <= text.length()) ? text.substring(s, e) : text);
                });
                dlg.show();
                et.requestFocus();
            } catch (Throwable t) {
                ModuleLog.line("(InstaEclipse | SelectText) ❌ dialog: " + t);
            }
        });
    }

    /** Puts {@code text} on the clipboard and says so. */
    public static void copy(Context ctx, String text) {
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) return;
            cm.setPrimaryClip(ClipData.newPlainText("InstaEclipse", text));
            MAIN.post(() -> ps.reso.instaeclipse.utils.toast.IeToast.makeText(ctx,
                    I18n.t(ctx, R.string.ig_toast_comment_copied), Toast.LENGTH_SHORT).show());
        } catch (Throwable t) {
            ModuleLog.line("(InstaEclipse | SelectText) ❌ copy: " + t);
        }
    }
}
