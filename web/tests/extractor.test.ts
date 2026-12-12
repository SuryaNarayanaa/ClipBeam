import assert from 'node:assert/strict';
import { canonicalize, isAllowedMediaUrl, isShareLink } from '../lib/postlink';
import {
  extractGiphy,
  extractInstagramScriptFromHtml,
  parseBilibiliPlayJson,
  parseBlueskyThreadJson,
  parseDailymotionJson,
  parseFacebookHtml,
  parseImgurHtml,
  parseInstagramPolarisJson,
  parseKickClipJson,
  parseLinkedInHtml,
  parsePinterestJson,
  parseRedditManifestAttr,
  parseRedditMpd,
  parseRedditPostJson,
  parseRumbleJson,
  parseSnapchatHtml,
  parseStreamableJson,
  parseTenorHtml,
  parseThreadsHtml,
  parseTikTokHtml,
  parseTumblrHtml,
  parseTwitchClipJson,
  parseVimeoConfigJson,
  parseXJson,
  parseYouTubePlayerJson,
  xSyndicationToken,
} from '../lib/extractor';
import { parseMediaPlaylist, pickHlsVariant } from '../src/hlsLoader';
import { repairMp4Ctts } from '../src/mp4Repair';

let passed = 0;
function check(expected: unknown, actual: unknown, msg?: string) {
  assert.deepEqual(actual, expected, msg);
  passed++;
}

// PostLink canonicalization — all 23 platforms
check('https://x.com/i/web/status/123', canonicalize('https://x.com/PersonA/status/123?s=20'));
check('https://x.com/i/web/status/123', canonicalize('https://mobile.twitter.com/PersonA/status/123/video/1'));
check('https://x.com/i/web/status/123', canonicalize('https://fxtwitter.com/PersonA/status/123'));
check(null, canonicalize('https://x.com.evil.example/PersonA/status/123'));
check(null, canonicalize('https://x.com:443/PersonA/status/123'));
check(null, canonicalize('http://x.com/PersonA/status/123'));
check('https://www.instagram.com/reel/Ab_c-1/', canonicalize('Watch https://www.instagram.com/reel/Ab_c-1/?igsh=tracking.'));
check('https://www.reddit.com/comments/abc123/', canonicalize('https://old.reddit.com/r/aww/comments/abc123/a_video/'));
check('https://www.reddit.com/comments/abc123/', canonicalize('https://www.reddit.com/gallery/abc123'));
check('https://www.reddit.com/comments/abc123/', canonicalize('https://redd.it/abc123'));
check('https://v.redd.it/gyh95hiqc0b11', canonicalize('https://v.redd.it/gyh95hiqc0b11'));
check('https://i.redd.it/photo123.png', canonicalize('https://i.redd.it/photo123.png'));
check('https://www.pinterest.com/pin/664281013778109217/', canonicalize('https://in.pinterest.com/pin/664281013778109217/sent/'));
check('https://pin.it/aBc123', canonicalize('https://pin.it/aBc123'));

