# Feature status

"Passed" means it ran and passed in the build environment. This environment had no Android SDK, Flutter or network, so everything that needs Android, a real link or the phone's codecs is marked for a real device. Nothing below is claimed to work that was not run.

| Feature | Status | Notes |
|---|---|---|
| Existing downloads, playlists, share sheet | Needs a real device | Code paths unchanged except the engine and the service, below |
| Engine: preview reuse, parallel streams, extraction budget | Passed (fake yt-dlp) | `tests/python/test_speed.py`; real speed gain not measured |
| Download speed before/after | Needs a real device | Same links, same network, engine 1.3.0 vs 1.4.0 |
| YouTube download and 403 fallback | Needs a real device | Cannot reach YouTube from the build environment |
| Concurrent downloads (1 to 4) | Needs a real device | Service rewritten to use a worker count; not compiled here |
| Resume after a connection drop | Needs a real device | yt-dlp `continuedl` and fragment retries enabled |
| Subtitle listing and VTT→SRT | Passed (fake yt-dlp) | `tests/python/test_subtitles.py`; real YouTube captions need a device |
| Trim, fast (copy) | Needs a real device | Not compiled here |
| Trim, exact / Compress / Convert / Audio | Needs a real device | Media3 Transformer, not compiled here |
| Speech to text | Unsupported in this version | See DECISIONS.md |
| MP3 and other output formats | Unsupported | See DECISIONS.md |
| Launcher icon | Passed (rendered preview) | Check on a real launcher, including themed icons on Android 13+ |
| Release build | Needs CI | Debug build runs in GitHub Actions; a release build needs the signing key |
| Storage and file permissions | Needs a real device | No storage permission is used; saving goes through MediaStore or the chosen folder |
