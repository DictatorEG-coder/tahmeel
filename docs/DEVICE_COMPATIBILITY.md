# Device compatibility and reliability

## Current supported build target

This repository currently builds an Android APK with:

- Android 10 (API 29) or newer.
- ARM64 (`arm64-v8a`) only.
- Flutter stable and Chaquopy Python 3.13.
- Android Media3 Transformer and the bundled QuickJS native runtime.

This is the verified build configuration, not a promise that every phone or every website works. Devices on Android 9 or older, 32-bit-only ARM devices, and x86 devices are not covered by the current APK.

## Why we do not widen support by changing one setting

Adding an ABI or lowering `minSdk` is safe only when every native dependency has a compatible binary/wheel and the complete app builds and runs on that target. This includes Chaquopy, curl_cffi, cffi, QuickJS-NG, Media3, and transitive native libraries.

Do not publish a universal APK that silently omits a required native library or crashes on startup. First produce and test a dedicated build variant for each intended ABI/API range.

## Low-memory behavior

Download concurrency is now capped by both the user's setting and a conservative device memory profile:

- Low-RAM devices or app heap class at or below 256 MB: one active download.
- Heap class at or below 384 MB: at most two active downloads.
- Larger devices: user preference, up to the existing maximum of four.

If Android cannot provide ActivityManager information, the safe fallback is one worker. This is a guardrail, not a substitute for measuring real memory use on physical devices.

## Partial download recovery

- Work-in-progress files are stored in the app's private files area, not the evictable cache directory.
- yt-dlp's continuation support remains enabled.
- Transient network/timeout failures preserve partial files so Retry can attempt continuation.
- User cancellation, success, and non-transient failures remove temporary files.
- Removing a download from history removes its private partial directory.
- Expired failed/canceled/queued records are cleaned together with their partial files on next app start.

A successful resume must still be verified against real sources and network interruptions on physical devices. Some sites issue expiring media URLs or do not support byte-range resume; in those cases a clean retry may be required.

## Release gate

Before claiming broader compatibility, build and test each target on at least one physical device. Verify install, first launch, preview, download, cancellation, retry/resume, storage permission denial, low free storage, background execution, process death, and update from the previous signed release.
