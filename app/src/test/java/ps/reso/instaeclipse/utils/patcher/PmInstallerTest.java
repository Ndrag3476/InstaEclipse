package ps.reso.instaeclipse.utils.patcher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import ps.reso.instaeclipse.utils.links.ShellResult;

public class PmInstallerTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private final List<String> ran = new ArrayList<>();
    private final List<Integer> percents = new ArrayList<>();
    private List<File> apks;
    private String commitAnswer = "Success\n";
    private int commitExit = 0;
    private int writeExit = 0;

    @Before public void files() throws Exception {
        File a = tmp.newFile("base.apk"), b = tmp.newFile("split.apk");
        Files.write(a.toPath(), new byte[300]);
        Files.write(b.toPath(), new byte[100]);
        apks = Arrays.asList(a, b);
    }

    private final PmInstaller.Shell shell = new PmInstaller.Shell() {
        @Override public ShellResult run(String command) {
            ran.add(command);
            if (command.contains("create")) return result(0, "Success: created install session [77]\n");
            return command.contains("commit") ? result(commitExit, commitAnswer) : result(0, "Success\n");
        }

        @Override public ShellResult write(int session, File apk, String name) {
            ran.add("write " + session + " " + apk.getName() + " " + name);
            return result(writeExit, "");
        }
    };

    private static ShellResult result(int exit, String out) {
        return new ShellResult(exit, out, "", null);
    }

    private InstallProblem install() throws IOException {
        return PmInstaller.install(shell, apks, 10, percents::add);
    }

    @Test public void allPartsGoIntoOneSession() throws Exception {
        assertNull(install());
        assertEquals(Arrays.asList("pm install-create -r --user 10 -S 400", "write 77 base.apk 0.apk",
                "write 77 split.apk 1.apk", "pm install-commit 77"), ran);
        assertEquals(Arrays.asList(75, 100), percents);
    }

    @Test public void aRefusalIsReportedAndTheSessionDropped() throws Exception {
        commitExit = 1;
        commitAnswer = "Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE: signatures do not match]\n";
        assertEquals(InstallProblem.Kind.OTHER_KEY, install().kind);
        assertEquals("pm install-abandon 77", ran.get(ran.size() - 1));
    }

    @Test public void aBrokenShellThrowsSoAndroidCanBeAsked() {
        writeExit = 255;
        assertThrows(IOException.class, this::install);
        assertEquals("pm install-abandon 77", ran.get(ran.size() - 1));
    }

    @Test public void shizukuWhenAllowedElseAndroid() {
        assertEquals(InstallWay.SHIZUKU, InstallWay.choose(true));
        assertEquals(InstallWay.ANDROID, InstallWay.choose(false));
    }
}
