# Tahmeel

**English** · [العربية](README.ar.md)

An Android app that saves videos and audio from Facebook, YouTube, TikTok, Instagram and many other sites to your phone.

Share a post from any app and pick a quality in a sheet that opens on top of it, or paste a link. The download runs on the phone itself and nothing passes through a Tahmeel server. No Tahmeel account is needed; Telegram can optionally be connected directly on the device for posts your Telegram account is allowed to view. Sites block a phone's own connection far less often than the shared servers that most download services use.

<p>
  <img src="docs/screenshots/light-share.png" width="200" alt="Quality sheet over the sharing app">
  <img src="docs/screenshots/light-home.png" width="200" alt="Home screen with a video preview">
  <img src="docs/screenshots/light-downloads.png" width="200" alt="Download list with a playlist">
  <img src="docs/screenshots/dark-settings.png" width="200" alt="Settings in the dark theme">
</p>

The interface is in Arabic.

## What it does

- Opens from the share menu with a quality sheet, so you stay in the app you were using. A quick mode skips the sheet and saves the best quality
- Fills in a link you copied as soon as you open the app
- Downloads playlists, albums and posts with several videos; you pick the items and follow each one
- Keeps downloading in the background with a progress notification, and saves to `Download/Tahmeel` or a folder you choose
- Downloads up to four files at once (a setting), fetching a video and its audio side by side
- Tools tab: saves a video's subtitles as SRT, trims a clip without re-encoding, compresses, converts to MP4 and extracts audio to M4A, all on the phone and without touching the original
- Updates its downloader on its own and tells you in Settings when a new app version exists
- Keeps no Tahmeel account, analytics or log files. Optional Telegram session data is encrypted on the phone. Details in [docs/PRIVACY.md](docs/PRIVACY.md)

[Read how it works](docs/how-it-works.md)

## Supported sites

Facebook, YouTube, TikTok, Instagram (public posts), Telegram, X, Dailymotion, SoundCloud, Reddit, Pinterest, Snapchat Spotlight, Twitch, Vimeo, Bluesky, LinkedIn, Tumblr, VK, Bilibili, Likee, Rumble, and Kick. Links from other sites are refused.

Telegram public posts can use the public embed extractor. Connecting a Telegram account also enables channel links and private posts that the signed-in account can already access. Other sites' private posts and login-walled media are not supported.

## Install

Download `tahmeel.apk` from the [latest release](https://github.com/YOUR_GITHUB_USER/tahmeel/releases/latest) and open it on the phone. Android 10 or later on a 64-bit ARM phone is required. Later versions are offered inside the app.

## Build

See [docs/building.md](docs/building.md). In short:

```bash
tools/fetch-qjs.sh
flutter build apk --release --target-platform android-arm64
```

## Contributing

A bug report is most useful with the link, the message the app showed and your Android version. For code changes read [CONTRIBUTING.md](CONTRIBUTING.md) and [docs/SPEC.md](docs/SPEC.md).

## License

[MIT](LICENSE). Tahmeel is a modified and extended version of [Nazzel](https://github.com/Zaky1m/nazzel) by Zaky1m, which is also MIT; the original copyright notice is kept in LICENSE and the changes are listed in [docs/MODIFICATIONS.md](docs/MODIFICATIONS.md). Bundled components keep their own licenses, listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

## References

- [yt-dlp](https://github.com/yt-dlp/yt-dlp), which does the downloading
- [QuickJS-NG](https://github.com/quickjs-ng/quickjs) and [curl_cffi](https://github.com/lexiforest/curl_cffi), which help with YouTube and sites that check browsers
- [Chaquopy](https://github.com/chaquo/chaquopy), which runs Python on Android
