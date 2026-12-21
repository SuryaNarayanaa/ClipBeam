package app.xshare.clip;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Drawable;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.text.TextUtils;
import android.util.Log;
import androidx.core.content.FileProvider;
import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Shared media preparation, multi-item sharing, clipboard, and update engine for ClipBeam.
 */
final class BeamEngine {
    static final String TAG = "ClipBeam";
    static final long MAX_AGE = 2 * 60 * 1000L;
    static final long POST_SHARE_CLEANUP_MS = 90 * 1000L;
    static final long MAX_BYTES = 64 * 1024 * 1024L;

    static final String PREFS = "clipbeam_prefs";
    static final String KEY_USE_DEFAULT = "use_default_app";
    static final String KEY_DEFAULT_PKG = "default_app_pkg";
    static final String KEY_DEFAULT_LABEL = "default_app_label";
    static final String KEY_FORMAT = "output_format";
    private static final String KEY_UPDATE_CHECKED_AT = "update_checked_at";
    private static final String KEY_UPDATE_TAG = "update_latest_tag";
    private static final String KEY_UPDATE_URL = "update_latest_url";
    private static final long UPDATE_CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L;

    private static final String MP4_FORMAT = "b[ext=mp4][protocol=https][vcodec^=avc][height<=720]"
            + "/b[ext=mp4][protocol=https][height<=720]/b[ext=mp4][protocol=https]/b[ext=webm][protocol=https][height<=720]/b[protocol=https]";
    private static final String HD_FORMAT = "b[ext=mp4][protocol=https][vcodec^=avc]"
            + "/b[ext=mp4][protocol=https]/b[ext=webm][protocol=https]/b[protocol=https]";
    private static final String WEBM_FORMAT = "b[ext=webm][protocol=https]/b[ext=mp4][protocol=https]/b[protocol=https]";
    private static final String AUDIO_FORMAT = "ba[ext=m4a][protocol=https]/ba[ext=mp3][protocol=https]"
            + "/ba[ext=webm][protocol=https]/ba[protocol=https]/b[ext=mp4][protocol=https]";
    private static final String VIDEO_ONLY_FORMAT = "/bv[ext=mp4][protocol=https][vcodec~='^(avc|h264)'][height<=720]"
            + "/bv[ext=mp4][protocol=https][vcodec~='^(avc|h264)']";
    private static final String VIDEO_ONLY_HD_FORMAT = "/bv[ext=mp4][protocol=https][vcodec~='^(avc|h264)']";
    private static final String SEPARATE_AUDIO_FORMAT = ",ba[ext=m4a][protocol=https][acodec^=mp4a]";

