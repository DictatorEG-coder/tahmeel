# PROJECT_STATE — Tahmeel

Last reviewed: 2026-12-13
Working branch: dictator/pro-max-site-reader-player
Base branch: dictator/engine-update-center-verified
Pull request: #27 (draft; not merged)

## Current Pro Max feature branch work

- This branch is isolated from `main`; PR #27 is draft and has not been merged.
- Corrected Telegram update banner text, numeric manga chapter detection, bounded CBZ archive sizing, searchable local CBZ library, internal Media3 player, and video PiP.
- Added a Media3 `MediaSessionService` for background audio/system media controls. This code is committed but awaits the current Android CI build and physical-device testing.
- Added bounded multi-link paste/import: up to 20 links per submission and 100 queued items per batch, sequential metadata extraction, default-quality selection, playlist batch enqueue, and per-link failure reporting. This code awaits the current Flutter CI run.
- Prior candidate run 49043811209 verified Flutter/Python/Android build and APK v2 signature, but predates the background playback and multi-link commits. Do not distribute that APK as containing these latest changes.
- Latest verification run for current changes: https://github.com/DictatorEG-coder/tahmeel/actions/runs/49129414847 (in progress at last check).
- No stable update has been published; do not merge or publish without explicit approval.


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
- yt-dlp has `continuedl` enabled, but successful recovery remains source-dependent and requires physical-device verification.
- Existing app updater only checks a manifest and reports a newer version. APK download/install is not implemented.
- No stable versioned release with an `update.json` manifest was found. The only existing release is a prerelease debug APK.
- `speed-rules.md` exists and is mandatory.

## Compatibility facts and constraints

- The current release configuration is not universal: it excludes 32-bit ARM and x86 ABIs and requires Android 10 or newer.
- Do not lower minSdk or add ABIs until Chaquopy, Python wheels, QuickJS binaries, Media3, and all native libraries are confirmed compatible and built for that target.
- Do not promise support for every site: support depends on yt-dlp extractors, authentication restrictions, DRM, site policy, codecs, and device capabilities.
- Do not promise 4K/MP3 320 kbps unless the source actually offers those formats and the app can produce them without false upscaling.
- Do not add cookie/account scraping, DRM circumvention, or bypass of access controls.

## Branch review findings

The prior branch changes were reviewed before extending them. The branch must not be merged as-is until the remaining P0 work and release gates are satisfied.

- Good foundation retained: device-aware concurrency cap; move active work files out of evictable cache; preserve yt-dlp partials on transient network/timeouts; remove partial folders on history deletion; cap channel worker threads.
- Critical race found and fixed in this branch: cancellation previously marked a row canceled before the worker stopped, allowing an immediate retry to reuse the same output directory. The row now enters `canceling`; cancellation is registered atomically when a queued row is claimed; retry becomes available only after the worker exits. Process-death recovery maps `canceling` to `canceled`.
- Unbounded task queue found and fixed: `EngineChannel` now uses three workers and a bounded queue of 32 tasks, returning a busy error when saturated.
- Repository placeholders were corrected in README files, release script, privacy policy, app updater endpoint, and engine updater endpoint. A GitHub code search found no remaining `YOUR_GITHUB_USER` occurrences.
- Engine-update signing is not ready: `loader.py` still contains the intentional public-key placeholder, and the private Ed25519 key is not in the repository. Do not claim signed engine updates work until a matching key pair is configured.
- Android app release signing continuity is not verified. Do not publish an APK update until the original installed/public APK certificate and the release signing key are confirmed identical.

## Feature backlog (prioritized for reliability)

### P0 — correctness and stability
- Complete service lifecycle/race audit, including cancel, retry, worker-count changes, shutdown, Android 14/15 foreground-service rules, and process-death recovery.
- Bound temporary storage usage and define safe cleanup/retention for partial files.
- Implement a secure, user-confirmed APK update flow: bounded download, SHA-256 and size verification, package/version/certificate checks, FileProvider, and install-permission handling.
- Verify original Android signing-key continuity before any update APK is published.
- Ensure every operation has timeout/cancel/error completion; no stuck progress indicators.
- Test low storage, permission denial, offline transitions, slow DNS, HTTP 403/429/5xx, expired URLs, corrupted partial files, and app background/foreground transitions.
- Add real device test matrix and preserve test evidence.

### P1 — download experience
- Multi-link paste/import with URL validation, duplicate detection, bounded queue insertion, and per-item errors.
- Real pause/resume controls backed by persisted partial-file state and safe retry semantics.
- Adaptive concurrency based on user preference and conservative device memory profile; consider thermal/battery/network only when reliable.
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

- Reviewed PR #16 (7 original files; 12 commits) before extending it. PR remains draft and unmerged.
- Implemented on the working branch: cancellation state-machine fix; atomic registration of cancellation flags when claiming queue rows; cancellation recovery on process death; bounded native channel queue (3 workers, 32 pending tasks); user-visible busy response; repository URL corrections; updated compatibility and release documentation.
- Existing branch changes still include adaptive download concurrency, private persistent work directories, transient partial-file retention, deletion cleanup, and bounded engine-channel workers.
- CI run `46938340047` for source commit `7179389b8b8db2a97845e0f1aae6478e5cb8b8df`: engine and Flutter jobs passed; Android debug build failed at Kotlin compilation because `Store.requestCancel` omitted the `downloads` table argument to SQLite `update`. Corrected in commit `99b99cb21afb62585602718bb09069473fe0f56b`; the next CI run must confirm the Android build passes.
- No physical-device tests, signed release build, APK install/update test, or original signing-certificate verification has been completed.
- Last verified base remote state: `main` at commit `f66c725fdd6ad367a4171a127f8ab0d1fecac04e`.
- Latest actions: fixed the Android Kotlin compile error in `Store.requestCancel`; hardened `DownloadService` teardown, idle cancel-intent handling, and Android dataSync timeout shutdown; validated engine output file count, canonical location, existence, and non-zero size before mux/save; updated `docs/TEST_STATUS.md`. These service changes are committed but not yet compiled or CI-verified. No workflow run exists for the latest branch head, so Android ARM64 build status remains unverified. Next: trigger CI on the latest branch head, finish temporary-storage retention/cleanup review, then continue secure updater design. Do not merge PR #16 yet.

