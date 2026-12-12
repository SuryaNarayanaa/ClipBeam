package app.xshare.clip;

import android.graphics.BitmapFactory;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;
import android.util.Log;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Locale;

final class ShareMp4 {
    private static final String TAG = "ShareMp4";
    private static final long MAX_DURATION_US = 30L * 60L * 1_000_000L;
    private static final int INITIAL_MUX_BUFFER = 512 * 1024;
    private static final int MAX_MUX_BUFFER = 8 * 1024 * 1024;

    static final class NormalizedClip {
        final File file;
        final String meta;
        final String kind;
        final String mimeType;
        final String ext;

        NormalizedClip(File file, String meta, String kind, String mimeType, String ext) {
            this.file = file;
            this.meta = meta;
            this.kind = kind;
            this.mimeType = mimeType;
            this.ext = ext;
        }
    }

    private ShareMp4() {}

    static NormalizedClip normalizeWithMeta(File input, File audio, long maxBytes) {
        String[] inferred = FastExtractor.mimeAndExtForUrl(input.getName(), "video");
        return normalizeWithMeta(input, audio, inferred[0], inferred[1], inferred[2], "auto", maxBytes);
    }

    /**
     * Normalizes & validates video (MP4/WebM/MOV), audio (M4A/MP3/OGG/WAV/WebM), and image/GIF files.
     * Supports zero-copy MP4 ctts repair, MP4/WebM separate video+audio muxing, and lossless audio extraction.
     */
    static NormalizedClip normalizeWithMeta(
            File input,
            File audio,
            String kind,
            String mimeType,
            String ext,
            String requestedFormat,
            long maxBytes) {
        String safeKind = kind != null ? kind : "video";
        String safeMime = mimeType != null ? mimeType : "video/mp4";
        String safeExt = ext != null ? ext : "mp4";

        // Lossless audio-only extraction from MP4/WebM video when user requested Audio mode.
        if ("audio".equals(requestedFormat) && "video".equals(safeKind) && audio == null
                && ("mp4".equals(safeExt) || "webm".equals(safeExt))) {
            String outExt = "webm".equals(safeExt) ? "webm" : "m4a";
            String outMime = "webm".equals(safeExt) ? "audio/webm" : "audio/mp4";
            String baseName = input.getName().replaceFirst("\\.[^.]+$", "");
            File audioOut = new File(input.getParentFile(), "ready-" + baseName + "." + outExt);
            try {
                String meta = extractAudioTrack(input, audioOut, "webm".equals(safeExt));
                if (meta != null && audioOut.length() > 0 && audioOut.length() <= maxBytes) {
                    input.delete();
                    return new NormalizedClip(audioOut, meta, "audio", outMime, outExt);
                }
            } catch (IOException | RuntimeException error) {
                Log.w(TAG, "Audio-only extraction failed, falling back to video: " + input.getName(), error);
            }
            audioOut.delete();
        }

        File output = new File(input.getParentFile(), "ready-" + input.getName());
        boolean renamed = false;
        boolean ok = false;
        try {
            String meta;
            if ("image".equals(safeKind)) {
                if (output.exists()) output.delete();
                if (input.renameTo(output)) {
                    renamed = true;
                } else {
                    Files.copy(input.toPath(), output.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
                if (output.length() <= 0 || output.length() > maxBytes) return null;
                meta = inspectAndroidImage(output, safeExt);
            } else if ("audio".equals(safeKind)) {
                if (output.exists()) output.delete();
                if (input.renameTo(output)) {
                    renamed = true;
                } else {
                    Files.copy(input.toPath(), output.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
                if (output.length() <= 0 || output.length() > maxBytes) return null;
                meta = inspectAndroidAudio(output, safeExt);
            } else if (audio == null) {
                if ("mp4".equals(safeExt)) {
                    repairMp4(input);
                }
                if (output.exists()) output.delete();
                if (input.renameTo(output)) {
                    renamed = true;
                } else {
                    Files.copy(input.toPath(), output.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
                if (output.length() <= 0 || output.length() > maxBytes) return null;
                meta = inspectAndroidVideo(output, safeExt);
            } else {
                if (input.length() + audio.length() > maxBytes) return null;
                boolean isWebm = "webm".equals(safeExt);
                meta = joinTracks(input, audio, output, isWebm);
                input.delete();
                audio.delete();
                if (output.length() <= 0 || output.length() > maxBytes) return null;
            }
            if (meta == null) {
                Log.w(TAG, "Normalized media is not readable by Android: " + output.getName());
                return null;
            }
            ok = true;
            return new NormalizedClip(output, meta, safeKind, safeMime, safeExt);
        } catch (IOException | RuntimeException error) {
            Log.w(TAG, "Failed to normalize " + input.getName(), error);
            return null;
        } finally {
            if (!ok) {
                if (renamed && output.isFile() && !input.exists()) {
                    output.renameTo(input);
                } else {
                    output.delete();
                }
            }
        }
    }

    static File normalize(File input, File audio, long maxBytes) {
        NormalizedClip clip = normalizeWithMeta(input, audio, maxBytes);
        return clip != null ? clip.file : null;
    }

    static String inspectAndroidImage(File file, String ext) {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
        if (opts.outWidth <= 0 || opts.outHeight <= 0) {
            // Still allow valid GIF/AVIF/WebP files if dimensions couldn't be decoded on older Android.
            if (file.length() > 0 && ("gif".equals(ext) || "avif".equals(ext) || "webp".equals(ext))) {
                return formatMetaWithTag(0, 0, 0, file.length(), ext);
            }
            return null;
        }
        return formatMetaWithTag(0, opts.outWidth, opts.outHeight, file.length(), ext);
    }

    static String inspectAndroidAudio(File file, String ext) {
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(file.getAbsolutePath());
            int audio = findTrack(extractor, "audio/");
            if (audio < 0) return null;
            MediaFormat format = extractor.getTrackFormat(audio);
            long durationUs = format.containsKey(MediaFormat.KEY_DURATION)
                    ? format.getLong(MediaFormat.KEY_DURATION) : 0;
            if (durationUs <= 0) durationUs = metadataDuration(file);
            if (durationUs > MAX_DURATION_US) return null;
            return formatMetaWithTag(durationUs, 0, 0, file.length(), ext);
        } catch (IOException | RuntimeException error) {
            Log.w(TAG, "Audio validation failed for " + file.getName(), error);
            return null;
        } finally {
            extractor.release();
        }
    }

    static String inspectAndroidVideo(File file) {
        return inspectAndroidVideo(file, "mp4");
    }

    static String inspectAndroidVideo(File file, String ext) {
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(file.getAbsolutePath());
            int video = findTrack(extractor, "video/");
            if (video < 0) return null;
            MediaFormat format = extractor.getTrackFormat(video);
            long durationUs = format.containsKey(MediaFormat.KEY_DURATION)
                    ? format.getLong(MediaFormat.KEY_DURATION) : 0;
            if (durationUs <= 0) durationUs = metadataDuration(file);
            if (durationUs <= 0 || durationUs > MAX_DURATION_US) return null;

            int w = format.containsKey(MediaFormat.KEY_WIDTH) ? format.getInteger(MediaFormat.KEY_WIDTH) : 0;
            int h = format.containsKey(MediaFormat.KEY_HEIGHT) ? format.getInteger(MediaFormat.KEY_HEIGHT) : 0;
            int rot = format.containsKey(MediaFormat.KEY_ROTATION) ? format.getInteger(MediaFormat.KEY_ROTATION) : 0;
            if (rot == 90 || rot == 270) {
                int tmp = w;
                w = h;
                h = tmp;
            }
            return formatMetaWithTag(durationUs, w, h, file.length(), ext);
        } catch (IOException | RuntimeException error) {
            Log.w(TAG, "MediaExtractor validation failed for " + file.getName(), error);
            return null;
        } finally {
            extractor.release();
        }
    }

    static String formatMeta(long durationUs, int width, int height, long sizeBytes) {
        return formatMetaWithTag(durationUs, width, height, sizeBytes, null);
    }

    static String formatMetaWithTag(long durationUs, int width, int height, long sizeBytes, String ext) {
        StringBuilder sb = new StringBuilder(40);
        if (ext != null && !ext.isEmpty()) {
            sb.append(ext.toUpperCase(Locale.ROOT));
        }
        if (durationUs > 0) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(String.format(Locale.ROOT, "%.1fs", durationUs / 1_000_000.0));
        }
        if (width > 0 && height > 0) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(width).append('×').append(height);
        }
        if (sb.length() > 0) sb.append(" · ");
        if (sizeBytes >= 1024 * 1024) {
            sb.append(String.format(Locale.ROOT, "%.1f MB", sizeBytes / (1024.0 * 1024.0)));
        } else {
            sb.append(String.format(Locale.ROOT, "%d KB", Math.max(1, sizeBytes / 1024)));
        }
        return sb.toString();
    }

    private static String extractAudioTrack(File input, File output, boolean isWebm) throws IOException {
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(input.getAbsolutePath());
            int audioTrack = findTrack(extractor, "audio/");
            if (audioTrack < 0) return null;
            extractor.selectTrack(audioTrack);
            MediaFormat audioFormat = extractor.getTrackFormat(audioTrack);
            long durationUs = audioFormat.containsKey(MediaFormat.KEY_DURATION)
                    ? audioFormat.getLong(MediaFormat.KEY_DURATION) : 0;

            int muxFmt = isWebm
                    ? MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
                    : MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4;
            MediaMuxer muxer = new MediaMuxer(output.getAbsolutePath(), muxFmt);
            try {
                int outAudio = muxer.addTrack(audioFormat);
                muxer.start();
                ByteBuffer buffer = ByteBuffer.allocateDirect(INITIAL_MUX_BUFFER);
                copySamples(extractor, muxer, outAudio, buffer);
                muxer.stop();
            } finally {
                muxer.release();
            }
            if (durationUs <= 0) durationUs = metadataDuration(output);
            return formatMetaWithTag(durationUs, 0, 0, output.length(), isWebm ? "webm" : "m4a");
        } finally {
            extractor.release();
        }
    }

    private static String joinTracks(File videoFile, File audioFile, File output, boolean isWebm) throws IOException {
        MediaExtractor video = new MediaExtractor();
        MediaExtractor audio = new MediaExtractor();
        try {
            video.setDataSource(videoFile.getAbsolutePath());
            audio.setDataSource(audioFile.getAbsolutePath());
            int videoTrack = findTrack(video, "video/");
            int audioTrack = findTrack(audio, "audio/");
            if (videoTrack < 0 || audioTrack < 0) throw new IOException("Missing video or audio track");
            video.selectTrack(videoTrack);
            audio.selectTrack(audioTrack);

            MediaFormat videoFormat = video.getTrackFormat(videoTrack);
            long durationUs = videoFormat.containsKey(MediaFormat.KEY_DURATION)
                    ? videoFormat.getLong(MediaFormat.KEY_DURATION) : 0;
            int w = videoFormat.containsKey(MediaFormat.KEY_WIDTH) ? videoFormat.getInteger(MediaFormat.KEY_WIDTH) : 0;
            int h = videoFormat.containsKey(MediaFormat.KEY_HEIGHT) ? videoFormat.getInteger(MediaFormat.KEY_HEIGHT) : 0;
            int rot = videoFormat.containsKey(MediaFormat.KEY_ROTATION) ? videoFormat.getInteger(MediaFormat.KEY_ROTATION) : 0;

            int muxFmt = isWebm
                    ? MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
                    : MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4;
            MediaMuxer muxer = new MediaMuxer(output.getAbsolutePath(), muxFmt);
            try {
                int outVideo = muxer.addTrack(videoFormat);
                int outAudio = muxer.addTrack(audio.getTrackFormat(audioTrack));
                if (rot != 0 && !isWebm) {
                    muxer.setOrientationHint(rot);
                }
                muxer.start();
                int cap = Math.max(INITIAL_MUX_BUFFER, 1024 * 1024);
                if (videoFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    int maxIn = videoFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE);
                    if (maxIn > cap && maxIn <= MAX_MUX_BUFFER) cap = maxIn;
                }
                ByteBuffer buffer = ByteBuffer.allocateDirect(cap);
                buffer = copySamples(video, muxer, outVideo, buffer);
                copySamples(audio, muxer, outAudio, buffer);
                muxer.stop();
            } finally {
                muxer.release();
            }
            if (durationUs <= 0) durationUs = metadataDuration(output);
            if (durationUs <= 0 || durationUs > MAX_DURATION_US) return null;
            if (rot == 90 || rot == 270) {
                int tmp = w;
                w = h;
                h = tmp;
            }
            return formatMetaWithTag(durationUs, w, h, output.length(), isWebm ? "webm" : "mp4");
        } finally {
            video.release();
            audio.release();
        }
    }

