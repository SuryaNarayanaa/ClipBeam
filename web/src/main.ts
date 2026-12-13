import {
  canonicalize,
  normalizeFormatPreference,
  type FormatPreference,
  type Platform,
} from '../lib/postlink';
import type { MediaKind } from '../lib/extractor';
import { repairMp4Ctts } from './mp4Repair';

interface ExtractedClip {
  kind: MediaKind;
  videoUrl: string;
  audioUrl: string | null;
  platform: Platform;
  mimeType: string;
  ext: string;
  isHls?: boolean;
  width?: number;
  height?: number;
}

interface ExtractResponse {
  platform: Platform;
  canonicalUrl: string;
  clips: ExtractedClip[];
  extractMs: number;
  error?: string;
}

interface ReadyClip {
  kind: MediaKind;
  file: File;
  objectUrl: string;
  platform: Platform;
  mimeType: string;
  ext: string;
  width?: number;
  height?: number;
  elapsedMs: number;
}

const FORMAT_STORAGE_KEY = 'clipbeam_format';
const AUTO_DL_STORAGE_KEY = 'clipbeam_auto_dl';

const toolCard = document.getElementById('app') as HTMLDivElement;
const form = document.getElementById('clip-form') as HTMLFormElement;
const urlInput = document.getElementById('url-input') as HTMLInputElement;
const pasteBtn = document.getElementById('paste-btn') as HTMLButtonElement;
const prepareBtn = document.getElementById('prepare-btn') as HTMLButtonElement;
const formatBtns = Array.from(document.querySelectorAll<HTMLButtonElement>('[data-format]'));
const autoDlBtn = document.getElementById('auto-dl-btn') as HTMLButtonElement | null;
const bookmarkletLink = document.getElementById('bookmarklet-link') as HTMLAnchorElement | null;
const progressWrap = document.getElementById('progress-wrap') as HTMLDivElement;
const progressBar = document.getElementById('progress-bar') as HTMLDivElement;
const statusText = document.getElementById('status-text') as HTMLSpanElement;
const cancelBtn = document.getElementById('cancel-btn') as HTMLButtonElement;
const errorBox = document.getElementById('error-box') as HTMLParagraphElement;
const resultsEl = document.getElementById('results') as HTMLDivElement;

let activeController: AbortController | null = null;
let activeObjectUrls: string[] = [];
let selectedFormat: FormatPreference = loadInitialFormat();
let autoDownload = loadAutoDownload();

function loadAutoDownload(): boolean {
  try {
    return localStorage.getItem(AUTO_DL_STORAGE_KEY) === '1';
  } catch {
    return false;
  }
}

function setAutoDownload(enabled: boolean) {
  autoDownload = enabled;
  try {
    localStorage.setItem(AUTO_DL_STORAGE_KEY, enabled ? '1' : '0');
  } catch {
    // ignore
  }
  if (autoDlBtn) {
    autoDlBtn.classList.toggle('active', enabled);
    autoDlBtn.setAttribute('aria-pressed', enabled ? 'true' : 'false');
    autoDlBtn.textContent = enabled ? 'Auto-download: On' : 'Auto-download: Off';
  }
}

setAutoDownload(autoDownload);
autoDlBtn?.addEventListener('click', () => setAutoDownload(!autoDownload));

bookmarkletLink?.addEventListener('click', (e) => {
  e.preventDefault();
  showError('Drag "★ Beam This Page" onto your browser bookmarks bar, then click it on any video/post page.');
});

function loadInitialFormat(): FormatPreference {
  const qsFormat = new URLSearchParams(window.location.search).get('format');
  if (qsFormat) return normalizeFormatPreference(qsFormat);
  try {
    return normalizeFormatPreference(localStorage.getItem(FORMAT_STORAGE_KEY));
  } catch {
    return 'auto';
  }
}

