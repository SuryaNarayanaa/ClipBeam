package app.xshare.clip;

import java.net.URI;
import java.util.Objects;

public class PostLinkTest {
    private static int checks;

    public static void main(String[] args) {
        String expected = "https://x.com/i/web/status/123";
        check(expected, PostLink.canonicalize("https://x.com/PersonA/status/123?s=20"));
        check(expected, PostLink.canonicalize("Post by Person A\n(https://mobile.twitter.com/PersonA/status/123/video/1)."));
        check(expected, PostLink.canonicalize("https://x.com/i/status/123"));
        check(expected, PostLink.canonicalize("HTTPS://WWW.X.COM/i/web/status/123"));
        check(expected, PostLink.canonicalize("https://example.org/test https://x.com/PersonA/status/123"));
        check(null, PostLink.canonicalize(null));
        check(null, PostLink.canonicalize("https://x.com.evil.example/PersonA/status/123"));
        check(null, PostLink.canonicalize("https://x.com@evil.example/PersonA/status/123"));
        check(null, PostLink.canonicalize("https://a@x.com/PersonA/status/123"));
        check(null, PostLink.canonicalize("https://x.com:443/PersonA/status/123"));
        check(null, PostLink.canonicalize("http://x.com/PersonA/status/123"));
        check(null, PostLink.canonicalize("https://x.com/PersonA/status/123/notapost"));
        check(null, PostLink.canonicalize("https://x.com/PersonA"));
        check(null, PostLink.canonicalize("https://t.co/short"));
        check(null, PostLink.canonicalize("https://x.com/PersonA/status/123%2F456"));
        check(null, PostLink.canonicalize("https://example.org/?redirect=https://x.com/PersonA/status/123"));
        check("https://www.instagram.com/reel/Ab_c-1/", PostLink.canonicalize("Watch https://www.instagram.com/reel/Ab_c-1/?igsh=tracking."));
        check("https://www.instagram.com/reel/Ab_c-1/", PostLink.canonicalize("https://m.instagram.com/nasa/reels/Ab_c-1/"));
        check("https://www.instagram.com/p/Abc/", PostLink.canonicalize("https://instagram.com/p/Abc?img_index=2"));
        check("https://www.instagram.com/tv/Abc/", PostLink.canonicalize("https://instagram.com/tv/Abc/"));
        check("https://www.instagram.com/share/reel/Abc_1", PostLink.canonicalize("https://instagram.com/share/reel/Abc_1?igsh=tracking"));
        check("https://www.instagram.com/share/_o22CKDyw", PostLink.canonicalize("https://www.instagram.com/share/_o22CKDyw"));
        check(null, PostLink.canonicalize("https://instagram.com/nasa/"));
        check(null, PostLink.canonicalize("https://instagram.com/reels/audio/123/"));
        check(null, PostLink.canonicalize("https://instagram.com/stories/nasa/123/"));
        check(null, PostLink.canonicalize("https://www.instagram.com.evil.example/reel/Abc/"));

        String redditPost = "https://www.reddit.com/comments/abc123/";
        check(redditPost, PostLink.canonicalize("[Clip] (https://www.reddit.com/r/aww/comments/abc123/a_video/?utm_source=share)."));
        check(redditPost, PostLink.canonicalize("https://old.reddit.com/r/aww/comments/abc123/a_video/def456/"));
        check(redditPost, PostLink.canonicalize("https://www.reddit.com/user/person/comments/abc123/"));
        check(redditPost, PostLink.canonicalize("https://redd.it/abc123"));
        check(redditPost, PostLink.canonicalize(redditPost));
        check("https://www.reddit.com/r/aww/s/aQxOZ3duDQ", PostLink.canonicalize("https://reddit.com/r/aww/s/aQxOZ3duDQ?utm_source=share"));
        check("https://v.redd.it/gyh95hiqc0b11", PostLink.canonicalize("https://v.redd.it/gyh95hiqc0b11"));
        check("https://v.redd.it/gyh95hiqc0b11/", PostLink.canonicalize("https://www.reddit.com/video/gyh95hiqc0b11/"));
        check(null, PostLink.canonicalize("https://reddit.com/r/aww/"));
        check(null, PostLink.canonicalize("https://www.reddit.com:443/comments/abc123/"));
        check(null, PostLink.canonicalize("https://reddit.com@invalid.example/comments/abc123/"));

        String pin = "https://www.pinterest.com/pin/664281013778109217/";
        check(pin, PostLink.canonicalize("https://pinterest.com/pin/664281013778109217/?utm_source=share"));
        check(pin, PostLink.canonicalize("https://www.pinterest.co.uk/pin/origami--664281013778109217/"));
        check(pin, PostLink.canonicalize("https://in.pinterest.com/pin/664281013778109217/sent/?invite_code=tracking"));
        check("https://pin.it/aBc123", PostLink.canonicalize("https://pin.it/aBc123"));
        check(null, PostLink.canonicalize("https://www.pinterest.com/nasa/space/"));
        check(null, PostLink.canonicalize("https://pinterest.ai/pin/664281013778109217/"));
        check(null, PostLink.canonicalize("https://pin.it.evil.example/aBc123"));
        check(null, PostLink.canonicalize("https://www.pinterest.com/pin/664281013778109217%2F876/"));
        check(pin, PostLink.canonicalize("https://instagram.com/profile/ https://pinterest.com/pin/664281013778109217/ https://v.redd.it/gyh95hiqc0b11"));
        check(true, PostLink.isShareLink(URI.create("https://www.instagram.com/share/reel/Abc_1")));
        check(true, PostLink.isShareLink(URI.create("https://www.reddit.com/r/aww/s/aQxOZ3duDQ")));
        check(true, PostLink.isShareLink(URI.create("https://pin.it/aBc123")));
        check(false, PostLink.isShareLink(URI.create(redditPost)));
        System.out.println(checks + " PostLink checks passed.");
    }
    private static void check(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("Expected " + expected + " but got " + actual);
        checks++;
    }
}
