package app.xshare.clip;

import java.util.Objects;

public class PostLinkTest {
    public static void main(String[] args) {
        String expected = "https://x.com/i/web/status/123";
        check(expected, PostLink.canonicalize("https://x.com/PersonA/status/123?s=20"));
        check(expected, PostLink.canonicalize("Post by Person A\n(https://mobile.twitter.com/PersonA/status/123/video/1)."));
        check(expected, PostLink.canonicalize("https://x.com/i/status/123"));
        check(expected, PostLink.canonicalize("HTTPS://WWW.X.COM/i/web/status/123"));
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
        System.out.println("16 PostLink checks passed.");
    }
    private static void check(String expected, String actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("Expected " + expected + " but got " + actual);
    }
}
