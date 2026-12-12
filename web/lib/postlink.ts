// Strict URL canonicalization & platform allowlist — 1:1 port of ClipBeam's PostLink.java

const URL_RE = /(?<![a-z0-9._:/@%=-])https:\/\/[^\s<>"]+/gi;
const X_POST = /^\/(?:i\/web\/status|i\/status|[A-Za-z0-9_]{1,32}\/status)\/([0-9]{1,20})(?:\/(?:video|photo)\/[0-9]+)?\/?$/;
const INSTAGRAM_POST = /^\/(?:[A-Za-z0-9_.]{1,30}\/)?(p|reels?|tv)\/([A-Za-z0-9_-]{1,32})\/?$/;
const INSTAGRAM_SHARE = /^\/share\/(?:(?:p|reels?|tv)\/)?[A-Za-z0-9_-]{1,64}\/?$/;
const REDDIT_POST = /^\/(?:(?:r|user|u)\/[A-Za-z0-9_-]{1,32}\/)?comments\/([a-z0-9]{1,16})(?:\/[A-Za-z0-9_%-]+(?:\/[a-z0-9]{1,16})?)?\/?$/;
const REDDIT_SHORT = /^\/([a-z0-9]{1,16})\/?$/;
const REDDIT_SHARE = /^\/(?:r|user|u)\/[A-Za-z0-9_-]{1,32}\/s\/[A-Za-z0-9]{1,32}\/?$/;
const REDDIT_VIDEO = /^\/[a-z0-9]{1,32}\/?$/;
const PIN = /^\/pin\/(?:[A-Za-z0-9_%-]+--)?([0-9]{1,25})(?:\/sent)?\/?$/;
const PIN_SHARE = /^\/[A-Za-z0-9]{1,32}\/?$/;
const PINTEREST_HOST = /^(?:(?:www|[a-z]{2})\.)?pinterest\.(?:com|fr|de|ch|jp|cl|ca|it|co\.uk|nz|ru|com\.au|at|pt|co\.kr|es|com\.mx|dk|ph|th|com\.uy|co|nl|info|kr|ie|vn|com\.vn|ec|mx|in|pe|co\.at|hu|co\.in|co\.nz|id|com\.ec|com\.py|tw|be|uk|com\.bo|com\.pe)$/;

export type Platform = 'x' | 'instagram' | 'reddit' | 'pinterest';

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
  // Reject explicit port or userinfo in raw authority before URL normalizes :443 away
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
    case 'mobile.twitter.com': {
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
      const id = redditPostId(path);
      return id ? `https://www.reddit.com/comments/${id}/` : null;
    }
    case 'redd.it': {
      const shortPost = REDDIT_SHORT.exec(path);
      return shortPost ? `https://www.reddit.com/comments/${shortPost[1]}/` : null;
    }
    case 'v.redd.it':
      return REDDIT_VIDEO.test(path) ? `https://v.redd.it${path}` : null;
    case 'pin.it':
      return PIN_SHARE.test(path) ? `https://pin.it${path}` : null;
    default: {
      if (!PINTEREST_HOST.test(host)) return null;
      const pin = PIN.exec(path);
      return pin ? `https://www.pinterest.com/pin/${pin[1]}/` : null;
    }
  }
}

export function redditPostId(path: string): string | null {
  const m = REDDIT_POST.exec(path);
  return m ? m[1] : null;
}

export function isShareLink(canonical: URL): boolean {
  switch (canonical.hostname) {
    case 'www.instagram.com':
      return INSTAGRAM_SHARE.test(canonical.pathname);
    case 'www.reddit.com':
      return REDDIT_SHARE.test(canonical.pathname);
    case 'pin.it':
      return true;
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
      return host === 'video.twimg.com' || host.endsWith('.twimg.com');
    case 'reddit':
      return host === 'v.redd.it';
    case 'pinterest':
      return host === 'pinimg.com' || host.endsWith('.pinimg.com');
    case 'instagram':
      return (
        host === 'fbcdn.net' ||
        host.endsWith('.fbcdn.net') ||
        host === 'cdninstagram.com' ||
        host.endsWith('.cdninstagram.com')
      );
  }
}
