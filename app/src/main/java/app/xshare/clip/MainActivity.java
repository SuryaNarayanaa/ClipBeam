package app.xshare.clip;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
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
import java.io.File;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

public final class MainActivity extends Activity {
    private static final String KEY_AUTO_CLIPBOARD = "auto_clipboard_beam";

    private static final String[][] FORMAT_OPTIONS = {
            {"auto", "MP4 720p"},
            {"hd", "HD / Best"},
            {"webm", "WebM"},
            {"audio", "Audio"},
            {"gif", "GIF"}
    };

    private static final AtomicLong JOB_SEQ = new AtomicLong(0);

    // Neutral OLED tonal palette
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

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private volatile boolean gone;
    private volatile long activeJobId;
    private volatile AtomicBoolean activeCancel = new AtomicBoolean(false);
    private volatile File activeBatchDir;
    private volatile boolean sharedActiveBatch;
    private boolean busy;
    private boolean autoSendOnReady;
    private BeamEngine.ShareReady[] lastPrepared;
    private String lastAutoClipboardUrl;

    private EditText url;
    private TextView pastePill;
    private TextView status;
    private Button prepare;
    private ProgressBar progress;
    private LinearLayout results;
    private LinearLayout updateBanner;
    private TextView updateBannerText;
    private final Map<String, TextView> formatChips = new LinkedHashMap<>();
    private Switch defaultToggle;
    private Switch clipboardToggle;
    private TextView defaultSubtitle;
    private LinearLayout defaultAppRow;
    private ImageView defaultAppIcon;
    private TextView defaultAppName;

