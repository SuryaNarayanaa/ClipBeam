package app.xshare.clip;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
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
 * Pure-Java native extractors for X, Instagram, Reddit, and Pinterest.
 * Avoids spawning Python / yt-dlp on the hot path; returns empty list to trigger yt-dlp fallback.
 */
final class FastExtractor {
    static final int MAX_CLIPS = 4;
    private static final int MAX_HTML_CHARS = 1_600_000;
    private static final int MAX_JSON_BYTES = 1_500_000;
    private static final Pattern X_ID = Pattern.compile("/i/web/status/([0-9]{1,20})");
    private static final Pattern X_DIMS = Pattern.compile("/([0-9]{2,4})x([0-9]{2,4})/");
    private static final Pattern IG_CODE = Pattern.compile("/(?:p|reel|tv)/([A-Za-z0-9_-]{1,32})/?");
    private static final Pattern PIN_ID = Pattern.compile("/pin/([0-9]{1,25})/?");
    private static final Pattern PIN_EXP = Pattern.compile("V_EXP([0-9]+)");

    static final class MediaItem {
        final URI videoUrl;
        final URI audioUrl;
        final String platform;

        MediaItem(URI videoUrl, URI audioUrl, String platform) {
            this.videoUrl = videoUrl;
            this.audioUrl = audioUrl;
            this.platform = platform;
        }
    }

    private FastExtractor() {}

    static List<MediaItem> extract(URI canonicalLink, URI redditManifest) throws IOException {
        String host = canonicalLink.getHost();
        if ("x.com".equals(host)) {
            return extractX(canonicalLink);
        }
        if ("www.reddit.com".equals(host) || "v.redd.it".equals(host)) {
            URI mpd = redditManifest != null ? redditManifest : ClipSource.redditManifest(canonicalLink);
            return extractReddit(mpd);
        }
        if ("www.pinterest.com".equals(host)) {
            return extractPinterest(canonicalLink);
        }
        if ("www.instagram.com".equals(host)) {
            return extractInstagram(canonicalLink);
        }
        return Collections.emptyList();
    }

    static boolean isAllowedMediaUri(URI uri, String platform) {
        if (uri == null) return false;
        String host = PostLink.httpsHost(uri);
        if (host.isEmpty()) return false;
        switch (platform) {
            case "x":
                return host.equals("video.twimg.com") || host.endsWith(".twimg.com");
            case "reddit":
                return host.equals("v.redd.it");
            case "pinterest":
                return host.equals("pinimg.com") || host.endsWith(".pinimg.com");
            case "instagram":
                return host.equals("fbcdn.net") || host.endsWith(".fbcdn.net")
                        || host.equals("cdninstagram.com") || host.endsWith(".cdninstagram.com");
            default:
                return false;
        }
    }

    // ---- X (Twitter) ----

    private static List<MediaItem> extractX(URI link) throws IOException {
        Matcher m = X_ID.matcher(link.getRawPath());
        if (!m.matches()) return Collections.emptyList();
        String id = m.group(1);
        String token = xSyndicationToken(id);
        URI endpoint = URI.create("https://cdn.syndication.twimg.com/tweet-result?id=" + id + "&lang=en&token=" + token);
        String json = fetchText(endpoint, null);
        if (json == null || json.isEmpty()) return Collections.emptyList();
        return parseXJson(json);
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
        Map<String, Object> root = MiniJson.asMap(MiniJson.parse(json));
        if (root == null) return Collections.emptyList();
        List<Object> details = MiniJson.asList(root.get("mediaDetails"));
        if (details == null || details.isEmpty()) return Collections.emptyList();

        List<MediaItem> items = new ArrayList<>();
        for (Object obj : details) {
            if (items.size() >= MAX_CLIPS) break;
            Map<String, Object> media = MiniJson.asMap(obj);
            if (media == null) continue;
            Map<String, Object> videoInfo = MiniJson.asMap(media.get("video_info"));
            if (videoInfo == null) continue;
            List<Object> variants = MiniJson.asList(videoInfo.get("variants"));
            if (variants == null || variants.isEmpty()) continue;

            URI best = pickBestXVariant(variants);
            if (best != null) {
                items.add(new MediaItem(best, null, "x"));
            }
        }
        return items;
    }

