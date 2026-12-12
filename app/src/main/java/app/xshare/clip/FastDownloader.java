package app.xshare.clip;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Parallel native HTTP downloader for ClipBeam's fast path.
 * Downloads multi-item posts and separate video+audio tracks concurrently with 128 KiB buffers
 * and strict HTTPS/host + size enforcement across all supported formats.
 */
final class FastDownloader {
    private static final int BUFFER_BYTES = 128 * 1024;
    private static final int MAX_REDIRECTS = 4;

    interface ProgressListener {
        void onProgress(long downloadedBytes, long totalBytes);
    }

    static final class DownloadedClip {
        final File video;
        final File audio;
        final String kind;
        final String mimeType;
        final String ext;

        DownloadedClip(File video, File audio, String kind, String mimeType, String ext) {
            this.video = video;
            this.audio = audio;
            this.kind = kind;
            this.mimeType = mimeType;
            this.ext = ext;
        }
    }

    private FastDownloader() {}

    static List<DownloadedClip> downloadAll(
            List<FastExtractor.MediaItem> items,
            File batchDir,
            long maxBytesPerClip,
            ExecutorService pool,
            ProgressListener progress) throws IOException {
        if (items == null || items.isEmpty()) return new ArrayList<>();
        int count = Math.min(items.size(), FastExtractor.MAX_CLIPS);
        AtomicLong totalDownloaded = new AtomicLong(0);
        AtomicLong totalExpected = new AtomicLong(0);
        AtomicLong lastNotifyNs = new AtomicLong(0);

        ProgressListener agg = progress == null ? null : (delta, addedTotal) -> {
            long dl = totalDownloaded.addAndGet(delta);
            long exp = addedTotal > 0 ? totalExpected.addAndGet(addedTotal) : totalExpected.get();
            long now = System.nanoTime();
            long prev = lastNotifyNs.get();
            if (now - prev >= 60_000_000L || (exp > 0 && dl >= exp)) {
                if (lastNotifyNs.compareAndSet(prev, now)) {
                    progress.onProgress(dl, exp);
                }
            }
        };

        if (count == 1) {
            DownloadedClip single = downloadClip(items.get(0), batchDir, 1, maxBytesPerClip, pool, agg);
            List<DownloadedClip> out = new ArrayList<>(1);
            out.add(single);
            return out;
        }

        List<Future<DownloadedClip>> futures = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            final int index = i + 1;
            final FastExtractor.MediaItem item = items.get(i);
            futures.add(pool.submit(() -> downloadClip(item, batchDir, index, maxBytesPerClip, pool, agg)));
        }