## Shared Dictator toolkit adoption (2026-12-02)

- Central toolkit inspected: https://github.com/DictatorEG-coder/Dictator_Tools-
- Actual reusable skill found in the central repository: `.agents/skills/dictator-project-workflow/SKILL.md`.
- The skill has been copied into this app at `.agents/skills/dictator-project-workflow/SKILL.md` and project-specific `AGENTS.md` instructions have been added.
- The local instructions bind the shared workflow to Tahmeel's Flutter/Kotlin/Python architecture, `speed-rules.md`, release-signing constraints, test evidence, and no-merge/no-publish approval rules.
- The central `docs/TOOLING-STACK.md` was reviewed. Its references to Superpowers, Context7, Playwright, Graphify, Cloudflare Security Audit Skill, Taste Skill, 21st.dev, and other tools are recommendations/evaluations, not actual skill files or proof of installation. None has been claimed as installed. Select and verify compatibility before adopting any of them.
- This documentation-only adoption does not itself change runtime behavior and has not been treated as a test or release pass.


## Device-test finding — 2026-12-03

- First ARM64 debug APK installed and launched on the user's Infinix Smart 8 (Android 13), but TikTok extraction failed before reaching the site because yt-dlp was forced to use Chrome impersonation while `curl_cffi` could not load at runtime (`Impersonate target "chrome" is not available`).
- The APK contains the `curl_cffi` Python package and its native wrapper in Chaquopy's packaged requirements archive; CI logs also show the Android wheel installed successfully. The exact Android native-loader cause is not yet established from the truncated device diagnostic.
- Fixed the immediate cross-site failure mode on this branch: probe Chrome impersonation once at runtime and only pass `impersonate=chrome` when the probe succeeds. Otherwise yt-dlp uses its default transport instead of failing before extraction. Classify impersonation/curl-cffi failures as runtime errors, not private-video errors.
- Engine version bumped to 1.4.4. Added regression tests for available/unavailable transport selection and error classification.
- Next: run Python tests and Android ARM64 CI, install the new APK, and retest the same Facebook, TikTok, and YouTube URLs. This fallback does not prove that each site will permit unauthenticated extraction; access-controlled/private content remains unsupported without authorized access.


## Multi-engine expansion — 2026-12-03

- User approved expanding the downloader into a multi-engine system, including BitTorrent.
- Added MIT-licensed libtorrent4j 2.1.0-39 Java + Android ARM64 dependencies (min Android API 28; app minSdk is 29).
- Added `TorrentEngine.kt`: on-device Magnet metadata resolution, one selected largest audio/video file, bounded metadata/download waits, progress/cancellation callback, path containment check, and routing through the existing queue.
- Routed Magnet links through `PyBridge` to the native engine; regular web URLs continue through yt-dlp.
- Updated link parsing to recognize Magnet URIs and added Flutter tests.
- Current torrent scope supports Magnet URIs and direct HTTP(S) .torrent-file URLs, and selects one largest media file per queue row. Multi-file selection, persisted torrent resume across process death, and device testing are still pending.
- No PR merge or official release. CI compile and device tests must pass before asking the user to install a test APK.


## Multi-engine expansion follow-up — 2026-12-03

- Corrected the libtorrent4j integration to use the published 2.1.0-39 Java API (TorrentInfo constructors, SessionManager.download(TorrentInfo, ...), and TorrentHandle); the previous low-level SWIG calls did not compile. The next Android CI run is the proof gate.
- Added HttpDownloadEngine.kt for direct HTTP(S) audio/video URLs. It probes metadata, downloads with finite timeouts, resumes an existing .part file only when the server responds with HTTP 206, validates final size when known, and returns one file to the existing queue finalizer.
- Routed Magnet/.torrent and direct media URLs through PyBridge; all other web pages remain on yt-dlp.
- Added a bounded generic embedded-player fallback to the Python engine: inspect at most 2 MiB of HTML and try at most eight iframe/video/source/manifest URLs. This is intended to improve compatibility with anime/movie catalog pages that embed a supported player host; it does not claim a site-specific extractor or bypass login/DRM.
- Bumped bundled Python engine to 1.4.5 and added parser/fallback regression tests.
- Site domains change frequently. Anime4Day, AnimeZed, Stardima, FaselHD, EgyBest, and ArabSeed have not yet been verified with real episode links. yt-dlp maintained extractors plus generic embed fallback will attempt them, but a site is only confirmed after a successful real download test.
- Direct HTTP, BitTorrent, and embedded-player changes: source implemented; CI and device verification pending. Do not merge PR #16 or publish a release.


## Latest verified multi-engine build — 2026-12-03

- Source commit bfff068a38b499cd89da243f1d81e5d10b601502 passed all CI jobs in run 47007369745: Python engine tests, Dart format, Flutter analyze/tests, and Android ARM64 debug APK build.
- Device-test artifact: tahmeel-debug-0254e1455643ce31e9109644a3437d240bb4ca1c (84,054,468 bytes; artifact ID 15672078618; 14-day retention).
- Added native direct HTTP(S) media downloads with HTTP 206 range continuation, native libtorrent4j Magnet/.torrent downloads, and bounded embedded-player fallback in yt-dlp. All compile and automated test gates passed on this source commit.
- PR #16 remains draft/open and unmerged. No official release was published.
- Still pending: install and physical-device tests for direct HTTP resume, Magnet/.torrent connectivity, and actual public episode links from Anime4Day, AnimeZed, Stardima, FaselHD, EgyBest, and ArabSeed. These sites are attempted through yt-dlp + embed fallback but are not confirmed as working.


## User device feedback and current repair pass — 2026-12-03

