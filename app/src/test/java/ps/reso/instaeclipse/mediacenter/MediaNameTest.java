package ps.reso.instaeclipse.mediacenter;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class MediaNameTest {

    @Test public void postWithOwnerIdAndCustom() {
        MediaName n = MediaName.parse("some_user_post_3512345678901234567_123456_custom.jpg");
        assertEquals("some_user", n.author);
        assertEquals("post", n.type);
        assertEquals(MediaName.Source.POST, n.source);
        assertEquals(MediaName.Kind.PHOTO, n.kind);
        assertEquals("3512345678901234567_123456", n.mediaId);
        assertEquals(0, n.slides);
    }

    @Test public void albumSlideAndTimestamp() {
        MediaName n = MediaName.parse("anna.b_post_3512345678901234567_20261214_101500_2of3.mp4");
        assertEquals("anna.b", n.author);
        assertEquals("3512345678901234567", n.mediaId);
        assertEquals("20261214_101500", n.stamp);
        assertEquals(2, n.slide);
        assertEquals(3, n.slides);
        assertEquals(MediaName.Kind.VIDEO, n.kind);
    }

    @Test public void reelStoryHighlightDm() {
        assertEquals(MediaName.Source.REEL, MediaName.parse("x_reel_1_2.mp4").source);
        assertEquals(MediaName.Source.STORY, MediaName.parse("x_story_11_22.jpg").source);
        assertEquals(MediaName.Source.HIGHLIGHT, MediaName.parse("x_highlight_11.jpg").source);
        assertEquals(MediaName.Source.DM, MediaName.parse("x_dm_99.jpg").source);
        assertEquals(MediaName.Source.DM, MediaName.parse("x_voice_99.m4a").source);
    }

    @Test public void usernameContainingATypeWord() {
        MediaName n = MediaName.parse("the_post_office_reel_355_77_custom.mp4");
        assertEquals("the_post_office", n.author);
        assertEquals(MediaName.Source.REEL, n.source);
        assertEquals("355_77", n.mediaId);
    }

    @Test public void audioFromTypeAndSuffix() {
        MediaName music = MediaName.parse("dj_post_music_355_77.m4a");
        assertEquals("post_music", music.type);
        assertEquals(MediaName.Kind.AUDIO, music.kind);
        assertEquals(MediaName.Source.POST, music.source);
        MediaName story = MediaName.parse("dj_story_355_77_audio.m4a");
        assertEquals("story_audio", story.type);
        assertEquals(MediaName.Kind.AUDIO, story.kind);
    }

    @Test public void commentMedia() {
        MediaName n = MediaName.parse("bob_comment_gif_alice_18012345678_20261216_090000.gif");
        assertEquals("bob", n.author);
        assertEquals(MediaName.Source.COMMENT, n.source);
        assertEquals("18012345678", n.mediaId);
        assertEquals("20261216_090000", n.stamp);
    }

    @Test public void duplicateSuffixesAndUnknownNames() {
        assertEquals("1_2", MediaName.parse("x_post_1_2 (1).jpg").mediaId);
        MediaName other = MediaName.parse("IMG_2024.jpg");
        assertNull(other.author);
        assertEquals(MediaName.Source.OTHER, other.source);
        assertEquals(MediaName.Kind.PHOTO, other.kind);
        assertEquals(MediaName.Kind.OTHER, MediaName.parse(null).kind);
    }

    @Test public void shortcodeOfAKnownPost() {
        // base-64 digits of the media number, alphabet A-Z a-z 0-9 - _
        assertEquals("CRklcBx4npZ", MediaName.shortcode("2622385536813398617"));
        assertNull(MediaName.shortcode("abc"));
        assertNull(MediaName.shortcode("0"));
        assertEquals("B", MediaName.shortcode("1"));
        assertEquals("BA", MediaName.shortcode("64"));
    }

    @Test public void links() {
        assertEquals("https://www.instagram.com/p/BA/", MediaName.link(MediaName.Source.POST, "a", "64_9", null));
        assertEquals("https://www.instagram.com/reel/XYZ/", MediaName.link(MediaName.Source.REEL, "a", "64_9", "XYZ"));
        assertEquals("https://www.instagram.com/stories/a/64/", MediaName.link(MediaName.Source.STORY, "a", "64_9", null));
        assertEquals("https://www.instagram.com/a/", MediaName.link(MediaName.Source.PROFILE, "a", null, null));
        assertNull(MediaName.link(MediaName.Source.DM, "a", "1", null));
        assertNull(MediaName.link(MediaName.Source.POST, null, null, null));
    }

    @Test public void albumItemOfTheSelectedMediaPath() {
        MediaName n = MediaName.parse("tristan.h_post_4054447882565307000_76292432885_2of3_original.jpg");
        assertEquals("tristan.h", n.author);
        assertEquals("4054447882565307000_76292432885", n.mediaId);
        assertEquals(2, n.slide);
        assertEquals(3, n.slides);
        assertEquals("4054447882565307000", MediaName.pk(n.mediaId));
    }
}
