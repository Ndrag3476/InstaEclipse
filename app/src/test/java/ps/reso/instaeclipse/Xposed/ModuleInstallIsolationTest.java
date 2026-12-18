package ps.reso.instaeclipse.Xposed;

import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import org.junit.Test;

/**
 * Guards hook isolation in Module.java: a try block must not hold more than one install
 * (skip-gated or not), because one throw would silently skip the hooks after it. Each
 * install sits in its own try with its own log line. Also checks that every gated install
 * line uses a form tools/hook-verify parses, and that the performLongClick install in
 * UIHookManager is guarded the same way.
 */
public class ModuleInstallIsolationTest {
    private static final Pattern GATED = Pattern.compile("^if \\(!skip\\(\"[^\"]+\"\\)\\)\\s*.+;\\s*(//.*)?$");
    private static final Pattern ISOLATED = Pattern.compile("^isolatedInstall\\(\"[^\"]+\",\\s*\\(\\)\\s*->\\s*.+\\);\\s*(//.*)?$");

    private static List<String> moduleLines() throws Exception {
        File f = new File("src/main/java/ps/reso/instaeclipse/Xposed/Module.java");
        if (!f.exists()) f = new File("app/" + f.getPath());
        return Files.readAllLines(f.toPath(), StandardCharsets.UTF_8);
    }

    @Test
    public void noTryBlockHoldsTwoGatedInstalls() throws Exception {
        List<String> lines = moduleLines();
        List<String> bad = new ArrayList<>();
        int depthTry = -1, gated = 0, start = 0;
        for (int i = 0; i < lines.size(); i++) {
            String l = lines.get(i).trim();
            if (l.equals("try {")) { depthTry = i; gated = 0; start = i + 1; continue; }
            if (depthTry >= 0 && l.startsWith("} catch")) {
                if (gated > 1) bad.add("Module.java:" + start + " (" + gated + " installs)");
                depthTry = -1;
                continue;
            }
            if (depthTry >= 0 && GATED.matcher(l).matches()) gated++;
        }
        assertTrue("try blocks sharing several hook installs: " + bad, bad.isEmpty());
    }

    @Test
    public void everyInstallLineIsParseableByHookVerify() throws Exception {
        List<String> bad = new ArrayList<>();
        List<String> lines = moduleLines();
        for (int i = 0; i < lines.size(); i++) {
            String l = lines.get(i).trim();
            boolean looksLikeInstall = l.contains("if (!skip(\"") || l.startsWith("isolatedInstall(\"");
            if (looksLikeInstall && !GATED.matcher(l).matches() && !ISOLATED.matcher(l).matches()) {
                bad.add("Module.java:" + (i + 1) + ": " + l);
            }
        }
        assertTrue("install lines hook-verify can't parse: " + bad, bad.isEmpty());
    }

    private static boolean isInstallLine(String trimmed) {
        return GATED.matcher(trimmed).matches()
                || trimmed.contains(".install(")
                || trimmed.contains(".installReels(")
                || trimmed.contains(".mainActivity(");
    }

