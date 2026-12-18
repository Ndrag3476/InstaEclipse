package ps.reso.instaeclipse.utils.core;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * People who tipped and asked to be named, from {@link PeopleList}. Each entry is
 * {@code {"name": "Sam"}}; a project picker can also have {@code "project": "the app they chose"}.
 * Only names that the person asked to show belong in that file.
 */
public final class Supporters {
    /** Tier names are the same in every language, because they are also the Discord roles. */
    public enum Tier {
        PICKER("picker", "Project Picker"),
        GOLD("gold", "Gold Supporter"),
        SUPPORTER("supporter", "Supporter");

        public final String key;
        public final String title;

        Tier(String key, String title) {
            this.key = key;
            this.title = title;
        }
    }

    public static final class Person {
        public final String name;
        @Nullable public final String project;

        Person(String name, @Nullable String project) {
            this.name = name;
            this.project = project;
        }
    }

    private final JSONObject file;

    private Supporters(JSONObject file) { this.file = file; }

    @NonNull
    public static Supporters load(@NonNull Context ctx) { return of(PeopleList.load(ctx)); }

    /** Anything unexpected gives empty lists: a thank-you page must never stop the app. */
    @NonNull
    static Supporters of(@NonNull JSONObject people) {
        JSONObject o = people.optJSONObject("supporters");
        return new Supporters(o == null ? new JSONObject() : o);
    }

    @NonNull
    public List<Person> in(@NonNull Tier tier) {
        JSONArray list = file.optJSONArray(tier.key);
        if (list == null) return Collections.emptyList();
        List<Person> people = new ArrayList<>();
        for (int i = 0; i < list.length(); i++) {
            JSONObject o = list.optJSONObject(i);
            String name = o == null ? "" : o.optString("name").trim();
            if (name.isEmpty()) continue;
            String project = o.optString("project").trim();
            people.add(new Person(name, project.isEmpty() ? null : project));
        }
        return people;
    }
}
