package ps.reso.instaeclipse.utils.ghost;

import static org.junit.Assert.*;

import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class ChatExtrasTest {
    private static final long DAY = 86_400_000L;

    @Test public void pinnedChatsComeFirstInTheirOrder() {
        List<Object> rows = Arrays.asList("a", "b", "c", "d");
        assertEquals(Arrays.asList("d", "b", "a", "c"), PinnedThreads.order(rows, Arrays.asList("d", "x", "b"), Object::toString));
        assertEquals(rows, PinnedThreads.order(rows, Collections.emptyList(), Object::toString));
        assertEquals("rows without an id stay", rows, PinnedThreads.order(rows, Arrays.asList("d"), o -> null));
    }

    @Test public void notificationNamesItsChat() {
        assertEquals("340282366841710300", ChatSounds.threadOf("direct_v2?id=340282366841710300&x=1"));
        assertEquals("340282366841710300", ChatSounds.threadOf("instagram://direct_v2?thread_id=340282366841710300"));
        assertNull(ChatSounds.threadOf("media?id=340282366841710300"));
        assertNull(ChatSounds.threadOf(null));
    }

    @Test public void chosenOrMutedPeople() {
        java.util.Set<String> list = Collections.singleton("anna");
        assertTrue(AlertPeople.wants(list, true, "Anna", null));
        assertFalse(AlertPeople.wants(list, true, "ben"));
        assertFalse(AlertPeople.wants(list, false, "anna"));
        assertTrue(AlertPeople.wants(list, false, "ben"));
    }

    @Test public void oldAndSurplusEntriesExpire() {
        List<UnsentLog.Entry> all = new ArrayList<>();
        long now = 100 * DAY;
        for (int i = 0; i < 4; i++) all.add(new UnsentLog.Entry(now - (4 - i) * 10 * DAY, "t", "s", "m" + i));
        assertEquals(0, UnsentLog.expired(all, now, 10, 0).size());
        assertEquals(all.subList(0, 1), UnsentLog.expired(all, now, 3, 0));
        assertEquals(all.subList(0, 2), UnsentLog.expired(all, now, 10, 25));
    }

    @Test public void kindsOfMessages() {
        assertEquals("text", UnsentMedia.kind("text", false));
        assertEquals("photo", UnsentMedia.kind("media", false));
        assertEquals("video", UnsentMedia.kind("raven_media", true));
        assertEquals("voice", UnsentMedia.kind("voice_media", false));
        assertEquals("sticker", UnsentMedia.kind("some_new_sticker", false));
        assertEquals("shared", UnsentMedia.kind("xma_clip", false));
    }

    @Test public void mediaFilesAreNamedSafelyAndTrimmed() throws Exception {
        assertEquals("ab12.jpg", UnsentMedia.nameFor("a/b..12", ".jpg"));
        assertEquals("1.bin", UnsentMedia.nameFor("1", "/../x"));
        assertNull(UnsentMedia.nameFor("", ".jpg"));
        File dir = Files.createTempDirectory("unsent").toFile();
        for (int i = 0; i < 3; i++) {
            File f = new File(dir, "f" + i);
            Files.write(f.toPath(), new byte[100]);
            assertTrue(f.setLastModified(1_000_000L * (i + 1)));
        }
        UnsentMedia.trim(dir, 200);
        assertFalse(new File(dir, "f0").exists());
        assertTrue(new File(dir, "f1").exists());
        UnsentMedia.trim(dir, 1);
        assertTrue("the newest stays", new File(dir, "f2").exists());
    }
}
