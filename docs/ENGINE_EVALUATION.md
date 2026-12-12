# Download engine evaluation — Tahmeel

Last reviewed: 2026-12-03

## Goals

- Expand public-site coverage without promising universal extraction.
- Reuse the existing bounded native queue, progress, cancellation, private work directory, and output validator.
- Prefer on-device, Android ARM64-compatible components; no private server or paid VPS.
- Verify provenance, license obligations, binary ABI, app size, memory use, cancellation, and physical-device behavior before bundling.

## Candidate inventory

| Component | Best role | Android fit | Decision |
|---|---|---|---|
| yt-dlp | Site extractors, watch pages, audio/video, supported HLS/DASH | Already bundled through Chaquopy; broad extractor catalogue | Keep as primary site extractor; update in controlled, tested releases |
| Native HTTP engine | Direct files, documents, images, byte-range continuation, three-way segmented transfers | Integrated in Kotlin; uses HEAD metadata, Accept-Ranges, exact Content-Range validation, If-Range validators, independent file offsets, and a single-stream fallback | Implemented on this branch for files ≥8 MiB when the server advertises byte ranges; preserves existing .part resume files. Await CI and real-server/device tests before marking verified |
| libtorrent4j | Magnet and .torrent, peer discovery, torrent file selection | Existing ARM64 Maven artifacts and adapter | Keep; repair current failure and add multi-file selection/resume |
| aria2 | Multi-connection HTTP(S), FTP/SFTP, BitTorrent, Metalink, selective torrent files | Upstream documents Android use and provides a cross-compile path; app still needs a verified ARM64 executable, process lifecycle, RPC security, and GPL-2.0 compliance | Highest-priority candidate; do not ship until binary provenance, ABI, checksum, license notices/source obligations, and on-device tests are verified |
| gallery-dl | Image galleries and supported manga/comic sites | Python + Requests; Android/Chaquopy validation still needed; GPL-2.0-only license | Strong gallery coverage candidate, but same GPL distribution concern; prototype only in an isolated test branch until license review |
| Streamlink | Live-stream site plugins and direct stream capture | Python CLI; BSD-2-Clause; plugin list is live-focused and VOD coverage is limited; Android dependencies/tests pending | Best low-friction optional fallback from a license perspective; integrate only for sources it supports that yt-dlp cannot extract |
| Media3 Transformer | Local trim, transcode, and export using device codecs | Already included as Android libraries | Keep for local media processing; verify whether the desired clip can be cut without downloading the whole source |
| FFmpeg | Container/codec probing, exact clipping, muxing and broad media conversion | Requires a carefully built Android ARM64 distribution and codec matrix | Do not bundle an arbitrary static binary; review LGPL/GPL configuration, source notices, binary size, and codec support first |

## Routing policy

1. Classify source type before choosing an engine.
2. Try only engines that can handle the same source; never send a torrent URI to yt-dlp or a document to a video-format fallback.
3. Apply bounded attempts, finite timeouts, cancellation, and redacted diagnostics.
4. Preserve Referer and ordinary public request headers only when needed for the same public page/player flow.
5. Validate final output type, path, non-zero size, and media readability where feasible.
6. Cancellation is terminal for the current attempt and must never trigger fallback.

## Torrent requirements

- Parse Magnet and .torrent metadata, then show all files with index, path, size, and type.
- Let the user choose individual files or all files; avoid automatically choosing the largest media file.
- Support DHT, PEX, trackers, Web Seeds where available; show when metadata or peer discovery is still pending.
- Persist resume data and restore it safely after process death.
- Verify pieces through libtorrent; never mark done from progress reaching 100% alone.
- If a downloaded torrent payload is ZIP/7Z/TAR/RAR, offer safe extraction into a new child folder. Reject path traversal, symlinks escaping the destination, excessive file counts, and decompression bombs. Preserve the original archive unless the user explicitly deletes it.
- Do not extract every torrent payload automatically.

## Clip download requirements

- Provide start/end time selection before enqueue, with duration validation and a preview where available.
- For yt-dlp sources, use section/range download support where the extractor and source allow it.
- For direct HTTP files, use byte ranges only when the server advertises and honors them; byte ranges are not equivalent to time ranges for arbitrary encoded video.
- For HLS/DASH, fetch only the required segments when the manifest and extractor permit it.
- Use Media3/FFmpeg processing only when required; distinguish fast keyframe-aligned cuts from exact re-encoded cuts.
- Clearly report when the source forces a full download or when exact cuts require extra data.
- Never imply that every site permits partial download.

## Upstream references and license notes