- Device test of prior debug APK: TikTok download succeeded but took roughly 30 minutes; all tested video links from other platforms failed. Exact failing URLs and on-device diagnostic strings have not yet been provided, so do not guess the single root cause.
- Current repair commits: stable yt-dlp 2026.11.23, curl-cffi 0.17.0 Android CPython 3.13 ARM64 wheel, first-run default quality 720p (fallback 480p, explicit saved preferences preserved), and stronger generic iframe/OpenGraph/JSON HLS/DASH discovery with Referer propagation.
- Automated Python suite passed (44 tests) on commit 022457e982a4900036e991a1c74d03575bbe05ae. Flutter validation and Android debug APK build are pending in Actions run 47053495056.
- No site-specific support is confirmed for Anime4Day, Anime Zed, Stardima, FaselHD, EgyBest, or ArabSeed. They are absent from the current official yt-dlp supported-sites catalogue; generic embedded extraction is best-effort and requires testing against real public episode URLs.
- Do not claim the speed issue is fixed until the user tests the new build. Do not mark any target site as supported without successful device download evidence.


## Latest reliability repair — 2026-12-03

- Device report: previous APK downloaded TikTok but took about 30 minutes; other tested platforms failed.
- Repair: update yt-dlp to 2026.11.23; package curl-cffi 0.17.0 with its required CFFI 2.1.1 Android CPython 3.13 ARM64 wheel; keep yt-dlp-ejs 0.8.0.
- First-run quality default now prefers 720p, then 480p; user-saved quality remains authoritative.
- Generic fallback now checks OpenGraph media metadata, player data attributes, escaped JSON/JS media properties, and up to four same-origin script assets. Embedded-player Referer is forwarded into the media download request.
- CI run 47054778034 on commit 86f30970c0e526c9c940eb37e6976fff2413de2e passed: 48 Python tests, Dart format, Flutter analyze/tests, Android ARM64 debug APK.
- Test artifact ID 15694352577, name tahmeel-debug-518c99bb12e5ad585ba6fa919cd170e11974bc50, 14-day retention. APK SHA-256 607f634ebec5e31328d7d8a820e2ad2f628d1f7d53abe2bedfc0bac955793eff.
- PR #16 remains draft/open/unmerged. No official release published.
- Physical device test is still pending. Do not claim the TikTok speed or other-site failures are fixed until the new APK is tested.
- Anime4Day was identified in public search as a Telegram channel; a specific public post URL is needed for an individual-video test. AnimeZid uses a dynamic player-server list; new script scanning is best-effort only. All requested target sites remain unconfirmed pending device tests.


## Approved content-extraction expansion — 2026-12-03

- User approved implementation of a broader content downloader, with download completion and playable output as the primary success criterion (not merely recognizing a page or extracting a URL).
- Added `docs/CONTENT_EXTRACTION_SPEC.md` covering watch-page extraction, Anime4up, EgyBest, FaselHD, Stardima, direct file hosts (including the supplied MegaMax example), selectable seasons/episodes, manga/comics chapters, and public PDF/EPUB/document downloads.
- Approved example season selection: Season 1 (12 episodes), Season 2 (10 episodes), Season 3 (8 episodes). These are illustrative UI values, not verified metadata from the supplied Stardima URL.
- Implementation status: specification only at this point. No new runtime feature or site compatibility is claimed. Existing PR #16 remains draft/open/unmerged; no release published.
- Highest priority: investigate the supplied watch-page URLs against the existing yt-dlp + embedded-player + direct HTTP engines; identify why transfers fail; add fixture-backed adapters only where needed; validate completed files on the Android device.
- Additional content types must reuse the bounded native queue, cancellation, progress, storage, output validation, and error lifecycle. No DRM/access-control bypass, credentials scraping, or private-server dependency.


## Nested player extraction implementation — 2026-12-03

- Added bounded recursive discovery of nested iframe/player pages (maximum five HTML pages, depth two, four same-origin scripts per page, bounded response sizes, twelve candidate URLs).
- Each discovered candidate records its immediate parent page; extraction applies that parent as the Referer and carries it into the final media download request.
- Added URL filtering for non-HTTP schemes, localhost, local domains, and private/non-global IP literals. Same-origin player scripts remain eligible for bounded scanning but are not treated as media candidates.
- Added regression tests for nested player traversal, per-hop Referer propagation, and unsafe URL rejection. Updated the existing embedded-extraction test to the new record interface.
- Source commits: engine `24ba4b920bac06218e51562ad7b65c1dec8ae928`; tests `aac50dd78128dbfb69625fdf6cd621488ccce05b`.
- Verification: CI run has not yet appeared for the latest commits; Python tests, Flutter checks, Android build, and physical-device downloads are **pending**. No target site is marked confirmed.


## Content extraction follow-up — 2026-12-03

- Nested-player extraction now traverses up to two iframe/player hops (five HTML pages total), scans at most four same-origin scripts per page, carries immediate-parent Referer headers, and rejects local/private IP literal targets.
- Nested playlist data is flattened up to three levels and retains season/group labels. Playlist items now carry optional `groupTitle`; the selection UI groups contiguous episodes by season and offers a season-level select/deselect control.
- Episode entries with a real `webpage_url` retain that URL even when formats are present; fallback playlist-index URLs are used only when no direct page URL is available.
- Direct HTTP(S) PDF and EPUB URLs are now recognized as document downloads, and final saving maps PDF/EPUB and existing media extensions to their MIME types.
- Added Python regression coverage for nested player traversal/Referer safety and nested season flattening, plus a Flutter model test for season metadata.
- CI run `47060110305` on commit `7b6ee466433093fa75294a4e2b198e1dd3c177a0`: Python engine tests passed (51); Dart format, Flutter analyze and Flutter tests passed; Android job was cancelled when later commits superseded the run. The later season-grouping and PDF/EPUB commits have not yet been CI-verified.
- Physical-device download tests remain pending. Site-specific extraction, complete series-season discovery from Stardima pages, Manga/Comics gallery extraction, and book pages that do not expose direct PDF/EPUB files remain outstanding. No site is confirmed solely by this work.


## Manga/comic and document download expansion — 2026-12-03