function setSelectedFormat(fmt: FormatPreference) {
  selectedFormat = fmt;
  try {
    localStorage.setItem(FORMAT_STORAGE_KEY, fmt);
  } catch {
    // ignore storage quota errors
  }
  for (const btn of formatBtns) {
    const active = btn.dataset.format === fmt;
    btn.classList.toggle('active', active);
    btn.setAttribute('aria-pressed', active ? 'true' : 'false');
  }
}

setSelectedFormat(selectedFormat);
for (const btn of formatBtns) {
  btn.addEventListener('click', () => {
    setSelectedFormat(normalizeFormatPreference(btn.dataset.format));
  });
}

function revokePreviousClips() {
  for (const url of activeObjectUrls) {
    URL.revokeObjectURL(url);
  }
  activeObjectUrls = [];
  resultsEl.innerHTML = '';
}

window.addEventListener('pagehide', revokePreviousClips);

function setProgress(message: string, percent: number | null) {
  progressWrap.classList.remove('hidden');
  statusText.textContent = message;
  if (percent === null) {
    progressBar.classList.add('indeterminate');
    progressBar.style.width = '';
  } else {
    progressBar.classList.remove('indeterminate');
    progressBar.style.width = `${Math.max(2, Math.min(100, percent))}%`;
  }
}

function hideProgress() {
  progressWrap.classList.add('hidden');
  progressBar.classList.add('indeterminate');
  progressBar.style.width = '';
}

function showError(msg: string) {
  errorBox.textContent = msg;
  errorBox.classList.remove('hidden');
}

function clearError() {
  errorBox.textContent = '';
  errorBox.classList.add('hidden');
}

function setBusy(busy: boolean) {
  urlInput.disabled = busy;
  pasteBtn.disabled = busy;
  prepareBtn.disabled = busy;
  for (const btn of formatBtns) btn.disabled = busy;
}

function formatBytes(bytes: number): string {
  if (bytes >= 1024 * 1024) return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
  return `${Math.max(1, Math.round(bytes / 1024))} KB`;
}

function formatDuration(seconds: number): string {
  if (!Number.isFinite(seconds) || seconds <= 0) return '';
  return `${seconds.toFixed(1)}s`;
}

function streamProxyUrl(mediaUrl: string, platform: Platform): string {
  const qs = new URLSearchParams({ url: mediaUrl, platform });
  return `/api/stream?${qs.toString()}`;
}

async function fetchBytesWithProgress(
  url: string,
  signal: AbortSignal,
  onChunk: (deltaBytes: number, addedTotal: number) => void,
): Promise<{ bytes: Uint8Array; contentType: string | null }> {
  const res = await fetch(url, { signal });
  if (!res.ok || !res.body) {
    throw new Error(`Media download failed (HTTP ${res.status})`);
  }
  const lenHeader = res.headers.get('content-length');
  const contentType = res.headers.get('content-type');
  const expected = lenHeader ? Number(lenHeader) : 0;
  if (expected > 0) onChunk(0, expected);

  const reader = res.body.getReader();
  const chunks: Uint8Array[] = [];
  let total = 0;

  while (true) {
    const { value, done } = await reader.read();
    if (done) break;
    chunks.push(value);
    total += value.byteLength;
    onChunk(value.byteLength, 0);
  }

  const out = new Uint8Array(total);
  let offset = 0;
  for (const c of chunks) {
    out.set(c, offset);
    offset += c.byteLength;
  }
  return { bytes: out, contentType };
}

