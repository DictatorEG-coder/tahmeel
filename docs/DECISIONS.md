# Decisions

Short records of choices that are not obvious from the code.

## Download on the phone, not on a server

**Context.** Platforms block data-centre addresses far more than home and
mobile connections; YouTube and TikTok refused the build server outright.
**Decision.** yt-dlp runs inside the app. **Why.** Each phone has its own
address, so no cookies are needed for public posts, a block affects one person
only, and there is no server bandwidth to pay for.

## Chaquopy and Python 3.13 instead of youtubedl-android

**Context.** youtubedl-android bundles Python 3.8, while current yt-dlp needs
3.10 or later. **Decision.** Chaquopy with Python 3.13. **Why.** yt-dlp can
update itself without breaking, and 3.13 is the first version with Android
wheels of curl_cffi.

## curl_cffi 0.16.4b1 with cffi 1.17.1

**Context.** yt-dlp accepts curl_cffi below 0.17, and 0.16.4b1 is the only
such version with an Android wheel. It declares `cffi>=2.0`, but only 1.17.1
has an Android build. **Decision.** Install both pinned, without dependency
resolution. **Why.** An impersonated request works with this pair; revisit
when yt-dlp accepts 0.17 or cffi 2 ships for Android.

## No ffmpeg

**Decision.** Download separate streams and combine them with `MediaMuxer`.
**Why.** ffmpeg adds tens of megabytes. The cost is that AV1 and VP9 streams
are not offered and audio is saved as M4A, not MP3.

## QuickJS-NG for YouTube

**Context.** YouTube's player challenges need a JavaScript runtime.
**Decision.** Ship the official static `qjs` build for aarch64 as
`libqjs.so`, fetched by `tools/fetch-qjs.sh` and checked against its SHA-256.
**Why.** It runs on Android as is, is about 2 MB, and yt-dlp supports it.
Android only allows executing files from the app's native library folder, so
native libraries are extracted at install time.

## SQLite in the native layer

**Decision.** Kotlin owns the download database; Flutter only reads it.
**Why.** The download service keeps running with the interface closed, so it
must be the single writer.

## Minimum Android 10

**Decision.** API 29. **Why.** Saving to the gallery through MediaStore
without a storage permission starts there.

## R8 disabled

**Context.** Shrinking renamed the progress callback that Python calls by
name, and every download failed. **Decision.** No minification. **Why.** The
saving is small next to the Python runtime, and reflection from Python makes
keep rules easy to get wrong.

## Signed engine updates and GitHub releases

**Decision.** Releases on this repository carry the APK, `update.json`,
`engine.py`, `engine.json` and its Ed25519 signature. **Why.** Most fixes
are in the download logic and take kilobytes instead of a full APK. Signing
means a compromised download path cannot run code in the app.

## No Spotify

**Decision.** Spotify links are refused. **Why.** Spotify audio is protected, the
only route was to find the same song on YouTube, and Google Play does not allow
YouTube downloads. 1.1 and 1.2 had it; 1.3 removed it.

## No song recognition

Recognition needs a fingerprint database of millions of songs, which only
online services have. A local-only feature is not possible, so it was left out.

## No logs, no in-app installs

Context: version 1.1 kept the output of the last 100 downloads and let the user
save or share it, and 1.2 briefly installed updates itself.

Decision: remove both. The app writes no logs, stores no engine output, and
never installs an APK. Failures show a short note with links removed.

Why: a log file in `Download/Tahmeel` can be read by other apps and contains
links the user opened, and installing updates needs the permission Play treats
as risky. Neither is worth it for an app that handles private browsing habits.

## A separate store build

Context: Google Play forbids fetching executable code from outside Play, and
rejects downloaders of YouTube.

Decision: `TAHMEEL_STORE=1` builds a bundle that loads no downloaded code, makes
no update checks and refuses YouTube links. The GitHub build is
unchanged.

Why: one code base, two policies, and the switch is a build flag that cannot be
flipped by the user.

## Reuse the preview extraction, and stream video and audio in parallel

**Context.** Every download extracted the link again after the preview, and on YouTube each extraction runs the JavaScript challenge solver; the 403 fallback repeated it for up to four clients. Streams were fetched one after the other.
**Decision.** Keep the last few extractions for five minutes, cap one extraction at 150 seconds, and fetch the two streams in two threads. **Why.** Nothing in RAM has to survive a restart, so the cache is only an optimisation. Parallel fetching uses two connections, not more, because a source that throttles per connection gains nothing from extra ones. Not yet measured on a real phone.

## Media3 Transformer instead of ffmpeg for the Tools tab

**Context.** Trimming, compressing and converting need a codec pipeline. The "No ffmpeg" decision above stands for downloads, and the usual Android ffmpeg wrapper (ffmpeg-kit) was retired by its author.
**Decision.** Trimming and audio extraction copy streams with `MediaExtractor` and `MediaMuxer`; everything that must be re-encoded uses Media3 Transformer. **Why.** It uses the phone's hardware codecs, which is faster and cooler than software ffmpeg, and adds a few megabytes instead of tens. **Cost.** Output is MP4 (H.264/AAC) or M4A only. MP3, WebM and MKV output are not offered, because Android has no MP3 encoder and adding one means shipping ffmpeg or LAME. Nothing for them is shown in the app.

## Trim starts at a key frame unless the user asks for exact

**Decision.** The default cut copies streams and so starts at the key frame before the chosen time; the app reports the real start. An "exact" option re-encodes. **Why.** Copying keeps the original quality and takes seconds, and pretending it was frame-exact would be wrong.

## Subtitles are only what the source publishes

**Decision.** The app lists and saves subtitle tracks the site already provides (uploaded or automatic) in a format that converts to SRT without guessing. **Why.** Listing a language that does not exist would be a dead button, and converting TTML or JSON3 would need a second, untested parser.

## Speech to text is not in this version

**Context.** The plan was an on-device Whisper model. **Decision.** Not shipped. **Why.** It needs whisper.cpp compiled with the NDK, audio decoded to 16 kHz PCM, and a model of roughly 75 MB (tiny) to 466 MB (small) downloaded after the user agrees; Arabic is poor below the small model. That could not be built or tried here, and a button that fails on real phones is worse than none. **Next step.** whisper.cpp added as a pinned submodule built by the Android workflow, model download with size and free-RAM check, tested on a real phone first.


## Facebook share and short links

**Context.** Facebook `/share/r/`, `/share/v/` and `fb.watch` URLs are redirect wrappers. The generic extractor is otherwise disabled so arbitrary webpages are not treated as download sources.

**Decision.** Enable yt-dlp's generic redirect handling only for these exact Facebook URL forms. Keep it disabled for all other URLs. After the redirect, the normal Facebook extractor remains responsible for media extraction.

**Why.** This supports Facebook's short share links without broadening the app to arbitrary websites or adding a proxy/server.