        List<DownloadedClip> results = new ArrayList<>(count);
        IOException firstError = null;
        for (Future<DownloadedClip> f : futures) {
            try {
                results.add(f.get());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                if (firstError == null) firstError = new IOException("Download interrupted", e);
            } catch (ExecutionException e) {
                Throwable cause = e.getCause();
                if (firstError == null) {
                    firstError = (cause instanceof IOException)
                            ? (IOException) cause : new IOException("Download failed", cause);
                }
            }
        }
        if (results.isEmpty() && firstError != null) throw firstError;
        return results;
    }

    private static DownloadedClip downloadClip(
            FastExtractor.MediaItem item,
            File batchDir,
            int index,
            long maxBytes,
            ExecutorService pool,
            ProgressListener agg) throws IOException {
        if (item.isHls) {
            throw new IOException("HLS stream delegated to yt-dlp");
        }
        String prefix = String.format(Locale.ROOT, "clip-%02d", index);
        String ext = (item.ext != null && !item.ext.isEmpty()) ? item.ext : "mp4";
        File primaryFile = new File(batchDir, prefix + "." + ext);

        if (item.audioUrl == null) {
            String ct = downloadFile(item.videoUrl, item.platform, primaryFile, maxBytes, agg);
            String[] refined = refineType(item.kind, item.mimeType, ext, ct);
            if (!refined[2].equals(ext)) {
                File renamed = new File(batchDir, prefix + "." + refined[2]);
                if (primaryFile.renameTo(renamed)) {
                    primaryFile = renamed;
                }
            }
            return new DownloadedClip(primaryFile, null, refined[0], refined[1], refined[2]);
        }

        // Separate video + audio tracks (Reddit DASH, YouTube adaptive MP4/WebM): download concurrently.
        String audioExt = "webm".equals(ext) ? "weba" : "m4a";
        File audioFile = new File(batchDir, prefix + "." + audioExt);
        Callable<Boolean> audioTask = () -> {
            try {
                downloadFile(item.audioUrl, item.platform, audioFile, maxBytes, agg);
                return audioFile.isFile() && audioFile.length() > 0;
            } catch (IOException ignored) {
                audioFile.delete();
                return false;
            }
        };
        Future<Boolean> audioFuture = pool.submit(audioTask);
        downloadFile(item.videoUrl, item.platform, primaryFile, maxBytes, agg);
        boolean hasAudio = false;
        try {
            hasAudio = Boolean.TRUE.equals(audioFuture.get());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            audioFile.delete();
        } catch (ExecutionException ignored) {
            audioFile.delete();
        }
        if (hasAudio && primaryFile.length() + audioFile.length() > maxBytes) {
            audioFile.delete();
            primaryFile.delete();
            throw new IOException("Combined video and audio exceeds size limit");
        }
        return new DownloadedClip(primaryFile, hasAudio ? audioFile : null, item.kind, item.mimeType, ext);
    }

    private static String[] refineType(String kind, String mime, String ext, String contentType) {
        if (contentType != null && !contentType.isEmpty()) {
            String ct = contentType.split(";")[0].trim().toLowerCase(Locale.ROOT);
            switch (ct) {
                case "image/png": return new String[]{"image", ct, "png"};
                case "image/webp": return new String[]{"image", ct, "webp"};
                case "image/gif": return new String[]{"image", ct, "gif"};
                case "image/jpeg": case "image/jpg": return new String[]{"image", "image/jpeg", "jpg"};
                case "image/avif": return new String[]{"image", ct, "avif"};
                case "video/webm": return new String[]{"video", ct, "webm"};
                case "video/quicktime": return new String[]{"video", ct, "mov"};
                case "audio/mpeg": return new String[]{"audio", ct, "mp3"};
                case "audio/ogg": return new String[]{"audio", ct, "ogg"};
                case "audio/wav": case "audio/x-wav": return new String[]{"audio", "audio/wav", "wav"};
                case "audio/webm": return new String[]{"audio", ct, "webm"};
                case "audio/mp4": case "audio/x-m4a": return new String[]{"audio", "audio/mp4", "m4a"};
                default: break;
            }
        }
        return new String[]{kind, mime, ext};
    }

    private static String downloadFile(
            URI url,
            String platform,
            File dest,
            long maxBytes,
            ProgressListener agg) throws IOException {
        URI current = url;
        HttpURLConnection conn = null;
        int status = -1;
        for (int hops = 0; hops <= MAX_REDIRECTS; hops++) {
            if (!FastExtractor.isAllowedMediaUri(current, platform)) {
                throw new IOException("Disallowed media host");
            }
            conn = ClipSource.open(current, 8000, 15000);
            conn.setRequestProperty("User-Agent",
                    "youtube".equals(platform) ? ClipSource.YT_IOS_UA : ClipSource.BROWSER_UA);
            conn.setRequestProperty("Accept-Encoding", "identity");
            if ("bilibili".equals(platform)) conn.setRequestProperty("Referer", "https://www.bilibili.com/");
            else if ("tiktok".equals(platform)) conn.setRequestProperty("Referer", "https://www.tiktok.com/");
            else if ("vimeo".equals(platform)) conn.setRequestProperty("Referer", "https://vimeo.com/");
            else if ("dailymotion".equals(platform)) conn.setRequestProperty("Referer", "https://www.dailymotion.com/");

            status = conn.getResponseCode();
            if (status >= 300 && status < 400) {
                String loc = conn.getHeaderField("Location");
                ClipSource.drainQuietly(conn);
                if (loc == null) throw new IOException("Redirect without Location");
                current = current.resolve(loc);
                continue;
            }
            break;
        }
        if (conn == null || status != 200) {
            if (conn != null) ClipSource.drainQuietly(conn);
            throw new IOException("HTTP " + status + " downloading media");
        }

        long contentLength = conn.getContentLengthLong();
        if (contentLength > maxBytes) {
            conn.disconnect();
            throw new IOException("Media exceeds max size: " + contentLength);
        }
        if (agg != null && contentLength > 0) {
            agg.onProgress(0, contentLength);
        }

        String contentType = conn.getContentType();
        boolean ok = false;
        try (InputStream in = conn.getInputStream();
             FileOutputStream out = new FileOutputStream(dest)) {
            byte[] buf = new byte[BUFFER_BYTES];
            long written = 0;
            int n;
            while ((n = in.read(buf)) != -1) {
                written += n;
                if (written > maxBytes) {
                    throw new IOException("Media stream exceeded max size");
                }
                out.write(buf, 0, n);
                if (agg != null) agg.onProgress(n, 0);
            }
            if (written == 0) throw new IOException("Empty media stream");
            ok = true;
        } finally {
            if (!ok) dest.delete();
        }
        return contentType;
    }
}
