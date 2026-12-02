# Feature status

A CI pass proves only the listed automated checks/build. It does not prove behavior on a physical phone or support for every site.

## Latest source validation

CI run: [46937745281](https://github.com/DictatorEG-coder/tahmeel/actions/runs/46937745281)  
Source commit: `081e8b8718e3b88575b3f084f7c07f04b79e6644`

| Check | Status | Evidence / limitation |
|---|---|---|
| Python engine tests | Passed | `python -m pytest -q tests/python` succeeded in CI |
| Dart formatting | Passed | `dart format lib test` succeeded in CI |
| Flutter analyze | Passed | `flutter analyze` succeeded in CI |
| Flutter tests | Passed | `flutter test` succeeded in CI |
| Android ARM64 debug build | Pending at last check | The Android job had not completed; do not treat as passed |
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
