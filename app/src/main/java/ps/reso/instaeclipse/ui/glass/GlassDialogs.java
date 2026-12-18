package ps.reso.instaeclipse.ui.glass;

import android.content.Context;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import ps.reso.instaeclipse.R;

/**
 * Companion-app dialog factory. All popups use the glass dialog overlay
 * ({@code ThemeOverlay.IE.Dialog.Glass}): a near-opaque dark surface with a hairline rim and
 * 24dp corners, so text keeps full contrast over whatever is behind it. The heavy backdrop-blur
 * "liquid" panel was dropped: over a busy list it read as a gray-on-gray smear (the nav pill's
 * shader glass is a different, purpose-built renderer). In-Instagram dialogs do not use this:
 * they keep the functional in-house sheet for stability inside the host app.
 */
public final class GlassDialogs {
    private GlassDialogs() { }

    public static MaterialAlertDialogBuilder builder(Context context) {
        // Material 3 style: fully stock Material dialog (the theme's
        // materialAlertDialogTheme, set by the Material overlay); Glass: glass overlay.
        if (Appearance.isMaterial3(context)) {
            return new MaterialAlertDialogBuilder(context);
        }
        return new MaterialAlertDialogBuilder(context, R.style.ThemeOverlay_IE_Dialog_Glass);
    }
}
