# Notification Manager · NotifMgr

[简体中文](README.md) | **English**

An open-source Android notification manager: browse notifications per app, close them, snooze or block per channel; you can also collect notifications into the app and keep a notification record.

Three permission modes — Normal / Shizuku / Root; basic features work without Root. Android 8.0+, English and Simplified Chinese UI.
No data is collected; it only contacts the GitHub API when checking for updates. Closing or snoozing only affects this device's display, not the app's own behaviour.

[![License](https://img.shields.io/badge/License-GPL--3.0-blue.svg)](LICENSE)
![minSdk](https://img.shields.io/badge/minSdk-26%20(Android%208.0)-3ddc84.svg)

## Screenshots

Taken on a real device (sample data, no personal information).

| Messages (notification record) | Apps | Channels |
|:---:|:---:|:---:|
| ![Messages](docs/screenshots/01-messages.jpg) | ![Apps](docs/screenshots/02-apps.jpg) | ![Channels](docs/screenshots/03-channels.jpg) |
| **Running apps** (secondary page) | **Settings** | **Menu** |
| ![Running](docs/screenshots/04-running.jpg) | ![Settings](docs/screenshots/05-settings.jpg) | ![Menu](docs/screenshots/06-menu.jpg) |

## Features

- **Notification management**: see current notifications and channels per app, including clone apps; close the current notification, snooze or block per channel.
- **Notification record**: received notifications are stored on device, filterable by time and searchable; moved to Trash after 48 hours (kept 3 / 7 / 30 days).
- **Capture**: once on, arriving notifications are collected into the app and the shade keeps only one summary notification; allow per app or per channel.
- **Permissions & background**: a permissions guide on first launch; background keep-alive, self-check and diagnostic log export (no notification text).
- **Running apps**: apps, processes, services and memory usage; force-stop an app or kill a process (needs Root / Shizuku).
- **Look & language**: Material 3 dynamic colors; English and Simplified Chinese, following the system language (Android 13+ can pick per app).

## Getting started

Download and install the APK from [Releases](https://github.com/Apingkk/NotifMgr/releases), pick a permission mode on first launch, then finish the in-app "Permissions guide". Some systems require turning on "Allow restricted settings" in app info first.

- **Normal**: only needs the system's "Notification access"; view, close, snooze and block notifications.
- **Shizuku**: install and start [Shizuku](https://github.com/RikkaApps/Shizuku) and grant access; additionally reads the notification master switch, all channels and running apps.
- **Root**: same capabilities as Shizuku; grant su via KernelSU / Magisk / APatch.

Normal mode cannot read channels that have never posted, nor "Running". The mode can be switched anytime in "Settings → Permission mode".

> Release builds are signed with the same certificate; SHA-256: `4474c0d188e79546755330fcba21b76fdb22d6016a9223e34d5e170bad12a384`; how to verify is in [Development & build](docs/development.md).

## Known limitations

- Ongoing / foreground-service notifications cannot be closed, only held back; held notifications return after 24 hours.
- Closed notifications cannot be recovered; cancelling a block rule does not bring old notifications back.
- This app does not change system channel settings (on/off, importance, lock screen, ringtone).
- Rules live only on this device; export / import them in "Trash → Block rules / Snooze rules".
- Some systems clean up background apps at night (measured on Honor / MagicOS); notifications are not recorded while it is killed; opening the app again reconnects automatically (needs Shizuku or Root).

## Docs

[Usage](docs/usage.md) · [Compatibility](docs/compatibility.md) · [Advanced & troubleshooting](docs/advanced.md) · [Development & build](docs/development.md) — all in Simplified Chinese for now.

## Feedback & credits

Feedback: attach the file from "Settings → Common actions → Export diagnostic log"; it contains no notification titles or text.

- [Shizuku](https://github.com/RikkaApps/Shizuku) / [Shizuku-API](https://github.com/RikkaApps/Shizuku-API) (MIT)
- The Running page was inspired by [Running Services Monitor](https://github.com/biplobsd/running_services_monitor)

Stars, issues and PRs are welcome.

## License

[GPL-3.0](LICENSE)
