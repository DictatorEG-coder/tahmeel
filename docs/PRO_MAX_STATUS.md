# Tahmeel Pro Max implementation status

Last updated: 2026-12-13  
Working branch: `dictator/pro-max-site-reader-player`  
Pull request: https://github.com/DictatorEG-coder/tahmeel/pull/27  
Base: `dictator/engine-update-center-verified`

## Implemented on this branch

- Corrected Telegram update-banner wording; the destination remains the update channel.
- Recognize numeric manga chapter URLs such as `/manga/<slug>/1/` separately from series catalogues.
- Bound manga page/archive sizes for low-memory devices.
- Add a searchable in-app CBZ reading library backed by completed local downloads.
- Add internal video/audio playback using Android Media3.
- Add Android Picture-in-Picture for video playback (API 26+).
- Add a Media3 MediaSession service for playback continuity outside the player screen and Android system media controls.
- Add bounded multi-link paste/import: up to 20 links per submission and 100 queued items, sequential extraction, saved default quality, playlist enqueue, and per-link failure reporting.
- Add Data Saver mode: remembers and restores the user's previous quality/concurrency preferences; while enabled it defaults to 480p, limits active downloads to one, and reduces HLS/DASH fragment concurrency from four to one.
- Bump bundled extractor engine version to 1.4.8 and add a Python regression test for fragment throttling.
- Keep feature work isolated from `main`; branch CI does not publish stable updates.

## Latest automated verification

Latest code commits are undergoing CI. Treat the new Data Saver feature as pending until the latest workflow on the current branch completes successfully.

Previously verified baseline (before Data Saver changes):
- Flutter formatting, analysis, and tests passed.
- Python engine tests passed.
- Android ARM64 release build and APK signature verification passed.
- Candidate release upload to `DictatorEG2/Tahmeeleg` passed.
- Stable central update publication was skipped as intended.

Previous candidate (does not contain Data Saver or the latest changes):
- Release: https://github.com/DictatorEG2/Tahmeeleg/releases/tag/tahmeel-ci-49129645921-1
- APK: https://github.com/DictatorEG2/Tahmeeleg/releases/download/tahmeel-ci-49129645921-1/app-release.apk
- SHA-256: `bbd751632d384393a16163a500b2205f521855d61e2bcfb2c15cd80da0b61636`

## Not yet verified on a physical device

- Internal playback, background audio, system media controls, and PiP behavior on Android 13.
- CBZ reading flow from completed downloads.
- Data Saver behavior and restoring preferences.
- Multi-link import and queue behavior.
- Actual extraction/download on Stardima, StarzManga, and GamingFree URLs.
- Pause/resume after process death; persisted partial state exists but recovery is not device-verified.
- Full season/episode discovery on arbitrary non-yt-dlp websites.

## MP3 implementation decision

- Media3 Transformer relies on Android MediaCodec encoders. Android's documented Transformer muxers cover MP4, WebM, AAC, Ogg, and WAV, but do not provide MP3 output.
- Genuine MP3 conversion therefore needs a separate MP3 encoder such as LAME plus a decoder path to PCM. No library has been integrated yet: its ARM64 packaging, maintenance, build compatibility, and license obligations must be checked first.
- Never relabel M4A/AAC as MP3.

## Remaining scope

- Integrate and test a maintained, compatible MP3 encoder with bounded-memory PCM decoding.
- Improve playlist/season discovery for supported sites, with bounded selectable results and real URL tests.
- Browser/share workflow improvements.
- Verify background playback, notification/media controls, Android foreground-service behavior, PiP, CBZ reading, multi-link, and Data Saver on a physical device.
- Broader site regression coverage and physical-device testing.

## Release safety

- This is a CI candidate, not a stable app update.
- Do not merge PR #27 or publish to `Dictator-Updates` until review and user approval.
- Do not regenerate or replace signing keys.
- No site should be advertised as supported until its real URL is tested on-device.
