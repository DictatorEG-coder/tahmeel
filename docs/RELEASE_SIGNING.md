# Tahmeel Android Release Signing

## Signing identity

- Android application ID: `app.tahmeel`
- Key alias: `tahmeel-release`
- Keystore file: `tahmeel-release.jks`
- Certificate SHA-256 is recorded in the private offline signing backup. Compare it with the certificate printed by the CI APK verification step.
- Keep the same keystore for every future Tahmeel update. Replacing it after publishing a signed release prevents Android from accepting in-place updates.

## GitHub Actions secrets

Configure these repository secrets in `DictatorEG-coder/tahmeel`:

- `TAHMEEL_KEYSTORE_BASE64`: complete Base64 text from `TAHMEEL_KEYSTORE_BASE64.txt`
- `TAHMEEL_STORE_PASSWORD`: Store password from `TAHMEEL_KEY_INFO.txt`
- `TAHMEEL_KEY_ALIAS`: `tahmeel-release`
- `TAHMEEL_KEY_PASSWORD`: Key password from `TAHMEEL_KEY_INFO.txt`

The workflow materializes the keystore and Gradle properties into the ignored `.secrets/` directory only during the runner job. These files are not committed and are not packaged into the APK.

## Build and verification

1. Open GitHub Actions → CI.
2. Choose **Run workflow** and select `dictator/stability-feature-foundation`.
3. The manually triggered `android-release` job builds an ARM64 Release APK.
4. CI validates the keystore alias/password, verifies the APK signature with `apksigner`, and uploads the APK as a 14-day artifact.
5. Inspect the certificate SHA-256 printed by `apksigner` and compare it with the offline certificate backup before installing.

This workflow only uploads a build artifact. It does not create a GitHub Release, publish an update manifest, merge the draft PR, or install the APK. Those steps require separate review and approval.

## Security

- Never commit the JKS, properties file, passwords, or Base64 keystore text.
- Keep the JKS and password backup in separate secure offline storage where practical.
- Rotate the exposed development signing material before the first official release. Once an official release uses the replacement key, preserve that key for the app's lifetime.