    @Override public void onCreate(Bundle state) {
        final long createStartNs = System.nanoTime();
        super.onCreate(state);
        prefs = BeamEngine.prefs(this);
        BeamEngine.initDefaultAppPrefs(this);

        // Pre-flight share / process-text intent BEFORE constructing views so DNS/TLS overlaps Activity creation.
        String earlyCanonical = null;
        boolean earlyInvalidShare = false;
        boolean earlyNetworkStarted = false;
        if (state == null) {
            Intent intent = getIntent();
            if (isIncomingShareIntent(intent)) {
                earlyCanonical = BeamEngine.extractLinkFromIntent(intent);
                if (earlyCanonical != null) {
                    lastAutoClipboardUrl = earlyCanonical;
                    autoSendOnReady = true;
                    busy = true;
                    long jobId = JOB_SEQ.incrementAndGet();
                    activeJobId = jobId;
                    AtomicBoolean cancelToken = new AtomicBoolean(false);
                    activeCancel = cancelToken;
                    final String postToFetch = earlyCanonical;
                    final String fmtToFetch = BeamEngine.selectedFormat(this);
                    final android.content.Context ctx = getApplicationContext();
                    BeamEngine.NET.execute(() -> runPreparationJob(ctx, postToFetch, fmtToFetch, jobId, createStartNs, cancelToken));
                    earlyNetworkStarted = true;
                } else {
                    earlyInvalidShare = true;
                }
            }
        }

        // Prune any leftover temporary clips from earlier sessions after startup settles.
        final File cacheDir = BeamEngine.cacheDir(this);
        final android.content.Context appCtx = getApplicationContext();
        BeamEngine.CLEANUP.schedule(() -> {
            BeamEngine.pruneExcept(cacheDir, activeBatchDir);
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
        screen.setPadding(dp(20), dp(24), dp(20), dp(32));
        scroll.addView(screen);

        // Minimal native top bar
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams headerLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        headerLp.bottomMargin = dp(20);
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

        // Quiet one-tap self-update banner (visible only when a newer GitHub release exists)
        updateBanner = new LinearLayout(this);
        updateBanner.setOrientation(LinearLayout.HORIZONTAL);
        updateBanner.setGravity(Gravity.CENTER_VERTICAL);
        updateBanner.setPadding(dp(14), dp(10), dp(14), dp(10));
        updateBanner.setBackground(makeRipplePill(ACCENT_TRACK, 14));
        updateBanner.setVisibility(View.GONE);
        LinearLayout.LayoutParams updLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        updLp.bottomMargin = dp(14);
        updateBanner.setLayoutParams(updLp);

        updateBannerText = new TextView(this);
        updateBannerText.setTextSize(13);
        updateBannerText.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        updateBannerText.setTextColor(ACCENT_ON);
        updateBannerText.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        updateBanner.addView(updateBannerText);

        TextView updAction = new TextView(this);
        updAction.setText("Download →");
        updAction.setTextSize(13);
        updAction.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        updAction.setTextColor(INK_PRIMARY);
        updateBanner.addView(updAction);
        screen.addView(updateBanner);

        // Pill URL input row with inline 1-tap Paste button
        LinearLayout urlBox = new LinearLayout(this);
        urlBox.setOrientation(LinearLayout.HORIZONTAL);
        urlBox.setGravity(Gravity.CENTER_VERTICAL);
        urlBox.setBackground(makePill(SURFACE_LOW, 16));
        urlBox.setPadding(dp(16), dp(4), dp(8), dp(4));
        LinearLayout.LayoutParams urlBoxLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        urlBoxLp.bottomMargin = dp(12);
        urlBox.setLayoutParams(urlBoxLp);

        url = new EditText(this);
        url.setHint("Paste a public media link");
        url.setHintTextColor(INK_MUTED);
        url.setTextColor(INK_PRIMARY);
        url.setTextSize(15);
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        url.setSingleLine(true);
        url.setBackground(null);
        url.setPadding(0, dp(11), dp(8), dp(11));
        url.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        urlBox.addView(url);

        pastePill = new TextView(this);
        pastePill.setText("Paste");
        pastePill.setTextSize(13);
        pastePill.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        pastePill.setTextColor(INK_PRIMARY);
        pastePill.setPadding(dp(12), dp(8), dp(12), dp(8));
        pastePill.setBackground(makeRipplePill(Color.parseColor("#242429"), 12));
        pastePill.setOnClickListener(v -> pasteAndPrepare());
        urlBox.addView(pastePill);
        screen.addView(urlBox);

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
                prefs.edit().putString(BeamEngine.KEY_FORMAT, fmtKey).apply();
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

        // Default share app preference row
        LinearLayout toggleRow = makeSwitchRow(
                "Default share app",
                null,
                BeamEngine.useDefaultApp(this),
                (btn, checked) -> {
                    prefs.edit().putBoolean(BeamEngine.KEY_USE_DEFAULT, checked).apply();
                    if (checked && BeamEngine.getDefaultPackage(this) == null) {
                        List<BeamEngine.ShareTarget> targets = BeamEngine.queryShareTargets(this);
                        if (!targets.isEmpty()) {
                            BeamEngine.ShareTarget first = targets.get(0);
                            saveDefaultTarget(first.packageName, first.label);
                        }
                    }
                    refreshDefaultAppUi();
                    if (lastPrepared != null && !busy) renderResults(lastPrepared);
                });
        defaultSubtitle = (TextView) ((LinearLayout) toggleRow.getChildAt(0)).getChildAt(1);
        defaultToggle = (Switch) toggleRow.getChildAt(1);
        screen.addView(toggleRow);

        // Selected app picker row
        defaultAppRow = new LinearLayout(this);
        defaultAppRow.setOrientation(LinearLayout.HORIZONTAL);
        defaultAppRow.setGravity(Gravity.CENTER_VERTICAL);
        defaultAppRow.setPadding(dp(14), dp(12), dp(14), dp(12));
        defaultAppRow.setBackground(makeRipplePill(SURFACE_LOW, 14));
        LinearLayout.LayoutParams appRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        appRowLp.topMargin = dp(10);
        appRowLp.bottomMargin = dp(12);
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

        // Auto-beam copied links preference row
        LinearLayout clipRow = makeSwitchRow(
                "Auto-beam copied links",
                "Starts preparing automatically when you open ClipBeam with a link on your clipboard",
                autoClipboardEnabled(),
                (btn, checked) -> prefs.edit().putBoolean(KEY_AUTO_CLIPBOARD, checked).apply());
        clipboardToggle = (Switch) clipRow.getChildAt(1);
        screen.addView(clipRow);

        // Quiet privacy footnote
        TextView footnote = new TextView(this);
        footnote.setText("Tip: Share from any app—or highlight any link and tap ClipBeam—for instant handoff. Temporary files are deleted right after sharing.");
        footnote.setTextSize(12);
        footnote.setLineSpacing(dp(2), 1f);
        footnote.setTextColor(INK_MUTED);
        LinearLayout.LayoutParams footLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        footLp.topMargin = dp(18);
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
        checkForUpdatesAsync();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleShareIntent(intent);
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && !busy && autoClipboardEnabled()) {
            maybeAutoBeamClipboard();
        }
    }

    private static boolean isIncomingShareIntent(Intent intent) {
        if (intent == null) return false;
        String action = intent.getAction();
        return Intent.ACTION_SEND.equals(action) || Intent.ACTION_PROCESS_TEXT.equals(action);
    }

    private void handleShareIntent(Intent intent) {
        if (!isIncomingShareIntent(intent)) return;
        String shared = BeamEngine.extractLinkFromIntent(intent);
        if (shared != null) {
            url.setText(shared);
            lastAutoClipboardUrl = shared;
            prepare(shared, true);
        } else {
            showStatus("Share a public link from YouTube, X, TikTok, Instagram, Reddit, Bluesky, Pinterest, Facebook, Vimeo, Twitch, and more.");
        }
    }

    private boolean autoClipboardEnabled() {
        return prefs.getBoolean(KEY_AUTO_CLIPBOARD, true);
    }

    private String readSupportedClipboardUrl() {
        ClipboardManager cm = getSystemService(ClipboardManager.class);
        if (cm == null || !cm.hasPrimaryClip()) return null;
        ClipData clip = cm.getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) return null;
        CharSequence text = clip.getItemAt(0).coerceToText(this);
        return PostLink.canonicalize(text);
    }

