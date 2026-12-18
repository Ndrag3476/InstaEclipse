package ps.reso.instaeclipse.ui.screens;

import android.graphics.Color;
import android.os.Bundle;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.tabs.TabLayout;

import java.util.List;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.ui.kit.Row;
import ps.reso.instaeclipse.ui.kit.RowGroup;
import ps.reso.instaeclipse.ui.kit.SubScreenActivity;
import ps.reso.instaeclipse.ui.kit.Ui;
import ps.reso.instaeclipse.utils.core.Supporters;

/** The people who support the project: one-time tips in one tab, the monthly tiers in the other. */
public final class SupportersActivity extends SubScreenActivity {
    private static final String TAB = "tab";
    private TabLayout tabs;

    @NonNull @Override protected CharSequence title() { return getString(R.string.supporters_title); }

    @Override
    protected void build(@NonNull LinearLayout screen, @Nullable Bundle state) {
        tabs = new TabLayout(this);
        tabs.setBackgroundColor(Color.TRANSPARENT);
        tabs.addTab(tabs.newTab().setText(R.string.supporters_tab_tips));
        tabs.addTab(tabs.newTab().setText(R.string.supporters_tab_monthly));
        screen.addView(tabs, Ui.matchWrap());
        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = Ui.matchWrap();
        lp.topMargin = Ui.dp(this, 16);
        screen.addView(names, lp);
        Ui.note(Ui.section(screen, null), getString(R.string.supporters_how));

        Supporters people = Supporters.load(this);
        tabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override public void onTabSelected(TabLayout.Tab tab) { show(names, people, tab.getPosition()); }
            @Override public void onTabUnselected(TabLayout.Tab tab) { }
            @Override public void onTabReselected(TabLayout.Tab tab) { }
        });
        int at = state == null ? 0 : state.getInt(TAB);
        show(names, people, at);
        tabs.selectTab(tabs.getTabAt(at));
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt(TAB, Math.max(0, tabs.getSelectedTabPosition()));
    }

    private void show(LinearLayout into, Supporters people, int tab) {
        into.removeAllViews();
        if (tab == 0) {
            names(Ui.section(into, null), people.in(Supporters.Tier.SUPPORTER));
        } else {
            for (Supporters.Tier tier : new Supporters.Tier[]{Supporters.Tier.PICKER, Supporters.Tier.GOLD}) {
                names(Ui.section(into, tier.title), people.in(tier));
            }
        }
    }

    private void names(RowGroup group, List<Supporters.Person> people) {
        if (people.isEmpty()) group.addView(new Row(this).title(R.string.supporters_empty));
        for (Supporters.Person p : people) group.addView(new Row(this).title(p.name).support(p.project));
    }
}
