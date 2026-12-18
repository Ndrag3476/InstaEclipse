package ps.reso.instaeclipse.utils.links;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** The {@code pm} commands that make Instagram open its own web addresses, and their output. */
final class LinkCommands {
    private static final Pattern HOST = Pattern.compile("[A-Za-z0-9*.-]+\\.[A-Za-z]{2,}");
    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z][A-Za-z0-9_.]*");

    private LinkCommands() { }

    static String[] read(String pkg) {
        return new String[]{"pm", "get-app-links", checked(pkg)};
    }

    /** Link handling for the app as a whole; the addresses below do nothing while it is off. */
    static String[] allow(String pkg, int user) {
        return new String[]{"pm", "set-app-links-allowed", "--user", String.valueOf(user),
                "--package", checked(pkg), "true"};
    }

    static String[] select(String pkg, int user, List<String> hosts) {
        List<String> cmd = new ArrayList<>();
        for (String s : new String[]{"pm", "set-app-links-user-selection", "--user",
                String.valueOf(user), "--package", checked(pkg), "true"}) cmd.add(s);
        cmd.addAll(hosts);
        return cmd.toArray(new String[0]);
    }

    /** Android 11 and older had one choice per app. */
    static String[] always(String pkg, int user) {
        return new String[]{"pm", "set-app-link", "--user", String.valueOf(user), checked(pkg), "always"};
    }

    /** The addresses listed under "Domain verification state" by {@link #read}. */
    static List<String> hosts(String output) {
        List<String> hosts = new ArrayList<>();
        boolean inState = false;
        for (String raw : output == null ? new String[0] : output.split("\n")) {
            String line = raw.trim();
            if (line.startsWith("Domain verification state")) {
                inState = true;
                continue;
            }
            if (!inState) continue;
            if (line.startsWith("User ")) break;
            int colon = line.indexOf(':');
            if (colon <= 0) continue;
            String host = line.substring(0, colon).trim();
            if (HOST.matcher(host).matches()) hosts.add(host);
        }
        return hosts;
    }

    private static String checked(String pkg) {
        if (pkg == null || !PACKAGE.matcher(pkg).matches()) throw new IllegalArgumentException("bad package");
        return pkg;
    }
}
