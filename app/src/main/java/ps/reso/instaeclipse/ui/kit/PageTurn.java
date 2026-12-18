package ps.reso.instaeclipse.ui.kit;

import android.animation.ObjectAnimator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.ui.glass.Motion;

/**
 * A step between two pages drawn by the same views. The old page fades out as a picture while the
 * new one slides in a little way underneath, so there is never an empty screen in between.
 */
public final class PageTurn {
    private static final long OUT_MS = 100, BESIDE_MS = 260;

    private final ViewGroup page;
    private BitmapDrawable old;

    private PageTurn(ViewGroup page) {
        this.page = page;
    }

    /** Call before the page gets its new content. */
    public static PageTurn from(@NonNull ViewGroup page) {
        PageTurn turn = new PageTurn(page);
        page.setTag(R.id.ie_page_turn, turn); // a step still waiting to start gives way to this one
        page.getOverlay().clear();
        for (int i = 0; i < page.getChildCount(); i++) settle(page.getChildAt(i));
        if (!page.isShown() || !page.isLaidOut() || page.getWidth() == 0 || page.getHeight() == 0) return turn;
        try {
            Bitmap picture = Bitmap.createBitmap(page.getWidth(), page.getHeight(), Bitmap.Config.ARGB_8888);
            page.draw(new Canvas(picture));
            turn.old = new BitmapDrawable(page.getResources(), picture);
            turn.old.setBounds(0, 0, page.getWidth(), page.getHeight());
        } catch (OutOfMemoryError | RuntimeException e) {
            turn.old = null; // the new page still slides in
        }
        return turn;
    }

    /** @param direction 1 for a step deeper, -1 for a step back, 0 for a page beside this one. */
    public void to(int direction) {
        if (!page.isShown()) return;
        boolean rtl = page.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        float from = Motion.dp(page.getContext(), 32) * direction * (rtl ? -1 : 1);
        for (int i = 0; i < page.getChildCount(); i++) {
            View v = page.getChildAt(i);
            if (v.getVisibility() != View.VISIBLE) continue;
            v.setAlpha(0f);
            v.setTranslationX(from);
        }
        if (old != null) page.getOverlay().add(old);
        // Building a page for the first time can take longer than the whole fade. The old page stays
        // up for that frame and the step starts on the one after it.
        page.postOnAnimation(() -> page.postOnAnimation(() -> start(direction)));
    }

    private void start(int direction) {
        if (page.getTag(R.id.ie_page_turn) != this) return;
        for (int i = 0; i < page.getChildCount(); i++) {
            View v = page.getChildAt(i);
            if (v.getVisibility() != View.VISIBLE) continue;
            v.animate().alpha(1f).translationX(0f)
                    .setDuration(Motion.scaledDuration(direction == 0 ? BESIDE_MS : Motion.SECTION_ENTER_MS))
                    .setInterpolator(Motion.EMPHASIZED).start();
        }
        if (old == null) return;
        BitmapDrawable picture = old;
        ObjectAnimator out = ObjectAnimator.ofInt(picture, "alpha", 255, 0);
        out.setDuration(Motion.scaledDuration(OUT_MS));
        out.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                page.getOverlay().remove(picture);
            }
        });
        out.start();
    }

    private static void settle(View v) {
        v.animate().cancel();
        v.setAlpha(1f);
        v.setTranslationX(0f);
    }
}
