# Before you publish Tahmeel

1. Replace `YOUR_GITHUB_USER` (README, tools/release.sh, AppUpdater.kt, loader.py, .github) with your GitHub name.
2. Telegram channel is set to https://t.me/Dictator_channel2 (lib/core/strings.dart).
3. Make your own engine-update key (keep the private key OUT of the repo):
   openssl genpkey -algorithm ed25519 -out tahmeel_private.pem
   openssl pkey -in tahmeel_private.pem -pubout
   Paste the public part into PUBLIC_KEY in android/app/src/main/python/loader.py.
4. Logo: the PNG launcher icons in assets/icon and android/.../res still show the original mark (blue/noon); only the in-app mark and background colors were changed.
5. Build with GitHub Actions (.github/workflows/ci.yml), not on the old PC.
