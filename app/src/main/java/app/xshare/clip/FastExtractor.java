package app.xshare.clip;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * Pure-Java native extractors for 23 major platforms and all major video, audio, GIF, and image formats.
 * Avoids spawning Python / yt-dlp on the hot path; returns empty list to trigger yt-dlp fallback.
 */
final class FastExtractor {
    static final int MAX_CLIPS = 4;
    private static final long MAX_MEDIA_BYTES = 64L * 1024L * 1024L;
    private static final int MAX_HTML_CHARS = 1_600_000;
    private static final int MAX_JSON_BYTES = 1_500_000;

    private static final Pattern X_ID = Pattern.compile("/i/web/status/([0-9]{1,20})");
    private static final Pattern X_DIMS = Pattern.compile("/([0-9]{2,4})x([0-9]{2,4})/");
    private static final Pattern IG_CODE = Pattern.compile("/(?:p|reel|tv)/([A-Za-z0-9_-]{1,32})/?");
    private static final Pattern PIN_ID = Pattern.compile("/pin/([0-9]{1,25})/?");
    private static final Pattern PIN_EXP = Pattern.compile("V_EXP([0-9]+)");
    private static final Pattern BSKY_PATH = Pattern.compile("/profile/([A-Za-z0-9._:%-]{1,128})/post/([A-Za-z0-9]{1,32})/?");
    private static final Pattern VIMEO_PATH = Pattern.compile("/([0-9]{1,16})(?:/([a-f0-9]{6,20}))?/?");
    private static final Pattern TWITCH_CLIP_PATH = Pattern.compile("/([A-Za-z0-9_-]{4,128})/?");
    private static final Pattern DM_PATH = Pattern.compile("/video/([A-Za-z0-9]{4,20})/?");
    private static final Pattern STREAMABLE_PATH = Pattern.compile("/([A-Za-z0-9]{4,16})/?");
    private static final Pattern GIPHY_PATH = Pattern.compile("/gifs/([A-Za-z0-9]{8,25})/?");
    private static final Pattern BILI_PATH = Pattern.compile("/video/(BV[A-Za-z0-9]{10}|av[0-9]{1,15})/?");
    private static final Pattern RUMBLE_EMBED_PATH = Pattern.compile("/embed/(v[a-z0-9]{4,12})/?");
    private static final Pattern KICK_CLIP_PATH = Pattern.compile("/[A-Za-z0-9_-]{1,64}/clips/(clip_[A-Za-z0-9]{16,40})/?");

    private static final Pattern SCRIPT_TIKTOK_UNIVERSAL = Pattern.compile(
            "<script[^>]*id=\"__UNIVERSAL_DATA_FOR_REHYDRATION__\"[^>]*>([\\s\\S]*?)</script>", Pattern.CASE_INSENSITIVE);
    private static final Pattern SCRIPT_TIKTOK_SIGI = Pattern.compile(
            "<script[^>]*id=\"SIGI_STATE\"[^>]*>([\\s\\S]*?)</script>", Pattern.CASE_INSENSITIVE);
    private static final Pattern SCRIPT_NEXT_DATA = Pattern.compile(
            "<script[^>]*id=\"__NEXT_DATA__\"[^>]*>([\\s\\S]*?)</script>", Pattern.CASE_INSENSITIVE);
    private static final Pattern SCRIPT_APP_JSON = Pattern.compile(
            "<script[^>]*type=\"application/json\"[^>]*>([\\s\\S]*?)</script>", Pattern.CASE_INSENSITIVE);
    private static final Pattern LINKEDIN_DATA_SOURCES = Pattern.compile("data-sources=\"([^\"]+)\"", Pattern.CASE_INSENSITIVE);
    private static final Pattern IMGUR_POST_DATA = Pattern.compile("window\\.postDataJSON\\s*=\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");
    private static final Pattern TUMBLR_VIDEO_URL = Pattern.compile("https://va\\.media\\.tumblr\\.com/[^\\s\"'<>\\\\]+\\.mp4", Pattern.CASE_INSENSITIVE);
    private static final Pattern SC_HYDRATION = Pattern.compile("window\\.__sc_hydration\\s*=\\s*(\\[[\\s\\S]*?\\]);");
    private static final Pattern SC_SCRIPT = Pattern.compile("<script[^>]+src=\"(https://a-v2\\.sndcdn\\.com/assets/[^\"]+\\.js)\"", Pattern.CASE_INSENSITIVE);
    private static final Pattern SC_CLIENT_ID = Pattern.compile("client_id\\s*[:=]\\s*[\"']([A-Za-z0-9]{24,40})[\"']");
    private static final Pattern RUMBLE_EMBED_ID = Pattern.compile("\"embedUrl\"\\s*:\\s*\"https:\\\\?/\\\\?/rumble\\.com\\\\?/embed\\\\?/(v[a-z0-9]{4,12})", Pattern.CASE_INSENSITIVE);

    static final class MediaItem {
        final URI videoUrl;
        final URI audioUrl;
        final String platform;
        final String kind;
        final String mimeType;
        final String ext;
        final boolean isHls;

        MediaItem(URI videoUrl, URI audioUrl, String platform) {
            this(videoUrl, audioUrl, platform, "video", "video/mp4", "mp4", false);
        }

        MediaItem(URI videoUrl, URI audioUrl, String platform, String kind, String mimeType, String ext, boolean isHls) {
            this.videoUrl = videoUrl;
            this.audioUrl = audioUrl;
            this.platform = platform;
            this.kind = kind;
            this.mimeType = mimeType;
            this.ext = ext;
            this.isHls = isHls;
        }
    }

    private FastExtractor() {}

    static List<MediaItem> extract(URI canonicalLink, URI redditManifest) throws IOException {
        return extract(canonicalLink, redditManifest, "auto");
    }

    static List<MediaItem> extract(URI canonicalLink, URI redditManifest, String format) throws IOException {
        String fmt = normalizeFormat(format);
        String platform = PostLink.platformForCanonical(canonicalLink);
        if (platform == null) return Collections.emptyList();
        switch (platform) {
            case "x": return extractX(canonicalLink, fmt).media();
            case "reddit": return extractReddit(canonicalLink, redditManifest, fmt);
            case "pinterest": return extractPinterest(canonicalLink, fmt);
            case "instagram": return extractInstagram(canonicalLink, fmt);
            case "youtube": return extractYouTube(canonicalLink, fmt);
            case "tiktok": return extractTikTok(canonicalLink, fmt);
            case "facebook": return extractFacebook(canonicalLink, fmt);
            case "threads": return extractThreads(canonicalLink, fmt);
            case "bluesky": return extractBluesky(canonicalLink, fmt);
            case "vimeo": return extractVimeo(canonicalLink, fmt);
            case "twitch": return extractTwitch(canonicalLink, fmt);
            case "snapchat": return extractSnapchat(canonicalLink);
            case "dailymotion": return extractDailymotion(canonicalLink, fmt);
            case "linkedin": return extractLinkedIn(canonicalLink, fmt);
            case "streamable": return extractStreamable(canonicalLink, fmt);
            case "imgur": return extractImgur(canonicalLink, fmt);
            case "tumblr": return extractTumblr(canonicalLink, fmt);
            case "giphy": return extractGiphy(canonicalLink, fmt);
            case "tenor": return extractTenor(canonicalLink, fmt);
            case "soundcloud": return extractSoundCloud(canonicalLink);
            case "bilibili": return extractBilibili(canonicalLink, fmt);
            case "rumble": return extractRumble(canonicalLink, fmt);
            case "kick": return extractKick(canonicalLink);
            default: return Collections.emptyList();
        }
    }

    static String normalizeFormat(String raw) {
        if (raw == null) return "auto";
        switch (raw.toLowerCase(Locale.ROOT)) {
            case "hd": case "best": case "1080p": return "hd";
            case "webm": return "webm";
            case "audio": case "m4a": case "mp3": return "audio";
            case "gif": return "gif";
            default: return "auto";
        }
    }

    private static boolean hostMatches(String host, String base) {
        return host.equals(base) || host.endsWith("." + base);
    }

    static boolean isAllowedMediaUri(URI uri, String platform) {
        if (uri == null || platform == null) return false;
        String host = PostLink.httpsHost(uri);
        if (host.isEmpty()) return false;
        switch (platform) {
            case "x":
                return hostMatches(host, "twimg.com");
            case "reddit":
                return host.equals("v.redd.it")
                        || host.equals("i.redd.it")
                        || host.equals("preview.redd.it")
                        || host.equals("external-preview.redd.it")
                        || host.equals("packaged-media.redd.it");
            case "pinterest":
                return hostMatches(host, "pinimg.com");
            case "instagram":
            case "threads":
                return hostMatches(host, "fbcdn.net") || hostMatches(host, "cdninstagram.com");
            case "youtube":
                return hostMatches(host, "googlevideo.com") || hostMatches(host, "ytimg.com");
            case "tiktok":
                return hostMatches(host, "tiktokcdn.com")
                        || hostMatches(host, "tiktokcdn-us.com")
                        || hostMatches(host, "tiktokcdn-eu.com")
                        || hostMatches(host, "tiktokv.com")
                        || hostMatches(host, "byteoversea.com")
                        || hostMatches(host, "muscdn.com")
                        || hostMatches(host, "ibyteimg.com")
                        || hostMatches(host, "ibytedtos.com")
                        || hostMatches(host, "tiktok.com");
            case "facebook":
                return hostMatches(host, "fbcdn.net");
            case "bluesky":
                return hostMatches(host, "bsky.social")
                        || hostMatches(host, "bsky.network")
                        || hostMatches(host, "bsky.app")
                        || hostMatches(host, "tenor.com")
                        || hostMatches(host, "giphy.com");
            case "vimeo":
                return hostMatches(host, "vimeocdn.com")
                        || hostMatches(host, "akamaized.net")
                        || hostMatches(host, "cloudfront.net");
            case "twitch":
                return hostMatches(host, "twitch.tv")
                        || hostMatches(host, "twitchcdn.net")
                        || hostMatches(host, "cloudfront.net")
                        || hostMatches(host, "akamaized.net");
            case "snapchat":
                return hostMatches(host, "sc-cdn.net") || hostMatches(host, "snapchat.com");
            case "dailymotion":
                return hostMatches(host, "dmcdn.net")
                        || hostMatches(host, "dailymotion.com")
                        || hostMatches(host, "akamaized.net");
            case "linkedin":
                return hostMatches(host, "licdn.com");
            case "streamable":
                return hostMatches(host, "streamable.com")
                        || hostMatches(host, "cloudfront.net")
                        || hostMatches(host, "akamaized.net");
            case "imgur":
                return hostMatches(host, "imgur.com");
            case "tumblr":
                return hostMatches(host, "tumblr.com");
            case "giphy":
                return hostMatches(host, "giphy.com");
            case "tenor":
                return hostMatches(host, "tenor.com");
            case "soundcloud":
                return hostMatches(host, "sndcdn.com")
                        || hostMatches(host, "soundcloud.com")
                        || hostMatches(host, "akamaized.net")
                        || hostMatches(host, "cloudfront.net");
            case "bilibili":
                return hostMatches(host, "bilivideo.com")
                        || hostMatches(host, "bilivideo.cn")
                        || hostMatches(host, "hdslb.com")
                        || hostMatches(host, "akamaized.net");
            case "rumble":
                return hostMatches(host, "rumble.com")
                        || hostMatches(host, "1a-1791.com")
                        || hostMatches(host, "rmbl.ws");
            case "kick":
                return hostMatches(host, "kick.com")
                        || hostMatches(host, "live-video.net")
                        || hostMatches(host, "cloudfront.net")
                        || hostMatches(host, "amazonaws.com");
            default:
                return false;
        }
    }

