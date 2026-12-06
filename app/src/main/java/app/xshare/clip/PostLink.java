package app.xshare.clip;

import java.net.URI;
import java.util.Locale;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class PostLink {
    private static final Pattern URL = Pattern.compile("(?i)(?<![a-z0-9._:/@%=-])https://[^\\s<>\\x22]+");
    private static final Pattern PATH = Pattern.compile("^/(?:i/web/status|i/status|[A-Za-z0-9_]{1,32}/status)/([0-9]{1,20})(?:/(?:video|photo)/[0-9]+)?/?$");
    private static final List<String> HOSTS = Arrays.asList("x.com", "www.x.com", "mobile.x.com", "twitter.com", "www.twitter.com", "mobile.twitter.com");

    private PostLink() {}

    public static String canonicalize(CharSequence input) {
        if (input == null || input.length() > 32768) return null;
        Matcher links = URL.matcher(input);
        while (links.find()) {
            try {
                URI uri = URI.create(links.group().replaceFirst("[).,;!?\\]'}]+$", ""));
                if (uri.getHost() == null || uri.getPort() != -1 || uri.getRawUserInfo() != null
                        || !HOSTS.contains(uri.getHost().toLowerCase(Locale.ROOT))) continue;
                Matcher post = PATH.matcher(uri.getRawPath());
                if (post.matches()) return "https://x.com/i/web/status/" + post.group(1);
            } catch (IllegalArgumentException ignored) {
                // A malformed candidate cannot become a download request.
            }
        }
        return null;
    }
}
