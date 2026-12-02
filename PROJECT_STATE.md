# PROJECT_STATE — Tahmeel

Last reviewed: 2026-12-02
Working branch: dictator/stability-feature-foundation
Base branch: main

## Non-negotiable Dictator project rules

- Preserve the existing product identity, Arabic RTL interface, approved design, and every working feature. Do not redesign or remove functionality without explicit approval.
- Keep this file current in every substantial change: decisions, implemented work, remaining work, known bugs, last stopping point, and test evidence.
- Apply `speed-rules.md`: indexes for frequent filters/lookups/orderings; no N+1; no `SELECT *`; 20-item pagination only for feed-like collections that need it; cache slowly changing reference data with expiry.
- Do not claim a feature is complete because code was written. Track separately: implemented, compiled, automated-tested, device-tested, and release-verified.
- No private server, paid VPS, tracking, or account requirement. Prefer GitHub Releases for distribution/update metadata.
- Never embed GitHub tokens, signing passwords, private keys, or other secrets in the APK or repository.
- Keep the same app signing identity across updates. Never replace signing material or publish a release APK until the original keystore is confirmed.
- Network calls must have finite connect/read/overall budgets, bounded retries with backoff, cancellation, and user-visible failure states. No indefinite spinners.
- Bound memory, queue size, metadata extraction, concurrent work, temporary files, and diagnostic output. Clean temporary files on success, failure, cancellation, and recovery.
- Protect the UI thread. Handle lifecycle changes, process death, Android background restrictions, storage failures, low-memory devices, and offline/poor-network conditions.
- Validate external URLs, manifests, file sizes, hashes, MIME types, and paths. Treat remote metadata as untrusted.
- Do not weaken Android security or ask for broad permissions when scoped storage/system pickers suffice.

## Current baseline (from main)

- Flutter app with native Kotlin download service/store and Python yt-dlp engine through Chaquopy.
- Package: `app.tahmeel`; version: `1.3.0+6`.
- Android `minSdk=29` (Android 10); release ABI filter currently only `arm64-v8a`.
- Existing capabilities include link preview, single downloads, playlists/multi-video posts (up to 200 entries), queue/concurrency settings, MediaStore/custom-folder saving, share-sheet entry, subtitles to SRT, and local media tools.
- Existing downloader resume support is configured through yt-dlp `continuedl`; true pause/resume UI and guaranteed recovery from every interrupted transfer are not yet verified.
- Existing app updater only checks a manifest and reports a newer version. It does not download/install the APK.
- App updater manifest URL was corrected on the working branch to the real repository. The release manifest/workflow and APK download/install flow still need implementation and verification.
- `speed-rules.md` exists and is mandatory.

## Compatibility facts and constraints

- The current release configuration is not universal: it excludes 32-bit ARM and x86 ABIs and requires Android 10 or newer.
- Do not lower minSdk or add ABIs until Chaquopy, Python wheels, QuickJS binaries, Media3, and all native libraries are confirmed compatible and built for that target.
- Do not promise support for every site: support depends on yt-dlp extractors, authentication restrictions, DRM, site policy, codecs, and device capabilities.
- Do not promise 4K/MP3 320 kbps unless the source actually offers those formats and the app can produce them without false upscaling.
- Do not add cookie/account scraping, DRM circumvention, or bypass of access controls.

## Feature backlog (prioritized for reliability)

### P0 — correctness and stability
- Fix the app-update manifest URL and implement a secure, user-confirmed APK update flow only after signing-key continuity is verified.
- Add bounded update download, SHA-256 verification, APK package/version checks, safe FileProvider sharing, and install-permission handling.
- Audit download service races, cancellation, worker-count changes, service shutdown, Android 14/15 foreground-service rules, and process-death recovery.
- Ensure every operation has timeout/cancel/error completion; no stuck progress indicators.
- Test low storage, permission denial, offline transitions, slow DNS, HTTP 403/429/5xx, expired URLs, corrupted partial files, and app background/foreground transitions.
- Add real device test matrix and preserve test evidence.

### P1 — download experience
- Multi-link paste/import with URL validation, duplicate detection, bounded queue insertion, and per-item errors.
- Real pause/resume controls backed by persisted partial-file state and safe retry semantics.
- Adaptive concurrency based on user preference, available memory, thermal/battery state where reliable, and network constraints; conservative default on low-end devices.
- Better audio format selection and clear distinction between source audio quality and transcoded output.
- Better subtitle output options, with clear limitations and no claims of speech-to-text unless implemented and tested.
- Per-download destination support using Storage Access Framework without broad storage permissions.

### P2 — media tools
- Clip selection and preview, with fast keyframe-aware mode and exact re-encode mode clearly distinguished.
- Multiple clip export, thumbnail export, and subtitle embedding only when supported by available Android codecs.
- Data-saving mode that reports estimated size honestly; do not claim same quality unless verified.

### P3 — ecosystem
- Browser share/extension workflow only where Android browser APIs permit it; no Windows/Premiere-only promises.
- Broader extractor compatibility through controlled yt-dlp updates and regression tests.

## Required test gates

1. Dart format, Flutter analyze, Flutter unit/widget tests.
2. Python pytest suite, including cancellation, timeout, URL parsing, formats, subtitles, and store behavior.
3. Android debug and release build on CI.
4. Verify ABI and minSdk of every artifact.
5. Install/update test using the exact same signing key as the current public APK.
6. Physical-device matrix: low RAM, mid-range, current Android, slow Wi-Fi, mobile data, offline, low storage, and process termination.
7. Release verification: install APK, download known legal test media, cancel/retry, verify saved media, and test update from previous signed version.

## Current change session

- Created branch `dictator/stability-feature-foundation` from `main`.
- Confirmed GitHub write access.
- Working-branch changes so far: corrected the updater repository URL; capped concurrent downloads according to Android low-RAM/memory class; moved active download work files from evictable cache to private persistent storage; retained partial files on transient network/timeout failures while distinguishing media-save errors; removed partial files when history rows are deleted; capped native engine-channel worker threads; documented adaptive concurrency and recovery behavior in `docs/SPEC.md` and `docs/DEVICE_COMPATIBILITY.md`.
- Automated compilation/tests and physical-device tests have not yet been run for these changes. No feature is marked compiled or device-tested in this session.
- Last verified base remote state: `main` at commit `f66c725fdd6ad367a4171a127f8ab0d1fecac04e`.
- Next action: run CI on the working branch, fix any failures, then implement the remaining P0 update flow and test it before feature expansion.
