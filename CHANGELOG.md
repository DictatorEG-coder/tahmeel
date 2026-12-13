# Changelog

All notable changes are listed here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and versions follow
[Semantic Versioning](https://semver.org/).

## [Unreleased]

### Added
- Reader: a searchable in-app library for downloaded CBZ manga chapters, with direct opening in the built-in reader.
- Playback: a built-in Media3 player for completed video and audio downloads.
- Playback: a MediaSession foreground service to continue audio outside the player screen and expose Android system media controls (awaiting CI and device verification).

### Changed
- Telegram floating banner now identifies the channel as the source for updates and new releases.
- Manga chapter URLs ending in numeric segments are classified as chapter pages, not series catalogues.
- Manga chapter archive downloads are capped below the reader's safe archive-size limit for low-memory devices.


### Added

- Settings: number of simultaneous downloads (1 to 4, default 2)

### Added

- Tools tab: SRT subtitles (only the languages the link really offers), trim without re-encoding (or exact with re-encoding), compress with three levels, convert to MP4, and audio extraction to M4A. The original file is never changed
- New launcher icon with adaptive and monochrome layers
- Media3 Transformer as a dependency (Apache-2.0), listed in THIRD_PARTY_NOTICES
- Setting for how many downloads run at once (1 to 4, default 2); the notification shows a count when several run

### Changed

- Engine 1.4.0: the download right after a preview reuses the preview's extraction instead of extracting the link again (the slowest step on YouTube)
- Video and audio streams download at the same time instead of one after the other
- HLS/DASH streams fetch up to 4 fragments at once, with more fragment and extractor retries
- An extraction that exceeds 150 seconds (all YouTube clients together) fails with a clear "took too long" message instead of waiting forever
- yt-dlp's verbose output is off; it only slowed the engine down

## [1.3.0] - 2026-10-28

### Added

- A build for Google Play (`TAHMEEL_STORE=1`) that loads no downloaded code, never checks for updates and refuses YouTube links
- Privacy policy and a Play publishing guide
- A note in Settings about privacy and download rights
- A Telegram channel button at the bottom right of Home and Downloads. It opens into a short invitation for five seconds when the app starts, then stays as an icon
- A refresh icon beside the version number in Settings that only reports whether a newer version exists

### Changed

- Downloads are saved to `Download/Tahmeel` by default, video and audio alike
- Links from unsupported sites fail at once with a clear message instead of a general error
- A failed preview shows a short note from the engine under the message
- App data is excluded from cloud backup and device transfer

### Removed

- Spotify links. The app no longer looks songs up on YouTube
- The diagnostics log and its save, share and clear buttons. The first start deletes the log files older versions wrote to `Download/Tahmeel`

### Fixed

- A link that was just downloaded is no longer filled in again from the clipboard

## [1.2.2] - 2026-10-27

### Changed

- The download button of a playlist stays pinned at the bottom of the screen
- The update check button is gone; the version number sits at the end of Settings
- One delete-all button instead of one per playlist

## [1.2.1] - 2026-10-27

### Changed

- The app no longer installs updates itself. Settings only reports when a newer version exists, and the install permission is gone

## [1.2.0] - 2026-10-27

### Added

- Choose the folder where downloads are saved
- Delete all finished, failed or canceled downloads at once, and per playlist
- Update check button in the Settings footer, replacing the updates card

### Changed

- Settings are grouped into sections, and the version number sits at the bottom

### Fixed

- Canceling a download that had not reported progress yet did nothing until it started

## [1.1.0] - 2026-10-26

### Added

- Quality sheet over the sharing app, and a quick mode that downloads the best quality directly
- Playlists, albums and multi-video posts with item selection and grouped progress
- Spotify tracks, albums and playlists, downloaded as audio through YouTube search
- Audio-only sites such as SoundCloud, and HLS downloads remuxed into MP4
- YouTube challenge solving with QuickJS-NG, and browser TLS fingerprints with curl_cffi
- Clipboard detection and a single paste or clear button inside the link field
- In-app updates from GitHub releases, and signed updates for the download engine
- Download log for the last 100 downloads, with save, share and clear
- Statistics in Settings

### Fixed

- Downloads failed because shrinking renamed the progress callback
- Vertical videos were labelled by their long side

## [1.0.0] - 2026-10-26

### Added

- Download from the share menu or a pasted link, with preview and quality choice
- Background downloads with a progress notification, saved to the gallery
- Download list with play, share, delete and retry

### Added
- Video playback: Android Picture-in-Picture for the built-in player on supported Android versions. Audio playback remains foreground-only; background audio is not yet implemented.