- Added a bounded public chapter-page parser for ordinary HTML readers: image URLs are discovered from `src`, `data-src`, `data-original`, `data-lazy-src`, and `srcset`; chapter pages are packaged in reading order into a `.cbz` archive.
- Added a public series-page parser for `/manga/`, `/comic/`, and `/comics/` paths. It lists chapter links as a selectable batch; each selected chapter is downloaded into its own CBZ. The existing grouped playlist picker provides select-all/select-none and group-level selection.
- CBZ extraction is bounded to 300 pages, 40 MiB per page, and 600 MiB total; it checks non-empty image responses, preserves ordering, reports progress/cancellation, and removes partial archives on failure.
- Direct image URLs (JPG/JPEG/PNG/WebP/AVIF/GIF) are recognized by the native HTTP downloader. Direct PDF and EPUB URLs are recognized and saved with their correct MIME types. These paths require a direct publicly accessible file URL; a protected in-browser reader is not treated as a file.
- UI wording now says content rather than only video, and the chapter archive preview uses a book icon.
- Regression fixtures added for gallery page ordering, CBZ packaging, manga chapter collection discovery, nested seasons, and model group metadata.
- Current branch head: `ef0541fa0aced6c11c7bdbfeebe19bede30cce46`. The previous CI run `47060110305` verified 51 Python tests and Flutter checks on an earlier nested-player commit; it did not build an APK. No workflow run has yet been returned for the current head, so all later season/gallery/PDF/EPUB changes remain unverified by CI.
- Outstanding: site-specific dynamic readers, series pages whose chapter links/images are created only by JavaScript, sites without ordinary image URLs, book viewers that do not expose direct files, and all device-level downloads. Anime4up, EgyBest, FaselHD, Stardima, MegaMax, and the supplied gamingfree URL remain unconfirmed until exact real links complete downloads on-device.


## yt-dlp impersonation fallback — 2026-12-03

- Root cause found in the diagnostic: the previous probe created a raw `curl_cffi` Chrome session, then treated that as proof that yt-dlp had registered and accepted its own Chrome impersonation target. These are separate checks.
- Updated `android/app/src/main/python/engine.py` to probe by constructing `yt_dlp.YoutubeDL` with the exact `impersonate=chrome` option. If yt-dlp rejects the target or its request handler is unavailable, the cached result is false and the app omits the impersonation option so normal extraction can proceed.
- Bumped the bundled engine version to 1.4.7 and added regression tests for both rejected and accepted yt-dlp target validation.
- Changes are on `dictator/stability-feature-foundation` / draft PR #16. They are not merged or released. CI run 47069435880 was queued at the time of this update; no pass is claimed yet.
- Physical-device verification is still required. The user's exact links must be tested on the phone before claiming the download failure is resolved.
- Engine inventory: yt-dlp (including supported HLS/DASH), direct HTTP/HTTPS, and BitTorrent/Magnet are present in this branch. A separate aria2 backend is not implemented yet.


## CI follow-up — 2026-12-03

- First run 47069435880: 57 Python tests passed and one diagnostics test failed because the test inherited a fake yt-dlp transport and expected the old runtime label. The production probe tests themselves passed.
- Isolated the diagnostics test from fake transport state in `tests/python/test_speed.py` (commit `956504016129ba8e52b643ba0edc79f3e30ac0d5`).
- Follow-up run 47069536755 is in progress. Do not mark the change CI-passed until that run completes.


## Smart engine routing and offline reader — 2026-12-03

- User approved implementation of automatic compatible-engine fallback and a local file reader.
- Added EngineRouter as the single routing point behind PyBridge. Magnet/.torrent sources remain on the native BitTorrent engine; watch pages and HLS/DASH remain on yt-dlp; direct media files try resumable HTTP first and fall back to a compatible yt-dlp format if HTTP fails; direct documents/images remain on HTTP without an invalid format fallback.
- Cancellation never triggers a second engine. The existing native queue, progress callback, output finalizer, and cancellation lifecycle remain in use.
- Added an offline reader tab with PDF rendering (pdfrx), EPUB spine parsing, DOCX paragraph extraction, and TXT/Markdown/HTML text reading. The Android system file picker is used; structured parsing is capped at 50 MiB and PDF at 250 MiB.
- The reader stores the last local file path, text scroll offset, and font size in app-local preferences. HTML script/style content is excluded; EPUB/HTML content is not executed.
- Added parser tests for UTF-8 text, HTML script exclusion, DOCX paragraphs, EPUB spine order, unsupported formats, and structured-file size limits.
- Added docs/ENGINE_READER_ARCHITECTURE.md with route policy, constraints, and remaining limitations.
- aria2 was not bundled: no verified maintained Android ARM64 binary/integration was available. Do not claim aria2 support.
- Current source changes are committed to dictator/stability-feature-foundation and remain in draft PR #16. No merge or release.
- CI run 47069536755 completed Python/engine and Flutter checks successfully, but its Android job was cancelled. It predates the router and reader changes and does not verify them.
- The latest source head after these changes is 6f7b30c7b8ab2bd04319b39b48f888bc230cc568. No CI result for this head has been returned yet.
- Physical-device verification remains pending for HTTP-to-yt-dlp fallback, Magnet/.torrent transfers, PDF, EPUB, DOCX, TXT, Markdown, and HTML. Do not mark these device-verified.
- Next: obtain a fresh CI run for the current head, resolve any compile/analyzer/test failures, then install a debug artifact and test on the Infinix Smart 8 Android 13 device.


## User device feedback — 2026-12-03

