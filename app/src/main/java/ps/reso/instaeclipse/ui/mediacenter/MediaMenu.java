package ps.reso.instaeclipse.ui.mediacenter;

import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;

import java.util.List;
import java.util.Objects;

import ps.reso.instaeclipse.R;
import ps.reso.instaeclipse.mediacenter.MediaIndexDb;
import ps.reso.instaeclipse.mediacenter.MediaItem;
import ps.reso.instaeclipse.mediacenter.MediaName;
import ps.reso.instaeclipse.mediacenter.MediaQuery;
import ps.reso.instaeclipse.ui.kit.Row;
import ps.reso.instaeclipse.ui.kit.RowGroup;
import ps.reso.instaeclipse.ui.kit.Ui;

/**
 * The Media Center's side menu: everything, the locked folder, each type, each collection and
 * each person, with how many files each has, then the Media Center's options. Choosing a place
 * narrows the grid; the filter chips (photos, videos, audio...) still work inside it.
 */
final class MediaMenu {

    /** What the menu asks the screen to do. */
    interface Host {
        /** Show this place (the options' type, person, collection or locked folder). */
        void choose(@NonNull MediaQuery.Options place);
        void newCollection();
        void editCollection(@NonNull MediaIndexDb.Collection c);
        /** Adds the screen's own options (sort, gallery, mini player, files) at the end. */
        void options(@NonNull LinearLayout menu);
    }

    private static final MediaName.Source[] TYPES = {
            MediaName.Source.POST, MediaName.Source.REEL, MediaName.Source.STORY, MediaName.Source.HIGHLIGHT,
            MediaName.Source.INSTANT, MediaName.Source.COMMENT, MediaName.Source.DM, MediaName.Source.PROFILE,
            MediaName.Source.OTHER};

    private MediaMenu() {}

    static int typeName(MediaName.Source s) {
        switch (s) {
            case POST: return R.string.mc_menu_posts;
            case REEL: return R.string.mc_menu_reels;
            case STORY: return R.string.mc_menu_stories;
            case HIGHLIGHT: return R.string.mc_menu_highlights;
            case INSTANT: return R.string.mc_menu_instants;
            case COMMENT: return R.string.mc_menu_comments;
            case DM: return R.string.mc_menu_dms;
            case PROFILE: return R.string.mc_menu_profiles;
            default: return R.string.mc_menu_other;
        }
    }

    private static int typeIcon(MediaName.Source s) {
        switch (s) {
            case REEL: return R.drawable.m3_reel;
            case STORY: case HIGHLIGHT: return R.drawable.m3_story;
            case INSTANT: return R.drawable.ic_ui_camera;
            case COMMENT: case DM: return R.drawable.m3_chat;
            case PROFILE: return R.drawable.m3_user;
            default: return R.drawable.ic_ui_gallery;
        }
    }

    /** The label of the place {@code o} shows, or null for everything. */
    static String placeName(android.content.Context ctx, MediaQuery.Options o, List<MediaIndexDb.Collection> colls) {
        if (o.locked) return ctx.getString(R.string.mc_locked);
        if (o.source != null) return ctx.getString(typeName(o.source));
        if (o.author != null) return "@" + o.author;
        if (o.collection != null)
            for (MediaIndexDb.Collection c : colls) if (c.id == o.collection) return c.name;
        return null;
    }

