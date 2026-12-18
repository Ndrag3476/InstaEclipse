package ps.reso.instaeclipse.fragments;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.file.Files;
import java.util.Collections;

import ps.reso.instaeclipse.BuildConfig;
import ps.reso.instaeclipse.utils.log.Logging;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class SharedLogFileTest {
    @Test public void holdsTheVersionsAndEveryLineAndOldOnesGo() throws Exception {
        Context app = ApplicationProvider.getApplicationContext();
        File dir = new File(app.getCacheDir(), "logs"); // the folder update_paths.xml opens
        assertTrue(dir.mkdirs());
        File old = new File(dir, "instaeclipse-log-old.txt");
        assertTrue(old.createNewFile() && old.setLastModified(System.currentTimeMillis() - 7_200_000L));
        Logging.append("a line for the log");
        File file = LoggingFragment.logFileToShare(app, Collections.singletonMap("com.instagram.android", "from Instagram"),
                Collections.emptyMap(), "Companion app log");
        String text = new String(Files.readAllBytes(file.toPath()), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(text, text.contains("App version: " + BuildConfig.VERSION_NAME));
        assertTrue(text, text.contains("from Instagram"));
        assertTrue(text, text.contains("a line for the log"));
        assertEquals(dir, file.getParentFile());
        assertFalse(old.exists());
    }
}
