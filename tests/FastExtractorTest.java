package app.xshare.clip;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class FastExtractorTest {
    private static int checks;

    public static void main(String[] args) {
        testMiniJson();
        testX();
        testReddit();
        testPinterest();
        testInstagram();
        testHostValidation();
        System.out.println(checks + " FastExtractor & MiniJson checks passed.");
    }

    private static void testMiniJson() {
        Map<String, Object> obj = MiniJson.asMap(MiniJson.parse(
                "{\"a\":123,\"b\":\"hi\\/there\\u0026ok\",\"c\":[true,false,null,-4.5],\"d\":{\"nested\":\"yes\"}}"));
        check(123L, MiniJson.asLong(obj.get("a"), -1));
        check("hi/there&ok", MiniJson.asString(obj.get("b")));
        List<Object> arr = MiniJson.asList(obj.get("c"));
        check(4, arr.size());
        check(Boolean.TRUE, arr.get(0));
        check(Boolean.FALSE, arr.get(1));
        check(null, arr.get(2));
        check("yes", MiniJson.asString(MiniJson.findKey(obj, "nested")));
    }

    private static void testX() {
        String tok = FastExtractor.xSyndicationToken("2131584502346698844");
        check(true, tok != null && !tok.isEmpty() && !tok.contains("0") && !tok.contains("."));

        // Prefers H.264 <=720p (both landscape 1280x720 and portrait 720x1280), skipping 1080p & HEVC.
        String xJson = "{\"mediaDetails\":[{"
                + "\"type\":\"video\",\"video_info\":{\"variants\":["
                + "{\"content_type\":\"application/x-mpegURL\",\"url\":\"https://video.twimg.com/a.m3u8\"},"
                + "{\"bitrate\":832000,\"content_type\":\"video/mp4\",\"url\":\"https://video.twimg.com/v/avc1/640x360/low.mp4\"},"
                + "{\"bitrate\":2176000,\"content_type\":\"video/mp4\",\"url\":\"https://video.twimg.com/v/avc1/720x1280/hd720.mp4\"},"
                + "{\"bitrate\":5000000,\"content_type\":\"video/mp4\",\"url\":\"https://video.twimg.com/v/avc1/1080x1920/hd1080.mp4\"},"
                + "{\"bitrate\":3000000,\"content_type\":\"video/mp4\",\"url\":\"https://video.twimg.com/v/hvc1/720x1280/hevc.mp4\"}"
                + "]}}]}";
        List<FastExtractor.MediaItem> items = FastExtractor.parseXJson(xJson);
        check(1, items.size());
        check("https://video.twimg.com/v/avc1/720x1280/hd720.mp4", items.get(0).videoUrl.toString());

        // Animated GIF with bitrate 0
        String gifJson = "{\"mediaDetails\":[{\"type\":\"animated_gif\",\"video_info\":{\"variants\":["
                + "{\"bitrate\":0,\"content_type\":\"video/mp4\",\"url\":\"https://video.twimg.com/tweet_video/abc.mp4\"}"
                + "]}}]}";
        List<FastExtractor.MediaItem> gifItems = FastExtractor.parseXJson(gifJson);
        check(1, gifItems.size());
        check("https://video.twimg.com/tweet_video/abc.mp4", gifItems.get(0).videoUrl.toString());

        // Untrusted CDN host rejected
        String evilJson = "{\"mediaDetails\":[{\"video_info\":{\"variants\":["
                + "{\"bitrate\":1000,\"content_type\":\"video/mp4\",\"url\":\"https://evil.example/v.mp4\"}"
                + "]}}]}";
        check(0, FastExtractor.parseXJson(evilJson).size());
    }

    private static void testReddit() {
        URI mpd = URI.create("https://v.redd.it/9q4yfeaco18e1/DASHPlaylist.mpd?a=1");
        String xml = "<MPD><Period>"
                + "<AdaptationSet contentType=\"video\">"
                + "<Representation bandwidth=\"1299902\" codecs=\"avc1.4d401f\" height=\"480\" mimeType=\"video/mp4\" width=\"524\"><BaseURL>DASH_480.mp4</BaseURL></Representation>"
                + "<Representation bandwidth=\"2509630\" codecs=\"avc1.4d401f\" height=\"720\" mimeType=\"video/mp4\" width=\"786\"><BaseURL>DASH_720.mp4</BaseURL></Representation>"
                + "<Representation bandwidth=\"4800000\" codecs=\"avc1.640028\" height=\"1080\" mimeType=\"video/mp4\" width=\"1178\"><BaseURL>DASH_1080.mp4</BaseURL></Representation>"
                + "</AdaptationSet>"
                + "<AdaptationSet contentType=\"audio\">"
                + "<Representation bandwidth=\"64000\" codecs=\"mp4a.40.2\" mimeType=\"audio/mp4\"><BaseURL>DASH_AUDIO_64.mp4</BaseURL></Representation>"
                + "<Representation bandwidth=\"128000\" codecs=\"mp4a.40.2\" mimeType=\"audio/mp4\"><BaseURL>DASH_AUDIO_128.mp4</BaseURL></Representation>"
                + "</AdaptationSet>"
                + "</Period></MPD>";
        FastExtractor.MediaItem item = FastExtractor.parseRedditMpd(mpd, xml);
        check(true, item != null);
        check("https://v.redd.it/9q4yfeaco18e1/DASH_720.mp4", item.videoUrl.toString());
        check("https://v.redd.it/9q4yfeaco18e1/DASH_AUDIO_128.mp4", item.audioUrl.toString());

        // Silent Reddit video (no audio AdaptationSet)
        String silentXml = "<MPD><Period><AdaptationSet contentType=\"video\">"
                + "<Representation bandwidth=\"900000\" codecs=\"avc1.4d401e\" height=\"480\" mimeType=\"video/mp4\" width=\"480\"><BaseURL>DASH_480.mp4</BaseURL></Representation>"
                + "</AdaptationSet></Period></MPD>";
        FastExtractor.MediaItem silent = FastExtractor.parseRedditMpd(mpd, silentXml);
        check(true, silent != null);
        check("https://v.redd.it/9q4yfeaco18e1/DASH_480.mp4", silent.videoUrl.toString());
        check(null, silent.audioUrl);

        // ClipSource manifest attr unescaping
        URI parsedAttr = ClipSource.parseRedditManifestAttr("<div data-mpd-url=\"https://v.redd.it/abc123/DASHPlaylist.mpd?a=1&amp;v=1\">");
        check("https://v.redd.it/abc123/DASHPlaylist.mpd?a=1&v=1", parsedAttr.toString());
        check(null, ClipSource.parseRedditManifestAttr("<div data-mpd-url=\"https://evil.example/abc/DASHPlaylist.mpd\">"));
    }

    private static void testPinterest() {
        String pinJson = "{\"resource_response\":{\"data\":{\"videos\":{\"video_list\":{"
                + "\"V_HLSV4\":{\"url\":\"https://v1.pinimg.com/videos/mc/hls/a.m3u8\",\"width\":1080,\"height\":1920},"
                + "\"V_720P\":{\"url\":\"https://v1.pinimg.com/videos/mc/720p/a.mp4\",\"width\":1080,\"height\":1920}"
                + "}}}}}";
        List<FastExtractor.MediaItem> items = FastExtractor.parsePinterestJson(pinJson);
        check(1, items.size());
        check("https://v1.pinimg.com/videos/mc/720p/a.mp4", items.get(0).videoUrl.toString());

        // Story pin with multiple V_EXP entries
        String storyJson = "{\"resource_response\":{\"data\":{\"story_pin_data\":{\"pages\":[{\"blocks\":[{\"video\":{\"video_list\":{"
                + "\"V_EXP4\":{\"url\":\"https://v1.pinimg.com/videos/mc/expMp4/x_t2.mp4\",\"width\":640,\"height\":1138},"
                + "\"V_EXP7\":{\"url\":\"https://v1.pinimg.com/videos/mc/720p/x.mp4\",\"width\":640,\"height\":1138}"
                + "}}}]}]}}}}";
        List<FastExtractor.MediaItem> storyItems = FastExtractor.parsePinterestJson(storyJson);
        check(1, storyItems.size());
        check("https://v1.pinimg.com/videos/mc/720p/x.mp4", storyItems.get(0).videoUrl.toString());

        // HLS-only pin returns empty (triggers fallback)
        String hlsOnly = "{\"resource_response\":{\"data\":{\"videos\":{\"video_list\":{"
                + "\"V_HLSV4\":{\"url\":\"https://v1.pinimg.com/videos/mc/hls/a.m3u8\"}"
                + "}}}}}";
        check(0, FastExtractor.parsePinterestJson(hlsOnly).size());
    }

    private static void testInstagram() {
        String html = "<html><body><script type=\"application/json\" data-sjs>"
                + "{\"require\":[[\"Relay\",{\"data\":{\"xig_polaris_media\":{\"if_not_gated_logged_out\":{"
                + "\"video_versions\":[{\"type\":102,\"url\":\"https:\\/\\/scontent.cdninstagram.com\\/v\\/alt.mp4?a=1\\u0026b=2\"},"
                + "{\"type\":101,\"url\":\"https:\\/\\/instagram.fcjb3-1.fna.fbcdn.net\\/v\\/main.mp4?a=1\\u0026b=2\"}]"
                + "}}}}]]}</script><div>tail</div></body></html>";
        String scriptJson = FastExtractor.extractInstagramScriptFromHtml(html);
        check(true, scriptJson != null && scriptJson.startsWith("{"));
        List<FastExtractor.MediaItem> items = FastExtractor.parseInstagramPolarisJson(scriptJson);
        check(1, items.size());
        check("https://instagram.fcjb3-1.fna.fbcdn.net/v/main.mp4?a=1&b=2", items.get(0).videoUrl.toString());

        // Carousel with 2 videos and 1 photo
        String carouselJson = "{\"xig_polaris_media\":{\"if_not_gated_logged_out\":{\"carousel_media\":["
                + "{\"video_versions\":[{\"type\":101,\"url\":\"https://scontent.cdninstagram.com/v/1.mp4\"}]},"
                + "{\"image_versions2\":{}},"
                + "{\"video_versions\":[{\"type\":101,\"url\":\"https://scontent.cdninstagram.com/v/2.mp4\"}]}"
                + "]}}}";
        List<FastExtractor.MediaItem> carousel = FastExtractor.parseInstagramPolarisJson(carouselJson);
        check(2, carousel.size());
        check("https://scontent.cdninstagram.com/v/1.mp4", carousel.get(0).videoUrl.toString());
        check("https://scontent.cdninstagram.com/v/2.mp4", carousel.get(1).videoUrl.toString());
    }

    private static void testHostValidation() {
        check(true, FastExtractor.isAllowedMediaUri(URI.create("https://video.twimg.com/a.mp4"), "x"));
        check(false, FastExtractor.isAllowedMediaUri(URI.create("http://video.twimg.com/a.mp4"), "x"));
        check(false, FastExtractor.isAllowedMediaUri(URI.create("https://video.twimg.com.evil.com/a.mp4"), "x"));
        check(true, FastExtractor.isAllowedMediaUri(URI.create("https://v.redd.it/abc/DASH_720.mp4"), "reddit"));
        check(false, FastExtractor.isAllowedMediaUri(URI.create("https://evil.v.redd.it/a.mp4"), "reddit"));
        check(true, FastExtractor.isAllowedMediaUri(URI.create("https://v1.pinimg.com/a.mp4"), "pinterest"));
        check(true, FastExtractor.isAllowedMediaUri(URI.create("https://instagram.fcjb3-1.fna.fbcdn.net/a.mp4"), "instagram"));
        check(true, FastExtractor.isAllowedMediaUri(URI.create("https://scontent.cdninstagram.com/a.mp4"), "instagram"));
        check(false, FastExtractor.isAllowedMediaUri(URI.create("https://user@v1.pinimg.com/a.mp4"), "pinterest"));
    }

    private static void check(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("Expected <" + expected + "> but got <" + actual + ">");
        }
        checks++;
    }
}