    private static ByteBuffer copySamples(MediaExtractor source, MediaMuxer target, int track, ByteBuffer buffer)
            throws IOException {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (true) {
            buffer.clear();
            int size;
            try {
                size = source.readSampleData(buffer, 0);
            } catch (IllegalArgumentException tooSmall) {
                long needed = source.getSampleSize();
                if (needed <= 0 || needed > MAX_MUX_BUFFER) {
                    throw new IOException("Media sample exceeds buffer capacity");
                }
                buffer = ByteBuffer.allocateDirect((int) Math.min(MAX_MUX_BUFFER, Math.max(needed, buffer.capacity() * 2L)));
                size = source.readSampleData(buffer, 0);
            }
            if (size < 0) return buffer;
            int flags = (source.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                    ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
            info.set(0, size, source.getSampleTime(), flags);
            target.writeSampleData(track, buffer, info);
            source.advance();
        }
    }

    private static int findTrack(MediaExtractor extractor, String type) {
        for (int i = 0; i < extractor.getTrackCount(); i++) {
            String mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith(type)) return i;
        }
        return -1;
    }

    static boolean repairMp4(File file) throws IOException {
        try (RandomAccessFile raf = new RandomAccessFile(file, "rw")) {
            byte[] header = new byte[16];
            return repairBoxes(raf, 0L, raf.length(), 0, header);
        }
    }

