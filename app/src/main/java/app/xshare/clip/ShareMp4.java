package app.xshare.clip;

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

final class ShareMp4 {
    private static final String TAG = "ShareMp4";
    private static final long MAX_DURATION_US = 30L * 60L * 1_000_000L;

    private ShareMp4() {}

    // Repair malformed MP4 boxes (notably Twitter-vork's ctts flags=1 header that Android's
    // Stagefright MPEG4Extractor rejects with ERROR_MALFORMED) and verify Android can parse it.
    static File normalize(File input, File audio, long maxBytes) {
        File output = new File(input.getParentFile(), "ready-" + input.getName());
        boolean ok = false;
        try {
            if (audio == null) {
                Files.copy(input.toPath(), output.toPath(), StandardCopyOption.REPLACE_EXISTING);
            } else {
                if (input.length() + audio.length() > maxBytes) return null;
                joinTracks(input, audio, output);
            }
            repairMp4(output);
            if (!isAndroidReadableVideo(output)) {
                Log.w(TAG, "Repaired MP4 is not readable by Android MediaExtractor: " + output.getName());
                return null;
            }
            ok = output.length() > 0 && output.length() <= maxBytes;
            return ok ? output : null;
        } catch (IOException | RuntimeException error) {
            Log.w(TAG, "Failed to normalize " + input.getName(), error);
            return null;
        } finally {
            if (!ok) output.delete();
        }
    }

    private static void joinTracks(File videoFile, File audioFile, File output) throws IOException {
        MediaExtractor video = new MediaExtractor();
        MediaExtractor audio = new MediaExtractor();
        try {
            video.setDataSource(videoFile.getAbsolutePath());
            audio.setDataSource(audioFile.getAbsolutePath());
            int videoTrack = findTrack(video, "video/");
            int audioTrack = findTrack(audio, "audio/");
            if (videoTrack < 0 || audioTrack < 0) throw new IOException("Missing Reddit video or audio track");
            video.selectTrack(videoTrack);
            audio.selectTrack(audioTrack);

            MediaMuxer muxer = new MediaMuxer(output.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            try {
                MediaFormat videoFormat = video.getTrackFormat(videoTrack);
                int outVideo = muxer.addTrack(videoFormat);
                int outAudio = muxer.addTrack(audio.getTrackFormat(audioTrack));
                if (videoFormat.containsKey(MediaFormat.KEY_ROTATION)) {
                    muxer.setOrientationHint(videoFormat.getInteger(MediaFormat.KEY_ROTATION));
                }
                muxer.start();
                ByteBuffer buffer = ByteBuffer.allocate(8 * 1024 * 1024);
                copySamples(video, muxer, outVideo, buffer);
                copySamples(audio, muxer, outAudio, buffer);
                muxer.stop();
            } finally {
                muxer.release();
            }
        } finally {
            video.release();
            audio.release();
        }
    }

    private static void copySamples(MediaExtractor source, MediaMuxer target, int track, ByteBuffer buffer)
            throws IOException {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (true) {
            buffer.clear();
            int size = source.readSampleData(buffer, 0);
            if (size < 0) return;
            if (size > buffer.capacity()) throw new IOException("Media sample exceeds buffer capacity");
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
            return repairBoxes(raf, 0L, raf.length(), 0);
        }
    }

    private static boolean repairBoxes(RandomAccessFile raf, long start, long end, int depth) throws IOException {
        if (depth > 8) return false;
        boolean modified = false;
        long pos = start;
        while (pos + 8 <= end) {
            raf.seek(pos);
            long size = raf.readInt() & 0xFFFFFFFFL;
            int type = raf.readInt();
            long headerSize = 8;
            if (size == 1) {
                if (pos + 16 > end) break;
                size = raf.readLong();
                headerSize = 16;
            } else if (size == 0) {
                size = end - pos;
            }
            if (size < headerSize || pos + size > end) break;

            long payloadStart = pos + headerSize;
            long boxEnd = pos + size;
            if (isContainer(type)) {
                if (repairBoxes(raf, payloadStart, boxEnd, depth + 1)) modified = true;
            } else if (type == fourCC('c', 't', 't', 's')) {
                if (repairCtts(raf, payloadStart, boxEnd)) modified = true;
            }
            pos = boxEnd;
        }
        return modified;
    }

    private static boolean repairCtts(RandomAccessFile raf, long start, long end) throws IOException {
        if (end - start < 8) return false;
        raf.seek(start);
        int versionAndFlags = raf.readInt();
        int version = (versionAndFlags >>> 24) & 0xFF;
        int flags = versionAndFlags & 0x00FFFFFF;
        if (flags == 0 && (version == 0 || version == 1)) return false;

        long entryCount = raf.readInt() & 0xFFFFFFFFL;
        long tableBytes = end - (start + 8);
        if (entryCount * 8L > tableBytes) return false;

        boolean hasNegative = false;
        for (long i = 0; i < entryCount; i++) {
            raf.readInt(); // sample_count
            int offset = raf.readInt(); // sample_offset
            if (offset < 0) hasNegative = true;
        }
        // Twitter-vork writes 0x00000001 (version=0, flags=1) instead of version=0/1, flags=0.
        // Use version=0, flags=0 when all offsets are non-negative for widest Android compatibility;
        // otherwise use ISO 14496-12 version=1, flags=0 for signed offsets.
        int fixedHeader = hasNegative ? 0x01000000 : 0x00000000;
        raf.seek(start);
        raf.writeInt(fixedHeader);
        Log.i(TAG, String.format("Patched ctts header 0x%08x -> 0x%08x (%d entries)", versionAndFlags, fixedHeader, entryCount));
        return true;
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

    private static boolean isAndroidReadableVideo(File file) {
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(file.getAbsolutePath());
            int video = findTrack(extractor, "video/");
            if (video < 0) return false;
            MediaFormat format = extractor.getTrackFormat(video);
            long duration = format.containsKey(MediaFormat.KEY_DURATION)
                    ? format.getLong(MediaFormat.KEY_DURATION) : 0;
            if (duration <= 0) duration = metadataDuration(file);
            return duration > 0 && duration <= MAX_DURATION_US;
        } catch (IOException | RuntimeException error) {
            Log.w(TAG, "MediaExtractor validation failed for " + file.getName(), error);
            return false;
        } finally {
            extractor.release();
        }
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
