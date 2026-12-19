package ps.reso.instaeclipse.ui.kit;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.materialswitch.MaterialSwitch;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.ui.glass.Appearance;

/** One list row of the companion: optional icon, title, optional second line, one thing at the end. */
@SuppressLint("ViewConstructor")
public final class Row extends LinearLayout {

    public interface OnToggle { void onToggle(boolean on); }

    private final LinearLayout texts;
    private final TextView title;
    @Nullable private TextView support;
    @Nullable private TextView end;
    @Nullable private MaterialSwitch toggle;
    private boolean silent;

    public Row(@NonNull Context ctx) {
        super(ctx);
        setGravity(Gravity.CENTER_VERTICAL);
        setMinimumHeight(Ui.dp(ctx, 56));
        setPaddingRelative(Ui.dp(ctx, 16), Ui.dp(ctx, 8), Ui.dp(ctx, 16), Ui.dp(ctx, 8));
        texts = new LinearLayout(ctx);
        texts.setOrientation(VERTICAL);
        title = Ui.text(ctx, R.style.TextAppearance_IE_M3_Row, "");
        texts.addView(title, Ui.matchWrap());
        addView(texts, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
    }

    public Row icon(@DrawableRes int res) {
        LayoutParams lp = new LayoutParams(Ui.dp(getContext(), 24), Ui.dp(getContext(), 24));
        lp.setMarginEnd(Ui.dp(getContext(), 16));
        addView(image(res, androidx.appcompat.R.attr.colorPrimary), 0, lp);
        return this;
    }

    /** A person's picture from a URL; a person icon until it loads, or when it can't. */
    public Row picture(@Nullable String url) {
        android.widget.ImageView v = image(R.drawable.m3_user, com.google.android.material.R.attr.colorOnSurfaceVariant);
        LayoutParams lp = new LayoutParams(Ui.dp(getContext(), 36), Ui.dp(getContext(), 36));
        lp.setMarginEnd(Ui.dp(getContext(), 14));
        addView(v, 0, lp);
        if (url != null) ps.reso.instaeclipse.utils.ui.AvatarLoader.load(url, v);
        return this;
    }

    /** A person: a round picture with their first letter until (or instead of) their photo. */
    public Row person(@Nullable String name, @Nullable String url) {
        ImageView v = Avatar.view(getContext(), name, url);
        LayoutParams lp = new LayoutParams(Ui.dp(getContext(), 40), Ui.dp(getContext(), 40));
        lp.setMarginEnd(Ui.dp(getContext(), 14));
        addView(v, 0, lp);
        return this;
    }

    /** A picture in its own colours. */
    public Row picture(@NonNull android.graphics.drawable.Drawable image) {
        android.widget.ImageView v = new android.widget.ImageView(getContext());
        v.setImageDrawable(image);
        LayoutParams lp = new LayoutParams(Ui.dp(getContext(), 36), Ui.dp(getContext(), 36));
        lp.setMarginEnd(Ui.dp(getContext(), 14));
        addView(v, 0, lp);
        return this;
    }

    /** A tighter row for long lists such as a side menu: less height, one line of title. */
    public Row dense() {
        setMinimumHeight(Ui.dp(getContext(), 44));
        setPaddingRelative(Ui.dp(getContext(), 12), Ui.dp(getContext(), 4), Ui.dp(getContext(), 12), Ui.dp(getContext(), 4));
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return this;
    }

    /** The picture view added by {@link #picture}, or null. */
    @Nullable public ImageView pictureView() {
        View v = getChildAt(0);
        return v instanceof ImageView && v != texts ? (ImageView) v : null;
    }

    public Row title(@NonNull CharSequence text) {
        title.setText(text);
        return this;
    }

    public Row title(int res) {
        return title(getContext().getString(res));
    }

    /** Second line; null or empty hides it. */
    public Row support(@Nullable CharSequence text) {
        boolean has = text != null && text.length() > 0;
        if (support == null) {
            if (!has) return this;
            support = Ui.text(getContext(), R.style.TextAppearance_IE_M3_Support, "");
            texts.addView(support, end != null && end.getParent() == texts ? 2 : 1, Ui.matchWrap());
        }
        support.setText(has ? text : "");
        support.setVisibility(has ? VISIBLE : GONE);
        return this;
    }

    public Row support(int res) {
        return support(getContext().getString(res));
    }

    /** Short state text at the end of the row, or under the title with large text; calling it again replaces the text. */
    public Row end(@NonNull CharSequence text) {
        if (end == null) {
            end = Ui.text(getContext(), R.style.TextAppearance_IE_M3_Support, text);
            if (Ui.largeText(getContext())) { // a line of its own, beside a second line if there is one
                texts.addView(end, 1, Ui.matchWrap());
                return this;
            }
            end.setMaxWidth(Ui.dp(getContext(), 170));
            LayoutParams lp = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMarginStart(Ui.dp(getContext(), 12));
            addView(end, lp);
        }
        end.setText(text);
        return this;
    }

    /** The row opens something. */
    public Row opens(@NonNull Runnable action) {
        LayoutParams lp = new LayoutParams(Ui.dp(getContext(), 20), Ui.dp(getContext(), 20));
        lp.setMarginStart(Ui.dp(getContext(), 8));
        addView(image(R.drawable.m3_go, com.google.android.material.R.attr.colorOnSurfaceVariant), lp);
        return tap(action);
    }

    public Row tap(@NonNull Runnable action) {
        setOnClickListener(v -> action.run());
        setAccessibilityDelegate(new AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(@NonNull View host, @NonNull AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(android.widget.Button.class.getName());
            }
        });
        return this;
    }

