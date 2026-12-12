import {
  type FormatPreference,
  type Platform,
  canonicalUrl,
  httpsHost,
  isAllowedMediaUrl,
  isShareLink,
  parseStrictHttps,
  platformForCanonical,
  redditPostId,
} from './postlink';

export type MediaKind = 'video' | 'audio' | 'image';

export interface MediaClip {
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

export interface ExtractResult {
  platform: Platform;
  canonicalUrl: string;
  clips: MediaClip[];
  extractMs: number;
}

export const BROWSER_UA =
  'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36';
export const YT_IOS_UA =
  'com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)';

const MAX_CLIPS = 4;
const MAX_MEDIA_BYTES = 64 * 1024 * 1024;
const PIN_REDIRECT = /^\/url_shortener\/[A-Za-z0-9]{1,32}\/redirect\/?$/;
const MPD_ATTR = /\bdata-mpd-url="([^"]+)"/;
const REDDIT_MANIFEST_PATH = /^\/[a-z0-9]{1,32}\/DASHPlaylist\.mpd$/;
const X_ID = /^\/i\/web\/status\/([0-9]{1,20})$/;
const X_DIMS = /\/([0-9]{2,4})x([0-9]{2,4})\//;
const IG_CODE = /^\/(?:p|reel|tv)\/([A-Za-z0-9_-]{1,32})\/?$/;
const PIN_ID = /^\/pin\/([0-9]{1,25})\/?$/;
const PIN_EXP = /^V_EXP([0-9]+)$/;
const BSKY_PATH = /^\/profile\/([A-Za-z0-9._:%-]{1,128})\/post\/([A-Za-z0-9]{1,32})\/?$/;
const VIMEO_PATH = /^\/([0-9]{1,16})(?:\/([a-f0-9]{6,20}))?\/?$/;
const TWITCH_CLIP_PATH = /^\/([A-Za-z0-9_-]{4,128})\/?$/;
const DM_PATH = /^\/video\/([A-Za-z0-9]{4,20})\/?$/;
const STREAMABLE_PATH = /^\/([A-Za-z0-9]{4,16})\/?$/;
const GIPHY_PATH = /^\/gifs\/([A-Za-z0-9]{8,25})\/?$/;
const BILI_PATH = /^\/video\/(BV[A-Za-z0-9]{10}|av[0-9]{1,15})\/?$/;
const RUMBLE_EMBED_PATH = /^\/embed\/(v[a-z0-9]{4,12})\/?$/;
const KICK_CLIP_PATH = /^\/[A-Za-z0-9_-]{1,64}\/clips\/(clip_[A-Za-z0-9]{16,40})\/?$/;

