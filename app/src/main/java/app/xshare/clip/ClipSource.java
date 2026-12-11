package app.xshare.clip;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ClipSource {
    private static final String REDDIT_CDN = "https://v.redd.it";
    private static final String DASH_PLAYLIST = "/DASHPlaylist.mpd";
    private static final Pattern PIN_REDIRECT = Pattern.compile("/url_shortener/[A-Za-z0-9]{1,32}/redirect/?");
    private static final Pattern MPD_ATTRIBUTE = Pattern.compile("\\bdata-mpd-url=\"([^\"]+)\"");
    private static final Pattern REDDIT_MANIFEST = Pattern.compile("/[a-z0-9]{1,32}/DASHPlaylist\\.mpd");

    private ClipSource() {}

    static URI resolve(URI link) throws IOException {
        String platform = link.getHost();
        for (int hops = 0; hops < 5; hops++) {
            if (!PostLink.isShareLink(link) && !link.getHost().equals("api.pinterest.com")) return link;
            HttpURLConnection connection = open(link);
            try {
                int response = connection.getResponseCode();
                String location = connection.getHeaderField("Location");
                if (response < 300 || response >= 400 || location == null) break;
                URI redirect = link.resolve(location);
                if (platform.equals("pin.it") && PostLink.httpsHost(redirect).equals("api.pinterest.com")
                        && PIN_REDIRECT.matcher(redirect.getRawPath()).matches()) {
                    link = redirect;
                    continue;
                }
                String canonical = PostLink.canonicalUrl(redirect);
                if (canonical == null) break;
                URI next = URI.create(canonical);
                if (!samePlatform(platform, next.getHost())) break;
                link = next;
            } finally {
                connection.disconnect();
            }
        }
        throw new IOException("Could not resolve the post's share link");
    }

    private static boolean samePlatform(String platform, String destination) {
        if (platform.equals(destination)) return true;
        return (platform.equals("pin.it") && destination.equals("www.pinterest.com"))
                || (platform.equals("www.reddit.com") && destination.equals("v.redd.it"));
    }

    static URI redditManifest(URI post) throws IOException {
        if (post.getHost().equals("v.redd.it")) {
            String path = post.getRawPath().replaceFirst("/$", "");
            return URI.create(REDDIT_CDN + path + DASH_PLAYLIST);
        }
        String id = PostLink.redditPostId(post.getRawPath());
        if (id == null) throw new IOException("Missing Reddit post ID");

        // The public player exposes the video's manifest without needing Reddit's JSON API.
        HttpURLConnection connection = open(URI.create("https://www.reddit.com/mediaembed/" + id));
        try (InputStream body = connection.getInputStream()) {
            ByteArrayOutputStream page = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int count;
            while (page.size() < 256 * 1024 && (count = body.read(buffer)) != -1) {
                page.write(buffer, 0, count);
            }
            Matcher match = MPD_ATTRIBUTE.matcher(new String(page.toByteArray(), StandardCharsets.UTF_8));
            if (match.find()) {
                URI manifest = URI.create(match.group(1).replace("&amp;", "&"));
                if (PostLink.httpsHost(manifest).equals("v.redd.it")
                        && REDDIT_MANIFEST.matcher(manifest.getRawPath()).matches()) return manifest;
            }
            throw new IOException("Reddit's player did not expose a video manifest");
        } finally {
            connection.disconnect();
        }
    }

    private static HttpURLConnection open(URI uri) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(15000);
        return connection;
    }
}
