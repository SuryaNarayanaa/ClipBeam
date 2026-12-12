// Strict URL canonicalization & platform allowlist — 1:1 port of ClipBeam's PostLink.java

const URL_RE = /(?<![a-z0-9._:/@%=-])https:\/\/[^\s<>"]+/gi;
const X_POST = /^\/(?:i\/web\/status|i\/status|[A-Za-z0-9_]{1,32}\/status)\/([0-9]{1,20})(?:\/(?:video|photo)\/[0-9]+)?\/?$/;
const INSTAGRAM_POST = /^\/(?:[A-Za-z0-9_.]{1,30}\/)?(p|reels?|tv)\/([A-Za-z0-9_-]{1,32})\/?$/;
const INSTAGRAM_SHARE = /^\/share\/(?:(?:p|reels?|tv)\/)?[A-Za-z0-9_-]{1,64}\/?$/;
const REDDIT_POST = /^\/(?:(?:r|user|u)\/[A-Za-z0-9_-]{1,32}\/)?comments\/([a-z0-9]{1,16})(?:\/[A-Za-z0-9_%-]+(?:\/[a-z0-9]{1,16})?)?\/?$/;
const REDDIT_GALLERY = /^\/gallery\/([a-z0-9]{1,16})\/?$/;
const REDDIT_SHORT = /^\/([a-z0-9]{1,16})\/?$/;
const REDDIT_SHARE = /^\/(?:r|user|u)\/[A-Za-z0-9_-]{1,32}\/s\/[A-Za-z0-9]{1,32}\/?$/;
const REDDIT_VIDEO = /^\/[a-z0-9]{1,32}\/?$/;
const REDDIT_IMAGE = /^\/[A-Za-z0-9_-]{1,64}\.(?:jpe?g|png|gif|webp)$/i;
const PIN = /^\/pin\/(?:[A-Za-z0-9_%-]+--)?([0-9]{1,25})(?:\/sent)?\/?$/;
const PIN_SHARE = /^\/[A-Za-z0-9]{1,32}\/?$/;
const PINTEREST_HOST = /^(?:(?:www|[a-z]{2})\.)?pinterest\.(?:com|fr|de|ch|jp|cl|ca|it|co\.uk|nz|ru|com\.au|at|pt|co\.kr|es|com\.mx|dk|ph|th|com\.uy|co|nl|info|kr|ie|vn|com\.vn|ec|mx|in|pe|co\.at|hu|co\.in|co\.nz|id|com\.ec|com\.py|tw|be|uk|com\.bo|com\.pe)$/;

const YT_ID = /^[A-Za-z0-9_-]{11}$/;
const YT_PATH_VIDEO = /^\/(?:shorts|embed|live|v)\/([A-Za-z0-9_-]{11})\/?$/;
const YT_SHORT = /^\/([A-Za-z0-9_-]{11})\/?$/;

const TIKTOK_POST = /^\/(@[A-Za-z0-9_.-]{1,64})\/(video|photo)\/([0-9]{1,25})\/?$/;
const TIKTOK_EMBED = /^\/(?:v|embed\/v2)\/([0-9]{1,25})(?:\.html)?\/?$/;
const TIKTOK_SHARE_PATH = /^\/t\/([A-Za-z0-9_-]{1,32})\/?$/;
const TIKTOK_SHORT = /^\/([A-Za-z0-9_-]{1,32})\/?$/;

const FB_REEL = /^\/reel\/([0-9]{1,25})\/?$/;
const FB_VIDEOS = /^\/(?:[A-Za-z0-9_.-]{1,64}\/)?videos\/(?:[^/]+\/)?([0-9]{1,25})\/?$/;
const FB_SHARE = /^\/share\/(?:[rvp]\/)?[A-Za-z0-9_-]{1,64}\/?$/;
const FB_WATCH_SHORT = /^\/([A-Za-z0-9_-]{1,32})\/?$/;
const FB_WATCH_ID = /^[0-9]{1,25}$/;

const THREADS_POST = /^\/@([A-Za-z0-9_.]{1,30})\/post\/([A-Za-z0-9_-]{1,32})\/?$/;
const THREADS_SHORT = /^\/t\/([A-Za-z0-9_-]{1,32})\/?$/;

const BSKY_POST = /^\/profile\/([A-Za-z0-9._:%-]{1,128})\/post\/([A-Za-z0-9]{1,32})\/?$/;

const VIMEO_DIRECT = /^\/([0-9]{1,16})(?:\/([a-f0-9]{6,20}))?\/?$/;
const VIMEO_NESTED = /^\/(?:channels\/[A-Za-z0-9_-]{1,64}|groups\/[A-Za-z0-9_-]{1,64}\/videos|manage\/videos|video)\/([0-9]{1,16})\/?$/;
const VIMEO_PLAYER = /^\/video\/([0-9]{1,16})\/?$/;

const TWITCH_CLIP_HOST = /^\/([A-Za-z0-9_-]{4,128})\/?$/;
const TWITCH_CLIP_PATH = /^\/[A-Za-z0-9_]{1,32}\/clip\/([A-Za-z0-9_-]{4,128})\/?$/;
const TWITCH_VOD = /^\/videos\/([0-9]{1,16})\/?$/;

const SNAP_SPOTLIGHT = /^\/spotlight\/([A-Za-z0-9_-]{4,64})\/?$/;
const SNAP_STORY = /^\/p\/([A-Za-z0-9_-]{4,128})(?:\/([0-9]{1,25}))?\/?$/;
const SNAP_SHARE_PATH = /^\/t\/([A-Za-z0-9_-]{4,32})\/?$/;
const SNAP_SHORT = /^\/([A-Za-z0-9_-]{4,32})\/?$/;

const DM_VIDEO = /^\/(?:embed\/)?video\/([A-Za-z0-9]{4,20})\/?$/;
const DM_SHORT = /^\/([A-Za-z0-9]{4,20})\/?$/;

const LINKEDIN_POST = /^\/posts\/([A-Za-z0-9_.-]{4,200})\/?$/;
const LINKEDIN_UPDATE = /^\/feed\/update\/(urn:li:(?:activity|ugcPost|share):[0-9]{1,25})\/?$/;

const STREAMABLE_ID = /^\/(?:e\/|o\/|s\/)?([A-Za-z0-9]{4,16})\/?$/;
const STREAMABLE_RESERVED = new Set([
  'login', 'signup', 'pricing', 'privacy', 'terms', 'about', 'contact', 'videos', 'dashboard', 'tools', 'blog',
]);

const IMGUR_ALBUM = /^\/(gallery|a)\/([A-Za-z0-9_-]{3,80})\/?$/;
const IMGUR_POST = /^\/([A-Za-z0-9]{5,12})\/?$/;
const IMGUR_DIRECT = /^\/([A-Za-z0-9]{5,12})\.(mp4|gifv|gif|jpe?g|png|webp)$/i;

const TUMBLR_BLOG_HOST = /^([a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)\.tumblr\.com$/;
const TUMBLR_POST = /^\/([A-Za-z0-9_-]{1,64})\/([0-9]{5,25})(?:\/[A-Za-z0-9_%-]+)?\/?$/;
const TUMBLR_SUB_POST = /^\/post\/([0-9]{5,25})(?:\/[A-Za-z0-9_%-]+)?\/?$/;

const GIPHY_PAGE = /^\/(?:gifs|clips|media|embed)\/(?:[A-Za-z0-9_-]+-)?([A-Za-z0-9]{8,25})\/?$/;
const GIPHY_MEDIA_HOST = /^(?:i|media[0-4]?)\.giphy\.com$/;
const GIPHY_MEDIA_PATH = /^\/(?:media\/(?:[A-Za-z0-9._-]+\/)?)?([A-Za-z0-9]{8,25})(?:\/(?:giphy|[0-9]+w?))?\.(?:mp4|gif|webp)$/i;

const TENOR_VIEW = /^\/view\/([A-Za-z0-9_-]{3,160})-([0-9]{4,25})\/?$/;
const TENOR_MEDIA_HOST = /^(?:c|media[0-9]?)\.tenor\.com$/;
const TENOR_MEDIA_PATH = /^\/[A-Za-z0-9_-]{4,64}\/[A-Za-z0-9_.-]{1,128}\.(?:mp4|gif|webp)$/i;

const SOUNDCLOUD_TRACK = /^\/([A-Za-z0-9_-]{1,64})\/([A-Za-z0-9_-]{1,128})\/?$/;
const SOUNDCLOUD_SHORT = /^\/([A-Za-z0-9]{4,24})\/?$/;
const SOUNDCLOUD_RESERVED = new Set([
  'discover', 'stream', 'search', 'you', 'charts', 'upload', 'pages', 'terms-of-use',
  'signin', 'signup', 'pro', 'sets', 'stations', 'notifications', 'messages', 'settings', 'popular',
]);

const BILIBILI_VIDEO = /^\/video\/(BV[A-Za-z0-9]{10}|av[0-9]{1,15})\/?$/;
const BILIBILI_SHORT = /^\/([A-Za-z0-9]{4,16})\/?$/;

const RUMBLE_VIDEO = /^\/(v[a-z0-9]{4,12}(?:-[A-Za-z0-9_%-]+)?\.html)$/;
const RUMBLE_EMBED = /^\/embed\/(v[a-z0-9]{4,12})\/?$/;

const KICK_CLIP = /^\/([A-Za-z0-9_-]{1,64})\/clips\/(clip_[A-Za-z0-9]{16,40})\/?$/;
const KICK_VOD = /^\/([A-Za-z0-9_-]{1,64})\/videos\/([0-9a-f-]{8,40})\/?$/;

export type Platform =
  | 'x'
  | 'instagram'
  | 'reddit'
  | 'pinterest'
  | 'youtube'
  | 'tiktok'
  | 'facebook'
  | 'threads'
  | 'bluesky'
  | 'vimeo'
  | 'twitch'
  | 'snapchat'
  | 'dailymotion'
  | 'linkedin'
  | 'streamable'
  | 'imgur'
  | 'tumblr'
  | 'giphy'
  | 'tenor'
  | 'soundcloud'
  | 'bilibili'
  | 'rumble'
  | 'kick';

export const ALL_PLATFORMS: readonly Platform[] = [
  'x',
  'instagram',
  'reddit',
  'pinterest',
  'youtube',
  'tiktok',
  'facebook',
  'threads',
  'bluesky',
  'vimeo',
  'twitch',
  'snapchat',
  'dailymotion',
  'linkedin',
  'streamable',
  'imgur',
  'tumblr',
  'giphy',
  'tenor',
  'soundcloud',
  'bilibili',
  'rumble',
  'kick',
] as const;

export type FormatPreference = 'auto' | 'hd' | 'webm' | 'audio' | 'gif';

export function normalizeFormatPreference(raw: string | null | undefined): FormatPreference {
  switch ((raw ?? '').toLowerCase()) {
    case 'hd':
    case 'best':
    case '1080p':
      return 'hd';
    case 'webm':
      return 'webm';
    case 'audio':
    case 'm4a':
    case 'mp3':
      return 'audio';
    case 'gif':
      return 'gif';
    default:
      return 'auto';
  }
}

export function canonicalize(input: string | null | undefined): string | null {
  if (!input || input.length > 32768) return null;
  URL_RE.lastIndex = 0;
  let m: RegExpExecArray | null;
  while ((m = URL_RE.exec(input)) !== null) {
    const raw = m[0].replace(/[).,;!?\]'}]+$/, '');
    try {
      const parsed = parseStrictHttps(raw);
      if (!parsed) continue;
      const canon = canonicalUrl(parsed);
      if (canon) return canon;
    } catch {
      // Ignore malformed candidates
    }
  }
  return null;
}

/** Ensures strict https:// with no userinfo and no explicit port (matching PostLink.httpsHost). */
export function parseStrictHttps(raw: string): URL | null {
  const trimmed = raw.trim();
  if (!/^https:\/\//i.test(trimmed)) return null;
  const afterScheme = trimmed.slice(8);
  const slashIdx = afterScheme.search(/[/?#]/);
  const rawAuthority = slashIdx === -1 ? afterScheme : afterScheme.slice(0, slashIdx);
  if (!rawAuthority || rawAuthority.includes('@') || rawAuthority.includes(':')) return null;
  const u = new URL(trimmed);
  if (u.protocol !== 'https:' || u.username || u.password || u.port) return null;
  if (u.hostname.toLowerCase() !== rawAuthority.toLowerCase()) return null;
  return u;
}

export function httpsHost(rawOrUrl: string | URL): string {
  try {
    const u = typeof rawOrUrl === 'string' ? parseStrictHttps(rawOrUrl) : rawOrUrl;
    if (!u || u.protocol !== 'https:' || u.username || u.password || u.port) return '';
    return u.hostname.toLowerCase();
  } catch {
    return '';
  }
}

function hostMatches(host: string, base: string): boolean {
  return host === base || host.endsWith('.' + base);
}

export function canonicalUrl(uri: URL): string | null {
  const host = httpsHost(uri);
  const path = uri.pathname;
  if (!host) return null;

  switch (host) {
    case 'x.com':
    case 'www.x.com':
    case 'mobile.x.com':
    case 'twitter.com':
    case 'www.twitter.com':
    case 'mobile.twitter.com':
    case 'vxtwitter.com':
    case 'www.vxtwitter.com':
    case 'fxtwitter.com':
    case 'www.fxtwitter.com':
    case 'fixupx.com':
    case 'www.fixupx.com': {
      const status = X_POST.exec(path);
      return status ? `https://x.com/i/web/status/${status[1]}` : null;
    }

    case 'instagram.com':
    case 'www.instagram.com':
    case 'm.instagram.com': {
      if (INSTAGRAM_SHARE.test(path)) return `https://www.instagram.com${path}`;
      const media = INSTAGRAM_POST.exec(path);
      if (!media || path.startsWith('/share/') || path.startsWith('/reels/audio/')) return null;
      const kind = media[1] === 'reels' ? 'reel' : media[1];
      return `https://www.instagram.com/${kind}/${media[2]}/`;
    }

    case 'reddit.com':
    case 'www.reddit.com':
    case 'old.reddit.com':
    case 'new.reddit.com':
    case 'sh.reddit.com':
    case 'm.reddit.com':
    case 'redditmedia.com':
    case 'www.redditmedia.com': {
      if (REDDIT_SHARE.test(path)) return `https://www.reddit.com${path}`;
      if (path.startsWith('/video/') && REDDIT_VIDEO.test(path.slice(6))) {
        return `https://v.redd.it${path.slice(6)}`;
      }
      const gal = REDDIT_GALLERY.exec(path);
      if (gal) return `https://www.reddit.com/comments/${gal[1]}/`;
      const id = redditPostId(path);
      return id ? `https://www.reddit.com/comments/${id}/` : null;
    }
    case 'redd.it': {
      const shortPost = REDDIT_SHORT.exec(path);
      return shortPost ? `https://www.reddit.com/comments/${shortPost[1]}/` : null;
    }
    case 'v.redd.it':
      return REDDIT_VIDEO.test(path) ? `https://v.redd.it${path}` : null;
    case 'i.redd.it':
      return REDDIT_IMAGE.test(path) ? `https://i.redd.it${path}` : null;

    case 'pin.it':
      return PIN_SHARE.test(path) ? `https://pin.it${path}` : null;

    case 'youtube.com':
    case 'www.youtube.com':
    case 'm.youtube.com':
    case 'music.youtube.com':
    case 'youtube-nocookie.com':
    case 'www.youtube-nocookie.com': {
      if (path === '/watch' || path === '/watch/') {
        const v = uri.searchParams.get('v');
        return v && YT_ID.test(v) ? `https://www.youtube.com/watch?v=${v}` : null;
      }
      const pm = YT_PATH_VIDEO.exec(path);
      return pm ? `https://www.youtube.com/watch?v=${pm[1]}` : null;
    }
    case 'youtu.be': {
      const ym = YT_SHORT.exec(path);
      return ym ? `https://www.youtube.com/watch?v=${ym[1]}` : null;
    }

    case 'tiktok.com':
    case 'www.tiktok.com':
    case 'm.tiktok.com': {
      const tp = TIKTOK_POST.exec(path);
      if (tp) return `https://www.tiktok.com/${tp[1]}/${tp[2]}/${tp[3]}`;
      const te = TIKTOK_EMBED.exec(path);
      if (te) return `https://www.tiktok.com/@_/video/${te[1]}`;
      const ts = TIKTOK_SHARE_PATH.exec(path);
      if (ts) return `https://www.tiktok.com/t/${ts[1]}/`;
      return null;
    }
    case 'vm.tiktok.com':
    case 'vt.tiktok.com': {
      const ts = TIKTOK_SHORT.exec(path);
      return ts ? `https://${host}/${ts[1]}/` : null;
    }

    case 'facebook.com':
    case 'www.facebook.com':
    case 'm.facebook.com':
    case 'web.facebook.com':
    case 'mbasic.facebook.com': {
      if (FB_SHARE.test(path)) return `https://www.facebook.com${path}`;
      if (path === '/watch' || path === '/watch/') {
        const v = uri.searchParams.get('v');
        return v && FB_WATCH_ID.test(v) ? `https://www.facebook.com/watch/?v=${v}` : null;
      }
      const reel = FB_REEL.exec(path);
      if (reel) return `https://www.facebook.com/reel/${reel[1]}/`;
      const vid = FB_VIDEOS.exec(path);
      if (vid) return `https://www.facebook.com/watch/?v=${vid[1]}`;
      return null;
    }
    case 'fb.watch': {
      const fw = FB_WATCH_SHORT.exec(path);
      return fw ? `https://fb.watch/${fw[1]}/` : null;
    }

    case 'threads.net':
    case 'www.threads.net':
    case 'threads.com':
    case 'www.threads.com': {
      const tp = THREADS_POST.exec(path);
      if (tp) return `https://www.threads.net/@${tp[1]}/post/${tp[2]}`;
      const ts = THREADS_SHORT.exec(path);
      if (ts) return `https://www.threads.net/t/${ts[1]}`;
      return null;
    }

    case 'bsky.app':
    case 'www.bsky.app': {
      const bm = BSKY_POST.exec(path);
      return bm ? `https://bsky.app/profile/${bm[1]}/post/${bm[2]}` : null;
    }

    case 'vimeo.com':
    case 'www.vimeo.com':
    case 'm.vimeo.com': {
      const vd = VIMEO_DIRECT.exec(path);
      if (vd) return vd[2] ? `https://vimeo.com/${vd[1]}/${vd[2]}` : `https://vimeo.com/${vd[1]}`;
      const vn = VIMEO_NESTED.exec(path);
      return vn ? `https://vimeo.com/${vn[1]}` : null;
    }
    case 'player.vimeo.com': {
      const vp = VIMEO_PLAYER.exec(path);
      return vp ? `https://vimeo.com/${vp[1]}` : null;
    }

    case 'clips.twitch.tv': {
      const tc = TWITCH_CLIP_HOST.exec(path);
      return tc ? `https://clips.twitch.tv/${tc[1]}` : null;
    }
    case 'twitch.tv':
    case 'www.twitch.tv':
    case 'm.twitch.tv': {
      const tc = TWITCH_CLIP_PATH.exec(path);
      if (tc) return `https://clips.twitch.tv/${tc[1]}`;
      const tv = TWITCH_VOD.exec(path);
      return tv ? `https://www.twitch.tv/videos/${tv[1]}` : null;
    }

    case 'snapchat.com':
    case 'www.snapchat.com':
    case 'story.snapchat.com': {
      const sp = SNAP_SPOTLIGHT.exec(path);
      if (sp) return `https://www.snapchat.com/spotlight/${sp[1]}`;
      const st = SNAP_STORY.exec(path);
      if (st) return `https://www.snapchat.com${path}`;
      const sh = SNAP_SHARE_PATH.exec(path);
      if (sh) return `https://www.snapchat.com/t/${sh[1]}`;
      return null;
    }
    case 't.snapchat.com': {
      const ss = SNAP_SHORT.exec(path);
      return ss ? `https://t.snapchat.com/${ss[1]}` : null;
    }

    case 'dailymotion.com':
    case 'www.dailymotion.com':
    case 'geo.dailymotion.com': {
      const dm = DM_VIDEO.exec(path);
      return dm ? `https://www.dailymotion.com/video/${dm[1]}` : null;
    }
    case 'dai.ly': {
      const ds = DM_SHORT.exec(path);
      return ds ? `https://www.dailymotion.com/video/${ds[1]}` : null;
    }

    case 'linkedin.com':
    case 'www.linkedin.com':
    case 'm.linkedin.com': {
      const lp = LINKEDIN_POST.exec(path);
      if (lp) return `https://www.linkedin.com/posts/${lp[1]}`;
      const lu = LINKEDIN_UPDATE.exec(path);
      if (lu) return `https://www.linkedin.com/feed/update/${lu[1]}/`;
      return null;
    }

    case 'streamable.com':
    case 'www.streamable.com': {
      const sm = STREAMABLE_ID.exec(path);
      if (!sm || STREAMABLE_RESERVED.has(sm[1].toLowerCase())) return null;
      return `https://streamable.com/${sm[1]}`;
    }

    case 'imgur.com':
    case 'www.imgur.com':
    case 'm.imgur.com': {
      const ia = IMGUR_ALBUM.exec(path);
      if (ia) return `https://imgur.com/${ia[1]}/${ia[2]}`;
      const ip = IMGUR_POST.exec(path);
      return ip ? `https://imgur.com/${ip[1]}` : null;
    }
    case 'i.imgur.com': {
      const id = IMGUR_DIRECT.exec(path);
      return id ? `https://i.imgur.com/${id[1]}.${id[2].toLowerCase()}` : null;
    }

    case 'tumblr.com':
    case 'www.tumblr.com': {
      const tp = TUMBLR_POST.exec(path);
      return tp ? `https://www.tumblr.com/${tp[1]}/${tp[2]}` : null;
    }

    case 'giphy.com':
    case 'www.giphy.com': {
      const gm = GIPHY_PAGE.exec(path);
      return gm ? `https://giphy.com/gifs/${gm[1]}` : null;
    }

    case 'tenor.com':
    case 'www.tenor.com': {
      const tm = TENOR_VIEW.exec(path);
      return tm ? `https://tenor.com/view/${tm[1]}-${tm[2]}` : null;
    }

    case 'soundcloud.com':
    case 'www.soundcloud.com':
    case 'm.soundcloud.com': {
      const sc = SOUNDCLOUD_TRACK.exec(path);
      if (!sc || SOUNDCLOUD_RESERVED.has(sc[1].toLowerCase()) || sc[2].toLowerCase() === 'sets') return null;
      return `https://soundcloud.com/${sc[1]}/${sc[2]}`;
    }
    case 'on.soundcloud.com': {
      const ss = SOUNDCLOUD_SHORT.exec(path);
      return ss ? `https://on.soundcloud.com/${ss[1]}` : null;
    }

    case 'bilibili.com':
    case 'www.bilibili.com':
    case 'm.bilibili.com': {
      const bm = BILIBILI_VIDEO.exec(path);
      return bm ? `https://www.bilibili.com/video/${bm[1]}` : null;
    }
    case 'b23.tv': {
      const bs = BILIBILI_SHORT.exec(path);
      return bs ? `https://b23.tv/${bs[1]}` : null;
    }

    case 'rumble.com':
    case 'www.rumble.com': {
      const rv = RUMBLE_VIDEO.exec(path);
      if (rv) return `https://rumble.com/${rv[1]}`;
      const re = RUMBLE_EMBED.exec(path);
      return re ? `https://rumble.com/embed/${re[1]}/` : null;
    }

    case 'kick.com':
    case 'www.kick.com': {
      const kc = KICK_CLIP.exec(path);
      if (kc) return `https://kick.com/${kc[1]}/clips/${kc[2]}`;
      const kv = KICK_VOD.exec(path);
      return kv ? `https://kick.com/${kv[1]}/videos/${kv[2]}` : null;
    }

    default: {
      if (PINTEREST_HOST.test(host)) {
        const pin = PIN.exec(path);
        return pin ? `https://www.pinterest.com/pin/${pin[1]}/` : null;
      }
      const tb = TUMBLR_BLOG_HOST.exec(host);
      if (tb) {
        const ts = TUMBLR_SUB_POST.exec(path);
        return ts ? `https://www.tumblr.com/${tb[1]}/${ts[1]}` : null;
      }
      if (GIPHY_MEDIA_HOST.test(host)) {
        const gm = GIPHY_MEDIA_PATH.exec(path);
        return gm ? `https://giphy.com/gifs/${gm[1]}` : null;
      }
      if (TENOR_MEDIA_HOST.test(host)) {
        return TENOR_MEDIA_PATH.test(path) ? `https://${host}${path}` : null;
      }
      return null;
    }
  }
}

export function redditPostId(path: string): string | null {
  const m = REDDIT_POST.exec(path);
  return m ? m[1] : null;
}

export function platformForCanonical(canonical: URL): Platform | null {
  const host = canonical.hostname.toLowerCase();
  switch (host) {
    case 'x.com':
      return 'x';
    case 'www.instagram.com':
      return 'instagram';
    case 'www.reddit.com':
    case 'v.redd.it':
    case 'i.redd.it':
      return 'reddit';
    case 'www.pinterest.com':
    case 'pin.it':
      return 'pinterest';
    case 'www.youtube.com':
      return 'youtube';
    case 'www.tiktok.com':
    case 'vm.tiktok.com':
    case 'vt.tiktok.com':
      return 'tiktok';
    case 'www.facebook.com':
    case 'fb.watch':
      return 'facebook';
    case 'www.threads.net':
      return 'threads';
    case 'bsky.app':
      return 'bluesky';
    case 'vimeo.com':
      return 'vimeo';
    case 'clips.twitch.tv':
    case 'www.twitch.tv':
      return 'twitch';
    case 'www.snapchat.com':
    case 't.snapchat.com':
      return 'snapchat';
    case 'www.dailymotion.com':
      return 'dailymotion';
    case 'www.linkedin.com':
      return 'linkedin';
    case 'streamable.com':
      return 'streamable';
    case 'imgur.com':
    case 'i.imgur.com':
      return 'imgur';
    case 'www.tumblr.com':
      return 'tumblr';
    case 'giphy.com':
      return 'giphy';
    case 'tenor.com':
      return 'tenor';
    case 'soundcloud.com':
    case 'on.soundcloud.com':
      return 'soundcloud';
    case 'www.bilibili.com':
    case 'b23.tv':
      return 'bilibili';
    case 'rumble.com':
      return 'rumble';
    case 'kick.com':
      return 'kick';
    default:
      if (TENOR_MEDIA_HOST.test(host)) return 'tenor';
      return null;
  }
}

export function isShareLink(canonical: URL): boolean {
  switch (canonical.hostname) {
    case 'www.instagram.com':
      return INSTAGRAM_SHARE.test(canonical.pathname);
    case 'www.reddit.com':
      return REDDIT_SHARE.test(canonical.pathname);
    case 'pin.it':
    case 'vm.tiktok.com':
    case 'vt.tiktok.com':
    case 'fb.watch':
    case 't.snapchat.com':
    case 'on.soundcloud.com':
    case 'b23.tv':
      return true;
    case 'www.tiktok.com':
      return TIKTOK_SHARE_PATH.test(canonical.pathname);
    case 'www.facebook.com':
      return FB_SHARE.test(canonical.pathname);
    case 'www.snapchat.com':
      return SNAP_SHARE_PATH.test(canonical.pathname);
    default:
      return false;
  }
}

export function isAllowedMediaUrl(rawUrl: string, platform: Platform): boolean {
  const u = parseStrictHttps(rawUrl);
  if (!u) return false;
  const host = u.hostname.toLowerCase();
  switch (platform) {
    case 'x':
      return hostMatches(host, 'twimg.com');
    case 'reddit':
      return (
        host === 'v.redd.it' ||
        host === 'i.redd.it' ||
        host === 'preview.redd.it' ||
        host === 'external-preview.redd.it' ||
        host === 'packaged-media.redd.it'
      );
    case 'pinterest':
      return hostMatches(host, 'pinimg.com');
    case 'instagram':
    case 'threads':
      return hostMatches(host, 'fbcdn.net') || hostMatches(host, 'cdninstagram.com');
    case 'youtube':
      return hostMatches(host, 'googlevideo.com') || hostMatches(host, 'ytimg.com');
    case 'tiktok':
      return (
        hostMatches(host, 'tiktokcdn.com') ||
        hostMatches(host, 'tiktokcdn-us.com') ||
        hostMatches(host, 'tiktokcdn-eu.com') ||
        hostMatches(host, 'tiktokv.com') ||
        hostMatches(host, 'byteoversea.com') ||
        hostMatches(host, 'muscdn.com') ||
        hostMatches(host, 'ibyteimg.com') ||
        hostMatches(host, 'ibytedtos.com') ||
        hostMatches(host, 'tiktok.com')
      );
    case 'facebook':
      return hostMatches(host, 'fbcdn.net');
    case 'bluesky':
      return (
        hostMatches(host, 'bsky.social') ||
        hostMatches(host, 'bsky.network') ||
        hostMatches(host, 'bsky.app') ||
        hostMatches(host, 'tenor.com') ||
        hostMatches(host, 'giphy.com')
      );
    case 'vimeo':
      return (
        hostMatches(host, 'vimeocdn.com') ||
        hostMatches(host, 'akamaized.net') ||
        hostMatches(host, 'cloudfront.net')
      );
    case 'twitch':
      return (
        hostMatches(host, 'twitch.tv') ||
        hostMatches(host, 'twitchcdn.net') ||
        hostMatches(host, 'cloudfront.net') ||
        hostMatches(host, 'akamaized.net')
      );
    case 'snapchat':
      return hostMatches(host, 'sc-cdn.net') || hostMatches(host, 'snapchat.com');
    case 'dailymotion':
      return (
        hostMatches(host, 'dmcdn.net') ||
        hostMatches(host, 'dailymotion.com') ||
        hostMatches(host, 'akamaized.net')
      );
    case 'linkedin':
      return hostMatches(host, 'licdn.com');
    case 'streamable':
      return (
        hostMatches(host, 'streamable.com') ||
        hostMatches(host, 'cloudfront.net') ||
        hostMatches(host, 'akamaized.net')
      );
    case 'imgur':
      return hostMatches(host, 'imgur.com');
    case 'tumblr':
      return hostMatches(host, 'tumblr.com');
    case 'giphy':
      return hostMatches(host, 'giphy.com');
    case 'tenor':
      return hostMatches(host, 'tenor.com');
    case 'soundcloud':
      return (
        hostMatches(host, 'sndcdn.com') ||
        hostMatches(host, 'soundcloud.com') ||
        hostMatches(host, 'akamaized.net') ||
        hostMatches(host, 'cloudfront.net')
      );
    case 'bilibili':
      return (
        hostMatches(host, 'bilivideo.com') ||
        hostMatches(host, 'bilivideo.cn') ||
        hostMatches(host, 'hdslb.com') ||
        hostMatches(host, 'akamaized.net')
      );
    case 'rumble':
      return (
        hostMatches(host, 'rumble.com') ||
        hostMatches(host, '1a-1791.com') ||
        hostMatches(host, 'rmbl.ws')
      );
    case 'kick':
      return (
        hostMatches(host, 'kick.com') ||
        hostMatches(host, 'live-video.net') ||
        hostMatches(host, 'cloudfront.net') ||
        hostMatches(host, 'amazonaws.com')
      );
  }
}
