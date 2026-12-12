# ClipBeam

<img src="docs/assets/clipbeam-icon.jpg" alt="ClipBeam app icon" width="84" height="84">

ClipBeam turns public videos from X, Instagram, Reddit, and Pinterest into MP4s you can send on Android—or right from your browser via **[ClipBeam Web](https://clipbeam-flame.vercel.app)** (`web/`). It also handles animated GIFs from X.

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

ClipBeam uses fast native HTTP extraction for X, Instagram, Reddit, and Pinterest (with `yt-dlp` fallback), repairs malformed MP4 `ctts` composition timing box headers, and checks that Android can read the result. Temporary clips stay in private cache and are deleted automatically right after sharing (and whenever a new share starts), leaving zero clutter and zero Downloads or Gallery copies. The receiving app can retain its own copy.

| Platform | Supported links |
| --- | --- |
| X | Public `x.com` and `twitter.com` video and GIF posts |
| Instagram | Public Reels, video posts, and video carousels, including share links that redirect to the post |
| Reddit | Public Reddit-hosted videos from post links, Reddit share links, and `v.redd.it` links |
| Pinterest | Public video Pins, including `pin.it` links that redirect to a Pin |

The Lite build uses public, non-live MP4 streams, preferring H.264 up to 720p. It handles up to four clips per post with a 64 MiB limit per clip. Compatible separate Reddit audio and video tracks are combined on Android. Downloads require a compatible public stream. Photo posts and Pins without video are unsupported. If a share link fails, open it and copy the full post address.

## Install ClipBeam 0.4.0 Lite

[Download ClipBeam-0.4.0-lite.apk](https://github.com/SuryaNarayanaa/ClipBeam/releases/download/v0.4.0-lite/ClipBeam-0.4.0-lite.apk) (or grab the rolling CI build from [Latest Build](https://github.com/SuryaNarayanaa/ClipBeam/releases/tag/latest)) for Android 8.0 or later on arm64 or x86_64. Open the APK on your device and follow Android's install prompt, or use ADB from a computer with USB debugging enabled.

```powershell
adb install -r .\ClipBeam-0.4.0-lite.apk
```

Every push to `main` and every `v*` tag automatically runs the JVM test suite and builds/publishes the latest APK via GitHub Actions ([build-release.yml](.github/workflows/build-release.yml)). This APK is debug-signed; an existing install must use the same signing key for an in-place update.

## Build from source

Use JDK 17, Gradle 8.14, and Android SDK Platform 35 with Build Tools 35.0.0. Set `ANDROID_HOME` or select the SDK in Android Studio.

```powershell
gradle :app:assembleDebug
Copy-Item .\app\build\outputs\apk\debug\app-debug.apk .\ClipBeam-0.4.0-lite.apk
```

The default build includes arm64 and x86_64. Add `-PclipAbi=arm64-v8a` for an arm64-only APK. Run the JVM URL and document-picker tests with `bash tests/run.sh`.

## License and dependencies

ClipBeam is licensed under [GPL-3.0](LICENSE). It uses [youtubedl-android 0.18.1](https://github.com/junkfood02/youtubedl-android/tree/v0.18.1) for public clip extraction and AndroidX Core's FileProvider for read-only sharing. The Lite APK excludes FFmpeg.

The bundled extractor is the [yt-dlp 2026.11.23 release](https://github.com/yt-dlp/yt-dlp/releases/tag/2026.11.23) ([source](https://github.com/yt-dlp/yt-dlp/tree/2026.11.23)). Its SHA-256 is `e8665ed64d6b9172773e812f891fb707a0cb1ee8d9ef4fc1acb00cabee4c5256`.
