# Tahmeel Pro Max implementation status

Last updated: 2026-12-13
Working branch: dictator/pro-max-site-reader-player
Pull request: https://github.com/DictatorEG-coder/tahmeel/pull/27
Base: dictator/engine-update-center-verified

## Implemented on this branch

- Corrected Telegram update-banner wording; the destination remains the update channel.
- Recognize numeric manga chapter URLs such as `/manga/<slug>/1/` separately from series catalogues.
- Bound manga page/archive sizes for low-memory devices.
- Add a searchable in-app CBZ reading library backed by completed local downloads.
- Add internal video/audio playback using Android Media3.
- Add Android Picture-in-Picture for video playback (API 26+).
- Add a Media3 MediaSession foreground service for background playback and Android system media controls; Android build is running, physical-device behavior remains unverified.
- Add bounded multi-link paste/import: up to 20 links and 100 queued items per submission, sequential extraction, saved default quality, playlist enqueue, and per-link failure reporting; Flutter analysis is being rerun after lint cleanup.
- Add a Media3 MediaSession foreground service for playback continuity outside the player screen, including system media controls and background audio; newly committed and awaiting CI/device verification.
- Keep the feature work isolated from `main`; no stable update publication is enabled by branch CI.

## Automated verification

Previous verified workflow run (before background playback service): https://github.com/DictatorEG-coder/tahmeel/actions/runs/49043811209

The MediaSession background-playback changes are newer than that APK and must pass a fresh CI build before they are considered build-verified.

- Flutter dependency resolution, formatting, analysis, and tests: passed.
- Python engine tests: passed.
- Android ARM64 release APK build: passed.
- APK signature verification: passed (v2 signer present).
- Candidate release upload to `DictatorEG2/Tahmeeleg`: passed.
- Stable central update publication: skipped as intended.

Candidate:
- Release: https://github.com/DictatorEG2/Tahmeeleg/releases/tag/tahmeel-ci-49043811209-2
- APK: https://github.com/DictatorEG2/Tahmeeleg/releases/download/tahmeel-ci-49043811209-2/app-release.apk
- SHA-256: `469c1ec87696d2ab794ed44e42419108144cd128b766aeaab587736691292d9d`
- Signing certificate SHA-256: `57b74c7b5e0a975e1ff2be71bd8333c240d41f89985e8f783ad78e726b0c786b`

## Not yet verified on a physical device

- Internal playback and PiP behavior on Android 13.
- CBZ reading flow from completed downloads.
- Actual extraction/download on Stardima, StarzManga, and GamingFree URLs.
- Pause/resume after process death; persisted partial state exists but recovery is not device-verified.
- Full season/episode discovery on arbitrary non-yt-dlp websites.

## Remaining scope

- Real multi-link paste/import with duplicate detection and per-link results.
- MP3 transcoding (must first choose and validate an Android-compatible encoder; do not relabel M4A as MP3).
- Playlist/season discovery for supported sites, with a bounded and selectable result list.
- Data-saving mode with honest quality/size estimates.
- Browser/share workflow improvements.
- Validate the new background playback service, notification/media controls, Android 13/14 foreground-service behavior, and playback lifecycle on a physical device.
- Broader site regression coverage and physical-device testing.

## Release safety

- This is a CI candidate, not a stable app update.
- Do not merge PR #27 or publish to `Dictator-Updates` until review and user approval.
- Do not regenerate or replace signing keys.
- No site should be advertised as supported until its real URL is tested on-device.
