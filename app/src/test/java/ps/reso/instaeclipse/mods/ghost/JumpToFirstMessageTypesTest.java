package ps.reso.instaeclipse.mods.ghost;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** Which values the search for the message list must not follow. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class JumpToFirstMessageTypesTest {

    @Test public void javaClassesAndTheirArraysAreLeaves() {
        assertTrue(JumpToFirstMessageHook.fromJava(java.util.ArrayList.class));
        assertTrue(JumpToFirstMessageHook.fromJava(String[].class));
        assertTrue(JumpToFirstMessageHook.fromJava(long[][].class));
    }

    @Test public void otherClassesAreFollowed() {
        assertFalse(JumpToFirstMessageHook.fromJava(JumpToFirstMessageTypesTest.class));
        assertFalse(JumpToFirstMessageHook.fromJava(JumpToFirstMessageTypesTest[].class));
    }
}
