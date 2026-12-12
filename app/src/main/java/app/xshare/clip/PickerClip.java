package app.xshare.clip;

import java.util.Locale;
import java.util.regex.Pattern;

final class PickerClip {
    private static final Pattern NAME = Pattern.compile(
            "(?:ClipBeam|X)-clip-[0-9]{13}-[a-f0-9]{8}\\.(?:mp4|webm|mov|m4a|mp3|ogg|wav|gif|jpe?g|png|webp|avif)");
    private static final long TTL = 60 * 60 * 1000L;
    private PickerClip() {}
    static boolean validName(String id) { return id != null && NAME.matcher(id).matches(); }
    static boolean expired(long modified, long now) { return modified <= now - TTL; }

    static String extensionOf(String name) {
        if (name == null) return "mp4";
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) return "mp4";
        String ext = name.substring(dot + 1).toLowerCase(Locale.ROOT);
        switch (ext) {
            case "mp4": case "webm": case "mov":
            case "m4a": case "mp3": case "ogg": case "wav":
            case "gif": case "jpg": case "jpeg": case "png": case "webp": case "avif":
                return ext;
            default:
                return "mp4";
        }
    }

    static String mimeTypeForName(String name) {
        switch (extensionOf(name)) {
            case "webm": return "video/webm";
            case "mov": return "video/quicktime";
            case "m4a": return "audio/mp4";
            case "mp3": return "audio/mpeg";
            case "ogg": return "audio/ogg";
            case "wav": return "audio/wav";
            case "gif": return "image/gif";
            case "jpg": case "jpeg": return "image/jpeg";
            case "png": return "image/png";
            case "webp": return "image/webp";
            case "avif": return "image/avif";
            default: return "video/mp4";
        }
    }
}
