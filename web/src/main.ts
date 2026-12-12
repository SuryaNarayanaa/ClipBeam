import { canonicalize, type Platform } from '../lib/postlink';
import { repairMp4Ctts } from './mp4Repair';

interface ExtractedClip {
  videoUrl: string;
  audioUrl: string | null;
  platform: Platform;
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
  file: File;
  objectUrl: string;
  platform: Platform;
  width?: number;
  height?: number;
  elapsedMs: number;
}

const form = document.getElementById('clip-form') as HTMLFormElement;
const urlInput = document.getElementById('url-input') as HTMLInputElement;
const pasteBtn = document.getElementById('paste-btn') as HTMLButtonElement;
const prepareBtn = document.getElementById('prepare-btn') as HTMLButtonElement;
const progressWrap = document.getElementById('progress-wrap') as HTMLDivElement;
const progressBar = document.getElementById('progress-bar') as HTMLDivElement;
const statusText = document.getElementById('status-text') as HTMLSpanElement;
const cancelBtn = document.getElementById('cancel-btn') as HTMLButtonElement;
const errorBox = document.getElementById('error-box') as HTMLParagraphElement;
const resultsEl = document.getElementById('results') as HTMLDivElement;

let activeController: AbortController | null = null;
let activeObjectUrls: string[] = [];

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
): Promise<Uint8Array> {
  const res = await fetch(url, { signal });
  if (!res.ok || !res.body) {
    throw new Error(`Media download failed (HTTP ${res.status})`);
  }
  const lenHeader = res.headers.get('content-length');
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
  return out;
}