    private void maybeAutoBeamClipboard() {
        String copied = readSupportedClipboardUrl();
        if (copied == null || copied.equals(lastAutoClipboardUrl)) return;
        lastAutoClipboardUrl = copied;
        url.setText(copied);
        prepare(copied, false);
    }

    private void pasteAndPrepare() {
        if (busy) return;
        String copied = readSupportedClipboardUrl();
        if (copied != null) {
            lastAutoClipboardUrl = copied;
            url.setText(copied);
            prepare(copied, false);
            return;
        }
        ClipboardManager cm = getSystemService(ClipboardManager.class);
        if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null && cm.getPrimaryClip().getItemCount() > 0) {
            CharSequence raw = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
            if (!TextUtils.isEmpty(raw)) {
                url.setText(raw);
                showStatus("No supported public media link found in clipboard.");
                return;
            }
        }
        Toast.makeText(this, "Clipboard is empty.", Toast.LENGTH_SHORT).show();
    }

    private void checkForUpdatesAsync() {
        final android.content.Context appCtx = getApplicationContext();
        BeamEngine.NET.execute(() -> {
            BeamEngine.UpdateInfo info = BeamEngine.checkLatestRelease(appCtx);
            if (info == null) return;
            runOnUiThread(() -> {
                if (gone) return;
                updateBannerText.setText("Update " + info.tag + " available");
                updateBanner.setOnClickListener(v -> {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(info.apkUrl)));
                    } catch (ActivityNotFoundException ignored) {}
                });
                updateBanner.setVisibility(View.VISIBLE);
            });
        });
    }

    private LinearLayout makeSwitchRow(
            String titleText,
            String subtitleText,
            boolean initialChecked,
            android.widget.CompoundButton.OnCheckedChangeListener listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(2), dp(6), dp(2), dp(6));

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        textLp.rightMargin = dp(16);
        textCol.setLayoutParams(textLp);

        TextView t = new TextView(this);
        t.setText(titleText);
        t.setTextSize(15);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setTextColor(INK_PRIMARY);
        textCol.addView(t);

        TextView sub = new TextView(this);
        if (subtitleText != null) sub.setText(subtitleText);
        sub.setTextSize(13);
        sub.setTextColor(INK_SECONDARY);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dp(2);
        sub.setLayoutParams(subLp);
        textCol.addView(sub);
        row.addView(textCol);

        Switch sw = new Switch(this);
        sw.setThumbTintList(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{ACCENT_ON, Color.parseColor("#D4D4D8")}));
        sw.setTrackTintList(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{ACCENT_TRACK, Color.parseColor("#3F3F46")}));
        sw.setChecked(initialChecked);
        sw.setOnCheckedChangeListener(listener);
        row.addView(sw);
        return row;
    }

    private void refreshFormatChips() {
        String active = BeamEngine.selectedFormat(this);
        for (Map.Entry<String, TextView> e : formatChips.entrySet()) {
            boolean isOn = e.getKey().equals(active);
            TextView tv = e.getValue();
            tv.setTextColor(isOn ? CTA_INK : INK_SECONDARY);
            tv.setBackground(makePill(isOn ? CTA_BG : SURFACE_LOW, 18));
        }
    }

    private void saveDefaultTarget(String packageName, String label) {
        prefs.edit().putString(BeamEngine.KEY_DEFAULT_PKG, packageName)
                .putString(BeamEngine.KEY_DEFAULT_LABEL, label).apply();
    }

    private void refreshDefaultAppUi() {
        boolean enabled = BeamEngine.useDefaultApp(this);
        String pkg = BeamEngine.getDefaultPackage(this);
        String label = BeamEngine.getDefaultLabel(this);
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

    private void showDefaultAppPicker() {
        List<BeamEngine.ShareTarget> targets = BeamEngine.queryShareTargets(this);
        if (targets.isEmpty()) {
            Toast.makeText(this, "No compatible media share apps found.", Toast.LENGTH_SHORT).show();
            return;
        }
        String currentPkg = BeamEngine.getDefaultPackage(this);
        String[] labels = new String[targets.size()];
        int checked = -1;
        for (int i = 0; i < targets.size(); i++) {
            labels[i] = targets.get(i).label;
            if (targets.get(i).packageName.equals(currentPkg)) checked = i;
        }
        new AlertDialog.Builder(this)
                .setTitle("Default share app")
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    BeamEngine.ShareTarget picked = targets.get(which);
                    saveDefaultTarget(picked.packageName, picked.label);
                    refreshDefaultAppUi();
                    if (lastPrepared != null && !busy) renderResults(lastPrepared);
                    dialog.dismiss();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void enterBusyUi(String message) {
        busy = true;
        if (url != null) url.setEnabled(false);
        if (pastePill != null) pastePill.setEnabled(false);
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
        activeCancel.set(true);
        final AtomicBoolean cancelToken = new AtomicBoolean(false);
        activeCancel = cancelToken;
        autoSendOnReady = autoSend;
        lastPrepared = null;
        activeBatchDir = null;
        sharedActiveBatch = false;
        final String requestedFormat = BeamEngine.selectedFormat(this);
        final android.content.Context appCtx = getApplicationContext();

        enterBusyUi("Preparing media…");
        BeamEngine.NET.execute(() -> runPreparationJob(appCtx, post, requestedFormat, jobId, startNs, cancelToken));
    }

    private void runPreparationJob(
            android.content.Context appCtx,
            String post,
            String requestedFormat,
            long jobId,
            long startNs,
            AtomicBoolean cancelToken) {
        try {
            BeamEngine.PreparedResult res = BeamEngine.prepareMedia(
                    appCtx, post, requestedFormat, startNs, cancelToken,
                    (msg, pct) -> updateStatusAsync(jobId, msg, pct));
            runOnUiThread(() -> {
                if (!gone && activeJobId == jobId) {
                    activeBatchDir = res.batchDir;
                    display(res.clips, autoSendOnReady);
                } else {
                    BeamEngine.CLEANUP.execute(() -> BeamEngine.erase(res.batchDir));
                }
            });
        } catch (Exception | LinkageError error) {
            runOnUiThread(() -> {
                if (!gone && activeJobId == jobId) {
                    idle();
                    showStatus("x".equals(PostLink.platformForCanonical(java.net.URI.create(post)))
                            ? "Couldn’t prepare this X post. It may be deleted, protected, unavailable, or too long for one image."
                            : "Couldn’t prepare this media. Try a public post or a different link to the same post.");
                }
            });
        }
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

    private void idle() {
        busy = false;
        if (url != null) url.setEnabled(true);
        if (pastePill != null) pastePill.setEnabled(true);
        if (prepare != null) prepare.setEnabled(true);
        if (progress != null) progress.setVisibility(View.GONE);
    }

    private void showStatus(String msg) {
        if (status == null) return;
        status.setText(msg);
        status.setVisibility(TextUtils.isEmpty(msg) ? View.GONE : View.VISIBLE);
    }

    private void display(BeamEngine.ShareReady[] files, boolean shouldAutoSend) {
        autoSendOnReady = false;
        lastPrepared = files;

        if (shouldAutoSend && files.length > 0) {
            sharedActiveBatch = BeamEngine.shareAll(this, files);
        }

        idle();
        showStatus(null);
        renderResults(files);
    }

    private void renderResults(BeamEngine.ShareReady[] files) {
        results.removeAllViews();

        // One-tap multi-item send button for carousels / galleries (2-4 items)
        if (files.length > 1) {
            String allLabel = (BeamEngine.useDefaultApp(this) && BeamEngine.getDefaultLabel(this) != null)
                    ? "Send all " + files.length + " to " + BeamEngine.getDefaultLabel(this)
                    : "Share all " + files.length + " items";
            Button allBtn = makePrimaryPill(allLabel);
            LinearLayout.LayoutParams allLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            allLp.bottomMargin = dp(14);
            allBtn.setLayoutParams(allLp);
            allBtn.setOnClickListener(v -> {
                if (!BeamEngine.shareAll(this, files)) {
                    showStatus("This temporary media was already cleaned up. Prepare it again.");
                } else {
                    sharedActiveBatch = true;
                }
            });
            results.addView(allBtn);
        }

        for (int i = 0; i < files.length; i++) {
            final BeamEngine.ShareReady clip = files[i];
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(14), dp(14), dp(14), dp(14));
            card.setBackground(makePill(SURFACE_LOW, 18));
            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            cardLp.bottomMargin = dp(12);
            card.setLayoutParams(cardLp);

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
                BeamEngine.THUMB.execute(() -> {
                    Bitmap bmp = BeamEngine.extractThumb(thumbTarget, thumbKind);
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
            readyTitle.setText(files.length == 1 ? "Ready to send" : "Item " + (i + 1));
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
                String btnLabel = (BeamEngine.useDefaultApp(this) && BeamEngine.getDefaultLabel(this) != null)
                        ? "Send " + clip.ext.toUpperCase(Locale.ROOT) + " to " + BeamEngine.getDefaultLabel(this)
                        : "Share " + clip.ext.toUpperCase(Locale.ROOT);
                Button shareBtn = makePrimaryPill(btnLabel);
                shareBtn.setOnClickListener(v -> {
                    if (!BeamEngine.shareSingle(this, clip.video, clip.mimeType)) {
                        showStatus("This temporary media was already cleaned up. Prepare it again.");
                    } else {
                        sharedActiveBatch = true;
                    }
                });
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

    private void stageForPicker(File file) {
        if (busy) return;
        if (file == null || !file.isFile()) {
            showStatus("This temporary media was already cleaned up. Prepare it again.");
            return;
        }
        busy = true;
        prepare.setEnabled(false);
        progress.setIndeterminate(true);
        progress.setVisibility(View.VISIBLE);
        showStatus("Staging for document picker…");
        BeamEngine.CLEANUP.execute(() -> {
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
                    showStatus("Couldn’t stage the document. Prepare the media again.");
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

    @Override protected void onDestroy() {
        gone = true;
        activeCancel.set(true);
        mainHandler.removeCallbacksAndMessages(null);
        if (isFinishing() && !sharedActiveBatch && activeBatchDir != null) {
            final File dir = activeBatchDir;
            activeBatchDir = null;
            BeamEngine.CLEANUP.execute(() -> BeamEngine.erase(dir));
        }
        super.onDestroy();
    }
}
