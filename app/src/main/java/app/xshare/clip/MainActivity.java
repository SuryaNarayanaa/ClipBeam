package app.xshare.clip;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import androidx.core.content.FileProvider;
import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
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
import java.util.concurrent.atomic.AtomicLong;

public final class MainActivity extends Activity {
    private static final String TAG = "ClipBeam";
    private static final long MAX_AGE = 2 * 60 * 1000L;
    private static final long POST_SHARE_CLEANUP_MS = 90 * 1000L;
    private static final long MAX_BYTES = 64 * 1024 * 1024L;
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
    private static final String PREFS = "clipbeam_prefs";
    private static final String KEY_USE_DEFAULT = "use_default_app";
    private static final String KEY_DEFAULT_PKG = "default_app_pkg";
    private static final String KEY_DEFAULT_LABEL = "default_app_label";
    private static final String KEY_FORMAT = "output_format";
    private static final String[][] FORMAT_OPTIONS = {
            {"auto", "MP4 720p"},
            {"hd", "HD / Best"},
            {"webm", "WebM"},
            {"audio", "Audio"},
            {"gif", "GIF"}
    };

    // Dedicated pools so cleanup or thumbnail decoding never blocks active network/share work.
    private static final ExecutorService NET = Executors.newFixedThreadPool(6, r -> {
        Thread t = new Thread(r, "clipbeam-net");
        t.setDaemon(true);
        return t;
    });
    private static final ExecutorService THUMB = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "clipbeam-thumb");
        t.setPriority(Thread.MIN_PRIORITY);
        t.setDaemon(true);
        return t;
    });
    private static final ScheduledExecutorService CLEANUP = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "clipbeam-cleanup");
        t.setPriority(Thread.MIN_PRIORITY);
        t.setDaemon(true);
        return t;
    });
    private static final AtomicLong JOB_SEQ = new AtomicLong(0);

    // Neutral OLED tonal palette (no blue-slate tint, no neon borders)
    private static final int SURFACE_BG = Color.parseColor("#0D0D0F");
    private static final int SURFACE_LOW = Color.parseColor("#17171A");
    private static final int HAIRLINE = Color.parseColor("#27272C");
    private static final int INK_PRIMARY = Color.parseColor("#F5F5F7");
    private static final int INK_SECONDARY = Color.parseColor("#A1A1AA");
    private static final int INK_MUTED = Color.parseColor("#71717A");
    private static final int CTA_BG = Color.parseColor("#F5F5F7");
    private static final int CTA_INK = Color.parseColor("#0D0D0F");
    private static final int ACCENT_ON = Color.parseColor("#34D399");
    private static final int ACCENT_TRACK = Color.parseColor("#1D3B30");

    private static final class ShareReady {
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

    private static final class ShareTarget {
        final String packageName;
        final String label;
        final Drawable icon;

        ShareTarget(String packageName, String label, Drawable icon) {
            this.packageName = packageName;
            this.label = label;
            this.icon = icon;
        }
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private File cache;
    private SharedPreferences prefs;
    private volatile boolean gone;
    private volatile long activeJobId;
    private volatile File activeBatchDir;
    private volatile ScheduledFuture<?> pendingCleanup;
    private boolean busy;
    private boolean autoSendOnReady;
    private ShareReady[] lastPrepared;

    private EditText url;
    private TextView status;
    private Button prepare;
    private ProgressBar progress;
    private LinearLayout results;
    private final Map<String, TextView> formatChips = new LinkedHashMap<>();
    private Switch defaultToggle;
    private TextView defaultSubtitle;
    private LinearLayout defaultAppRow;
    private ImageView defaultAppIcon;
    private TextView defaultAppName;

    @Override public void onCreate(Bundle state) {
        final long createStartNs = System.nanoTime();
        super.onCreate(state);
        cache = new File(getCacheDir(), "x-clips");
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        initDefaultAppPrefs();

        // Pre-flight share intent BEFORE constructing the View hierarchy so network DNS/TLS
        // overlaps Activity creation and transition animation.
        String earlyCanonical = null;
        boolean earlyInvalidShare = false;
        boolean earlyNetworkStarted = false;
        if (state == null) {
            Intent intent = getIntent();
            if (intent != null && Intent.ACTION_SEND.equals(intent.getAction())) {
                earlyCanonical = PostLink.canonicalize(intent.getCharSequenceExtra(Intent.EXTRA_TEXT));
                if (earlyCanonical != null) {
                    autoSendOnReady = true;
                    busy = true;
                    long jobId = JOB_SEQ.incrementAndGet();
                    activeJobId = jobId;
                    final String postToFetch = earlyCanonical;
                    final String fmtToFetch = selectedFormat();
                    NET.execute(() -> download(postToFetch, fmtToFetch, jobId, createStartNs));
                    earlyNetworkStarted = true;
                } else {
                    earlyInvalidShare = true;
                }
            }
        }

        // Prune any leftover temporary clips from earlier sessions after startup settles.
        final File cacheDir = cache;
        final android.content.Context appCtx = getApplicationContext();
        CLEANUP.schedule(() -> {
            pruneExcept(cacheDir, activeBatchDir);
            ClipDocuments.prune(appCtx);
        }, 2, TimeUnit.SECONDS);

        Window window = getWindow();
        window.setStatusBarColor(SURFACE_BG);
        window.setNavigationBarColor(SURFACE_BG);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(SURFACE_BG);
        scroll.setFitsSystemWindows(true);

        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setPadding(dp(20), dp(28), dp(20), dp(32));
        scroll.addView(screen);

        // Minimal native top bar
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams headerLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        headerLp.bottomMargin = dp(28);
        header.setLayoutParams(headerLp);

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.mipmap.ic_launcher);
        LinearLayout.LayoutParams logoLp = new LinearLayout.LayoutParams(dp(34), dp(34));
        logoLp.rightMargin = dp(12);
        logo.setLayoutParams(logoLp);
        header.addView(logo);

        TextView title = new TextView(this);
        title.setText("ClipBeam");
        title.setTextSize(22);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setLetterSpacing(-0.02f);
        title.setTextColor(INK_PRIMARY);
        header.addView(title);
        screen.addView(header);

        // Pill URL input
        url = new EditText(this);
        url.setHint("Paste a public media link");
        url.setHintTextColor(INK_MUTED);
        url.setTextColor(INK_PRIMARY);
        url.setTextSize(15);
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        url.setSingleLine(true);
        url.setPadding(dp(18), dp(15), dp(18), dp(15));
        url.setBackground(makePill(SURFACE_LOW, 16));
        LinearLayout.LayoutParams urlLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        urlLp.bottomMargin = dp(12);
        url.setLayoutParams(urlLp);
        screen.addView(url);

        // Output format selector row
        HorizontalScrollView formatScroll = new HorizontalScrollView(this);
        formatScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout.LayoutParams fmtScrollLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        fmtScrollLp.bottomMargin = dp(12);
        formatScroll.setLayoutParams(fmtScrollLp);

        LinearLayout formatRow = new LinearLayout(this);
        formatRow.setOrientation(LinearLayout.HORIZONTAL);
        for (String[] opt : FORMAT_OPTIONS) {
            final String fmtKey = opt[0];
            TextView chip = new TextView(this);
            chip.setText(opt[1]);
            chip.setTextSize(13);
            chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            chip.setPadding(dp(14), dp(8), dp(14), dp(8));
            LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            chipLp.rightMargin = dp(8);
            chip.setLayoutParams(chipLp);
            chip.setOnClickListener(v -> {
                if (busy) return;
                prefs.edit().putString(KEY_FORMAT, fmtKey).apply();
                refreshFormatChips();
            });
            formatChips.put(fmtKey, chip);
            formatRow.addView(chip);
        }
        formatScroll.addView(formatRow);
        screen.addView(formatScroll);
        refreshFormatChips();

        // High-contrast monochrome primary pill CTA
        prepare = makePrimaryPill("Prepare media");
        prepare.setOnClickListener(v -> prepare(url.getText().toString(), false));
        screen.addView(prepare);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setMax(100);
        progress.setIndeterminateTintList(ColorStateList.valueOf(INK_PRIMARY));
        progress.setProgressTintList(ColorStateList.valueOf(INK_PRIMARY));
        progress.setVisibility(View.GONE);
        LinearLayout.LayoutParams progLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(3));
        progLp.topMargin = dp(14);
        progress.setLayoutParams(progLp);
        screen.addView(progress);

        status = new TextView(this);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setTextSize(13);
        status.setTextColor(INK_SECONDARY);
        status.setVisibility(View.GONE);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        statusLp.topMargin = dp(10);
        status.setLayoutParams(statusLp);
        screen.addView(status);

        // Results area (appears right under CTA when clip is ready)
        results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams resLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        resLp.topMargin = dp(16);
        results.setLayoutParams(resLp);
        screen.addView(results);

        // Native settings section divider
        View divider = new View(this);
        divider.setBackgroundColor(HAIRLINE);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        divLp.topMargin = dp(24);
        divLp.bottomMargin = dp(16);
        divider.setLayoutParams(divLp);
        screen.addView(divider);

        // Default share app native preference row
        LinearLayout toggleRow = new LinearLayout(this);
        toggleRow.setOrientation(LinearLayout.HORIZONTAL);
        toggleRow.setGravity(Gravity.CENTER_VERTICAL);
        toggleRow.setPadding(dp(2), dp(6), dp(2), dp(6));

        LinearLayout toggleText = new LinearLayout(this);
        toggleText.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams toggleTextLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        toggleTextLp.rightMargin = dp(16);
        toggleText.setLayoutParams(toggleTextLp);

        TextView toggleTitle = new TextView(this);
        toggleTitle.setText("Default share app");
        toggleTitle.setTextSize(15);
        toggleTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        toggleTitle.setTextColor(INK_PRIMARY);
        toggleText.addView(toggleTitle);

        defaultSubtitle = new TextView(this);
        defaultSubtitle.setTextSize(13);
        defaultSubtitle.setTextColor(INK_SECONDARY);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dp(2);
        defaultSubtitle.setLayoutParams(subLp);
        toggleText.addView(defaultSubtitle);
        toggleRow.addView(toggleText);

        defaultToggle = new Switch(this);
        defaultToggle.setThumbTintList(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{ACCENT_ON, Color.parseColor("#D4D4D8")}));
        defaultToggle.setTrackTintList(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{ACCENT_TRACK, Color.parseColor("#3F3F46")}));
        defaultToggle.setChecked(useDefaultApp());
        defaultToggle.setOnCheckedChangeListener((btn, checked) -> {
            prefs.edit().putBoolean(KEY_USE_DEFAULT, checked).apply();
            if (checked && getDefaultPackage() == null) {
                List<ShareTarget> targets = queryShareTargets();
                if (!targets.isEmpty()) {
                    ShareTarget first = targets.get(0);
                    saveDefaultTarget(first.packageName, first.label);
                }
            }
            refreshDefaultAppUi();
            if (lastPrepared != null && !busy) renderResults(lastPrepared);
        });
        toggleRow.addView(defaultToggle);
        screen.addView(toggleRow);

        // Selected app picker row (shown only when toggle is ON)
        defaultAppRow = new LinearLayout(this);
        defaultAppRow.setOrientation(LinearLayout.HORIZONTAL);
        defaultAppRow.setGravity(Gravity.CENTER_VERTICAL);
        defaultAppRow.setPadding(dp(14), dp(12), dp(14), dp(12));
        defaultAppRow.setBackground(makeRipplePill(SURFACE_LOW, 14));
        LinearLayout.LayoutParams appRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        appRowLp.topMargin = dp(10);
        defaultAppRow.setLayoutParams(appRowLp);
        defaultAppRow.setOnClickListener(v -> showDefaultAppPicker());

        defaultAppIcon = new ImageView(this);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(26), dp(26));
        iconLp.rightMargin = dp(12);
        defaultAppIcon.setLayoutParams(iconLp);
        defaultAppRow.addView(defaultAppIcon);

        defaultAppName = new TextView(this);
        defaultAppName.setTextSize(15);
        defaultAppName.setTextColor(INK_PRIMARY);
        defaultAppName.setSingleLine(true);
        defaultAppName.setEllipsize(TextUtils.TruncateAt.END);
        defaultAppName.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        defaultAppRow.addView(defaultAppName);

        TextView chevron = new TextView(this);
        chevron.setText("Change");
        chevron.setTextSize(13);
        chevron.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        chevron.setTextColor(INK_SECONDARY);
        defaultAppRow.addView(chevron);
        screen.addView(defaultAppRow);

        // Quiet privacy footnote
        TextView footnote = new TextView(this);
        footnote.setText("Clips are temporary and deleted automatically right after sharing. Nothing is saved to Downloads or Gallery.");
        footnote.setTextSize(12);
        footnote.setLineSpacing(dp(2), 1f);
        footnote.setTextColor(INK_MUTED);
        LinearLayout.LayoutParams footLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        footLp.topMargin = dp(20);
        footnote.setLayoutParams(footLp);
        screen.addView(footnote);

        refreshDefaultAppUi();
        setContentView(scroll);

        if (earlyCanonical != null) {
            url.setText(earlyCanonical);
            if (earlyNetworkStarted) {
                enterBusyUi("Preparing media…");
            }
        } else if (earlyInvalidShare) {
            showStatus("Share a public link from YouTube, X, TikTok, Instagram, Reddit, Bluesky, Pinterest, Facebook, Vimeo, Twitch, and more.");
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleShareIntent(intent);
    }

    private void initDefaultAppPrefs() {
        if (prefs.contains(KEY_USE_DEFAULT)) return;
        List<ShareTarget> targets = queryShareTargets();
        ShareTarget wa = null;
        for (ShareTarget t : targets) {
            if ("com.whatsapp".equals(t.packageName) || "com.whatsapp.w4b".equals(t.packageName)) {
                wa = t;
                break;
            }
        }
        if (wa != null) {
            prefs.edit()
                    .putBoolean(KEY_USE_DEFAULT, true)
                    .putString(KEY_DEFAULT_PKG, wa.packageName)
                    .putString(KEY_DEFAULT_LABEL, wa.label)
                    .apply();
        } else {
            prefs.edit().putBoolean(KEY_USE_DEFAULT, false).apply();
        }
    }

    private boolean useDefaultApp() { return prefs.getBoolean(KEY_USE_DEFAULT, false); }
    private String selectedFormat() { return FastExtractor.normalizeFormat(prefs.getString(KEY_FORMAT, "auto")); }

    private void refreshFormatChips() {
        String active = selectedFormat();
        for (Map.Entry<String, TextView> e : formatChips.entrySet()) {
            boolean isOn = e.getKey().equals(active);
            TextView tv = e.getValue();
            tv.setTextColor(isOn ? CTA_INK : INK_SECONDARY);
            tv.setBackground(makePill(isOn ? CTA_BG : SURFACE_LOW, 18));
        }
    }
    private String getDefaultPackage() { return prefs.getString(KEY_DEFAULT_PKG, null); }
    private String getDefaultLabel() {
        String label = prefs.getString(KEY_DEFAULT_LABEL, null);
        String pkg = getDefaultPackage();
        return (pkg != null && TextUtils.isEmpty(label)) ? pkg : label;
    }

    private void saveDefaultTarget(String packageName, String label) {
        prefs.edit().putString(KEY_DEFAULT_PKG, packageName).putString(KEY_DEFAULT_LABEL, label).apply();
    }

    private void refreshDefaultAppUi() {
        boolean enabled = useDefaultApp();
        String pkg = getDefaultPackage();
        String label = getDefaultLabel();
        if (enabled && pkg != null) {
            defaultSubtitle.setText("Opens " + label + " directly");
            defaultAppRow.setVisibility(View.VISIBLE);
            defaultAppName.setText(label);
            try {
                defaultAppIcon.setImageDrawable(getPackageManager().getApplicationIcon(pkg));
                defaultAppIcon.setVisibility(View.VISIBLE);
            } catch (PackageManager.NameNotFoundException ignored) {
                defaultAppIcon.setVisibility(View.GONE);
            }
        } else if (enabled) {
            defaultSubtitle.setText("Pick an app below");
            defaultAppRow.setVisibility(View.VISIBLE);
            defaultAppName.setText("Select an app");
            defaultAppIcon.setVisibility(View.GONE);
        } else {
            defaultSubtitle.setText("Off · always ask via Android share sheet");
            defaultAppRow.setVisibility(View.GONE);
        }
    }

    private List<ShareTarget> queryShareTargets() {
        PackageManager pm = getPackageManager();
        Intent probe = new Intent(Intent.ACTION_SEND).setType("video/mp4");
        List<ResolveInfo> resolved = pm.queryIntentActivities(probe, PackageManager.MATCH_DEFAULT_ONLY);
        Map<String, ShareTarget> byPkg = new LinkedHashMap<>();
        for (ResolveInfo info : resolved) {
            if (info.activityInfo == null) continue;
            String pkg = info.activityInfo.packageName;
            if (getPackageName().equals(pkg) || byPkg.containsKey(pkg)) continue;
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

    private void showDefaultAppPicker() {
        List<ShareTarget> targets = queryShareTargets();
        if (targets.isEmpty()) {
            Toast.makeText(this, "No compatible video share apps found.", Toast.LENGTH_SHORT).show();
            return;
        }
        String currentPkg = getDefaultPackage();
        String[] labels = new String[targets.size()];
        int checked = -1;
        for (int i = 0; i < targets.size(); i++) {
            labels[i] = targets.get(i).label;
            if (targets.get(i).packageName.equals(currentPkg)) checked = i;
        }
        new AlertDialog.Builder(this)
                .setTitle("Default share app")
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    ShareTarget picked = targets.get(which);
                    saveDefaultTarget(picked.packageName, picked.label);
                    refreshDefaultAppUi();
                    if (lastPrepared != null && !busy) renderResults(lastPrepared);
                    dialog.dismiss();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void handleShareIntent(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) return;
        String canonical = PostLink.canonicalize(intent.getCharSequenceExtra(Intent.EXTRA_TEXT));
        if (canonical != null) {
            url.setText(canonical);
            prepare(canonical, true);
        } else {
            showStatus("Share a public link from YouTube, X, TikTok, Instagram, Reddit, Bluesky, Pinterest, Facebook, Vimeo, Twitch, and more.");
        }
    }

    private void enterBusyUi(String message) {
        busy = true;
        if (url != null) url.setEnabled(false);
        if (prepare != null) prepare.setEnabled(false);
        if (results != null) results.removeAllViews();
        if (progress != null) {
            progress.setIndeterminate(true);
            progress.setProgress(0);
            progress.setVisibility(View.VISIBLE);
        }
        if (status != null) showStatus(message);
    }

    private void prepare(CharSequence text, boolean autoSend) {
        String post = PostLink.canonicalize(text);
        if (post == null) {
            showStatus("Paste a public link from YouTube, X, TikTok, Instagram, Reddit, Bluesky, Pinterest, Facebook, Vimeo, Twitch, and more.");
            return;
        }
        final long startNs = System.nanoTime();
        long jobId = JOB_SEQ.incrementAndGet();
        activeJobId = jobId;
        autoSendOnReady = autoSend;
        lastPrepared = null;
        final String requestedFormat = selectedFormat();

        enterBusyUi("Preparing media…");
        NET.execute(() -> download(post, requestedFormat, jobId, startNs));
    }

    private void prewarmCdn(String canonicalPost) {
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

    private void download(String post, String requestedFormat, long jobId, long startNs) {
        File batch = new File(cache, "tmp-" + UUID.randomUUID());
        activeBatchDir = batch;
        // Wipe any older temporary clips in the background so storage never accumulates.
        final File cacheDir = cache;
        CLEANUP.execute(() -> deleteAllExcept(cacheDir, batch));
        try {
            prewarmCdn(post);
            URI link = ClipSource.resolve(URI.create(post));
            String host = link.getHost();
            boolean reddit = "www.reddit.com".equals(host) || "v.redd.it".equals(host);
            URI redditManifest = reddit ? ClipSource.redditManifest(link) : null;
            if (!batch.mkdirs()) throw new IOException("Could not create cache directory");

            // Fast native Java path first (zero Python / yt-dlp startup).
            ShareReady[] prepared = tryFastPath(link, redditManifest, requestedFormat, batch, jobId);
            String mode = "fast";

            // Automatic fallback to bundled yt-dlp if native extraction did not succeed.
            if (prepared == null || prepared.length == 0) {
                mode = "ytdlp";
                cleanDirectory(batch);
                updateStatusAsync(jobId, "Preparing media…", -1);
                prepared = runYtDlpFallback(link, reddit, redditManifest, requestedFormat, batch);
            }

            if (gone || activeJobId != jobId) {
                erase(batch);
                return;
            }

            batch.setLastModified(System.currentTimeMillis());
            Log.i(TAG, String.format(Locale.ROOT, "TIMING mode=%s host=%s fmt=%s clips=%d total=%.0fms",
                    mode, host, requestedFormat, prepared.length, msSince(startNs)));
            deliverIfActive(jobId, prepared, batch);
        } catch (Exception | LinkageError error) {
            Log.w(TAG, "Media preparation failed (" + error.getClass().getSimpleName() + ": " + error.getMessage() + ")");
            erase(batch);
            runOnUiThread(() -> {
                if (!gone && activeJobId == jobId) {
                    idle();
                    showStatus("Couldn’t prepare this media. Try a public post or a different link to the same post.");
                }
            });
        }
    }

    private ShareReady[] tryFastPath(URI link, URI redditManifest, String requestedFormat, File batch, long jobId) {
        try {
            long tExtractStart = System.nanoTime();
            List<FastExtractor.MediaItem> items = FastExtractor.extract(link, redditManifest, requestedFormat);
            long tExtractEnd = System.nanoTime();
            if (items.isEmpty()) {
                Log.i(TAG, String.format(Locale.ROOT, "FastExtractor returned empty for %s (%.0fms), falling back",
                        link.getHost(), (tExtractEnd - tExtractStart) / 1e6));
                return null;
            }
            if (gone || activeJobId != jobId) return null;

            long tDlStart = System.nanoTime();
            List<FastDownloader.DownloadedClip> downloaded = FastDownloader.downloadAll(
                    items, batch, MAX_BYTES, NET, (dl, total) -> {
                        int pct = (total > 0) ? (int) Math.min(99, (dl * 100L) / total) : -1;
                        String msg = pct >= 0 ? ("Downloading… " + pct + "%") : "Downloading…";
                        updateStatusAsync(jobId, msg, pct);
                    });
            long tDlEnd = System.nanoTime();
            if (downloaded.isEmpty()) return null;

            long tNormStart = System.nanoTime();
            List<ShareReady> ready = new ArrayList<>(downloaded.size());
            for (FastDownloader.DownloadedClip clip : downloaded) {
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

    private ShareReady[] runYtDlpFallback(
            URI link,
            boolean reddit,
            URI redditManifest,
            String requestedFormat,
            File batch) throws Exception {
        URI source = (reddit && redditManifest != null) ? redditManifest : link;
        String host = link.getHost();
        String platform = PostLink.platformForCanonical(link);
        YoutubeDL engine = YoutubeDL.getInstance();
        engine.init(getApplicationContext());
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

    private void deliverIfActive(long jobId, ShareReady[] prepared, File batch) {
        runOnUiThread(() -> {
            if (!gone && activeJobId == jobId) {
                display(prepared, autoSendOnReady);
            } else {
                CLEANUP.execute(() -> erase(batch));
            }
        });
    }

    private void updateStatusAsync(long jobId, String msg, int percent) {
        runOnUiThread(() -> {
            if (gone || activeJobId != jobId || !busy) return;
            if (status != null) showStatus(msg);
            if (progress != null) {
                if (percent >= 0) {
                    if (progress.isIndeterminate()) progress.setIndeterminate(false);
                    progress.setProgress(percent);
                } else if (!progress.isIndeterminate()) {
                    progress.setIndeterminate(true);
                }
            }
        });
    }

    /** Schedules automatic deletion of the shared temp batch after giving the target app time to ingest it. */
    private void schedulePostShareCleanup(File sharedFile) {
        final File batchDir = sharedFile != null ? sharedFile.getParentFile() : activeBatchDir;
        if (batchDir == null) return;
        ScheduledFuture<?> prev = pendingCleanup;
        if (prev != null) prev.cancel(false);
        pendingCleanup = CLEANUP.schedule(() -> {
            erase(batchDir);
            if (batchDir.equals(activeBatchDir)) {
                activeBatchDir = null;
            }
            Log.i(TAG, "Cleaned temporary clip after sharing: " + batchDir.getName());
        }, POST_SHARE_CLEANUP_MS, TimeUnit.MILLISECONDS);
    }

    private static double msSince(long startNs) {
        return (System.nanoTime() - startNs) / 1_000_000.0;
    }

    private static Bitmap extractThumb(File file, String kind) {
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

    private static File[] clips(File batch) {
        File[] files = batch.listFiles(file -> file.isFile()
                && file.getName().matches("clip-[0-9]+\\.(?:mp4|webm|mov|m4a|mp3|ogg|opus|wav|gif|jpe?g|png|webp|avif)")
                && file.length() > 0 && file.length() <= MAX_BYTES);
        if (files == null) return new File[0];
        Arrays.sort(files, Comparator.comparing(File::getName));
        return files;
    }

    private static void cleanDirectory(File dir) {
        File[] children = dir.listFiles();
        if (children != null) {
            for (File c : children) erase(c);
        }
    }

    private void idle() {
        busy = false;
        if (url != null) url.setEnabled(true);
        if (prepare != null) prepare.setEnabled(true);
        if (progress != null) progress.setVisibility(View.GONE);
    }

    private void showStatus(String msg) {
        if (status == null) return;
        status.setText(msg);
        status.setVisibility(TextUtils.isEmpty(msg) ? View.GONE : View.VISIBLE);
    }

    private void display(ShareReady[] files, boolean shouldAutoSend) {
        autoSendOnReady = false;
        lastPrepared = files;

        // Launch the receiving app / share sheet FIRST before building result card views
        // or decoding thumbnails so zero milliseconds are wasted on the critical path.
        if (shouldAutoSend && files.length == 1 && files[0].video != null) {
            copyIfClipboardSupported(files[0].video, files[0].mimeType);
            share(files[0].video, files[0].mimeType);
        }

        idle();
        showStatus(null);
        renderResults(files);
    }

    private void renderResults(ShareReady[] files) {
        results.removeAllViews();
        String actionTarget = (useDefaultApp() && getDefaultLabel() != null)
                ? "Send to " + getDefaultLabel() : "Share video";

        for (int i = 0; i < files.length; i++) {
            final ShareReady clip = files[i];
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(14), dp(14), dp(14), dp(14));
            card.setBackground(makePill(SURFACE_LOW, 18));
            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            cardLp.bottomMargin = dp(12);
            card.setLayoutParams(cardLp);

            // Preview row with lazy-loaded frame thumbnail + metadata
            LinearLayout metaRow = new LinearLayout(this);
            metaRow.setOrientation(LinearLayout.HORIZONTAL);
            metaRow.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams metaLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            metaLp.bottomMargin = dp(14);
            metaRow.setLayoutParams(metaLp);

            final ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setBackground(makePill(Color.parseColor("#232328"), 10));
            iv.setClipToOutline(true);
            iv.setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(10));
                }
            });
            LinearLayout.LayoutParams ivLp = new LinearLayout.LayoutParams(dp(56), dp(56));
            ivLp.rightMargin = dp(12);
            iv.setLayoutParams(ivLp);
            if (clip.thumb != null) {
                iv.setImageBitmap(clip.thumb);
            } else {
                final File thumbTarget = clip.video != null ? clip.video : clip.original;
                final String thumbKind = clip.kind;
                THUMB.execute(() -> {
                    Bitmap bmp = extractThumb(thumbTarget, thumbKind);
                    if (bmp != null) {
                        clip.thumb = bmp;
                        runOnUiThread(() -> {
                            if (!gone) iv.setImageBitmap(bmp);
                        });
                    }
                });
            }
            metaRow.addView(iv);

            LinearLayout infoCol = new LinearLayout(this);
            infoCol.setOrientation(LinearLayout.VERTICAL);
            TextView readyTitle = new TextView(this);
            readyTitle.setText(files.length == 1 ? "Ready to send" : "Clip " + (i + 1));
            readyTitle.setTextSize(15);
            readyTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            readyTitle.setTextColor(INK_PRIMARY);
            infoCol.addView(readyTitle);

            TextView metaText = new TextView(this);
            metaText.setText(clip.meta);
            metaText.setTextSize(13);
            metaText.setTextColor(INK_SECONDARY);
            infoCol.addView(metaText);
            metaRow.addView(infoCol);
            card.addView(metaRow);

            if (clip.video != null) {
                String btnLabel = (useDefaultApp() && getDefaultLabel() != null)
                        ? "Send " + clip.ext.toUpperCase(Locale.ROOT) + " to " + getDefaultLabel()
                        : "Share " + clip.ext.toUpperCase(Locale.ROOT);
                Button shareBtn = makePrimaryPill(btnLabel);
                shareBtn.setOnClickListener(v -> share(clip.video, clip.mimeType));
                card.addView(shareBtn);
            }

            TextView docLink = new TextView(this);
            docLink.setText("Or attach via document picker");
            docLink.setTextSize(13);
            docLink.setTextColor(INK_SECONDARY);
            docLink.setGravity(Gravity.CENTER_HORIZONTAL);
            docLink.setPadding(dp(8), dp(12), dp(8), dp(2));
            docLink.setOnClickListener(v -> stageForPicker(clip.video != null ? clip.video : clip.original));
            card.addView(docLink);

            results.addView(card);
        }
    }

    private boolean copyIfClipboardSupported(File file, String mimeType) {
        if (file == null || !file.isFile() || !isClipboardSupportedMime(mimeType)) return false;
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        if (clipboard == null) return false;
        Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".clips", file);
        clipboard.setPrimaryClip(ClipData.newUri(getContentResolver(), "ClipBeam", uri));
        return true;
    }

    private static boolean isClipboardSupportedMime(String mimeType) {
        return "image/png".equals(mimeType)
                || "image/jpeg".equals(mimeType)
                || "image/gif".equals(mimeType)
                || "image/webp".equals(mimeType);
    }

    private void share(File file, String mimeType) {
        if (!file.isFile()) {
            showStatus("This temporary media was already cleaned up. Prepare it again.");
            return;
        }
        String safeMime = (mimeType != null && !mimeType.isEmpty()) ? mimeType : "video/mp4";
        Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".clips", file);
        Intent send = new Intent(Intent.ACTION_SEND)
                .setType(safeMime)
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        send.setClipData(ClipData.newUri(getContentResolver(), "ClipBeam", uri));

        schedulePostShareCleanup(file);

        if (useDefaultApp()) {
            String targetPkg = getDefaultPackage();
            if (!TextUtils.isEmpty(targetPkg)) {
                try {
                    grantUriPermission(targetPkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(new Intent(send).setPackage(targetPkg));
                    overridePendingTransition(0, 0);
                    return;
                } catch (ActivityNotFoundException | SecurityException ignored) {
                    // Fall back to system share sheet if unavailable.
                }
            }
        }
        startActivity(Intent.createChooser(send, "Share media"));
    }

    private void stageForPicker(File file) {
        if (busy) return;
        if (file == null || !file.isFile()) {
            showStatus("This temporary clip was already cleaned up. Prepare it again.");
            return;
        }
        busy = true;
        prepare.setEnabled(false);
        progress.setIndeterminate(true);
        progress.setVisibility(View.VISIBLE);
        showStatus("Staging for document picker…");
        CLEANUP.execute(() -> {
            try {
                File staged = ClipDocuments.stage(getApplicationContext(), file);
                runOnUiThread(() -> {
                    if (gone) return;
                    idle();
                    showStatus("Staged " + staged.getName() + " under ClipBeam.");
                    new AlertDialog.Builder(this)
                            .setTitle("Ready in Document Picker")
                            .setMessage("In WhatsApp, tap Attach → Document → Browse documents, open the side menu, select ClipBeam, and choose " + staged.getName() + ".")
                            .setNegativeButton("Close", null)
                            .setPositiveButton("Open WhatsApp", (d, w) -> openWhatsApp()).show();
                });
            } catch (IOException | RuntimeException error) {
                runOnUiThread(() -> {
                    if (gone) return;
                    idle();
                    showStatus("Couldn’t stage the document. Prepare the clip again.");
                });
            }
        });
    }

    private void openWhatsApp() {
        Intent launch = getPackageManager().getLaunchIntentForPackage("com.whatsapp");
        if (launch == null) launch = getPackageManager().getLaunchIntentForPackage("com.whatsapp.w4b");
        if (launch != null) {
            try { startActivity(launch); return; } catch (ActivityNotFoundException ignored) {}
        }
        Toast.makeText(this, "Open WhatsApp from your home screen.", Toast.LENGTH_SHORT).show();
    }

    private Button makePrimaryPill(String text) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setAllCaps(false);
        btn.setTextSize(15);
        btn.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        btn.setTextColor(CTA_INK);
        btn.setPadding(dp(20), dp(14), dp(20), dp(14));
        btn.setMinHeight(dp(50));
        btn.setStateListAnimator(null);
        btn.setBackground(makeRipplePill(CTA_BG, 25));
        return btn;
    }

    private Drawable makePill(int fill, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private Drawable makeRipplePill(int fill, int radiusDp) {
        int ripple = (fill == CTA_BG) ? Color.parseColor("#22000000") : Color.parseColor("#22FFFFFF");
        return new RippleDrawable(ColorStateList.valueOf(ripple), makePill(fill, radiusDp), null);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static void pruneExcept(File cacheDir, File keep) {
        File[] batches = cacheDir.listFiles();
        if (batches == null) return;
        long expireBefore = System.currentTimeMillis() - MAX_AGE;
        for (File file : batches) {
            if (keep != null && keep.equals(file)) continue;
            if (file.lastModified() < expireBefore) erase(file);
        }
    }

    private static void deleteAllExcept(File cacheDir, File keep) {
        File[] batches = cacheDir.listFiles();
        if (batches == null) return;
        for (File file : batches) {
            if (keep != null && keep.equals(file)) continue;
            erase(file);
        }
    }

    private static void erase(File file) {
        if (file == null || !file.exists()) return;
        File[] children = file.listFiles();
        if (children != null) for (File child : children) erase(child);
        file.delete();
    }

    @Override protected void onDestroy() {
        gone = true;
        mainHandler.removeCallbacksAndMessages(null);
        // If user closed ClipBeam without sharing, delete any unshared temp batch immediately.
        if (isFinishing() && pendingCleanup == null && activeBatchDir != null) {
            final File dir = activeBatchDir;
            activeBatchDir = null;
            CLEANUP.execute(() -> erase(dir));
        }
        super.onDestroy();
    }
}
