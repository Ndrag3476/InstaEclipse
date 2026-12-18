package ps.reso.instaeclipse.utils.links;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;

public class LinkCommandsTest {
    @Test public void readsTheAddressesAndNothingElse() {
        String out = "  com.instagram.android:\n    ID: 1234-abcd\n    Signatures: [5F:3E]\n"
                + "    Domain verification state:\n      instagram.com: verified\n      www.instagram.com: 1024\n"
                + "      ig.me: none\n    User 0:\n      Verification link handling allowed: true\n"
                + "      Selection state:\n        Disabled:\n          example.com\n";
        assertEquals(Arrays.asList("instagram.com", "www.instagram.com", "ig.me"), LinkCommands.hosts(out));
        assertTrue(LinkCommands.hosts(null).isEmpty());
        assertTrue(LinkCommands.hosts("Failure [not installed]").isEmpty());
    }

    @Test public void onlyAPackageNameReachesTheShell() {
        assertArrayEquals(new String[]{"pm", "get-app-links", "com.instagram.android"},
                LinkCommands.read("com.instagram.android"));
        assertThrows(IllegalArgumentException.class, () -> LinkCommands.read("a; reboot"));
        assertThrows(IllegalArgumentException.class, () -> LinkCommands.read(null));
    }
}
