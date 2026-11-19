# Privacy policy

Effective 19 November 2026. This policy covers the Tahmeel app for Android.

## Summary

Tahmeel has no Tahmeel account, analytics, advertising or crash reporting, and
sends no data to its developer. Telegram sign-in is optional and connects
directly to Telegram; it is used only when you choose to access media through
your own Telegram account.

## What the app does with your data

| Data | Why | Where it stays |
|---|---|---|
| Links you paste, share or copy | To find the video you asked for | Sent only to the site the link points to; the list of your downloads stays in a database on the phone |
| Clipboard | When you open the app, a link you copied is filled into the link field | Read on the phone only, never sent anywhere except as a link you then choose to open |
| Downloaded videos and audio | Saved where you ask | `Download/Tahmeel`, or the folder you choose |
| Download list, statistics, settings | To show your downloads and defaults | On the phone, removed when you delete an item or uninstall the app |
| Optional Telegram API credentials, phone number and MTProto session | To access Telegram posts your account can already view | Encrypted with an Android Keystore key in app-private storage; cleared when you disconnect Telegram or uninstall the app. Remote logout is attempted when online |

The app writes no log files. It asks for no location, contacts, camera,
microphone, photos or account permission.

## Network connections

The app connects to the site of each link you open, to fetch the video and its
preview image. Those sites can see your IP address and the request, as with any
browser. If you connect Telegram, your phone, login code and requests go directly
to Telegram's servers through its MTProto API; they do not pass through a Tahmeel
server. The Google Play build makes no other connection apart from the sites
you choose and Telegram when you connect it. The version published
on GitHub also asks GitHub and the yt-dlp project once a day for newer versions
of its downloader and of the app, and downloads them.

## Permissions

- Internet, to download
- Notifications, to show progress and completion
- Foreground service (data sync), to keep a download running while the app is closed

## Children

The app is not directed to children and collects no personal information from
anyone.

## Your content

You are responsible for downloading only content you have the right to save.
The app does not bypass paid access or copy protection.

## Changes and contact

Changes to this policy are published in this file with a new date. Questions
and requests: open an issue at https://github.com/YOUR_GITHUB_USER/tahmeel/issues or use
the private vulnerability reporting described in [SECURITY.md](../SECURITY.md).
