package ps.reso.instaeclipse.utils.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

public class CacheAutoClearTest {

    @Rule public final TemporaryFolder data = new TemporaryFolder();

    @Test public void onlyTelemetryDirsOfTheDataDirAreCleared() throws Exception {
        File analytics = data.newFolder("app_analytics");
        data.newFolder("databases");
        data.newFolder("shared_prefs");
        data.newFolder("files");
        Set<File> out = new LinkedHashSet<>();
        CacheAutoClear.addJunkDirs(out, data.getRoot());
        assertEquals(Collections.singleton(analytics), out);
    }

    @Test public void anUnknownDataDirAddsNothing() {
        Set<File> out = new LinkedHashSet<>();
        CacheAutoClear.addJunkDirs(out, null);
        assertTrue(out.isEmpty());
    }
}