// New platforms canonicalization
check('https://www.youtube.com/watch?v=jNQXAC9IVRw', canonicalize('https://youtu.be/jNQXAC9IVRw?si=xyz'));
check('https://www.youtube.com/watch?v=jNQXAC9IVRw', canonicalize('https://m.youtube.com/shorts/jNQXAC9IVRw'));
check('https://www.youtube.com/watch?v=jNQXAC9IVRw', canonicalize('https://music.youtube.com/watch?v=jNQXAC9IVRw'));
check(null, canonicalize('https://youtube.com.evil.example/watch?v=jNQXAC9IVRw'));
check('https://www.tiktok.com/@creator/video/7123456789', canonicalize('https://www.tiktok.com/@creator/video/7123456789?is_from_webapp=1'));
check('https://vm.tiktok.com/ZM8abc123/', canonicalize('https://vm.tiktok.com/ZM8abc123/'));
check('https://www.facebook.com/watch/?v=123456', canonicalize('https://www.facebook.com/watch/?v=123456'));
check('https://www.facebook.com/reel/987654/', canonicalize('https://m.facebook.com/reel/987654'));
check('https://fb.watch/abc123XY/', canonicalize('https://fb.watch/abc123XY/'));
check('https://www.threads.net/@nasa/post/C12345abc', canonicalize('https://www.threads.com/@nasa/post/C12345abc'));
check('https://bsky.app/profile/bsky.app/post/3l6oveex3ii2l', canonicalize('https://bsky.app/profile/bsky.app/post/3l6oveex3ii2l'));
check('https://vimeo.com/76979871', canonicalize('https://player.vimeo.com/video/76979871'));
check('https://clips.twitch.tv/FunnyClipSlug', canonicalize('https://www.twitch.tv/streamer/clip/FunnyClipSlug'));
check('https://www.snapchat.com/spotlight/W7_EDlXWTBi', canonicalize('https://www.snapchat.com/spotlight/W7_EDlXWTBi'));
check('https://www.dailymotion.com/video/x84sh87', canonicalize('https://dai.ly/x84sh87'));
check('https://www.linkedin.com/posts/user_demo-12345', canonicalize('https://www.linkedin.com/posts/user_demo-12345'));
check('https://streamable.com/abc123', canonicalize('https://streamable.com/e/abc123'));
check(null, canonicalize('https://streamable.com/pricing'));
check('https://i.imgur.com/abc1234.gifv', canonicalize('https://i.imgur.com/abc1234.gifv'));
check('https://www.tumblr.com/staff/1234567890', canonicalize('https://staff.tumblr.com/post/1234567890/slug'));
check('https://giphy.com/gifs/3oEjI6SIIHBdRxXI40', canonicalize('https://giphy.com/gifs/cat-3oEjI6SIIHBdRxXI40'));
check('https://tenor.com/view/cat-dance-12345678', canonicalize('https://tenor.com/view/cat-dance-12345678'));
check('https://soundcloud.com/artist/track-name', canonicalize('https://m.soundcloud.com/artist/track-name'));
check('https://on.soundcloud.com/aBcDe123', canonicalize('https://on.soundcloud.com/aBcDe123'));
check('https://www.bilibili.com/video/BV1xx411c7mD', canonicalize('https://www.bilibili.com/video/BV1xx411c7mD/'));
check('https://b23.tv/abc1234', canonicalize('https://b23.tv/abc1234'));
check('https://rumble.com/v1abc2-sample.html', canonicalize('https://rumble.com/v1abc2-sample.html'));
check('https://kick.com/streamer/clips/clip_01HABCDEFGHJKLMNPQRSTUVWX', canonicalize('https://kick.com/streamer/clips/clip_01HABCDEFGHJKLMNPQRSTUVWX'));

check(true, isShareLink(new URL('https://vm.tiktok.com/ZM8abc123/')));
check(true, isShareLink(new URL('https://fb.watch/abc123XY/')));
check(true, isShareLink(new URL('https://b23.tv/abc1234')));

// Host allowlist
check(true, isAllowedMediaUrl('https://video.twimg.com/a.mp4', 'x'));
check(true, isAllowedMediaUrl('https://pbs.twimg.com/media/a.jpg', 'x'));
check(false, isAllowedMediaUrl('https://video.twimg.com.evil.com/a.mp4', 'x'));
check(false, isAllowedMediaUrl('http://video.twimg.com/a.mp4', 'x'));
check(true, isAllowedMediaUrl('https://v.redd.it/abc/DASH_720.mp4', 'reddit'));
check(true, isAllowedMediaUrl('https://i.redd.it/abc.gif', 'reddit'));
check(false, isAllowedMediaUrl('https://evil.v.redd.it/a.mp4', 'reddit'));
check(true, isAllowedMediaUrl('https://v1.pinimg.com/a.mp4', 'pinterest'));
check(true, isAllowedMediaUrl('https://instagram.fcjb3-1.fna.fbcdn.net/a.mp4', 'instagram'));
check(true, isAllowedMediaUrl('https://scontent.cdninstagram.com/a.mp4', 'instagram'));
check(true, isAllowedMediaUrl('https://rr1---sn-abc.googlevideo.com/videoplayback', 'youtube'));
check(false, isAllowedMediaUrl('https://googlevideo.com.evil.com/a', 'youtube'));
check(true, isAllowedMediaUrl('https://v16.tiktokcdn.com/v.mp4', 'tiktok'));
check(true, isAllowedMediaUrl('https://bsky.social/xrpc/com.atproto.sync.getBlob?did=a&cid=b', 'bluesky'));

