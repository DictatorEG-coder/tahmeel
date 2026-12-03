# How Tahmeel works

**English** · [العربية](how-it-works.ar.md)

Tahmeel has three layers that run inside the app:

| Layer | Language | Job |
|---|---|---|
| Interface | Dart (Flutter) | Screens, the share sheet, settings |
| Platform | Kotlin | Download service, SQLite, saving to the gallery, remuxing, updates |
| Engine | Python (Chaquopy) + Kotlin native adapters | yt-dlp for supported sites and embedded players; native HTTP for direct files; libtorrent4j for Magnet downloads |

## From a shared link to a saved file

1. Another app shares text. `ShareEntry` takes the first link and opens the
   quality sheet over that app, or queues the best quality in quick mode
2. The engine asks yt-dlp for the formats and returns only the ones the phone
   can finish: a single file, or H.264/HEVC video with AAC audio
3. The choice is stored in SQLite and the foreground service starts. It runs
   bounded concurrent jobs and survives the interface being closed
4. Separate video and audio streams are downloaded one after the other.
   Android's `MediaMuxer` combines them into MP4 without re-encoding; HLS
   downloads, which arrive as MPEG-TS, are rewritten into MP4 the same way
5. The file is saved through MediaStore, so no storage permission is needed

## Sites that resist downloaders

- YouTube asks the player to solve JavaScript challenges. The app ships
  QuickJS-NG, a 2 MB JavaScript engine, and yt-dlp's solver scripts. When a
  stream still answers HTTP 403, other YouTube clients are tried
- TikTok, Dailymotion and others check the TLS fingerprint of the
  connection. curl_cffi presents a real browser fingerprint

## Staying up to date

Sites change often, so two things update on their own and the app only reports new versions:

| What | Size | Source | Check |
|---|---|---|---|
| yt-dlp | About 3 MB | yt-dlp's GitHub releases | Published SHA-256 |
| `engine.py` | Tens of KB | This repository's latest release | Ed25519 signature and SHA-256 |

The app itself is never installed by Tahmeel; Settings shows when a newer release exists.

A signed engine update is used only if it does not need a newer app; a broken
one falls back to the copy inside the APK.

## When something fails

The app keeps no log. A failed preview shows a short note from the engine under
the message, with links removed, and a failed download keeps the same kind of
note on its row until the item is deleted.

## BitTorrent

Magnet links are routed to the native, MIT-licensed libtorrent4j engine. It resolves torrent metadata on-device, selects the largest supported audio/video file, and downloads that file into the same private work directory used by the existing queue. The current history model represents one saved media file per queue row, so multi-file selection and downloading every file in a torrent are not yet exposed. Private-torrent tracker metadata is respected by libtorrent; no tracker injection or access-control bypass is performed.

The torrent engine accepts Magnet URIs and direct HTTP(S) .torrent-file URLs. It currently selects the largest supported media file; multi-file selection, pause/resume persistence across process death, and real-device network verification remain pending.


## Multi-engine routing

- yt-dlp remains the primary extractor for its maintained site extractors, generic pages, HLS and DASH manifests.
- When a catalog page has no usable formats, a bounded fallback inspects up to 2 MiB of HTML and tries up to eight ordinary iframe/video/source/manifest URLs with yt-dlp. It does not execute scripts, collect credentials, or bypass DRM/access controls.
- Direct HTTP(S) audio/video files use a native downloader with finite timeouts, byte-range continuation when the server returns HTTP 206, and a bounded output path inside the queue work directory.
- Magnet and .torrent sources use the native libtorrent4j adapter. The current implementation selects one largest supported media file per torrent.
- The direct HTTP and BitTorrent adapters are implemented in source but remain subject to Android CI and physical-device verification. They are not yet release-ready.
