import { canonicalize, normalizeFormatPreference } from '../lib/postlink';
import { extractMedia } from '../lib/extractor';

export const config = {
  runtime: 'edge',
};

function json(body: unknown, status = 200, extraHeaders?: Record<string, string>): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      'Content-Type': 'application/json; charset=utf-8',
      'X-Content-Type-Options': 'nosniff',
      ...extraHeaders,
    },
  });
}

export default async function handler(req: Request): Promise<Response> {
  if (req.method !== 'GET' && req.method !== 'POST') {
    return json({ error: 'Method not allowed' }, 405);
  }

  let rawInput = '';
  let rawFormat = '';
  try {
    if (req.method === 'GET') {
      const qs = new URL(req.url).searchParams;
      rawInput = qs.get('url') ?? '';
      rawFormat = qs.get('format') ?? '';
    } else {
      const body = (await req.json()) as { url?: string; format?: string };
      rawInput = typeof body?.url === 'string' ? body.url : '';
      rawFormat = typeof body?.format === 'string' ? body.format : '';
    }
  } catch {
    return json({ error: 'Invalid request body' }, 400);
  }

  const canonical = canonicalize(rawInput);
  if (!canonical) {
    return json(
      {
        error:
          'Paste a public link from X, Instagram, Reddit, Pinterest, YouTube, TikTok, Facebook, Threads, Bluesky, Vimeo, Twitch, Snapchat, Dailymotion, LinkedIn, Streamable, Imgur, Tumblr, Giphy, Tenor, SoundCloud, Bilibili, Rumble, or Kick.',
      },
      400,
    );
  }

  const format = normalizeFormatPreference(rawFormat);

  try {
    const result = await extractMedia(canonical, format);
    return json(result, 200, {
      'Cache-Control': 'public, s-maxage=60, stale-while-revalidate=120',
    });
  } catch (err) {
    const message = err instanceof Error ? err.message : 'Extraction failed';
    const isRedditCloudBlock = message.includes('Reddit returned HTTP 403');
    return json(
      {
        error: isRedditCloudBlock
          ? 'Reddit blocks cloud servers on post URLs. Paste a direct v.redd.it / i.redd.it link here, or use the ClipBeam Android app (runs from your own connection).'
          : 'Couldn’t prepare this media from the web server. Try a public post—or use the ClipBeam Android app (runs directly from your device IP with yt-dlp fallback).',
        detail: message,
      },
      422,
      { 'Cache-Control': 'no-store' },
    );
  }
}