function refineMimeAndExt(
  clip: ExtractedClip,
  contentType: string | null,
): { kind: MediaKind; mimeType: string; ext: string } {
  const ct = (contentType || '').split(';')[0].trim().toLowerCase();
  if (ct === 'image/png') return { kind: 'image', mimeType: ct, ext: 'png' };
  if (ct === 'image/webp') return { kind: 'image', mimeType: ct, ext: 'webp' };
  if (ct === 'image/gif') return { kind: 'image', mimeType: ct, ext: 'gif' };
  if (ct === 'image/jpeg' || ct === 'image/jpg') return { kind: 'image', mimeType: 'image/jpeg', ext: 'jpg' };
  if (ct === 'image/avif') return { kind: 'image', mimeType: ct, ext: 'avif' };
  if (ct === 'video/webm') return { kind: 'video', mimeType: ct, ext: 'webm' };
  if (ct === 'video/quicktime') return { kind: 'video', mimeType: ct, ext: 'mov' };
  if (ct === 'audio/mpeg') return { kind: 'audio', mimeType: ct, ext: 'mp3' };
  if (ct === 'audio/ogg') return { kind: 'audio', mimeType: ct, ext: 'ogg' };
  if (ct === 'audio/wav' || ct === 'audio/x-wav') return { kind: 'audio', mimeType: 'audio/wav', ext: 'wav' };
  if (ct === 'audio/webm') return { kind: 'audio', mimeType: ct, ext: 'webm' };
  if (ct === 'audio/mp4' || ct === 'audio/x-m4a') return { kind: 'audio', mimeType: 'audio/mp4', ext: 'm4a' };
  return { kind: clip.kind, mimeType: clip.mimeType, ext: clip.ext };
}

