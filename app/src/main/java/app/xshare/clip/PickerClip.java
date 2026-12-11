package app.xshare.clip;

import java.util.regex.Pattern;

final class PickerClip {
    private static final Pattern NAME = Pattern.compile("(?:ClipBeam|X)-clip-[0-9]{13}-[a-f0-9]{8}\\.mp4");
    private static final long TTL = 60 * 60 * 1000L;
    private PickerClip() {}
    static boolean validName(String id) { return id != null && NAME.matcher(id).matches(); }
    static boolean expired(long modified, long now) { return modified <= now - TTL; }
}
