package ps.reso.instaeclipse.ui.screens;

import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.button.MaterialButton;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.ui.kit.RowGroup;
import ps.reso.instaeclipse.ui.kit.SubScreenActivity;
import ps.reso.instaeclipse.ui.kit.Ui;
import ps.reso.instaeclipse.utils.core.RepoLinks;

/** Ko-fi and the way to the names. What each tier gives is on the Ko-fi page itself. */
public final class SupportActivity extends SubScreenActivity {

    @NonNull @Override protected CharSequence title() { return getString(R.string.about_support); }

    @Override
    protected void build(@NonNull LinearLayout screen, @Nullable Bundle state) {
        RowGroup group = Ui.section(screen, null);
        LinearLayout card = new LinearLayout(this);
        card.setGravity(Gravity.CENTER_VERTICAL);
        int pad = Ui.dp(this, 16);
        card.setPadding(pad, pad, pad, pad);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_kofi_logo);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48));
        lp.setMarginEnd(pad);
        card.addView(logo, lp);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(Ui.text(this, R.style.TextAppearance_IE_M3_Status, "Ko-fi"), Ui.matchWrap());
        texts.addView(Ui.text(this, R.style.TextAppearance_IE_M3_Support, getString(R.string.about_support_sub)), Ui.matchWrap());
        card.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        group.addView(card, Ui.matchWrap());

        Ui.mainAction(screen, getString(R.string.supporters_open), () -> Ui.openUrl(this, RepoLinks.SUPPORT_URL));
        MaterialButton names = Ui.button(this, getString(R.string.supporters_title), false,
                () -> startActivity(new Intent(this, SupportersActivity.class)));
        names.setMinHeight(Ui.dp(this, 56));
        LinearLayout.LayoutParams nlp = Ui.matchWrap();
        nlp.topMargin = Ui.dp(this, 8);
        screen.addView(names, nlp);
    }
}
