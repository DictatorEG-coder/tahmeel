# Modifications

Tahmeel is derived from [Nazzel](https://github.com/Zaky1m/nazzel), Copyright (c) 2026 Zaky1m, released under the MIT License. The original license and copyright notice are kept unchanged in [LICENSE](../LICENSE). Everything below was added or changed on top of that code.

| Area | Change |
|---|---|
| Download engine | A preview's extraction is reused by the download; video and audio stream in parallel; HLS/DASH fragments fetch 4 at a time; a 150 s extraction budget with a clear message; yt-dlp verbose output off (engine 1.4.0) |
| Downloads | Up to 4 simultaneous downloads, set in Settings; one notification for all of them |
| Tools tab (new) | SRT subtitles, lossless or exact trim, compress, convert to MP4, audio to M4A |
| Dependencies | AndroidX Media3 (Apache-2.0) |
| Icon | New launcher icon, adaptive and monochrome layers |
| Tests | `tests/python/test_speed.py`, `tests/python/test_subtitles.py` |

See [CHANGELOG.md](../CHANGELOG.md) for versions and [DECISIONS.md](DECISIONS.md) for the reasons.