export function mimeAndExtForUrl(rawUrl: string, fallbackKind: MediaKind = 'video'): {
  kind: MediaKind;
  mimeType: string;
  ext: string;
} {
  const path = rawUrl.split(/[?#]/)[0].toLowerCase();
  if (path.endsWith('.webm')) {
    return fallbackKind === 'audio'
      ? { kind: 'audio', mimeType: 'audio/webm', ext: 'webm' }
      : { kind: 'video', mimeType: 'video/webm', ext: 'webm' };
  }
  if (path.endsWith('.mov')) return { kind: 'video', mimeType: 'video/quicktime', ext: 'mov' };
  if (path.endsWith('.m4a')) return { kind: 'audio', mimeType: 'audio/mp4', ext: 'm4a' };
  if (path.endsWith('.mp3')) return { kind: 'audio', mimeType: 'audio/mpeg', ext: 'mp3' };
  if (path.endsWith('.ogg') || path.endsWith('.opus')) {
    return { kind: 'audio', mimeType: 'audio/ogg', ext: 'ogg' };
  }
  if (path.endsWith('.wav')) return { kind: 'audio', mimeType: 'audio/wav', ext: 'wav' };
  if (path.endsWith('.gif')) return { kind: 'image', mimeType: 'image/gif', ext: 'gif' };
  if (path.endsWith('.png')) return { kind: 'image', mimeType: 'image/png', ext: 'png' };
  if (path.endsWith('.webp')) return { kind: 'image', mimeType: 'image/webp', ext: 'webp' };
  if (path.endsWith('.avif')) return { kind: 'image', mimeType: 'image/avif', ext: 'avif' };
  if (path.endsWith('.jpg') || path.endsWith('.jpeg')) {
    return { kind: 'image', mimeType: 'image/jpeg', ext: 'jpg' };
  }
  if (fallbackKind === 'image') return { kind: 'image', mimeType: 'image/jpeg', ext: 'jpg' };
  if (fallbackKind === 'audio') return { kind: 'audio', mimeType: 'audio/mp4', ext: 'm4a' };
  return { kind: 'video', mimeType: 'video/mp4', ext: 'mp4' };
}

function samePlatformGroup(initialPlatform: Platform | null, destination: URL): boolean {
  if (!initialPlatform) return false;
  return platformForCanonical(destination) === initialPlatform;
}

export async function resolveShareLink(link: URL): Promise<URL> {
  const initialPlatform = platformForCanonical(link);
  let current = link;
  for (let hops = 0; hops < 6; hops++) {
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
      initialPlatform === 'pinterest' &&
      httpsHost(redirect) === 'api.pinterest.com' &&
      PIN_REDIRECT.test(redirect.pathname)
    ) {
      current = redirect;
      continue;
    }
    const canon = canonicalUrl(redirect);
    if (!canon) break;
    const next = new URL(canon);
    if (!samePlatformGroup(initialPlatform, next)) break;
    current = next;
  }
  throw new Error('Could not resolve share link');
}

export async function extractMedia(
  canonicalLinkStr: string,
  format: FormatPreference = 'auto',
): Promise<ExtractResult> {
  const t0 = performance.now();
  const initial = parseStrictHttps(canonicalLinkStr);
  if (!initial) throw new Error('Invalid HTTPS link');
  const resolved = await resolveShareLink(initial);
  const platform = platformForCanonical(resolved);
  if (!platform) throw new Error('Unsupported platform');

  let clips: MediaClip[] = [];
  switch (platform) {
    case 'x':
      clips = await extractX(resolved, format);
      break;
    case 'reddit':
      clips = await extractReddit(resolved, format);
      break;
    case 'pinterest':
      clips = await extractPinterest(resolved, format);
      break;
    case 'instagram':
      clips = await extractInstagram(resolved, format);
      break;
    case 'youtube':
      clips = await extractYouTube(resolved, format);
      break;
    case 'tiktok':
      clips = await extractTikTok(resolved, format);
      break;
    case 'facebook':
      clips = await extractFacebook(resolved, format);
      break;
    case 'threads':
      clips = await extractThreads(resolved, format);
      break;
    case 'bluesky':
      clips = await extractBluesky(resolved, format);
      break;
    case 'vimeo':
      clips = await extractVimeo(resolved, format);
      break;
    case 'twitch':
      clips = await extractTwitch(resolved, format);
      break;
    case 'snapchat':
      clips = await extractSnapchat(resolved);
      break;
    case 'dailymotion':
      clips = await extractDailymotion(resolved, format);
      break;
    case 'linkedin':
      clips = await extractLinkedIn(resolved, format);
      break;
    case 'streamable':
      clips = await extractStreamable(resolved, format);
      break;
    case 'imgur':
      clips = await extractImgur(resolved, format);
      break;
    case 'tumblr':
      clips = await extractTumblr(resolved, format);
      break;
    case 'giphy':
      clips = extractGiphy(resolved, format);
      break;
    case 'tenor':
      clips = await extractTenor(resolved, format);
      break;
    case 'soundcloud':
      clips = await extractSoundCloud(resolved);
      break;
    case 'bilibili':
      clips = await extractBilibili(resolved, format);
      break;
    case 'rumble':
      clips = await extractRumble(resolved, format);
      break;
    case 'kick':
      clips = await extractKick(resolved);
      break;
  }

  if (clips.length === 0) {
    throw new Error('No compatible public media found for this post.');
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

async function extractX(link: URL, format: FormatPreference): Promise<MediaClip[]> {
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
  return parseXJson(data, format);
}

export function parseXJson(root: unknown, format: FormatPreference = 'auto'): MediaClip[] {
  if (!root || typeof root !== 'object') return [];
  const details = (root as Record<string, unknown>).mediaDetails;
  if (!Array.isArray(details)) return [];

  const out: MediaClip[] = [];
  for (const item of details) {
    if (out.length >= MAX_CLIPS) break;
    if (!item || typeof item !== 'object') continue;
    const rec = item as Record<string, unknown>;
    const videoInfo = rec.video_info as Record<string, unknown> | undefined;
    const variants = videoInfo?.variants;
    if (Array.isArray(variants)) {
      const best = pickBestXVariant(variants, format);
      if (best) {
        out.push(best);
        continue;
      }
    }
    const photoUrl = typeof rec.media_url_https === 'string' ? rec.media_url_https : '';
    if (photoUrl && isAllowedMediaUrl(photoUrl, 'x')) {
      const info = mimeAndExtForUrl(photoUrl, 'image');
      const origInfo = rec.original_info as Record<string, unknown> | undefined;
      out.push({
        kind: 'image',
        videoUrl: photoUrl,
        audioUrl: null,
        platform: 'x',
        mimeType: info.mimeType,
        ext: info.ext,
        width: typeof origInfo?.width === 'number' ? origInfo.width : undefined,
        height: typeof origInfo?.height === 'number' ? origInfo.height : undefined,
      });
    }
  }
  return out;
}

function pickBestXVariant(variants: unknown[], format: FormatPreference): MediaClip | null {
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
    const clip: MediaClip = {
      kind: 'video',
      videoUrl: rawUrl,
      audioUrl: null,
      platform: 'x',
      mimeType: 'video/mp4',
      ext: 'mp4',
      width,
      height,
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
  return format === 'hd' ? (bestAny ?? best720) : (best720 ?? bestAny);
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
    if (res.status === 403) {
      throw new Error(
        `Reddit returned HTTP ${res.status} on cloud IP (v.redd.it / i.redd.it direct links still work, or use the Android app)`,
      );
    }
    return null;
  }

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

async function extractReddit(link: URL, format: FormatPreference): Promise<MediaClip[]> {
  if (link.hostname === 'i.redd.it') {
    const raw = link.toString();
    if (!isAllowedMediaUrl(raw, 'reddit')) return [];
    const info = mimeAndExtForUrl(raw, 'image');
    return [{ kind: info.kind, videoUrl: raw, audioUrl: null, platform: 'reddit', mimeType: info.mimeType, ext: info.ext }];
  }

  const mpdUrl = await resolveRedditMpdUrl(link);
  if (mpdUrl && isAllowedMediaUrl(mpdUrl, 'reddit')) {
    const res = await fetch(mpdUrl, {
      headers: { 'User-Agent': BROWSER_UA, Accept: 'application/dash+xml, */*' },
      signal: AbortSignal.timeout(9000),
    });
    if (res.ok) {
      const xml = await res.text();
      const clip = parseRedditMpd(mpdUrl, xml, format);
      if (clip) return [clip];
    }
  }

  // Fallback to Reddit public post JSON for image posts & multi-image galleries.
  const id = redditPostId(link.pathname);
  if (!id) return [];
  const res = await fetch(`https://www.reddit.com/comments/${id}.json?raw_json=1`, {
    headers: { 'User-Agent': BROWSER_UA, Accept: 'application/json' },
    signal: AbortSignal.timeout(9000),
  });
  if (!res.ok) return [];
  const json = await res.json();
  return parseRedditPostJson(json);
}

export function parseRedditPostJson(root: unknown): MediaClip[] {
  const listings = Array.isArray(root) ? root : [];
  const first = listings[0] as Record<string, unknown> | undefined;
  const data = first?.data as Record<string, unknown> | undefined;
  const children = Array.isArray(data?.children) ? data.children : [];
  const post = (children[0] as Record<string, unknown> | undefined)?.data as Record<string, unknown> | undefined;
  if (!post) return [];

  const out: MediaClip[] = [];
  const gallery = post.gallery_data as { items?: Array<{ media_id?: string }> } | undefined;
  const meta = post.media_metadata as Record<string, { s?: { u?: string; gif?: string; mp4?: string; x?: number; y?: number } }> | undefined;
  if (Array.isArray(gallery?.items) && meta) {
    for (const gi of gallery.items) {
      if (out.length >= MAX_CLIPS) break;
      const entry = gi.media_id ? meta[gi.media_id] : undefined;
      const src = entry?.s?.mp4 || entry?.s?.gif || entry?.s?.u;
      if (!src) continue;
      const clean = src.replace(/&amp;/g, '&');
      if (!isAllowedMediaUrl(clean, 'reddit')) continue;
      const info = mimeAndExtForUrl(clean, entry?.s?.mp4 ? 'video' : 'image');
      out.push({
        kind: info.kind,
        videoUrl: clean,
        audioUrl: null,
        platform: 'reddit',
        mimeType: info.mimeType,
        ext: info.ext,
        width: entry?.s?.x,
        height: entry?.s?.y,
      });
    }
    if (out.length > 0) return out;
  }

  const direct = typeof post.url_overridden_by_dest === 'string' ? post.url_overridden_by_dest : typeof post.url === 'string' ? post.url : '';
  if (direct && isAllowedMediaUrl(direct, 'reddit')) {
    const info = mimeAndExtForUrl(direct, 'image');
    out.push({ kind: info.kind, videoUrl: direct, audioUrl: null, platform: 'reddit', mimeType: info.mimeType, ext: info.ext });
  }
  return out;
}

function getAttr(tag: string, name: string): string {
  const re = new RegExp(`\\b${name}="([^"]*)"`, 'i');
  const m = re.exec(tag);
  return m ? m[1] : '';
}

export function parseRedditMpd(
  mpdUrl: string,
  xml: string,
  format: FormatPreference = 'auto',
): MediaClip | null {
  let bestV720: { url: string; bw: number; w?: number; h?: number } | null = null;
  let bestVAny: { url: string; bw: number; w?: number; h?: number } | null = null;
  let bestAudio: { url: string; bw: number } | null = null;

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

  if (format === 'audio' && bestAudio) {
    return {
      kind: 'audio',
      videoUrl: bestAudio.url,
      audioUrl: null,
      platform: 'reddit',
      mimeType: 'audio/mp4',
      ext: 'm4a',
    };
  }

  const chosen = format === 'hd' ? (bestVAny ?? bestV720) : (bestV720 ?? bestVAny);
  if (!chosen) return null;
  return {
    kind: 'video',
    videoUrl: chosen.url,
    audioUrl: bestAudio ? bestAudio.url : null,
    platform: 'reddit',
    mimeType: 'video/mp4',
    ext: 'mp4',
    width: chosen.w,
    height: chosen.h,
  };
}

// ---- Pinterest ----

async function extractPinterest(link: URL, format: FormatPreference): Promise<MediaClip[]> {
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
  return parsePinterestJson(data, format);
}

export function parsePinterestJson(root: unknown, format: FormatPreference = 'auto'): MediaClip[] {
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
    const best = pickBestPinterestVariant(vl, format);
    if (best && !seen.has(best.videoUrl)) {
      seen.add(best.videoUrl);
      out.push(best);
    }
  }
  if (out.length > 0) return out;

  // Image Pin support
  const images = data.images as Record<string, { url?: string; width?: number; height?: number }> | undefined;
  const orig = images?.orig ?? (images ? Object.values(images)[0] : undefined);
  if (orig?.url && isAllowedMediaUrl(orig.url, 'pinterest')) {
    const info = mimeAndExtForUrl(orig.url, 'image');
    out.push({
      kind: 'image',
      videoUrl: orig.url,
      audioUrl: null,
      platform: 'pinterest',
      mimeType: info.mimeType,
      ext: info.ext,
      width: orig.width,
      height: orig.height,
    });
  }
  return out;
}

function pickBestPinterestVariant(
  videoList: Record<string, unknown>,
  format: FormatPreference,
): MediaClip | null {
  let best720: MediaClip | null = null;
  let best720Score = -Infinity;
  let bestAny: MediaClip | null = null;
  let bestAnyScore = -Infinity;
  let bestHls: MediaClip | null = null;

  for (const [key, val] of Object.entries(videoList)) {
    if (!val || typeof val !== 'object') continue;
    const fmt = val as Record<string, unknown>;
    const rawUrl = typeof fmt.url === 'string' ? fmt.url : '';
    if (!isAllowedMediaUrl(rawUrl, 'pinterest')) continue;
    const w = typeof fmt.width === 'number' ? fmt.width : 0;
    const h = typeof fmt.height === 'number' ? fmt.height : 0;

    if (rawUrl.toLowerCase().includes('.m3u8')) {
      if (!bestHls || key.toUpperCase().includes('HLSV4')) {
        bestHls = {
          kind: 'video',
          videoUrl: rawUrl,
          audioUrl: null,
          platform: 'pinterest',
          mimeType: 'video/mp4',
          ext: 'mp4',
          isHls: true,
          width: w || undefined,
          height: h || undefined,
        };
      }
      continue;
    }

    if (!rawUrl.toLowerCase().endsWith('.mp4')) continue;

    const shortSide = w > 0 && h > 0 ? Math.min(w, h) : Math.max(w, h);
    const pixels = w * h;
    const is720Key = key.toUpperCase() === 'V_720P';
    const is720Path = rawUrl.includes('/720p/');
    const expMatch = PIN_EXP.exec(key);
    const expRank = expMatch ? Number(expMatch[1]) : 0;

    const score =
      (format === 'hd' ? 0 : is720Key ? 4e12 : 0) +
      (format === 'hd' ? 0 : is720Path ? 2e12 : 0) +
      pixels * 100 +
      expRank;
    const clip: MediaClip = {
      kind: 'video',
      videoUrl: rawUrl,
      audioUrl: null,
      platform: 'pinterest',
      mimeType: 'video/mp4',
      ext: 'mp4',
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
  return format === 'hd' ? (bestAny ?? best720 ?? bestHls) : (best720 ?? bestAny ?? bestHls);
}

// ---- Instagram (single-shot stream-scan with early abort) ----

async function extractInstagram(link: URL, format: FormatPreference): Promise<MediaClip[]> {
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
  return parseInstagramPolarisJson(scriptJson, format);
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

export function parseInstagramPolarisJson(
  scriptJson: string,
  format: FormatPreference = 'auto',
): MediaClip[] {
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
      const rec = item as Record<string, unknown>;
      const best =
        pickBestMetaVideoVersion(rec?.video_versions, 'instagram', format) ??
        pickBestMetaImageVersion(rec?.image_versions2, 'instagram');
      if (best) out.push(best);
    }
    return out;
  }

  const best =
    pickBestMetaVideoVersion(info.video_versions, 'instagram', format) ??
    pickBestMetaImageVersion(info.image_versions2, 'instagram');
  if (best) out.push(best);
  return out;
}

function pickBestMetaVideoVersion(
  versions: unknown,
  platform: 'instagram' | 'threads',
  format: FormatPreference,
): MediaClip | null {
  if (!Array.isArray(versions) || versions.length === 0) return null;
  let best720: MediaClip | null = null;
  let best720Score = -Infinity;
  let bestAny: MediaClip | null = null;
  let bestAnyScore = -Infinity;

  for (let i = 0; i < versions.length; i++) {
    const v = versions[i] as Record<string, unknown> | undefined;
    if (!v || typeof v.url !== 'string') continue;
    if (!isAllowedMediaUrl(v.url, platform)) continue;

    const type = typeof v.type === 'number' ? v.type : 0;
    const w = typeof v.width === 'number' ? v.width : 0;
    const h = typeof v.height === 'number' ? v.height : 0;
    const shortSide = w > 0 && h > 0 ? Math.min(w, h) : 0;
    const score = (type === 101 ? 1e10 : 0) + w * h * 10 - i;
    const clip: MediaClip = {
      kind: 'video',
      videoUrl: v.url,
      audioUrl: null,
      platform,
      mimeType: 'video/mp4',
      ext: 'mp4',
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
  return format === 'hd' ? (bestAny ?? best720) : (best720 ?? bestAny);
}

function pickBestMetaImageVersion(
  imageVersions2: unknown,
  platform: 'instagram' | 'threads',
): MediaClip | null {
  if (!imageVersions2 || typeof imageVersions2 !== 'object') return null;
  const candidates = (imageVersions2 as { candidates?: unknown }).candidates;
  if (!Array.isArray(candidates) || candidates.length === 0) return null;
  let best: MediaClip | null = null;
  let bestPx = -1;
  for (const c of candidates) {
    if (!c || typeof c !== 'object') continue;
    const rec = c as Record<string, unknown>;
    const rawUrl = typeof rec.url === 'string' ? rec.url : '';
    if (!isAllowedMediaUrl(rawUrl, platform)) continue;
    const w = typeof rec.width === 'number' ? rec.width : 0;
    const h = typeof rec.height === 'number' ? rec.height : 0;
    const px = w * h;
    if (!best || px > bestPx) {
      bestPx = px;
      const info = mimeAndExtForUrl(rawUrl, 'image');
      best = {
        kind: 'image',
        videoUrl: rawUrl,
        audioUrl: null,
        platform,
        mimeType: info.mimeType,
        ext: info.ext,
        width: w || undefined,
        height: h || undefined,
      };
    }
  }
  return best;
}

// ---- YouTube (InnerTube IOS API — direct adaptive MP4/WebM + M4A/Opus) ----

async function extractYouTube(link: URL, format: FormatPreference): Promise<MediaClip[]> {
  const videoId = link.searchParams.get('v');
  if (!videoId) return [];
  const res = await fetch('https://www.youtube.com/youtubei/v1/player?prettyPrint=false', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'User-Agent': YT_IOS_UA,
    },
    body: JSON.stringify({
      videoId,
      contentCheckOk: true,
      racyCheckOk: true,
      context: {
        client: {
          clientName: 'IOS',
          clientVersion: '20.10.4',
          deviceMake: 'Apple',
          deviceModel: 'iPhone16,2',
          osName: 'iPhone',
          osVersion: '18.3.2.22D82',
          hl: 'en',
          gl: 'US',
        },
      },
    }),
    signal: AbortSignal.timeout(10000),
  });
  if (!res.ok) return [];
  const json = await res.json();
  return parseYouTubePlayerJson(json, format);
}

export function parseYouTubePlayerJson(
  root: unknown,
  format: FormatPreference = 'auto',
): MediaClip[] {
  if (!root || typeof root !== 'object') return [];
  const rec = root as Record<string, unknown>;
  const details = rec.videoDetails as Record<string, unknown> | undefined;
  if (details?.isLiveContent && details?.isLive) return [];

  const sd = rec.streamingData as Record<string, unknown> | undefined;
  if (!sd) return [];
  const progressive = Array.isArray(sd.formats) ? sd.formats : [];
  const adaptive = Array.isArray(sd.adaptiveFormats) ? sd.adaptiveFormats : [];

  let bestAudioM4a: { url: string; bw: number } | null = null;
  let bestAudioOpus: { url: string; bw: number } | null = null;
  let bestAvc720: { url: string; bw: number; w?: number; h?: number } | null = null;
  let bestAvcHd: { url: string; bw: number; w?: number; h?: number } | null = null;
  let bestWebm: { url: string; bw: number; w?: number; h?: number } | null = null;
  let bestProg720: { url: string; bw: number; w?: number; h?: number } | null = null;

  for (const item of progressive) {
    if (!item || typeof item !== 'object') continue;
    const f = item as Record<string, unknown>;
    const url = typeof f.url === 'string' ? f.url : '';
    const mime = typeof f.mimeType === 'string' ? f.mimeType.toLowerCase() : '';
    if (!url || !isAllowedMediaUrl(url, 'youtube')) continue;
    if (!mime.startsWith('video/mp4')) continue;
    const w = typeof f.width === 'number' ? f.width : 0;
    const h = typeof f.height === 'number' ? f.height : 0;
    const bw = typeof f.bitrate === 'number' ? f.bitrate : 0;
    const len = Number(f.contentLength || 0);
    if (len > MAX_MEDIA_BYTES) continue;
    const shortSide = w > 0 && h > 0 ? Math.min(w, h) : h;
    if (shortSide <= 720 && (!bestProg720 || bw > bestProg720.bw)) {
      bestProg720 = { url, bw, w: w || undefined, h: h || undefined };
    }
  }

  for (const item of adaptive) {
    if (!item || typeof item !== 'object') continue;
    const f = item as Record<string, unknown>;
    const url = typeof f.url === 'string' ? f.url : '';
    const mime = typeof f.mimeType === 'string' ? f.mimeType.toLowerCase() : '';
    if (!url || !isAllowedMediaUrl(url, 'youtube')) continue;
    const bw = typeof f.bitrate === 'number' ? f.bitrate : 0;
    const len = Number(f.contentLength || 0);
    if (len > MAX_MEDIA_BYTES) continue;

    if (mime.startsWith('audio/mp4') && mime.includes('mp4a')) {
      if (!bestAudioM4a || bw > bestAudioM4a.bw) bestAudioM4a = { url, bw };
    } else if (mime.startsWith('audio/webm')) {
      if (!bestAudioOpus || bw > bestAudioOpus.bw) bestAudioOpus = { url, bw };
    } else if (mime.startsWith('video/mp4') && (mime.includes('avc1') || mime.includes('h264'))) {
      const w = typeof f.width === 'number' ? f.width : 0;
      const h = typeof f.height === 'number' ? f.height : 0;
      const shortSide = w > 0 && h > 0 ? Math.min(w, h) : h;
      if (shortSide <= 720 && (!bestAvc720 || bw > bestAvc720.bw)) {
        bestAvc720 = { url, bw, w: w || undefined, h: h || undefined };
      }
      if (shortSide <= 1080 && (!bestAvcHd || bw > bestAvcHd.bw)) {
        bestAvcHd = { url, bw, w: w || undefined, h: h || undefined };
      }
    } else if (mime.startsWith('video/webm')) {
      const w = typeof f.width === 'number' ? f.width : 0;
      const h = typeof f.height === 'number' ? f.height : 0;
      const shortSide = w > 0 && h > 0 ? Math.min(w, h) : h;
      if (shortSide <= 1080 && (!bestWebm || bw > bestWebm.bw)) {
        bestWebm = { url, bw, w: w || undefined, h: h || undefined };
      }
    }
  }

  if (format === 'audio') {
    if (bestAudioM4a) {
      return [{
        kind: 'audio',
        videoUrl: bestAudioM4a.url,
        audioUrl: null,
        platform: 'youtube',
        mimeType: 'audio/mp4',
        ext: 'm4a',
      }];
    }
    if (bestAudioOpus) {
      return [{
        kind: 'audio',
        videoUrl: bestAudioOpus.url,
        audioUrl: null,
        platform: 'youtube',
        mimeType: 'audio/webm',
        ext: 'webm',
      }];
    }
    return [];
  }

  if (format === 'webm' && bestWebm) {
    return [{
      kind: 'video',
      videoUrl: bestWebm.url,
      audioUrl: bestAudioOpus?.url ?? null,
      platform: 'youtube',
      mimeType: 'video/webm',
      ext: 'webm',
      width: bestWebm.w,
      height: bestWebm.h,
    }];
  }

  if (format === 'hd' && bestAvcHd) {
    return [{
      kind: 'video',
      videoUrl: bestAvcHd.url,
      audioUrl: bestAudioM4a?.url ?? null,
      platform: 'youtube',
      mimeType: 'video/mp4',
      ext: 'mp4',
      width: bestAvcHd.w,
      height: bestAvcHd.h,
    }];
  }

  if (bestAvc720 && bestAudioM4a) {
    return [{
      kind: 'video',
      videoUrl: bestAvc720.url,
      audioUrl: bestAudioM4a.url,
      platform: 'youtube',
      mimeType: 'video/mp4',
      ext: 'mp4',
      width: bestAvc720.w,
      height: bestAvc720.h,
    }];
  }

  if (bestProg720) {
    return [{
      kind: 'video',
      videoUrl: bestProg720.url,
      audioUrl: null,
      platform: 'youtube',
      mimeType: 'video/mp4',
      ext: 'mp4',
      width: bestProg720.w,
      height: bestProg720.h,
    }];
  }

  if (bestAvcHd) {
    return [{
      kind: 'video',
      videoUrl: bestAvcHd.url,
      audioUrl: bestAudioM4a?.url ?? null,
      platform: 'youtube',
      mimeType: 'video/mp4',
      ext: 'mp4',
      width: bestAvcHd.w,
      height: bestAvcHd.h,
    }];
  }

  const hlsUrl = typeof sd.hlsManifestUrl === 'string' ? sd.hlsManifestUrl : '';
  if (hlsUrl && isAllowedMediaUrl(hlsUrl, 'youtube')) {
    return [{
      kind: 'video',
      videoUrl: hlsUrl,
      audioUrl: null,
      platform: 'youtube',
      mimeType: 'video/mp4',
      ext: 'mp4',
      isHls: true,
    }];
  }
  return [];
}

// ---- TikTok ----

async function extractTikTok(link: URL, format: FormatPreference): Promise<MediaClip[]> {
  const res = await fetch(link.toString(), {
    headers: {
      'User-Agent': BROWSER_UA,
      Accept: 'text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8',
      'Accept-Language': 'en-US,en;q=0.9',
    },
    signal: AbortSignal.timeout(10000),
  });
  if (!res.ok) return [];
  const html = await res.text();
  return parseTikTokHtml(html, format);
}

export function parseTikTokHtml(html: string, format: FormatPreference = 'auto'): MediaClip[] {
  const m =
    /<script[^>]*id="__UNIVERSAL_DATA_FOR_REHYDRATION__"[^>]*>([\s\S]*?)<\/script>/i.exec(html) ??
    /<script[^>]*id="SIGI_STATE"[^>]*>([\s\S]*?)<\/script>/i.exec(html);
  if (!m) return [];
  let parsed: unknown;
  try {
    parsed = JSON.parse(m[1].trim());
  } catch {
    return [];
  }
  const itemStruct = findKey(parsed, 'itemStruct') as Record<string, unknown> | null;
  if (!itemStruct) return [];

  if (format === 'audio') {
    const music = itemStruct.music as Record<string, unknown> | undefined;
    const playUrl = typeof music?.playUrl === 'string' ? music.playUrl : '';
    if (playUrl && isAllowedMediaUrl(playUrl, 'tiktok')) {
      const info = mimeAndExtForUrl(playUrl, 'audio');
      return [{
        kind: 'audio',
        videoUrl: playUrl,
        audioUrl: null,
        platform: 'tiktok',
        mimeType: info.mimeType === 'audio/mp4' && playUrl.includes('.mp3') ? 'audio/mpeg' : info.mimeType,
        ext: info.ext,
      }];
    }
  }

  // TikTok photo slideshow
  const imagePost = itemStruct.imagePost as { images?: Array<{ imageURL?: { urlList?: string[] }; imageWidth?: number; imageHeight?: number }> } | undefined;
  if (Array.isArray(imagePost?.images) && imagePost.images.length > 0) {
    const out: MediaClip[] = [];
    for (const img of imagePost.images) {
      if (out.length >= MAX_CLIPS) break;
      const urls = img.imageURL?.urlList ?? [];
      const chosen = urls.find((u) => isAllowedMediaUrl(u, 'tiktok'));
      if (!chosen) continue;
      const info = mimeAndExtForUrl(chosen, 'image');
      out.push({
        kind: 'image',
        videoUrl: chosen,
        audioUrl: null,
        platform: 'tiktok',
        mimeType: info.mimeType,
        ext: info.ext,
        width: img.imageWidth,
        height: img.imageHeight,
      });
    }
    if (out.length > 0) return out;
  }

  const video = itemStruct.video as Record<string, unknown> | undefined;
  if (!video) return [];
  const w = typeof video.width === 'number' ? video.width : undefined;
  const h = typeof video.height === 'number' ? video.height : undefined;

  const candidates: string[] = [];
  if (typeof video.playAddr === 'string') candidates.push(video.playAddr);
  if (typeof video.downloadAddr === 'string') candidates.push(video.downloadAddr);
  const bitrateInfo = Array.isArray(video.bitrateInfo) ? video.bitrateInfo : [];
  for (const bi of bitrateInfo) {
    const playAddr = (bi as { PlayAddr?: { UrlList?: string[] } })?.PlayAddr;
    if (Array.isArray(playAddr?.UrlList)) {
      for (const u of playAddr.UrlList) candidates.push(u);
    }
  }

  for (const u of candidates) {
    if (isAllowedMediaUrl(u, 'tiktok')) {
      return [{
        kind: 'video',
        videoUrl: u,
        audioUrl: null,
        platform: 'tiktok',
        mimeType: 'video/mp4',
        ext: 'mp4',
        width: w,
        height: h,
      }];
    }
  }
  return [];
}

// ---- Facebook ----

async function extractFacebook(link: URL, format: FormatPreference): Promise<MediaClip[]> {
  const res = await fetch(link.toString(), {
    headers: {
      'User-Agent': BROWSER_UA,
      Accept: 'text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8',
      'Accept-Language': 'en-US,en;q=0.9',
      'Sec-Fetch-Dest': 'document',
      'Sec-Fetch-Mode': 'navigate',
      'Sec-Fetch-Site': 'none',
    },
    signal: AbortSignal.timeout(10000),
  });
  if (!res.ok) return [];
  const html = await res.text();
  return parseFacebookHtml(html, format);
}

function unescapeJsonUrl(raw: string): string {
  return raw
    .replace(/\\\//g, '/')
    .replace(/\\u0026/gi, '&')
    .replace(/\\u003d/gi, '=')
    .replace(/&amp;/g, '&');
}

export function parseFacebookHtml(html: string, format: FormatPreference = 'auto'): MediaClip[] {
  const keys =
    format === 'hd'
      ? ['browser_native_hd_url', 'playable_url_quality_hd', 'browser_native_sd_url', 'playable_url']
      : ['browser_native_sd_url', 'playable_url', 'browser_native_hd_url', 'playable_url_quality_hd'];

  for (const key of keys) {
    const re = new RegExp(`"${key}"\\s*:\\s*"(https?:\\\\?/\\\\?/[^"]+)"`);
    const m = re.exec(html);
    if (m) {
      const candidate = unescapeJsonUrl(m[1]);
      if (isAllowedMediaUrl(candidate, 'facebook')) {
        return [{
          kind: 'video',
          videoUrl: candidate,
          audioUrl: null,
          platform: 'facebook',
          mimeType: 'video/mp4',
          ext: 'mp4',
        }];
      }
    }
  }

  const ogVideo = extractMetaContent(html, 'og:video') ?? extractMetaContent(html, 'og:video:secure_url');
  if (ogVideo && isAllowedMediaUrl(ogVideo, 'facebook')) {
    return [{
      kind: 'video',
      videoUrl: ogVideo,
      audioUrl: null,
      platform: 'facebook',
      mimeType: 'video/mp4',
      ext: 'mp4',
    }];
  }

  const ogImage = extractMetaContent(html, 'og:image');
  if (ogImage && isAllowedMediaUrl(ogImage, 'facebook')) {
    const info = mimeAndExtForUrl(ogImage, 'image');
    return [{
      kind: 'image',
      videoUrl: ogImage,
      audioUrl: null,
      platform: 'facebook',
      mimeType: info.mimeType,
      ext: info.ext,
    }];
  }
  return [];
}

// ---- Threads ----

async function extractThreads(link: URL, format: FormatPreference): Promise<MediaClip[]> {
  const res = await fetch(link.toString(), {
    headers: {
      'User-Agent': BROWSER_UA,
      Accept: 'text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8',
      'Accept-Language': 'en-US,en;q=0.9',
      'Sec-Fetch-Dest': 'document',
      'Sec-Fetch-Mode': 'navigate',
    },
    signal: AbortSignal.timeout(10000),
  });
  if (!res.ok) return [];
  const html = await res.text();
  return parseThreadsHtml(html, format);
}

export function parseThreadsHtml(html: string, format: FormatPreference = 'auto'): MediaClip[] {
  const scriptRe = /<script[^>]*type="application\/json"[^>]*>([\s\S]*?)<\/script>/gi;
  let sm: RegExpExecArray | null;
  while ((sm = scriptRe.exec(html)) !== null) {
    const body = sm[1];
    if (!body.includes('"video_versions"') && !body.includes('"carousel_media"') && !body.includes('"image_versions2"')) {
      continue;
    }
    let parsed: unknown;
    try {
      parsed = JSON.parse(body.trim());
    } catch {
      continue;
    }
    const post = (findKey(parsed, 'post') ?? parsed) as Record<string, unknown> | null;
    if (!post || typeof post !== 'object') continue;
    const out: MediaClip[] = [];
    if (Array.isArray(post.carousel_media) && post.carousel_media.length > 0) {
      for (const item of post.carousel_media) {
        if (out.length >= MAX_CLIPS) break;
        const rec = item as Record<string, unknown>;
        const clip =
          pickBestMetaVideoVersion(rec.video_versions, 'threads', format) ??
          pickBestMetaImageVersion(rec.image_versions2, 'threads');
        if (clip) out.push(clip);
      }
      if (out.length > 0) return out;
    }
    const single =
      pickBestMetaVideoVersion(post.video_versions, 'threads', format) ??
      pickBestMetaImageVersion(post.image_versions2, 'threads');
    if (single) return [single];
  }

  const ogVideo = extractMetaContent(html, 'og:video');
  if (ogVideo && isAllowedMediaUrl(ogVideo, 'threads')) {
    return [{ kind: 'video', videoUrl: ogVideo, audioUrl: null, platform: 'threads', mimeType: 'video/mp4', ext: 'mp4' }];
  }
  const ogImg = extractMetaContent(html, 'og:image');
  if (ogImg && isAllowedMediaUrl(ogImg, 'threads')) {
    const info = mimeAndExtForUrl(ogImg, 'image');
    return [{ kind: 'image', videoUrl: ogImg, audioUrl: null, platform: 'threads', mimeType: info.mimeType, ext: info.ext }];
  }
  return [];
}

// ---- Bluesky (public ATProto getPostThread + direct MP4 getBlob / CDN images) ----

async function extractBluesky(link: URL, format: FormatPreference): Promise<MediaClip[]> {
  const m = BSKY_PATH.exec(link.pathname);
  if (!m) return [];
  const actor = decodeURIComponent(m[1]);
  const rkey = m[2];
  const atUri = `at://${actor}/app.bsky.feed.post/${rkey}`;
  const url = `https://public.api.bsky.app/xrpc/app.bsky.feed.getPostThread?uri=${encodeURIComponent(atUri)}&depth=0`;
  const res = await fetch(url, {
    headers: { 'User-Agent': BROWSER_UA, Accept: 'application/json' },
    signal: AbortSignal.timeout(9000),
  });
  if (!res.ok) return [];
  const data = await res.json();
  return parseBlueskyThreadJson(data, format);
}

export function parseBlueskyThreadJson(root: unknown, format: FormatPreference = 'auto'): MediaClip[] {
  if (!root || typeof root !== 'object') return [];
  const thread = (root as Record<string, unknown>).thread as Record<string, unknown> | undefined;
  const post = thread?.post as Record<string, unknown> | undefined;
  if (!post) return [];
  const author = post.author as Record<string, unknown> | undefined;
  const did = typeof author?.did === 'string' ? author.did : '';
  const embed = post.embed as Record<string, unknown> | undefined;
  if (!embed) return [];
  return extractBlueskyEmbed(embed, did, format);
}

function extractBlueskyEmbed(
  embed: Record<string, unknown>,
  did: string,
  format: FormatPreference,
): MediaClip[] {
  const type = typeof embed.$type === 'string' ? embed.$type : '';
  if (type === 'app.bsky.embed.recordWithMedia#view' && embed.media && typeof embed.media === 'object') {
    const mediaClips = extractBlueskyEmbed(embed.media as Record<string, unknown>, did, format);
    if (mediaClips.length > 0) return mediaClips;
  }

  if (type === 'app.bsky.embed.video#view') {
    const cid = typeof embed.cid === 'string' ? embed.cid : '';
    const playlist = typeof embed.playlist === 'string' ? embed.playlist : '';
    const ar = embed.aspectRatio as { width?: number; height?: number } | undefined;
    if (did && cid) {
      const blobUrl = `https://bsky.social/xrpc/com.atproto.sync.getBlob?did=${encodeURIComponent(did)}&cid=${encodeURIComponent(cid)}`;
      if (isAllowedMediaUrl(blobUrl, 'bluesky')) {
        return [{
          kind: 'video',
          videoUrl: blobUrl,
          audioUrl: null,
          platform: 'bluesky',
          mimeType: 'video/mp4',
          ext: 'mp4',
          width: ar?.width,
          height: ar?.height,
        }];
      }
    }
    if (playlist && isAllowedMediaUrl(playlist, 'bluesky')) {
      return [{
        kind: 'video',
        videoUrl: playlist,
        audioUrl: null,
        platform: 'bluesky',
        mimeType: 'video/mp4',
        ext: 'mp4',
        isHls: true,
        width: ar?.width,
        height: ar?.height,
      }];
    }
  }

  if (type === 'app.bsky.embed.images#view' && Array.isArray(embed.images)) {
    const out: MediaClip[] = [];
    for (const img of embed.images) {
      if (out.length >= MAX_CLIPS) break;
      const rec = img as Record<string, unknown>;
      const full = typeof rec.fullsize === 'string' ? rec.fullsize : '';
      if (!full || !isAllowedMediaUrl(full, 'bluesky')) continue;
      const ar = rec.aspectRatio as { width?: number; height?: number } | undefined;
      const info = mimeAndExtForUrl(full, 'image');
      out.push({
        kind: 'image',
        videoUrl: full,
        audioUrl: null,
        platform: 'bluesky',
        mimeType: info.mimeType,
        ext: info.ext,
        width: ar?.width,
        height: ar?.height,
      });
    }
    return out;
  }

  if (type === 'app.bsky.embed.external#view') {
    const ext = embed.external as Record<string, unknown> | undefined;
    const uri = typeof ext?.uri === 'string' ? ext.uri : '';
    if (uri && isAllowedMediaUrl(uri, 'bluesky')) {
      const info = mimeAndExtForUrl(uri, format === 'gif' ? 'image' : 'video');
      return [{
        kind: info.kind,
        videoUrl: uri,
        audioUrl: null,
        platform: 'bluesky',
        mimeType: info.mimeType,
        ext: info.ext,
      }];
    }
  }
  return [];
}

// ---- Vimeo ----

async function extractVimeo(link: URL, format: FormatPreference): Promise<MediaClip[]> {
  const m = VIMEO_PATH.exec(link.pathname);
  if (!m) return [];
  const id = m[1];
  const hash = m[2];
  const cfgUrl = hash
    ? `https://player.vimeo.com/video/${id}/config?h=${hash}`
    : `https://player.vimeo.com/video/${id}/config`;
  const res = await fetch(cfgUrl, {
    headers: { 'User-Agent': BROWSER_UA, Accept: 'application/json', Referer: 'https://vimeo.com/' },
    signal: AbortSignal.timeout(9000),
  });
  if (!res.ok) return [];
  const json = await res.json();
  return parseVimeoConfigJson(json, format);
}

export function parseVimeoConfigJson(root: unknown, format: FormatPreference = 'auto'): MediaClip[] {
  if (!root || typeof root !== 'object') return [];
  const req = (root as Record<string, unknown>).request as Record<string, unknown> | undefined;
  const files = req?.files as Record<string, unknown> | undefined;
  if (!files) return [];

  const progressive = Array.isArray(files.progressive) ? files.progressive : [];
  let best720: MediaClip | null = null;
  let best720Px = -1;
  let bestAny: MediaClip | null = null;
  let bestAnyPx = -1;

  for (const p of progressive) {
    if (!p || typeof p !== 'object') continue;
    const rec = p as Record<string, unknown>;
    const rawUrl = typeof rec.url === 'string' ? rec.url : '';
    if (!rawUrl || !isAllowedMediaUrl(rawUrl, 'vimeo')) continue;
    const w = typeof rec.width === 'number' ? rec.width : 0;
    const h = typeof rec.height === 'number' ? rec.height : 0;
    const shortSide = w > 0 && h > 0 ? Math.min(w, h) : h;
    const px = w * h;
    const clip: MediaClip = {
      kind: 'video',
      videoUrl: rawUrl,
      audioUrl: null,
      platform: 'vimeo',
      mimeType: 'video/mp4',
      ext: 'mp4',
      width: w || undefined,
      height: h || undefined,
    };
    if (shortSide <= 720 && px > best720Px) {
      best720Px = px;
      best720 = clip;
    }
    if (px > bestAnyPx) {
      bestAnyPx = px;
      bestAny = clip;
    }
  }

  const chosen = format === 'hd' ? (bestAny ?? best720) : (best720 ?? bestAny);
  if (chosen) return [chosen];

  const hls = files.hls as { default_cdn?: string; cdns?: Record<string, { url?: string; avc_url?: string }> } | undefined;
  const cdns = hls?.cdns;
  if (cdns && typeof cdns === 'object') {
    const preferred = hls.default_cdn ? cdns[hls.default_cdn] : Object.values(cdns)[0];
    const hlsUrl = preferred?.avc_url || preferred?.url || Object.values(cdns).map((c) => c?.avc_url || c?.url).find(Boolean);
    if (hlsUrl && isAllowedMediaUrl(hlsUrl, 'vimeo')) {
      return [{
        kind: 'video',
        videoUrl: hlsUrl,
        audioUrl: null,
        platform: 'vimeo',
        mimeType: 'video/mp4',
        ext: 'mp4',
        isHls: true,
      }];
    }
  }
  return [];
}

// ---- Twitch Clips (Public GQL) ----

async function extractTwitch(link: URL, format: FormatPreference): Promise<MediaClip[]> {
  if (link.hostname !== 'clips.twitch.tv') return [];
  const m = TWITCH_CLIP_PATH.exec(link.pathname);
  if (!m) return [];
  const slug = m[1];
  const res = await fetch('https://gql.twitch.tv/gql', {
    method: 'POST',
    headers: {
      'Client-ID': 'kimne78kx3ncx6brgo4mv6wki5h1ko',
      'Content-Type': 'application/json',
      'User-Agent': BROWSER_UA,
    },
    body: JSON.stringify([
      {
        operationName: 'VideoAccessToken_Clip',
        variables: { slug },
        extensions: {
          persistedQuery: {
            version: 1,
            sha256Hash: '36b89d2507fce29e5ca551df756d27c1cfe079e2609642b4390aa4c35796eb11',
          },
        },
      },
    ]),
    signal: AbortSignal.timeout(9000),
  });
  if (!res.ok) return [];
  const json = await res.json();
  return parseTwitchClipJson(json, format);
}

export function parseTwitchClipJson(root: unknown, format: FormatPreference = 'auto'): MediaClip[] {
  const arr = Array.isArray(root) ? root : [root];
  const data = (arr[0] as Record<string, unknown> | undefined)?.data as Record<string, unknown> | undefined;
  const clip = data?.clip as Record<string, unknown> | undefined;
  if (!clip) return [];
  const token = clip.playbackAccessToken as { signature?: string; value?: string } | undefined;
  const qualities = Array.isArray(clip.videoQualities) ? clip.videoQualities : [];
  if (!token?.signature || !token?.value || qualities.length === 0) return [];

  let best720: MediaClip | null = null;
  let best720Q = -1;
  let bestAny: MediaClip | null = null;
  let bestAnyQ = -1;

  for (const q of qualities) {
    if (!q || typeof q !== 'object') continue;
    const rec = q as Record<string, unknown>;
    const src = typeof rec.sourceURL === 'string' ? rec.sourceURL : '';
    if (!src) continue;
    const sep = src.includes('?') ? '&' : '?';
    const signed = `${src}${sep}sig=${encodeURIComponent(token.signature)}&token=${encodeURIComponent(token.value)}`;
    if (!isAllowedMediaUrl(signed, 'twitch')) continue;
    const height = Number(rec.quality) || 0;
    const item: MediaClip = {
      kind: 'video',
      videoUrl: signed,
      audioUrl: null,
      platform: 'twitch',
      mimeType: 'video/mp4',
      ext: 'mp4',
      height: height || undefined,
    };
    if (height <= 720 && height > best720Q) {
      best720Q = height;
      best720 = item;
    }
    if (height > bestAnyQ) {
      bestAnyQ = height;
      bestAny = item;
    }
  }
  const chosen = format === 'hd' ? (bestAny ?? best720) : (best720 ?? bestAny);
  return chosen ? [chosen] : [];
}

// ---- Snapchat ----

async function extractSnapchat(link: URL): Promise<MediaClip[]> {
  const res = await fetch(link.toString(), {
    headers: { 'User-Agent': BROWSER_UA, Accept: 'text/html,*/*;q=0.8' },
    signal: AbortSignal.timeout(9000),
  });
  if (!res.ok) return [];
  const html = await res.text();
  return parseSnapchatHtml(html);
}

export function parseSnapchatHtml(html: string): MediaClip[] {
  const m = /<script[^>]*id="__NEXT_DATA__"[^>]*>([\s\S]*?)<\/script>/i.exec(html);
  if (m) {
    try {
      const parsed = JSON.parse(m[1].trim());
      const contentUrl = findKey(parsed, 'contentUrl');
      if (typeof contentUrl === 'string' && isAllowedMediaUrl(contentUrl, 'snapchat')) {
        const info = mimeAndExtForUrl(contentUrl, 'video');
        return [{ kind: info.kind, videoUrl: contentUrl, audioUrl: null, platform: 'snapchat', mimeType: info.mimeType, ext: info.ext }];
      }
      const mediaUrl = findKey(parsed, 'mediaUrl');
      if (typeof mediaUrl === 'string' && isAllowedMediaUrl(mediaUrl, 'snapchat')) {
        const info = mimeAndExtForUrl(mediaUrl, 'video');
        return [{ kind: info.kind, videoUrl: mediaUrl, audioUrl: null, platform: 'snapchat', mimeType: info.mimeType, ext: info.ext }];
      }
    } catch {
      // Fall through to OpenGraph
    }
  }
  const ogVideo = extractMetaContent(html, 'og:video');
  if (ogVideo && isAllowedMediaUrl(ogVideo, 'snapchat')) {
    return [{ kind: 'video', videoUrl: ogVideo, audioUrl: null, platform: 'snapchat', mimeType: 'video/mp4', ext: 'mp4' }];
  }
  const ogImage = extractMetaContent(html, 'og:image');
  if (ogImage && isAllowedMediaUrl(ogImage, 'snapchat')) {
    const info = mimeAndExtForUrl(ogImage, 'image');
    return [{ kind: 'image', videoUrl: ogImage, audioUrl: null, platform: 'snapchat', mimeType: info.mimeType, ext: info.ext }];
  }
  return [];
}

// ---- Dailymotion ----

async function extractDailymotion(link: URL, format: FormatPreference): Promise<MediaClip[]> {
  const m = DM_PATH.exec(link.pathname);
  if (!m) return [];
  const id = m[1];
  const res = await fetch(`https://www.dailymotion.com/player/metadata/video/${id}`, {
    headers: { 'User-Agent': BROWSER_UA, Accept: 'application/json' },
    signal: AbortSignal.timeout(9000),
  });
  if (!res.ok) return [];
  const json = await res.json();
  return parseDailymotionJson(json, format);
}

export function parseDailymotionJson(root: unknown, format: FormatPreference = 'auto'): MediaClip[] {
  if (!root || typeof root !== 'object') return [];
  const qualities = (root as Record<string, unknown>).qualities as Record<string, unknown[]> | undefined;
  if (!qualities || typeof qualities !== 'object') return [];

  let bestMp4720: MediaClip | null = null;
  let bestMp4720H = -1;
  let bestMp4Any: MediaClip | null = null;
  let bestMp4AnyH = -1;
  let bestHls: MediaClip | null = null;

  for (const [qKey, entries] of Object.entries(qualities)) {
    if (!Array.isArray(entries)) continue;
    const h = Number(qKey) || 0;
    for (const e of entries) {
      if (!e || typeof e !== 'object') continue;
      const rec = e as Record<string, unknown>;
      const type = typeof rec.type === 'string' ? rec.type.toLowerCase() : '';
      const rawUrl = typeof rec.url === 'string' ? rec.url : '';
      if (!rawUrl || !isAllowedMediaUrl(rawUrl, 'dailymotion')) continue;

      if (type === 'video/mp4') {
        const clip: MediaClip = {
          kind: 'video',
          videoUrl: rawUrl,
          audioUrl: null,
          platform: 'dailymotion',
          mimeType: 'video/mp4',
          ext: 'mp4',
          height: h || undefined,
        };
        if (h <= 720 && h > bestMp4720H) {
          bestMp4720H = h;
          bestMp4720 = clip;
        }
        if (h > bestMp4AnyH) {
          bestMp4AnyH = h;
          bestMp4Any = clip;
        }
      } else if ((type.includes('mpegurl') || rawUrl.includes('.m3u8')) && !bestHls) {
        bestHls = {
          kind: 'video',
          videoUrl: rawUrl,
          audioUrl: null,
          platform: 'dailymotion',
          mimeType: 'video/mp4',
          ext: 'mp4',
          isHls: true,
        };
      }
    }
  }
  const chosen = format === 'hd' ? (bestMp4Any ?? bestMp4720 ?? bestHls) : (bestMp4720 ?? bestMp4Any ?? bestHls);
  return chosen ? [chosen] : [];
}

// ---- LinkedIn ----

async function extractLinkedIn(link: URL, format: FormatPreference): Promise<MediaClip[]> {
  const res = await fetch(link.toString(), {
    headers: { 'User-Agent': BROWSER_UA, Accept: 'text/html,*/*;q=0.8' },
    signal: AbortSignal.timeout(9000),
  });
  if (!res.ok) return [];
  const html = await res.text();
  return parseLinkedInHtml(html, format);
}

export function parseLinkedInHtml(html: string, format: FormatPreference = 'auto'): MediaClip[] {
  const ds = /data-sources="([^"]+)"/i.exec(html);
  if (ds) {
    try {
      const decoded = ds[1].replace(/&quot;/g, '"').replace(/&amp;/g, '&');
      const arr = JSON.parse(decoded) as Array<{ src?: string; type?: string; 'data-bitrate'?: number }>;
      if (Array.isArray(arr)) {
        let best: MediaClip | null = null;
        let bestBr = -1;
        for (const item of arr) {
          if (!item?.src || !isAllowedMediaUrl(item.src, 'linkedin')) continue;
          const br = Number(item['data-bitrate']) || 0;
          if (!best || (format === 'hd' ? br > bestBr : br > bestBr && br <= 3_500_000)) {
            bestBr = br;
            best = {
              kind: 'video',
              videoUrl: item.src,
              audioUrl: null,
              platform: 'linkedin',
              mimeType: 'video/mp4',
              ext: 'mp4',
            };
          }
        }
        if (best) return [best];
      }
    } catch {
      // Fall through to OG
    }
  }
  const ogVideo = extractMetaContent(html, 'og:video');
  if (ogVideo && isAllowedMediaUrl(ogVideo, 'linkedin')) {
    return [{ kind: 'video', videoUrl: ogVideo, audioUrl: null, platform: 'linkedin', mimeType: 'video/mp4', ext: 'mp4' }];
  }
  const ogImg = extractMetaContent(html, 'og:image');
  if (ogImg && isAllowedMediaUrl(ogImg, 'linkedin')) {
    const info = mimeAndExtForUrl(ogImg, 'image');
    return [{ kind: 'image', videoUrl: ogImg, audioUrl: null, platform: 'linkedin', mimeType: info.mimeType, ext: info.ext }];
  }
  return [];
}

// ---- Streamable ----

async function extractStreamable(link: URL, format: FormatPreference): Promise<MediaClip[]> {
  const m = STREAMABLE_PATH.exec(link.pathname);
  if (!m) return [];
  const res = await fetch(`https://api.streamable.com/videos/${m[1]}`, {
    headers: { 'User-Agent': BROWSER_UA, Accept: 'application/json' },
    signal: AbortSignal.timeout(9000),
  });
  if (!res.ok) return [];
  const json = await res.json();
  return parseStreamableJson(json, format);
}

export function parseStreamableJson(root: unknown, format: FormatPreference = 'auto'): MediaClip[] {
  if (!root || typeof root !== 'object') return [];
  const files = (root as Record<string, unknown>).files as Record<string, { url?: string; width?: number; height?: number }> | undefined;
  if (!files) return [];
  const order = format === 'hd' ? ['mp4', 'mp4-mobile'] : ['mp4-mobile', 'mp4'];
  for (const key of order) {
    const entry = files[key];
    let url = entry?.url ?? '';
    if (url.startsWith('//')) url = 'https:' + url;
    if (url && isAllowedMediaUrl(url, 'streamable')) {
      return [{
        kind: 'video',
        videoUrl: url,
        audioUrl: null,
        platform: 'streamable',
        mimeType: 'video/mp4',
        ext: 'mp4',
        width: entry?.width,
        height: entry?.height,
      }];
    }
  }
  return [];
}

// ---- Imgur ----

async function extractImgur(link: URL, format: FormatPreference): Promise<MediaClip[]> {
  if (link.hostname === 'i.imgur.com') {
    let raw = link.toString();
    if (raw.toLowerCase().endsWith('.gifv')) {
      raw = raw.slice(0, -5) + (format === 'gif' ? '.gif' : '.mp4');
    }
    if (!isAllowedMediaUrl(raw, 'imgur')) return [];
    const info = mimeAndExtForUrl(raw, 'image');
    return [{ kind: info.kind, videoUrl: raw, audioUrl: null, platform: 'imgur', mimeType: info.mimeType, ext: info.ext }];
  }

  const res = await fetch(link.toString(), {
    headers: { 'User-Agent': BROWSER_UA, Accept: 'text/html,*/*;q=0.8' },
    signal: AbortSignal.timeout(9000),
  });
  if (!res.ok) return [];
  const html = await res.text();
  return parseImgurHtml(html, format);
}

export function parseImgurHtml(html: string, format: FormatPreference = 'auto'): MediaClip[] {
  const out: MediaClip[] = [];
  const postData = /window\.postDataJSON\s*=\s*"((?:[^"\\]|\\.)*)"/.exec(html);
  if (postData) {
    try {
      const jsonStr = JSON.parse(`"${postData[1]}"`) as string;
      const parsed = JSON.parse(jsonStr) as { media?: Array<{ url?: string; type?: string; ext?: string; width?: number; height?: number }> };
      if (Array.isArray(parsed.media)) {
        for (const item of parsed.media) {
          if (out.length >= MAX_CLIPS) break;
          let url = typeof item.url === 'string' ? item.url : '';
          if (format === 'gif' && url.endsWith('.mp4')) {
            url = url.slice(0, -4) + '.gif';
          }
          if (!url || !isAllowedMediaUrl(url, 'imgur')) continue;
          const info = mimeAndExtForUrl(url, item.type === 'video' ? 'video' : 'image');
          out.push({
            kind: info.kind,
            videoUrl: url,
            audioUrl: null,
            platform: 'imgur',
            mimeType: info.mimeType,
            ext: info.ext,
            width: item.width,
            height: item.height,
          });
        }
        if (out.length > 0) return out;
      }
    } catch {
      // Fall through to OG
    }
  }

  const ogVideo = extractMetaContent(html, 'og:video') ?? extractMetaContent(html, 'og:video:secure_url');
  if (ogVideo && format !== 'gif' && isAllowedMediaUrl(ogVideo, 'imgur')) {
    return [{ kind: 'video', videoUrl: ogVideo, audioUrl: null, platform: 'imgur', mimeType: 'video/mp4', ext: 'mp4' }];
  }
  const ogImg = extractMetaContent(html, 'og:image');
  if (ogImg && isAllowedMediaUrl(ogImg, 'imgur')) {
    const info = mimeAndExtForUrl(ogImg, 'image');
    return [{ kind: 'image', videoUrl: ogImg, audioUrl: null, platform: 'imgur', mimeType: info.mimeType, ext: info.ext }];
  }
  return [];
}

