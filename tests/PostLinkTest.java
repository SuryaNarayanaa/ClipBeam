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
        check(expected, PostLink.canonicalize("https://fxtwitter.com/PersonA/status/123"));
        check(expected, PostLink.canonicalize("https://vxtwitter.com/PersonA/status/123"));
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
        check(redditPost, PostLink.canonicalize("https://www.reddit.com/gallery/abc123"));
        check(redditPost, PostLink.canonicalize("https://redd.it/abc123"));
        check(redditPost, PostLink.canonicalize(redditPost));
        check("https://www.reddit.com/r/aww/s/aQxOZ3duDQ", PostLink.canonicalize("https://reddit.com/r/aww/s/aQxOZ3duDQ?utm_source=share"));
        check("https://v.redd.it/gyh95hiqc0b11", PostLink.canonicalize("https://v.redd.it/gyh95hiqc0b11"));
        check("https://v.redd.it/gyh95hiqc0b11/", PostLink.canonicalize("https://www.reddit.com/video/gyh95hiqc0b11/"));
        check("https://i.redd.it/photo123.jpg", PostLink.canonicalize("https://i.redd.it/photo123.jpg"));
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

        // YouTube
        String yt = "https://www.youtube.com/watch?v=jNQXAC9IVRw";
        check(yt, PostLink.canonicalize("https://www.youtube.com/watch?v=jNQXAC9IVRw&t=12s"));
        check(yt, PostLink.canonicalize("https://youtu.be/jNQXAC9IVRw?si=abc"));
        check(yt, PostLink.canonicalize("https://m.youtube.com/shorts/jNQXAC9IVRw"));
        check(yt, PostLink.canonicalize("https://music.youtube.com/watch?v=jNQXAC9IVRw"));
        check(null, PostLink.canonicalize("https://youtube.com.evil.example/watch?v=jNQXAC9IVRw"));

        // TikTok
        check("https://www.tiktok.com/@creator/video/7123456789012345678",
                PostLink.canonicalize("https://www.tiktok.com/@creator/video/7123456789012345678?is_from_webapp=1"));
        check("https://www.tiktok.com/@creator/photo/7123456789012345678",
                PostLink.canonicalize("https://m.tiktok.com/@creator/photo/7123456789012345678"));
        check("https://vm.tiktok.com/ZM8abc123/", PostLink.canonicalize("https://vm.tiktok.com/ZM8abc123/"));
        check("https://vt.tiktok.com/ZSF123abc/", PostLink.canonicalize("https://vt.tiktok.com/ZSF123abc"));

        // Facebook & Threads
        check("https://www.facebook.com/watch/?v=123456789", PostLink.canonicalize("https://www.facebook.com/watch/?v=123456789&ref=sharing"));
        check("https://www.facebook.com/reel/987654321/", PostLink.canonicalize("https://m.facebook.com/reel/987654321"));
        check("https://fb.watch/abc123XY/", PostLink.canonicalize("https://fb.watch/abc123XY/"));
        check("https://www.threads.net/@nasa/post/C12345abc", PostLink.canonicalize("https://www.threads.com/@nasa/post/C12345abc?xmt=1"));

        // Bluesky, Vimeo, Twitch, Snapchat, Dailymotion, LinkedIn
        check("https://bsky.app/profile/bsky.app/post/3l6oveex3ii2l",
                PostLink.canonicalize("https://bsky.app/profile/bsky.app/post/3l6oveex3ii2l"));
        check("https://vimeo.com/76979871", PostLink.canonicalize("https://player.vimeo.com/video/76979871?h=123"));
        check("https://vimeo.com/76979871/abcdef1234", PostLink.canonicalize("https://vimeo.com/76979871/abcdef1234"));
        check("https://clips.twitch.tv/FunnyClipSlug123",
                PostLink.canonicalize("https://www.twitch.tv/streamer/clip/FunnyClipSlug123?filter=clips"));
        check("https://www.twitch.tv/videos/123456789", PostLink.canonicalize("https://twitch.tv/videos/123456789"));
        check("https://www.snapchat.com/spotlight/W7_EDlXWTBiXAEEniNoMPwAAY",
                PostLink.canonicalize("https://www.snapchat.com/spotlight/W7_EDlXWTBiXAEEniNoMPwAAY"));
        check("https://t.snapchat.com/AbCd1234", PostLink.canonicalize("https://t.snapchat.com/AbCd1234"));
        check("https://www.dailymotion.com/video/x84sh87", PostLink.canonicalize("https://dai.ly/x84sh87"));
        check("https://www.linkedin.com/posts/user_demo-activity-12345",
                PostLink.canonicalize("https://www.linkedin.com/posts/user_demo-activity-12345?utm_source=share"));

        // Streamable, Imgur, Tumblr, Giphy, Tenor, SoundCloud, Bilibili, Rumble, Kick
        check("https://streamable.com/abc123", PostLink.canonicalize("https://streamable.com/e/abc123"));
        check(null, PostLink.canonicalize("https://streamable.com/pricing"));
        check("https://i.imgur.com/abc1234.gifv", PostLink.canonicalize("https://i.imgur.com/abc1234.gifv"));
        check("https://imgur.com/gallery/cool-post-abc123", PostLink.canonicalize("https://imgur.com/gallery/cool-post-abc123"));
        check("https://www.tumblr.com/staff/1234567890", PostLink.canonicalize("https://staff.tumblr.com/post/1234567890/slug"));
        check("https://giphy.com/gifs/3oEjI6SIIHBdRxXI40", PostLink.canonicalize("https://giphy.com/gifs/cat-3oEjI6SIIHBdRxXI40"));
        check("https://tenor.com/view/cat-dance-gif-12345678", PostLink.canonicalize("https://tenor.com/view/cat-dance-gif-12345678"));
        check("https://soundcloud.com/artist/track-name", PostLink.canonicalize("https://m.soundcloud.com/artist/track-name?si=1"));
        check(null, PostLink.canonicalize("https://soundcloud.com/discover/sets"));
        check("https://on.soundcloud.com/aBcDe123", PostLink.canonicalize("https://on.soundcloud.com/aBcDe123"));
        check("https://www.bilibili.com/video/BV1xx411c7mD", PostLink.canonicalize("https://www.bilibili.com/video/BV1xx411c7mD/?p=1"));
        check("https://b23.tv/abc1234", PostLink.canonicalize("https://b23.tv/abc1234"));
        check("https://rumble.com/v1abc2-sample-video.html", PostLink.canonicalize("https://rumble.com/v1abc2-sample-video.html"));
        check("https://kick.com/streamer/clips/clip_01HABCDEFGHJKLMNPQRSTUVWX",
                PostLink.canonicalize("https://kick.com/streamer/clips/clip_01HABCDEFGHJKLMNPQRSTUVWX"));

        // Share links
        check(true, PostLink.isShareLink(URI.create("https://www.instagram.com/share/reel/Abc_1")));
        check(true, PostLink.isShareLink(URI.create("https://www.reddit.com/r/aww/s/aQxOZ3duDQ")));
        check(true, PostLink.isShareLink(URI.create("https://pin.it/aBc123")));
        check(true, PostLink.isShareLink(URI.create("https://vm.tiktok.com/ZM8abc123/")));
        check(true, PostLink.isShareLink(URI.create("https://fb.watch/abc123XY/")));
        check(true, PostLink.isShareLink(URI.create("https://t.snapchat.com/AbCd1234")));
        check(true, PostLink.isShareLink(URI.create("https://on.soundcloud.com/aBcDe123")));
        check(true, PostLink.isShareLink(URI.create("https://b23.tv/abc1234")));
        check(false, PostLink.isShareLink(URI.create(redditPost)));
        System.out.println(checks + " PostLink checks passed.");
    }
    private static void check(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("Expected " + expected + " but got " + actual);
        checks++;
    }
}
