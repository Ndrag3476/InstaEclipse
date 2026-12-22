package ps.reso.instaeclipse.fragments;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.fragment.app.Fragment;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import ps.reso.instaeclipse.MainActivity;
import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.ui.glass.GlassDialogs;
import ps.reso.instaeclipse.ui.kit.Row;
import ps.reso.instaeclipse.ui.kit.RowGroup;
import ps.reso.instaeclipse.ui.kit.TabPage;
import ps.reso.instaeclipse.ui.kit.Ui;
import ps.reso.instaeclipse.ui.screens.AboutActivity;
import ps.reso.instaeclipse.ui.screens.SupportActivity;
import ps.reso.instaeclipse.ui.screens.DefaultLinksActivity;
import ps.reso.instaeclipse.utils.core.RepoLinks;
import ps.reso.instaeclipse.utils.patcher.PatcherActivity;

/** Answers to the usual problems, how to set things up, and where to ask. */
public class HelpFragment extends Fragment {

    /** JingMatrix's LSPosed, now called Vector. */
    private static final String VECTOR_URL = "https://github.com/JingMatrix/Vector/releases/latest";

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        Context ctx = requireContext();
        TabPage page = new TabPage(ctx, getString(R.string.help));

        // How the menu inside Instagram opens: the Search tab is held (see UIHookManager.applySearchHook).
        Ui.section(page.screen, null).addView(new Row(ctx).icon(R.drawable.m3_menu).title(R.string.qa_menu_title)
                .support(R.string.qa_menu_sub));

        RowGroup wrong = Ui.section(page.screen, getString(R.string.help_wrong));
        question(wrong, R.string.help_crash, R.string.help_crash_body, R.string.help_open_logs, this::openLogs);
        question(wrong, R.string.help_not_loading, R.string.help_not_loading_body, R.string.patch_title,
                () -> open(PatcherActivity.class));
        question(wrong, R.string.help_one, R.string.help_one_body, 0, null);
        question(wrong, R.string.help_text, R.string.help_text_body, 0, null);
        question(wrong, R.string.help_stuck, R.string.help_stuck_body, R.string.help_telegram,
                () -> Ui.openUrl(ctx, RepoLinks.TELEGRAM_URL));

        RowGroup setup = Ui.section(page.screen, getString(R.string.help_setup));
        setup.addView(new Row(ctx).icon(R.drawable.m3_help).title(R.string.help_vector)
                .support(R.string.help_vector_sub).opens(() -> Ui.openUrl(ctx, VECTOR_URL)));
        setup.addView(new Row(ctx).icon(R.drawable.m3_lock).title(R.string.help_patch)
                .support(R.string.help_patch_sub).opens(() -> open(PatcherActivity.class)));
        setup.addView(new Row(ctx).icon(R.drawable.m3_link).title(R.string.links_title)
                .support(R.string.help_links_sub).opens(() -> open(DefaultLinksActivity.class)));
        setup.addView(new Row(ctx).icon(R.drawable.m3_tune).title(R.string.help_dev)
                .support(R.string.help_dev_sub)
                .opens(() -> answer(R.string.help_dev, R.string.help_dev_body, 0, null)));

        RowGroup community = Ui.section(page.screen, getString(R.string.help_community_label));
        community.addView(new Row(ctx).icon(R.drawable.ic_telegram_logo).title(R.string.help_telegram)
                .opens(() -> Ui.openUrl(ctx, RepoLinks.TELEGRAM_URL)));
        if (RepoLinks.hasDiscord()) {
            community.addView(new Row(ctx).icon(R.drawable.ic_discord_logo).title("Discord")
                    .opens(() -> Ui.openUrl(ctx, RepoLinks.DISCORD_URL)));
        } else {
            community.addView(new Row(ctx).icon(R.drawable.ic_discord_logo).title("Discord").support(R.string.discord_soon));
        }
        community.addView(new Row(ctx).icon(R.drawable.m3_warn).title(R.string.help_report)
                .opens(() -> Ui.openUrl(ctx, RepoLinks.reportUrl())));
        community.addView(new Row(ctx).icon(R.drawable.ic_kofi_logo).title(R.string.about_support)
                .support(R.string.about_support_sub).opens(() -> open(SupportActivity.class)));
        community.addView(new Row(ctx).icon(R.drawable.m3_info).title(R.string.help_about_credits)
                .opens(() -> open(AboutActivity.class)));
        return page.root;
    }

    private void question(RowGroup group, @StringRes int question, @StringRes int answer,
                          @StringRes int action, @Nullable Runnable run) {
        group.addView(new Row(requireContext()).title(question)
                .opens(() -> answer(question, answer, action, run)));
    }

    private void answer(@StringRes int title, @StringRes int body, @StringRes int action, @Nullable Runnable run) {
        MaterialAlertDialogBuilder b = GlassDialogs.builder(requireContext()).setTitle(title).setMessage(body)
                .setPositiveButton(android.R.string.ok, null);
        if (run != null) b.setNeutralButton(action, (d, w) -> run.run());
        b.show();
    }

    private void open(Class<?> screen) {
        startActivity(new Intent(requireContext(), screen));
    }

    private void openLogs() {
        if (getActivity() instanceof MainActivity) ((MainActivity) getActivity()).selectTab(R.id.nav_logs);
    }
}