    /** The whole row is the switch: one touch target and one TalkBack item. */
    public Row toggle(boolean on, @NonNull OnToggle listener) {
        MaterialSwitch sw = new MaterialSwitch(getContext());
        toggle = sw;
        // The row is the touch target; the switch's own 48dp would make these rows taller than the rest.
        sw.setMinHeight(0);
        sw.setMinimumHeight(0);
        sw.setClickable(false);
        sw.setFocusable(false);
        sw.setBackground(null);
        sw.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        LayoutParams lp = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart(Ui.dp(getContext(), 16));
        addView(sw, lp);
        setChecked(on);
        sw.setOnCheckedChangeListener((b, checked) -> {
            if (!silent) listener.onToggle(checked);
        });
        setOnClickListener(v -> sw.toggle());
        setAccessibilityDelegate(new AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(@NonNull View host, @NonNull AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(android.widget.Switch.class.getName());
                info.setCheckable(true);
                info.setChecked(sw.isChecked());
            }
        });
        return this;
    }

    public boolean isChecked() {
        return toggle != null && toggle.isChecked();
    }

    /** Updates the switch without calling the listener. */
    public void setChecked(boolean on) {
        if (toggle == null || toggle.isChecked() == on) return;
        silent = true;
        toggle.setChecked(on);
        toggle.jumpDrawablesToCurrentState();
        silent = false;
    }

    /** A button at the end; with large text it moves under the words so neither is squeezed. */
    public MaterialButton button(@NonNull CharSequence label, boolean primary, @NonNull Runnable action) {
        MaterialButton b = Ui.button(getContext(), label, primary, action);
        LayoutParams lp = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (Ui.largeText(getContext())) {
            lp.topMargin = Ui.dp(getContext(), 8);
            texts.addView(b, lp);
        } else {
            lp.setMarginStart(Ui.dp(getContext(), 12));
            addView(b, lp);
        }
        int v = Ui.dp(getContext(), 12);
        setPaddingRelative(getPaddingStart(), v, v, v);
        return b;
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        setAlpha(enabled ? 1f : 0.45f);
        if (toggle != null) toggle.setEnabled(enabled);
    }

    /** Greyed out for good, with the reason; not faded, so the reason stays readable. */
    public Row unsupported(@androidx.annotation.StringRes int reason) {
        support(reason);
        setEnabled(false);
        setAlpha(1f);
        title.setTextColor(Appearance.color(getContext(), com.google.android.material.R.attr.colorOnSurfaceVariant));
        return this;
    }

    private ImageView image(@DrawableRes int res, int attr) {
        ImageView v = new ImageView(getContext());
        v.setImageResource(res);
        v.setImageTintList(ColorStateList.valueOf(Appearance.color(getContext(), attr)));
        v.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        return v;
    }
}