// ---- Tumblr ----

async function extractTumblr(link: URL, format: FormatPreference): Promise<MediaClip[]> {
  const res = await fetch(link.toString(), {
    headers: { 'User-Agent': BROWSER_UA, Accept: 'text/html,*/*;q=0.8' },
    signal: AbortSignal.timeout(9000),
  });
  if (!res.ok) return [];
  const html = await res.text();
  return parseTumblrHtml(html, format);
}

export function parseTumblrHtml(html: string, format: FormatPreference = 'auto'): MediaClip[] {
  const ogVideo = extractMetaContent(html, 'og:video') ?? extractMetaContent(html, 'og:video:secure_url');
  if (ogVideo && format !== 'gif' && isAllowedMediaUrl(ogVideo, 'tumblr')) {
    return [{ kind: 'video', videoUrl: ogVideo, audioUrl: null, platform: 'tumblr', mimeType: 'video/mp4', ext: 'mp4' }];
  }

  const videoMatches = html.match(/https:\/\/va\.media\.tumblr\.com\/[^\s"'<>\\]+\.mp4/gi) ?? [];
  for (const v of videoMatches) {
    if (isAllowedMediaUrl(v, 'tumblr')) {
      return [{ kind: 'video', videoUrl: v, audioUrl: null, platform: 'tumblr', mimeType: 'video/mp4', ext: 'mp4' }];
    }
  }

  const ogImg = extractMetaContent(html, 'og:image');
  if (ogImg && isAllowedMediaUrl(ogImg, 'tumblr')) {
    const info = mimeAndExtForUrl(ogImg, 'image');
    return [{ kind: 'image', videoUrl: ogImg, audioUrl: null, platform: 'tumblr', mimeType: info.mimeType, ext: info.ext }];
  }
  return [];
}

// ---- Giphy ----

export function extractGiphy(link: URL, format: FormatPreference = 'auto'): MediaClip[] {
  const m = GIPHY_PATH.exec(link.pathname);
  if (!m) return [];
  const id = m[1];
  if (format === 'gif') {
    return [{
      kind: 'image',
      videoUrl: `https://media.giphy.com/media/${id}/giphy.gif`,
      audioUrl: null,
      platform: 'giphy',
      mimeType: 'image/gif',
      ext: 'gif',
    }];
  }
  return [{
    kind: 'video',
    videoUrl: `https://media.giphy.com/media/${id}/giphy.mp4`,
    audioUrl: null,
    platform: 'giphy',
    mimeType: 'video/mp4',
    ext: 'mp4',
  }];
}

// ---- Tenor ----

async function extractTenor(link: URL, format: FormatPreference): Promise<MediaClip[]> {
  if (link.hostname !== 'tenor.com') {
    const raw = link.toString();
    if (!isAllowedMediaUrl(raw, 'tenor')) return [];
    const info = mimeAndExtForUrl(raw, 'video');
    return [{ kind: info.kind, videoUrl: raw, audioUrl: null, platform: 'tenor', mimeType: info.mimeType, ext: info.ext }];
  }
  const res = await fetch(link.toString(), {
    headers: { 'User-Agent': BROWSER_UA, Accept: 'text/html,*/*;q=0.8' },
    signal: AbortSignal.timeout(9000),
  });
  if (!res.ok) return [];
  const html = await res.text();
  return parseTenorHtml(html, format);
}

export function parseTenorHtml(html: string, format: FormatPreference = 'auto'): MediaClip[] {
  const ogVideo = extractMetaContent(html, 'og:video') ?? extractMetaContent(html, 'og:video:secure_url');
  const ogImg = extractMetaContent(html, 'og:image');
  if (format === 'gif' && ogImg && isAllowedMediaUrl(ogImg, 'tenor')) {
    const info = mimeAndExtForUrl(ogImg, 'image');
    return [{ kind: 'image', videoUrl: ogImg, audioUrl: null, platform: 'tenor', mimeType: info.mimeType, ext: info.ext }];
  }
  if (ogVideo && isAllowedMediaUrl(ogVideo, 'tenor')) {
    return [{ kind: 'video', videoUrl: ogVideo, audioUrl: null, platform: 'tenor', mimeType: 'video/mp4', ext: 'mp4' }];
  }
  if (ogImg && isAllowedMediaUrl(ogImg, 'tenor')) {
    const info = mimeAndExtForUrl(ogImg, 'image');
    return [{ kind: 'image', videoUrl: ogImg, audioUrl: null, platform: 'tenor', mimeType: info.mimeType, ext: info.ext }];
  }
  return [];
}

// ---- SoundCloud ----

async function extractSoundCloud(link: URL): Promise<MediaClip[]> {
  const res = await fetch(link.toString(), {
    headers: { 'User-Agent': BROWSER_UA, Accept: 'text/html,*/*;q=0.8' },
    signal: AbortSignal.timeout(10000),
  });
  if (!res.ok) return [];
  const html = await res.text();
  const parsed = parseSoundCloudHydration(html);
  if (!parsed) return [];

  // Fetch public client_id from SoundCloud's JS bundle to resolve the progressive MP3 stream.
  let clientId = parsed.clientId;
  if (!clientId) {
    for (const scriptUrl of parsed.scriptUrls.slice(-3).reverse()) {
      if (!isAllowedMediaUrl(scriptUrl, 'soundcloud')) continue;
      const sr = await fetch(scriptUrl, { headers: { 'User-Agent': BROWSER_UA }, signal: AbortSignal.timeout(6000) });
      if (!sr.ok) continue;
      const js = await sr.text();
      const cm = /client_id\s*[:=]\s*["']([A-Za-z0-9]{24,40})["']/.exec(js);
      if (cm) {
        clientId = cm[1];
        break;
      }
    }
  }
  if (!clientId) return [];

  const sep = parsed.transcodingUrl.includes('?') ? '&' : '?';
  const tr = await fetch(`${parsed.transcodingUrl}${sep}client_id=${encodeURIComponent(clientId)}`, {
    headers: { 'User-Agent': BROWSER_UA, Accept: 'application/json' },
    signal: AbortSignal.timeout(8000),
  });
  if (!tr.ok) return [];
  const tJson = (await tr.json()) as { url?: string };
  if (!tJson.url || !isAllowedMediaUrl(tJson.url, 'soundcloud')) return [];
  return [{
    kind: 'audio',
    videoUrl: tJson.url,
    audioUrl: null,
    platform: 'soundcloud',
    mimeType: parsed.mimeType,
    ext: parsed.ext,
  }];
}

export function parseSoundCloudHydration(html: string): {
  transcodingUrl: string;
  mimeType: string;
  ext: string;
  scriptUrls: string[];
  clientId?: string;
} | null {
  const hyd = /window\.__sc_hydration\s*=\s*(\[[\s\S]*?\]);/.exec(html);
  if (!hyd) return null;
  let items: unknown;
  try {
    items = JSON.parse(hyd[1]);
  } catch {
    return null;
  }
  if (!Array.isArray(items)) return null;

  let transcodingUrl = '';
  let mimeType = 'audio/mpeg';
  let ext = 'mp3';
  for (const entry of items) {
    const rec = entry as { hydratable?: string; data?: { media?: { transcodings?: Array<{ url?: string; format?: { protocol?: string; mime_type?: string } }> } } };
    if (rec.hydratable !== 'sound') continue;
    const trans = rec.data?.media?.transcodings ?? [];
    const progressive = trans.find((t) => t.format?.protocol === 'progressive' && t.url);
    if (progressive?.url) {
      transcodingUrl = progressive.url;
      if (progressive.format?.mime_type?.includes('ogg')) {
        mimeType = 'audio/ogg';
        ext = 'ogg';
      }
      break;
    }
  }
  if (!transcodingUrl) return null;

  const scriptUrls: string[] = [];
  const sre = /<script[^>]+src="(https:\/\/a-v2\.sndcdn\.com\/assets\/[^"]+\.js)"/gi;
  let sm: RegExpExecArray | null;
  while ((sm = sre.exec(html)) !== null) {
    scriptUrls.push(sm[1]);
  }
  return { transcodingUrl, mimeType, ext, scriptUrls };
}

// ---- Bilibili ----

async function extractBilibili(link: URL, format: FormatPreference): Promise<MediaClip[]> {
  const m = BILI_PATH.exec(link.pathname);
  if (!m) return [];
  const rawId = m[1];
  const param = rawId.startsWith('BV') ? `bvid=${rawId}` : `aid=${rawId.slice(2)}`;
  const viewRes = await fetch(`https://api.bilibili.com/x/web-interface/view?${param}`, {
    headers: { 'User-Agent': BROWSER_UA, Referer: 'https://www.bilibili.com/' },
    signal: AbortSignal.timeout(9000),
  });
  if (!viewRes.ok) return [];
  const viewJson = (await viewRes.json()) as { data?: { bvid?: string; cid?: number } };
  const bvid = viewJson.data?.bvid;
  const cid = viewJson.data?.cid;
  if (!bvid || !cid) return [];

  const qn = format === 'hd' ? 80 : 64;
  const playRes = await fetch(
    `https://api.bilibili.com/x/player/playurl?bvid=${encodeURIComponent(bvid)}&cid=${cid}&qn=${qn}&fnval=1&platform=html5`,
    {
      headers: { 'User-Agent': BROWSER_UA, Referer: 'https://www.bilibili.com/' },
      signal: AbortSignal.timeout(9000),
    },
  );
  if (!playRes.ok) return [];
  const playJson = await playRes.json();
  return parseBilibiliPlayJson(playJson);
}

export function parseBilibiliPlayJson(root: unknown): MediaClip[] {
  if (!root || typeof root !== 'object') return [];
  const data = (root as Record<string, unknown>).data as { durl?: Array<{ url?: string; size?: number }> } | undefined;
  const durl = data?.durl?.[0];
  if (!durl?.url) return [];
  const url = durl.url.replace(/^http:\/\//i, 'https://');
  if (!isAllowedMediaUrl(url, 'bilibili')) return [];
  return [{
    kind: 'video',
    videoUrl: url,
    audioUrl: null,
    platform: 'bilibili',
    mimeType: 'video/mp4',
    ext: 'mp4',
  }];
}

// ---- Rumble ----

async function extractRumble(link: URL, format: FormatPreference): Promise<MediaClip[]> {
  let embedId: string | null = null;
  const em = RUMBLE_EMBED_PATH.exec(link.pathname);
  if (em) {
    embedId = em[1];
  } else {
    const res = await fetch(link.toString(), {
      headers: { 'User-Agent': BROWSER_UA, Accept: 'text/html,*/*;q=0.8' },
      signal: AbortSignal.timeout(9000),
    });
    if (!res.ok) return [];
    const html = await res.text();
    const idm = /"embedUrl"\s*:\s*"https:\\?\/\\?\/rumble\.com\\?\/embed\\?\/(v[a-z0-9]{4,12})/i.exec(html);
    if (idm) embedId = idm[1];
  }
  if (!embedId) return [];

  const res = await fetch(`https://rumble.com/embedJS/u3/?request=video&ver=2&v=${encodeURIComponent(embedId)}`, {
    headers: { 'User-Agent': BROWSER_UA, Accept: 'application/json' },
    signal: AbortSignal.timeout(9000),
  });
  if (!res.ok) return [];
  const json = await res.json();
  return parseRumbleJson(json, format);
}

export function parseRumbleJson(root: unknown, format: FormatPreference = 'auto'): MediaClip[] {
  if (!root || typeof root !== 'object') return [];
  const ua = (root as Record<string, unknown>).ua as Record<string, Record<string, { url?: string; meta?: { w?: number; h?: number } }>> | undefined;
  if (!ua) return [];

  const containerOrder: Array<'mp4' | 'webm'> = format === 'webm' ? ['webm', 'mp4'] : ['mp4', 'webm'];
  for (const container of containerOrder) {
    const variants = ua[container];
    if (!variants || typeof variants !== 'object') continue;
    let best720: MediaClip | null = null;
    let best720H = -1;
    let bestAny: MediaClip | null = null;
    let bestAnyH = -1;

    for (const [qKey, val] of Object.entries(variants)) {
      const url = typeof val?.url === 'string' ? val.url : '';
      if (!url || !isAllowedMediaUrl(url, 'rumble')) continue;
      const h = val?.meta?.h || Number(qKey) || 0;
      const w = val?.meta?.w || undefined;
      const clip: MediaClip = {
        kind: 'video',
        videoUrl: url,
        audioUrl: null,
        platform: 'rumble',
        mimeType: container === 'webm' ? 'video/webm' : 'video/mp4',
        ext: container,
        width: w,
        height: h || undefined,
      };
      if (h <= 720 && h > best720H) {
        best720H = h;
        best720 = clip;
      }
      if (h > bestAnyH) {
        bestAnyH = h;
        bestAny = clip;
      }
    }
    const chosen = format === 'hd' ? (bestAny ?? best720) : (best720 ?? bestAny);
    if (chosen) return [chosen];
  }
  return [];
}

// ---- Kick Clips ----

async function extractKick(link: URL): Promise<MediaClip[]> {
  const m = KICK_CLIP_PATH.exec(link.pathname);
  if (!m) return [];
  const res = await fetch(`https://kick.com/api/v2/clips/${encodeURIComponent(m[1])}`, {
    headers: { 'User-Agent': BROWSER_UA, Accept: 'application/json' },
    signal: AbortSignal.timeout(9000),
  });
  if (!res.ok) return [];
  const json = await res.json();
  return parseKickClipJson(json);
}

export function parseKickClipJson(root: unknown): MediaClip[] {
  if (!root || typeof root !== 'object') return [];
  const clip = (root as Record<string, unknown>).clip as Record<string, unknown> | undefined;
  const clipUrl = typeof clip?.clip_url === 'string' ? clip.clip_url : '';
  if (!clipUrl || !isAllowedMediaUrl(clipUrl, 'kick')) return [];
  const isHls = clipUrl.toLowerCase().includes('.m3u8');
  return [{
    kind: 'video',
    videoUrl: clipUrl,
    audioUrl: null,
    platform: 'kick',
    mimeType: 'video/mp4',
    ext: 'mp4',
    isHls: isHls || undefined,
  }];
}

// ---- HTML OpenGraph helper ----

export function extractMetaContent(html: string, property: string): string | null {
  const escaped = property.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  const re1 = new RegExp(`<meta[^>]+(?:property|name)=["']${escaped}["'][^>]+content=["']([^"']+)["']`, 'i');
  const re2 = new RegExp(`<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name)=["']${escaped}["']`, 'i');
  const m = re1.exec(html) ?? re2.exec(html);
  if (!m) return null;
  return m[1].replace(/&amp;/g, '&').trim();
}
