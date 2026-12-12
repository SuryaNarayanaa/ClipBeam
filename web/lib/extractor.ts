import {
  type Platform,
  canonicalUrl,
  httpsHost,
  isAllowedMediaUrl,
  isShareLink,
  parseStrictHttps,
  redditPostId,
} from './postlink';

export interface MediaClip {
  videoUrl: string;
  audioUrl: string | null;
  platform: Platform;
  width?: number;
  height?: number;
}

export interface ExtractResult {
  platform: Platform;
  canonicalUrl: string;
  clips: MediaClip[];
  extractMs: number;
}

export const BROWSER_UA =
  'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36';

const MAX_CLIPS = 4;
const PIN_REDIRECT = /^\/url_shortener\/[A-Za-z0-9]{1,32}\/redirect\/?$/;
const MPD_ATTR = /\bdata-mpd-url="([^"]+)"/;
const REDDIT_MANIFEST_PATH = /^\/[a-z0-9]{1,32}\/DASHPlaylist\.mpd$/;
const X_ID = /^\/i\/web\/status\/([0-9]{1,20})$/;
const X_DIMS = /\/([0-9]{2,4})x([0-9]{2,4})\//;
const IG_CODE = /^\/(?:p|reel|tv)\/([A-Za-z0-9_-]{1,32})\/?$/;
const PIN_ID = /^\/pin\/([0-9]{1,25})\/?$/;
const PIN_EXP = /^V_EXP([0-9]+)$/;

function samePlatform(platformHost: string, destination: string): boolean {
  if (platformHost === destination) return true;
  return (
    (platformHost === 'pin.it' && destination === 'www.pinterest.com') ||
    (platformHost === 'www.reddit.com' && destination === 'v.redd.it')
  );
}

export async function resolveShareLink(link: URL): Promise<URL> {
  const platformHost = link.hostname;
  let current = link;
  for (let hops = 0; hops < 5; hops++) {
    if (!isShareLink(current) && current.hostname !== 'api.pinterest.com') return current;
    const res = await fetch(current.toString(), {
      redirect: 'manual',
      headers: { 'User-Agent': BROWSER_UA },
      signal: AbortSignal.timeout(8000),
    });
    const loc = res.headers.get('location');
    await res.body?.cancel().catch(() => {});
    if (res.status < 300 || res.status >= 400 || !loc) break;
    const redirect = new URL(loc, current);
    if (
      platformHost === 'pin.it' &&
      httpsHost(redirect) === 'api.pinterest.com' &&
      PIN_REDIRECT.test(redirect.pathname)
    ) {
      current = redirect;
      continue;
    }
    const canon = canonicalUrl(redirect);
    if (!canon) break;
    const next = new URL(canon);
    if (!samePlatform(platformHost, next.hostname)) break;
    current = next;
  }
  throw new Error('Could not resolve share link');
}

export async function extractMedia(canonicalLinkStr: string): Promise<ExtractResult> {
  const t0 = performance.now();
  const initial = parseStrictHttps(canonicalLinkStr);
  if (!initial) throw new Error('Invalid HTTPS link');
  const resolved = await resolveShareLink(initial);
  const host = resolved.hostname;

  let platform: Platform;
  let clips: MediaClip[];

  if (host === 'x.com') {
    platform = 'x';
    clips = await extractX(resolved);
  } else if (host === 'www.reddit.com' || host === 'v.redd.it') {
    platform = 'reddit';
    clips = await extractReddit(resolved);
  } else if (host === 'www.pinterest.com') {
    platform = 'pinterest';
    clips = await extractPinterest(resolved);
  } else if (host === 'www.instagram.com') {
    platform = 'instagram';
    clips = await extractInstagram(resolved);
  } else {
    throw new Error('Unsupported platform');
  }

  if (clips.length === 0) {
    throw new Error('No compatible public MP4 video found for this post.');
  }

  return {
    platform,
    canonicalUrl: resolved.toString(),
    clips: clips.slice(0, MAX_CLIPS),
    extractMs: Math.round(performance.now() - t0),
  };
}

// ---- X (Twitter) ----

export function xSyndicationToken(tweetId: string): string {
  const val = (Number(tweetId) / 1e15) * Math.PI;
  const out = val.toString(36).replace(/(0+|\.)/g, '');
  return out || 'a';
}