// X parser (video + HD + photo)
check(true, xSyndicationToken('2131584502346698844').length > 0);
const xPayload = {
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
    {
      media_url_https: 'https://pbs.twimg.com/media/photo1.png',
    },
  ],
};
const xItems = parseXJson(xPayload);
check(2, xItems.length);
check('https://video.twimg.com/v/avc1/720x1280/hd720.mp4', xItems[0].videoUrl);
check('image', xItems[1].kind);
check('image/png', xItems[1].mimeType);
check('https://video.twimg.com/v/avc1/1080x1920/hd1080.mp4', parseXJson(xPayload, 'hd')[0].videoUrl);

// Reddit parser (MPD auto/HD/audio + Gallery JSON)
check(
  'https://v.redd.it/abc123/DASHPlaylist.mpd?a=1&v=1',
  parseRedditManifestAttr('<div data-mpd-url="https://v.redd.it/abc123/DASHPlaylist.mpd?a=1&amp;v=1">'),
);
const mpdXml = `<MPD><Period>
  <AdaptationSet contentType="video">
    <Representation bandwidth="2509630" codecs="avc1.4d401f" height="720" mimeType="video/mp4" width="786"><BaseURL>DASH_720.mp4</BaseURL></Representation>
    <Representation bandwidth="4800000" codecs="avc1.640028" height="1080" mimeType="video/mp4" width="1178"><BaseURL>DASH_1080.mp4</BaseURL></Representation>
  </AdaptationSet>
  <AdaptationSet contentType="audio">
    <Representation bandwidth="128000" codecs="mp4a.40.2" mimeType="audio/mp4"><BaseURL>DASH_AUDIO_128.mp4</BaseURL></Representation>
  </AdaptationSet>
</Period></MPD>`;
const redClip = parseRedditMpd('https://v.redd.it/9q4yfeaco18e1/DASHPlaylist.mpd', mpdXml);
check('https://v.redd.it/9q4yfeaco18e1/DASH_720.mp4', redClip?.videoUrl);
check('https://v.redd.it/9q4yfeaco18e1/DASH_AUDIO_128.mp4', redClip?.audioUrl);
check('https://v.redd.it/9q4yfeaco18e1/DASH_1080.mp4', parseRedditMpd('https://v.redd.it/9q4yfeaco18e1/DASHPlaylist.mpd', mpdXml, 'hd')?.videoUrl);
check('audio', parseRedditMpd('https://v.redd.it/9q4yfeaco18e1/DASHPlaylist.mpd', mpdXml, 'audio')?.kind);
const redGal = parseRedditPostJson([{ data: { children: [{ data: { gallery_data: { items: [{ media_id: 'm1' }] }, media_metadata: { m1: { s: { u: 'https://i.redd.it/p.jpg?a=1&amp;b=2' } } } } }] } }]);
check('image', redGal[0]?.kind);
check('https://i.redd.it/p.jpg?a=1&b=2', redGal[0]?.videoUrl);

// Pinterest parser (MP4 + HLS + Image)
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
check('https://v1.pinimg.com/videos/mc/720p/a.mp4', pinItems[0].videoUrl);
const pinHls = parsePinterestJson({
  resource_response: { data: { videos: { video_list: { V_HLSV4: { url: 'https://v1.pinimg.com/videos/mc/hls/a.m3u8' } } } } },
});
check(true, pinHls[0]?.isHls);
const pinImg = parsePinterestJson({
  resource_response: { data: { images: { orig: { url: 'https://i.pinimg.com/originals/a.jpg' } } } },
});
check('image', pinImg[0]?.kind);

// Instagram parser
const igHtml = `<html><script data-sjs>{"require":[["R",{"data":{"xig_polaris_media":{"if_not_gated_logged_out":{"video_versions":[{"type":101,"url":"https:\\/\\/instagram.fcjb3-1.fna.fbcdn.net\\/v\\/main.mp4?a=1\\u0026b=2"}]}}}}]]}</script></html>`;
const igJson = extractInstagramScriptFromHtml(igHtml);
check(true, igJson !== null);
const igItems = parseInstagramPolarisJson(igJson!);
check('https://instagram.fcjb3-1.fna.fbcdn.net/v/main.mp4?a=1&b=2', igItems[0].videoUrl);

