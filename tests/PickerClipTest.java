package app.xshare.clip;

import java.util.Objects;

public final class PickerClipTest {
    public static void main(String[] args) {
        String name = "X-clip-1796476640000-9ab1deff.mp4";
        check(PickerClip.validName(name), "previously staged MP4");
        check(PickerClip.validName(name.replace("X-", "ClipBeam-")), "newly staged MP4");
        for (String ext : new String[]{"webm", "mov", "m4a", "mp3", "ogg", "wav", "gif", "jpg", "jpeg", "png", "webp", "avif"}) {
            String candidate = "ClipBeam-clip-1796476640000-9ab1deff." + ext;
            check(PickerClip.validName(candidate), "valid staged " + ext);
        }
        check(Objects.equals("video/webm", PickerClip.mimeTypeForName("ClipBeam-clip-1796476640000-9ab1deff.webm")), "webm mime");
        check(Objects.equals("audio/mp4", PickerClip.mimeTypeForName("ClipBeam-clip-1796476640000-9ab1deff.m4a")), "m4a mime");
        check(Objects.equals("audio/mpeg", PickerClip.mimeTypeForName("ClipBeam-clip-1796476640000-9ab1deff.mp3")), "mp3 mime");
        check(Objects.equals("image/gif", PickerClip.mimeTypeForName("ClipBeam-clip-1796476640000-9ab1deff.gif")), "gif mime");
        check(Objects.equals("image/jpeg", PickerClip.mimeTypeForName("ClipBeam-clip-1796476640000-9ab1deff.jpg")), "jpg mime");
        check(Objects.equals("image/png", PickerClip.mimeTypeForName("ClipBeam-clip-1796476640000-9ab1deff.png")), "png mime");
        check(Objects.equals("image/webp", PickerClip.mimeTypeForName("ClipBeam-clip-1796476640000-9ab1deff.webp")), "webp mime");

        for (String invalid : new String[]{null, "", "../" + name, "a/" + name, "%2F" + name,
                "/" + name, name + ".tmp", "clip-01.mp4", "ready-clip-01.mp4", "prepared", "staging-1.tmp",
                name.replace(".mp4", ".zip"), name.replace("9ab1deff", "a_b1deff")}) {
            check(!PickerClip.validName(invalid), "rejected ID: " + invalid);
        }
        long now = 1796476640000L;
        check(!PickerClip.expired(now, now), "new file");
        check(!PickerClip.expired(now - 3599999, now), "still visible");
        check(PickerClip.expired(now - 3600000, now), "expired exactly at one hour");
        check(PickerClip.expired(now - 3600001, now), "stale file");
        System.out.println("37 picker name, mime, and expiry checks passed.");
    }
    private static void check(boolean b, String name) {
        if (!b) throw new AssertionError(name);
    }
}
