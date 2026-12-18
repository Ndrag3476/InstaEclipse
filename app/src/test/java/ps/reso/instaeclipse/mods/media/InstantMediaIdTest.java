package ps.reso.instaeclipse.mods.media;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class InstantMediaIdTest {

    public static class FakeMedia {
        private final String id;
        public FakeMedia(String id) { this.id = id; }
        public String getId() { return id; }
    }

    @Test
    public void instantMediaIdReadsGetId() {
        assertEquals("987", InstantSaveHook.instantMediaId(new FakeMedia("987")));
        assertEquals("987", InstantSaveHook.instantMediaId(new FakeMedia(" 987 ")));
        assertEquals("", InstantSaveHook.instantMediaId(new FakeMedia(null)));
        assertEquals("", InstantSaveHook.instantMediaId(new FakeMedia("")));
        assertEquals("", InstantSaveHook.instantMediaId(new Object()));
        assertEquals("", InstantSaveHook.instantMediaId(null));
    }
}