    private static boolean repairBoxes(RandomAccessFile raf, long start, long end, int depth, byte[] hdr)
            throws IOException {
        if (depth > 8) return false;
        boolean modified = false;
        long pos = start;
        while (pos + 8 <= end) {
            raf.seek(pos);
            raf.readFully(hdr, 0, 8);
            long size = readUint32(hdr, 0);
            int type = readInt32(hdr, 4);
            long headerSize = 8;
            if (size == 1) {
                if (pos + 16 > end) break;
                raf.readFully(hdr, 8, 8);
                size = readInt64(hdr, 8);
                headerSize = 16;
            } else if (size == 0) {
                size = end - pos;
            }
            if (size < headerSize || pos + size > end) break;

            long payloadStart = pos + headerSize;
            long boxEnd = pos + size;
            if (isContainer(type)) {
                if (repairBoxes(raf, payloadStart, boxEnd, depth + 1, hdr)) modified = true;
            } else if (type == fourCC('c', 't', 't', 's')) {
                if (repairCtts(raf, payloadStart, boxEnd)) modified = true;
            }
            pos = boxEnd;
        }
        return modified;
    }

    private static boolean repairCtts(RandomAccessFile raf, long start, long end) throws IOException {
        if (end - start < 8) return false;
        byte[] head = new byte[8];
        raf.seek(start);
        raf.readFully(head);
        int versionAndFlags = readInt32(head, 0);
        int version = (versionAndFlags >>> 24) & 0xFF;
        int flags = versionAndFlags & 0x00FFFFFF;
        if (flags == 0 && (version == 0 || version == 1)) return false;

        long entryCount = readUint32(head, 4);
        long tableBytes = end - (start + 8);
        if (entryCount * 8L > tableBytes) return false;

        boolean hasNegative = false;
        long remaining = entryCount * 8L;
        byte[] chunk = new byte[(int) Math.min(remaining, 32768L)];
        while (remaining > 0) {
            int toRead = (int) Math.min(remaining, chunk.length);
            toRead -= (toRead % 8);
            if (toRead <= 0) break;
            raf.readFully(chunk, 0, toRead);
            for (int i = 0; i < toRead; i += 8) {
                if (readInt32(chunk, i + 4) < 0) {
                    hasNegative = true;
                    break;
                }
            }
            if (hasNegative) break;
            remaining -= toRead;
        }
        int fixedHeader = hasNegative ? 0x01000000 : 0x00000000;
        raf.seek(start);
        raf.writeInt(fixedHeader);
        Log.i(TAG, String.format("Patched ctts header 0x%08x -> 0x%08x (%d entries)", versionAndFlags, fixedHeader, entryCount));
        return true;
    }

