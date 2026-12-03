# Smart Engine Routing and Local Reader

## Download routing

The Android download queue remains the single source of truth for task state, cancellation, progress, and final saving.

| Source | First engine | Fallback |
|---|---|---|
| Magnet URI / .torrent URL | Native BitTorrent (libtorrent4j) with user-selectable file indices | None; a web page is not a torrent |
| Direct audio/video file URL | Native resumable HTTP | yt-dlp, selecting a compatible audio/video format |
| Direct PDF / EPUB / image URL | Native HTTP | No format-changing fallback |
| Watch page / embedded player | yt-dlp extractor | Its bounded iframe/player/manifest discovery path |
| HLS / DASH manifest | yt-dlp | No separate manifest downloader is required |

Rules:
- A canceled task is never retried through another engine.
- A fallback is attempted only when the next engine can understand the same source.
- Torrent transfers remain isolated from ordinary web links.
- Torrent metadata preview now exposes up to 200 non-padding files through the existing playlist picker; each selected file gets a distinct persisted option ID and its own queue row.
- Multiple selected files currently run as separate queue tasks/sessions. Persisted resume across process death and peer-discovery reliability remain pending.
- Failure details from both compatible attempts are combined without exposing signed URLs.
- Existing queue concurrency, private work directories, output validation, and cleanup remain authoritative.
- All network paths retain finite connection/read budgets and cancellation checks.

## Why aria2 is not bundled yet

No verified, maintained Android ARM64 aria2 binary or Android integration was present in the repository at implementation time. Shipping an unverified executable would add ABI, licensing, update, and security risks. The current native HTTP engine plus yt-dlp provide the available transfer alternatives. Revisit aria2 only after its exact Android ARM64 artifact, license, source provenance, and queue/cancel integration are verified.

## Offline reader

The reader is local-first and does not upload files or require an account.

- PDF: rendered with pdfrx/PDFium.
- CBZ and image-only ZIP: image entries are validated by file signature, naturally sorted (page 2 before page 10), and displayed as vertically scrollable pages with pinch zoom.
- EPUB: ZIP container and OPF spine parsed locally; chapters are shown in reading order.
- DOCX: word/document.xml paragraphs are extracted locally.
- TXT / Markdown: UTF-8 text is shown as selectable text.
- HTML: visible text is extracted; script/style content is excluded.
- File selection uses Android's system document picker.
- Structured files are capped at 50 MiB before parsing; PDF is capped at 250 MiB.
- The last opened path, text reading offset, and font size are stored in local app preferences.
- The reader does not execute scripts embedded in HTML or EPUB content.

Limitations:
- Markdown is currently displayed as readable plain text rather than fully styled Markdown.
- DOCX layout, tables, embedded images, and advanced Word formatting are not preserved.
- EPUB navigation is currently spine-based; advanced navigation landmarks, annotations, and highlights are not implemented.
- PDF reading position is not yet restored between sessions.
- Files that exist only in a cloud provider and do not yield a readable local path may need to be downloaded to the device first.
- CBR/RAR is not supported by the current reader; ZIP-based CBZ is supported by the new reader path.
- The reader header now exposes an explicit back arrow when a document is open, returning to the reader landing view.

## Verification gates

- Dart formatting, Flutter analyze, Flutter tests.
- Parser tests for EPUB spine order, DOCX text extraction, HTML script exclusion, UTF-8 text, unsupported formats, and size limits.
- Android ARM64 debug build.
- Physical-device checks on Android 13, including a large PDF, multi-chapter EPUB, DOCX, text/HTML files, file-picker cancellation, app restart, low memory, and storage pressure.
- No feature is marked device-verified based on CI alone.
- Direct HTTP video URLs now have an optional remote clip operation: start/end timestamps are passed to Media3 Transformer, which exports an MP4 to the configured save location. The UI explicitly limits this first version to direct video URLs; watch-page/HLS/DASH clip extraction remains future work, and actual bytes saved depend on source seek/range support.

- The home screen can import a local `.torrent` file. It is copied into app-private storage before the native adapter reads its metadata; remote `.torrent` URLs and Magnet links remain supported.
