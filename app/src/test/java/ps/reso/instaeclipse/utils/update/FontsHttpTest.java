package ps.reso.instaeclipse.utils.update;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

/** Fonts and emoji come only from the fonts folder of the hosted source, over https. */
public class FontsHttpTest {
    @After public void reset() { UpdateSource.setForTest(null); }

    @Test public void onlyTheFontsFolderIsAllowed() {
        UpdateSource.setForTest("https://get.example.com/app");
        assertEquals("https://get.example.com/app/fonts/", FontsHttp.base());
        assertTrue(FontsHttp.isAllowed("https://get.example.com/app/fonts/catalog.json"));
        assertTrue(FontsHttp.isAllowed("https://get.example.com/app/fonts/text/Inter.ttf"));
        assertFalse(FontsHttp.isAllowed("http://get.example.com/app/fonts/catalog.json"));
        assertFalse(FontsHttp.isAllowed("https://get.example.com/app/releases.json"));
        assertFalse(FontsHttp.isAllowed("https://get.example.com/app/fonts/../releases.json"));
        assertFalse(FontsHttp.isAllowed("https://get.example.com/app/fonts/%2e%2e/x.apk"));
        assertFalse(FontsHttp.isAllowed("https://other.example.com/app/fonts/catalog.json"));
        assertFalse(FontsHttp.isAllowed("https://get.example.com:8443/app/fonts/catalog.json"));
        assertFalse(FontsHttp.isAllowed("https://u@get.example.com/app/fonts/catalog.json"));
        assertFalse(FontsHttp.isAllowed("https://get.example.com/app/fonts/catalog.json?x=1"));
    }

    @Test public void offWithoutAHostedSource() {
        UpdateSource.setForTest("");
        assertFalse(FontsHttp.available());
        assertFalse(FontsHttp.isAllowed("https://get.example.com/app/fonts/catalog.json"));
    }
}
