package app.xshare.clip;

import java.net.URI;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class PostLink {
    private static final Pattern URL = Pattern.compile("(?i)(?<![a-z0-9._:/@%=-])https://[^\\s<>\\x22]+");
    private static final Pattern X_POST = Pattern.compile("/(?:i/web/status|i/status|[A-Za-z0-9_]{1,32}/status)/([0-9]{1,20})(?:/(?:video|photo)/[0-9]+)?/?");
    private static final Pattern INSTAGRAM_POST = Pattern.compile("/(?:[A-Za-z0-9_.]{1,30}/)?(p|reels?|tv)/([A-Za-z0-9_-]{1,32})/?");
    private static final Pattern INSTAGRAM_SHARE = Pattern.compile("/share/(?:(?:p|reels?|tv)/)?[A-Za-z0-9_-]{1,64}/?");
    private static final Pattern REDDIT_POST = Pattern.compile("/(?:(?:r|user|u)/[A-Za-z0-9_-]{1,32}/)?comments/([a-z0-9]{1,16})(?:/[A-Za-z0-9_%-]+(?:/[a-z0-9]{1,16})?)?/?");
    private static final Pattern REDDIT_SHORT = Pattern.compile("/([a-z0-9]{1,16})/?");
    private static final Pattern REDDIT_SHARE = Pattern.compile("/(?:r|user|u)/[A-Za-z0-9_-]{1,32}/s/[A-Za-z0-9]{1,32}/?");
    private static final Pattern REDDIT_VIDEO = Pattern.compile("/[a-z0-9]{1,32}/?");
    private static final Pattern PIN = Pattern.compile("/pin/(?:[A-Za-z0-9_%-]+--)?([0-9]{1,25})(?:/sent)?/?");
    private static final Pattern PIN_SHARE = Pattern.compile("/[A-Za-z0-9]{1,32}/?");
    private static final Pattern PINTEREST_HOST = Pattern.compile("(?:(?:www|[a-z]{2})\\.)?pinterest\\."
            + "(?:com|fr|de|ch|jp|cl|ca|it|co\\.uk|nz|ru|com\\.au|at|pt|co\\.kr|es|com\\.mx|"
            + "dk|ph|th|com\\.uy|co|nl|info|kr|ie|vn|com\\.vn|ec|mx|in|pe|co\\.at|hu|"
            + "co\\.in|co\\.nz|id|com\\.ec|com\\.py|tw|be|uk|com\\.bo|com\\.pe)");

    private PostLink() {}

    public static String canonicalize(CharSequence input) {
        if (input == null || input.length() > 32768) return null;
        Matcher links = URL.matcher(input);
        while (links.find()) {
            try {
                URI uri = URI.create(links.group().replaceFirst("[).,;!?\\]'}]+$", ""));
                String canonical = canonicalUrl(uri);
                if (canonical != null) return canonical;
            } catch (IllegalArgumentException ignored) {
                // A malformed candidate cannot become a download request.
            }
        }
        return null;
    }

    static String httpsHost(URI uri) {
        String host = uri.getHost();
        if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null
                || !host.equalsIgnoreCase(uri.getRawAuthority())) return "";
        return host.toLowerCase(Locale.ROOT);
    }

    static String canonicalUrl(URI uri) {
        String host = httpsHost(uri);
        String path = uri.getRawPath();
        if (host.isEmpty()) return null;
        switch (host) {
            case "x.com": case "www.x.com": case "mobile.x.com":
            case "twitter.com": case "www.twitter.com": case "mobile.twitter.com":
                Matcher status = X_POST.matcher(path);
                return status.matches() ? "https://x.com/i/web/status/" + status.group(1) : null;
            case "instagram.com": case "www.instagram.com": case "m.instagram.com":
                if (INSTAGRAM_SHARE.matcher(path).matches()) return "https://www.instagram.com" + path;
                Matcher media = INSTAGRAM_POST.matcher(path);
                if (!media.matches() || path.startsWith("/share/") || path.startsWith("/reels/audio/")) return null;
                String kind = media.group(1).equals("reels") ? "reel" : media.group(1);
                return "https://www.instagram.com/" + kind + "/" + media.group(2) + "/";
            case "reddit.com": case "www.reddit.com": case "old.reddit.com":
            case "new.reddit.com": case "sh.reddit.com": case "m.reddit.com":
            case "redditmedia.com": case "www.redditmedia.com":
                if (REDDIT_SHARE.matcher(path).matches()) return "https://www.reddit.com" + path;
                if (path.startsWith("/video/") && REDDIT_VIDEO.matcher(path.substring(6)).matches()) {
                    return "https://v.redd.it" + path.substring(6);
                }
                String id = redditPostId(path);
                return id == null ? null : "https://www.reddit.com/comments/" + id + "/";
            case "redd.it":
                Matcher shortPost = REDDIT_SHORT.matcher(path);
                return shortPost.matches() ? "https://www.reddit.com/comments/" + shortPost.group(1) + "/" : null;
            case "v.redd.it":
                return REDDIT_VIDEO.matcher(path).matches() ? "https://v.redd.it" + path : null;
            case "pin.it":
                return PIN_SHARE.matcher(path).matches() ? "https://pin.it" + path : null;
            default:
                if (!PINTEREST_HOST.matcher(host).matches()) return null;
                Matcher pin = PIN.matcher(path);
                return pin.matches() ? "https://www.pinterest.com/pin/" + pin.group(1) + "/" : null;
        }
    }

    static String redditPostId(String path) {
        Matcher post = REDDIT_POST.matcher(path);
        return post.matches() ? post.group(1) : null;
    }

    static boolean isShareLink(URI canonical) {
        switch (canonical.getHost()) {
            case "www.instagram.com": return INSTAGRAM_SHARE.matcher(canonical.getRawPath()).matches();
            case "www.reddit.com": return REDDIT_SHARE.matcher(canonical.getRawPath()).matches();
            case "pin.it": return true;
            default: return false;
        }
    }
}