async function extractX(link: URL): Promise<MediaClip[]> {
  const m = X_ID.exec(link.pathname);
  if (!m) return [];
  const id = m[1];
  const token = xSyndicationToken(id);
  const url = `https://cdn.syndication.twimg.com/tweet-result?id=${id}&lang=en&token=${token}`;
  const res = await fetch(url, {
    headers: { 'User-Agent': BROWSER_UA, Accept: 'application/json' },
    signal: AbortSignal.timeout(9000),
  });
  if (!res.ok) return [];
  const data = await res.json();
  return parseXJson(data);
}

export function parseXJson(root: unknown): MediaClip[] {
  if (!root || typeof root !== 'object') return [];
  const details = (root as Record<string, unknown>).mediaDetails;
  if (!Array.isArray(details)) return [];

  const out: MediaClip[] = [];
  for (const item of details) {
    if (out.length >= MAX_CLIPS) break;
    if (!item || typeof item !== 'object') continue;
    const videoInfo = (item as Record<string, unknown>).video_info as Record<string, unknown> | undefined;
    const variants = videoInfo?.variants;
    if (!Array.isArray(variants)) continue;

    const best = pickBestXVariant(variants);
    if (best) out.push(best);
  }
  return out;
}

function pickBestXVariant(variants: unknown[]): MediaClip | null {
  let best720: MediaClip | null = null;
  let best720Score = -Infinity;
  let bestAny: MediaClip | null = null;
  let bestAnyScore = -Infinity;

  for (const v of variants) {
    if (!v || typeof v !== 'object') continue;
    const obj = v as Record<string, unknown>;
    if (obj.content_type !== 'video/mp4') continue;
    const rawUrl = typeof obj.url === 'string' ? obj.url : '';
    if (!isAllowedMediaUrl(rawUrl, 'x')) continue;

    const bitrate = typeof obj.bitrate === 'number' ? obj.bitrate : 0;
    const lower = rawUrl.toLowerCase();
    const nonAvc = lower.includes('/hvc1/') || lower.includes('/hevc/') || lower.includes('/vp9/');
    const dm = X_DIMS.exec(rawUrl);
    const width = dm ? Number(dm[1]) : undefined;
    const height = dm ? Number(dm[2]) : undefined;
    const shortSide = width && height ? Math.min(width, height) : 0;

    const score = (nonAvc ? 0 : 1e12) + bitrate;
    const clip: MediaClip = { videoUrl: rawUrl, audioUrl: null, platform: 'x', width, height };
    if (shortSide <= 720 && score > best720Score) {
      best720Score = score;
      best720 = clip;
    }
    if (score > bestAnyScore) {
      bestAnyScore = score;
      bestAny = clip;
    }
  }
  return best720 ?? bestAny;
}

// ---- Reddit ----

export function parseRedditManifestAttr(html: string): string | null {
  const m = MPD_ATTR.exec(html);
  if (!m) return null;
  const candidate = m[1].replace(/&amp;/g, '&');
  const u = parseStrictHttps(candidate);
  if (u && u.hostname === 'v.redd.it' && REDDIT_MANIFEST_PATH.test(u.pathname)) {
    return u.toString();
  }
  return null;
}

async function resolveRedditMpdUrl(post: URL): Promise<string | null> {
  if (post.hostname === 'v.redd.it') {
    const cleanPath = post.pathname.replace(/\/$/, '');
    return `https://v.redd.it${cleanPath}/DASHPlaylist.mpd`;
  }
  const id = redditPostId(post.pathname);
  if (!id) return null;

  const res = await fetch(`https://www.reddit.com/mediaembed/${id}`, {
    headers: {
      'User-Agent': BROWSER_UA,
      Accept: 'text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8',
      'Accept-Language': 'en-US,en;q=0.9',
      'Sec-Fetch-Dest': 'iframe',
      'Sec-Fetch-Mode': 'navigate',
      'Sec-Fetch-Site': 'cross-site',
    },
    signal: AbortSignal.timeout(9000),
  });
  if (!res.ok || !res.body) {
    throw new Error(`Reddit returned HTTP ${res.status} on cloud IP (v.redd.it direct links still work, or use the Android app)`);
  }

  // Stream-scan and abort immediately as soon as data-mpd-url appears (~1 KB into response).
  const reader = res.body.getReader();
  const decoder = new TextDecoder();
  let acc = '';
  try {
    while (acc.length < 256 * 1024) {
      const { value, done } = await reader.read();
      if (done) break;
      acc += decoder.decode(value, { stream: true });
      const found = parseRedditManifestAttr(acc);
      if (found) {
        await reader.cancel().catch(() => {});
        return found;
      }
    }
  } finally {
    reader.releaseLock();
  }
  return parseRedditManifestAttr(acc);
}

