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
 * Downloads multi-clip posts and Reddit video+audio tracks concurrently with 128 KiB buffers
 * and strict HTTPS/host + size enforcement.
 */
final class FastDownloader {
    private static final int BUFFER_BYTES = 128 * 1024;
    private static final int MAX_REDIRECTS = 3;

    interface ProgressListener {
        void onProgress(long downloadedBytes, long totalBytes);
    }

    static final class DownloadedClip {
        final File video;
        final File audio;

        DownloadedClip(File video, File audio) {
            this.video = video;
            this.audio = audio;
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
        String prefix = String.format(Locale.ROOT, "clip-%02d", index);
        File videoFile = new File(batchDir, prefix + ".mp4");
        if (item.audioUrl == null) {
            downloadFile(item.videoUrl, item.platform, videoFile, maxBytes, agg);
            return new DownloadedClip(videoFile, null);
        }

        // Reddit: download video and audio concurrently over the warm HTTP/2 connection.
        File audioFile = new File(batchDir, prefix + ".m4a");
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
        downloadFile(item.videoUrl, item.platform, videoFile, maxBytes, agg);
        boolean hasAudio = false;
        try {
            hasAudio = Boolean.TRUE.equals(audioFuture.get());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            audioFile.delete();
        } catch (ExecutionException ignored) {
            audioFile.delete();
        }
        if (hasAudio && videoFile.length() + audioFile.length() > maxBytes) {
            audioFile.delete();
            videoFile.delete();
            throw new IOException("Combined video and audio exceeds size limit");
        }
        return new DownloadedClip(videoFile, hasAudio ? audioFile : null);
    }

    private static void downloadFile(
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
            conn.setRequestProperty("User-Agent", ClipSource.BROWSER_UA);
            conn.setRequestProperty("Accept-Encoding", "identity");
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
    }
}
