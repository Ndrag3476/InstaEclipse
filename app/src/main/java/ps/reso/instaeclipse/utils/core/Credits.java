package ps.reso.instaeclipse.utils.core;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import ps.reso.instaeclipse.BuildConfig;

/** Who made InstaEclipse. Everyone but the owner is in {@code people.json}, see {@link PeopleList}. */
public final class Credits {
    private static final Pattern GITHUB = Pattern.compile("[A-Za-z0-9](?:[A-Za-z0-9-]{0,38})");
    private static final String GIT_SITE = "https://git.eclipsemods.com/";
    private static final Pattern GIT = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,39}");
    private static final Pattern TELEGRAM = Pattern.compile("[A-Za-z0-9_]{4,32}");
    /** Their own account: the user ID opens the profile. A username has no address, so it is copied. */
    private static final Pattern DISCORD_ID = Pattern.compile("[1-9][0-9]{16,19}");
    /** A file in people/ of the repository, served by our own site. */
    private static final Pattern PHOTO = Pattern.compile("[A-Za-z0-9_-]{1,64}\\.(?:jpg|png|webp)");
    private static final Pattern DISCORD_NAME = Pattern.compile("[a-z0-9._]{2,32}");
    private static final int MAX_NAME = 40, MAX_PEOPLE = 300;

    private Credits() { }

    public static final class Person {
        public final String name;
        /** Addresses; null when the person has none. */
        @Nullable public final String git, github, discord, telegram;
        /** Set instead of {@link #discord} when only the username is known. */
        @Nullable public final String discordName;
        /** Their pictures, best first: our copy, then GitHub. */
        @NonNull public final String[] pictures;

        Person(String name, @Nullable String git, @Nullable String github, @Nullable String discord, @Nullable String telegram, @Nullable String photo) {
            this.name = name;
            this.git = git == null ? null : GIT_SITE + git;
            this.github = github == null ? null : "https://github.com/" + github;
            boolean id = discord != null && DISCORD_ID.matcher(discord).matches();
            this.discord = id ? "https://discord.com/users/" + discord : null;
            this.discordName = id ? null : discord;
            this.telegram = telegram == null ? null : "https://t.me/" + telegram;
            List<String> from = new ArrayList<>();
            if (photo != null && BuildConfig.OTA_URL.startsWith("https://")) from.add(BuildConfig.OTA_URL.replaceFirst("/ota/?$", "") + "/people/" + photo);
            if (this.github != null) from.add(this.github + ".png?size=144");
            this.pictures = from.toArray(new String[0]);
        }

        @Nullable public String link() { return git != null ? git : github != null ? github : discord != null ? discord : telegram; }

        public boolean isOwner() { return this == OWNER || this == OWNER_WITH_GIT; }
    }

    /**
     * The creator and owner; only an app version can change this. No GitHub link: the old account
     * is closed and someone could take the name.
     */
    public static final Person OWNER =
            new Person("ReSo7200", null, null, "921662483712864306", null, null);
    private static final Person OWNER_WITH_GIT =
            new Person("ReSo7200", "ReSo7200", null, "921662483712864306", null, null);

    /** The owner first, then everyone else whose work is in the app. */
    @NonNull
    public static List<Person> everyone(@NonNull JSONObject file) {
        List<Person> all = read(file, "contributors");
        all.add(0, gitIsPublic(file) ? OWNER_WITH_GIT : OWNER);
        return all;
    }

    @NonNull
    public static List<Person> thanks(@NonNull JSONObject file) { return read(file, "thanks"); }

    /** Until people can reach our git server, its profiles aren't offered. The signed list says when, no app update needed. */
    private static boolean gitIsPublic(JSONObject file) { return file.optBoolean("git"); }

    /** Accounts, not addresses, so a list can only ever open these four sites. A bad one is left out. */
    private static List<Person> read(JSONObject file, String key) {
        List<Person> people = new ArrayList<>();
        JSONArray list = file.optJSONArray(key);
        for (int i = 0; list != null && i < list.length() && people.size() < MAX_PEOPLE; i++) {
            JSONObject o = list.optJSONObject(i);
            String name = o == null ? "" : o.optString("name").trim();
            if (name.isEmpty() || name.length() > MAX_NAME) continue;
            people.add(new Person(name, gitIsPublic(file) ? valid(o, "git", GIT) : null, valid(o, "github", GITHUB), valid(o, "discord", DISCORD_NAME), valid(o, "telegram", TELEGRAM), valid(o, "photo", PHOTO)));
        }
        return people;
    }

    @Nullable
    private static String valid(JSONObject o, String key, Pattern shape) {
        String v = o.optString(key);
        return shape.matcher(v).matches() ? v : null;
    }
}