async function extractReddit(link: URL): Promise<MediaClip[]> {
  const mpdUrl = await resolveRedditMpdUrl(link);
  if (!mpdUrl || !isAllowedMediaUrl(mpdUrl, 'reddit')) return [];

  const res = await fetch(mpdUrl, {
    headers: { 'User-Agent': BROWSER_UA, Accept: 'application/dash+xml, */*' },
    signal: AbortSignal.timeout(9000),
  });
  if (!res.ok) return [];
  const xml = await res.text();
  const clip = parseRedditMpd(mpdUrl, xml);
  return clip ? [clip] : [];
}

function getAttr(tag: string, name: string): string {
  const re = new RegExp(`\\b${name}="([^"]*)"`, 'i');
  const m = re.exec(tag);
  return m ? m[1] : '';
}

export function parseRedditMpd(mpdUrl: string, xml: string): MediaClip | null {
  let bestV720: { url: string; bw: number; w?: number; h?: number } | null = null;
  let bestVAny: { url: string; bw: number; w?: number; h?: number } | null = null;
  let bestAudio: { url: string; bw: number } | null = null;

  // Lightweight regex parser (works identically in Edge V8 and Node without DOMParser).
  const adaptRe = /<AdaptationSet\b([^>]*)>([\s\S]*?)<\/AdaptationSet>/gi;
  let am: RegExpExecArray | null;
  while ((am = adaptRe.exec(xml)) !== null) {
    const setAttrs = am[1];
    const setBody = am[2];
    const setType = getAttr(setAttrs, 'contentType').toLowerCase();
    const setMime = getAttr(setAttrs, 'mimeType').toLowerCase();

    const repRe = /<Representation\b([^>]*)>([\s\S]*?)<\/Representation>/gi;
    let rm: RegExpExecArray | null;
    while ((rm = repRe.exec(setBody)) !== null) {
      const repAttrs = rm[1];
      const repBody = rm[2];
      const baseMatch = /<BaseURL>([^<]+)<\/BaseURL>/i.exec(repBody);
      if (!baseMatch) continue;
      let resolved: string;
      try {
        resolved = new URL(baseMatch[1].trim(), mpdUrl).toString();
      } catch {
        continue;
      }
      if (!isAllowedMediaUrl(resolved, 'reddit')) continue;

      const mime = (getAttr(repAttrs, 'mimeType') || setMime).toLowerCase();
      const codecs = getAttr(repAttrs, 'codecs').toLowerCase();
      const bw = Number(getAttr(repAttrs, 'bandwidth')) || 0;
      const isVideo = setType === 'video' || mime.startsWith('video/');
      const isAudio = setType === 'audio' || mime.startsWith('audio/');

      if (isVideo && (!mime || mime === 'video/mp4')) {
        if (codecs && !codecs.startsWith('avc') && !codecs.startsWith('h264')) continue;
        const w = Number(getAttr(repAttrs, 'width')) || 0;
        const h = Number(getAttr(repAttrs, 'height')) || 0;
        const shortSide = w > 0 && h > 0 ? Math.min(w, h) : h;
        if (shortSide <= 720 && (!bestV720 || bw > bestV720.bw)) {
          bestV720 = { url: resolved, bw, w: w || undefined, h: h || undefined };
        }
        if (!bestVAny || bw > bestVAny.bw) {
          bestVAny = { url: resolved, bw, w: w || undefined, h: h || undefined };
        }
      } else if (isAudio && (!mime || mime === 'audio/mp4')) {
        if (codecs && !codecs.startsWith('mp4a')) continue;
        if (!bestAudio || bw > bestAudio.bw) {
          bestAudio = { url: resolved, bw };
        }
      }
    }
  }

  const chosen = bestV720 ?? bestVAny;
  if (!chosen) return null;
  return {
    videoUrl: chosen.url,
    audioUrl: bestAudio ? bestAudio.url : null,
    platform: 'reddit',
    width: chosen.w,
    height: chosen.h,
  };
}

// ---- Pinterest ----