// YouTube parser (auto, HD, WebM, audio)
const ytData = {
  videoDetails: { isLive: false },
  streamingData: {
    adaptiveFormats: [
      { url: 'https://rr1.googlevideo.com/v720', mimeType: 'video/mp4; codecs="avc1.4d401f"', width: 1280, height: 720, bitrate: 2000000, contentLength: '5000000' },
      { url: 'https://rr1.googlevideo.com/v1080', mimeType: 'video/mp4; codecs="avc1.640028"', width: 1920, height: 1080, bitrate: 4500000, contentLength: '12000000' },
      { url: 'https://rr1.googlevideo.com/webm', mimeType: 'video/webm; codecs="vp09"', width: 1280, height: 720, bitrate: 1500000, contentLength: '4000000' },
      { url: 'https://rr1.googlevideo.com/a140', mimeType: 'audio/mp4; codecs="mp4a.40.2"', bitrate: 128000, contentLength: '1000000' },
      { url: 'https://rr1.googlevideo.com/a251', mimeType: 'audio/webm; codecs="opus"', bitrate: 140000, contentLength: '1000000' },
    ],
  },
};
check('https://rr1.googlevideo.com/v720', parseYouTubePlayerJson(ytData, 'auto')[0]?.videoUrl);
check('https://rr1.googlevideo.com/a140', parseYouTubePlayerJson(ytData, 'auto')[0]?.audioUrl);
check('https://rr1.googlevideo.com/v1080', parseYouTubePlayerJson(ytData, 'hd')[0]?.videoUrl);
check('video/webm', parseYouTubePlayerJson(ytData, 'webm')[0]?.mimeType);
check('audio/mp4', parseYouTubePlayerJson(ytData, 'audio')[0]?.mimeType);

// TikTok, Facebook, Threads, Bluesky, Vimeo, Twitch, Snapchat, Dailymotion, LinkedIn, Streamable, Imgur, Tumblr, Giphy, Tenor, Bilibili, Rumble, Kick
const ttHtml = `<script id="__UNIVERSAL_DATA_FOR_REHYDRATION__">{"__DEFAULT_SCOPE__":{"a":{"itemStruct":{"video":{"playAddr":"https://v16.tiktokcdn.com/v.mp4"},"music":{"playUrl":"https://sf16.tiktokcdn.com/m.mp3"}}}}}</script>`;
check('https://v16.tiktokcdn.com/v.mp4', parseTikTokHtml(ttHtml, 'auto')[0]?.videoUrl);
check('audio/mpeg', parseTikTokHtml(ttHtml, 'audio')[0]?.mimeType);