async function prepareClip(rawInput: string) {
  const canonical = canonicalize(rawInput);
  if (!canonical) {
    showError(
      'Paste a public link from X, Instagram, Reddit, Pinterest, YouTube, TikTok, Facebook, Threads, Bluesky, Vimeo, Twitch, Snapchat, Dailymotion, LinkedIn, Streamable, Imgur, Tumblr, Giphy, Tenor, SoundCloud, Bilibili, Rumble, or Kick.',
    );
    return;
  }

  if (activeController) activeController.abort();
  const controller = new AbortController();
  activeController = controller;

  const requestedFormat = selectedFormat;
  clearError();
  revokePreviousClips();
  urlInput.value = canonical;
  setBusy(true);
  setProgress('Extracting media…', null);

  const t0 = performance.now();
  try {
    const res = await fetch('/api/extract', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ url: canonical, format: requestedFormat }),
      signal: controller.signal,
    });
    const data = (await res.json()) as ExtractResponse;
    if (!res.ok || !data.clips || data.clips.length === 0) {
      throw new Error(data.error || 'Could not extract compatible media.');
    }

    let downloadedBytes = 0;
    let totalExpectedBytes = 0;
    let lastUiUpdate = 0;
    const onChunk = (delta: number, addedTotal: number) => {
      downloadedBytes += delta;
      totalExpectedBytes += addedTotal;
      const now = performance.now();
      if (now - lastUiUpdate > 50 || (totalExpectedBytes > 0 && downloadedBytes >= totalExpectedBytes)) {
        lastUiUpdate = now;
        if (totalExpectedBytes > 0) {
          const pct = Math.min(99, Math.round((downloadedBytes / totalExpectedBytes) * 100));
          setProgress(`Downloading… ${pct}%`, pct);
        } else {
          setProgress(`Downloading… ${formatBytes(downloadedBytes)}`, null);
        }
      }
    };

    setProgress('Downloading…', 5);

    const prepared: ReadyClip[] = await Promise.all(
      data.clips.map(async (clip, index) => {
        let finalBytes: Uint8Array;
        let kind: MediaKind = clip.kind;
        let mimeType = clip.mimeType;
        let ext = clip.ext;

        if (clip.isHls) {
          const hlsMod = await import('./hlsLoader');
          const resHls = await hlsMod.downloadAndRemuxHls(
            clip.videoUrl,
            clip.platform,
            requestedFormat,
            controller.signal,
            (pct) => setProgress(`Assembling stream… ${pct}%`, pct),
            clip.width,
            clip.height,
          );
          finalBytes = resHls.bytes;
          mimeType = resHls.mimeType;
          ext = resHls.ext;
          kind = ext === 'm4a' ? 'audio' : 'video';
        } else if (clip.audioUrl && clip.ext === 'mp4') {
          const videoProxy = streamProxyUrl(clip.videoUrl, clip.platform);
          const audioProxy = streamProxyUrl(clip.audioUrl, clip.platform);
          const [videoRes, audioRes, muxMod] = await Promise.all([
            fetchBytesWithProgress(videoProxy, controller.signal, onChunk),
            fetchBytesWithProgress(audioProxy, controller.signal, onChunk),
            import('./mp4Muxer'),
          ]);
          setProgress('Combining video & audio…', 99);
          const vBuf = videoRes.bytes.buffer.slice(
            videoRes.bytes.byteOffset,
            videoRes.bytes.byteOffset + videoRes.bytes.byteLength,
          ) as ArrayBuffer;
          const aBuf = audioRes.bytes.buffer.slice(
            audioRes.bytes.byteOffset,
            audioRes.bytes.byteOffset + audioRes.bytes.byteLength,
          ) as ArrayBuffer;
          finalBytes = await muxMod.muxMp4(vBuf, aBuf);
          kind = 'video';
          mimeType = 'video/mp4';
          ext = 'mp4';
        } else {
          const mediaProxy = streamProxyUrl(clip.videoUrl, clip.platform);
          const downloaded = await fetchBytesWithProgress(mediaProxy, controller.signal, onChunk);
          finalBytes = downloaded.bytes;
          const refined = refineMimeAndExt(clip, downloaded.contentType);
          kind = refined.kind;
          mimeType = refined.mimeType;
          ext = refined.ext;

          if (requestedFormat === 'audio' && kind === 'video' && ext === 'mp4') {
            setProgress('Extracting audio track…', 99);
            const muxMod = await import('./mp4Muxer');
            const mp4Buf = finalBytes.buffer.slice(
              finalBytes.byteOffset,
              finalBytes.byteOffset + finalBytes.byteLength,
            ) as ArrayBuffer;
            finalBytes = await muxMod.extractAudioFromMp4(mp4Buf);
            kind = 'audio';
            mimeType = 'audio/mp4';
            ext = 'm4a';
          } else if (kind === 'video' && ext === 'mp4') {
            repairMp4Ctts(finalBytes);
          }
        }

        const stamp = Date.now().toString(36);
        const filename = `clipbeam-${clip.platform}-${index + 1}-${stamp}.${ext}`;
        const arrayBuf = finalBytes.buffer.slice(
          finalBytes.byteOffset,
          finalBytes.byteOffset + finalBytes.byteLength,
        ) as ArrayBuffer;
        const file = new File([arrayBuf], filename, { type: mimeType });
        const objectUrl = URL.createObjectURL(file);
        activeObjectUrls.push(objectUrl);

        return {
          kind,
          file,
          objectUrl,
          platform: clip.platform,
          mimeType,
          ext,
          width: clip.width,
          height: clip.height,
          elapsedMs: Math.round(performance.now() - t0),
        };
      }),
    );

    hideProgress();
    renderClips(prepared);
    if (autoDownload && prepared.length > 0) {
      for (const clip of prepared) {
        if (!canShareFile(clip.file)) triggerDownload(clip);
      }
    }
  } catch (err) {
    hideProgress();
    if (err instanceof DOMException && err.name === 'AbortError') return;
    showError(err instanceof Error ? err.message : 'Couldn’t prepare this media.');
  } finally {
    if (activeController === controller) activeController = null;
    setBusy(false);
  }
}

function canShareFile(file: File): boolean {
  try {
    return typeof navigator.share === 'function' && typeof navigator.canShare === 'function' && navigator.canShare({ files: [file] });
  } catch {
    return false;
  }
}