    private static int readInt32(byte[] b, int o) {
        return ((b[o] & 0xFF) << 24) | ((b[o + 1] & 0xFF) << 16) | ((b[o + 2] & 0xFF) << 8) | (b[o + 3] & 0xFF);
    }

    private static long readUint32(byte[] b, int o) {
        return readInt32(b, o) & 0xFFFFFFFFL;
    }

    private static long readInt64(byte[] b, int o) {
        return ((long) readInt32(b, o) << 32) | readUint32(b, o + 4);
    }

    private static boolean isContainer(int type) {
        return type == fourCC('m', 'o', 'o', 'v')
                || type == fourCC('t', 'r', 'a', 'k')
                || type == fourCC('m', 'd', 'i', 'a')
                || type == fourCC('m', 'i', 'n', 'f')
                || type == fourCC('s', 't', 'b', 'l');
    }

    private static int fourCC(char a, char b, char c, char d) {
        return ((a & 0xFF) << 24) | ((b & 0xFF) << 16) | ((c & 0xFF) << 8) | (d & 0xFF);
    }

    private static long metadataDuration(File file) {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(file.getAbsolutePath());
            String duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            return duration == null ? 0 : Long.parseLong(duration) * 1000L;
        } catch (RuntimeException ignored) {
            return 0;
        } finally {
            try { retriever.release(); } catch (IOException ignored) {}
        }
    }
}