    /** Fills {@code menu} for the screen's current choice {@code now}. */
    static void fill(LinearLayout menu, Host host, List<MediaItem> all, MediaQuery.Options now,
                     List<MediaIndexDb.Collection> colls, java.util.Map<String, String> pictures) {
        android.content.Context ctx = menu.getContext();
        menu.removeAllViews();
        TextView title = Ui.text(ctx, R.style.TextAppearance_IE_M3_SubscreenTitle, ctx.getString(R.string.mc_title));
        title.setPaddingRelative(Ui.dp(ctx, 4), Ui.dp(ctx, 8), 0, Ui.dp(ctx, 16));
        menu.addView(title, Ui.matchWrap());

        // a place keeps the account and order; the chip filter is counted as "everything"
        MediaQuery.Options base = new MediaQuery.Options();
        base.account = now.account;
        base.byPosted = now.byPosted;

        RowGroup top = Ui.section(menu, null);
        add(top, host, base, now, R.drawable.ic_ui_view_grid, ctx.getString(R.string.mc_menu_all), all);
        MediaQuery.Options fav = base.copy();
        fav.filter = MediaQuery.Filter.FAVOURITES;
        top.addView(new Row(ctx).dense().icon(R.drawable.ic_ui_heart).title(R.string.mc_filter_favourites)
                .end(String.valueOf(MediaQuery.count(all, fav))).tap(() -> host.choose(fav)), Ui.matchWrap());
        MediaQuery.Options locked = base.copy();
        locked.locked = true;
        top.addView(new Row(ctx).dense().icon(now.locked ? R.drawable.m3_check : R.drawable.m3_lock).title(R.string.mc_locked)
                .support(R.string.mc_locked_sub).tap(() -> host.choose(locked)), Ui.matchWrap());

        RowGroup types = Ui.section(menu, ctx.getString(R.string.mc_menu_types));
        boolean anyType = false;
        for (MediaName.Source s : TYPES) {
            MediaQuery.Options o = base.copy();
            o.source = s;
            if (MediaQuery.count(all, o) == 0 && s != now.source) continue;
            add(types, host, o, now, typeIcon(s), ctx.getString(typeName(s)), all);
            anyType = true;
        }
        if (!anyType) Ui.note(types, ctx.getString(R.string.mc_menu_nothing));

        RowGroup cg = Ui.section(menu, ctx.getString(R.string.mc_menu_collections));
        for (MediaIndexDb.Collection c : colls) {
            MediaQuery.Options o = base.copy();
            o.collection = c.id;
            Row r = add(cg, host, o, now, R.drawable.ic_ui_folder, c.name, all);
            r.setOnLongClickListener(v -> { host.editCollection(c); return true; });
        }
        cg.addView(new Row(ctx).dense().icon(R.drawable.ic_ui_edit).title(R.string.mc_collection_new)
                .tap(host::newCollection), Ui.matchWrap());

        List<MediaQuery.Person> people = MediaQuery.people(all, base);
        if (!people.isEmpty()) {
            RowGroup pg = Ui.section(menu, ctx.getString(R.string.mc_menu_people));
            boolean everyone = Boolean.TRUE.equals(menu.getTag(R.id.mc_menu_everyone));
            int shown = 0;
            for (MediaQuery.Person p : people) {
                boolean here = p.author.equalsIgnoreCase(Objects.toString(now.author, ""));
                // the first few, everyone when asked, and always the one being shown
                if (!everyone && shown >= PEOPLE_SHOWN && !here) continue;
                shown++;
                MediaQuery.Options o = base.copy();
                o.author = p.author;
                pg.addView(person(ctx, p, here, pictures).tap(() -> host.choose(o)), Ui.matchWrap());
            }
            if (people.size() > PEOPLE_SHOWN) {
                pg.addView(new Row(ctx).dense().icon(everyone ? R.drawable.ic_ui_expand_less : R.drawable.ic_ui_expand_more)
                        .title(everyone ? ctx.getString(R.string.mc_menu_people_fewer)
                                : ctx.getString(R.string.mc_menu_people_all, people.size()))
                        .tap(() -> {
                            menu.setTag(R.id.mc_menu_everyone, !everyone);
                            fill(menu, host, all, now, colls, pictures);
                        }), Ui.matchWrap());
            }
        }
        host.options(menu);
    }

    /** How many people the menu lists before "Show all". */
    static final int PEOPLE_SHOWN = 5;

    /** A person's row: their picture (link, else their saved profile picture), name, size and count. */
    private static Row person(android.content.Context ctx, MediaQuery.Person p, boolean here,
                              java.util.Map<String, String> pictures) {
        Row r = new Row(ctx).dense();
        String link = pictures == null ? null : pictures.get(p.author.toLowerCase(java.util.Locale.ROOT));
        if (here) r.icon(R.drawable.m3_check);
        else if (link != null || p.face == null) r.picture(link);
        else {
            r.picture((String) null);
            android.widget.ImageView v = r.pictureView();
            if (v != null) {
                android.content.res.ColorStateList tint = v.getImageTintList();
                v.setImageTintList(null);
                MediaThumbs.load(v, p.face, () -> {
                    v.setImageTintList(tint);
                    v.setImageResource(R.drawable.m3_user);
                }, null);
            }
        }
        android.widget.ImageView v = r.pictureView();
        if (v != null && !here) {
            v.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            v.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(android.view.View view, android.graphics.Outline outline) {
                    outline.setOval(0, 0, view.getWidth(), view.getHeight());
                }
            });
            v.setClipToOutline(true);
        }
        return r.title("@" + p.author).support(MediaQuery.size(p.bytes)).end(String.valueOf(p.count));
    }

    private static Row add(RowGroup g, Host host, MediaQuery.Options o, MediaQuery.Options now, int icon,
                           String label, List<MediaItem> all) {
        boolean here = same(o, now);
        Row r = new Row(g.getContext()).dense().icon(here ? R.drawable.m3_check : icon).title(label)
                .end(String.valueOf(MediaQuery.count(all, o))).tap(() -> host.choose(o));
        g.addView(r, Ui.matchWrap());
        return r;
    }

    /** Whether two choices show the same place (the chip filter aside). */
    static boolean same(MediaQuery.Options a, MediaQuery.Options b) {
        return a.locked == b.locked && a.source == b.source && Objects.equals(a.collection, b.collection)
                && (a.author == null ? b.author == null : a.author.equalsIgnoreCase(Objects.toString(b.author, "")));
    }
}
