# Before publishing Tahmeel

This checklist is intentionally conservative. A successful debug CI build is not a release approval.

## Repository identity
- GitHub repository links and release endpoints now point to `DictatorEG-coder/tahmeel`.
- Telegram channel: https://t.me/Dictator_channel2.

## Signing and update security
- Keep the original Android release keystore and passwords outside Git. Never generate a replacement key for an existing installed release.
- Before publishing an APK update, compare its signing certificate with the currently installed/public APK. If the original signing key cannot be verified, do not publish an update APK.
- Create an Ed25519 engine-update key locally. Keep the private key at `.secrets/engine-signing.pem`; never commit it.
- Put only the matching public key in `PUBLIC_KEY` in `android/app/src/main/python/loader.py`. Until this is done, signed engine updates are not release-ready.
- Verify that the release manifest, APK hash, size, version/build, and package identity agree with the actual APK.

## Release verification
- Run the complete CI workflow on the exact release commit.
- Build a signed release APK using the original signing key.
- Install over the previous official APK and verify the update on a physical device.
- Test download, cancellation, retry, process death, storage failure, and poor-network recovery on physical devices.
- Publish a versioned GitHub Release only after all required checks pass.
- Update `CHANGELOG.md`, `PROJECT_STATE.md`, and `docs/TEST_STATUS.md` with evidence. Do not mark untested features as verified.

## Known limitations to disclose
- Current supported APK target is Android 10+ and ARM64 only.
- Site support depends on source availability, yt-dlp extractors, authentication, DRM, codecs, and device capabilities.
- Do not claim 4K, MP3 320 kbps, universal site support, or true pause/resume unless the source and physical-device tests verify them.