function triggerDownload(clip: ReadyClip) {
  const a = document.createElement('a');
  a.href = clip.objectUrl;
  a.download = clip.file.name;
  document.body.appendChild(a);
  a.click();
  a.remove();
}

function renderClips(clips: ReadyClip[]) {
  resultsEl.innerHTML = '';

  clips.forEach((clip, idx) => {
    const extLabel = clip.ext.toUpperCase();
    const card = document.createElement('div');
    card.className = 'clip-card';

    const mediaWrap = document.createElement('div');
    mediaWrap.className = clip.kind === 'audio' ? 'clip-audio-wrap' : 'clip-video-wrap';

    let videoEl: HTMLVideoElement | null = null;
    let audioEl: HTMLAudioElement | null = null;
    let imgEl: HTMLImageElement | null = null;

    if (clip.kind === 'video') {
      videoEl = document.createElement('video');
      videoEl.src = clip.objectUrl;
      videoEl.controls = true;
      videoEl.playsInline = true;
      videoEl.preload = 'metadata';
      mediaWrap.appendChild(videoEl);
    } else if (clip.kind === 'audio') {
      audioEl = document.createElement('audio');
      audioEl.src = clip.objectUrl;
      audioEl.controls = true;
      audioEl.preload = 'metadata';
      mediaWrap.appendChild(audioEl);
    } else {
      imgEl = document.createElement('img');
      imgEl.src = clip.objectUrl;
      imgEl.alt = `${clip.platform} ${extLabel}`;
      mediaWrap.appendChild(imgEl);
    }
    card.appendChild(mediaWrap);

    const infoRow = document.createElement('div');
    infoRow.className = 'clip-info';

    const title = document.createElement('div');
    title.className = 'clip-title';
    title.innerHTML = `<span class="ready-dot"></span><span>${clips.length === 1 ? 'Ready to send' : `Item ${idx + 1}`}</span><span class="format-badge">${extLabel}</span>`;

    const meta = document.createElement('div');
    meta.className = 'clip-meta';
    const updateMeta = () => {
      const parts: string[] = [];
      const dur = videoEl
        ? formatDuration(videoEl.duration)
        : audioEl
          ? formatDuration(audioEl.duration)
          : '';
      if (dur) parts.push(dur);
      const w = videoEl?.videoWidth || imgEl?.naturalWidth || clip.width || 0;
      const h = videoEl?.videoHeight || imgEl?.naturalHeight || clip.height || 0;
      if (w && h) parts.push(`${w}×${h}`);
      parts.push(formatBytes(clip.file.size));
      parts.push(`${(clip.elapsedMs / 1000).toFixed(1)}s`);
      meta.textContent = parts.join(' · ');
    };
    updateMeta();
    videoEl?.addEventListener('loadedmetadata', updateMeta);
    audioEl?.addEventListener('loadedmetadata', updateMeta);
    imgEl?.addEventListener('load', updateMeta);

    infoRow.appendChild(title);
    infoRow.appendChild(meta);
    card.appendChild(infoRow);

    const actions = document.createElement('div');
    actions.className = 'clip-actions';

    if (canShareFile(clip.file)) {
      const shareBtn = document.createElement('button');
      shareBtn.type = 'button';
      shareBtn.className = 'primary-pill';
      shareBtn.textContent = `Share ${extLabel}`;
      shareBtn.addEventListener('click', async () => {
        try {
          await navigator.share({ files: [clip.file], title: `ClipBeam ${extLabel}` });
        } catch (err) {
          if (err instanceof DOMException && err.name === 'AbortError') return;
          triggerDownload(clip);
        }
      });
      actions.appendChild(shareBtn);

      const dlBtn = document.createElement('button');
      dlBtn.type = 'button';
      dlBtn.className = 'secondary-pill';
      dlBtn.textContent = `Save ${extLabel}`;
      dlBtn.addEventListener('click', () => triggerDownload(clip));
      actions.appendChild(dlBtn);
    } else {
      const dlBtn = document.createElement('button');
      dlBtn.type = 'button';
      dlBtn.className = 'primary-pill';
      dlBtn.textContent = `Download ${extLabel}`;
      dlBtn.addEventListener('click', () => triggerDownload(clip));
      actions.appendChild(dlBtn);
    }

    const clearBtn = document.createElement('button');
    clearBtn.type = 'button';
    clearBtn.className = 'secondary-pill';
    clearBtn.textContent = 'Clear';
    clearBtn.addEventListener('click', () => {
      revokePreviousClips();
      urlInput.value = '';
      urlInput.focus();
    });
    actions.appendChild(clearBtn);

    card.appendChild(actions);
    resultsEl.appendChild(card);
  });
}

