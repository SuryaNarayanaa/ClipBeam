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
        testXText();
        testReddit();
        testPinterest();
        testInstagram();
        testYouTube();
        testTikTok();
        testFacebookAndThreads();
        testBluesky();
        testVimeoAndTwitch();
        testOtherPlatforms();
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

        // HD mode selects 1080p AVC
        List<FastExtractor.MediaItem> hdItems = FastExtractor.parseXJson(xJson, "hd");
        check("https://video.twimg.com/v/avc1/1080x1920/hd1080.mp4", hdItems.get(0).videoUrl.toString());

        // Animated GIF with bitrate 0
        String gifJson = "{\"mediaDetails\":[{\"type\":\"animated_gif\",\"video_info\":{\"variants\":["
                + "{\"bitrate\":0,\"content_type\":\"video/mp4\",\"url\":\"https://video.twimg.com/tweet_video/abc.mp4\"}"
                + "]}}]}";
        List<FastExtractor.MediaItem> gifItems = FastExtractor.parseXJson(gifJson);
        check(1, gifItems.size());
        check("https://video.twimg.com/tweet_video/abc.mp4", gifItems.get(0).videoUrl.toString());

        // Photo tweet
        String photoJson = "{\"mediaDetails\":[{\"type\":\"photo\",\"media_url_https\":\"https://pbs.twimg.com/media/abc.png\"}]}";
        List<FastExtractor.MediaItem> photoItems = FastExtractor.parseXJson(photoJson);
        check(1, photoItems.size());
        check("image", photoItems.get(0).kind);
        check("image/png", photoItems.get(0).mimeType);

        // Untrusted CDN host rejected
        String evilJson = "{\"mediaDetails\":[{\"video_info\":{\"variants\":["
                + "{\"bitrate\":1000,\"content_type\":\"video/mp4\",\"url\":\"https://evil.example/v.mp4\"}"
                + "]}}]}";
        check(0, FastExtractor.parseXJson(evilJson).size());
    }

    private static void testXText() {
        String post = """
                {"__typename":"Tweet","id_str":"123","text":"Hello 🌍\\nمرحبا\\n東京",
                 "user":{"name":"Zoë","screen_name":"zoe"},
                 "created_at":"2025-01-01T14:15:00.000Z",
                 "card":{"thumbnail":{"media_url_https":"https://example.com/preview.jpg"}}}
                """.trim();
        FastExtractor.XPost result = FastExtractor.parseXPost(post, "123", "audio");
        check(0, result.media().size());
        check("Hello 🌍\nمرحبا\n東京", result.card().body());
        check("Zoë", result.card().name());
        check("zoe", result.card().handle());
        check("2025-01-01T14:15:00.000Z", result.card().timestamp());

        String longBody = "👩🏽‍💻 café हिन्दी ".repeat(160);
        String longPost = post.replace("Hello 🌍", longBody);
        check(longBody + "\nمرحبا\n東京", FastExtractor.parseXPost(longPost, "123", "auto").card().body());
        check(null, FastExtractor.parseXPost(post, "456", "auto").card());
        check(null, FastExtractor.parseXPost("{}", "123", "auto").card());
        check(null, FastExtractor.parseXPost(post.replace("Tweet", "TweetTombstone"), "123", "auto").card());
        check(null, FastExtractor.parseXPost(post.replace("zoe", ""), "123", "auto").card());
        check(null, FastExtractor.parseXPost(post.replace("\"name\"", "\"protected\":true,\"name\""), "123", "auto").card());

        String prefix = post.substring(0, post.length() - 1) + ",";
        for (String signal : List.of("\"errors\":[{}]", "\"truncated\":true", "\"photos\":[{}]",
                "\"video\":{}", "\"entities\":{\"media\":[{}]}", "\"extended_entities\":{\"media\":[{}]}",
                "\"mediaDetails\":{}", "\"mediaDetails\":[{\"type\":\"animated_gif\"}]",
                "\"mediaDetails\":[{\"type\":\"photo\",\"media_url_https\":\"https://evil.example/p.png\"}]")) {
            check(null, FastExtractor.parseXPost(prefix + signal + "}", "123", "auto").card());
        }
        String media = prefix + """
                "mediaDetails":[{"type":"photo","media_url_https":"https://pbs.twimg.com/media/abc.png"}]}
                """;
        FastExtractor.XPost photo = FastExtractor.parseXPost(media, "123", "auto");
        check(null, photo.card());
        check("image/png", photo.media().get(0).mimeType);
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

        // HD mode picks 1080p
        FastExtractor.MediaItem hdItem = FastExtractor.parseRedditMpd(mpd, xml, "hd");
        check("https://v.redd.it/9q4yfeaco18e1/DASH_1080.mp4", hdItem.videoUrl.toString());

        // Audio mode picks M4A audio only
        FastExtractor.MediaItem audioItem = FastExtractor.parseRedditMpd(mpd, xml, "audio");
        check("audio", audioItem.kind);
        check("m4a", audioItem.ext);
        check("https://v.redd.it/9q4yfeaco18e1/DASH_AUDIO_128.mp4", audioItem.videoUrl.toString());

        // Silent Reddit video
        String silentXml = "<MPD><Period><AdaptationSet contentType=\"video\">"
                + "<Representation bandwidth=\"900000\" codecs=\"avc1.4d401e\" height=\"480\" mimeType=\"video/mp4\" width=\"480\"><BaseURL>DASH_480.mp4</BaseURL></Representation>"
                + "</AdaptationSet></Period></MPD>";
        FastExtractor.MediaItem silent = FastExtractor.parseRedditMpd(mpd, silentXml);
        check(true, silent != null);
        check("https://v.redd.it/9q4yfeaco18e1/DASH_480.mp4", silent.videoUrl.toString());
        check(null, silent.audioUrl);

        // Reddit gallery JSON
        String galJson = "[{\"data\":{\"children\":[{\"data\":{\"gallery_data\":{\"items\":[{\"media_id\":\"m1\"}]},"
                + "\"media_metadata\":{\"m1\":{\"s\":{\"u\":\"https://i.redd.it/img1.jpg?a=1&amp;b=2\"}}}}}]}}]";
        List<FastExtractor.MediaItem> gal = FastExtractor.parseRedditPostJson(galJson);
        check(1, gal.size());
        check("image", gal.get(0).kind);
        check("https://i.redd.it/img1.jpg?a=1&b=2", gal.get(0).videoUrl.toString());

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
        check(false, items.get(0).isHls);

        // HLS-only pin now returns HLS MediaItem
        String hlsOnly = "{\"resource_response\":{\"data\":{\"videos\":{\"video_list\":{"
                + "\"V_HLSV4\":{\"url\":\"https://v1.pinimg.com/videos/mc/hls/a.m3u8\"}"
                + "}}}}}";
        List<FastExtractor.MediaItem> hlsItems = FastExtractor.parsePinterestJson(hlsOnly);
        check(1, hlsItems.size());
        check(true, hlsItems.get(0).isHls);

        // Image Pin
        String imgPin = "{\"resource_response\":{\"data\":{\"images\":{\"orig\":{\"url\":\"https://i.pinimg.com/originals/a/b/c.jpg\"}}}}}";
        List<FastExtractor.MediaItem> imgItems = FastExtractor.parsePinterestJson(imgPin);
        check(1, imgItems.size());
        check("image", imgItems.get(0).kind);
        check("image/jpeg", imgItems.get(0).mimeType);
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

        // Carousel with 2 videos and 1 photo (all 3 now supported!)
        String carouselJson = "{\"xig_polaris_media\":{\"if_not_gated_logged_out\":{\"carousel_media\":["
                + "{\"video_versions\":[{\"type\":101,\"url\":\"https://scontent.cdninstagram.com/v/1.mp4\"}]},"
                + "{\"image_versions2\":{\"candidates\":[{\"url\":\"https://scontent.cdninstagram.com/p/photo.jpg\",\"width\":1080,\"height\":1080}]}},"
                + "{\"video_versions\":[{\"type\":101,\"url\":\"https://scontent.cdninstagram.com/v/2.mp4\"}]}"
                + "]}}}";
        List<FastExtractor.MediaItem> carousel = FastExtractor.parseInstagramPolarisJson(carouselJson);
        check(3, carousel.size());
        check("video", carousel.get(0).kind);
        check("image", carousel.get(1).kind);
        check("video", carousel.get(2).kind);
    }

    private static void testYouTube() {
        String ytJson = "{\"videoDetails\":{\"isLive\":false},\"streamingData\":{\"adaptiveFormats\":["
                + "{\"url\":\"https://rr1.googlevideo.com/v720\",\"mimeType\":\"video/mp4; codecs=\\\"avc1.4d401f\\\"\",\"width\":1280,\"height\":720,\"bitrate\":2000000,\"contentLength\":\"5000000\"},"
                + "{\"url\":\"https://rr1.googlevideo.com/v1080\",\"mimeType\":\"video/mp4; codecs=\\\"avc1.640028\\\"\",\"width\":1920,\"height\":1080,\"bitrate\":4500000,\"contentLength\":\"12000000\"},"
                + "{\"url\":\"https://rr1.googlevideo.com/webm\",\"mimeType\":\"video/webm; codecs=\\\"vp09\\\"\",\"width\":1280,\"height\":720,\"bitrate\":1500000,\"contentLength\":\"4000000\"},"
                + "{\"url\":\"https://rr1.googlevideo.com/a140\",\"mimeType\":\"audio/mp4; codecs=\\\"mp4a.40.2\\\"\",\"bitrate\":128000,\"contentLength\":\"1000000\"},"
                + "{\"url\":\"https://rr1.googlevideo.com/a251\",\"mimeType\":\"audio/webm; codecs=\\\"opus\\\"\",\"bitrate\":140000,\"contentLength\":\"1000000\"}"
                + "]}}";
        List<FastExtractor.MediaItem> auto = FastExtractor.parseYouTubePlayerJson(ytJson, "auto");
        check(1, auto.size());
        check("https://rr1.googlevideo.com/v720", auto.get(0).videoUrl.toString());
        check("https://rr1.googlevideo.com/a140", auto.get(0).audioUrl.toString());

        List<FastExtractor.MediaItem> hd = FastExtractor.parseYouTubePlayerJson(ytJson, "hd");
        check("https://rr1.googlevideo.com/v1080", hd.get(0).videoUrl.toString());

        List<FastExtractor.MediaItem> webm = FastExtractor.parseYouTubePlayerJson(ytJson, "webm");
        check("video/webm", webm.get(0).mimeType);
        check("https://rr1.googlevideo.com/webm", webm.get(0).videoUrl.toString());
        check("https://rr1.googlevideo.com/a251", webm.get(0).audioUrl.toString());

        List<FastExtractor.MediaItem> audio = FastExtractor.parseYouTubePlayerJson(ytJson, "audio");
        check("audio", audio.get(0).kind);
        check("audio/mp4", audio.get(0).mimeType);
        check("https://rr1.googlevideo.com/a140", audio.get(0).videoUrl.toString());
    }

    private static void testTikTok() {
        String html = "<script id=\"__UNIVERSAL_DATA_FOR_REHYDRATION__\">{\"__DEFAULT_SCOPE__\":{\"webapp.video-detail\":{\"itemInfo\":{\"itemStruct\":{"
                + "\"video\":{\"playAddr\":\"https://v16.tiktokcdn.com/video.mp4\"},"
                + "\"music\":{\"playUrl\":\"https://sf16.tiktokcdn.com/sound.mp3\"}"
                + "}}}}}</script>";
        List<FastExtractor.MediaItem> vid = FastExtractor.parseTikTokHtml(html, "auto");
        check(1, vid.size());
        check("https://v16.tiktokcdn.com/video.mp4", vid.get(0).videoUrl.toString());

        List<FastExtractor.MediaItem> aud = FastExtractor.parseTikTokHtml(html, "audio");
        check(1, aud.size());
        check("audio", aud.get(0).kind);
        check("audio/mpeg", aud.get(0).mimeType);
    }

    private static void testFacebookAndThreads() {
        String fbHtml = "{\"browser_native_sd_url\":\"https:\\/\\/video.fna.fbcdn.net\\/sd.mp4?a=1\\u0026b=2\","
                + "\"browser_native_hd_url\":\"https:\\/\\/video.fna.fbcdn.net\\/hd.mp4\"}";
        check("https://video.fna.fbcdn.net/sd.mp4?a=1&b=2", FastExtractor.parseFacebookHtml(fbHtml, "auto").get(0).videoUrl.toString());
        check("https://video.fna.fbcdn.net/hd.mp4", FastExtractor.parseFacebookHtml(fbHtml, "hd").get(0).videoUrl.toString());

        String threadsHtml = "<script type=\"application/json\">{\"post\":{\"video_versions\":[{\"type\":101,\"url\":\"https://scontent.cdninstagram.com/t/v.mp4\"}]}}</script>";
        check("https://scontent.cdninstagram.com/t/v.mp4", FastExtractor.parseThreadsHtml(threadsHtml, "auto").get(0).videoUrl.toString());
    }

    private static void testBluesky() {
        String bskyVid = "{\"thread\":{\"post\":{\"author\":{\"did\":\"did:plc:abc123\"},\"embed\":{\"$type\":\"app.bsky.embed.video#view\",\"cid\":\"bafkrei123\"}}}}";
        List<FastExtractor.MediaItem> bv = FastExtractor.parseBlueskyThreadJson(bskyVid, "auto");
        check(1, bv.size());
        check(true, bv.get(0).videoUrl.toString().contains("com.atproto.sync.getBlob"));

        String bskyImg = "{\"thread\":{\"post\":{\"author\":{\"did\":\"did:plc:abc123\"},\"embed\":{\"$type\":\"app.bsky.embed.images#view\",\"images\":[{\"fullsize\":\"https://cdn.bsky.app/img/full.webp\"}]}}}}";
        List<FastExtractor.MediaItem> bi = FastExtractor.parseBlueskyThreadJson(bskyImg, "auto");
        check(1, bi.size());
        check("image", bi.get(0).kind);
        check("image/webp", bi.get(0).mimeType);
    }

    private static void testVimeoAndTwitch() {
        String vimeoJson = "{\"request\":{\"files\":{\"progressive\":["
                + "{\"width\":1280,\"height\":720,\"url\":\"https://vod-progressive.akamaized.net/720.mp4\"},"
                + "{\"width\":1920,\"height\":1080,\"url\":\"https://vod-progressive.akamaized.net/1080.mp4\"}"
                + "]}}}";
        check("https://vod-progressive.akamaized.net/720.mp4", FastExtractor.parseVimeoConfigJson(vimeoJson, "auto").get(0).videoUrl.toString());
        check("https://vod-progressive.akamaized.net/1080.mp4", FastExtractor.parseVimeoConfigJson(vimeoJson, "hd").get(0).videoUrl.toString());

        String twitchJson = "[{\"data\":{\"clip\":{\"playbackAccessToken\":{\"signature\":\"sig1\",\"value\":\"tok1\"},"
                + "\"videoQualities\":[{\"quality\":\"720\",\"sourceURL\":\"https://production.assets.clips.twitchcdn.net/c720.mp4\"},"
                + "{\"quality\":\"1080\",\"sourceURL\":\"https://production.assets.clips.twitchcdn.net/c1080.mp4\"}]}}}]";
        check(true, FastExtractor.parseTwitchClipJson(twitchJson, "auto").get(0).videoUrl.toString().contains("c720.mp4?sig=sig1"));
        check(true, FastExtractor.parseTwitchClipJson(twitchJson, "hd").get(0).videoUrl.toString().contains("c1080.mp4?sig=sig1"));
    }

    private static void testOtherPlatforms() {
        // Giphy MP4 vs GIF
        check("https://media.giphy.com/media/3oEjI6SIIHBdRxXI40/giphy.mp4",
                FastExtractor.extractGiphy(URI.create("https://giphy.com/gifs/3oEjI6SIIHBdRxXI40"), "auto").get(0).videoUrl.toString());
        FastExtractor.MediaItem gGif = FastExtractor.extractGiphy(URI.create("https://giphy.com/gifs/3oEjI6SIIHBdRxXI40"), "gif").get(0);
        check("image/gif", gGif.mimeType);
        check("https://media.giphy.com/media/3oEjI6SIIHBdRxXI40/giphy.gif", gGif.videoUrl.toString());

        // Rumble MP4 vs WebM
        String rumbleJson = "{\"ua\":{\"mp4\":{\"720\":{\"url\":\"https://sp.rmbl.ws/v720.mp4\",\"meta\":{\"h\":720}}},"
                + "\"webm\":{\"720\":{\"url\":\"https://sp.rmbl.ws/v720.webm\",\"meta\":{\"h\":720}}}}}";
        check("video/mp4", FastExtractor.parseRumbleJson(rumbleJson, "auto").get(0).mimeType);
        check("video/webm", FastExtractor.parseRumbleJson(rumbleJson, "webm").get(0).mimeType);

        // Streamable
        String stJson = "{\"files\":{\"mp4\":{\"url\":\"//cdn-cf-east.streamable.com/video/mp4/abc.mp4\"}}}";
        check("https://cdn-cf-east.streamable.com/video/mp4/abc.mp4",
                FastExtractor.parseStreamableJson(stJson, "auto").get(0).videoUrl.toString());

        // Kick
        String kickJson = "{\"clip\":{\"clip_url\":\"https://clips.kick.com/tmp/clip.m3u8\"}}";
        FastExtractor.MediaItem kItem = FastExtractor.parseKickClipJson(kickJson).get(0);
        check(true, kItem.isHls);

        // Bilibili
        String biliJson = "{\"data\":{\"durl\":[{\"url\":\"http://upos-sz.bilivideo.com/v.mp4\"}]}}";
        check("https://upos-sz.bilivideo.com/v.mp4", FastExtractor.parseBilibiliPlayJson(biliJson).get(0).videoUrl.toString());

        // Dailymotion
        String dmJson = "{\"qualities\":{\"auto\":[{\"type\":\"application/x-mpegURL\",\"url\":\"https://vod.dmcdn.net/master.m3u8\"}]}}";
        check(true, FastExtractor.parseDailymotionJson(dmJson, "auto").get(0).isHls);

        // LinkedIn
        String liHtml = "<video data-sources=\"[{&quot;src&quot;:&quot;https://dms.licdn.com/v.mp4&quot;,&quot;data-bitrate&quot;:1500000}]\"></video>";
        check("https://dms.licdn.com/v.mp4", FastExtractor.parseLinkedInHtml(liHtml, "auto").get(0).videoUrl.toString());
    }

    private static void testHostValidation() {
        check(true, FastExtractor.isAllowedMediaUri(URI.create("https://video.twimg.com/a.mp4"), "x"));
        check(true, FastExtractor.isAllowedMediaUri(URI.create("https://pbs.twimg.com/media/a.jpg"), "x"));
        check(false, FastExtractor.isAllowedMediaUri(URI.create("http://video.twimg.com/a.mp4"), "x"));
        check(false, FastExtractor.isAllowedMediaUri(URI.create("https://video.twimg.com.evil.com/a.mp4"), "x"));
        check(true, FastExtractor.isAllowedMediaUri(URI.create("https://v.redd.it/abc/DASH_720.mp4"), "reddit"));
        check(true, FastExtractor.isAllowedMediaUri(URI.create("https://i.redd.it/abc.png"), "reddit"));
        check(false, FastExtractor.isAllowedMediaUri(URI.create("https://evil.v.redd.it/a.mp4"), "reddit"));
        check(true, FastExtractor.isAllowedMediaUri(URI.create("https://v1.pinimg.com/a.mp4"), "pinterest"));
        check(true, FastExtractor.isAllowedMediaUri(URI.create("https://instagram.fcjb3-1.fna.fbcdn.net/a.mp4"), "instagram"));
        check(true, FastExtractor.isAllowedMediaUri(URI.create("https://scontent.cdninstagram.com/a.mp4"), "instagram"));
        check(true, FastExtractor.isAllowedMediaUri(URI.create("https://rr4---sn-abc.googlevideo.com/videoplayback"), "youtube"));
        check(false, FastExtractor.isAllowedMediaUri(URI.create("https://googlevideo.com.evil.com/a"), "youtube"));
        check(true, FastExtractor.isAllowedMediaUri(URI.create("https://v16.tiktokcdn.com/v.mp4"), "tiktok"));
        check(true, FastExtractor.isAllowedMediaUri(URI.create("https://bsky.social/xrpc/com.atproto.sync.getBlob?did=a&cid=b"), "bluesky"));
        check(false, FastExtractor.isAllowedMediaUri(URI.create("https://user@v1.pinimg.com/a.mp4"), "pinterest"));
    }

    private static void check(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("Expected <" + expected + "> but got <" + actual + ">");
        }
        checks++;
    }
}