- User confirmed TikTok, Facebook, YouTube, Instagram, and Pinterest downloads work in the latest debug APK.
- User reports ordinary web/anime pages are intermittent: Anime4up succeeded once then failed; other web pages remain unreliable. These are not marked supported.
- User reports BitTorrent does not work on their device. Native adapter is present but currently only chooses the largest audio/video file; metadata/peer discovery, tracker/DHT behavior, and device diagnostics require repair.
- Manga chapter downloads produce files, but the reader did not recognize the resulting comic archive. Root cause in the reader path: CBZ was not an accepted format.
- Implemented on this branch after approval: CBZ/image-only ZIP reader parsing with image signature validation, natural page ordering, bounded page count/size, vertically scrollable image pages, and zoom; added an explicit back arrow from an opened document to the reader landing view.
- Added parser regression tests for page ordering and invalid image-only archives. These changes are committed to the working branch; CI has not yet verified them and no new APK is available yet.
- Remaining approved expansion: torrent file-list selection, multi-file torrent downloads, persisted resume, safe extraction of downloaded archive files; site-engine evaluation/integration; clip time-range selection and source-aware partial downloading.
- Engine evaluation: yt-dlp, native HTTP, and libtorrent4j remain integrated; aria2 is the highest-priority multi-protocol candidate but must pass ARM64 provenance/license/RPC/cancellation checks; gallery-dl and Streamlink remain optional candidates; Media3 Transformer remains preferred for on-device edits; no arbitrary FFmpeg binary will be bundled.
- No site support, torrent reliability, clip download, archive extraction, or CBZ reader change is marked device-verified. PR #16 remains draft and unmerged; no release published.
- Next: run Dart formatting/analyze/tests and Android ARM64 CI; fix any issues before a new device-test APK. Then tackle torrent metadata/file selection and clip-range plumbing in separate testable changes.


## Torrent file selection and manga reader implementation — 2026-12-03

- Added torrent metadata preview as selectable file rows using the existing playlist picker. The user can select one, several, or all files (first 200 listed for bounded UI); each queued row carries its own `torrent:<file-index>` selection through Flutter → MethodChannel → SQLite → native libtorrent adapter.
- Torrent preview now lists arbitrary non-padding files, not only the largest audio/video file. This allows choosing video, audio, archive, subtitle, and other payloads. Each selected item is downloaded as an independent queue row.
- Added per-item `optionId` to PlaylistItem and batch enqueue/store plumbing while preserving the existing shared-option behavior for ordinary playlists.
- Added archive MIME mappings for ZIP, 7Z, RAR, TAR, GZIP, BZIP2, and XZ outputs. This only identifies the file type; safe archive extraction is still pending.
- CBZ reader now parses image-only ZIP/CBZ files, validates image signatures, naturally sorts page numbers, applies count/size limits, and shows scrollable zoomable pages. Reader back arrow returns to the document landing screen.
- Added tests for CBZ page ordering, invalid image archives, per-item torrent option IDs, and default torrent selection behavior.
- All changes are committed to the draft PR branch. No new CI result or APK build has been confirmed yet; Android compilation and Flutter checks are pending.
- Torrent peer/metadata failure is not yet fixed or device-tested. The user has not supplied a magnet or .torrent sample for isolating DHT/tracker/peer behavior.
- Engine research: aria2 and gallery-dl are GPL-2.0-only, which requires a license/distribution compatibility review against this MIT repository before bundling. Streamlink is BSD-2-Clause and live-stream focused with limited VOD. yt-dlp remains the primary broad extractor; no engine guarantees every site.
- Remaining: safe archive extraction, clip start/end UI and source-aware partial transfer, aria2 provenance/ARM64 validation, optional Streamlink/gallery-dl prototypes, site-specific regression fixtures, torrent resume/persistence, and physical-device tests.


## Native segmented HTTP engine — 2026-12-03

- Direct HTTP downloads now use up to three concurrent byte-range workers for files at least 8 MiB only when HEAD advertises `Accept-Ranges: bytes` and reports a known length.
- Each worker validates HTTP 206 and the exact Content-Range start/end/total, applies If-Range using ETag or Last-Modified, and writes only its assigned interval into a pre-sized temporary file.
- The coordinator alone reports combined progress/speed and cancellation. On unsupported/malformed ranges or worker failure, the partial segmented file is discarded and the existing single-stream path is used. Existing .part files bypass segmentation so ordinary resume remains intact.
- No aria2 binary was added. This native Kotlin implementation avoids introducing aria2's GPL-2.0-only distribution constraint while improving direct-file throughput.
- Verification pending: CI/Kotlin compile and device tests against servers with valid ranges, ignored ranges, changing validators, partial responses, and interrupted transfers.


## Remote clip download — 2026-12-03

- Added a time-range panel to the home screen for direct HTTP video files only. Users enter start/end as MM:SS or HH:MM:SS.
- Added a remote trim operation through the existing Tools channel. It uses Media3 Transformer with a clipping configuration and saves the resulting MP4 through the selected MediaSaver destination.
- Cancellation and progress use the existing toolProgress/toolCancel path.
- Important limitation: this first implementation is restricted to direct HTTP(S) video URLs recognized by the native HTTP engine. It does not yet extract direct media URLs from watch pages or support HLS/DASH site pages. Whether network bytes are limited to the requested section depends on the origin's seek/byte-range behavior; some servers may transfer extra data.
- No physical-device verification yet. Media3 remote-source behavior, range usage, redirects, and codec compatibility need testing.


## Local torrent import and latest verification — 2026-12-03

- Added a Home screen action to select a local `.torrent` file. The selected file is copied into app-private `filesDir/torrents` with a sanitized name and a 16 MiB size limit, then parsed by the native libtorrent adapter.
- Torrent engine now accepts Magnet URIs, remote `.torrent` URLs, and imported local `.torrent` paths. Metadata preview exposes up to 200 non-padding files, their sizes, and per-file option IDs. The playlist picker defaults to the first file but supports selecting several or all displayed files.
- Each selected torrent file becomes a queue item with its own `torrent:<index>` option ID persisted through Flutter, MethodChannel, SQLite, and the native engine.
- Explicit DHT start added to metadata and download sessions. This does not yet prove peer discovery works on the user's network; device testing with a known-seeded torrent is still required.
- Reader supports CBZ and image-only ZIP chapters with PNG/JPEG/GIF/WebP/BMP/AVIF signature checks, numeric page order, zoom, scrolling, and a back arrow.
- Direct HTTP downloads now accept common archive extensions and attempt three parallel byte-range segments for new files >=8 MiB when the host advertises byte ranges; strict Content-Range and If-Range validation is used, with single-stream fallback.
- Direct HTTP(S) video file links expose start/end clip inputs (MM:SS or HH:MM:SS) and export through Media3 Transformer. Watch pages and HLS/DASH are not yet supported for clip extraction; network savings depend on source seek/range behavior.
- Latest CI run for source commit `ee1d9712e0ac6cbec10acbfac9a619749324ccd5`: Python tests, Dart format, Flutter analyze, and Flutter tests succeeded. Android ARM64 build is still in progress; no new APK/artifact has been confirmed.
- PR #16 remains draft and unmerged. No Release is published. Physical-device testing for all newly added features is pending.
- Remaining: Android build result/artifact; verify torrent peer discovery and resume; safe archive extraction; expand clip extraction to yt-dlp/HLS/DASH where feasible; test real anime/web URLs; evaluate optional Streamlink integration and license-safe alternatives to GPL-only aria2/gallery-dl.


