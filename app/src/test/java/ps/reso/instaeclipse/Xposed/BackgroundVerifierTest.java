package ps.reso.instaeclipse.Xposed;

import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Test;

/** The background check starts in the class loader's constructor, so onPackageReady is too late to stop it. */
public class BackgroundVerifierTest {
    @Test
    public void turnedOffBeforeInstagramsClassLoaderExists() throws Exception {
        File f = new File("src/main/java/ps/reso/instaeclipse/Xposed/ModernEntry.java");
        if (!f.exists()) f = new File("app/" + f.getPath());
        String s = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        int loaded = s.indexOf("void onModuleLoaded("), call = s.indexOf("BackgroundVerifier.turnOff(this)"), ready = s.indexOf("void onPackageReady(");
        assertTrue(loaded >= 0 && loaded < call && call < ready);
    }
}
