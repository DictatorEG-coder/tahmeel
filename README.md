# Tahmeel

**English** · [العربية](README.ar.md)

An Android app for downloading videos, audio, playlists, torrents, manga chapters and supported documents directly to your phone.

Share a link from another app and choose a quality, or paste a URL. Downloads run on the phone itself: no Tahmeel account or private download server is required.

<p>
  <img src="docs/screenshots/light-share.png" width="200" alt="Quality sheet over the sharing app">
  <img src="docs/screenshots/light-home.png" width="200" alt="Home screen with a video preview">
  <img src="docs/screenshots/light-downloads.png" width="200" alt="Download list with a playlist">
  <img src="docs/screenshots/dark-settings.png" width="200" alt="Settings in the dark theme">
</p>

The interface is in Arabic.

## What it does

- Opens from the Android share menu with a quality picker, so you can stay in the app you were using. Quick mode can skip the picker and request the best available quality
- Detects a copied link when you open the app
- Downloads playlists, albums and posts containing multiple videos, with item selection and grouped progress
- Runs downloads in the background with progress notifications and saves to `Download/Tahmeel` or a folder you choose
- Lets you configure simultaneous downloads (1–4, depending on your device and settings)
- Includes on-device media tools: trim clips, compress video, convert supported media to MP4, extract audio to M4A, and save available subtitles as SRT. The original file is kept unchanged
- Supports Magnet links and direct HTTP(S) `.torrent` files through the built-in torrent engine. Torrent selection currently downloads one selected media file per queue item
- Downloads direct HTTP(S) media links. If the server supports HTTP range requests, an interrupted direct download can continue from its partial file
- Can collect publicly accessible manga/comic chapter images into a CBZ archive, and download directly linked PDF and EPUB files
- Tries a bounded embedded-player fallback when a supported page contains a discoverable video or media URL
- Checks for a newer app version and reports its availability in Settings

## Supported sites and content

The app uses maintained extractors for supported sites, including Facebook, YouTube, TikTok, Instagram (public posts), X, Dailymotion, SoundCloud, Reddit, Pinterest, Snapchat Spotlight, Twitch, Vimeo, Bluesky, LinkedIn, Tumblr, VK, Bilibili, Likee, Rumble and Kick.

Extractor compatibility can change as websites change. Embedded-player discovery is best-effort; a site or page is not guaranteed to work just because it contains a video. Private posts, DRM-protected media and content that requires signing in are not supported. Direct documents and manga chapters require publicly accessible file or image URLs.

## Privacy

Tahmeel does not require an account or send downloads through a Tahmeel server. It does not include analytics. See [docs/PRIVACY.md](docs/PRIVACY.md) for details.

[Read how it works](docs/how-it-works.md)

## Install

Download `tahmeel.apk` from the [latest release](https://github.com/DictatorEG-coder/tahmeel/releases/latest) and open it on your phone. The current build targets Android 10 or later on 64-bit ARM devices. Check the release notes for the requirements of each build.

## Build

See [docs/building.md](docs/building.md). In short:

```bash
tools/fetch-qjs.sh
flutter build apk --release --target-platform android-arm64
```

## Contributing

A useful bug report includes the source link, the exact message shown by the app and your Android version. For code changes, read [CONTRIBUTING.md](CONTRIBUTING.md) and [docs/SPEC.md](docs/SPEC.md).

## License

[MIT](LICENSE). Tahmeel is a modified and extended version of [Nazzel](https://github.com/Zaky1m/nazzel) by Zaky1m, which is also MIT; the original copyright notice is kept in LICENSE and the changes are listed in [docs/MODIFICATIONS.md](docs/MODIFICATIONS.md). Bundled components keep their own licenses, listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

## References

- [yt-dlp](https://github.com/yt-dlp/yt-dlp), which provides site extractors
- [libtorrent4j](https://github.com/aldenml/libtorrent4j), for BitTorrent support
- [QuickJS-NG](https://github.com/quickjs-ng/quickjs) and [curl_cffi](https://github.com/lexiforest/curl_cffi), which help with JavaScript challenges and sites that inspect browser connections
- [Chaquopy](https://github.com/chaquo/chaquopy), which runs Python on Android