## Open-with reader and toolbar behavior — 2026-12-03

- Added Android ACTION_VIEW MIME registrations for CBZ and ZIP comic archives.
- MainActivity imports incoming content URIs into app-private reader storage with a 50 MiB compressed-file limit and sanitized file names; it forwards the imported path through the Flutter method channel.
- The app routes the incoming archive to the Reader tab and opens it through the existing CBZ/image-only ZIP parser. Unsupported ZIP contents continue to be rejected by the parser.
- Reader controls now collapse during reverse user scrolling and reappear when the reader area is tapped or the user scrolls forward. Back-to-library remains in the collapsible toolbar.
- The native channel now queues the incoming path until Flutter confirms that its event handler is ready, preventing a cold-start race where Android could deliver the file before the Reader tab subscribed.
- Source changes are committed to the existing draft PR branch. CI and Android intent/device verification are pending; do not mark this feature device-verified.
- Release signing continues to use the four existing Tahmeel repository Actions secrets. No signing material was generated or changed in this work.
- Central `Dictator-Updates/apps/tahmeel/stable.json` remains unpublished until a signed APK, version, package identity, SHA-256, and upgrade path are verified. Cross-repository publication still needs a narrowly scoped write credential; the app repository's default `GITHUB_TOKEN` cannot write to the separate central repository.

## Update delivery smoke test — 2026-12-03

- Prepared version `1.3.2+8` as a deliberately small update-delivery test. The only user-visible change is a short note in Settings → About stating that this test update arrived through Dictator Updates.
- Release notes identify this as an update delivery/install smoke test. No download engine, database, permissions, signing material, or existing feature behavior is changed.
- Pending: CI, signed APK build with the existing release key, central release/manifest publication, then physical-device update detection, download, hash verification, and Android installer handoff. Do not claim installation succeeded until the user confirms the installer completed.

## Engine update center — 2026-12-05

- Started a separate branch, `dictator/engine-update-center`, from the current `main` after confirming the previous multi-engine PR #16 was already merged.
- Added a metadata-only yt-dlp update check. It reports the installed and latest upstream versions without downloading executable content.
- Added a 24-hour WorkManager check constrained to a connected network. When a newer yt-dlp release is found, Android posts a notification; tapping it opens Settings and automatically starts the engine update.
- Added Settings status for yt-dlp and the engines already integrated in the APK (native HTTP, libtorrent4j, and Media3). Components bundled in the APK still require an app Release update rather than a downloaded code patch.
- yt-dlp activation now streams to a temporary file with a visible progress percentage, verifies the upstream SHA-256, tests the activated version, and restores the previous binary after activation failure or process interruption.
- Applying an update is deferred while a download row is running or canceling; extractor failures no longer trigger a silent in-flight engine replacement.
- Added Python tests for available/no-update/store-build cases and rollback after failed activation.
- Removed the Debug APK CI job for this branch. CI should build a signed ARM64 Release candidate using the existing signing secrets; it must not publish to Dictator-Updates or merge into main.
- Bumped the candidate app version to 1.3.4+10 so a signed candidate can upgrade the current 1.3.3+9 app.
- Security limitation: the separate signed `engine.py` patch loader still contains a placeholder public key. It is not enabled or trusted by this update center; enabling it requires a real public key paired with a private signing key stored only in repository Actions secrets.
- aria2 and gallery-dl remain excluded pending GPL-2.0-only distribution compatibility approval and verified Android ARM64 builds. NewPipeExtractor and Streamlink are not yet integrated; they require separate compatibility, API, license, and device tests. No standalone FFmpeg binary is bundled; Media3 remains the existing on-device processing path.
- Verification status at branch creation: GitHub Actions CI and signed Release build are pending. Physical-device notification permission, notification tap, update download, checksum failure, rollback, and YouTube/social downloads still require testing on Android 13. Do not mark these features device-verified until the user tests the signed Release candidate.
- No merge, stable release, or central manifest publication has been performed.

## Streamlink fallback — 2026-12-08

- Added Streamlink 8.6.3 to the Chaquopy ARM64 dependency set with pinned runtime dependencies. The lxml 5.3.0 CPython 3.13 Android arm64 wheel is present in the Chaquopy package index; this does not replace the need for an actual Gradle build.
- Added an isolated Python adapter which accepts only finite HLS VOD and progressive HTTP stream classes. Live HLS playlists are rejected because the current queue's cancel action deletes partial output and there is no stop-and-save recording flow. DASH and FFmpeg-muxed stream types are excluded because no standalone FFmpeg binary is bundled.
- EngineRouter tries Streamlink only after yt-dlp returns `unsupported` or `extractor`; direct HTTP files, torrent links, manga, and successful social extractors keep their existing paths.
- Finite HLS/HTTP sources are downloaded to a temporary file and atomically finalized. Live HLS is not offered until a dedicated record/stop-and-save interaction exists.
- Added Python tests for stream listing, quality parsing, live-versus-VOD HLS detection, output writing, cancellation cleanup, unsupported muxed streams, and Streamlink session initialization.
- Pending: run the current complete branch through Python, Flutter, and signed Android ARM64 Release CI; inspect Chaquopy dependency resolution; then test supported live sources on a physical Android device. Do not label Streamlink device-verified yet.
- The earlier signed APK build succeeded and signature verification passed, but artifact upload failed because GitHub Actions artifact storage quota was exhausted. No APK artifact was produced.
- No merge to main, stable release, or Dictator-Updates publication has occurred.