    static final ExecutorService NET = Executors.newFixedThreadPool(6, r -> {
        Thread t = new Thread(r, "clipbeam-net");
        t.setDaemon(true);
        return t;
    });
    static final ExecutorService THUMB = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "clipbeam-thumb");
        t.setPriority(Thread.MIN_PRIORITY);
        t.setDaemon(true);
        return t;
    });
    static final ScheduledExecutorService CLEANUP = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "clipbeam-cleanup");
        t.setPriority(Thread.MIN_PRIORITY);
        t.setDaemon(true);
        return t;
    });

    private static volatile ScheduledFuture<?> pendingCleanup;

    static final class ShareReady {
        final File original;
        final File video;
        volatile Bitmap thumb;
        final String meta;
        final String kind;
        final String mimeType;
        final String ext;

        ShareReady(File original, File video, Bitmap thumb, String meta, String kind, String mimeType, String ext) {
            this.original = original;
            this.video = video;
            this.thumb = thumb;
            this.meta = meta;
            this.kind = kind != null ? kind : "video";
            this.mimeType = mimeType != null ? mimeType : "video/mp4";
            this.ext = ext != null ? ext : "mp4";
        }
    }

    static final class ShareTarget {
        final String packageName;
        final String label;
        final Drawable icon;

        ShareTarget(String packageName, String label, Drawable icon) {
            this.packageName = packageName;
            this.label = label;
            this.icon = icon;
        }
    }

    static final class UpdateInfo {
        final String tag;
        final String apkUrl;

        UpdateInfo(String tag, String apkUrl) {
            this.tag = tag;
            this.apkUrl = apkUrl;
        }
    }

    interface ProgressCallback {
        void onProgress(String message, int percent);
    }

    static final class PreparedResult {
        final ShareReady[] clips;
        final File batchDir;

        PreparedResult(ShareReady[] clips, File batchDir) {
            this.clips = clips;
            this.batchDir = batchDir;
        }
    }

    private BeamEngine() {}

    static File cacheDir(Context ctx) {
        return new File(ctx.getCacheDir(), "x-clips");
    }

    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static void initDefaultAppPrefs(Context ctx) {
        SharedPreferences p = prefs(ctx);
        if (p.contains(KEY_USE_DEFAULT)) return;
        List<ShareTarget> targets = queryShareTargets(ctx);
        ShareTarget wa = null;
        for (ShareTarget t : targets) {
            if ("com.whatsapp".equals(t.packageName) || "com.whatsapp.w4b".equals(t.packageName)) {
                wa = t;
                break;
            }
        }
        if (wa != null) {
            p.edit()
                    .putBoolean(KEY_USE_DEFAULT, true)
                    .putString(KEY_DEFAULT_PKG, wa.packageName)
                    .putString(KEY_DEFAULT_LABEL, wa.label)
                    .apply();
        } else {
            p.edit().putBoolean(KEY_USE_DEFAULT, false).apply();
        }
    }

    static boolean useDefaultApp(Context ctx) {
        return prefs(ctx).getBoolean(KEY_USE_DEFAULT, false);
    }

    static String getDefaultPackage(Context ctx) {
        return prefs(ctx).getString(KEY_DEFAULT_PKG, null);
    }

    static String getDefaultLabel(Context ctx) {
        SharedPreferences p = prefs(ctx);
        String label = p.getString(KEY_DEFAULT_LABEL, null);
        String pkg = p.getString(KEY_DEFAULT_PKG, null);
        return (pkg != null && TextUtils.isEmpty(label)) ? pkg : label;
    }

    static String selectedFormat(Context ctx) {
        return FastExtractor.normalizeFormat(prefs(ctx).getString(KEY_FORMAT, "auto"));
    }

    static List<ShareTarget> queryShareTargets(Context ctx) {
        PackageManager pm = ctx.getPackageManager();
        Intent probe = new Intent(Intent.ACTION_SEND).setType("video/mp4");
        List<ResolveInfo> resolved = pm.queryIntentActivities(probe, PackageManager.MATCH_DEFAULT_ONLY);
        Map<String, ShareTarget> byPkg = new LinkedHashMap<>();
        String selfPkg = ctx.getPackageName();
        for (ResolveInfo info : resolved) {
            if (info.activityInfo == null) continue;
            String pkg = info.activityInfo.packageName;
            if (selfPkg.equals(pkg) || byPkg.containsKey(pkg)) continue;
            CharSequence rawLabel = info.loadLabel(pm);
            String label = rawLabel != null ? rawLabel.toString() : pkg;
            Drawable icon = null;
            try { icon = pm.getApplicationIcon(pkg); } catch (PackageManager.NameNotFoundException ignored) {}
            byPkg.put(pkg, new ShareTarget(pkg, label, icon));
        }
        List<ShareTarget> list = new ArrayList<>(byPkg.values());
        list.sort((a, b) -> {
            int pa = priority(a.packageName), pb = priority(b.packageName);
            if (pa != pb) return Integer.compare(pa, pb);
            return a.label.compareToIgnoreCase(b.label);
        });
        return list;
    }

    private static int priority(String pkg) {
        if ("com.whatsapp".equals(pkg)) return 0;
        if ("com.whatsapp.w4b".equals(pkg)) return 1;
        if ("org.telegram.messenger".equals(pkg)) return 2;
        return 10;
    }

    /** Extracts a canonical supported URL from ACTION_SEND, ACTION_PROCESS_TEXT, EXTRA_SUBJECT, or ClipData. */
    static String extractLinkFromIntent(Intent intent) {
        if (intent == null) return null;
        String action = intent.getAction();
        if (Intent.ACTION_PROCESS_TEXT.equals(action)) {
            CharSequence selected = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT);
            String canon = PostLink.canonicalize(selected);
            if (canon != null) return canon;
        }
        if (Intent.ACTION_SEND.equals(action)) {
            String canon = PostLink.canonicalize(intent.getCharSequenceExtra(Intent.EXTRA_TEXT));
            if (canon != null) return canon;
            canon = PostLink.canonicalize(intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT));
            if (canon != null) return canon;
            ClipData clip = intent.getClipData();
            if (clip != null) {
                for (int i = 0; i < clip.getItemCount(); i++) {
                    ClipData.Item item = clip.getItemAt(i);
                    if (item == null) continue;
                    canon = PostLink.canonicalize(item.getText());
                    if (canon != null) return canon;
                    if (item.getUri() != null) {
                        canon = PostLink.canonicalize(item.getUri().toString());
                        if (canon != null) return canon;
                    }
                }
            }
        }
        return null;
    }

    static void prewarmCdn(String canonicalPost) {
        try {
            String platform = PostLink.platformForCanonical(URI.create(canonicalPost));
            if (platform == null) return;
            switch (platform) {
                case "x":
                    NET.execute(() -> ClipSource.prewarm("https://video.twimg.com/"));
                    break;
                case "reddit":
                    NET.execute(() -> ClipSource.prewarm("https://v.redd.it/"));
                    break;
                case "pinterest":
                    NET.execute(() -> ClipSource.prewarm("https://v1.pinimg.com/"));
                    break;
                case "youtube":
                    NET.execute(() -> ClipSource.prewarm("https://www.youtube.com/"));
                    break;
                case "bluesky":
                    NET.execute(() -> ClipSource.prewarm("https://public.api.bsky.app/"));
                    break;
                case "vimeo":
                    NET.execute(() -> ClipSource.prewarm("https://player.vimeo.com/"));
                    break;
                default:
                    break;
            }
        } catch (IllegalArgumentException ignored) {
        }
    }

    static PreparedResult prepareMedia(
            Context appContext,
            String canonicalPost,
            String requestedFormat,
            long startNs,
            AtomicBoolean cancelled,
            ProgressCallback progress) throws Exception {
        File cache = cacheDir(appContext);
        File batch = new File(cache, "tmp-" + UUID.randomUUID());
        CLEANUP.execute(() -> deleteAllExcept(cache, batch));

        try {
            prewarmCdn(canonicalPost);
            URI link = ClipSource.resolve(URI.create(canonicalPost));
            String host = link.getHost();
            boolean reddit = "www.reddit.com".equals(host) || "v.redd.it".equals(host);
            URI redditManifest = reddit ? ClipSource.redditManifest(link) : null;
            if (!batch.mkdirs()) throw new IOException("Could not create cache directory");

            ShareReady[] prepared = tryFastPath(link, redditManifest, requestedFormat, batch, cancelled, progress);
            String mode = "fast";

            if ((prepared == null || prepared.length == 0) && !cancelled.get()) {
                mode = "ytdlp";
                cleanDirectory(batch);
                if (progress != null) progress.onProgress("Preparing media…", -1);
                prepared = runYtDlpFallback(appContext, link, reddit, redditManifest, requestedFormat, batch);
            }

            if (cancelled.get() || prepared == null || prepared.length == 0) {
                erase(batch);
                throw new IOException("Preparation cancelled or produced no media");
            }

            batch.setLastModified(System.currentTimeMillis());
            Log.i(TAG, String.format(Locale.ROOT, "TIMING mode=%s host=%s fmt=%s clips=%d total=%.0fms",
                    mode, host, requestedFormat, prepared.length, (System.nanoTime() - startNs) / 1_000_000.0));
            return new PreparedResult(prepared, batch);
        } catch (Exception | LinkageError err) {
            erase(batch);
            throw err;
        }
    }

    private static ShareReady[] tryFastPath(
            URI link,
            URI redditManifest,
            String requestedFormat,
            File batch,
            AtomicBoolean cancelled,
            ProgressCallback progress) throws IOException {
        long tExtractStart = System.nanoTime();
        List<FastExtractor.MediaItem> items;
        FastExtractor.XText card = null;
        try {
            if ("x".equals(PostLink.platformForCanonical(link))) {
                FastExtractor.XPost post = FastExtractor.extractX(link, requestedFormat);
                items = post.media();
                card = post.card();
            } else {
                items = FastExtractor.extract(link, redditManifest, requestedFormat);
            }
        } catch (Exception error) {
            Log.i(TAG, "Extraction failed, trying media fallback", error);
            return null;
        }

        // Rendering failures are terminal. There is no media for yt-dlp to retry.
        if (cancelled.get()) return null;
        if (card != null) return new ShareReady[]{XCard.render(card, batch)};

        try {
            long tExtractEnd = System.nanoTime();
            if (items.isEmpty() || cancelled.get()) {
                Log.i(TAG, String.format(Locale.ROOT, "FastExtractor returned empty for %s (%.0fms), falling back",
                        link.getHost(), (tExtractEnd - tExtractStart) / 1e6));
                return null;
            }

            long tDlStart = System.nanoTime();
            List<FastDownloader.DownloadedClip> downloaded = FastDownloader.downloadAll(
                    items, batch, MAX_BYTES, NET, (dl, total) -> {
                        if (cancelled.get() || progress == null) return;
                        int pct = (total > 0) ? (int) Math.min(99, (dl * 100L) / total) : -1;
                        String msg = pct >= 0 ? ("Downloading… " + pct + "%") : "Downloading…";
                        progress.onProgress(msg, pct);
                    });
            long tDlEnd = System.nanoTime();
            if (downloaded.isEmpty() || cancelled.get()) return null;

            long tNormStart = System.nanoTime();
            List<ShareReady> ready = new ArrayList<>(downloaded.size());
            for (FastDownloader.DownloadedClip clip : downloaded) {
                if (cancelled.get()) return null;
                ShareMp4.NormalizedClip norm = ShareMp4.normalizeWithMeta(
                        clip.video, clip.audio, clip.kind, clip.mimeType, clip.ext, requestedFormat, MAX_BYTES);
                if (norm != null) {
                    ready.add(new ShareReady(norm.file, norm.file, null, norm.meta, norm.kind, norm.mimeType, norm.ext));
                }
            }
            long tNormEnd = System.nanoTime();
            Log.i(TAG, String.format(Locale.ROOT,
                    "TIMING fast breakdown: extract=%.0fms download=%.0fms normalize=%.0fms",
                    (tExtractEnd - tExtractStart) / 1e6,
                    (tDlEnd - tDlStart) / 1e6,
                    (tNormEnd - tNormStart) / 1e6));
            return ready.isEmpty() ? null : ready.toArray(new ShareReady[0]);
        } catch (Exception error) {
            Log.i(TAG, "Fast path fallback (" + error.getClass().getSimpleName() + ": " + error.getMessage() + ")");
            return null;
        }
    }

    private static ShareReady[] runYtDlpFallback(
            Context appContext,
            URI link,
            boolean reddit,
            URI redditManifest,
            String requestedFormat,
            File batch) throws Exception {
        URI source = (reddit && redditManifest != null) ? redditManifest : link;
        String host = link.getHost();
        String platform = PostLink.platformForCanonical(link);
        YoutubeDL engine = YoutubeDL.getInstance();
        engine.init(appContext);
        YoutubeDLRequest request = new YoutubeDLRequest(source.toString());
        request.addOption("--ignore-config");
        request.addOption("--no-js-runtimes");
        request.addOption("--fixup", "never");
        request.addOption("--no-cache-dir");
        request.addOption("--no-part");
        request.addOption("--no-warnings");
        request.addOption("--concurrent-fragments", "4");
        request.addOption("--socket-timeout", "15");
        request.addOption("--retries", "1");
        request.addOption("--fragment-retries", "1");
        request.addOption("--max-downloads", "4");
        request.addOption("--max-filesize", "64M");
        request.addOption("--match-filter", "!is_live");

        String format;
        boolean needsSeparateAudio = reddit || "youtube".equals(platform);
        if ("audio".equals(requestedFormat) || "soundcloud".equals(platform)) {
            format = AUDIO_FORMAT;
        } else if ("webm".equals(requestedFormat)) {
            format = WEBM_FORMAT;
        } else if ("hd".equals(requestedFormat)) {
            format = "x.com".equals(host) ? HD_FORMAT : HD_FORMAT + VIDEO_ONLY_HD_FORMAT;
            if (needsSeparateAudio) format += SEPARATE_AUDIO_FORMAT;
        } else {
            format = "x.com".equals(host) ? MP4_FORMAT : MP4_FORMAT + VIDEO_ONLY_FORMAT;
            if (needsSeparateAudio) format += SEPARATE_AUDIO_FORMAT;
        }
        request.addOption("-f", format);
        String filename = needsSeparateAudio ? "clip-01.%(ext)s" : "clip-%(autonumber)02d.%(ext)s";
        request.addOption("-o", new File(batch, filename).getAbsolutePath());
        try {
            engine.execute(request, null, null);
        } catch (Exception error) {
            if (clips(batch).length == 0) throw error;
        }
        File[] files = clips(batch);
        if (files.length == 0) throw new IOException("No compatible media found");
        File sepAudioM4a = new File(batch, "clip-01.m4a");
        boolean hasPairedAudio = needsSeparateAudio && sepAudioM4a.isFile() && files.length > 1
                && !"audio".equals(requestedFormat);
        List<ShareReady> out = new ArrayList<>();
        for (File file : files) {
            if (hasPairedAudio && file.equals(sepAudioM4a)) continue;
            File pairedAudio = (hasPairedAudio && file.getName().equals("clip-01.mp4")) ? sepAudioM4a : null;
            String[] inferred = FastExtractor.mimeAndExtForUrl(file.getName(), "video");
            ShareMp4.NormalizedClip norm = ShareMp4.normalizeWithMeta(
                    file, pairedAudio, inferred[0], inferred[1], inferred[2], requestedFormat, MAX_BYTES);
            if (norm != null) {
                out.add(new ShareReady(norm.file, norm.file, null, norm.meta, norm.kind, norm.mimeType, norm.ext));
            } else {
                String meta = ShareMp4.formatMetaWithTag(0, 0, 0, file.length(), inferred[2]);
                out.add(new ShareReady(file, file, null, meta, inferred[0], inferred[1], inferred[2]));
            }
        }
        if (out.isEmpty()) throw new IOException("No compatible media found");
        return out.toArray(new ShareReady[0]);
    }

    static boolean shareSingle(Activity activity, File file, String mimeType) {
        if (file == null || !file.isFile()) return false;
        String safeMime = (mimeType != null && !mimeType.isEmpty()) ? mimeType : "video/mp4";
        if (!XCard.FILE_NAME.equals(file.getName())) copyIfClipboardSupported(activity, file, safeMime);
        Uri uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".clips", file);
        Intent send = new Intent(Intent.ACTION_SEND)
                .setType(safeMime)
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        send.setClipData(ClipData.newUri(activity.getContentResolver(), "ClipBeam", uri));

        schedulePostShareCleanup(file.getParentFile());
        return launchShareIntent(activity, send, Collections.singletonList(uri));
    }

    /** Shares 1 item via ACTION_SEND or 2–4 carousel items together in one ACTION_SEND_MULTIPLE handoff. */
    static boolean shareAll(Activity activity, ShareReady[] items) {
        if (items == null || items.length == 0) return false;
        if (items.length == 1) {
            return shareSingle(activity, items[0].video, items[0].mimeType);
        }
        ArrayList<Uri> uris = new ArrayList<>(items.length);
        ClipData clipData = null;
        String commonKind = null;
        boolean mixedKind = false;
        File batchDir = null;

        for (ShareReady item : items) {
            if (item == null || item.video == null || !item.video.isFile()) continue;
            if (batchDir == null) batchDir = item.video.getParentFile();
            Uri uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".clips", item.video);
            uris.add(uri);
            if (clipData == null) {
                clipData = ClipData.newUri(activity.getContentResolver(), "ClipBeam", uri);
            } else {
                clipData.addItem(new ClipData.Item(uri));
            }
            if (commonKind == null) commonKind = item.kind;
            else if (!commonKind.equals(item.kind)) mixedKind = true;
        }
        if (uris.isEmpty()) return false;
        if (uris.size() == 1) {
            return shareSingle(activity, items[0].video, items[0].mimeType);
        }

        String mime = mixedKind ? "*/*"
                : "image".equals(commonKind) ? "image/*"
                : "audio".equals(commonKind) ? "audio/*"
                : "video/*";
        Intent send = new Intent(Intent.ACTION_SEND_MULTIPLE)
                .setType(mime)
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (clipData != null) send.setClipData(clipData);

        if (batchDir != null) schedulePostShareCleanup(batchDir);
        return launchShareIntent(activity, send, uris);
    }

    private static boolean launchShareIntent(Activity activity, Intent send, List<Uri> uris) {
        if (useDefaultApp(activity)) {
            String targetPkg = getDefaultPackage(activity);
            if (!TextUtils.isEmpty(targetPkg)) {
                try {
                    for (Uri uri : uris) {
                        activity.grantUriPermission(targetPkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    }
                    activity.startActivity(new Intent(send).setPackage(targetPkg));
                    activity.overridePendingTransition(0, 0);
                    return true;
                } catch (ActivityNotFoundException | SecurityException ignored) {
                    // Fall back to Android share sheet if unavailable.
                }
            }
        }
        activity.startActivity(Intent.createChooser(send, "Share media"));
        return true;
    }

    static boolean copyIfClipboardSupported(Context ctx, File file, String mimeType) {
        if (file == null || !file.isFile() || !isClipboardSupportedMime(mimeType)) return false;
        ClipboardManager clipboard = ctx.getSystemService(ClipboardManager.class);
        if (clipboard == null) return false;
        Uri uri = FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".clips", file);
        clipboard.setPrimaryClip(ClipData.newUri(ctx.getContentResolver(), "ClipBeam", uri));
        return true;
    }

    private static boolean isClipboardSupportedMime(String mimeType) {
        return "image/png".equals(mimeType)
                || "image/jpeg".equals(mimeType)
                || "image/gif".equals(mimeType)
                || "image/webp".equals(mimeType);
    }

    static void schedulePostShareCleanup(File batchDir) {
        if (batchDir == null) return;
        // Cards can be opened asynchronously, even after a second incoming share.
        if (new File(batchDir, XCard.FILE_NAME).isFile()) {
            batchDir.setLastModified(System.currentTimeMillis());
            CLEANUP.schedule(() -> {
                if (System.currentTimeMillis() - batchDir.lastModified() >= MAX_AGE) erase(batchDir);
            }, MAX_AGE, TimeUnit.MILLISECONDS);
            return;
        }
        ScheduledFuture<?> prev = pendingCleanup;
        if (prev != null) prev.cancel(false);
        pendingCleanup = CLEANUP.schedule(() -> {
            erase(batchDir);
            Log.i(TAG, "Cleaned temporary media after sharing: " + batchDir.getName());
        }, POST_SHARE_CLEANUP_MS, TimeUnit.MILLISECONDS);
    }

    static Bitmap extractThumb(File file, String kind) {
        if (file == null || !file.isFile()) return null;
        if ("image".equals(kind)) {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
            int maxDim = Math.max(bounds.outWidth, bounds.outHeight);
            BitmapFactory.Options decode = new BitmapFactory.Options();
            decode.inSampleSize = maxDim > 256 ? Math.max(1, maxDim / 256) : 1;
            return BitmapFactory.decodeFile(file.getAbsolutePath(), decode);
        }
        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
        try {
            mmr.setDataSource(file.getAbsolutePath());
            if ("audio".equals(kind)) {
                byte[] art = mmr.getEmbeddedPicture();
                return art != null ? BitmapFactory.decodeByteArray(art, 0, art.length) : null;
            }
            return mmr.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
        } catch (RuntimeException ignored) {
            return null;
        } finally {
            try { mmr.release(); } catch (IOException ignored) {}
        }
    }

    static File[] clips(File batch) {
        File[] files = batch.listFiles(file -> file.isFile()
                && file.getName().matches("clip-[0-9]+\\.(?:mp4|webm|mov|m4a|mp3|ogg|opus|wav|gif|jpe?g|png|webp|avif)")
                && file.length() > 0 && file.length() <= MAX_BYTES);
        if (files == null) return new File[0];
        Arrays.sort(files, Comparator.comparing(File::getName));
        return files;
    }

    static void cleanDirectory(File dir) {
        File[] children = dir.listFiles();
        if (children != null) for (File c : children) erase(c);
    }

    static void pruneExcept(File cacheDir, File keep) {
        File[] batches = cacheDir.listFiles();
        if (batches == null) return;
        long expireBefore = System.currentTimeMillis() - MAX_AGE;
        for (File file : batches) {
            if (keep != null && keep.equals(file)) continue;
            if (file.lastModified() < expireBefore) erase(file);
        }
    }

    static void deleteAllExcept(File cacheDir, File keep) {
        File[] batches = cacheDir.listFiles();
        if (batches == null) return;
        for (File file : batches) {
            if (keep != null && keep.equals(file)) continue;
            if (new File(file, XCard.FILE_NAME).isFile()
                    && System.currentTimeMillis() - file.lastModified() < MAX_AGE) continue;
            erase(file);
        }
    }

    static void erase(File file) {
        if (file == null || !file.exists()) return;
        File[] children = file.listFiles();
        if (children != null) for (File child : children) erase(child);
        file.delete();
    }

    /** Quietly checks GitHub Releases for a newer ClipBeam APK (cached for 6 hours). */
    static UpdateInfo checkLatestRelease(Context ctx) {
        String current = currentVersionName(ctx);
        SharedPreferences p = prefs(ctx);
        long now = System.currentTimeMillis();
        long lastChecked = p.getLong(KEY_UPDATE_CHECKED_AT, 0L);
        if (now - lastChecked < UPDATE_CHECK_INTERVAL_MS) {
            String cachedTag = p.getString(KEY_UPDATE_TAG, null);
            String cachedUrl = p.getString(KEY_UPDATE_URL, null);
            if (cachedTag != null && cachedUrl != null && isNewerVersion(cachedTag, current)) {
                return new UpdateInfo(cachedTag, cachedUrl);
            }
            return null;
        }
        try {
            HttpURLConnection conn = ClipSource.open(
                    URI.create("https://api.github.com/repos/SuryaNarayanaa/ClipBeam/releases/latest"), 5000, 7000);
            conn.setRequestProperty("User-Agent", "ClipBeam/" + current);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            int status = conn.getResponseCode();
            if (status != 200) {
                ClipSource.drainQuietly(conn);
                return null;
            }
            String body;
            try (InputStream in = ClipSource.decodedStream(conn)) {
                ByteArrayOutputStream out = new ByteArrayOutputStream(8192);
                byte[] buf = new byte[4096];
                int n;
                while (out.size() < 256 * 1024 && (n = in.read(buf)) != -1) out.write(buf, 0, n);
                body = new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
            Map<String, Object> root = MiniJson.asMap(MiniJson.parse(body));
            if (root == null) return null;
            String tag = MiniJson.asString(root.get("tag_name"));
            String apkUrl = null;
            List<Object> assets = MiniJson.asList(root.get("assets"));
            if (assets != null) {
                for (Object a : assets) {
                    Map<String, Object> asset = MiniJson.asMap(a);
                    if (asset == null) continue;
                    String name = MiniJson.asString(asset.get("name"));
                    String dl = MiniJson.asString(asset.get("browser_download_url"));
                    if (name != null && name.endsWith(".apk") && dl != null && dl.startsWith("https://github.com/")) {
                        apkUrl = dl;
                        break;
                    }
                }
            }
            if (apkUrl == null) apkUrl = MiniJson.asString(root.get("html_url"));
            p.edit()
                    .putLong(KEY_UPDATE_CHECKED_AT, now)
                    .putString(KEY_UPDATE_TAG, tag)
                    .putString(KEY_UPDATE_URL, apkUrl)
                    .apply();
            if (tag != null && apkUrl != null && isNewerVersion(tag, current)) {
                return new UpdateInfo(tag, apkUrl);
            }
        } catch (Exception ignored) {
            // Best-effort silent check only.
        }
        return null;
    }

    static String currentVersionName(Context ctx) {
        try {
            return ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException ignored) {
            return "0.0.0";
        }
    }

    static boolean isNewerVersion(String remoteTag, String currentVersion) {
        int[] r = parseSemver(remoteTag);
        int[] c = parseSemver(currentVersion);
        for (int i = 0; i < 3; i++) {
            if (r[i] != c[i]) return r[i] > c[i];
        }
        return false;
    }

    private static int[] parseSemver(String raw) {
        int[] out = new int[]{0, 0, 0};
        if (raw == null) return out;
        String clean = raw.replaceFirst("^[^0-9]*", "");
        String[] parts = clean.split("[^0-9]+");
        for (int i = 0; i < Math.min(3, parts.length); i++) {
            if (!parts[i].isEmpty()) {
                try { out[i] = Integer.parseInt(parts[i]); } catch (NumberFormatException ignored) {}
            }
        }
        return out;
    }
}