    private static int indexOfLine(List<String> lines, String needle) {
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).contains(needle)) return i;
        }
        return -1;
    }

    /** The ModuleLog line in the catch block that closes the try holding lines[installIdx]. */
    private static String catchLogAfter(List<String> lines, int installIdx) {
        for (int i = installIdx + 1; i < lines.size() && i < installIdx + 8; i++) {
            String l = lines.get(i).trim();
            if (l.startsWith("} catch")) {
                for (int j = i + 1; j < lines.size() && j < i + 4; j++) {
                    String log = lines.get(j).trim();
                    if (log.contains("ModuleLog.line")) return log;
                }
                break;
            }
        }
        return "";
    }

    @Test
    public void noTryBlockHoldsTwoInstallCalls() throws Exception {
        // Broader than noTryBlockHoldsTwoGatedInstalls: ungated installs (e.g. a bare
        // SomeHook.install(...)) count too, so a shared try cannot hide behind them.
        List<String> lines = moduleLines();
        List<String> bad = new ArrayList<>();
        int depthTry = -1, installs = 0, start = 0;
        for (int i = 0; i < lines.size(); i++) {
            String l = lines.get(i).trim();
            if (l.equals("try {")) { depthTry = i; installs = 0; start = i + 1; continue; }
            if (depthTry >= 0 && l.startsWith("} catch")) {
                if (installs > 1) bad.add("Module.java:" + start + " (" + installs + " installs)");
                depthTry = -1;
                continue;
            }
            if (depthTry >= 0 && isInstallLine(l)) installs++;
        }
        assertTrue("try blocks sharing several hook installs: " + bad, bad.isEmpty());
    }

    @Test
    public void instagramUiMainActivityInOwnTryWithOwnLog() throws Exception {
        List<String> lines = moduleLines();
        int idx = indexOfLine(lines, "instagramUI.mainActivity(hostClassLoader)");
        assertTrue("instagramUI.mainActivity install not found", idx > 0);
        assertTrue("instagramUI.mainActivity must be the line right after its own try {"
                        + " (Module.java:" + (idx + 1) + ")",
                lines.get(idx - 1).trim().equals("try {"));
        assertTrue("instagramUI.mainActivity catch must log its own InstagramUI line",
                catchLogAfter(lines, idx).contains("InstagramUI"));
    }

    @Test
    public void conversationHooksSplitIntoOwnTrysWithDistinctLogs() throws Exception {
        List<String> lines = moduleLines();
        String[][] hooks = {
            {"CurrentConversation.install", "CurrentConversation"},
            {"ConversationMenuHook.install", "ConversationMenu"},
            {"new KeepUnsentMessagesHook().install(", "KeepUnsent"},
        };
        Set<String> logs = new HashSet<>();
        Set<Integer> tryLines = new HashSet<>();
        for (String[] hook : hooks) {
            int idx = indexOfLine(lines, hook[0]);
            assertTrue(hook[0] + " install not found", idx > 0);
            assertTrue(hook[0] + " must be the line right after its own try {"
                            + " (Module.java:" + (idx + 1) + ")",
                    lines.get(idx - 1).trim().equals("try {"));
            tryLines.add(idx - 1);
            String log = catchLogAfter(lines, idx);
            assertTrue(hook[0] + " catch must log its own " + hook[1] + " line, got: " + log,
                    log.contains(hook[1]));
            logs.add(log);
        }
        assertTrue("the three conversation hooks must not share one try block",
                tryLines.size() == hooks.length);
        assertTrue("the three conversation hooks must log distinct catch lines: " + logs,
                logs.size() == hooks.length);
    }

    /** B3 3.2: the legacy-unsupported gate sits in handleLoadPackage before CrashReporter,
     *  the backend-name line and every feature install, logging once and returning. */
    @Test
    public void legacyUnsupportedGatePrecedesInstallsWithOneLogAndReturn() throws Exception {
        List<String> lines = moduleLines();
        int gate = indexOfLine(lines, "isLegacyUnsupported()");
        int crash = indexOfLine(lines, "CrashReporter.install(lpparam.packageName)");
        int backendLine = indexOfLine(lines, "Xposed backend: ");
        assertTrue("legacy-unsupported gate not found", gate > 0);
        assertTrue("gate must precede CrashReporter.install", gate < crash);
        assertTrue("gate must precede the Xposed backend log line", gate < backendLine);
        assertTrue("gate block must log one ModuleLog.line",
                lines.get(gate + 1).trim().contains("ModuleLog.line"));
        // C-18: after the one log line the gate registers the silent
        // framework-signal responder (no feature installs), then returns - 
        // all before CrashReporter/installs below.
        int signal = indexOfLine(lines, "registerLegacyFrameworkSignal();");
        int gateReturn = -1;
        for (int i = gate + 1; i < lines.size(); i++) {
            if (lines.get(i).trim().equals("return;")) { gateReturn = i; break; }
        }
        assertTrue("gate block must register the legacy framework signal after the log line",
                signal > gate + 1);
        assertTrue("gate block must return after the log line and signal registration, before CrashReporter",
                gateReturn > signal && gateReturn < crash);
    }

    @Test
    public void performLongClickInstallIsGuardedInUiHookManager() throws Exception {
        File f = new File("src/main/java/ps/reso/instaeclipse/mods/ui/UIHookManager.java");
        if (!f.exists()) f = new File("app/" + f.getPath());
        List<String> lines = Files.readAllLines(f.toPath(), StandardCharsets.UTF_8);
        int idx = indexOfLine(lines, "findAndHookMethod(View.class, \"performLongClick\"");
        assertTrue("performLongClick install not found", idx > 0);
        assertTrue("performLongClick install must be the line right after its own try {"
                        + " (UIHookManager.java:" + (idx + 1) + ")",
                lines.get(idx - 1).trim().equals("try {"));
        String log = "";
        for (int i = idx + 1; i < lines.size(); i++) {
            String l = lines.get(i).trim();
            if (l.contains("ModalActivity")) break;
            if (l.startsWith("} catch")) {
                for (int j = i + 1; j < lines.size() && j < i + 4; j++) {
                    if (lines.get(j).contains("ModuleLog.line")) log = lines.get(j).trim();
                }
                break;
            }
        }
        assertTrue("performLongClick catch must log its own line, got: " + log,
                log.contains("performLongClick"));
    }
}
