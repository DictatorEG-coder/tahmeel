# Feature status

A CI pass proves only the listed automated checks/build. It does not prove behavior on a physical phone or support for every site.

## Latest source validation

Latest CI run: [46938340047](https://github.com/DictatorEG-coder/tahmeel/actions/runs/46938340047)  
Source commit: `7179389b8b8db2a97845e0f1aae6478e5cb8b8df`  
Result: engine and Flutter jobs passed; Android debug build failed at Kotlin compilation because `Store.requestCancel` called the wrong SQLite `update` overload. Fixed on the working branch in commit `99b99cb21afb62585602718bb09069473fe0f56b`; rerun is pending.

| Check | Status | Evidence / limitation |
|---|---|---|
| Python engine tests | Passed | `python -m pytest -q tests/python` succeeded in CI |
| Dart formatting | Passed | `dart format lib test` succeeded in CI |
| Flutter analyze | Passed | `flutter analyze` succeeded in CI |
| Flutter tests | Passed | `flutter test` succeeded in CI |
| Android ARM64 debug build | Failed, then source fix committed | Latest failure was a Kotlin overload mismatch in `Store.requestCancel`; fixed by supplying the `downloads` table name. Awaiting a new CI build before marking passed |
| Android release build | Not run | Requires the original signing key and release configuration |
| Physical-device tests | Not run | Requires real Android devices and network/source testing |

## Feature verification

| Feature | Status | Notes |
|---|---|---|
| Existing downloads, playlists, share sheet | Needs a real device | Existing product features must be regression-tested after service changes |
| Device-aware concurrency | Implemented; physical test pending | Memory-class cap is conservative; no RAM measurements on devices yet |
| Partial-file retention on transient network errors | Implemented; physical test pending | yt-dlp `continuedl` is enabled; source URLs may expire or not support byte-range resume |
| Cancel/retry race protection | Implemented; compile/device verification pending | Row enters `canceling`; retry is blocked until worker cleanup; CI Android build was pending |
| Bounded engine/channel work queue | Implemented; compile/stress verification pending | Three workers and at most 32 queued tasks; saturation returns a busy error |
| Process-death recovery | Implemented; physical test pending | Interrupted running rows become failed; canceling rows become canceled |
| YouTube download and 403 fallback | Needs a real device | Site access and media delivery cannot be proven by unit tests |
| Subtitle listing and VTT→SRT | Passed (fake yt-dlp) | Existing Python tests use fake yt-dlp; real source captions need device testing |
| Trim, fast (copy) | Needs a real device | Requires actual media and device codecs |
| Trim, exact / Compress / Convert / Audio | Needs a real device | Media3 Transformer and device codec behavior |
| Speech to text | Unsupported in this version | Not implemented |
| MP3 and other output formats | Unsupported | Do not claim MP3 320 kbps |
| App update manifest check | Partially implemented | Repository endpoint corrected; no stable versioned release/manifest currently exists |
| APK download and installation | Not implemented | Must include hash, package/version/certificate checks and explicit Android install confirmation |
| Android release signing continuity | Not verified | Do not publish an update APK until the original signing certificate is confirmed |
| Signed engine updates | Not release-ready | Public-key placeholder remains in `loader.py`; matching private key is not configured |
| Storage and file permissions | Needs a real device | Uses MediaStore or user-selected folder; test denial and low-storage paths |
| Launcher icon | Existing visual check only | Verify on real launchers, including themed icons on Android 13+ |

## Required next tests

1. Complete Android ARM64 debug build for the latest source changes.
2. On physical devices, test download, cancel, retry, cancel immediately after queue claim, repeated cancel, batch cancel, process death during download/cancel, and partial-file recovery.
3. Test low storage, network drop/reconnect, slow DNS, 403/429/5xx, expired media URLs, and unsupported formats.
4. Verify current APK signing certificate against the original release keystore before implementing/publishing APK updates.
5. Build a signed release only with the verified original key, then test install-over-existing-app on a physical device.

## Additional service audit — 2026-12-02

- Hardened service teardown: when the service is destroyed, active engine callbacks are signaled to cancel and the executor is shut down so queued workers do not begin new downloads. Active worker wrappers remain responsible for completing their state transition and temporary-directory cleanup.
- Android dataSync foreground-service timeout now signals cancellation and calls `stopSelf(startId)` promptly, as required for the platform timeout callback; workers then unwind and record timeout failure.
- Fixed the idle cancel-command lifecycle: a standalone cancel intent now stops a newly created service instance when no download workers are pending, without stopping a service that still owns active workers.
- Hardened finalization: the engine result must contain one or two output files; each file must exist, be non-empty, and resolve inside that download's private work directory. A missing, empty, or out-of-directory output is rejected as an output error. Muxed output is checked before saving.
- These changes are committed on the working branch, but have **not** yet been compiled or run through CI. No Android build pass is claimed.
- The app's UI does not offer deletion for running downloads; batch deletion also excludes running rows. The existing delete path for non-running rows therefore remains unchanged in this audit.


## Device report — 2026-12-03

- User tested Facebook, TikTok, and YouTube links on the first ARM64 debug APK. The supplied TikTok diagnostic showed `Impersonate target "chrome" is not available`; the UI also mislabeled this as a private/login-required video.
- Inspection confirmed the app unconditionally forced Chrome impersonation for all extractors. CI installed `curl-cffi==0.16.4b1` for Android and the APK contains the package/native wrapper, but the device's native import/probe failed. Exact linker failure needs the complete on-device diagnostic.
- Working-branch fix: runtime-probe curl-cffi once; enable Chrome impersonation only when the native transport is actually usable. If unavailable, allow yt-dlp's default transport to run. Classify this failure as `runtime`, not `private`.
- Regression tests added for both transport paths and error classification. Engine version: 1.4.4.
- Automated and device status for this fix: pending CI and a second physical-device test. Facebook and YouTube exact per-link outcomes were not included in the report, so they remain unclassified.


## Multi-engine expansion — 2026-12-03

| Check | Status | Evidence / limitation |
|---|---|---|
| Magnet URI parsing | Implemented; CI pending | Flutter URL extractor now accepts magnet: links; unit tests added |
| Native BitTorrent adapter | Implemented; Android compile pending | libtorrent4j 2.1.0-39; metadata + one selected media file |
| Magnet metadata resolution | Not device-tested | Requires reachable peers/trackers/DHT; 120-second metadata timeout |
| Torrent download/progress/cancel | Not device-tested | Uses the existing foreground queue callback; six-hour operation cap |
| .torrent file URL import | Implemented; CI pending | Direct HTTP(S) .torrent URLs are fetched with a 16 MiB cap and parsed by libtorrent4j |
| Multiple files per torrent | Not implemented | Current history/finalizer accepts one output per queue row |
| HTTP multi-connection engine | Not implemented | Candidate next engine after torrent compile and device validation |


## Multi-engine expansion follow-up — 2026-12-03

| Feature/check | Source status | Verification |
|---|---|---|
| libtorrent4j 2.1.0-39 adapter | API integration corrected | Android Kotlin compile pending |
| Magnet + .torrent | Implemented, one largest audio/video file | CI/device pending; requires peers/trackers for Magnet |
| Direct HTTP(S) media | Implemented; byte-range resume only when server returns 206 | Android compile and device network tests pending |
| Embedded-player fallback | Implemented; 2 MiB HTML cap, max 8 candidate URLs | Python tests added; latest CI pending |
| HLS/DASH | Handled through yt-dlp when the page/player exposes supported manifests | Real-site verification pending |
| Anime4Day / AnimeZed / Stardima | Generic yt-dlp + embedded-player fallback will attempt links | Not confirmed; exact live episode links and successful downloads not yet tested |
| FaselHD / EgyBest / ArabSeed | Generic yt-dlp + embedded-player fallback will attempt links | Not confirmed; exact live episode links and successful downloads not yet tested |
| aria2 / Streamlink / gallery-dl | Not integrated | Not added because native Android compatibility and app output/queue integration have not been proven; yt-dlp already covers many stream/player sources |

A CI green build does not establish that the named streaming sites work. Do not mark any of them supported until a public test episode successfully extracts and saves on a physical Android device.


## Multi-engine CI result — 2026-12-03

- Latest verified source commit: bfff068a38b499cd89da243f1d81e5d10b601502.
- GitHub Actions run: https://github.com/DictatorEG-coder/tahmeel/actions/runs/47007369745.
- Python engine tests: passed.
- Dart format, Flutter analyze, Flutter tests: passed.
- Android ARM64 debug APK build: passed; artifact uploaded as tahmeel-debug-0254e1455643ce31e9109644a3437d240bb4ca1c (84,054,468 bytes; artifact ID 15672078618; 14-day retention).
- The first compile attempt found a missing return in TorrentEngine.download; corrected in bfff068 and verified by the successful Android build.
- The artifact is a debug build with the .debug application ID suffix. It is for side-by-side device testing and is not a production release.
- Physical-device verification of HTTP resume, Magnet/.torrent transfers, and the named anime/movie websites remains pending. No named website is marked confirmed from this CI build alone.


## Second device report and reliability pass — 2026-12-03

- User tested the latest prior debug APK: TikTok downloaded successfully, but one video took about 30 minutes; video links from other platforms failed. This is a physical-device observation, not a lab benchmark.
- Confirmed the default quality selector chose the highest available resolution when no preference was saved. Changed the first-run default to 720p, falling back to 480p, to avoid unexpectedly selecting very large source files. An explicit saved quality preference is still respected.
- Updated the bundled yt-dlp package from 2026.10.21 to stable 2026.11.23.
- Updated curl-cffi from 0.16.4b1 to 0.17.0. PyPI publishes a CPython 3.13 Android API 24+ ARM64 wheel for this version; CI installation/build and device runtime must still verify it.
- Expanded generic page fallback to collect OpenGraph video metadata, common player data attributes, escaped JSON manifest URLs, and pass the catalog page as Referer when trying an embedded player. This does not bypass DRM, login walls, or other access controls.
- Added regression tests for metadata extraction. Python engine suite passes on source commit 022457e (44 tests); Flutter tests and Android build are still running.
- The named anime/movie sites are not present in yt-dlp's current official supported-sites catalogue. Generic embedded-player fallback is an attempt path only; none of Anime4Day, Anime Zed, Stardima, FaselHD, EgyBest, or ArabSeed is confirmed working until a real episode URL is tested on the phone.


## Reliability repair build — 2026-12-03 (device feedback follow-up)

- User reported the previous debug APK downloaded a TikTok video but took approximately 30 minutes; videos from other tested platforms failed.
- Fixed dependency mismatch: curl-cffi 0.17.0 requires CFFI >=2.1.1. Android ARM64 CPython 3.13 CFFI 2.1.1 wheel is supplied via the pinned Flet wheel index; Chaquopy CI confirmed installation of curl-cffi 0.17.0, CFFI 2.1.1, yt-dlp 2026.11.23, and yt-dlp-ejs 0.8.0.
- Changed first-run default video quality to 720p, then 480p if 720p is unavailable. Explicit saved quality preferences remain respected.
- Expanded generic extraction to scan OpenGraph metadata, common player attributes, escaped JSON/JavaScript player properties, and up to four same-origin player scripts (bounded response sizes). Catalog Referer is carried into the final media download request.
- Python tests: 48 passed. Dart format, Flutter analyze, Flutter tests passed.
- Android ARM64 debug APK build passed in Actions run 47054778034, source commit 86f30970c0e526c9c940eb37e6976fff2413de2e.
- Artifact ID 15694352577; APK size 93,783,253 bytes; artifact retention 14 days. APK SHA-256: 607f634ebec5e31328d7d8a820e2ad2f628d1f7d53abe2bedfc0bac955793eff.
- This is a debug test build. The prior device failure is not considered fixed until the user repeats the test on the new APK.
- AnimeZid's current watch/play flow loads its server list dynamically; same-origin player-script scanning was added as a best-effort extraction path. This is not yet device-confirmed.
- Anime4Day surfaced as a Telegram channel rather than a standalone website; yt-dlp's Telegram embed extractor handles individual post links when Telegram exposes a public video URL. A channel root alone is not a confirmed downloadable video source.
- Anime4Day, AnimeZid, Stardima, FaselHD, EgyBest, and ArabSeed remain unconfirmed until tested with real episode URLs on the device. No DRM, paywall, or access-control bypass is implemented.


## Approved content extraction expansion — 2026-12-03

- Scope documented in `docs/CONTENT_EXTRACTION_SPEC.md`.
- Watch-page targets: Anime4up, EgyBest, FaselHD, Stardima. Supplied watch/host URLs are regression candidates, not proof of compatibility.
- Collection selection, gallery chapters (manga/comics), and public PDF/EPUB/document paths are approved but not implemented or tested yet.
- Success requires a completed, non-empty, validated output that plays/opens on device; a detected iframe/manifest or green CI alone is insufficient.
- Next verification work: inspect each supplied URL's extraction path and exact failure stage, then add targeted fixtures and Android tests. No site is marked confirmed by this specification update.


## Nested player extraction — 2026-12-03

- Implemented bounded recursive iframe/player traversal, per-hop Referer propagation, and rejection of local/private IP targets in `engine.py`.
- Added fixture-based tests for two nested player hops, correct immediate-parent Referer, and URL safety. Existing extraction fallback test now stubs the candidate-record interface.
- Test execution status: **pending**. GitHub Actions has not yet returned a workflow run for the latest branch commits. No Python/Flutter/Android pass is claimed for this change.
- Physical-device verification remains required; nested discovery is a generic improvement, not proof that Anime4up, EgyBest, FaselHD, Stardima, or any supplied host link downloads successfully.


## Extraction follow-up CI evidence — 2026-12-03

- Run `47060110305`, source commit `7b6ee466433093fa75294a4e2b198e1dd3c177a0`: Python suite passed (51 tests); Dart format, Flutter analyze, and Flutter tests passed. Android job was cancelled after subsequent branch commits superseded the run, so no APK/build pass is claimed for that run.
- Later changes (season-group metadata/selection UI, nested-season flattening tests, direct PDF/EPUB recognition and MIME handling) are committed but still pending CI verification.
- Physical device tests remain pending for every target site and for PDF/EPUB output. The current CI evidence does not confirm any named streaming site.


## Manga/comic and document paths — 2026-12-03

- Added fixture tests for ordinary HTML chapter image discovery, ordered CBZ packaging, and chapter-list extraction from public manga/comic series pages. Added direct image and PDF/EPUB MIME handling plus nested season selection metadata.
- The latest branch head is `ef0541fa0aced6c11c7bdbfeebe19bede30cce46`. CI has not yet reported a run for this head. The prior run `47060110305` passed 51 Python tests and Flutter checks on an earlier commit; its Android job was cancelled. Do not treat that result as verification of the latest gallery/season/document code.
- Required next checks: Python suite, Dart format/analyze/Flutter tests, Android ARM64 debug APK build, then device downloads. The generic gallery parser only targets public HTML readers that expose ordinary image URLs; JavaScript-only readers and every named video site still require individual verification.


## yt-dlp impersonation fallback — 2026-12-03

- Fixed the capability probe to construct `yt_dlp.YoutubeDL({"impersonate": "chrome"})` rather than testing only a raw `curl_cffi` session. This checks yt-dlp's own registered handler and target validation; on failure, impersonation is omitted and the standard request handler remains available.
- Engine version: 1.4.7.
- Added regression tests for yt-dlp rejecting and accepting the Chrome target.
- CI run 47069435880 was queued when this note was written. Automated results are pending; no test pass or APK build is claimed here.
- A physical-device test with the user's failing TikTok, Facebook, YouTube and FaselHD URLs remains mandatory.
- Backend inventory on this branch: yt-dlp (HLS/DASH through yt-dlp), direct HTTP/HTTPS, BitTorrent/Magnet. Separate aria2 backend: not implemented.


## CI follow-up — 2026-12-03

- First run 47069435880: 57 Python tests passed and one diagnostics test failed because the test inherited a fake yt-dlp transport and expected the old runtime label. The production probe tests themselves passed.
- Isolated the diagnostics test from fake transport state in `tests/python/test_speed.py` (commit `956504016129ba8e52b643ba0edc79f3e30ac0d5`).
- Follow-up run 47069536755 is in progress. Do not mark the change CI-passed until that run completes.


## Smart engine router and local reader — 2026-12-03

| Feature/check | Source status | Verification |
|---|---|---|
| Central engine router | Implemented | CI pending |
| Direct HTTP → yt-dlp media fallback | Implemented | CI and device network test pending |
| Cancel-safe fallback | Implemented; canceled direct transfers return without fallback | CI/device pending |
| Magnet/.torrent isolation | Existing native BitTorrent path retained | Device test pending |
| Watch pages and HLS/DASH | Remain on yt-dlp + bounded embedded-player discovery | Real-site device tests pending |
| PDF reader | Implemented with pdfrx | Android build/device test pending |
| EPUB reader | Implemented; follows OPF spine order | Parser tests/build pending |
| DOCX reader | Implemented; extracts document paragraphs | Parser tests/build pending |
| TXT / Markdown / HTML reader | Implemented; Markdown currently plain text | Parser tests/build pending |
| File picker | Implemented using system picker | Android picker/restart tests pending |
| Reader bookmark | Last path, text scroll offset, and font size stored locally | Restart/device test pending |
| aria2 | Not implemented | No verified Android ARM64 artifact/integration selected |

### Current verification evidence

- The most recent prior CI run, 47069536755, passed engine/Python and Flutter jobs but its Android job was cancelled. It predates the smart router and reader.
- Current source head at the time of this update: 6f7b30c7b8ab2bd04319b39b48f888bc230cc568. No CI result for the router/reader source has been returned.
- Do not claim the router, PDFium packaging, EPUB/DOCX parser, or Android file picker builds until a new complete CI run passes.
- No physical-device verification has been completed for the new features.


## Latest user test and first reader repair — 2026-12-03

- Device feedback: social links (TikTok, Facebook, YouTube, Instagram, Pinterest) work in the user's test. Ordinary anime/web pages are intermittent; Anime4up succeeded once and then failed. BitTorrent does not work on the user's device. Manga files download but the reader cannot open the generated comic archives.
- Source finding: the reader accepted PDF/EPUB/DOCX/TXT/Markdown/HTML only. It did not accept CBZ, although the manga pipeline packages chapters as CBZ.
- Implemented: CBZ and image-only ZIP parser, supported image-signature validation (PNG/JPEG/GIF/WebP/BMP), natural numeric page ordering, bounded archive/page counts and image bytes, scrollable page display with zoom, and explicit reader back navigation.
- Added tests for natural page order and rejection of archives without supported image pages.
- Status: source committed on `dictator/stability-feature-foundation`; formatting, Flutter tests, Android compile, CI, and physical-device test are **pending**. Do not install or claim this source is verified until a fresh ARM64 debug artifact is built.
- Next phases: repair torrent metadata/peer discovery and show/select torrent files; support safe extraction of downloaded ZIP/7Z/TAR/RAR payloads; evaluate aria2/gallery-dl/Streamlink with Android ABI/license checks; implement source-aware clip range downloads and explain when a full transfer is unavoidable.


## Torrent file selection and CBZ reader follow-up — 2026-12-03

- Source changes now expose torrent contents through the existing playlist selection UI; up to 200 non-padding files are listed, with individual `torrent:<index>` option IDs persisted per queue row. Multi-select queues one task per chosen file.
- The native torrent engine now downloads the selected file index rather than always selecting the largest media file. Existing `torrent` option remains for legacy queue rows.
- Archive MIME mappings added for ZIP/7Z/RAR/TAR/GZ/BZ2/XZ; actual archive extraction is not implemented yet.
- CBZ/image-only ZIP reader and back navigation added, with tests for natural numeric page ordering and rejecting non-image archives.
- Flutter test added for per-item option ID parsing and torrent selection default.
- CI, Dart format/analyze/tests, Kotlin compile, Android ARM64 build, and physical-device verification are pending for these latest commits.
- Torrent's original device failure is still unresolved; file-list selection improves usability but does not fix peer discovery. Exact magnet/.torrent sample and diagnostic are still needed.


## Native segmented HTTP update — 2026-12-03

- Added three-way HTTP byte-range download for large direct files when the server explicitly advertises range support and provides a known content length.
- Added exact Content-Range validation, If-Range validators, aggregate progress, cancellation, and fallback to single-stream download if the host rejects or misreports ranges.
- Existing partial downloads bypass segmentation to preserve the current resume behavior.
- CI compile and physical-device/server matrix are pending; do not claim faster downloads until tested.


## Remote clip download — 2026-12-03

- Added direct HTTP video clip UI with start/end time inputs (MM:SS or HH:MM:SS).
- Added remote Media3 Transformer clipping and output saving using the existing tool progress/cancel channel.
- Scope is direct HTTP(S) video URLs only; watch pages, HLS/DASH manifests, and site-specific extraction remain pending.
- Bandwidth savings are source-dependent: the source must support seeking/range requests for Media3 to avoid fetching unnecessary data.
- Dart formatting/analyze/tests and Android ARM64 compile for the newest commits are pending; no device test yet.


## Local .torrent import and full CI status — 2026-12-03

- Added local `.torrent` file picker and app-private copy; remote .torrent URLs and Magnet remain supported.
- Torrent metadata lists up to 200 non-padding files with sizes; users can select multiple files, each queued with its own file index.
- CBZ/image-only ZIP reader supports PNG/JPEG/GIF/WebP/BMP/AVIF pages and back navigation.
- Native HTTP segmented transfer and direct-video Media3 clip export added.
- CI run for source commit `ee1d9712e0ac6cbec10acbfac9a619749324ccd5`: Python tests passed; Dart formatting, Flutter analyze, and Flutter tests passed. Android ARM64 build remains in progress; artifact not yet confirmed.
- Device validation remains pending. No production release.


## Open-with reader and toolbar follow-up — 2026-12-03

- Added ACTION_VIEW MIME filters for comic-book ZIP, CBZ, and ordinary ZIP MIME types.
- Incoming content URIs are copied to app-private storage with a 50 MiB compressed-size cap before the reader receives the path.
- Added Flutter event routing to switch to Reader and open the imported archive.
- Reader controls collapse while the user scrolls the document and return on tap or reverse scroll.
- Automated CI and physical Android intent verification are pending for these changes.

## Update delivery smoke test — 2026-12-03

- Prepared `1.3.2+8` with one visible Settings → About text change only; release notes identify it as a test update.
- No runtime download logic, database, permission, signing key, or app identity changes.
- Verification pending: CI, signed Release APK, central manifest/release publication, and user-side physical-device update/install test. CI success alone does not verify installation.