form.addEventListener('submit', (e) => {
  e.preventDefault();
  prepareClip(urlInput.value);
});

cancelBtn.addEventListener('click', () => {
  if (activeController) activeController.abort();
});

pasteBtn.addEventListener('click', async () => {
  try {
    const text = await navigator.clipboard.readText();
    if (text) {
      urlInput.value = text;
      if (canonicalize(text)) prepareClip(text);
    }
  } catch {
    urlInput.focus();
  }
});

urlInput.addEventListener('paste', (e) => {
  const pasted = e.clipboardData?.getData('text') ?? '';
  const canon = canonicalize(pasted);
  if (canon) {
    e.preventDefault();
    urlInput.value = canon;
    prepareClip(canon);
  }
});

// Global paste anywhere on the page (no need to click the URL box first!)
window.addEventListener('paste', (e) => {
  if (document.activeElement === urlInput) return;
  const pasted = e.clipboardData?.getData('text') ?? '';
  const canon = canonicalize(pasted);
  if (canon) {
    e.preventDefault();
    urlInput.value = canon;
    prepareClip(canon);
  }
});

// Drag & drop any link from another tab/page straight onto ClipBeam
let dragDepth = 0;
window.addEventListener('dragenter', (e) => {
  e.preventDefault();
  dragDepth++;
  toolCard.classList.add('drag-over');
});
window.addEventListener('dragover', (e) => {
  e.preventDefault();
});
window.addEventListener('dragleave', () => {
  dragDepth = Math.max(0, dragDepth - 1);
  if (dragDepth === 0) toolCard.classList.remove('drag-over');
});
window.addEventListener('drop', (e) => {
  e.preventDefault();
  dragDepth = 0;
  toolCard.classList.remove('drag-over');
  const dropped =
    e.dataTransfer?.getData('text/uri-list') ||
    e.dataTransfer?.getData('text/plain') ||
    '';
  const canon = canonicalize(dropped);
  if (canon) {
    urlInput.value = canon;
    prepareClip(canon);
  }
});

// Support PWA Web Share Target (?url= / ?text=), iOS Shortcuts, AND URL-prefix magic (clipbeam-flame.vercel.app/<url>)
function extractInitialTargetUrl(): string | null {
  const params = new URLSearchParams(window.location.search);
  const sharedParam = params.get('url') || params.get('text');
  if (sharedParam) {
    return canonicalize(sharedParam);
  }
  const rawPath = window.location.pathname.replace(/^\/+/, '');
  if (!rawPath) return null;
  const combined = rawPath + window.location.search;
  let candidate = combined;
  if (/^https:\/(?!\/)/i.test(candidate)) {
    candidate = 'https://' + candidate.slice(7);
  } else if (!/^https?:\/\//i.test(candidate)) {
    candidate = 'https://' + candidate;
  }
  return canonicalize(candidate);
}

const initialCanon = extractInitialTargetUrl();
if (initialCanon) {
  try {
    window.history.replaceState(null, '', '/');
  } catch {
    // ignore history errors
  }
  urlInput.value = initialCanon;
  prepareClip(initialCanon);
}
