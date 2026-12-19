package ps.reso.instaeclipse.ui.screens;

import android.content.Intent;
import android.os.Bundle;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import ps.reso.instaeclipse.BuildConfig;
import ps.reso.instaeclipse.utils.core.CompanionPrefs;
import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.ui.kit.Row;
import ps.reso.instaeclipse.ui.kit.RowGroup;
import ps.reso.instaeclipse.ui.kit.SubScreenActivity;
import ps.reso.instaeclipse.ui.kit.Ui;
import ps.reso.instaeclipse.utils.core.Credits;
import ps.reso.instaeclipse.utils.core.RepoLinks;
import ps.reso.instaeclipse.utils.update.UpdateManagerActivity;
import ps.reso.instaeclipse.utils.update.UpdateSource;

/** Version, updates, source and the people behind InstaEclipse. */
public final class AboutActivity extends SubScreenActivity {

    @NonNull @Override protected CharSequence title() { return getString(R.string.help_about_credits); }

    @Override
    protected void build(@NonNull LinearLayout screen, @Nullable Bundle state) {
        screen.addView(header(), Ui.matchWrap());

        RowGroup app = Ui.section(screen, null);
        app.addView(new Row(this).title(R.string.about_version_row)
                .support(getString(R.string.menu_tested_with, CompanionPrefs.testedWith(this)))
                .end(CompanionPrefs.version(this)));
        if (UpdateSource.available()) {
            app.addView(new Row(this).title(R.string.about_updates)
                    .opens(() -> startActivity(new Intent(this, UpdateManagerActivity.class))));
        }
        if (RepoLinks.hasRepo()) {
            app.addView(new Row(this).title(R.string.about_source_row)
                    .opens(() -> Ui.openUrl(this, RepoLinks.repoUrl())));
        }

        app.addView(new Row(this).icon(R.drawable.ic_telegram_logo).title(R.string.about_telegram)
                .opens(() -> Ui.openUrl(this, RepoLinks.TELEGRAM_URL)));
        if (RepoLinks.hasDiscord()) {
            app.addView(new Row(this).icon(R.drawable.ic_discord_logo).title("Discord").opens(() -> Ui.openUrl(this, RepoLinks.DISCORD_URL)));
        } else {
            app.addView(new Row(this).icon(R.drawable.ic_discord_logo).title("Discord").support(R.string.discord_soon));
        }
        app.addView(new Row(this).icon(R.drawable.ic_kofi_logo).title(R.string.about_support).support(R.string.about_support_sub)
                .opens(() -> startActivity(new Intent(this, SupportActivity.class))));

        Ui.section(screen, getString(R.string.about_people)).addView(new Row(this)
                .picture(getApplicationInfo().loadIcon(getPackageManager())).title(Credits.OWNER.name)
                .support(R.string.about_owner_role).opens(() -> Ui.openUrl(this, Credits.OWNER.link())));
    }

    /** App icon, name and what it is. */
    private LinearLayout header() {
        LinearLayout box = new LinearLayout(this);
        box.setGravity(android.view.Gravity.CENTER_VERTICAL);
        box.setPaddingRelative(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 8));
        android.widget.ImageView icon = new android.widget.ImageView(this);
        icon.setImageDrawable(getApplicationInfo().loadIcon(getPackageManager()));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 64), Ui.dp(this, 64));
        lp.setMarginEnd(Ui.dp(this, 16));
        box.addView(icon, lp);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(Ui.text(this, R.style.TextAppearance_IE_M3_AppName, "InstaEclipse"), Ui.matchWrap());
        android.widget.TextView tag = Ui.text(this, R.style.TextAppearance_IE_M3_Note, getString(R.string.about_tagline));
        tag.setTextColor(ps.reso.instaeclipse.ui.glass.Appearance.color(this,
                com.google.android.material.R.attr.colorOnSurfaceVariant));
        texts.addView(tag, Ui.matchWrap());
        box.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        return box;
    }
}