check('https://video.fna.fbcdn.net/hd.mp4', parseFacebookHtml('{"browser_native_hd_url":"https:\\/\\/video.fna.fbcdn.net\\/hd.mp4"}', 'hd')[0]?.videoUrl);
check('https://scontent.cdninstagram.com/t/v.mp4', parseThreadsHtml('<script type="application/json">{"post":{"video_versions":[{"type":101,"url":"https://scontent.cdninstagram.com/t/v.mp4"}]}}</script>')[0]?.videoUrl);
check(true, parseBlueskyThreadJson({ thread: { post: { author: { did: 'did:plc:abc' }, embed: { $type: 'app.bsky.embed.video#view', cid: 'baf123' } } } })[0]?.videoUrl.includes('getBlob'));
check('https://vod-progressive.akamaized.net/720.mp4', parseVimeoConfigJson({ request: { files: { progressive: [{ width: 1280, height: 720, url: 'https://vod-progressive.akamaized.net/720.mp4' }] } } })[0]?.videoUrl);
check(true, parseTwitchClipJson([{ data: { clip: { playbackAccessToken: { signature: 's', value: 't' }, videoQualities: [{ quality: '720', sourceURL: 'https://production.assets.clips.twitchcdn.net/c.mp4' }] } } }])[0]?.videoUrl.includes('sig=s'));
check('https://cf-st.sc-cdn.net/v.mp4', parseSnapchatHtml('<meta property="og:video" content="https://cf-st.sc-cdn.net/v.mp4">')[0]?.videoUrl);
check(true, parseDailymotionJson({ qualities: { auto: [{ type: 'application/x-mpegURL', url: 'https://vod.dmcdn.net/m.m3u8' }] } })[0]?.isHls);
check('https://dms.licdn.com/v.mp4', parseLinkedInHtml('<video data-sources="[{&quot;src&quot;:&quot;https://dms.licdn.com/v.mp4&quot;,&quot;data-bitrate&quot;:1000}]"></video>')[0]?.videoUrl);
check('https://cdn-cf-east.streamable.com/a.mp4', parseStreamableJson({ files: { mp4: { url: '//cdn-cf-east.streamable.com/a.mp4' } } })[0]?.videoUrl);
check('image/gif', parseImgurHtml('<meta property="og:image" content="https://i.imgur.com/a.gif">', 'gif')[0]?.mimeType);
check('https://va.media.tumblr.com/v.mp4', parseTumblrHtml('<meta property="og:video" content="https://va.media.tumblr.com/v.mp4">')[0]?.videoUrl);
check('image/gif', extractGiphy(new URL('https://giphy.com/gifs/3oEjI6SIIHBdRxXI40'), 'gif')[0]?.mimeType);
check('image/gif', parseTenorHtml('<meta property="og:image" content="https://media.tenor.com/abc/cat.gif">', 'gif')[0]?.mimeType);
check('https://upos-sz.bilivideo.com/v.mp4', parseBilibiliPlayJson({ data: { durl: [{ url: 'http://upos-sz.bilivideo.com/v.mp4' }] } })[0]?.videoUrl);
check('video/webm', parseRumbleJson({ ua: { mp4: { 720: { url: 'https://sp.rmbl.ws/a.mp4' } }, webm: { 720: { url: 'https://sp.rmbl.ws/a.webm' } } } }, 'webm')[0]?.mimeType);
check(true, parseKickClipJson({ clip: { clip_url: 'https://clips.kick.com/a.m3u8' } })[0]?.isHls);

// HLS playlist parser
const hlsMaster = `#EXTM3U
#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",DEFAULT=YES,URI="audio.m3u8"
#EXT-X-STREAM-INF:BANDWIDTH=1500000,RESOLUTION=1280x720,AUDIO="aud"
720p.m3u8
#EXT-X-STREAM-INF:BANDWIDTH=4000000,RESOLUTION=1920x1080,AUDIO="aud"
1080p.m3u8`;
const hlsAuto = pickHlsVariant(hlsMaster, 'https://v1.pinimg.com/videos/master.m3u8', 'auto');
check('https://v1.pinimg.com/videos/720p.m3u8', hlsAuto?.videoPlaylistUrl);
check('https://v1.pinimg.com/videos/audio.m3u8', hlsAuto?.audioPlaylistUrl);
const hlsHd = pickHlsVariant(hlsMaster, 'https://v1.pinimg.com/videos/master.m3u8', 'hd');
check('https://v1.pinimg.com/videos/1080p.m3u8', hlsHd?.videoPlaylistUrl);
const hlsPl = parseMediaPlaylist('#EXTM3U\n#EXT-X-MAP:URI="init.mp4"\n#EXTINF:2.0,\nseg1.m4s\nseg2.m4s', 'https://v1.pinimg.com/videos/720p.m3u8');
check('https://v1.pinimg.com/videos/init.mp4', hlsPl.initUrl);
check(2, hlsPl.segments.length);

// MP4 ctts repair (Twitter-vork 0x00000001 -> 0x00000000)
const fakeMp4 = new Uint8Array([
  0, 0, 0, 32, 0x6d, 0x6f, 0x6f, 0x76,
  0, 0, 0, 24, 0x63, 0x74, 0x74, 0x73,
  0, 0, 0, 1,
  0, 0, 0, 1,
  0, 0, 0, 1,
  0, 0, 0, 100,
]);
check(true, repairMp4Ctts(fakeMp4));
check(0, fakeMp4[19]);
check(false, repairMp4Ctts(fakeMp4));

console.log(`${passed} web unit checks passed.`);