    private static URI pickBestXVariant(List<Object> variants) {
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
            if (shortSide <= 720) {
                if (score > bestWithin720Score) {
                    bestWithin720Score = score;
                    bestWithin720 = uri;
                }
            }
            if (score > bestFallbackScore) {
                bestFallbackScore = score;
                bestFallback = uri;
            }
        }
        return bestWithin720 != null ? bestWithin720 : bestFallback;
    }

    // ---- Reddit (DASHPlaylist.mpd) ----

    private static List<MediaItem> extractReddit(URI mpdUri) throws IOException {
        if (mpdUri == null || !isAllowedMediaUri(mpdUri, "reddit")) return Collections.emptyList();
        String xml = fetchText(mpdUri, null);
        if (xml == null || xml.isEmpty()) return Collections.emptyList();
        MediaItem item = parseRedditMpd(mpdUri, xml);
        return item != null ? Collections.singletonList(item) : Collections.emptyList();
    }

    static MediaItem parseRedditMpd(URI mpdUri, String xml) {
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
            URI video = bestVideo720 != null ? bestVideo720 : bestVideoAny;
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
                // Android's Expat DOM parser does not support every Xerces feature name.
            }
        }
    }

    private static String childText(Element parent, String tag) {
        NodeList list = parent.getElementsByTagName(tag);
        if (list.getLength() == 0) return null;
        return list.item(0).getTextContent();
    }

    // ---- Pinterest (PinResource JSON API) ----

    private static List<MediaItem> extractPinterest(URI link) throws IOException {
        Matcher m = PIN_ID.matcher(link.getRawPath());
        if (!m.matches()) return Collections.emptyList();
        String pinId = m.group(1);
        String payload = "{\"options\":{\"field_set_key\":\"unauth_react_main_pin\",\"id\":\"" + pinId + "\"}}";
        String encoded = URLEncoder.encode(payload, "UTF-8");
        URI endpoint = URI.create("https://www.pinterest.com/resource/PinResource/get/?data=" + encoded);
        String json = fetchText(endpoint, Collections.singletonMap("X-Pinterest-PWS-Handler", "www/[username].js"));
        if (json == null || json.isEmpty()) return Collections.emptyList();
        return parsePinterestJson(json);
    }

    static List<MediaItem> parsePinterestJson(String json) {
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
            URI best = pickBestPinterestVariant(vl);
            if (best != null && seen.add(best.toString())) {
                items.add(new MediaItem(best, null, "pinterest"));
            }
        }
        return items;
    }

    private static URI pickBestPinterestVariant(Map<String, Object> videoList) {
        URI bestWithin720 = null;
        long bestWithin720Score = Long.MIN_VALUE;
        URI bestFallback = null;
        long bestFallbackScore = Long.MIN_VALUE;

        for (Map.Entry<String, Object> entry : videoList.entrySet()) {
            String key = entry.getKey();
            Map<String, Object> fmt = MiniJson.asMap(entry.getValue());
            if (fmt == null) continue;
            String rawUrl = MiniJson.asString(fmt.get("url"));
            if (rawUrl == null || !rawUrl.toLowerCase(Locale.ROOT).endsWith(".mp4")) continue;
            URI uri = safeMediaUri(rawUrl, "pinterest");
            if (uri == null) continue;

            int w = MiniJson.asInt(fmt.get("width"), 0);
            int h = MiniJson.asInt(fmt.get("height"), 0);
            int shortSide = (w > 0 && h > 0) ? Math.min(w, h) : Math.max(w, h);
            long pixels = (long) w * h;
            boolean is720Key = "V_720P".equalsIgnoreCase(key);
            boolean is720Path = uri.getRawPath().contains("/720p/");
            int expRank = 0;
            Matcher em = PIN_EXP.matcher(key);
            if (em.matches()) expRank = Integer.parseInt(em.group(1));

            long score = (is720Key ? 4_000_000_000_000L : 0L)
                    + (is720Path ? 2_000_000_000_000L : 0L)
                    + pixels * 100L + expRank;

            if (shortSide <= 720) {
                if (score > bestWithin720Score) {
                    bestWithin720Score = score;
                    bestWithin720 = uri;
                }
            }
            if (score > bestFallbackScore) {
                bestFallbackScore = score;
                bestFallback = uri;
            }
        }
        return bestWithin720 != null ? bestWithin720 : bestFallback;
    }

    // ---- Instagram (/p/<shortcode>/ single-shot stream-scan) ----

    private static List<MediaItem> extractInstagram(URI link) throws IOException {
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

        // Stream-decompress and abort as soon as the script containing xig_polaris_media closes (~48% of page).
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
        return parseInstagramPolarisJson(scriptJson);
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
                URI best = pickBestInstagramVersion(MiniJson.asList(child.get("video_versions")));
                if (best != null) items.add(new MediaItem(best, null, "instagram"));
            }
            return items;
        }

        URI best = pickBestInstagramVersion(MiniJson.asList(info.get("video_versions")));
        if (best != null) items.add(new MediaItem(best, null, "instagram"));
        return items;
    }

    private static URI pickBestInstagramVersion(List<Object> versions) {
        if (versions == null || versions.isEmpty()) return null;
        URI bestWithin720 = null;
        long bestWithin720Score = Long.MIN_VALUE;
        URI bestFallback = null;
        long bestFallbackScore = Long.MIN_VALUE;

        for (int i = 0; i < versions.size(); i++) {
            Map<String, Object> v = MiniJson.asMap(versions.get(i));
            if (v == null) continue;
            URI uri = safeMediaUri(MiniJson.asString(v.get("url")), "instagram");
            if (uri == null) continue;

            int type = MiniJson.asInt(v.get("type"), 0);
            int w = MiniJson.asInt(v.get("width"), 0);
            int h = MiniJson.asInt(v.get("height"), 0);
            int shortSide = (w > 0 && h > 0) ? Math.min(w, h) : 0;
            long pixels = (long) w * h;
            // Prefer type 101 (Instagram's primary progressive H.264+AAC MP4), then highest resolution <=720p.
            long score = (type == 101 ? 10_000_000_000L : 0L) + pixels * 10L - i;

            if (shortSide <= 720) {
                if (score > bestWithin720Score) {
                    bestWithin720Score = score;
                    bestWithin720 = uri;
                }
            }
            if (score > bestFallbackScore) {
                bestFallbackScore = score;
                bestFallback = uri;
            }
        }
        return bestWithin720 != null ? bestWithin720 : bestFallback;
    }

    // ---- Shared HTTP & helpers ----

    private static String fetchText(URI uri, Map<String, String> extraHeaders) throws IOException {
        HttpURLConnection conn = ClipSource.open(uri, 8000, 10000);
        conn.setRequestProperty("User-Agent", ClipSource.BROWSER_UA);
        conn.setRequestProperty("Accept", "application/json, application/dash+xml, */*");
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