## Latest verification checkpoint — 2026-12-08

- The current Python CI run reports **70 passed**. This includes the finite/live HLS checks, Streamlink session initialization, namespaced format IDs, output finalization, and cancellation cleanup.
- Flutter analyze and tests passed on run `47940636967` before the final metadata/notice-only edits. The newest run `47940857532` has passed Python and is still running Flutter setup/tests.
- Signed Android ARM64 Release build and signature verification remain pending on the newest source. Earlier parallel Release attempts are still in progress; do not treat them as completed.
- Added Streamlink and its runtime dependency license entries to `THIRD_PARTY_NOTICES.md`. `pycountry==24.6.1` is LGPL-2.1-only and unmodified; preserve its source/license notice when redistributing.
- Active review is draft PR #25. PR #24 was closed as superseded. No merge, APK publication, or Dictator-Updates publication has occurred.


## Review continuation — 2026-12-12

- Reopened PR #25 and reviewed its current metadata, changed-file list, CI workflow, EngineRouter, EngineUpdateWorker, EngineUpdateNotifications, EngineChannel, PyBridge, MainActivity, yt-dlp updater, Streamlink adapter, Settings integration, tests, and engine evaluation notes.
- PR #25 remains open, draft, and unmerged. Base is main at 4901dd62fd4d8745c78d99dc789602f1384bb0ba. The review-fix commits are 901745191fc15fb26b9cf63950b0f0c0745dfc6e, c08c2170bba7e4dd895a898631ba488cd9e82b47, 2d6395cf00b9e6fd4766b7ea807635473b86a28b, and 572c76f144631b9788b0017e8903b0b54bd3bb1c, 6530664ff1c298a9333b2a7235c7f2e348e76377.
- Recorded automated evidence: Python suite 70 passed. Flutter analyze/tests passed on earlier run 47940636967 before final metadata/license-note edits. CI run 47941289122 completed with failure at signed APK artifact upload because GitHub Actions artifact storage quota was exhausted; do not treat this as a successful distributable artifact.
- CI currently builds a signed ARM64 Release APK using the existing repository signing secrets and verifies its signature, then uploads a one-day Actions artifact (retention reduced from 14 days). GitHub's quota error states usage is recalculated every 6–12 hours; this setting reduces future storage but does not instantly free already-retained artifacts. Do not delete existing artifacts or change signing material without review.
- yt-dlp update center checks upstream metadata, downloads to a temporary file, verifies SHA-256 from the same upstream GitHub release over HTTPS, checks the activated version, and attempts rollback on activation failure/interruption. The checksum is not an independent publisher signature; the trust boundary still includes the upstream GitHub release and TLS.
- The separate signed Python patch loader remains disabled because loader.py still contains a placeholder Ed25519 public key. Do not enable it or accept downloaded Python patches until a real public key is provisioned and its matching private key is protected in Actions secrets.
- Streamlink 8.6.3 is an optional fallback after yt-dlp reports unsupported/extractor. The adapter accepts finite HLS VOD and progressive HTTP streams; live HLS, DASH, and FFmpeg-muxed streams are excluded. Python tests use mocked/fake stream objects; Android ARM64 dependency resolution, signed build on current source, and physical-device tests remain pending.
- Review finding addressed in source: Streamlink's own blocking stream read now uses stream-timeout=_IDLE_TIMEOUT (90 seconds), HTTP requests use http-timeout=20 seconds, and segmented streams use stream-segment-timeout=15 seconds. Removed the ineffective post-read wall-clock watchdog checks and added a regression test for read timeout cleanup. This is code-reviewed but not yet CI-verified on the latest commit.
- The notification path has both warm-start event delivery and cold-start launch-action consumption; Android 13 notification permission and tap-to-update behavior still require physical-device verification.
- aria2 and gallery-dl remain excluded pending GPL-2.0-only distribution review and verified Android ARM64 builds. No standalone FFmpeg binary is bundled; Media3 remains the current on-device media-processing path.
- No merge to main, stable release, APK publication, or Dictator-Updates publication has occurred. No app signing keys were generated or changed.
- Pending archive review: VideoDownloaderProMax-Setup-7.3.0.zip is attached in the conversation, but its contents have not yet been inspected because data analysis is temporarily unavailable. Do not infer its internal features from its filename.
- Next: fix the Streamlink blocking-read timeout, resolve artifact storage without destructive cleanup, obtain a signed candidate APK, then run Android 13 physical-device tests for notification/update/rollback and representative legal public media. Keep PR #25 draft until all release gates are satisfied.


## CI failure correction — 2026-12-12

- Latest PR CI run 48893802629 found 70 Python tests passing and one failure: the Streamlink session timeout assertion still read the default 60 seconds instead of the configured 90 seconds. Flutter format, analyze, and tests passed; Android Release and central publication jobs were skipped because the engine job failed.
- Root cause: an escaped literal `\\n` had been committed inside the Streamlink explanatory comment, causing the following `session.set_option(...)` statements to remain part of the comment. Corrected the source to use a real line break in commit 989429c7321610130785c2d257a482c303016d2e.
- The correction is pushed to the existing draft PR branch. Await the new CI run; do not merge or distribute until Python, Flutter, signed Android ARM64 Release build, APK signature verification, and artifact upload all pass. Physical Android 13 update and download tests remain mandatory before calling the candidate ready.

- Added the candidate branch to the CI workflow's push branch filter in commit 34ca38ae057dd25a61e8e6c3112ff724b1d16519, so pushes to this development branch explicitly request CI as well as pull-request events. The GitHub run-list endpoint has not yet returned a run for the latest push; verification remains pending.


## CI rerun correction — 2026-12-12

- CI run 48918179993 confirmed Flutter checks pass, but Python test collection failed with a SyntaxError: the four Streamlink `session.set_option(...)` calls still contained literal escaped newline characters. This means the earlier correction note overstated the fix; the actual source was still malformed.
- Corrected the four calls to separate physical Python lines in commit 131089a607cae7f10787f74e81ee8a134062d267. Await CI for this exact commit; no APK was built because the Android Release job was skipped after the Python failure.
- Keep PR #25 draft and main untouched. Do not publish until Python, Flutter, signed ARM64 APK build, signature verification, and artifact upload pass, followed by physical Android 13 testing.