async function prepareClip(rawInput: string) {
  const canonical = canonicalize(rawInput);
  if (!canonical) {
    showError('Paste a public video link from X, Instagram, Reddit, or Pinterest.');
    return;
  }

  if (activeController) activeController.abort();
  const controller = new AbortController();
  activeController = controller;

  clearError();
  revokePreviousClips();
  urlInput.value = canonical;
  setBusy(true);
  setProgress('Extracting video…', null);

  const t0 = performance.now();
  try {
    const res = await fetch('/api/extract', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ url: canonical }),
      signal: controller.signal,
    });
    const data = (await res.json()) as ExtractResponse;
    if (!res.ok || !data.clips || data.clips.length === 0) {
      throw new Error(data.error || 'Could not extract a compatible video.');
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

    // Download all clips (and Reddit video + audio tracks) in parallel.
    const prepared: ReadyClip[] = await Promise.all(
      data.clips.map(async (clip, index) => {
        const videoProxy = streamProxyUrl(clip.videoUrl, clip.platform);
        let finalBytes: Uint8Array;

        if (clip.audioUrl) {
          const audioProxy = streamProxyUrl(clip.audioUrl, clip.platform);
          const [videoBytes, audioBytes, muxMod] = await Promise.all([
            fetchBytesWithProgress(videoProxy, controller.signal, onChunk),
            fetchBytesWithProgress(audioProxy, controller.signal, onChunk),
            import('./redditMuxer'),
          ]);
          setProgress('Combining video & audio…', 99);
          const vBuf = videoBytes.buffer.slice(videoBytes.byteOffset, videoBytes.byteOffset + videoBytes.byteLength) as ArrayBuffer;
          const aBuf = audioBytes.buffer.slice(audioBytes.byteOffset, audioBytes.byteOffset + audioBytes.byteLength) as ArrayBuffer;
          finalBytes = await muxMod.muxRedditMp4(vBuf, aBuf);
        } else {
          finalBytes = await fetchBytesWithProgress(videoProxy, controller.signal, onChunk);
          repairMp4Ctts(finalBytes);
        }

        const stamp = Date.now().toString(36);
        const filename = `clipbeam-${clip.platform}-${index + 1}-${stamp}.mp4`;
        const arrayBuf = finalBytes.buffer.slice(
          finalBytes.byteOffset,
          finalBytes.byteOffset + finalBytes.byteLength,
        ) as ArrayBuffer;
        const file = new File([arrayBuf], filename, { type: 'video/mp4' });
        const objectUrl = URL.createObjectURL(file);
        activeObjectUrls.push(objectUrl);

        return {
          file,
          objectUrl,
          platform: clip.platform,
          width: clip.width,
          height: clip.height,
          elapsedMs: Math.round(performance.now() - t0),
        };
      }),
    );

    hideProgress();
    renderClips(prepared);
  } catch (err) {
    hideProgress();
    if (err instanceof DOMException && err.name === 'AbortError') return;
    showError(err instanceof Error ? err.message : 'Couldn’t prepare this clip.');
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
    const card = document.createElement('div');
    card.className = 'clip-card';

    const videoWrap = document.createElement('div');
    videoWrap.className = 'clip-video-wrap';
    const video = document.createElement('video');
    video.src = clip.objectUrl;
    video.controls = true;
    video.playsInline = true;
    video.preload = 'metadata';
    videoWrap.appendChild(video);
    card.appendChild(videoWrap);

    const infoRow = document.createElement('div');
    infoRow.className = 'clip-info';

    const title = document.createElement('div');
    title.className = 'clip-title';
    title.innerHTML = `<span class="ready-dot"></span><span>${clips.length === 1 ? 'Ready to send' : `Clip ${idx + 1}`}</span>`;

    const meta = document.createElement('div');
    meta.className = 'clip-meta';
    const updateMeta = () => {
      const parts: string[] = [];
      const dur = formatDuration(video.duration);
      if (dur) parts.push(dur);
      const w = video.videoWidth || clip.width || 0;
      const h = video.videoHeight || clip.height || 0;
      if (w && h) parts.push(`${w}×${h}`);
      parts.push(formatBytes(clip.file.size));
      parts.push(`${(clip.elapsedMs / 1000).toFixed(1)}s`);
      meta.textContent = parts.join(' · ');
    };
    updateMeta();
    video.addEventListener('loadedmetadata', updateMeta);

    infoRow.appendChild(title);
    infoRow.appendChild(meta);
    card.appendChild(infoRow);

    const actions = document.createElement('div');
    actions.className = 'clip-actions';

    if (canShareFile(clip.file)) {
      const shareBtn = document.createElement('button');
      shareBtn.type = 'button';
      shareBtn.className = 'primary-pill';
      shareBtn.textContent = 'Share MP4';
      shareBtn.addEventListener('click', async () => {
        try {
          await navigator.share({ files: [clip.file], title: 'ClipBeam video' });
        } catch (err) {
          if (err instanceof DOMException && err.name === 'AbortError') return;
          triggerDownload(clip);
        }
      });
      actions.appendChild(shareBtn);

      const dlBtn = document.createElement('button');
      dlBtn.type = 'button';
      dlBtn.className = 'secondary-pill';
      dlBtn.textContent = 'Save MP4';
      dlBtn.addEventListener('click', () => triggerDownload(clip));
      actions.appendChild(dlBtn);
    } else {
      const dlBtn = document.createElement('button');
      dlBtn.type = 'button';
      dlBtn.className = 'primary-pill';
      dlBtn.textContent = 'Download MP4';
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

// Auto-prepare immediately when a valid link is pasted into the input.
urlInput.addEventListener('paste', (e) => {
  const pasted = e.clipboardData?.getData('text') ?? '';
  const canon = canonicalize(pasted);
  if (canon) {
    e.preventDefault();
    urlInput.value = canon;
    prepareClip(canon);
  }
});

// Support PWA Web Share Target & iOS Shortcuts (?url=... or ?text=...)
const params = new URLSearchParams(window.location.search);
const sharedParam = params.get('url') || params.get('text');
if (sharedParam) {
  const canon = canonicalize(sharedParam);
  if (canon) {
    urlInput.value = canon;
    prepareClip(canon);
  }
}
