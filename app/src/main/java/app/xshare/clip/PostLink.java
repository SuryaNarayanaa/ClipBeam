package app.xshare.clip;

import java.net.URI;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class PostLink {
    private static final Pattern URL = Pattern.compile("(?i)(?<![a-z0-9._:/@%=-])https://[^\\s<>\\x22]+");
    private static final Pattern X_POST = Pattern.compile("/(?:i/web/status|i/status|[A-Za-z0-9_]{1,32}/status)/([0-9]{1,20})(?:/(?:video|photo)/[0-9]+)?/?");
    private static final Pattern INSTAGRAM_POST = Pattern.compile("/(?:[A-Za-z0-9_.]{1,30}/)?(p|reels?|tv)/([A-Za-z0-9_-]{1,32})/?");
    private static final Pattern INSTAGRAM_SHARE = Pattern.compile("/share/(?:(?:p|reels?|tv)/)?[A-Za-z0-9_-]{1,64}/?");
    private static final Pattern REDDIT_POST = Pattern.compile("/(?:(?:r|user|u)/[A-Za-z0-9_-]{1,32}/)?comments/([a-z0-9]{1,16})(?:/[A-Za-z0-9_%-]+(?:/[a-z0-9]{1,16})?)?/?");
    private static final Pattern REDDIT_GALLERY = Pattern.compile("/gallery/([a-z0-9]{1,16})/?");
    private static final Pattern REDDIT_SHORT = Pattern.compile("/([a-z0-9]{1,16})/?");
    private static final Pattern REDDIT_SHARE = Pattern.compile("/(?:r|user|u)/[A-Za-z0-9_-]{1,32}/s/[A-Za-z0-9]{1,32}/?");
    private static final Pattern REDDIT_VIDEO = Pattern.compile("/[a-z0-9]{1,32}/?");
    private static final Pattern REDDIT_IMAGE = Pattern.compile("(?i)/[A-Za-z0-9_-]{1,64}\\.(?:jpe?g|png|gif|webp)");
    private static final Pattern PIN = Pattern.compile("/pin/(?:[A-Za-z0-9_%-]+--)?([0-9]{1,25})(?:/sent)?/?");
    private static final Pattern PIN_SHARE = Pattern.compile("/[A-Za-z0-9]{1,32}/?");
    private static final Pattern PINTEREST_HOST = Pattern.compile("(?:(?:www|[a-z]{2})\\.)?pinterest\\."
            + "(?:com|fr|de|ch|jp|cl|ca|it|co\\.uk|nz|ru|com\\.au|at|pt|co\\.kr|es|com\\.mx|"
            + "dk|ph|th|com\\.uy|co|nl|info|kr|ie|vn|com\\.vn|ec|mx|in|pe|co\\.at|hu|"
            + "co\\.in|co\\.nz|id|com\\.ec|com\\.py|tw|be|uk|com\\.bo|com\\.pe)");

    private static final Pattern YT_ID = Pattern.compile("[A-Za-z0-9_-]{11}");
    private static final Pattern YT_PATH_VIDEO = Pattern.compile("/(?:shorts|embed|live|v)/([A-Za-z0-9_-]{11})/?");
    private static final Pattern YT_SHORT = Pattern.compile("/([A-Za-z0-9_-]{11})/?");

    private static final Pattern TIKTOK_POST = Pattern.compile("/(@[A-Za-z0-9_.-]{1,64})/(video|photo)/([0-9]{1,25})/?");
    private static final Pattern TIKTOK_EMBED = Pattern.compile("/(?:v|embed/v2)/([0-9]{1,25})(?:\\.html)?/?");
    private static final Pattern TIKTOK_SHARE_PATH = Pattern.compile("/t/([A-Za-z0-9_-]{1,32})/?");
    private static final Pattern TIKTOK_SHORT = Pattern.compile("/([A-Za-z0-9_-]{1,32})/?");

    private static final Pattern FB_REEL = Pattern.compile("/reel/([0-9]{1,25})/?");
    private static final Pattern FB_VIDEOS = Pattern.compile("/(?:[A-Za-z0-9_.-]{1,64}/)?videos/(?:[^/]+/)?([0-9]{1,25})/?");
    private static final Pattern FB_SHARE = Pattern.compile("/share/(?:[rvp]/)?[A-Za-z0-9_-]{1,64}/?");
    private static final Pattern FB_WATCH_SHORT = Pattern.compile("/([A-Za-z0-9_-]{1,32})/?");
    private static final Pattern FB_WATCH_ID = Pattern.compile("[0-9]{1,25}");

    private static final Pattern THREADS_POST = Pattern.compile("/@([A-Za-z0-9_.]{1,30})/post/([A-Za-z0-9_-]{1,32})/?");
    private static final Pattern THREADS_SHORT = Pattern.compile("/t/([A-Za-z0-9_-]{1,32})/?");

    private static final Pattern BSKY_POST = Pattern.compile("/profile/([A-Za-z0-9._:%-]{1,128})/post/([A-Za-z0-9]{1,32})/?");

    private static final Pattern VIMEO_DIRECT = Pattern.compile("/([0-9]{1,16})(?:/([a-f0-9]{6,20}))?/?");
    private static final Pattern VIMEO_NESTED = Pattern.compile("/(?:channels/[A-Za-z0-9_-]{1,64}|groups/[A-Za-z0-9_-]{1,64}/videos|manage/videos|video)/([0-9]{1,16})/?");
    private static final Pattern VIMEO_PLAYER = Pattern.compile("/video/([0-9]{1,16})/?");

    private static final Pattern TWITCH_CLIP_HOST = Pattern.compile("/([A-Za-z0-9_-]{4,128})/?");
    private static final Pattern TWITCH_CLIP_PATH = Pattern.compile("/[A-Za-z0-9_]{1,32}/clip/([A-Za-z0-9_-]{4,128})/?");
    private static final Pattern TWITCH_VOD = Pattern.compile("/videos/([0-9]{1,16})/?");

    private static final Pattern SNAP_SPOTLIGHT = Pattern.compile("/spotlight/([A-Za-z0-9_-]{4,64})/?");
    private static final Pattern SNAP_STORY = Pattern.compile("/p/([A-Za-z0-9_-]{4,128})(?:/([0-9]{1,25}))?/?");
    private static final Pattern SNAP_SHARE_PATH = Pattern.compile("/t/([A-Za-z0-9_-]{4,32})/?");
    private static final Pattern SNAP_SHORT = Pattern.compile("/([A-Za-z0-9_-]{4,32})/?");

    private static final Pattern DM_VIDEO = Pattern.compile("/(?:embed/)?video/([A-Za-z0-9]{4,20})/?");
    private static final Pattern DM_SHORT = Pattern.compile("/([A-Za-z0-9]{4,20})/?");

    private static final Pattern LINKEDIN_POST = Pattern.compile("/posts/([A-Za-z0-9_.-]{4,200})/?");
    private static final Pattern LINKEDIN_UPDATE = Pattern.compile("/feed/update/(urn:li:(?:activity|ugcPost|share):[0-9]{1,25})/?");

    private static final Pattern STREAMABLE_ID = Pattern.compile("/(?:e/|o/|s/)?([A-Za-z0-9]{4,16})/?");
    private static final Set<String> STREAMABLE_RESERVED = new HashSet<>(Arrays.asList(
            "login", "signup", "pricing", "privacy", "terms", "about", "contact", "videos", "dashboard", "tools", "blog"));

    private static final Pattern IMGUR_ALBUM = Pattern.compile("/(gallery|a)/([A-Za-z0-9_-]{3,80})/?");
    private static final Pattern IMGUR_POST = Pattern.compile("/([A-Za-z0-9]{5,12})/?");
    private static final Pattern IMGUR_DIRECT = Pattern.compile("(?i)/([A-Za-z0-9]{5,12})\\.(mp4|gifv|gif|jpe?g|png|webp)");

    private static final Pattern TUMBLR_BLOG_HOST = Pattern.compile("([a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)\\.tumblr\\.com");
    private static final Pattern TUMBLR_POST = Pattern.compile("/([A-Za-z0-9_-]{1,64})/([0-9]{5,25})(?:/[A-Za-z0-9_%-]+)?/?");
    private static final Pattern TUMBLR_SUB_POST = Pattern.compile("/post/([0-9]{5,25})(?:/[A-Za-z0-9_%-]+)?/?");

    private static final Pattern GIPHY_PAGE = Pattern.compile("/(?:gifs|clips|media|embed)/(?:[A-Za-z0-9_-]+-)?([A-Za-z0-9]{8,25})/?");
    private static final Pattern GIPHY_MEDIA_HOST = Pattern.compile("(?:i|media[0-4]?)\\.giphy\\.com");
    private static final Pattern GIPHY_MEDIA_PATH = Pattern.compile("(?i)/(?:media/(?:[A-Za-z0-9._-]+/)?)?([A-Za-z0-9]{8,25})(?:/(?:giphy|[0-9]+w?))?\\.(?:mp4|gif|webp)");

    private static final Pattern TENOR_VIEW = Pattern.compile("/view/([A-Za-z0-9_-]{3,160})-([0-9]{4,25})/?");
    private static final Pattern TENOR_MEDIA_HOST = Pattern.compile("(?:c|media[0-9]?)\\.tenor\\.com");
    private static final Pattern TENOR_MEDIA_PATH = Pattern.compile("(?i)/[A-Za-z0-9_-]{4,64}/[A-Za-z0-9_.-]{1,128}\\.(?:mp4|gif|webp)");

    private static final Pattern SOUNDCLOUD_TRACK = Pattern.compile("/([A-Za-z0-9_-]{1,64})/([A-Za-z0-9_-]{1,128})/?");
    private static final Pattern SOUNDCLOUD_SHORT = Pattern.compile("/([A-Za-z0-9]{4,24})/?");
    private static final Set<String> SOUNDCLOUD_RESERVED = new HashSet<>(Arrays.asList(
            "discover", "stream", "search", "you", "charts", "upload", "pages", "terms-of-use",
            "signin", "signup", "pro", "sets", "stations", "notifications", "messages", "settings", "popular"));

    private static final Pattern BILIBILI_VIDEO = Pattern.compile("/video/(BV[A-Za-z0-9]{10}|av[0-9]{1,15})/?");
    private static final Pattern BILIBILI_SHORT = Pattern.compile("/([A-Za-z0-9]{4,16})/?");

    private static final Pattern RUMBLE_VIDEO = Pattern.compile("/(v[a-z0-9]{4,12}(?:-[A-Za-z0-9_%-]+)?\\.html)");
    private static final Pattern RUMBLE_EMBED = Pattern.compile("/embed/(v[a-z0-9]{4,12})/?");

    private static final Pattern KICK_CLIP = Pattern.compile("/([A-Za-z0-9_-]{1,64})/clips/(clip_[A-Za-z0-9]{16,40})/?");
    private static final Pattern KICK_VOD = Pattern.compile("/([A-Za-z0-9_-]{1,64})/videos/([0-9a-f-]{8,40})/?");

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

    static String queryParam(URI uri, String key) {
        String raw = uri.getRawQuery();
        if (raw == null || raw.isEmpty()) return null;
        for (String pair : raw.split("&")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) continue;
            if (key.equals(pair.substring(0, eq))) {
                return pair.substring(eq + 1);
            }
        }
        return null;
    }

    static String canonicalUrl(URI uri) {
        String host = httpsHost(uri);
        String path = uri.getRawPath();
        if (host.isEmpty() || path == null) return null;
        switch (host) {
            case "x.com": case "www.x.com": case "mobile.x.com":
            case "twitter.com": case "www.twitter.com": case "mobile.twitter.com":
            case "vxtwitter.com": case "www.vxtwitter.com":
            case "fxtwitter.com": case "www.fxtwitter.com":
            case "fixupx.com": case "www.fixupx.com": {
                Matcher status = X_POST.matcher(path);
                return status.matches() ? "https://x.com/i/web/status/" + status.group(1) : null;
            }
            case "instagram.com": case "www.instagram.com": case "m.instagram.com": {
                if (INSTAGRAM_SHARE.matcher(path).matches()) return "https://www.instagram.com" + path;
                Matcher media = INSTAGRAM_POST.matcher(path);
                if (!media.matches() || path.startsWith("/share/") || path.startsWith("/reels/audio/")) return null;
                String kind = media.group(1).equals("reels") ? "reel" : media.group(1);
                return "https://www.instagram.com/" + kind + "/" + media.group(2) + "/";
            }
            case "reddit.com": case "www.reddit.com": case "old.reddit.com":
            case "new.reddit.com": case "sh.reddit.com": case "m.reddit.com":
            case "redditmedia.com": case "www.redditmedia.com": {
                if (REDDIT_SHARE.matcher(path).matches()) return "https://www.reddit.com" + path;
                if (path.startsWith("/video/") && REDDIT_VIDEO.matcher(path.substring(6)).matches()) {
                    return "https://v.redd.it" + path.substring(6);
                }
                Matcher gal = REDDIT_GALLERY.matcher(path);
                if (gal.matches()) return "https://www.reddit.com/comments/" + gal.group(1) + "/";
                String id = redditPostId(path);
                return id == null ? null : "https://www.reddit.com/comments/" + id + "/";
            }
            case "redd.it": {
                Matcher shortPost = REDDIT_SHORT.matcher(path);
                return shortPost.matches() ? "https://www.reddit.com/comments/" + shortPost.group(1) + "/" : null;
            }
            case "v.redd.it":
                return REDDIT_VIDEO.matcher(path).matches() ? "https://v.redd.it" + path : null;
            case "i.redd.it":
                return REDDIT_IMAGE.matcher(path).matches() ? "https://i.redd.it" + path : null;
            case "pin.it":
                return PIN_SHARE.matcher(path).matches() ? "https://pin.it" + path : null;

            case "youtube.com": case "www.youtube.com": case "m.youtube.com":
            case "music.youtube.com": case "youtube-nocookie.com": case "www.youtube-nocookie.com": {
                if ("/watch".equals(path) || "/watch/".equals(path)) {
                    String v = queryParam(uri, "v");
                    return (v != null && YT_ID.matcher(v).matches()) ? "https://www.youtube.com/watch?v=" + v : null;
                }
                Matcher pm = YT_PATH_VIDEO.matcher(path);
                return pm.matches() ? "https://www.youtube.com/watch?v=" + pm.group(1) : null;
            }
            case "youtu.be": {
                Matcher ym = YT_SHORT.matcher(path);
                return ym.matches() ? "https://www.youtube.com/watch?v=" + ym.group(1) : null;
            }

            case "tiktok.com": case "www.tiktok.com": case "m.tiktok.com": {
                Matcher tp = TIKTOK_POST.matcher(path);
                if (tp.matches()) return "https://www.tiktok.com/" + tp.group(1) + "/" + tp.group(2) + "/" + tp.group(3);
                Matcher te = TIKTOK_EMBED.matcher(path);
                if (te.matches()) return "https://www.tiktok.com/@_/video/" + te.group(1);
                Matcher ts = TIKTOK_SHARE_PATH.matcher(path);
                if (ts.matches()) return "https://www.tiktok.com/t/" + ts.group(1) + "/";
                return null;
            }
            case "vm.tiktok.com": case "vt.tiktok.com": {
                Matcher ts = TIKTOK_SHORT.matcher(path);
                return ts.matches() ? "https://" + host + "/" + ts.group(1) + "/" : null;
            }

            case "facebook.com": case "www.facebook.com": case "m.facebook.com":
            case "web.facebook.com": case "mbasic.facebook.com": {
                if (FB_SHARE.matcher(path).matches()) return "https://www.facebook.com" + path;
                if ("/watch".equals(path) || "/watch/".equals(path)) {
                    String v = queryParam(uri, "v");
                    return (v != null && FB_WATCH_ID.matcher(v).matches()) ? "https://www.facebook.com/watch/?v=" + v : null;
                }
                Matcher reel = FB_REEL.matcher(path);
                if (reel.matches()) return "https://www.facebook.com/reel/" + reel.group(1) + "/";
                Matcher vid = FB_VIDEOS.matcher(path);
                if (vid.matches()) return "https://www.facebook.com/watch/?v=" + vid.group(1);
                return null;
            }
            case "fb.watch": {
                Matcher fw = FB_WATCH_SHORT.matcher(path);
                return fw.matches() ? "https://fb.watch/" + fw.group(1) + "/" : null;
            }

            case "threads.net": case "www.threads.net": case "threads.com": case "www.threads.com": {
                Matcher tp = THREADS_POST.matcher(path);
                if (tp.matches()) return "https://www.threads.net/@" + tp.group(1) + "/post/" + tp.group(2);
                Matcher ts = THREADS_SHORT.matcher(path);
                if (ts.matches()) return "https://www.threads.net/t/" + ts.group(1);
                return null;
            }

            case "bsky.app": case "www.bsky.app": {
                Matcher bm = BSKY_POST.matcher(path);
                return bm.matches() ? "https://bsky.app/profile/" + bm.group(1) + "/post/" + bm.group(2) : null;
            }

            case "vimeo.com": case "www.vimeo.com": case "m.vimeo.com": {
                Matcher vd = VIMEO_DIRECT.matcher(path);
                if (vd.matches()) {
                    return vd.group(2) != null
                            ? "https://vimeo.com/" + vd.group(1) + "/" + vd.group(2)
                            : "https://vimeo.com/" + vd.group(1);
                }
                Matcher vn = VIMEO_NESTED.matcher(path);
                return vn.matches() ? "https://vimeo.com/" + vn.group(1) : null;
            }
            case "player.vimeo.com": {
                Matcher vp = VIMEO_PLAYER.matcher(path);
                return vp.matches() ? "https://vimeo.com/" + vp.group(1) : null;
            }

            case "clips.twitch.tv": {
                Matcher tc = TWITCH_CLIP_HOST.matcher(path);
                return tc.matches() ? "https://clips.twitch.tv/" + tc.group(1) : null;
            }
            case "twitch.tv": case "www.twitch.tv": case "m.twitch.tv": {
                Matcher tc = TWITCH_CLIP_PATH.matcher(path);
                if (tc.matches()) return "https://clips.twitch.tv/" + tc.group(1);
                Matcher tv = TWITCH_VOD.matcher(path);
                return tv.matches() ? "https://www.twitch.tv/videos/" + tv.group(1) : null;
            }

            case "snapchat.com": case "www.snapchat.com": case "story.snapchat.com": {
                Matcher sp = SNAP_SPOTLIGHT.matcher(path);
                if (sp.matches()) return "https://www.snapchat.com/spotlight/" + sp.group(1);
                Matcher st = SNAP_STORY.matcher(path);
                if (st.matches()) return "https://www.snapchat.com" + path;
                Matcher sh = SNAP_SHARE_PATH.matcher(path);
                if (sh.matches()) return "https://www.snapchat.com/t/" + sh.group(1);
                return null;
            }
            case "t.snapchat.com": {
                Matcher ss = SNAP_SHORT.matcher(path);
                return ss.matches() ? "https://t.snapchat.com/" + ss.group(1) : null;
            }

            case "dailymotion.com": case "www.dailymotion.com": case "geo.dailymotion.com": {
                Matcher dm = DM_VIDEO.matcher(path);
                return dm.matches() ? "https://www.dailymotion.com/video/" + dm.group(1) : null;
            }
            case "dai.ly": {
                Matcher ds = DM_SHORT.matcher(path);
                return ds.matches() ? "https://www.dailymotion.com/video/" + ds.group(1) : null;
            }

            case "linkedin.com": case "www.linkedin.com": case "m.linkedin.com": {
                Matcher lp = LINKEDIN_POST.matcher(path);
                if (lp.matches()) return "https://www.linkedin.com/posts/" + lp.group(1);
                Matcher lu = LINKEDIN_UPDATE.matcher(path);
                if (lu.matches()) return "https://www.linkedin.com/feed/update/" + lu.group(1) + "/";
                return null;
            }

            case "streamable.com": case "www.streamable.com": {
                Matcher sm = STREAMABLE_ID.matcher(path);
                if (!sm.matches() || STREAMABLE_RESERVED.contains(sm.group(1).toLowerCase(Locale.ROOT))) return null;
                return "https://streamable.com/" + sm.group(1);
            }

            case "imgur.com": case "www.imgur.com": case "m.imgur.com": {
                Matcher ia = IMGUR_ALBUM.matcher(path);
                if (ia.matches()) return "https://imgur.com/" + ia.group(1) + "/" + ia.group(2);
                Matcher ip = IMGUR_POST.matcher(path);
                return ip.matches() ? "https://imgur.com/" + ip.group(1) : null;
            }
            case "i.imgur.com": {
                Matcher id = IMGUR_DIRECT.matcher(path);
                return id.matches() ? "https://i.imgur.com/" + id.group(1) + "." + id.group(2).toLowerCase(Locale.ROOT) : null;
            }

            case "tumblr.com": case "www.tumblr.com": {
                Matcher tp = TUMBLR_POST.matcher(path);
                return tp.matches() ? "https://www.tumblr.com/" + tp.group(1) + "/" + tp.group(2) : null;
            }

            case "giphy.com": case "www.giphy.com": {
                Matcher gm = GIPHY_PAGE.matcher(path);
                return gm.matches() ? "https://giphy.com/gifs/" + gm.group(1) : null;
            }

            case "tenor.com": case "www.tenor.com": {
                Matcher tm = TENOR_VIEW.matcher(path);
                return tm.matches() ? "https://tenor.com/view/" + tm.group(1) + "-" + tm.group(2) : null;
            }

            case "soundcloud.com": case "www.soundcloud.com": case "m.soundcloud.com": {
                Matcher sc = SOUNDCLOUD_TRACK.matcher(path);
                if (!sc.matches()
                        || SOUNDCLOUD_RESERVED.contains(sc.group(1).toLowerCase(Locale.ROOT))
                        || "sets".equalsIgnoreCase(sc.group(2))) return null;
                return "https://soundcloud.com/" + sc.group(1) + "/" + sc.group(2);
            }
            case "on.soundcloud.com": {
                Matcher ss = SOUNDCLOUD_SHORT.matcher(path);
                return ss.matches() ? "https://on.soundcloud.com/" + ss.group(1) : null;
            }

            case "bilibili.com": case "www.bilibili.com": case "m.bilibili.com": {
                Matcher bm = BILIBILI_VIDEO.matcher(path);
                return bm.matches() ? "https://www.bilibili.com/video/" + bm.group(1) : null;
            }
            case "b23.tv": {
                Matcher bs = BILIBILI_SHORT.matcher(path);
                return bs.matches() ? "https://b23.tv/" + bs.group(1) : null;
            }

            case "rumble.com": case "www.rumble.com": {
                Matcher rv = RUMBLE_VIDEO.matcher(path);
                if (rv.matches()) return "https://rumble.com/" + rv.group(1);
                Matcher re = RUMBLE_EMBED.matcher(path);
                return re.matches() ? "https://rumble.com/embed/" + re.group(1) + "/" : null;
            }

            case "kick.com": case "www.kick.com": {
                Matcher kc = KICK_CLIP.matcher(path);
                if (kc.matches()) return "https://kick.com/" + kc.group(1) + "/clips/" + kc.group(2);
                Matcher kv = KICK_VOD.matcher(path);
                return kv.matches() ? "https://kick.com/" + kv.group(1) + "/videos/" + kv.group(2) : null;
            }

            default: {
                if (PINTEREST_HOST.matcher(host).matches()) {
                    Matcher pin = PIN.matcher(path);
                    return pin.matches() ? "https://www.pinterest.com/pin/" + pin.group(1) + "/" : null;
                }
                Matcher tb = TUMBLR_BLOG_HOST.matcher(host);
                if (tb.matches()) {
                    Matcher ts = TUMBLR_SUB_POST.matcher(path);
                    return ts.matches() ? "https://www.tumblr.com/" + tb.group(1) + "/" + ts.group(1) : null;
                }
                if (GIPHY_MEDIA_HOST.matcher(host).matches()) {
                    Matcher gm = GIPHY_MEDIA_PATH.matcher(path);
                    return gm.matches() ? "https://giphy.com/gifs/" + gm.group(1) : null;
                }
                if (TENOR_MEDIA_HOST.matcher(host).matches()) {
                    return TENOR_MEDIA_PATH.matcher(path).matches() ? "https://" + host + path : null;
                }
                return null;
            }
        }
    }

    static String redditPostId(String path) {
        Matcher post = REDDIT_POST.matcher(path);
        return post.matches() ? post.group(1) : null;
    }

    static String platformForCanonical(URI canonical) {
        String host = canonical.getHost();
        if (host == null) return null;
        switch (host.toLowerCase(Locale.ROOT)) {
            case "x.com": return "x";
            case "www.instagram.com": return "instagram";
            case "www.reddit.com": case "v.redd.it": case "i.redd.it": return "reddit";
            case "www.pinterest.com": case "pin.it": return "pinterest";
            case "www.youtube.com": return "youtube";
            case "www.tiktok.com": case "vm.tiktok.com": case "vt.tiktok.com": return "tiktok";
            case "www.facebook.com": case "fb.watch": return "facebook";
            case "www.threads.net": return "threads";
            case "bsky.app": return "bluesky";
            case "vimeo.com": return "vimeo";
            case "clips.twitch.tv": case "www.twitch.tv": return "twitch";
            case "www.snapchat.com": case "t.snapchat.com": return "snapchat";
            case "www.dailymotion.com": return "dailymotion";
            case "www.linkedin.com": return "linkedin";
            case "streamable.com": return "streamable";
            case "imgur.com": case "i.imgur.com": return "imgur";
            case "www.tumblr.com": return "tumblr";
            case "giphy.com": return "giphy";
            case "tenor.com": return "tenor";
            case "soundcloud.com": case "on.soundcloud.com": return "soundcloud";
            case "www.bilibili.com": case "b23.tv": return "bilibili";
            case "rumble.com": return "rumble";
            case "kick.com": return "kick";
            default:
                return TENOR_MEDIA_HOST.matcher(host.toLowerCase(Locale.ROOT)).matches() ? "tenor" : null;
        }
    }

    static boolean isShareLink(URI canonical) {
        String host = canonical.getHost();
        String path = canonical.getRawPath();
        if (host == null || path == null) return false;
        switch (host) {
            case "www.instagram.com": return INSTAGRAM_SHARE.matcher(path).matches();
            case "www.reddit.com": return REDDIT_SHARE.matcher(path).matches();
            case "pin.it":
            case "vm.tiktok.com":
            case "vt.tiktok.com":
            case "fb.watch":
            case "t.snapchat.com":
            case "on.soundcloud.com":
            case "b23.tv":
                return true;
            case "www.tiktok.com": return TIKTOK_SHARE_PATH.matcher(path).matches();
            case "www.facebook.com": return FB_SHARE.matcher(path).matches();
            case "www.snapchat.com": return SNAP_SHARE_PATH.matcher(path).matches();
            default: return false;
        }
    }
}
