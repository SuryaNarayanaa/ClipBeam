# ClipBeam

<img src="docs/assets/clipbeam-icon.jpg" alt="ClipBeam app icon" width="84" height="84">

ClipBeam turns public videos, photos, GIFs, and audio from 20+ major platforms into clean, shareable files on Android—or right from your browser via **[ClipBeam Web](https://clipbeam-flame.vercel.app)** (`web/`).

## Demo

<video src="docs/clipbeam-demo.mp4" poster="docs/clipbeam-demo-poster.png" width="960" controls preload="metadata">
  <a href="docs/clipbeam-demo.mp4">Watch the ClipBeam demo</a>
</video>

[Watch the MP4](docs/clipbeam-demo.mp4) · [View the poster](docs/clipbeam-demo-poster.png)

This 24-second walkthrough shows ClipBeam 0.3.0 preparing a [public Reddit video](https://www.reddit.com/r/aww/comments/90bu6w/), sharing the MP4 through Android’s share sheet, and playing it in a test receiver. It ends with Instagram and Pinterest previews. Recorded on an Android 16 emulator with download waits shortened.

## Send a clip

1. Open a public video post and share it to **ClipBeam** for automatic handoff. For a preview first, paste the post URL into ClipBeam and tap **Prepare clip**.
2. With **Default share app** on, ClipBeam opens the selected app directly. Tap **Change** to pick an installed app that accepts MP4, such as WhatsApp or Telegram. Turn the setting off to use the Android share sheet.
3. In the receiving app, choose the conversation and confirm sending. A single compatible clip shared to ClipBeam opens the chosen app or the Android share sheet automatically.

The preview shows a frame from the video, its duration, dimensions, and file size. **Or attach via document picker** makes the clip available under the ClipBeam location in Android's document picker.

ClipBeam uses fast native HTTP extraction across all supported platforms (with `yt-dlp` fallback on Android), repairs malformed MP4 `ctts` composition timing box headers, remuxes separate video+audio streams (MP4/WebM) and HLS playlists with zero FFmpeg, extracts lossless M4A audio on demand, and checks that Android can read the result. Temporary files stay in private cache and are deleted automatically right after sharing (and whenever a new share starts), leaving zero clutter and zero Downloads or Gallery copies. The receiving app can retain its own copy.

### Supported Platforms

| Platform | Supported links | Supported media |
| --- | --- | --- |
| **YouTube** | `youtube.com/watch`, `/shorts`, `/embed`, `music.youtube.com`, `youtu.be` | MP4 (720p / HD), WebM (VP9+Opus), Audio (M4A / Opus) |
| **TikTok** | `tiktok.com/@user/video` & `/photo`, `vm.tiktok.com`, `vt.tiktok.com`, `/t/` | MP4 video, photo slideshows, audio (MP3/M4A) |
| **X (Twitter)** | `x.com`, `twitter.com`, `mobile.*`, `vxtwitter.com`, `fxtwitter.com`, `fixupx.com` | MP4 video, animated GIFs, photos (JPG/PNG/WebP) |
| **Instagram** | `instagram.com/reel`, `/p`, `/tv`, `/share/*` | Reels, videos, photos, mixed carousels |
| **Reddit** | `reddit.com/comments`, `/gallery`, `/r/*/s/*`, `redd.it`, `v.redd.it`, `i.redd.it` | DASH video+audio MP4, audio-only M4A, images, GIFs, galleries |
| **Facebook** | `facebook.com/watch`, `/reel`, `/videos`, `/share/*`, `fb.watch` | MP4 video (SD/HD), photos |
| **Threads** | `threads.net`, `threads.com` posts | MP4 video, photos, carousels |
| **Bluesky** | `bsky.app/profile/*/post/*` | Direct MP4 video, photos (JPG/PNG/WebP), embedded GIFs |
| **Pinterest** | `pinterest.*` (40+ regional domains), `pin.it` | MP4 & HLS video Pins, Story Pins, image Pins |
| **Vimeo** | `vimeo.com`, `player.vimeo.com` (public & unlisted hash links) | Progressive MP4 & HLS video |
| **Twitch** | `clips.twitch.tv`, `twitch.tv/*/clip/*`, `twitch.tv/videos/*` | MP4 clips (720p / HD) & VODs (`yt-dlp`) |
| **Snapchat** | `snapchat.com/spotlight/*`, `/p/*`, `/t/*`, `t.snapchat.com` | Spotlight MP4 video & Snap images |
| **Dailymotion** | `dailymotion.com/video/*`, `dai.ly/*` | MP4 & HLS video |
| **LinkedIn** | `linkedin.com/posts/*`, `/feed/update/*` | MP4 video & post images |
| **Streamable** | `streamable.com/*` | MP4 video |
| **Imgur** | `imgur.com/gallery/*`, `/a/*`, `i.imgur.com/*` | MP4, GIF, JPG, PNG, WebP albums & direct media |
| **Tumblr** | `tumblr.com/<blog>/<id>`, `<blog>.tumblr.com/post/<id>` | MP4 video, GIFs, photos |
| **Giphy & Tenor** | `giphy.com`, `media*.giphy.com`, `tenor.com`, `media*.tenor.com` | MP4 & native GIF |
| **SoundCloud** | `soundcloud.com/<artist>/<track>`, `on.soundcloud.com` | Audio (MP3 / OGG) |
| **Bilibili** | `bilibili.com/video/BV*`, `/av*`, `b23.tv/*` | MP4 video |
| **Rumble & Kick** | `rumble.com/*.html`, `/embed/*`, `kick.com/*/clips/*`, `/videos/*` | MP4, WebM, & HLS clips |

### Supported Formats

- **Video:** MP4 (H.264/AAC — `MP4 720p` default or `HD / Best`), WebM (VP9/Opus), QuickTime MOV, plus HLS (`.m3u8` fMP4 & MPEG-TS) and DASH (`.mpd`) remuxed directly to MP4/WebM with zero FFmpeg.
- **Audio:** M4A (AAC), MP3, OGG/Opus, WAV — including lossless **Audio** extraction (`.m4a`) from any MP4 video.
- **Images & Animation:** GIF, JPEG, PNG, WebP, AVIF (up to 4 items per post/carousel/gallery, 64 MiB limit per item; on Android, images and GIFs are also copied to the clipboard on auto-share).

## Install ClipBeam 0.5.0 Lite

[Download ClipBeam-0.5.0-lite.apk](https://github.com/SuryaNarayanaa/ClipBeam/releases/download/v0.5.0-lite/ClipBeam-0.5.0-lite.apk) (or grab the rolling CI build from [Latest Build](https://github.com/SuryaNarayanaa/ClipBeam/releases/tag/latest)) for Android 8.0 or later on arm64 or x86_64. Open the APK on your device and follow Android's install prompt, or use ADB from a computer with USB debugging enabled.

```powershell
adb install -r .\ClipBeam-0.5.0-lite.apk
```

Every push to `main` and every `v*` tag automatically runs the JVM test suite and builds/publishes the latest APK via GitHub Actions ([build-release.yml](.github/workflows/build-release.yml)). This APK is debug-signed; an existing install must use the same signing key for an in-place update.

## Build from source

Use JDK 17, Gradle 8.14, and Android SDK Platform 35 with Build Tools 35.0.0. Set `ANDROID_HOME` or select the SDK in Android Studio.

```powershell
gradle :app:assembleDebug
Copy-Item .\app\build\outputs\apk\debug\app-debug.apk .\ClipBeam-0.5.0-lite.apk
```

The default build includes arm64 and x86_64. Add `-PclipAbi=arm64-v8a` for an arm64-only APK. Run the JVM URL and document-picker tests with `bash tests/run.sh`.

## License and dependencies

ClipBeam is licensed under [GPL-3.0](LICENSE). It uses [youtubedl-android 0.18.1](https://github.com/junkfood02/youtubedl-android/tree/v0.18.1) for public clip extraction and AndroidX Core's FileProvider for read-only sharing. The Lite APK excludes FFmpeg.

The bundled extractor is the [yt-dlp 2026.11.23 release](https://github.com/yt-dlp/yt-dlp/releases/tag/2026.11.23) ([source](https://github.com/yt-dlp/yt-dlp/tree/2026.11.23)). Its SHA-256 is `e8665ed64d6b9172773e812f891fb707a0cb1ee8d9ef4fc1acb00cabee4c5256`.