async function extractPinterest(link: URL): Promise<MediaClip[]> {
  const m = PIN_ID.exec(link.pathname);
  if (!m) return [];
  const pinId = m[1];
  const payload = JSON.stringify({
    options: { field_set_key: 'unauth_react_main_pin', id: pinId },
  });
  const url = `https://www.pinterest.com/resource/PinResource/get/?data=${encodeURIComponent(payload)}`;
  const res = await fetch(url, {
    headers: {
      'User-Agent': BROWSER_UA,
      'X-Pinterest-PWS-Handler': 'www/[username].js',
      Accept: 'application/json',
    },
    signal: AbortSignal.timeout(9000),
  });
  if (!res.ok) return [];
  const data = await res.json();
  return parsePinterestJson(data);
}

export function parsePinterestJson(root: unknown): MediaClip[] {
  if (!root || typeof root !== 'object') return [];
  const res = (root as Record<string, unknown>).resource_response as Record<string, unknown> | undefined;
  const data = res?.data as Record<string, unknown> | undefined;
  if (!data) return [];

  const lists: Record<string, unknown>[] = [];
  const videos = data.videos as Record<string, unknown> | undefined;
  if (videos?.video_list && typeof videos.video_list === 'object') {
    lists.push(videos.video_list as Record<string, unknown>);
  }
  const story = data.story_pin_data as Record<string, unknown> | undefined;
  if (Array.isArray(story?.pages)) {
    for (const pg of story.pages) {
      const blocks = (pg as Record<string, unknown>)?.blocks;
      if (!Array.isArray(blocks)) continue;
      for (const blk of blocks) {
        const vl = ((blk as Record<string, unknown>)?.video as Record<string, unknown> | undefined)?.video_list;
        if (vl && typeof vl === 'object') lists.push(vl as Record<string, unknown>);
      }
    }
  }

  const seen = new Set<string>();
  const out: MediaClip[] = [];
  for (const vl of lists) {
    if (out.length >= MAX_CLIPS) break;
    const best = pickBestPinterestVariant(vl);
    if (best && !seen.has(best.videoUrl)) {
      seen.add(best.videoUrl);
      out.push(best);
    }
  }
  return out;
}

function pickBestPinterestVariant(videoList: Record<string, unknown>): MediaClip | null {
  let best720: MediaClip | null = null;
  let best720Score = -Infinity;
  let bestAny: MediaClip | null = null;
  let bestAnyScore = -Infinity;

  for (const [key, val] of Object.entries(videoList)) {
    if (!val || typeof val !== 'object') continue;
    const fmt = val as Record<string, unknown>;
    const rawUrl = typeof fmt.url === 'string' ? fmt.url : '';
    if (!rawUrl.toLowerCase().endsWith('.mp4')) continue;
    if (!isAllowedMediaUrl(rawUrl, 'pinterest')) continue;

    const w = typeof fmt.width === 'number' ? fmt.width : 0;
    const h = typeof fmt.height === 'number' ? fmt.height : 0;
    const shortSide = w > 0 && h > 0 ? Math.min(w, h) : Math.max(w, h);
    const pixels = w * h;
    const is720Key = key.toUpperCase() === 'V_720P';
    const is720Path = rawUrl.includes('/720p/');
    const expMatch = PIN_EXP.exec(key);
    const expRank = expMatch ? Number(expMatch[1]) : 0;

    const score = (is720Key ? 4e12 : 0) + (is720Path ? 2e12 : 0) + pixels * 100 + expRank;
    const clip: MediaClip = {
      videoUrl: rawUrl,
      audioUrl: null,
      platform: 'pinterest',
      width: w || undefined,
      height: h || undefined,
    };

    if (shortSide <= 720 && score > best720Score) {
      best720Score = score;
      best720 = clip;
    }
    if (score > bestAnyScore) {
      bestAnyScore = score;
      bestAny = clip;
    }
  }
  return best720 ?? bestAny;
}

// ---- Instagram (single-shot stream-scan with early abort) ----

