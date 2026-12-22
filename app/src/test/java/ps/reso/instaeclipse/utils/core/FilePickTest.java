package ps.reso.instaeclipse.utils.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class FilePickTest {

    @Test
    public void readsTheExtension() {
        assertEquals("ttf", FilePick.extension("Roboto.TTF"));
        assertEquals("otf", FilePick.extension("/storage/Download/my.font.otf"));
        assertEquals("xlsx", FilePick.extension("sheet.xlsx"));
    }

    @Test
    public void namesWithoutAnExtensionCantBeJudged() {
        assertNull(FilePick.extension(null));
        assertNull(FilePick.extension("font"));
        assertNull(FilePick.extension(".hidden"));
        assertNull(FilePick.extension("name."));
        assertNull(FilePick.extension("primary:Download/x.y z"));
    }
}