- [aria2 official project](https://aria2.github.io/) documents HTTP/HTTPS, FTP, SFTP, BitTorrent, Metalink, multi-connection downloads, DHT/PEX, Magnet, and selective torrent downloads. [Android build notes](https://github.com/aria2/aria2/blob/master/README.android) are a starting point, not proof of a maintained app-ready ARM64 binary.
- [aria2 source repository](https://github.com/aria2/aria2) identifies GPL-2.0. Review the exact license text and distribution obligations before bundling.
- [gallery-dl project](https://github.com/mikf/gallery-dl) supports image galleries and manga-related extractors, but its published license is GPL-2.0-only; active development has moved to Codeberg.
- [Streamlink plugin documentation](https://streamlink.github.io/plugins.html) confirms a plugin catalogue with a primary focus on live streams and limited VOD support. The [project license](https://github.com/streamlink/streamlink/blob/master/LICENSE) is BSD-2-Clause.
- [yt-dlp supported-sites catalogue](https://github.com/yt-dlp/yt-dlp/blob/master/supportedsites.md) explicitly warns that a listed extractor is not a guarantee and an unlisted site may still work through generic/embed extraction.
- [FFmpeg licensing guidance](https://ffmpeg.org/legal.html) explains the LGPL baseline and optional GPL components. The current app uses Media3 Transformer; do not add an arbitrary prebuilt FFmpeg binary without a component-level license/codec audit.

The repository currently declares MIT. A GPL-2.0-only dependency or bundled executable must not be added until distribution compatibility and source/notice obligations are resolved. Streamlink's BSD-2-Clause license is simpler but does not itself guarantee Android dependency compatibility.

## Verification gates

- Unit tests for routing, file selection, resume state, URL safety, extraction limits, range math, clip bounds, and cancellation.
- Android ARM64 CI build after every native dependency change.
- Device tests for Magnet, .torrent, DHT/trackers, selecting several files, archive extraction, and process-death resume.
- Device tests for clips from direct MP4, HLS, and yt-dlp-supported watch pages; measure bytes transferred versus full source.
- Record each engine as candidate / integrated / compiled / automated-tested / device-tested / release-verified. Never collapse these states.

## Engine update delivery — 2026-12-05

- The app checks yt-dlp release metadata on startup (rate-limited to once per day) and with a 24-hour WorkManager task that requires network connectivity.
- A newer yt-dlp release triggers an Android notification. Tapping it opens Settings and starts the update; the Settings card also supports manual checks and updates.
- Applying an update is refused while a download row is running or canceling, so the active yt-dlp module is never replaced underneath a transfer. The app explains that the user should retry after active downloads finish.
- Extractor failures no longer trigger a silent in-flight engine replacement; the user sees the failure and can apply the separately announced update.
- If Android notification permission is denied, the Settings engine card still supports manual update checks and updates.
- The updater streams the upstream `yt-dlp` zipapp to a temporary file and reports download progress to Settings, fetches `SHA2-256SUMS` over HTTPS, validates SHA-256, and verifies the activated version. If activation fails or the process is interrupted, the previous executable is restored on the next start.
- This checksum is fetched from the same upstream GitHub release over HTTPS; it is not an independent publisher signature. The trust boundary therefore still includes GitHub's release account and TLS.
- The signed `engine.py` patch mechanism is separate and remains disabled until a real Ed25519 public key is provisioned to the app and its matching private key is protected in Actions secrets. Never substitute a placeholder key or load unsigned downloaded Python.
- Native HTTP, libtorrent4j, and Media3 are shown as APK-integrated components. Their updates ship with a signed app Release; they are not downloaded as executable code.
- Streamlink 8.6.3 is now integrated as an optional fallback in this development branch only. It is attempted only after yt-dlp reports `unsupported` or `extractor`, and only finite HLS VOD/progressive HTTP streams are accepted; live HLS playlists, DASH, and FFmpeg-muxed streams are excluded. Live HLS is intentionally rejected because the current queue's cancel action deletes partial output and there is no separate stop-and-save recording flow. Python tests cover finite/live playlist detection, routing metadata, output writing, cancellation cleanup, and package import. Android ARM64 compilation and physical-device stream tests are still pending.
- aria2 and gallery-dl remain excluded pending GPL-2.0-only distribution review and verified Android ARM64 artifacts. NewPipeExtractor remains excluded pending license/API compatibility review. No standalone FFmpeg binary is bundled; Media3 remains the existing on-device processing path.
- CI for this feature must build and verify a signed ARM64 Release artifact only. It must not publish to the central stable channel without a separate explicit release action.
