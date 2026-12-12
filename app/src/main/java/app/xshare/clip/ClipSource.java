package app.xshare.clip;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

final class ClipSource {
    static final String BROWSER_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    static final String YT_IOS_UA = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)";
    private static final String REDDIT_CDN = "https://v.redd.it";
    private static final String DASH_PLAYLIST = "/DASHPlaylist.mpd";
    private static final Pattern PIN_REDIRECT = Pattern.compile("/url_shortener/[A-Za-z0-9]{1,32}/redirect/?");
    private static final Pattern MPD_ATTRIBUTE = Pattern.compile("\\bdata-mpd-url=\"([^\"]+)\"");
    private static final Pattern REDDIT_MANIFEST = Pattern.compile("/[a-z0-9]{1,32}/DASHPlaylist\\.mpd");

    private ClipSource() {}

    static URI resolve(URI link) throws IOException {
        String initialPlatform = PostLink.platformForCanonical(link);
        for (int hops = 0; hops < 6; hops++) {
            if (!PostLink.isShareLink(link) && !"api.pinterest.com".equals(link.getHost())) return link;
            HttpURLConnection connection = open(link, 8000, 10000);
            connection.setRequestProperty("User-Agent", BROWSER_UA);
            int response = connection.getResponseCode();
            String location = connection.getHeaderField("Location");
            drainQuietly(connection);
            if (response < 300 || response >= 400 || location == null) break;
            URI redirect = link.resolve(location);
            if ("pinterest".equals(initialPlatform) && PostLink.httpsHost(redirect).equals("api.pinterest.com")
                    && PIN_REDIRECT.matcher(redirect.getRawPath()).matches()) {
                link = redirect;
                continue;
            }
            String canonical = PostLink.canonicalUrl(redirect);
            if (canonical == null) break;
            URI next = URI.create(canonical);
            if (!samePlatform(initialPlatform, next)) break;
            link = next;
        }
        throw new IOException("Could not resolve the post's share link");
    }

    private static boolean samePlatform(String initialPlatform, URI destination) {
        if (initialPlatform == null) return false;
        return initialPlatform.equals(PostLink.platformForCanonical(destination));
    }

    static URI redditManifest(URI post) throws IOException {
        if ("i.redd.it".equals(post.getHost())) return null;
        if ("v.redd.it".equals(post.getHost())) {
            String path = post.getRawPath().replaceFirst("/$", "");
            return URI.create(REDDIT_CDN + path + DASH_PLAYLIST);
        }
        String id = PostLink.redditPostId(post.getRawPath());
        if (id == null) return null;

        HttpURLConnection connection = open(URI.create("https://www.reddit.com/mediaembed/" + id), 8000, 10000);
        connection.setRequestProperty("User-Agent", BROWSER_UA);
        connection.setRequestProperty("Accept-Encoding", "gzip");
        int status = connection.getResponseCode();
        if (status != 200) {
            drainQuietly(connection);
            return null;
        }
        try (InputStream body = decodedStream(connection)) {
            ByteArrayOutputStream page = new ByteArrayOutputStream(16384);
            byte[] buffer = new byte[8192];
            int count;
            while (page.size() < 256 * 1024 && (count = body.read(buffer)) != -1) {
                page.write(buffer, 0, count);
                String text = new String(page.toByteArray(), StandardCharsets.UTF_8);
                URI manifest = parseRedditManifestAttr(text);
                if (manifest != null) return manifest;
            }
            return null;
        }
    }

    static URI parseRedditManifestAttr(String html) {
        Matcher match = MPD_ATTRIBUTE.matcher(html);
        if (match.find()) {
            try {
                URI manifest = URI.create(match.group(1).replace("&amp;", "&"));
                if (PostLink.httpsHost(manifest).equals("v.redd.it")
                        && REDDIT_MANIFEST.matcher(manifest.getRawPath()).matches()) return manifest;
            } catch (IllegalArgumentException ignored) {}
        }
        return null;
    }

    /** Speculatively opens and pools a TLS/HTTP2 socket to the target CDN host in parallel with API calls. */
    static void prewarm(String originUrl) {
        try {
            HttpURLConnection conn = open(URI.create(originUrl), 4000, 4000);
            conn.setRequestMethod("HEAD");
            conn.setRequestProperty("User-Agent", BROWSER_UA);
            conn.getResponseCode();
            drainQuietly(conn);
        } catch (IOException | RuntimeException ignored) {
            // Best-effort warming only.
        }
    }

    static HttpURLConnection open(URI uri, int connectMs, int readMs) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(connectMs);
        connection.setReadTimeout(readMs);
        return connection;
    }

    static InputStream decodedStream(HttpURLConnection conn) throws IOException {
        InputStream in = conn.getInputStream();
        String enc = conn.getContentEncoding();
        if (enc != null && enc.equalsIgnoreCase("gzip")) {
            return new GZIPInputStream(in, 16384);
        }
        return in;
    }

    /** Closes response streams cleanly without tearing down keep-alive/HTTP2 sockets. */
    static void drainQuietly(HttpURLConnection conn) {
        try {
            InputStream in = conn.getResponseCode() >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (in != null) {
                byte[] skip = new byte[2048];
                int total = 0;
                while (total < 16384) {
                    int n = in.read(skip);
                    if (n < 0) break;
                    total += n;
                }
                in.close();
            }
        } catch (IOException | RuntimeException ignored) {
        }
    }
}
