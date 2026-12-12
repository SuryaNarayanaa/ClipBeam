import { ALL_PLATFORMS, type Platform, isAllowedMediaUrl } from '../lib/postlink';
import { BROWSER_UA, YT_IOS_UA } from '../lib/extractor';

export const config = {
  runtime: 'edge',
};

const MAX_BYTES = 64 * 1024 * 1024;
const VALID_PLATFORMS = new Set<Platform>(ALL_PLATFORMS);

function upstreamHeadersFor(platform: Platform): Record<string, string> {
  const headers: Record<string, string> = {
    'User-Agent': platform === 'youtube' ? YT_IOS_UA : BROWSER_UA,
    'Accept-Encoding': 'identity',
  };
  if (platform === 'bilibili') headers['Referer'] = 'https://www.bilibili.com/';
  else if (platform === 'tiktok') headers['Referer'] = 'https://www.tiktok.com/';
  else if (platform === 'vimeo') headers['Referer'] = 'https://vimeo.com/';
  else if (platform === 'dailymotion') headers['Referer'] = 'https://www.dailymotion.com/';
  return headers;
}

export default async function handler(req: Request): Promise<Response> {
  if (req.method !== 'GET' && req.method !== 'HEAD') {
    return new Response('Method not allowed', { status: 405 });
  }

  const url = new URL(req.url);
  const mediaUrl = url.searchParams.get('url') ?? '';
  const platform = (url.searchParams.get('platform') ?? '') as Platform;

  if (!VALID_PLATFORMS.has(platform) || !isAllowedMediaUrl(mediaUrl, platform)) {
    return new Response('Disallowed media URL', { status: 400 });
  }

  const headers = upstreamHeadersFor(platform);
  const range = req.headers.get('range');
  if (range) headers['Range'] = range;

  // Follow up to 4 HTTPS redirects manually, re-validating the CDN host on each hop.
  let current = mediaUrl;
  let upstream: Response | null = null;
  for (let hop = 0; hop <= 4; hop++) {
    if (!isAllowedMediaUrl(current, platform)) {
      return new Response('Disallowed redirect host', { status: 400 });
    }
    upstream = await fetch(current, {
      method: req.method,
      headers,
      redirect: 'manual',
      signal: AbortSignal.timeout(20000),
    });
    if (upstream.status >= 300 && upstream.status < 400) {
      const loc = upstream.headers.get('location');
      await upstream.body?.cancel().catch(() => {});
      if (!loc) return new Response('Bad redirect', { status: 502 });
      current = new URL(loc, current).toString();
      continue;
    }
    break;
  }

  if (!upstream || (upstream.status !== 200 && upstream.status !== 206)) {
    return new Response('Upstream media unavailable', { status: 502 });
  }

  const lenHeader = upstream.headers.get('content-length');
  if (lenHeader && Number(lenHeader) > MAX_BYTES) {
    await upstream.body?.cancel().catch(() => {});
    return new Response('Clip exceeds 64 MiB limit', { status: 413 });
  }

  const outHeaders = new Headers();
  outHeaders.set('Content-Type', upstream.headers.get('content-type') || 'application/octet-stream');
  if (lenHeader) outHeaders.set('Content-Length', lenHeader);
  const contentRange = upstream.headers.get('content-range');
  if (contentRange) outHeaders.set('Content-Range', contentRange);
  const acceptRanges = upstream.headers.get('accept-ranges');
  if (acceptRanges) outHeaders.set('Accept-Ranges', acceptRanges);
  outHeaders.set('Cache-Control', 'private, max-age=300');
  outHeaders.set('X-Content-Type-Options', 'nosniff');

  // Zero-copy streaming passthrough directly from CDN edge to browser.
  return new Response(req.method === 'HEAD' ? null : upstream.body, {
    status: upstream.status,
    headers: outHeaders,
  });
}
