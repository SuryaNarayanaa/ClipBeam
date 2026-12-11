package app.xshare.clip;

public final class PickerClipTest {
    public static void main(String[] args) {
        String name = "X-clip-1796476640000-9ab1deff.mp4";
        check(PickerClip.validName(name), "previously staged MP4");
        check(PickerClip.validName(name.replace("X-", "ClipBeam-")), "newly staged MP4");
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
        System.out.println("18 picker name and expiry checks passed.");
    }
    private static void check(boolean b, String name) {
        if (!b) throw new AssertionError(name);
    }
}