    static String[] mimeAndExtForUrl(String rawUrl, String fallbackKind) {
        String path = rawUrl;
        int q = path.indexOf('?');
        if (q >= 0) path = path.substring(0, q);
        int h = path.indexOf('#');
        if (h >= 0) path = path.substring(0, h);
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".webm")) {
            return "audio".equals(fallbackKind)
                    ? new String[]{"audio", "audio/webm", "webm"}
                    : new String[]{"video", "video/webm", "webm"};
        }
        if (lower.endsWith(".mov")) return new String[]{"video", "video/quicktime", "mov"};
        if (lower.endsWith(".m4a")) return new String[]{"audio", "audio/mp4", "m4a"};
        if (lower.endsWith(".mp3")) return new String[]{"audio", "audio/mpeg", "mp3"};
        if (lower.endsWith(".ogg") || lower.endsWith(".opus")) return new String[]{"audio", "audio/ogg", "ogg"};
        if (lower.endsWith(".wav")) return new String[]{"audio", "audio/wav", "wav"};
        if (lower.endsWith(".gif")) return new String[]{"image", "image/gif", "gif"};
        if (lower.endsWith(".png")) return new String[]{"image", "image/png", "png"};
        if (lower.endsWith(".webp")) return new String[]{"image", "image/webp", "webp"};
        if (lower.endsWith(".avif")) return new String[]{"image", "image/avif", "avif"};
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return new String[]{"image", "image/jpeg", "jpg"};
        if ("image".equals(fallbackKind)) return new String[]{"image", "image/jpeg", "jpg"};
        if ("audio".equals(fallbackKind)) return new String[]{"audio", "audio/mp4", "m4a"};
        return new String[]{"video", "video/mp4", "mp4"};
    }

    // ---- X (Twitter) ----

    record XText(String body, String name, String handle, String timestamp) {}

    // Empty media alone is inconclusive. Only a verified post can supply a card.
    record XPost(List<MediaItem> media, XText card) {
        static final XPost UNKNOWN = new XPost(Collections.emptyList(), null);
    }

    static XPost extractX(URI link, String format) throws IOException {
        Matcher m = X_ID.matcher(link.getRawPath());
        if (!m.matches()) return XPost.UNKNOWN;
        String id = m.group(1);
        String token = xSyndicationToken(id);
        URI endpoint = URI.create("https://cdn.syndication.twimg.com/tweet-result?id=" + id + "&lang=en&token=" + token);
        String json = fetchText(endpoint, null);
        if (json == null || json.isEmpty()) return XPost.UNKNOWN;
        return parseXPost(json, id, normalizeFormat(format));
    }

    static String xSyndicationToken(String tweetId) {
        double val = (Double.parseDouble(tweetId) / 1e15) * Math.PI;
        final String digits = "0123456789abcdefghijklmnopqrstuvwxyz";
        long whole = (long) Math.floor(val);
        double frac = val - whole;
        StringBuilder sb = new StringBuilder(24);
        if (whole == 0) {
            sb.append('0');
        } else {
            StringBuilder w = new StringBuilder();
            while (whole > 0) {
                w.append(digits.charAt((int) (whole % 36)));
                whole /= 36;
            }
            sb.append(w.reverse());
        }
        for (int i = 0; i < 12; i++) {
            frac *= 36.0;
            int d = (int) Math.floor(frac);
            sb.append(digits.charAt(Math.max(0, Math.min(35, d))));
            frac -= d;
        }
        String out = sb.toString().replace("0", "");
        return out.isEmpty() ? "a" : out;
    }

    static List<MediaItem> parseXJson(String json) {
        return parseXJson(json, "auto");
    }

    static List<MediaItem> parseXJson(String json, String format) {
        return parseXPost(json, null, format).media();
    }

    static XPost parseXPost(String json, String id, String format) {
        Map<String, Object> root = MiniJson.asMap(MiniJson.parse(json));
        if (root == null) return XPost.UNKNOWN;
        List<Object> details = MiniJson.asList(root.get("mediaDetails"));
        if (details != null && !details.isEmpty()) return new XPost(xMedia(details, format), null);

        Map<String, Object> user = MiniJson.asMap(root.get("user"));
        if (id == null || !id.equals(root.get("id_str")) || user == null
                || !"Tweet".equals(root.get("__typename"))
                || Boolean.TRUE.equals(user.get("protected")) || Boolean.TRUE.equals(root.get("protected"))
                || Boolean.TRUE.equals(root.get("truncated")) || Boolean.TRUE.equals(root.get("deleted"))
                || root.containsKey("error") || root.containsKey("errors")
                || root.containsKey("tombstone") || root.containsKey("unavailable")
                || hasAttachments(root)) return XPost.UNKNOWN;

        String body = MiniJson.asString(root.get("full_text"));
        if (body == null) body = MiniJson.asString(root.get("text"));
        String name = MiniJson.asString(user.get("name"));
        String handle = MiniJson.asString(user.get("screen_name"));
        if (body == null || body.trim().isEmpty() || name == null || name.trim().isEmpty()
                || handle == null || !handle.matches("[A-Za-z0-9_]{1,15}")) return XPost.UNKNOWN;
        return new XPost(Collections.emptyList(),
                new XText(body, name, handle, MiniJson.asString(root.get("created_at"))));
    }

    // Check raw attachment signals before any URL filtering. A preview card's
    // thumbnail belongs to the linked site, so don't search nested keys blindly.
    private static boolean hasAttachments(Map<String, Object> post) {
        for (String key : new String[]{"mediaDetails", "photos", "video", "media", "attachments",
                "video_info", "animated_gif"}) {
            Object value = post.get(key);
            if (value != null && (!(value instanceof List<?>) || !((List<?>) value).isEmpty())) return true;
        }
        for (String key : new String[]{"entities", "extended_entities"}) {
            Map<String, Object> entities = MiniJson.asMap(post.get(key));
            if (entities != null && hasAttachments(entities)) return true;
        }
        return false;
    }

    private static List<MediaItem> xMedia(List<Object> details, String format) {
        List<MediaItem> items = new ArrayList<>();
        for (Object obj : details) {
            if (items.size() >= MAX_CLIPS) break;
            Map<String, Object> media = MiniJson.asMap(obj);
            if (media == null) continue;
            Map<String, Object> videoInfo = MiniJson.asMap(media.get("video_info"));
            if (videoInfo != null) {
                List<Object> variants = MiniJson.asList(videoInfo.get("variants"));
                if (variants != null && !variants.isEmpty()) {
                    URI best = pickBestXVariant(variants, format);
                    if (best != null) {
                        items.add(new MediaItem(best, null, "x"));
                        continue;
                    }
                }
            }
            String photoUrl = MiniJson.asString(media.get("media_url_https"));
            URI photoUri = safeMediaUri(photoUrl, "x");
            if (photoUri != null) {
                String[] info = mimeAndExtForUrl(photoUrl, "image");
                items.add(new MediaItem(photoUri, null, "x", info[0], info[1], info[2], false));
            }
        }
        return items;
    }

    private static URI pickBestXVariant(List<Object> variants, String format) {
        URI bestWithin720 = null;
        long bestWithin720Score = Long.MIN_VALUE;
        URI bestFallback = null;
        long bestFallbackScore = Long.MIN_VALUE;

        for (Object obj : variants) {
            Map<String, Object> v = MiniJson.asMap(obj);
            if (v == null) continue;
            if (!"video/mp4".equals(MiniJson.asString(v.get("content_type")))) continue;
            String rawUrl = MiniJson.asString(v.get("url"));
            URI uri = safeMediaUri(rawUrl, "x");
            if (uri == null) continue;

            long bitrate = MiniJson.asLong(v.get("bitrate"), 0L);
            String path = uri.getRawPath();
            String lower = path.toLowerCase(Locale.ROOT);
            boolean nonAvc = lower.contains("/hvc1/") || lower.contains("/hevc/") || lower.contains("/vp9/");
            int shortSide = 0;
            Matcher dm = X_DIMS.matcher(path);
            if (dm.find()) {
                int w = Integer.parseInt(dm.group(1));
                int h = Integer.parseInt(dm.group(2));
                shortSide = Math.min(w, h);
            }

            long score = (nonAvc ? 0L : 1_000_000_000_000L) + bitrate;
            if (shortSide <= 720 && score > bestWithin720Score) {
                bestWithin720Score = score;
                bestWithin720 = uri;
            }
            if (score > bestFallbackScore) {
                bestFallbackScore = score;
                bestFallback = uri;
            }
        }
        return "hd".equals(format)
                ? (bestFallback != null ? bestFallback : bestWithin720)
                : (bestWithin720 != null ? bestWithin720 : bestFallback);
    }

    // ---- Reddit (DASHPlaylist.mpd + i.redd.it + Galleries) ----

    private static List<MediaItem> extractReddit(URI link, URI redditManifest, String format) throws IOException {
        if ("i.redd.it".equals(link.getHost())) {
            if (!isAllowedMediaUri(link, "reddit")) return Collections.emptyList();
            String[] info = mimeAndExtForUrl(link.toString(), "image");
            return Collections.singletonList(new MediaItem(link, null, "reddit", info[0], info[1], info[2], false));
        }
        URI mpd = redditManifest != null ? redditManifest : ClipSource.redditManifest(link);
        if (mpd != null && isAllowedMediaUri(mpd, "reddit")) {
            String xml = fetchText(mpd, null);
            if (xml != null && !xml.isEmpty()) {
                MediaItem item = parseRedditMpd(mpd, xml, format);
                if (item != null) return Collections.singletonList(item);
            }
        }
        String id = PostLink.redditPostId(link.getRawPath());
        if (id == null) return Collections.emptyList();
        String json = fetchText(URI.create("https://www.reddit.com/comments/" + id + ".json?raw_json=1"), null);
        if (json == null || json.isEmpty()) return Collections.emptyList();
        return parseRedditPostJson(json);
    }

    static List<MediaItem> parseRedditPostJson(String json) {
        List<Object> listings = MiniJson.asList(MiniJson.parse(json));
        if (listings == null || listings.isEmpty()) return Collections.emptyList();
        Map<String, Object> first = MiniJson.asMap(listings.get(0));
        Map<String, Object> data = first != null ? MiniJson.asMap(first.get("data")) : null;
        List<Object> children = data != null ? MiniJson.asList(data.get("children")) : null;
        if (children == null || children.isEmpty()) return Collections.emptyList();
        Map<String, Object> firstChild = MiniJson.asMap(children.get(0));
        Map<String, Object> post = firstChild != null ? MiniJson.asMap(firstChild.get("data")) : null;
        if (post == null) return Collections.emptyList();

        List<MediaItem> out = new ArrayList<>();
        Map<String, Object> gallery = MiniJson.asMap(post.get("gallery_data"));
        Map<String, Object> meta = MiniJson.asMap(post.get("media_metadata"));
        List<Object> gItems = gallery != null ? MiniJson.asList(gallery.get("items")) : null;
        if (gItems != null && meta != null) {
            for (Object gi : gItems) {
                if (out.size() >= MAX_CLIPS) break;
                Map<String, Object> gMap = MiniJson.asMap(gi);
                String mid = gMap != null ? MiniJson.asString(gMap.get("media_id")) : null;
                Map<String, Object> entry = mid != null ? MiniJson.asMap(meta.get(mid)) : null;
                Map<String, Object> s = entry != null ? MiniJson.asMap(entry.get("s")) : null;
                if (s == null) continue;
                String src = MiniJson.asString(s.get("mp4"));
                String fallbackKind = "video";
                if (src == null) {
                    src = MiniJson.asString(s.get("gif"));
                    fallbackKind = "image";
                }
                if (src == null) {
                    src = MiniJson.asString(s.get("u"));
                    fallbackKind = "image";
                }
                if (src == null) continue;
                String clean = src.replace("&amp;", "&");
                URI uri = safeMediaUri(clean, "reddit");
                if (uri == null) continue;
                String[] info = mimeAndExtForUrl(clean, fallbackKind);
                out.add(new MediaItem(uri, null, "reddit", info[0], info[1], info[2], false));
            }
            if (!out.isEmpty()) return out;
        }

        String direct = MiniJson.asString(post.get("url_overridden_by_dest"));
        if (direct == null) direct = MiniJson.asString(post.get("url"));
        URI directUri = safeMediaUri(direct, "reddit");
        if (directUri != null) {
            String[] info = mimeAndExtForUrl(direct, "image");
            out.add(new MediaItem(directUri, null, "reddit", info[0], info[1], info[2], false));
        }
        return out;
    }

    static MediaItem parseRedditMpd(URI mpdUri, String xml) {
        return parseRedditMpd(mpdUri, xml, "auto");
    }

    static MediaItem parseRedditMpd(URI mpdUri, String xml, String format) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(false);
            disableXmlExternalEntities(factory);
            DocumentBuilder builder = factory.newDocumentBuilder();
            Document doc = builder.parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));

            URI bestVideo720 = null;
            long bestVideo720Bw = -1;
            URI bestVideoAny = null;
            long bestVideoAnyBw = -1;
            URI bestAudio = null;
            long bestAudioBw = -1;

            NodeList sets = doc.getElementsByTagName("AdaptationSet");
            for (int i = 0; i < sets.getLength(); i++) {
                Element set = (Element) sets.item(i);
                String setType = set.getAttribute("contentType");
                String setMime = set.getAttribute("mimeType");
                NodeList reps = set.getElementsByTagName("Representation");
                for (int j = 0; j < reps.getLength(); j++) {
                    Element rep = (Element) reps.item(j);
                    String mime = rep.getAttribute("mimeType");
                    if (mime.isEmpty()) mime = setMime;
                    String codecs = rep.getAttribute("codecs").toLowerCase(Locale.ROOT);
                    String baseUrl = childText(rep, "BaseURL");
                    if (baseUrl == null || baseUrl.isEmpty()) continue;

                    URI resolved;
                    try {
                        resolved = mpdUri.resolve(baseUrl.trim());
                    } catch (IllegalArgumentException ignored) {
                        continue;
                    }
                    if (!isAllowedMediaUri(resolved, "reddit")) continue;

                    long bw = parseLongSafe(rep.getAttribute("bandwidth"), 0L);
                    boolean isVideo = "video".equals(setType) || mime.startsWith("video/");
                    boolean isAudio = "audio".equals(setType) || mime.startsWith("audio/");

                    if (isVideo && (mime.isEmpty() || mime.equals("video/mp4"))) {
                        if (!codecs.isEmpty() && !codecs.startsWith("avc") && !codecs.startsWith("h264")) continue;
                        int w = (int) parseLongSafe(rep.getAttribute("width"), 0);
                        int h = (int) parseLongSafe(rep.getAttribute("height"), 0);
                        int shortSide = (w > 0 && h > 0) ? Math.min(w, h) : h;
                        if (shortSide <= 720 && bw > bestVideo720Bw) {
                            bestVideo720Bw = bw;
                            bestVideo720 = resolved;
                        }
                        if (bw > bestVideoAnyBw) {
                            bestVideoAnyBw = bw;
                            bestVideoAny = resolved;
                        }
                    } else if (isAudio && (mime.isEmpty() || mime.equals("audio/mp4"))) {
                        if (!codecs.isEmpty() && !codecs.startsWith("mp4a")) continue;
                        if (bw > bestAudioBw) {
                            bestAudioBw = bw;
                            bestAudio = resolved;
                        }
                    }
                }
            }
            if ("audio".equals(format) && bestAudio != null) {
                return new MediaItem(bestAudio, null, "reddit", "audio", "audio/mp4", "m4a", false);
            }
            URI video = "hd".equals(format)
                    ? (bestVideoAny != null ? bestVideoAny : bestVideo720)
                    : (bestVideo720 != null ? bestVideo720 : bestVideoAny);
            return video != null ? new MediaItem(video, bestAudio, "reddit") : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static void disableXmlExternalEntities(DocumentBuilderFactory factory) {
        String[] features = {
                "http://apache.org/xml/features/disallow-doctype-decl",
                "http://xml.org/sax/features/external-general-entities",
                "http://xml.org/sax/features/external-parameter-entities"
        };
        for (String feature : features) {
            try {
                factory.setFeature(feature, feature.endsWith("disallow-doctype-decl"));
            } catch (Exception ignored) {
            }
        }
    }

    private static String childText(Element parent, String tag) {
        NodeList list = parent.getElementsByTagName(tag);
        if (list.getLength() == 0) return null;
        return list.item(0).getTextContent();
    }

    // ---- Pinterest (PinResource JSON API — MP4, HLS, and Image Pins) ----

    private static List<MediaItem> extractPinterest(URI link, String format) throws IOException {
        Matcher m = PIN_ID.matcher(link.getRawPath());
        if (!m.matches()) return Collections.emptyList();
        String pinId = m.group(1);
        String payload = "{\"options\":{\"field_set_key\":\"unauth_react_main_pin\",\"id\":\"" + pinId + "\"}}";
        String encoded = URLEncoder.encode(payload, "UTF-8");
        URI endpoint = URI.create("https://www.pinterest.com/resource/PinResource/get/?data=" + encoded);
        String json = fetchText(endpoint, Collections.singletonMap("X-Pinterest-PWS-Handler", "www/[username].js"));
        if (json == null || json.isEmpty()) return Collections.emptyList();
        return parsePinterestJson(json, format);
    }

    static List<MediaItem> parsePinterestJson(String json) {
        return parsePinterestJson(json, "auto");
    }

    static List<MediaItem> parsePinterestJson(String json, String format) {
        Map<String, Object> root = MiniJson.asMap(MiniJson.parse(json));
        if (root == null) return Collections.emptyList();
        Map<String, Object> res = MiniJson.asMap(root.get("resource_response"));
        Map<String, Object> data = res != null ? MiniJson.asMap(res.get("data")) : null;
        if (data == null) return Collections.emptyList();

        List<Map<String, Object>> videoLists = new ArrayList<>();
        Map<String, Object> videos = MiniJson.asMap(data.get("videos"));
        if (videos != null) {
            Map<String, Object> vl = MiniJson.asMap(videos.get("video_list"));
            if (vl != null && !vl.isEmpty()) videoLists.add(vl);
        }
        Map<String, Object> story = MiniJson.asMap(data.get("story_pin_data"));
        if (story != null) {
            List<Object> pages = MiniJson.asList(story.get("pages"));
            if (pages != null) {
                for (Object pObj : pages) {
                    Map<String, Object> page = MiniJson.asMap(pObj);
                    List<Object> blocks = page != null ? MiniJson.asList(page.get("blocks")) : null;
                    if (blocks == null) continue;
                    for (Object bObj : blocks) {
                        Map<String, Object> blk = MiniJson.asMap(bObj);
                        Map<String, Object> v = blk != null ? MiniJson.asMap(blk.get("video")) : null;
                        Map<String, Object> vl = v != null ? MiniJson.asMap(v.get("video_list")) : null;
                        if (vl != null && !vl.isEmpty()) videoLists.add(vl);
                    }
                }
            }
        }

        Set<String> seen = new LinkedHashSet<>();
        List<MediaItem> items = new ArrayList<>();
        for (Map<String, Object> vl : videoLists) {
            if (items.size() >= MAX_CLIPS) break;
            MediaItem best = pickBestPinterestVariant(vl, format);
            if (best != null && seen.add(best.videoUrl.toString())) {
                items.add(best);
            }
        }
        if (!items.isEmpty()) return items;

        // Image Pin support
        Map<String, Object> images = MiniJson.asMap(data.get("images"));
        if (images != null) {
            Map<String, Object> orig = MiniJson.asMap(images.get("orig"));
            if (orig == null && !images.isEmpty()) {
                orig = MiniJson.asMap(images.values().iterator().next());
            }
            String imgUrl = orig != null ? MiniJson.asString(orig.get("url")) : null;
            URI imgUri = safeMediaUri(imgUrl, "pinterest");
            if (imgUri != null) {
                String[] info = mimeAndExtForUrl(imgUrl, "image");
                items.add(new MediaItem(imgUri, null, "pinterest", info[0], info[1], info[2], false));
            }
        }
        return items;
    }

    private static MediaItem pickBestPinterestVariant(Map<String, Object> videoList, String format) {
        URI bestWithin720 = null;
        long bestWithin720Score = Long.MIN_VALUE;
        URI bestFallback = null;
        long bestFallbackScore = Long.MIN_VALUE;
        URI bestHls = null;

        for (Map.Entry<String, Object> entry : videoList.entrySet()) {
            String key = entry.getKey();
            Map<String, Object> fmt = MiniJson.asMap(entry.getValue());
            if (fmt == null) continue;
            String rawUrl = MiniJson.asString(fmt.get("url"));
            if (rawUrl == null) continue;
            URI uri = safeMediaUri(rawUrl, "pinterest");
            if (uri == null) continue;
            String lower = rawUrl.toLowerCase(Locale.ROOT);
            if (lower.contains(".m3u8")) {
                if (bestHls == null || key.toUpperCase(Locale.ROOT).contains("HLSV4")) {
                    bestHls = uri;
                }
                continue;
            }
            if (!lower.endsWith(".mp4")) continue;

            int w = MiniJson.asInt(fmt.get("width"), 0);
            int h = MiniJson.asInt(fmt.get("height"), 0);
            int shortSide = (w > 0 && h > 0) ? Math.min(w, h) : Math.max(w, h);
            long pixels = (long) w * h;
            boolean is720Key = "V_720P".equalsIgnoreCase(key);
            boolean is720Path = uri.getRawPath().contains("/720p/");
            int expRank = 0;
            Matcher em = PIN_EXP.matcher(key);
            if (em.matches()) expRank = Integer.parseInt(em.group(1));

            long score = ("hd".equals(format) ? 0L : (is720Key ? 4_000_000_000_000L : 0L))
                    + ("hd".equals(format) ? 0L : (is720Path ? 2_000_000_000_000L : 0L))
                    + pixels * 100L + expRank;

            if (shortSide <= 720 && score > bestWithin720Score) {
                bestWithin720Score = score;
                bestWithin720 = uri;
            }
            if (score > bestFallbackScore) {
                bestFallbackScore = score;
                bestFallback = uri;
            }
        }
        URI chosen = "hd".equals(format)
                ? (bestFallback != null ? bestFallback : bestWithin720)
                : (bestWithin720 != null ? bestWithin720 : bestFallback);
        if (chosen != null) return new MediaItem(chosen, null, "pinterest");
        if (bestHls != null) return new MediaItem(bestHls, null, "pinterest", "video", "video/mp4", "mp4", true);
        return null;
    }

    // ---- Instagram (/p/<shortcode>/ single-shot stream-scan) ----

    private static List<MediaItem> extractInstagram(URI link, String format) throws IOException {
        Matcher m = IG_CODE.matcher(link.getRawPath());
        if (!m.matches()) return Collections.emptyList();
        String code = m.group(1);
        URI endpoint = URI.create("https://www.instagram.com/p/" + code + "/");

        HttpURLConnection conn = ClipSource.open(endpoint, 10000, 15000);
        conn.setRequestProperty("User-Agent", ClipSource.BROWSER_UA);
        conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
        conn.setRequestProperty("Accept-Language", "en-US,en;q=0.9");
        conn.setRequestProperty("Accept-Encoding", "gzip");
        conn.setRequestProperty("Sec-Fetch-Mode", "navigate");

        int status = conn.getResponseCode();
        if (status != 200) {
            ClipSource.drainQuietly(conn);
            return Collections.emptyList();
        }

        String scriptJson = null;
        try (InputStream raw = ClipSource.decodedStream(conn);
             InputStreamReader reader = new InputStreamReader(raw, StandardCharsets.UTF_8)) {
            StringBuilder sb = new StringBuilder(131072);
            char[] buf = new char[16384];
            int hit = -1;
            int n;
            while (sb.length() < MAX_HTML_CHARS && (n = reader.read(buf)) != -1) {
                int prevLen = sb.length();
                sb.append(buf, 0, n);
                if (hit < 0) {
                    int searchFrom = Math.max(0, prevLen - 24);
                    hit = sb.indexOf("\"xig_polaris_media\"", searchFrom);
                }
                if (hit >= 0) {
                    int end = sb.indexOf("</script>", hit);
                    if (end >= 0) {
                        scriptJson = sliceScriptJson(sb, hit, end);
                        conn.disconnect();
                        break;
                    }
                }
            }
        }
        if (scriptJson == null || scriptJson.isEmpty()) return Collections.emptyList();
        return parseInstagramPolarisJson(scriptJson, format);
    }

    static String extractInstagramScriptFromHtml(String html) {
        if (html == null) return null;
        int hit = html.indexOf("\"xig_polaris_media\"");
        if (hit < 0) return null;
        int end = html.indexOf("</script>", hit);
        if (end < 0) return null;
        return sliceScriptJson(new StringBuilder(html), hit, end);
    }

    private static String sliceScriptJson(StringBuilder sb, int hit, int scriptEnd) {
        int openTag = sb.lastIndexOf("<script", hit);
        if (openTag < 0) return null;
        int gt = sb.indexOf(">", openTag);
        if (gt < 0 || gt >= hit) return null;
        return sb.substring(gt + 1, scriptEnd).trim();
    }

    static List<MediaItem> parseInstagramPolarisJson(String scriptJson) {
        return parseInstagramPolarisJson(scriptJson, "auto");
    }

    static List<MediaItem> parseInstagramPolarisJson(String scriptJson, String format) {
        Object parsed = MiniJson.parse(scriptJson);
        Map<String, Object> polaris = MiniJson.asMap(MiniJson.findKey(parsed, "xig_polaris_media"));
        if (polaris == null) return Collections.emptyList();
        Map<String, Object> info = MiniJson.asMap(polaris.get("if_not_gated_logged_out"));
        if (info == null) return Collections.emptyList();

        List<MediaItem> items = new ArrayList<>();
        List<Object> carousel = MiniJson.asList(info.get("carousel_media"));
        if (carousel != null && !carousel.isEmpty()) {
            for (Object cObj : carousel) {
                if (items.size() >= MAX_CLIPS) break;
                Map<String, Object> child = MiniJson.asMap(cObj);
                if (child == null) continue;
                MediaItem item = pickBestMetaMedia(child, "instagram", format);
                if (item != null) items.add(item);
            }
            return items;
        }

        MediaItem single = pickBestMetaMedia(info, "instagram", format);
        if (single != null) items.add(single);
        return items;
    }

    private static MediaItem pickBestMetaMedia(Map<String, Object> node, String platform, String format) {
        URI bestVid = pickBestMetaVideo(MiniJson.asList(node.get("video_versions")), platform, format);
        if (bestVid != null) return new MediaItem(bestVid, null, platform);
        Map<String, Object> img2 = MiniJson.asMap(node.get("image_versions2"));
        List<Object> candidates = img2 != null ? MiniJson.asList(img2.get("candidates")) : null;
        if (candidates != null) {
            URI bestImg = null;
            String bestUrl = null;
            long bestPx = -1;
            for (Object cObj : candidates) {
                Map<String, Object> c = MiniJson.asMap(cObj);
                if (c == null) continue;
                String raw = MiniJson.asString(c.get("url"));
                URI uri = safeMediaUri(raw, platform);
                if (uri == null) continue;
                long px = (long) MiniJson.asInt(c.get("width"), 0) * MiniJson.asInt(c.get("height"), 0);
                if (bestImg == null || px > bestPx) {
                    bestPx = px;
                    bestImg = uri;
                    bestUrl = raw;
                }
            }
            if (bestImg != null && bestUrl != null) {
                String[] info = mimeAndExtForUrl(bestUrl, "image");
                return new MediaItem(bestImg, null, platform, info[0], info[1], info[2], false);
            }
        }
        return null;
    }

    private static URI pickBestMetaVideo(List<Object> versions, String platform, String format) {
        if (versions == null || versions.isEmpty()) return null;
        URI bestWithin720 = null;
        long bestWithin720Score = Long.MIN_VALUE;
        URI bestFallback = null;
        long bestFallbackScore = Long.MIN_VALUE;

        for (int i = 0; i < versions.size(); i++) {
            Map<String, Object> v = MiniJson.asMap(versions.get(i));
            if (v == null) continue;
            URI uri = safeMediaUri(MiniJson.asString(v.get("url")), platform);
            if (uri == null) continue;

            int type = MiniJson.asInt(v.get("type"), 0);
            int w = MiniJson.asInt(v.get("width"), 0);
            int h = MiniJson.asInt(v.get("height"), 0);
            int shortSide = (w > 0 && h > 0) ? Math.min(w, h) : 0;
            long pixels = (long) w * h;
            long score = (type == 101 ? 10_000_000_000L : 0L) + pixels * 10L - i;

            if (shortSide <= 720 && score > bestWithin720Score) {
                bestWithin720Score = score;
                bestWithin720 = uri;
            }
            if (score > bestFallbackScore) {
                bestFallbackScore = score;
                bestFallback = uri;
            }
        }
        return "hd".equals(format)
                ? (bestFallback != null ? bestFallback : bestWithin720)
                : (bestWithin720 != null ? bestWithin720 : bestFallback);
    }

    // ---- YouTube (InnerTube IOS API) ----

    private static List<MediaItem> extractYouTube(URI link, String format) throws IOException {
        String videoId = PostLink.queryParam(link, "v");
        if (videoId == null || videoId.isEmpty()) return Collections.emptyList();
        String body = "{\"videoId\":\"" + videoId + "\",\"contentCheckOk\":true,\"racyCheckOk\":true,"
                + "\"context\":{\"client\":{\"clientName\":\"IOS\",\"clientVersion\":\"20.10.4\","
                + "\"deviceMake\":\"Apple\",\"deviceModel\":\"iPhone16,2\",\"osName\":\"iPhone\","
                + "\"osVersion\":\"18.3.2.22D82\",\"hl\":\"en\",\"gl\":\"US\"}}}";
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("User-Agent", ClipSource.YT_IOS_UA);
        headers.put("Content-Type", "application/json");
        String json = postText(URI.create("https://www.youtube.com/youtubei/v1/player?prettyPrint=false"), body, headers);
        if (json == null || json.isEmpty()) return Collections.emptyList();
        return parseYouTubePlayerJson(json, format);
    }

    static List<MediaItem> parseYouTubePlayerJson(String json, String format) {
        Map<String, Object> root = MiniJson.asMap(MiniJson.parse(json));
        if (root == null) return Collections.emptyList();
        Map<String, Object> details = MiniJson.asMap(root.get("videoDetails"));
        if (details != null && Boolean.TRUE.equals(details.get("isLive"))) return Collections.emptyList();
        Map<String, Object> sd = MiniJson.asMap(root.get("streamingData"));
        if (sd == null) return Collections.emptyList();

        List<Object> progressive = MiniJson.asList(sd.get("formats"));
        List<Object> adaptive = MiniJson.asList(sd.get("adaptiveFormats"));

        URI bestAudioM4a = null; long bestAudioM4aBw = -1;
        URI bestAudioOpus = null; long bestAudioOpusBw = -1;
        URI bestAvc720 = null; long bestAvc720Bw = -1;
        URI bestAvcHd = null; long bestAvcHdBw = -1;
        URI bestWebm = null; long bestWebmBw = -1;
        URI bestProg720 = null; long bestProg720Bw = -1;

        if (progressive != null) {
            for (Object o : progressive) {
                Map<String, Object> f = MiniJson.asMap(o);
                if (f == null) continue;
                URI uri = safeMediaUri(MiniJson.asString(f.get("url")), "youtube");
                String mime = MiniJson.asString(f.get("mimeType"));
                if (uri == null || mime == null || !mime.toLowerCase(Locale.ROOT).startsWith("video/mp4")) continue;
                long len = MiniJson.asLong(f.get("contentLength"), 0L);
                if (len > MAX_MEDIA_BYTES) continue;
                long bw = MiniJson.asLong(f.get("bitrate"), 0L);
                int w = MiniJson.asInt(f.get("width"), 0);
                int h = MiniJson.asInt(f.get("height"), 0);
                int shortSide = (w > 0 && h > 0) ? Math.min(w, h) : h;
                if (shortSide <= 720 && bw > bestProg720Bw) {
                    bestProg720Bw = bw;
                    bestProg720 = uri;
                }
            }
        }

        if (adaptive != null) {
            for (Object o : adaptive) {
                Map<String, Object> f = MiniJson.asMap(o);
                if (f == null) continue;
                URI uri = safeMediaUri(MiniJson.asString(f.get("url")), "youtube");
                String rawMime = MiniJson.asString(f.get("mimeType"));
                if (uri == null || rawMime == null) continue;
                String mime = rawMime.toLowerCase(Locale.ROOT);
                long len = MiniJson.asLong(f.get("contentLength"), 0L);
                if (len > MAX_MEDIA_BYTES) continue;
                long bw = MiniJson.asLong(f.get("bitrate"), 0L);

                if (mime.startsWith("audio/mp4") && mime.contains("mp4a")) {
                    if (bw > bestAudioM4aBw) { bestAudioM4aBw = bw; bestAudioM4a = uri; }
                } else if (mime.startsWith("audio/webm")) {
                    if (bw > bestAudioOpusBw) { bestAudioOpusBw = bw; bestAudioOpus = uri; }
                } else if (mime.startsWith("video/mp4") && (mime.contains("avc1") || mime.contains("h264"))) {
                    int w = MiniJson.asInt(f.get("width"), 0);
                    int h = MiniJson.asInt(f.get("height"), 0);
                    int shortSide = (w > 0 && h > 0) ? Math.min(w, h) : h;
                    if (shortSide <= 720 && bw > bestAvc720Bw) { bestAvc720Bw = bw; bestAvc720 = uri; }
                    if (shortSide <= 1080 && bw > bestAvcHdBw) { bestAvcHdBw = bw; bestAvcHd = uri; }
                } else if (mime.startsWith("video/webm")) {
                    int w = MiniJson.asInt(f.get("width"), 0);
                    int h = MiniJson.asInt(f.get("height"), 0);
                    int shortSide = (w > 0 && h > 0) ? Math.min(w, h) : h;
                    if (shortSide <= 1080 && bw > bestWebmBw) { bestWebmBw = bw; bestWebm = uri; }
                }
            }
        }

        if ("audio".equals(format)) {
            if (bestAudioM4a != null) {
                return Collections.singletonList(new MediaItem(bestAudioM4a, null, "youtube", "audio", "audio/mp4", "m4a", false));
            }
            if (bestAudioOpus != null) {
                return Collections.singletonList(new MediaItem(bestAudioOpus, null, "youtube", "audio", "audio/webm", "webm", false));
            }
            return Collections.emptyList();
        }
        if ("webm".equals(format) && bestWebm != null) {
            return Collections.singletonList(new MediaItem(bestWebm, bestAudioOpus, "youtube", "video", "video/webm", "webm", false));
        }
        if ("hd".equals(format) && bestAvcHd != null) {
            return Collections.singletonList(new MediaItem(bestAvcHd, bestAudioM4a, "youtube"));
        }
        if (bestAvc720 != null && bestAudioM4a != null) {
            return Collections.singletonList(new MediaItem(bestAvc720, bestAudioM4a, "youtube"));
        }
        if (bestProg720 != null) {
            return Collections.singletonList(new MediaItem(bestProg720, null, "youtube"));
        }
        if (bestAvcHd != null) {
            return Collections.singletonList(new MediaItem(bestAvcHd, bestAudioM4a, "youtube"));
        }
        return Collections.emptyList();
    }

    // ---- TikTok ----

    private static List<MediaItem> extractTikTok(URI link, String format) throws IOException {
        String html = fetchText(link, null);
        if (html == null || html.isEmpty()) return Collections.emptyList();
        return parseTikTokHtml(html, format);
    }

    static List<MediaItem> parseTikTokHtml(String html, String format) {
        Matcher m = SCRIPT_TIKTOK_UNIVERSAL.matcher(html);
        if (!m.find()) {
            m = SCRIPT_TIKTOK_SIGI.matcher(html);
            if (!m.find()) return Collections.emptyList();
        }
        Object parsed;
        try {
            parsed = MiniJson.parse(m.group(1).trim());
        } catch (RuntimeException ignored) {
            return Collections.emptyList();
        }
        Map<String, Object> itemStruct = MiniJson.asMap(MiniJson.findKey(parsed, "itemStruct"));
        if (itemStruct == null) return Collections.emptyList();

        if ("audio".equals(format)) {
            Map<String, Object> music = MiniJson.asMap(itemStruct.get("music"));
            String playUrl = music != null ? MiniJson.asString(music.get("playUrl")) : null;
            URI audioUri = safeMediaUri(playUrl, "tiktok");
            if (audioUri != null) {
                String[] info = mimeAndExtForUrl(playUrl, "audio");
                return Collections.singletonList(new MediaItem(audioUri, null, "tiktok", "audio", info[1], info[2], false));
            }
        }

        Map<String, Object> imagePost = MiniJson.asMap(itemStruct.get("imagePost"));
        List<Object> images = imagePost != null ? MiniJson.asList(imagePost.get("images")) : null;
        if (images != null && !images.isEmpty()) {
            List<MediaItem> out = new ArrayList<>();
            for (Object imgObj : images) {
                if (out.size() >= MAX_CLIPS) break;
                Map<String, Object> img = MiniJson.asMap(imgObj);
                Map<String, Object> imgUrl = img != null ? MiniJson.asMap(img.get("imageURL")) : null;
                List<Object> urlList = imgUrl != null ? MiniJson.asList(imgUrl.get("urlList")) : null;
                if (urlList == null) continue;
                for (Object u : urlList) {
                    String s = MiniJson.asString(u);
                    URI uri = safeMediaUri(s, "tiktok");
                    if (uri != null) {
                        String[] info = mimeAndExtForUrl(s, "image");
                        out.add(new MediaItem(uri, null, "tiktok", info[0], info[1], info[2], false));
                        break;
                    }
                }
            }
            if (!out.isEmpty()) return out;
        }

        Map<String, Object> video = MiniJson.asMap(itemStruct.get("video"));
        if (video == null) return Collections.emptyList();
        List<String> candidates = new ArrayList<>();
        String playAddr = MiniJson.asString(video.get("playAddr"));
        if (playAddr != null) candidates.add(playAddr);
        String dlAddr = MiniJson.asString(video.get("downloadAddr"));
        if (dlAddr != null) candidates.add(dlAddr);
        List<Object> bitrates = MiniJson.asList(video.get("bitrateInfo"));
        if (bitrates != null) {
            for (Object bi : bitrates) {
                Map<String, Object> bMap = MiniJson.asMap(bi);
                Map<String, Object> pa = bMap != null ? MiniJson.asMap(bMap.get("PlayAddr")) : null;
                List<Object> ul = pa != null ? MiniJson.asList(pa.get("UrlList")) : null;
                if (ul != null) {
                    for (Object u : ul) {
                        String s = MiniJson.asString(u);
                        if (s != null) candidates.add(s);
                    }
                }
            }
        }
        for (String c : candidates) {
            URI uri = safeMediaUri(c, "tiktok");
            if (uri != null) return Collections.singletonList(new MediaItem(uri, null, "tiktok"));
        }
        return Collections.emptyList();
    }

    // ---- Facebook ----

    private static List<MediaItem> extractFacebook(URI link, String format) throws IOException {
        String html = fetchText(link, null);
        if (html == null || html.isEmpty()) return Collections.emptyList();
        return parseFacebookHtml(html, format);
    }

    static List<MediaItem> parseFacebookHtml(String html, String format) {
        String[] keys = "hd".equals(format)
                ? new String[]{"browser_native_hd_url", "playable_url_quality_hd", "browser_native_sd_url", "playable_url"}
                : new String[]{"browser_native_sd_url", "playable_url", "browser_native_hd_url", "playable_url_quality_hd"};
        for (String key : keys) {
            Pattern p = Pattern.compile("\"" + key + "\"\\s*:\\s*\"(https?:\\\\?/\\\\?/[^\"]+)\"");
            Matcher m = p.matcher(html);
            if (m.find()) {
                String candidate = unescapeJsonUrl(m.group(1));
                URI uri = safeMediaUri(candidate, "facebook");
                if (uri != null) return Collections.singletonList(new MediaItem(uri, null, "facebook"));
            }
        }
        String ogVid = extractMetaContent(html, "og:video");
        if (ogVid == null) ogVid = extractMetaContent(html, "og:video:secure_url");
        URI vidUri = safeMediaUri(ogVid, "facebook");
        if (vidUri != null) return Collections.singletonList(new MediaItem(vidUri, null, "facebook"));
        String ogImg = extractMetaContent(html, "og:image");
        URI imgUri = safeMediaUri(ogImg, "facebook");
        if (imgUri != null) {
            String[] info = mimeAndExtForUrl(ogImg, "image");
            return Collections.singletonList(new MediaItem(imgUri, null, "facebook", info[0], info[1], info[2], false));
        }
        return Collections.emptyList();
    }

    // ---- Threads ----

    private static List<MediaItem> extractThreads(URI link, String format) throws IOException {
        String html = fetchText(link, null);
        if (html == null || html.isEmpty()) return Collections.emptyList();
        return parseThreadsHtml(html, format);
    }

    static List<MediaItem> parseThreadsHtml(String html, String format) {
        Matcher m = SCRIPT_APP_JSON.matcher(html);
        while (m.find()) {
            String body = m.group(1);
            if (!body.contains("\"video_versions\"") && !body.contains("\"carousel_media\"") && !body.contains("\"image_versions2\"")) {
                continue;
            }
            Object parsed;
            try {
                parsed = MiniJson.parse(body.trim());
            } catch (RuntimeException ignored) {
                continue;
            }
            Object postObj = MiniJson.findKey(parsed, "post");
            Map<String, Object> post = MiniJson.asMap(postObj != null ? postObj : parsed);
            if (post == null) continue;
            List<Object> carousel = MiniJson.asList(post.get("carousel_media"));
            if (carousel != null && !carousel.isEmpty()) {
                List<MediaItem> out = new ArrayList<>();
                for (Object c : carousel) {
                    if (out.size() >= MAX_CLIPS) break;
                    Map<String, Object> cm = MiniJson.asMap(c);
                    if (cm == null) continue;
                    MediaItem mi = pickBestMetaMedia(cm, "threads", format);
                    if (mi != null) out.add(mi);
                }
                if (!out.isEmpty()) return out;
            }
            MediaItem single = pickBestMetaMedia(post, "threads", format);
            if (single != null) return Collections.singletonList(single);
        }
        String ogVid = extractMetaContent(html, "og:video");
        URI vidUri = safeMediaUri(ogVid, "threads");
        if (vidUri != null) return Collections.singletonList(new MediaItem(vidUri, null, "threads"));
        String ogImg = extractMetaContent(html, "og:image");
        URI imgUri = safeMediaUri(ogImg, "threads");
        if (imgUri != null) {
            String[] info = mimeAndExtForUrl(ogImg, "image");
            return Collections.singletonList(new MediaItem(imgUri, null, "threads", info[0], info[1], info[2], false));
        }
        return Collections.emptyList();
    }

    // ---- Bluesky (ATProto public API + getBlob direct MP4 / CDN images) ----

    private static List<MediaItem> extractBluesky(URI link, String format) throws IOException {
        Matcher m = BSKY_PATH.matcher(link.getRawPath());
        if (!m.matches()) return Collections.emptyList();
        String actor = URLDecoder.decode(m.group(1), "UTF-8");
        String rkey = m.group(2);
        String atUri = "at://" + actor + "/app.bsky.feed.post/" + rkey;
        URI endpoint = URI.create("https://public.api.bsky.app/xrpc/app.bsky.feed.getPostThread?uri="
                + URLEncoder.encode(atUri, "UTF-8") + "&depth=0");
        String json = fetchText(endpoint, null);
        if (json == null || json.isEmpty()) return Collections.emptyList();
        return parseBlueskyThreadJson(json, format);
    }

    static List<MediaItem> parseBlueskyThreadJson(String json, String format) {
        Map<String, Object> root = MiniJson.asMap(MiniJson.parse(json));
        Map<String, Object> thread = root != null ? MiniJson.asMap(root.get("thread")) : null;
        Map<String, Object> post = thread != null ? MiniJson.asMap(thread.get("post")) : null;
        if (post == null) return Collections.emptyList();
        Map<String, Object> author = MiniJson.asMap(post.get("author"));
        String did = author != null ? MiniJson.asString(author.get("did")) : null;
        Map<String, Object> embed = MiniJson.asMap(post.get("embed"));
        if (embed == null) return Collections.emptyList();
        return extractBlueskyEmbed(embed, did, format);
    }

    private static List<MediaItem> extractBlueskyEmbed(Map<String, Object> embed, String did, String format) {
        String type = MiniJson.asString(embed.get("$type"));
        if ("app.bsky.embed.recordWithMedia#view".equals(type)) {
            Map<String, Object> media = MiniJson.asMap(embed.get("media"));
            if (media != null) {
                List<MediaItem> sub = extractBlueskyEmbed(media, did, format);
                if (!sub.isEmpty()) return sub;
            }
        }
        if ("app.bsky.embed.video#view".equals(type)) {
            String cid = MiniJson.asString(embed.get("cid"));
            String playlist = MiniJson.asString(embed.get("playlist"));
            if (did != null && !did.isEmpty() && cid != null && !cid.isEmpty()) {
                try {
                    String blobUrl = "https://bsky.social/xrpc/com.atproto.sync.getBlob?did="
                            + URLEncoder.encode(did, "UTF-8") + "&cid=" + URLEncoder.encode(cid, "UTF-8");
                    URI uri = safeMediaUri(blobUrl, "bluesky");
                    if (uri != null) return Collections.singletonList(new MediaItem(uri, null, "bluesky"));
                } catch (IOException ignored) {}
            }
            URI plUri = safeMediaUri(playlist, "bluesky");
            if (plUri != null) {
                return Collections.singletonList(new MediaItem(plUri, null, "bluesky", "video", "video/mp4", "mp4", true));
            }
        }
        if ("app.bsky.embed.images#view".equals(type)) {
            List<Object> images = MiniJson.asList(embed.get("images"));
            if (images != null) {
                List<MediaItem> out = new ArrayList<>();
                for (Object imgObj : images) {
                    if (out.size() >= MAX_CLIPS) break;
                    Map<String, Object> img = MiniJson.asMap(imgObj);
                    String full = img != null ? MiniJson.asString(img.get("fullsize")) : null;
                    URI uri = safeMediaUri(full, "bluesky");
                    if (uri != null) {
                        String[] info = mimeAndExtForUrl(full, "image");
                        out.add(new MediaItem(uri, null, "bluesky", info[0], info[1], info[2], false));
                    }
                }
                return out;
            }
        }
        if ("app.bsky.embed.external#view".equals(type)) {
            Map<String, Object> ext = MiniJson.asMap(embed.get("external"));
            String raw = ext != null ? MiniJson.asString(ext.get("uri")) : null;
            URI uri = safeMediaUri(raw, "bluesky");
            if (uri != null) {
                String[] info = mimeAndExtForUrl(raw, "gif".equals(format) ? "image" : "video");
                return Collections.singletonList(new MediaItem(uri, null, "bluesky", info[0], info[1], info[2], false));
            }
        }
        return Collections.emptyList();
    }

    // ---- Vimeo ----

    private static List<MediaItem> extractVimeo(URI link, String format) throws IOException {
        Matcher m = VIMEO_PATH.matcher(link.getRawPath());
        if (!m.matches()) return Collections.emptyList();
        String id = m.group(1);
        String hash = m.group(2);
        String url = hash != null
                ? "https://player.vimeo.com/video/" + id + "/config?h=" + hash
                : "https://player.vimeo.com/video/" + id + "/config";
        String json = fetchText(URI.create(url), Collections.singletonMap("Referer", "https://vimeo.com/"));
        if (json == null || json.isEmpty()) return Collections.emptyList();
        return parseVimeoConfigJson(json, format);
    }

    static List<MediaItem> parseVimeoConfigJson(String json, String format) {
        Map<String, Object> root = MiniJson.asMap(MiniJson.parse(json));
        Map<String, Object> req = root != null ? MiniJson.asMap(root.get("request")) : null;
        Map<String, Object> files = req != null ? MiniJson.asMap(req.get("files")) : null;
        if (files == null) return Collections.emptyList();

        List<Object> progressive = MiniJson.asList(files.get("progressive"));
        URI best720 = null; long best720Px = -1;
        URI bestAny = null; long bestAnyPx = -1;
        if (progressive != null) {
            for (Object o : progressive) {
                Map<String, Object> p = MiniJson.asMap(o);
                if (p == null) continue;
                URI uri = safeMediaUri(MiniJson.asString(p.get("url")), "vimeo");
                if (uri == null) continue;
                int w = MiniJson.asInt(p.get("width"), 0);
                int h = MiniJson.asInt(p.get("height"), 0);
                int shortSide = (w > 0 && h > 0) ? Math.min(w, h) : h;
                long px = (long) w * h;
                if (shortSide <= 720 && px > best720Px) { best720Px = px; best720 = uri; }
                if (px > bestAnyPx) { bestAnyPx = px; bestAny = uri; }
            }
        }
        URI chosen = "hd".equals(format) ? (bestAny != null ? bestAny : best720) : (best720 != null ? best720 : bestAny);
        if (chosen != null) return Collections.singletonList(new MediaItem(chosen, null, "vimeo"));

        Map<String, Object> hls = MiniJson.asMap(files.get("hls"));
        Map<String, Object> cdns = hls != null ? MiniJson.asMap(hls.get("cdns")) : null;
        if (cdns != null && !cdns.isEmpty()) {
            String def = MiniJson.asString(hls.get("default_cdn"));
            Map<String, Object> pref = def != null ? MiniJson.asMap(cdns.get(def)) : null;
            if (pref == null) pref = MiniJson.asMap(cdns.values().iterator().next());
            if (pref != null) {
                String hlsUrl = MiniJson.asString(pref.get("avc_url"));
                if (hlsUrl == null) hlsUrl = MiniJson.asString(pref.get("url"));
                URI uri = safeMediaUri(hlsUrl, "vimeo");
                if (uri != null) {
                    return Collections.singletonList(new MediaItem(uri, null, "vimeo", "video", "video/mp4", "mp4", true));
                }
            }
        }
        return Collections.emptyList();
    }

    // ---- Twitch Clips ----

    private static List<MediaItem> extractTwitch(URI link, String format) throws IOException {
        if (!"clips.twitch.tv".equals(link.getHost())) return Collections.emptyList();
        Matcher m = TWITCH_CLIP_PATH.matcher(link.getRawPath());
        if (!m.matches()) return Collections.emptyList();
        String slug = m.group(1);
        String body = "[{\"operationName\":\"VideoAccessToken_Clip\",\"variables\":{\"slug\":\"" + slug
                + "\"},\"extensions\":{\"persistedQuery\":{\"version\":1,"
                + "\"sha256Hash\":\"36b89d2507fce29e5ca551df756d27c1cfe079e2609642b4390aa4c35796eb11\"}}}]";
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Client-ID", "kimne78kx3ncx6brgo4mv6wki5h1ko");
        headers.put("Content-Type", "application/json");
        String json = postText(URI.create("https://gql.twitch.tv/gql"), body, headers);
        if (json == null || json.isEmpty()) return Collections.emptyList();
        return parseTwitchClipJson(json, format);
    }

    static List<MediaItem> parseTwitchClipJson(String json, String format) {
        Object parsed = MiniJson.parse(json);
        List<Object> arr = MiniJson.asList(parsed);
        Map<String, Object> first = arr != null && !arr.isEmpty() ? MiniJson.asMap(arr.get(0)) : MiniJson.asMap(parsed);
        Map<String, Object> data = first != null ? MiniJson.asMap(first.get("data")) : null;
        Map<String, Object> clip = data != null ? MiniJson.asMap(data.get("clip")) : null;
        if (clip == null) return Collections.emptyList();
        Map<String, Object> token = MiniJson.asMap(clip.get("playbackAccessToken"));
        List<Object> qualities = MiniJson.asList(clip.get("videoQualities"));
        String sig = token != null ? MiniJson.asString(token.get("signature")) : null;
        String val = token != null ? MiniJson.asString(token.get("value")) : null;
        if (sig == null || val == null || qualities == null) return Collections.emptyList();

        URI best720 = null; int best720Q = -1;
        URI bestAny = null; int bestAnyQ = -1;
        for (Object qObj : qualities) {
            Map<String, Object> q = MiniJson.asMap(qObj);
            if (q == null) continue;
            String src = MiniJson.asString(q.get("sourceURL"));
            if (src == null) continue;
            try {
                String sep = src.contains("?") ? "&" : "?";
                String signed = src + sep + "sig=" + URLEncoder.encode(sig, "UTF-8")
                        + "&token=" + URLEncoder.encode(val, "UTF-8");
                URI uri = safeMediaUri(signed, "twitch");
                if (uri == null) continue;
                int h = MiniJson.asInt(q.get("quality"), 0);
                if (h <= 720 && h > best720Q) { best720Q = h; best720 = uri; }
                if (h > bestAnyQ) { bestAnyQ = h; bestAny = uri; }
            } catch (IOException ignored) {}
        }
        URI chosen = "hd".equals(format) ? (bestAny != null ? bestAny : best720) : (best720 != null ? best720 : bestAny);
        return chosen != null ? Collections.singletonList(new MediaItem(chosen, null, "twitch")) : Collections.emptyList();
    }

    // ---- Snapchat ----

    private static List<MediaItem> extractSnapchat(URI link) throws IOException {
        String html = fetchText(link, null);
        if (html == null || html.isEmpty()) return Collections.emptyList();
        return parseSnapchatHtml(html);
    }

    static List<MediaItem> parseSnapchatHtml(String html) {
        Matcher m = SCRIPT_NEXT_DATA.matcher(html);
        if (m.find()) {
            try {
                Object parsed = MiniJson.parse(m.group(1).trim());
                String contentUrl = MiniJson.asString(MiniJson.findKey(parsed, "contentUrl"));
                URI uri = safeMediaUri(contentUrl, "snapchat");
                if (uri != null) {
                    String[] info = mimeAndExtForUrl(contentUrl, "video");
                    return Collections.singletonList(new MediaItem(uri, null, "snapchat", info[0], info[1], info[2], false));
                }
                String mediaUrl = MiniJson.asString(MiniJson.findKey(parsed, "mediaUrl"));
                URI mUri = safeMediaUri(mediaUrl, "snapchat");
                if (mUri != null) {
                    String[] info = mimeAndExtForUrl(mediaUrl, "video");
                    return Collections.singletonList(new MediaItem(mUri, null, "snapchat", info[0], info[1], info[2], false));
                }
            } catch (RuntimeException ignored) {}
        }
        String ogVid = extractMetaContent(html, "og:video");
        URI vidUri = safeMediaUri(ogVid, "snapchat");
        if (vidUri != null) return Collections.singletonList(new MediaItem(vidUri, null, "snapchat"));
        String ogImg = extractMetaContent(html, "og:image");
        URI imgUri = safeMediaUri(ogImg, "snapchat");
        if (imgUri != null) {
            String[] info = mimeAndExtForUrl(ogImg, "image");
            return Collections.singletonList(new MediaItem(imgUri, null, "snapchat", info[0], info[1], info[2], false));
        }
        return Collections.emptyList();
    }

    // ---- Dailymotion ----

    private static List<MediaItem> extractDailymotion(URI link, String format) throws IOException {
        Matcher m = DM_PATH.matcher(link.getRawPath());
        if (!m.matches()) return Collections.emptyList();
        String json = fetchText(URI.create("https://www.dailymotion.com/player/metadata/video/" + m.group(1)), null);
        if (json == null || json.isEmpty()) return Collections.emptyList();
        return parseDailymotionJson(json, format);
    }

    static List<MediaItem> parseDailymotionJson(String json, String format) {
        Map<String, Object> root = MiniJson.asMap(MiniJson.parse(json));
        Map<String, Object> qualities = root != null ? MiniJson.asMap(root.get("qualities")) : null;
        if (qualities == null) return Collections.emptyList();

        URI best720 = null; int best720H = -1;
        URI bestAny = null; int bestAnyH = -1;
        URI bestHls = null;

        for (Map.Entry<String, Object> e : qualities.entrySet()) {
            List<Object> entries = MiniJson.asList(e.getValue());
            if (entries == null) continue;
            int h = (int) parseLongSafe(e.getKey(), 0);
            for (Object itemObj : entries) {
                Map<String, Object> item = MiniJson.asMap(itemObj);
                if (item == null) continue;
                String type = MiniJson.asString(item.get("type"));
                String rawUrl = MiniJson.asString(item.get("url"));
                URI uri = safeMediaUri(rawUrl, "dailymotion");
                if (uri == null) continue;
                String lt = type != null ? type.toLowerCase(Locale.ROOT) : "";
                if ("video/mp4".equals(lt)) {
                    if (h <= 720 && h > best720H) { best720H = h; best720 = uri; }
                    if (h > bestAnyH) { bestAnyH = h; bestAny = uri; }
                } else if ((lt.contains("mpegurl") || rawUrl.contains(".m3u8")) && bestHls == null) {
                    bestHls = uri;
                }
            }
        }
        URI chosen = "hd".equals(format) ? (bestAny != null ? bestAny : best720) : (best720 != null ? best720 : bestAny);
        if (chosen != null) return Collections.singletonList(new MediaItem(chosen, null, "dailymotion"));
        if (bestHls != null) return Collections.singletonList(new MediaItem(bestHls, null, "dailymotion", "video", "video/mp4", "mp4", true));
        return Collections.emptyList();
    }

    // ---- LinkedIn ----

    private static List<MediaItem> extractLinkedIn(URI link, String format) throws IOException {
        String html = fetchText(link, null);
        if (html == null || html.isEmpty()) return Collections.emptyList();
        return parseLinkedInHtml(html, format);
    }

    static List<MediaItem> parseLinkedInHtml(String html, String format) {
        Matcher m = LINKEDIN_DATA_SOURCES.matcher(html);
        if (m.find()) {
            try {
                String decoded = m.group(1).replace("&quot;", "\"").replace("&amp;", "&");
                List<Object> arr = MiniJson.asList(MiniJson.parse(decoded));
                if (arr != null) {
                    URI best = null;
                    long bestBr = -1;
                    for (Object o : arr) {
                        Map<String, Object> item = MiniJson.asMap(o);
                        if (item == null) continue;
                        URI uri = safeMediaUri(MiniJson.asString(item.get("src")), "linkedin");
                        if (uri == null) continue;
                        long br = MiniJson.asLong(item.get("data-bitrate"), 0L);
                        if (best == null || ("hd".equals(format) ? br > bestBr : (br > bestBr && br <= 3_500_000L))) {
                            bestBr = br;
                            best = uri;
                        }
                    }
                    if (best != null) return Collections.singletonList(new MediaItem(best, null, "linkedin"));
                }
            } catch (RuntimeException ignored) {}
        }
        String ogVid = extractMetaContent(html, "og:video");
        URI vidUri = safeMediaUri(ogVid, "linkedin");
        if (vidUri != null) return Collections.singletonList(new MediaItem(vidUri, null, "linkedin"));
        String ogImg = extractMetaContent(html, "og:image");
        URI imgUri = safeMediaUri(ogImg, "linkedin");
        if (imgUri != null) {
            String[] info = mimeAndExtForUrl(ogImg, "image");
            return Collections.singletonList(new MediaItem(imgUri, null, "linkedin", info[0], info[1], info[2], false));
        }
        return Collections.emptyList();
    }

    // ---- Streamable ----

    private static List<MediaItem> extractStreamable(URI link, String format) throws IOException {
        Matcher m = STREAMABLE_PATH.matcher(link.getRawPath());
        if (!m.matches()) return Collections.emptyList();
        String json = fetchText(URI.create("https://api.streamable.com/videos/" + m.group(1)), null);
        if (json == null || json.isEmpty()) return Collections.emptyList();
        return parseStreamableJson(json, format);
    }

    static List<MediaItem> parseStreamableJson(String json, String format) {
        Map<String, Object> root = MiniJson.asMap(MiniJson.parse(json));
        Map<String, Object> files = root != null ? MiniJson.asMap(root.get("files")) : null;
        if (files == null) return Collections.emptyList();
        String[] order = "hd".equals(format) ? new String[]{"mp4", "mp4-mobile"} : new String[]{"mp4-mobile", "mp4"};
        for (String key : order) {
            Map<String, Object> entry = MiniJson.asMap(files.get(key));
            String url = entry != null ? MiniJson.asString(entry.get("url")) : null;
            if (url != null && url.startsWith("//")) url = "https:" + url;
            URI uri = safeMediaUri(url, "streamable");
            if (uri != null) return Collections.singletonList(new MediaItem(uri, null, "streamable"));
        }
        return Collections.emptyList();
    }

    // ---- Imgur ----

    private static List<MediaItem> extractImgur(URI link, String format) throws IOException {
        if ("i.imgur.com".equals(link.getHost())) {
            String raw = link.toString();
            if (raw.toLowerCase(Locale.ROOT).endsWith(".gifv")) {
                raw = raw.substring(0, raw.length() - 5) + ("gif".equals(format) ? ".gif" : ".mp4");
            }
            URI uri = safeMediaUri(raw, "imgur");
            if (uri == null) return Collections.emptyList();
            String[] info = mimeAndExtForUrl(raw, "image");
            return Collections.singletonList(new MediaItem(uri, null, "imgur", info[0], info[1], info[2], false));
        }
        String html = fetchText(link, null);
        if (html == null || html.isEmpty()) return Collections.emptyList();
        return parseImgurHtml(html, format);
    }

    static List<MediaItem> parseImgurHtml(String html, String format) {
        Matcher m = IMGUR_POST_DATA.matcher(html);
        if (m.find()) {
            try {
                Object unescaped = MiniJson.parse("\"" + m.group(1) + "\"");
                String inner = MiniJson.asString(unescaped);
                Map<String, Object> parsed = MiniJson.asMap(MiniJson.parse(inner));
                List<Object> media = parsed != null ? MiniJson.asList(parsed.get("media")) : null;
                if (media != null) {
                    List<MediaItem> out = new ArrayList<>();
                    for (Object o : media) {
                        if (out.size() >= MAX_CLIPS) break;
                        Map<String, Object> item = MiniJson.asMap(o);
                        if (item == null) continue;
                        String url = MiniJson.asString(item.get("url"));
                        if (url == null) continue;
                        if ("gif".equals(format) && url.endsWith(".mp4")) {
                            url = url.substring(0, url.length() - 4) + ".gif";
                        }
                        URI uri = safeMediaUri(url, "imgur");
                        if (uri == null) continue;
                        String fb = "video".equals(MiniJson.asString(item.get("type"))) ? "video" : "image";
                        String[] info = mimeAndExtForUrl(url, fb);
                        out.add(new MediaItem(uri, null, "imgur", info[0], info[1], info[2], false));
                    }
                    if (!out.isEmpty()) return out;
                }
            } catch (RuntimeException ignored) {}
        }
        if (!"gif".equals(format)) {
            String ogVid = extractMetaContent(html, "og:video");
            if (ogVid == null) ogVid = extractMetaContent(html, "og:video:secure_url");
            URI vidUri = safeMediaUri(ogVid, "imgur");
            if (vidUri != null) return Collections.singletonList(new MediaItem(vidUri, null, "imgur"));
        }
        String ogImg = extractMetaContent(html, "og:image");
        URI imgUri = safeMediaUri(ogImg, "imgur");
        if (imgUri != null) {
            String[] info = mimeAndExtForUrl(ogImg, "image");
            return Collections.singletonList(new MediaItem(imgUri, null, "imgur", info[0], info[1], info[2], false));
        }
        return Collections.emptyList();
    }

    // ---- Tumblr ----

    private static List<MediaItem> extractTumblr(URI link, String format) throws IOException {
        String html = fetchText(link, null);
        if (html == null || html.isEmpty()) return Collections.emptyList();
        return parseTumblrHtml(html, format);
    }

    static List<MediaItem> parseTumblrHtml(String html, String format) {
        if (!"gif".equals(format)) {
            String ogVid = extractMetaContent(html, "og:video");
            if (ogVid == null) ogVid = extractMetaContent(html, "og:video:secure_url");
            URI vidUri = safeMediaUri(ogVid, "tumblr");
            if (vidUri != null) return Collections.singletonList(new MediaItem(vidUri, null, "tumblr"));
            Matcher vm = TUMBLR_VIDEO_URL.matcher(html);
            if (vm.find()) {
                URI uri = safeMediaUri(vm.group(), "tumblr");
                if (uri != null) return Collections.singletonList(new MediaItem(uri, null, "tumblr"));
            }
        }
        String ogImg = extractMetaContent(html, "og:image");
        URI imgUri = safeMediaUri(ogImg, "tumblr");
        if (imgUri != null) {
            String[] info = mimeAndExtForUrl(ogImg, "image");
            return Collections.singletonList(new MediaItem(imgUri, null, "tumblr", info[0], info[1], info[2], false));
        }
        return Collections.emptyList();
    }

    // ---- Giphy ----

    static List<MediaItem> extractGiphy(URI link, String format) {
        Matcher m = GIPHY_PATH.matcher(link.getRawPath());
        if (!m.matches()) return Collections.emptyList();
        String id = m.group(1);
        if ("gif".equals(format)) {
            return Collections.singletonList(new MediaItem(
                    URI.create("https://media.giphy.com/media/" + id + "/giphy.gif"),
                    null, "giphy", "image", "image/gif", "gif", false));
        }
        return Collections.singletonList(new MediaItem(
                URI.create("https://media.giphy.com/media/" + id + "/giphy.mp4"),
                null, "giphy"));
    }

    // ---- Tenor ----

    private static List<MediaItem> extractTenor(URI link, String format) throws IOException {
        if (!"tenor.com".equals(link.getHost())) {
            if (!isAllowedMediaUri(link, "tenor")) return Collections.emptyList();
            String[] info = mimeAndExtForUrl(link.toString(), "video");
            return Collections.singletonList(new MediaItem(link, null, "tenor", info[0], info[1], info[2], false));
        }
        String html = fetchText(link, null);
        if (html == null || html.isEmpty()) return Collections.emptyList();
        return parseTenorHtml(html, format);
    }

    static List<MediaItem> parseTenorHtml(String html, String format) {
        String ogVid = extractMetaContent(html, "og:video");
        if (ogVid == null) ogVid = extractMetaContent(html, "og:video:secure_url");
        String ogImg = extractMetaContent(html, "og:image");
        if ("gif".equals(format)) {
            URI imgUri = safeMediaUri(ogImg, "tenor");
            if (imgUri != null) {
                String[] info = mimeAndExtForUrl(ogImg, "image");
                return Collections.singletonList(new MediaItem(imgUri, null, "tenor", info[0], info[1], info[2], false));
            }
        }
        URI vidUri = safeMediaUri(ogVid, "tenor");
        if (vidUri != null) return Collections.singletonList(new MediaItem(vidUri, null, "tenor"));
        URI imgUri = safeMediaUri(ogImg, "tenor");
        if (imgUri != null) {
            String[] info = mimeAndExtForUrl(ogImg, "image");
            return Collections.singletonList(new MediaItem(imgUri, null, "tenor", info[0], info[1], info[2], false));
        }
        return Collections.emptyList();
    }

    // ---- SoundCloud ----

    private static List<MediaItem> extractSoundCloud(URI link) throws IOException {
        String html = fetchText(link, null);
        if (html == null || html.isEmpty()) return Collections.emptyList();
        Matcher hm = SC_HYDRATION.matcher(html);
        if (!hm.find()) return Collections.emptyList();
        List<Object> items;
        try {
            items = MiniJson.asList(MiniJson.parse(hm.group(1)));
        } catch (RuntimeException ignored) {
            return Collections.emptyList();
        }
        if (items == null) return Collections.emptyList();
        String transcodingUrl = null;
        String mimeType = "audio/mpeg";
        String ext = "mp3";
        for (Object o : items) {
            Map<String, Object> entry = MiniJson.asMap(o);
            if (entry == null || !"sound".equals(MiniJson.asString(entry.get("hydratable")))) continue;
            Map<String, Object> data = MiniJson.asMap(entry.get("data"));
            Map<String, Object> media = data != null ? MiniJson.asMap(data.get("media")) : null;
            List<Object> trans = media != null ? MiniJson.asList(media.get("transcodings")) : null;
            if (trans == null) continue;
            for (Object tObj : trans) {
                Map<String, Object> t = MiniJson.asMap(tObj);
                Map<String, Object> fmt = t != null ? MiniJson.asMap(t.get("format")) : null;
                if (fmt != null && "progressive".equals(MiniJson.asString(fmt.get("protocol")))) {
                    transcodingUrl = MiniJson.asString(t.get("url"));
                    String mt = MiniJson.asString(fmt.get("mime_type"));
                    if (mt != null && mt.contains("ogg")) { mimeType = "audio/ogg"; ext = "ogg"; }
                    break;
                }
            }
            if (transcodingUrl != null) break;
        }
        if (transcodingUrl == null) return Collections.emptyList();

        List<String> scripts = new ArrayList<>();
        Matcher sm = SC_SCRIPT.matcher(html);
        while (sm.find()) scripts.add(sm.group(1));
        String clientId = null;
        for (int i = scripts.size() - 1; i >= Math.max(0, scripts.size() - 3); i--) {
            URI sUri = safeMediaUri(scripts.get(i), "soundcloud");
            if (sUri == null) continue;
            String js = fetchText(sUri, null);
            if (js == null) continue;
            Matcher cm = SC_CLIENT_ID.matcher(js);
            if (cm.find()) { clientId = cm.group(1); break; }
        }
        if (clientId == null) return Collections.emptyList();

        String sep = transcodingUrl.contains("?") ? "&" : "?";
        String trJson = fetchText(URI.create(transcodingUrl + sep + "client_id=" + URLEncoder.encode(clientId, "UTF-8")), null);
        Map<String, Object> trMap = trJson != null ? MiniJson.asMap(MiniJson.parse(trJson)) : null;
        URI streamUri = trMap != null ? safeMediaUri(MiniJson.asString(trMap.get("url")), "soundcloud") : null;
        if (streamUri == null) return Collections.emptyList();
        return Collections.singletonList(new MediaItem(streamUri, null, "soundcloud", "audio", mimeType, ext, false));
    }

    // ---- Bilibili ----

    private static List<MediaItem> extractBilibili(URI link, String format) throws IOException {
        Matcher m = BILI_PATH.matcher(link.getRawPath());
        if (!m.matches()) return Collections.emptyList();
        String rawId = m.group(1);
        String param = rawId.startsWith("BV") ? "bvid=" + rawId : "aid=" + rawId.substring(2);
        Map<String, String> headers = Collections.singletonMap("Referer", "https://www.bilibili.com/");
        String viewJson = fetchText(URI.create("https://api.bilibili.com/x/web-interface/view?" + param), headers);
        if (viewJson == null) return Collections.emptyList();
        Map<String, Object> vRoot = MiniJson.asMap(MiniJson.parse(viewJson));
        Map<String, Object> vData = vRoot != null ? MiniJson.asMap(vRoot.get("data")) : null;
        String bvid = vData != null ? MiniJson.asString(vData.get("bvid")) : null;
        long cid = vData != null ? MiniJson.asLong(vData.get("cid"), 0L) : 0L;
        if (bvid == null || cid <= 0) return Collections.emptyList();

        int qn = "hd".equals(format) ? 80 : 64;
        String playJson = fetchText(URI.create("https://api.bilibili.com/x/player/playurl?bvid=" + bvid
                + "&cid=" + cid + "&qn=" + qn + "&fnval=1&platform=html5"), headers);
        if (playJson == null) return Collections.emptyList();
        return parseBilibiliPlayJson(playJson);
    }

    static List<MediaItem> parseBilibiliPlayJson(String json) {
        Map<String, Object> root = MiniJson.asMap(MiniJson.parse(json));
        Map<String, Object> data = root != null ? MiniJson.asMap(root.get("data")) : null;
        List<Object> durl = data != null ? MiniJson.asList(data.get("durl")) : null;
        if (durl == null || durl.isEmpty()) return Collections.emptyList();
        Map<String, Object> first = MiniJson.asMap(durl.get(0));
        String url = first != null ? MiniJson.asString(first.get("url")) : null;
        if (url != null && url.startsWith("http://")) url = "https://" + url.substring(7);
        URI uri = safeMediaUri(url, "bilibili");
        return uri != null ? Collections.singletonList(new MediaItem(uri, null, "bilibili")) : Collections.emptyList();
    }

    // ---- Rumble ----

    private static List<MediaItem> extractRumble(URI link, String format) throws IOException {
        String embedId = null;
        Matcher em = RUMBLE_EMBED_PATH.matcher(link.getRawPath());
        if (em.matches()) {
            embedId = em.group(1);
        } else {
            String html = fetchText(link, null);
            if (html != null) {
                Matcher idm = RUMBLE_EMBED_ID.matcher(html);
                if (idm.find()) embedId = idm.group(1);
            }
        }
        if (embedId == null) return Collections.emptyList();
        String json = fetchText(URI.create("https://rumble.com/embedJS/u3/?request=video&ver=2&v=" + embedId), null);
        if (json == null || json.isEmpty()) return Collections.emptyList();
        return parseRumbleJson(json, format);
    }

    static List<MediaItem> parseRumbleJson(String json, String format) {
        Map<String, Object> root = MiniJson.asMap(MiniJson.parse(json));
        Map<String, Object> ua = root != null ? MiniJson.asMap(root.get("ua")) : null;
        if (ua == null) return Collections.emptyList();
        String[] order = "webm".equals(format) ? new String[]{"webm", "mp4"} : new String[]{"mp4", "webm"};
        for (String container : order) {
            Map<String, Object> variants = MiniJson.asMap(ua.get(container));
            if (variants == null) continue;
            URI best720 = null; int best720H = -1;
            URI bestAny = null; int bestAnyH = -1;
            for (Map.Entry<String, Object> e : variants.entrySet()) {
                Map<String, Object> v = MiniJson.asMap(e.getValue());
                if (v == null) continue;
                URI uri = safeMediaUri(MiniJson.asString(v.get("url")), "rumble");
                if (uri == null) continue;
                Map<String, Object> meta = MiniJson.asMap(v.get("meta"));
                int h = meta != null ? MiniJson.asInt(meta.get("h"), 0) : 0;
                if (h <= 0) h = (int) parseLongSafe(e.getKey(), 0);
                if (h <= 720 && h > best720H) { best720H = h; best720 = uri; }
                if (h > bestAnyH) { bestAnyH = h; bestAny = uri; }
            }
            URI chosen = "hd".equals(format) ? (bestAny != null ? bestAny : best720) : (best720 != null ? best720 : bestAny);
            if (chosen != null) {
                String mime = "webm".equals(container) ? "video/webm" : "video/mp4";
                return Collections.singletonList(new MediaItem(chosen, null, "rumble", "video", mime, container, false));
            }
        }
        return Collections.emptyList();
    }

    // ---- Kick Clips ----

    private static List<MediaItem> extractKick(URI link) throws IOException {
        Matcher m = KICK_CLIP_PATH.matcher(link.getRawPath());
        if (!m.matches()) return Collections.emptyList();
        String json = fetchText(URI.create("https://kick.com/api/v2/clips/" + m.group(1)), null);
        if (json == null || json.isEmpty()) return Collections.emptyList();
        return parseKickClipJson(json);
    }

    static List<MediaItem> parseKickClipJson(String json) {
        Map<String, Object> root = MiniJson.asMap(MiniJson.parse(json));
        Map<String, Object> clip = root != null ? MiniJson.asMap(root.get("clip")) : null;
        String clipUrl = clip != null ? MiniJson.asString(clip.get("clip_url")) : null;
        URI uri = safeMediaUri(clipUrl, "kick");
        if (uri == null) return Collections.emptyList();
        boolean isHls = clipUrl.toLowerCase(Locale.ROOT).contains(".m3u8");
        return Collections.singletonList(new MediaItem(uri, null, "kick", "video", "video/mp4", "mp4", isHls));
    }

    // ---- Shared HTTP & HTML helpers ----

    static String extractMetaContent(String html, String property) {
        String escaped = Pattern.quote(property);
        Pattern p1 = Pattern.compile("<meta[^>]+(?:property|name)=[\"']" + escaped + "[\"'][^>]+content=[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);
        Matcher m = p1.matcher(html);
        if (m.find()) return m.group(1).replace("&amp;", "&").trim();
        Pattern p2 = Pattern.compile("<meta[^>]+content=[\"']([^\"']+)[\"'][^>]+(?:property|name)=[\"']" + escaped + "[\"']", Pattern.CASE_INSENSITIVE);
        m = p2.matcher(html);
        if (m.find()) return m.group(1).replace("&amp;", "&").trim();
        return null;
    }

    private static String unescapeJsonUrl(String raw) {
        return raw.replace("\\/", "/")
                .replace("\\u0026", "&")
                .replace("\\u003d", "=")
                .replace("&amp;", "&");
    }

    private static String fetchText(URI uri, Map<String, String> extraHeaders) throws IOException {
        HttpURLConnection conn = ClipSource.open(uri, 8000, 10000);
        conn.setRequestProperty("User-Agent", ClipSource.BROWSER_UA);
        conn.setRequestProperty("Accept", "application/json, application/dash+xml, text/html, */*");
        conn.setRequestProperty("Accept-Encoding", "gzip");
        if (extraHeaders != null) {
            for (Map.Entry<String, String> e : extraHeaders.entrySet()) {
                conn.setRequestProperty(e.getKey(), e.getValue());
            }
        }
        int status = conn.getResponseCode();
        if (status != 200) {
            ClipSource.drainQuietly(conn);
            return null;
        }
        try (InputStream in = ClipSource.decodedStream(conn)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(16384);
            byte[] buf = new byte[16384];
            int n;
            while (out.size() < MAX_JSON_BYTES && (n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static String postText(URI uri, String body, Map<String, String> extraHeaders) throws IOException {
        HttpURLConnection conn = ClipSource.open(uri, 8000, 10000);
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("User-Agent", ClipSource.BROWSER_UA);
        conn.setRequestProperty("Accept", "application/json, */*");
        conn.setRequestProperty("Accept-Encoding", "gzip");
        if (extraHeaders != null) {
            for (Map.Entry<String, String> e : extraHeaders.entrySet()) {
                conn.setRequestProperty(e.getKey(), e.getValue());
            }
        }
        byte[] payload = body.getBytes(StandardCharsets.UTF_8);
        conn.setFixedLengthStreamingMode(payload.length);
        try (OutputStream os = conn.getOutputStream()) {
            os.write(payload);
        }
        int status = conn.getResponseCode();
        if (status != 200) {
            ClipSource.drainQuietly(conn);
            return null;
        }
        try (InputStream in = ClipSource.decodedStream(conn)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(16384);
            byte[] buf = new byte[16384];
            int n;
            while (out.size() < MAX_JSON_BYTES && (n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static URI safeMediaUri(String rawUrl, String platform) {
        if (rawUrl == null || rawUrl.isEmpty()) return null;
        try {
            URI uri = URI.create(rawUrl);
            return isAllowedMediaUri(uri, platform) ? uri : null;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static long parseLongSafe(String s, long fallback) {
        if (s == null || s.isEmpty()) return fallback;
        try { return Long.parseLong(s.trim()); } catch (NumberFormatException ignored) { return fallback; }
    }
}