## Latest CI verification — 2026-12-12

- CI run 48918695958 (run #492) on the branch completed: Python engine tests **71 passed**; Flutter dependency resolution, formatting, analysis, and tests all passed.
- Android ARM64 Release APK build succeeded, and `apksigner verify --verbose --print-certs` succeeded using the existing signing secrets. The only failing step was uploading the APK as an Actions artifact: GitHub reported the repository Actions artifact storage quota is full. No artifact was produced for this run, and the central publish job was skipped.
- Current Actions artifact inventory shows 41 existing artifacts; many are large (roughly 53 MB release artifacts and roughly 100 MB debug artifacts) with expiry dates extending through 2026-12-19. No artifacts were deleted. The release artifact retention is now one day for future successful uploads, but this does not remove historical artifacts or immediately clear quota.
- Keep the candidate unmerged and unpublished. Next: allow GitHub's expiry/quota recalculation or review old artifacts with the repository owner before any cleanup; then rerun the signed build/upload. Physical Android 13 tests remain required.


## CI APK delivery via secondary GitHub Releases — 2026-12-12

- Updated `.github/workflows/ci.yml` on `dictator/engine-update-center-verified` in commit `814ccce21e8ae236b41922d054412a9db1af7058`.
- The signed ARM64 APK is still built and verified with the existing Tahmeel signing secrets; no signing key or signing secret was changed.
- Replaced the Actions artifact upload with a GitHub Release candidate in `DictatorEG2/Tahmeeleg`. Each workflow run/attempt uses a unique tag (`tahmeel-ci-<run-id>-<attempt>`) and uploads `app-release.apk`, with source commit, run ID, SHA-256, and byte size in the release notes.
- The optional `publish_to_central` workflow-dispatch path now downloads that run's candidate APK from `DictatorEG2/Tahmeeleg` before creating the immutable stable release and updating `Dictator-Updates/apps/tahmeel/stable.json`. This path remains opt-in and was not run.
- Removed the cross-job Actions artifact dependency. The candidate upload requires the `RELEASES_TOKEN` Actions secret in `DictatorEG-coder/tahmeel`, scoped to Contents read/write on `DictatorEG2/Tahmeeleg`.
- This is a workflow source change only. No workflow run has yet verified the new upload, no candidate APK has yet been confirmed in the secondary repository, and no stable release or manifest publication was performed.
- PR #25 remains draft/unmerged; `main` was not modified. Physical-device testing and original signing-certificate continuity verification remain release gates.


## Pro Max / website / reader implementation — 2026-12-13

- Created isolated working branch `dictator/pro-max-site-reader-player` from `dictator/engine-update-center-verified`; main and PR #25 remain untouched.
- Replaced the Telegram floating-banner copy with `قناة التحديثات والإصدارات الجديدة`; channel destination remains unchanged.
- Fixed manga chapter classification for sites using numeric chapter URLs such as `/manga/<slug>/1/`. Numeric chapter paths are no longer routed through the series-catalogue parser; they are eligible for page-image extraction and CBZ creation.
- Added a Python regression test for numeric chapter image extraction and another test ensuring a numeric chapter URL is not mistaken for a series collection.
- Added an internal-reader action for completed CBZ downloads. The Downloads list now shows `قراءة` for CBZ items; Android validates and imports the saved content URI into the app's private reader workspace, then routes it through the existing ReaderPage path event instead of launching an external app.
- Added a searchable reading library inside the Reader tab. It lists completed CBZ chapters from the local download database, supports title search and manual refresh, and opens a selected chapter directly in the built-in reader.
- Added a native Media3 ExoPlayer screen for completed local video/audio downloads. The Downloads play action now opens the in-app player for video/audio MIME types; other document formats retain their existing open behavior. Playback is currently foreground-only (pauses when the player activity stops); background audio and floating/PiP playback remain future work.
- CI push and signed candidate-build triggers now include this isolated branch. Candidate release publishing remains separate from stable publishing.
- Not yet verified: Python/Flutter tests, Android compilation, signed APK build, physical-device reader flow, or real-site extraction for Stardima / StarzManga / GamingFree.
- Remaining work from the approved scope: real-site extraction verification and adapters where needed; series/season discovery and batch behavior on the named video sites; MP3 output; multiple-link batch intake; resume-after-process-death/device testing; data-saving mode; browser integration; floating/PiP playback; background audio; and broader Pro Max parity.
- Do not claim the full Pro Max scope is complete. Do not merge to main or publish a stable update until review and device verification.


## Playback follow-up — 2026-12-13
- Added Android Picture-in-Picture entry for video playback when the user leaves the player on supported Android versions (API 26+). The player receives the actual MIME type and only video enters PiP; audio does not.
- This is a source change awaiting the next CI build and device verification. It does not add background audio or claim full floating-player parity.


## Data saver implementation — 2026-12-13

- Added a user-facing Data Saver toggle to Settings on `dictator/pro-max-site-reader-player`.
- Enabling it stores the user's current default quality and concurrency preferences, sets the default video quality to 480p, and limits active download workers to one. Disabling it restores the saved preferences.
- The preference is passed from Kotlin to the Chaquopy engine; HLS/DASH fragment concurrency drops from four to one while enabled.
- Bumped the bundled extractor engine version from 1.4.7 to 1.4.8 so signed engine update logic recognizes the change.
- Added a Python regression test proving fragment concurrency changes from four to one.
- CI is running for the latest commits. Do not call this build-verified until the latest branch workflow succeeds.
- MP3 research: Android Media3 Transformer relies on device MediaCodec encoders and its documented muxers include AAC, Ogg, WAV, and WebM, not MP3. A separate LAME encoder is required for real MP3 conversion; no MP3 library has been added yet because ABI compatibility, maintenance, and license obligations still need validation.
- Main remains untouched, PR #27 remains draft, and no stable release has been published.