async function extractInstagram(link: URL): Promise<MediaClip[]> {
  const m = IG_CODE.exec(link.pathname);
  if (!m) return [];
  const code = m[1];
  const res = await fetch(`https://www.instagram.com/p/${code}/`, {
    redirect: 'manual',
    headers: {
      'User-Agent': BROWSER_UA,
      Accept: 'text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8',
      'Accept-Language': 'en-US,en;q=0.9',
      'Accept-Encoding': 'gzip',
      'Sec-Fetch-Dest': 'document',
      'Sec-Fetch-Mode': 'navigate',
      'Sec-Fetch-Site': 'none',
      'Sec-Fetch-User': '?1',
      'Upgrade-Insecure-Requests': '1',
    },
    signal: AbortSignal.timeout(12000),
  });
  if (res.status !== 200 || !res.body) {
    await res.body?.cancel().catch(() => {});
    return [];
  }

  const reader = res.body.getReader();
  const decoder = new TextDecoder();
  let acc = '';
  let hit = -1;
  let scriptJson: string | null = null;
  try {
    while (acc.length < 1_600_000) {
      const { value, done } = await reader.read();
      if (done) break;
      const prevLen = acc.length;
      acc += decoder.decode(value, { stream: true });
      if (hit < 0) {
        hit = acc.indexOf('"xig_polaris_media"', Math.max(0, prevLen - 24));
      }
      if (hit >= 0) {
        const end = acc.indexOf('</script>', hit);
        if (end >= 0) {
          scriptJson = sliceScriptJson(acc, hit, end);
          await reader.cancel().catch(() => {});
          break;
        }
      }
    }
  } finally {
    reader.releaseLock();
  }
  if (!scriptJson) return [];
  return parseInstagramPolarisJson(scriptJson);
}

export function extractInstagramScriptFromHtml(html: string): string | null {
  const hit = html.indexOf('"xig_polaris_media"');
  if (hit < 0) return null;
  const end = html.indexOf('</script>', hit);
  if (end < 0) return null;
  return sliceScriptJson(html, hit, end);
}

function sliceScriptJson(html: string, hit: number, scriptEnd: number): string | null {
  const openTag = html.lastIndexOf('<script', hit);
  if (openTag < 0) return null;
  const gt = html.indexOf('>', openTag);
  if (gt < 0 || gt >= hit) return null;
  return html.slice(gt + 1, scriptEnd).trim();
}

function findKey(node: unknown, target: string): unknown {
  if (!node || typeof node !== 'object') return null;
  if (Array.isArray(node)) {
    for (const item of node) {
      const f = findKey(item, target);
      if (f !== null) return f;
    }
    return null;
  }
  const rec = node as Record<string, unknown>;
  if (target in rec) return rec[target];
  for (const val of Object.values(rec)) {
    const f = findKey(val, target);
    if (f !== null) return f;
  }
  return null;
}

export function parseInstagramPolarisJson(scriptJson: string): MediaClip[] {
  let parsed: unknown;
  try {
    parsed = JSON.parse(scriptJson);
  } catch {
    return [];
  }
  const polaris = findKey(parsed, 'xig_polaris_media') as Record<string, unknown> | null;
  const info = polaris?.if_not_gated_logged_out as Record<string, unknown> | undefined;
  if (!info) return [];

  const out: MediaClip[] = [];
  if (Array.isArray(info.carousel_media) && info.carousel_media.length > 0) {
    for (const item of info.carousel_media) {
      if (out.length >= MAX_CLIPS) break;
      const vv = (item as Record<string, unknown>)?.video_versions;
      const best = pickBestInstagramVersion(vv);
      if (best) out.push(best);
    }
    return out;
  }

  const best = pickBestInstagramVersion(info.video_versions);
  if (best) out.push(best);
  return out;
}

function pickBestInstagramVersion(versions: unknown): MediaClip | null {
  if (!Array.isArray(versions) || versions.length === 0) return null;
  let best720: MediaClip | null = null;
  let best720Score = -Infinity;
  let bestAny: MediaClip | null = null;
  let bestAnyScore = -Infinity;

  for (let i = 0; i < versions.length; i++) {
    const v = versions[i] as Record<string, unknown> | undefined;
    if (!v || typeof v.url !== 'string') continue;
    if (!isAllowedMediaUrl(v.url, 'instagram')) continue;

    const type = typeof v.type === 'number' ? v.type : 0;
    const w = typeof v.width === 'number' ? v.width : 0;
    const h = typeof v.height === 'number' ? v.height : 0;
    const shortSide = w > 0 && h > 0 ? Math.min(w, h) : 0;
    const score = (type === 101 ? 1e10 : 0) + w * h * 10 - i;
    const clip: MediaClip = {
      videoUrl: v.url,
      audioUrl: null,
      platform: 'instagram',
      width: w || undefined,
      height: h || undefined,
    };
    if (shortSide <= 720 && score > best720Score) {
      best720Score = score;
      best720 = clip;
    }
    if (score > bestAnyScore) {
      bestAnyScore = score;
      bestAny = clip;
    }
  }
  return best720 ?? bestAny;
}
