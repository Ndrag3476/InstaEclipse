package ps.reso.instaeclipse.utils.text;

import static org.junit.Assert.assertEquals;

import java.util.Arrays;
import java.util.Collections;

import org.junit.Test;

public class ExportMediaTest {
    private static final String IMG = "<img class=media loading=lazy src=\"0001_photo.jpg\" onerror=\"this.remove()\">";
    private static final String VIDEO = "<video class=media controls preload=none src=\"0002_video.mp4\" onerror=\"this.remove()\"></video>";

    @Test public void onlyTheMissingOnesAreReplaced() {
        assertEquals("a<div class=ph>not saved</div>b" + VIDEO,
                ExportMedia.markMissing("a" + IMG + "b" + VIDEO, Collections.singletonList("0001_photo.jpg"), "not saved"));
        assertEquals("<div class=ph>$1 &lt;b&gt;</div><div class=ph>$1 &lt;b&gt;</div>",
                ExportMedia.markMissing(IMG + VIDEO, Arrays.asList("0001_photo.jpg", "0002_video.mp4"), "$1 <b>"));
        assertEquals(IMG, ExportMedia.markMissing(IMG, Collections.emptyList(), "x"));
    }
}
