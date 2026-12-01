<div align="center">

<img src="./.github/assets/kavern-logo.png" alt="Kavern logo" title="Kavern logo" width="80"/>

# Kavern

 Unofficial Android reader for your self-hosted **Kavita** or **Grimmory** library.

![Platform](https://img.shields.io/badge/platform-Android-blue)
![Kavita](https://img.shields.io/badge/Kavita-nightly_0.9.1.20-orange)
![Grimmory](https://img.shields.io/badge/Grimmory-3.5.1-blueviolet)

</div>

---

## Screenshots

<table>
  <tr>
    <td align="center"><img src="./.github/assets/screenshots/home_light.png" width="200" alt="Home"/><br/><sub>Home</sub></td>
    <td align="center"><img src="./.github/assets/screenshots/library_light.png" width="200" alt="Library"/><br/><sub>Library</sub></td>
    <td align="center"><img src="./.github/assets/screenshots/series_light.png" width="200" alt="Series page"/><br/><sub>Series page</sub></td>
    <td align="center"><img src="./.github/assets/screenshots/reader_light.png" width="200" alt="EPUB reader"/><br/><sub>EPUB reader, paged</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="./.github/assets/screenshots/downloads_light.png" width="200" alt="Downloads"/><br/><sub>Downloads</sub></td>
    <td align="center"><img src="./.github/assets/screenshots/home_dark.png" width="200" alt="Home, dark theme"/><br/><sub>Dark theme</sub></td>
    <td align="center"><img src="./.github/assets/screenshots/home_eink.png" width="200" alt="Home, E-reader mode"/><br/><sub>E-reader mode</sub></td>
    <td align="center"><img src="./.github/assets/screenshots/series_eink.png" width="200" alt="Series page, E-reader mode"/><br/><sub>E-reader mode</sub></td>
  </tr>
</table>

The screenshots use public-domain books from [Project Gutenberg](https://www.gutenberg.org/) on a test Kavita server. Grimmory has its own screens, built around books.

---

## Overview

Kavern is a Kotlin/Jetpack Compose Android app to browse and read from your own Kavita or Grimmory server. It aims for fast navigation, a clean reader, and tight API integration (collections, progress, metadata). The two servers are kept apart: Kavita keeps its series, volumes and chapters, and Grimmory gets screens built around books, so each can grow on its own.

Kavern is a fork of [Inkita](https://github.com/dom-53/Inkita) by [dom-53](https://github.com/dom-53). This project would not exist without their work. Thank you!

**Tech:** Kotlin, Jetpack Compose (Material 3), Retrofit/OkHttp, WorkManager, Room/DataStore.
**Formats:** EPUB (primary), PDF and comics (CBZ, CBR, CB7, image folders) with both Kavita and Grimmory, and Kindle AZW3 books with Grimmory. Older Kindle formats (MOBI, AZW) and books protected by DRM cannot be opened.
**Status:** Early release (v0.2); APIs and UI may change.

---

## Kavita and Grimmory

Both servers use the same reader and the same app settings. What differs is what each server offers and the screens Kavern has for it.

| | Kavita | Grimmory |
|---|---|---|
| **Sign in** | API key (and an images key if you use one) | Username and password, or single sign-on (OIDC) |
| **Library shape** | Libraries, series, volumes and chapters | Books, grouped into series |
| **EPUB** | Yes | Yes |
| **PDF** | Yes | Yes |
| **Comics (CBZ, CBR, CB7, image folders)** | Yes | Yes |
| **Kindle AZW3** | Cannot be opened | Yes, without DRM (the file is taken apart on the phone) |
| **MOBI, AZW and other formats** | Cannot be opened | Listed, but cannot be opened |
| **Home** (continue reading, in progress, recently added) | Yes, plus want to read | Yes |
| **Library search, filters and sorting** | Yes | Yes, and it switches between Books and Series |
| **Collections, reading lists and people** | Yes | No |
| **Series page** | Covers, metadata, tags, related items, specials | Its books in order, with a button to continue |
| **Book page** | Through the series and chapter pages | Cover, description, progress, mark read or unread |
| **Reading progress shown as** | Pages and chapters | A percentage of the book |
| **Progress sync, also after reading offline** | Yes | Yes, and it checks the server's copy first |
| **History** | Summary, rows by day, words read when the server counts them | Activity grid or calendar, rows by day, real session times |
| **Downloads** | Per book, with pause, cancel and retry | One book at a time, EPUB, PDF and comics |
| **Download a whole series** | Yes | Yes |
| **Read offline** | Yes | Yes, and the last book list is kept |
| **Tested with** | nightly 0.9.1.20 | 3.5.1 |

---

## Features

**With either server**

- **E-reader mode** (Settings → Appearance), switched on automatically on e-ink devices such as Boox readers: black and white with outlines instead of gray fills, no animations, a still loading mark, and page-by-page scrolling of long lists with on-screen buttons or the hardware page keys.
- Page-by-page EPUB reading like an e-reader (the default), or scrolling. Book styles, fonts and images are applied, while your own font, size, line height and alignment win over the book's.
- Hardware page buttons turn pages in the reader; optional volume keys, with a setting to reverse them.
- Word lookup (Define) for selected text, a table of contents, and "keep screen on".
- Downloaded books open offline, and reading progress syncs to your server afterwards.
- Network-aware: connectivity monitor, offline mode, and cached lists you can browse without a connection.
- Light, dark and system themes, with a softer light theme that is easier on the eyes.

**With Grimmory**

- Reads EPUB, PDF, comics and Kindle AZW3 books. Each opens where you left off, and downloads (also a whole series at once) read without the server.
- Home with Continue reading, the books in progress and recently added. A Library that switches between Books and Series, with search, status and library filters, and sorting. A page for each book and for each series.
- Progress shown as a percentage, and reading sessions kept with their real times, so reading done offline lands on the day it happened. A History page lists them by day.
- Sign in with your username and password, or with single sign-on. The password is not stored: the app keeps only tokens, in encrypted storage, and asks you to sign in again if the server stops accepting them (about 30 days away, or a changed password).

**With Kavita**

- Home with a Continue reading card, series in progress, want to read and recently added, with reading progress on every cover.
- Library with live search, filters, collections, reading lists and people. Comics (CBZ, CBR, image folders) and PDF are listed too.
- Series pages with covers, metadata, tags, related items and specials.
- Downloads: one row per book with its cover and size, pause, cancel and retry, and per-chapter removal.
- A History page with a summary and one row per book for each day.

---

## Install

Download the latest APK from the [Releases page](https://github.com/iquintero/Kavern/releases/latest) and open it on your device (Android 9 or newer). Android will ask you to allow installing from your browser or file manager the first time. Check the SHA-256 listed with each release if you want to verify the download.

Kavern has no built-in updater: to update, install the newer APK over the old one. Your login, downloads and settings are kept. It uses its own app ID, so it installs next to Inkita if you have that.

---

## Connecting to your server

Kavern ships without any preset server configuration. After the first launch:

1. Open **Settings → Server** and choose **Kavita** or **Grimmory**.
2. Fill in your server address. For Kavita add your API key (and an images key if you use one); for Grimmory add your username and password.
3. Save the configuration and restart the app; it will then sign in and load your libraries.

Without these details the app cannot reach your server, so keep them up to date (for Kavita, when rotating API keys; for Grimmory, if you change your password the app asks you to sign in again). If your server uses a private certificate authority, import its root certificate in the same screen.

---

## Building from source

1. **Prereqs:** Android Studio Giraffe+, JDK 17.
2. **Configure a server:** In-app settings → Server → choose Kavita or Grimmory and sign in.
3. **Run:** `./gradlew assembleDebug` or launch from Android Studio (preview/release buildTypes available).

> Requires your own Kavita or Grimmory server; no content is bundled.


---

## Contributing

Contributions are welcome (bugfixes, UX polish, docs). Please:
- Keep changes Compose-friendly and minimal.
- Align with Kavita API contracts.
- Add concise comments only where needed.
- Before opening an issue, check if it already exists.
- Before opening a PR, run `./gradlew detekt spotlessApply`.

## Logs / Debug
- You can export or save anonymized logs from **Settings → Advanced → Logs**; saved zips are written to `Documents/Kavern/logs`.
- Sensitive data (host/IP/API key/tokens) is anonymized in log files and exports.
- For bug reports: enable **Verbose logging**, reproduce the issue, then attach the exported ZIP to your issue/report.

---

## Disclaimer

Kavern is an unofficial community project, not affiliated with the Kavita or Grimmory teams or the original Inkita project. Use at your own risk; APIs and behavior may change in 0.x releases.
