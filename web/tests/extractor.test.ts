import assert from 'node:assert/strict';
import { canonicalize, isAllowedMediaUrl } from '../lib/postlink';
import {
  extractInstagramScriptFromHtml,
  parseInstagramPolarisJson,
  parsePinterestJson,
  parseRedditManifestAttr,
  parseRedditMpd,
  parseXJson,
  xSyndicationToken,
} from '../lib/extractor';
import { repairMp4Ctts } from '../src/mp4Repair';

let passed = 0;
function check(expected: unknown, actual: unknown, msg?: string) {
  assert.deepEqual(actual, expected, msg);
  passed++;
}

// PostLink canonicalization
check('https://x.com/i/web/status/123', canonicalize('https://x.com/PersonA/status/123?s=20'));
check('https://x.com/i/web/status/123', canonicalize('https://mobile.twitter.com/PersonA/status/123/video/1'));
check(null, canonicalize('https://x.com.evil.example/PersonA/status/123'));
check(null, canonicalize('https://x.com:443/PersonA/status/123'));
check(null, canonicalize('http://x.com/PersonA/status/123'));
check('https://www.instagram.com/reel/Ab_c-1/', canonicalize('Watch https://www.instagram.com/reel/Ab_c-1/?igsh=tracking.'));
check('https://www.reddit.com/comments/abc123/', canonicalize('https://old.reddit.com/r/aww/comments/abc123/a_video/'));
check('https://www.reddit.com/comments/abc123/', canonicalize('https://redd.it/abc123'));
check('https://v.redd.it/gyh95hiqc0b11', canonicalize('https://v.redd.it/gyh95hiqc0b11'));
check('https://www.pinterest.com/pin/664281013778109217/', canonicalize('https://in.pinterest.com/pin/664281013778109217/sent/'));
check('https://pin.it/aBc123', canonicalize('https://pin.it/aBc123'));

// Host allowlist
check(true, isAllowedMediaUrl('https://video.twimg.com/a.mp4', 'x'));
check(false, isAllowedMediaUrl('https://video.twimg.com.evil.com/a.mp4', 'x'));
check(false, isAllowedMediaUrl('http://video.twimg.com/a.mp4', 'x'));
check(true, isAllowedMediaUrl('https://v.redd.it/abc/DASH_720.mp4', 'reddit'));
check(false, isAllowedMediaUrl('https://evil.v.redd.it/a.mp4', 'reddit'));
check(true, isAllowedMediaUrl('https://v1.pinimg.com/a.mp4', 'pinterest'));
check(true, isAllowedMediaUrl('https://instagram.fcjb3-1.fna.fbcdn.net/a.mp4', 'instagram'));
check(true, isAllowedMediaUrl('https://scontent.cdninstagram.com/a.mp4', 'instagram'));

// X parser
check(true, xSyndicationToken('2131584502346698844').length > 0);
const xItems = parseXJson({
  mediaDetails: [
    {
      video_info: {
        variants: [
          { bitrate: 832000, content_type: 'video/mp4', url: 'https://video.twimg.com/v/avc1/640x360/lo.mp4' },
          { bitrate: 2176000, content_type: 'video/mp4', url: 'https://video.twimg.com/v/avc1/720x1280/hd720.mp4' },
          { bitrate: 5000000, content_type: 'video/mp4', url: 'https://video.twimg.com/v/avc1/1080x1920/hd1080.mp4' },
          { bitrate: 3000000, content_type: 'video/mp4', url: 'https://video.twimg.com/v/hvc1/720x1280/hevc.mp4' },
        ],
      },
    },
  ],
});
check(1, xItems.length);
check('https://video.twimg.com/v/avc1/720x1280/hd720.mp4', xItems[0].videoUrl);

// Reddit parser
check(
  'https://v.redd.it/abc123/DASHPlaylist.mpd?a=1&v=1',
  parseRedditManifestAttr('<div data-mpd-url="https://v.redd.it/abc123/DASHPlaylist.mpd?a=1&amp;v=1">'),
);
const redClip = parseRedditMpd(
  'https://v.redd.it/9q4yfeaco18e1/DASHPlaylist.mpd',
  `<MPD><Period>
    <AdaptationSet contentType="video">
      <Representation bandwidth="2509630" codecs="avc1.4d401f" height="720" mimeType="video/mp4" width="786"><BaseURL>DASH_720.mp4</BaseURL></Representation>
      <Representation bandwidth="4800000" codecs="avc1.640028" height="1080" mimeType="video/mp4" width="1178"><BaseURL>DASH_1080.mp4</BaseURL></Representation>
    </AdaptationSet>
    <AdaptationSet contentType="audio">
      <Representation bandwidth="128000" codecs="mp4a.40.2" mimeType="audio/mp4"><BaseURL>DASH_AUDIO_128.mp4</BaseURL></Representation>
    </AdaptationSet>
  </Period></MPD>`,
);
check('https://v.redd.it/9q4yfeaco18e1/DASH_720.mp4', redClip?.videoUrl);
check('https://v.redd.it/9q4yfeaco18e1/DASH_AUDIO_128.mp4', redClip?.audioUrl);

// Pinterest parser
const pinItems = parsePinterestJson({
  resource_response: {
    data: {
      videos: {
        video_list: {
          V_HLSV4: { url: 'https://v1.pinimg.com/videos/mc/hls/a.m3u8', width: 1080, height: 1920 },
          V_720P: { url: 'https://v1.pinimg.com/videos/mc/720p/a.mp4', width: 1080, height: 1920 },
        },
      },
    },
  },
});
check(1, pinItems.length);
check('https://v1.pinimg.com/videos/mc/720p/a.mp4', pinItems[0].videoUrl);

// Instagram parser
const igHtml = `<html><script data-sjs>{"require":[["R",{"data":{"xig_polaris_media":{"if_not_gated_logged_out":{"video_versions":[{"type":101,"url":"https:\\/\\/instagram.fcjb3-1.fna.fbcdn.net\\/v\\/main.mp4?a=1\\u0026b=2"}]}}}}]]}</script></html>`;
const igJson = extractInstagramScriptFromHtml(igHtml);
check(true, igJson !== null);
const igItems = parseInstagramPolarisJson(igJson!);
check(1, igItems.length);
check('https://instagram.fcjb3-1.fna.fbcdn.net/v/main.mp4?a=1&b=2', igItems[0].videoUrl);

// MP4 ctts repair (Twitter-vork 0x00000001 -> 0x00000000)
const fakeMp4 = new Uint8Array([
  0, 0, 0, 32, 0x6d, 0x6f, 0x6f, 0x76, // moov (32 bytes)
  0, 0, 0, 24, 0x63, 0x74, 0x74, 0x73, // ctts (24 bytes)
  0, 0, 0, 1, // version=0, flags=1 (malformed)
  0, 0, 0, 1, // entry_count=1
  0, 0, 0, 1, // sample_count=1
  0, 0, 0, 100, // sample_offset=100 (non-negative)
]);
check(true, repairMp4Ctts(fakeMp4));
check(0, fakeMp4[19]);
check(false, repairMp4Ctts(fakeMp4));

console.log(`${passed} web unit checks passed.`);
