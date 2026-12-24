## v0.2.7

### Changed

- **The reader names the part you are in from the book's contents**, with how far along you are ("Chapter 1 · 23%"), for Kavita and Grimmory. Kavita books no longer show a file number as the chapter ("8 / 30" when covers and credits come first).
- **The series screen's button for an EPUB says "Continue reading"** instead of a chapter number that counted files.

### Fixed

- **A Grimmory EPUB 3 book now shows its own table of contents.** For books without the older kind of contents file, the server's list was used instead, which can have wrong names.

## v0.2.6

### Fixed

- **The reader no longer jumps when a book opens.** A page is kept hidden until its fonts and images are in and it is at its place, so you no longer see the text reflow or rearrange on opening a book or coming back to the app.
- **A book comes back at the line you left it at, not a page early.** The position inside a long paragraph that runs over several pages is kept (and for scrolling pages, how far down it you were), so page 11 no longer comes back as page 10. This works with Grimmory and Kavita.
- **The reader keeps its line when the window changes size** just after opening (the system bars hiding), instead of moving the text.
- **The first line of a page is no longer cut off at the top.** With books whose lines overlap slightly, a page now starts between two lines.

## v0.2.5

### Added

- **Grimmory Kindle books (AZW3) can be read.** The server cannot read this format page by page, so the app fetches the file once, takes it apart on the phone and reads it like an EPUB: the book's own fonts, styles and images, its contents, your place (kept on the server like any other book), and downloads for reading without the server, one at a time or as part of "Download all". A book is fetched when you first open or download it, with a "Preparing the book" message while it is. Books protected by DRM and older MOBI files are refused with a message.
- **Grimmory PDFs and comics can be read.** PDF, CBZ, CBR and CB7 books open in the same readers as Kavita's, at the page where you left off, and the page you reach is kept on the server as you read. They can be downloaded and read without the server, one at a time or as part of "Download all" for a series.
- A table in the README compares what Kavern does with Kavita and with Grimmory.

### Changed

- **The app is about three quarters smaller to download**: 6.5 MB instead of 24 MB. The reader's fonts are shipped as compact WOFF2 files covering Latin, Cyrillic and Greek (text in other scripts uses the font of the phone), font files the reader never offered are gone, the code is stored compressed, and the libraries' strings are kept only for English, Korean and Chinese, the languages of the app. The installed app takes a little more room on the phone because the code is unpacked when installed.

### Fixed

- **A downloaded Grimmory book now keeps its images, style sheets and fonts**, so it looks offline as it does online. Before, a book read with no connection had no images and plainer text. Removing the download removes these too.
- **A quick page turn in a PDF no longer fails with "Current page not closed"**: one page is drawn at a time.

### Under the hood

- The series screen is split into smaller files, Kavita's chapter downloads are planned in one tested place, and the database layout is exported and its upgrades tested.
- `scripts/verify.sh` runs every check, including the tests on a device or emulator, and the device tests that had stopped compiling after the refactor build and pass again. New ones cover Grimmory series downloads, reading while the server is silent, app start, PDFs, comics and Kindle books.

## v0.2.3

### Removed

- **The notifications prompt is gone**, along with the notifications permission. Kavern no longer asks to show notifications; downloads still run in the background.

### Fixed

- **Grimmory books whose files have a space or a quote in their names (such as "Betrayer's Bane") can be downloaded and read.** The file names were encoded twice, so the server answered "400" for them.
- **The Grimmory library no longer crashes when the server lists a book on two pages** (a "Key was already used" crash).

### Added

- **Download a whole Grimmory series at once.** A series screen has a "Download all" button that queues every book not yet on the device, shows how far it is, and becomes "Downloaded · Remove all". Books Kavern cannot read (such as AZW3) are left out and counted below the button. Kavita already had "Download all" in the series menu.

## v0.2.2

### Added

- **Sign in to Grimmory with single sign-on (OIDC).** In Settings > Server, enter the server address and tap "Sign in with single sign-on". The sign-in happens in your browser with your identity provider and brings you back to the app. The same button is offered when a saved sign-in has run out. The provider has to allow `grimmory://oauth2-callback` as a redirect address.
- **Kavita's History shows words read for books** when the server counts them: in each row and as a "Words" figure in the summary.

### Changed

- **Kavita's History and Continue reading show the cover of the book**, not of the series: the last book read that day in History, and the book you are in (or the next one) on Home.
- **Kavita's History calls the pages of an EPUB chapters**, as the reader does. Comics and PDFs keep pages, and the summary says pages whenever a comic is among the books.

### Fixed

- **Grimmory's History and reading sessions measure real progress.** A session was measured by which file of the book you were in, so reading a whole chapter could count as five pages. It is now measured by your place in the book, weighted by the size of each part and including how far you are within it, and the place where you opened the book is recorded too. Sessions already sent to the server cannot be corrected.

## v0.2.1

### Changed

- **Grimmory History** is rebuilt. It shows a year of reading as an activity grid, or one month as a calendar, with arrows to move between periods; tap a day to see only that day. Each book read on a day is one row headed by the time and pages read, with the stretch of the book it covered, your pace, and the single sessions a tap away. Pages are estimates from the share of the book read and its page count, and the row shows percentages when the server has no page count. A session the server holds twice is listed once.

### Fixed

- **Grimmory Home no longer waits for the server when it cannot be reached.** The books kept from the last visit are shown at once and refreshed when the server answers, instead of waiting out the 30 second timeout first. Being offline, or a server already known to be out of reach, skips the wait altogether, and a slow failure no longer makes the next screen wait all over again.
- **Reading offline no longer freezes**, in both Grimmory and Kavita. With the server out of reach, the reader opens a downloaded book at once instead of waiting out connection timeouts, and Grimmory's book page opens from the kept library right away.
- The reader's offline mark is now a small, faint cloud icon instead of a text pill.

### Under the hood

- The reader's offline-first rules (downloaded page first, short waits, progress kept on the device until the server has it) are one shared piece for Grimmory and Kavita, with tests. Grimmory's sync now checks the server's copy before sending, so it will not overwrite newer reading from another device.
- Downloads, history, statistics, browse filters and series pages no longer reach the network or database from screens; layering is checked by a test.

## v0.2.0

Kavern now works with Grimmory as well as Kavita. The two are kept apart: a Kavita server keeps every screen and feature it had, and a Grimmory server gets its own screens built around books.

### Added

- **Grimmory support.** In Settings > Server, choose Kavita or Grimmory and sign in. For Grimmory that is the server address and your username and password. It was tested with Grimmory 3.5.1.
  - **Home** has Continue reading, the books you have started, and recently added.
  - **Library** switches between Books and Series, searches as you type, filters by Reading, Unread or Finished and by library, and sorts by title, last read, date added or progress. A series has its own page with its books in order and a button that continues with the one you read last.
  - Every **book** has a page with its cover, description, progress, Resume or Start, download, and mark as read or unread.
  - Books are the top level here: there are no volumes or chapters, and progress is shown as a percentage instead of pages.
  - **EPUB** books open in the same reader as Kavita's, can be downloaded, and open from the downloaded copy with no connection. PDF, AZW3 and comics are not supported for Grimmory yet.
  - **Downloads** lists the books on the device.
- **Reading sessions for Grimmory.** What you read is kept with its real start and end times, and is sent to the server once ten minutes pass without reading, even if the app is closed or you were offline. So reading done on a train still lands on the day you did it, and a short break does not split a session in two. The new **History** page lists the sessions by day with how far you got.
- A **Sign in again** box appears if Grimmory stops accepting the saved sign-in, for example after about 30 days away or a changed password. Reading what is on the device carries on, and what you read in the meantime is sent once you sign in.
- **Settings > Server** is rebuilt around the choice of Kavita or Grimmory, with the fields and messages for each.

### Changed

- **A new History page.** It starts with a summary for the last 7 days, 30 days or everything loaded: time read, pages, books and your day streak, with a bar for each day. Below it, each day lists one row per book with its chapters, time and pages, instead of one card per visit. Visits that read nothing (a book opened and left) no longer show up, a session that went backwards no longer shows negative pages, and "Show earlier history" loads more. Older Kavita servers that do not report reading time show days and chapters only.

- Reading progress is sent to the server far less often, so History is no longer filled with one-second visits:
  - Opening a book and leaving it without reading sends nothing.
  - A new chapter is sent at once. Turning pages in a comic or PDF, or moving within a chapter, is sent after 20 seconds without a change, and at most every 2 minutes while you keep reading.
  - Whatever is waiting is sent when you leave the book or put the app in the background.
- Reading done while the server cannot be reached is now sent reliably when it can:
  - The send is queued even with no connection, so Android does it by itself once one is back, even if the app was closed. The same goes for a server on your home network that a phone on mobile data cannot reach.
  - It is tried again as soon as the server answers, when the network changes and when you open the app, and otherwise every 10, 20, 30 minutes and so on, instead of waiting up to five hours.
  - A position the server already has is no longer sent again, and one that was read elsewhere more recently is kept. Before, every stored position was sent again each time the app came to the front, which added empty reading events to History.
  - Syncing a chapter takes one request, or two when something has to be sent, instead of three or four.

- The "Top and bottom margins" reader setting now goes below 0, down to -12 dp. Below 0 the text runs under the top and bottom bars while they are shown, which fits more lines on a page; hide the bars with a tap in the middle to see all of it. The default is still 0, so pages look as before until you change it.

### Fixed

- Reading offline in Kavita no longer shows "Reader" as the title: the series name is used. The "Reading offline" notice also sits below the top bar now, instead of covering the chapter line.
- The app could keep believing it was online after the connection dropped, so the cloud icon and the "reading offline" notice lagged behind. A lost connection is now noticed at once, and a single dropped answer from the server no longer marks it unreachable.

### Security

- **Your Grimmory password is not kept.** It is used once to sign in. After that the app keeps only a pair of tokens, in encrypted storage, apart from the saved connection: a short one for requests, and a long one that gets a new pair when it runs out.
- A refused login is not retried over and over. Grimmory locks a user name for 15 minutes after five failed attempts, which would also have shut you out of its own web page.
- Your login and tokens are never sent to where a redirect points, and a redirect to another address or to plain HTTP is refused.
- Pictures and book pages can only reach a book's cover and its files with your login, not the rest of the server's API.

## v0.1.2

### Added

- A "Top and bottom margins" reader setting (Reader settings > Text, and Settings > Reader) that adds space above and below the text on every page. It goes from 0 to 64 dp in steps of 4 and starts at 0, so pages look as before until you change it. The existing "Padding" setting is now called "Side margins".

### Changed

- The reader settings are redesigned: a Close button, labelled Text, Theme and Paging tabs, clearer plus and minus buttons with a steady value between them, and a highlighted choice for text alignment. Long settings scroll inside the panel so the book stays visible above it.
- Closing the reader settings is no longer easy to get wrong. Tapping outside the panel closes it without turning the page, the Back button closes it instead of leaving the book, and the page and volume keys do not turn pages while it is open.

## v0.1.1

### Fixed

- A series page no longer fails to open with "Required value 'id' missing at $.recommendations.ownedSeries" when the server sends a recommendation without an id (Kavita 0.9.1). Kavita+ extras that cannot be read are now skipped instead of blocking the page.

# Changelog

All notable changes to this project will be documented here.

## v0.1.0

First release of Kavern, a fork of [Inkita](https://github.com/dom-53/Inkita) for reading from your own Kavita server, with e-ink readers in mind. It has its own name, icon, package and application ID, so it installs alongside Inkita. Everything below is new since the fork.

### Added

- **E-reader mode**, a global setting in Settings > Appearance. It turns on by itself on e-ink devices (Onyx/Boox, Bigme, Meebook, Likebook, iReader, Dasung) and can be switched on anywhere. It makes the whole interface still and high contrast:
  - No animations: switches, chips and sheets change instantly, there are no press ripples or image fades, loading shows a still hourglass, and placeholders and the cloud icon no longer shimmer or pulse.
  - Structure comes from thin outlines instead of gray fills, selected items turn solid black with white text, and shadows are off.
  - Long lists (Home, Library, Downloads, series page) get two buttons that jump one screen up or down, and the hardware page-up and page-down keys do the same.
- **Page-by-page EPUB reading** (Reader settings, or Settings > Reader). Each book page is split into screen-sized pages that you turn by tapping the screen edges or swiping, like an e-reader. On by default for new installs.
- Hardware page buttons turn pages in the reader, and a "Volume keys turn pages" setting adds the volume keys, and "Reverse the volume keys" swaps which one goes forward.
- Word lookup (Define) for selected text in the EPUB reader.
- Table of contents button in the EPUB reader, including positions inside a page.
- "Keep screen on" reader setting.
- Reading progress bars on series covers, and progress bars that stay readable on grayscale screens.
- Search in Library > Series as you type.
- Screen reader support in the reader: comic and PDF pages are announced as "Page N of M", and the EPUB reader offers next and previous page actions.
- A new lantern app icon, used in the app, the About screen and the README.

### Changed

- **Redesigned Home, Library, Downloads and the series page.**
  - Home has a Continue reading card with a progress bar and a Resume button, and shelves for in progress, want to read and recently added.
  - Library has a rounded search field with a filter button that shows how many filters are on, tidier cover tiles, round portraits for people, loading placeholders, and clear empty and offline states with Retry.
  - Downloads shows one row per book with its cover, size and age instead of one row per chapter, an "In progress" section with pause, cancel and retry, and a confirmation before removing. A chapter list is available for series with several chapters.
  - The series page has a larger cover, short fact chips (status, publication, year, time to read, length), a prominent Continue or Start reading button, and labelled Want to read, Collections, Open in browser and Share tiles. Placeholders such as "Release year: 0" are no longer shown.
- Light mode is easier on the eyes: the page is a soft gray, cards stay brighter so they stand out, and outlines are a little stronger. Dark mode is unchanged.
- The Library > Series list is cached for offline use by default, and Library tabs show a short "you are offline" message instead of a raw network error.
- Android Auto Backup is off, so the server address and settings are no longer copied to Google backups.
- Release builds keep line numbers in crash traces so reports can be read.
- The in-app updater and the permission to install other apps were removed, and the Czech translation was dropped (English, Korean and Simplified Chinese remain).

### Fixed

- The series page no longer calls a one-chapter book "Unread" while you are partway through it; it shows In progress.
- A new install no longer opens with an "Important update" dialog full of Inkita's pre-fork notes.
- EPUB reader: your Reader settings (alignment, font size, line height, font) apply to body text again; a book's own stylesheet was overriding them. Titles keep their centering and larger sizes, code keeps its monospace font, and the book's paragraph indents are kept.
- EPUB reader: books apply their own styles, fonts and images (Kavita's styles, embedded fonts and pictures were blocked or ignored before), paged reading no longer skips text or lets a finger drag the page, and code blocks wrap instead of running off the screen.
- The first hardware page-button press after touching the screen is no longer ignored.
- Comics (CBZ, CBR, image folders) are listed in Library > Series, including under the Comics chip. Only EPUB and PDF series were listed before.
- Library > Series keeps its search box, filter button and chips when a search matches nothing or loading fails, and a failed load shows a Retry button.
- Opening Kavern again from the launcher icon returns to the screen you left instead of starting a second copy on Home.
- Reading progress and downloads in the background failed to start in release builds, so progress made offline never synced. They run now.
- The reader's web view is freed when you leave a book, so opening and closing books repeatedly no longer piles them up.
- Download fixes:
  - Starting the same download twice no longer queues it twice.
  - Failed downloads wait 2s, 4s, 8s (up to a minute) between retries.
  - An EPUB page whose images cannot be fetched because of a network or server error is retried, instead of being saved without them.
  - Images in downloaded EPUBs load from servers reached over plain HTTP.
- Cached library lists are replaced in one step, so a failure partway no longer leaves a half-updated list.
- A request cancelled by leaving a screen is no longer shown as an error.
- The "Cache still fresh" notification is gone.
- Reading progress the server permanently rejects is dropped instead of being retried forever; login failures keep it for a later retry.

### Security and privacy

- The Kavita API key is no longer sent to another host if the server redirects a request there.
- Log messages and stack traces are scrubbed of API keys and server addresses before they reach logcat, not only the log files.

---

# Before the fork: Inkita

The entries below are Inkita's own history, kept for reference. Links point to the Inkita repository.

## Inkita, unreleased at the time of the fork

### Fixed

- Fix a database migration that could prevent Inkita from opening after an upgrade from older versions such as v0.2.0-beta.2.
- Preserve newer local reading progress when an older synchronization finishes.
- Restart the download queue when resuming or retrying a job. Recover interrupted downloads and keep pause or cancel actions in effect when an in-flight request finishes.
- Remove files from unfinished downloads when an in-flight job is paused or canceled.
- Keep cached library data, downloads, and pending reading progress separate for each Kavita server and account.
- Keep cached collections and collection prefetch settings separate for each Kavita profile.
- Require an explicitly entered API key when changing the Kavita server address.
- Retry reading progress uploads after temporary errors. Keep rejected entries locally so other chapters can sync.
- Preserve downloaded files and database paths if changing the download location fails. Keep pre-existing files in the destination folder.
- Delete the file when removing a downloaded item, while preserving files still referenced by another item.
- Use a shared update check at startup and in About settings. Compare numbered prereleases correctly, including beta.9 and beta.10.
- Restrict EPUB WebView access to book resources and block scripts embedded in books. Previously downloaded books can still be read offline.
- Restore EPUB links to footnotes and other anchors on the current page.
- Make Reader settings scrollable and restore font selection ([#69](https://github.com/dom-53/Inkita/issues/69)).

## v0.3.2-beta.1

If you're updating from v0.3.2-beta or older, use your browser to download the APK from [GitHub Releases](https://github.com/dom-53/Inkita/releases). Then open the downloaded file to install it.

### Fixed
- Updates: Open the Android installer after downloading an update and save the APK in Downloads on Android 10 and newer.

## v0.3.2-beta

### Added
- Reader: Pinch to zoom and drag to pan in comics and Webtoon mode. Double-tap to reset zoom ([#36](https://github.com/dom-53/Inkita/issues/36)).
- Settings: Added Simplified Chinese (translated by bjb and Steve42810) and Korean (translated by Daydreamrabbit90 and hastiness9565).
- Settings: Added a Download Location option for choosing a custom downloads folder through the Android folder picker.
- Reader: Added OpenDyslexic as a selectable reader font.
- Reader: Image reader now preloads adjacent pages and reveals the previous/next page while dragging horizontally.
- Cache: Large series details can now be cached and opened offline after loading them online.
- Settings: Import a private HTTPS CA certificate for the configured Kavita server ([#50](https://github.com/dom-53/Inkita/issues/50)).

### Changed
- Reader: Image reader page turns now follow the drag position and complete in the swipe direction.

### Fixed
- Updates: Show a notification when a newer Inkita version is available at startup.
- Reader: Open PDF reader settings and change the swipe direction while reading online or offline ([#42](https://github.com/dom-53/Inkita/issues/42)).
- Library: Keep cached Home sections when Kavita returns an invalid response and offer a retry ([#41](https://github.com/dom-53/Inkita/issues/41)).
- Reader: Removed the touch highlight animation from image pages while tapping or swiping.
- Reader: Removed the conflicting image reader transition that could snap back and then swipe again after a drag turn.
- Reader: Avoided the loading flash when turning to an already preloaded adjacent image page.
- Cache: Fixed a crash when opening a series with an oversized cached detail ([#34](https://github.com/dom-53/Inkita/issues/34)).
- Reader: Open PDFs online when Kavita can serve the file through its download endpoint ([#52](https://github.com/dom-53/Inkita/issues/52)).
- Reader: Read comic pages from the chapter archive if Kavita's page endpoint fails. Show a retry action if the page remains unavailable ([#26](https://github.com/dom-53/Inkita/issues/26)).
- Reader: Open the last valid comic page when resuming a completed chapter.
- Library: Fix a crash when Kavita returns library settings without the legacy `folderWatching` field.
- Settings: Verify the Kavita connection before saving and display readable errors in dark mode ([#47](https://github.com/dom-53/Inkita/issues/47)).

## v0.3.1-beta

### Added
- Downloads V2: Added default Download API strategy for series/volume/chapter archives.
- Downloads V2: Added fallback DownloadApiStrategyV2 for unsupported formats.
- Downloads V2: Normalized on-disk layout for series/volumes/chapters/specials to avoid duplicated files.
- Downloads V2: Added image/archive chapter downloads that store CBZ files.
- Downloads V2: PDF download requests now enqueue and appear in the Download Queue.
- Downloads V2: Centralized download state resolution for series/volume/chapter badges.
- Downloads V2: Download queue entries now show series/volume/chapter labels when available.
- Library/Browse: Download status badges now appear on series covers (complete/partial).
- Settings: Toggle to show/hide download status badges in Download settings.
- Settings: Added download stats dialog to Download settings.
- Series Detail V2: Menu now shows a tree view of downloaded files/structure.
- Reader: Offline Image/Archive reading now loads pages from downloaded CBZ files.
- Reader: Added basic Image/Archive reader (image pages + swipe navigation).
- Reader: Image reader now supports selectable reading modes (LTR/RTL/Vertical).
- Reader: PDF opened for reading no longer persists on disk unless downloaded; temp files are cleaned on exit/startup (with verbose logs).
- Series Detail V2: Chapters list now supports swipe read/unread and download.
- Series Detail V2: Tapping a genre or tag opens Browse with the filter pre-applied.
- Series Detail V2: Clicking a collection opens Library V2 collections with that collection selected.

### Changed
- Downloads V2: Downloaded PDF items now open with the correct MIME type.
- Downloads V2: Queue/Completed rows now wrap titles cleanly instead of truncating them.
- Reader: Split EpubReaderViewModel and PdfReaderViewModel into separate files.
- Reader: Page navigation now jumps across chapters at the edges (next/previous).
- Reader: Next Chapter now prompts to mark the current chapter as read when leaving early.
- Reader: Image/Archive format routing now preserves format id in navigation.
- UI: Rounded corners aligned across Library V2, Series Detail V2, and Volume Detail V2 covers.
- Series Detail: Removed legacy Series Detail screen/viewmodel implementation.
- Downloads: Removed legacy (v1) download manager/worker/DB tables in favor of V2.
- Library: Removed legacy Library screen/viewmodel and legacy cache APIs; Browse now uses V2 cache lists.

### Fixed
- Cache: Series Detail V2 caching now defaults to enabled to prevent offline cache misses.
- History: Reading history list no longer crashes due to duplicate LazyColumn keys.
- Navigation: Bottom bar now remains visible when opening Library/Browse with query params (collections/tags/genres).

## v0.3.1-beta

### Added
- Downloads V2: Added default Download API strategy for series/volume/chapter archives.
- Downloads V2: Added fallback DownloadApiStrategyV2 for unsupported formats.
- Downloads V2: Normalized on-disk layout for series/volumes/chapters/specials to avoid duplicated files.
- Downloads V2: Added image/archive chapter downloads that store CBZ files.
- Downloads V2: PDF download requests now enqueue and appear in the Download Queue.
- Downloads V2: Centralized download state resolution for series/volume/chapter badges.
- Downloads V2: Download queue entries now show series/volume/chapter labels when available.
- Library/Browse: Download status badges now appear on series covers (complete/partial).
- Settings: Toggle to show/hide download status badges in Download settings.
- Settings: Added download stats dialog to Download settings.
- Series Detail V2: Menu now shows a tree view of downloaded files/structure.
- Reader: Offline Image/Archive reading now loads pages from downloaded CBZ files.
- Reader: Added basic Image/Archive reader (image pages + swipe navigation).
- Reader: Image reader now supports selectable reading modes (LTR/RTL/Vertical).
- Reader: PDF opened for reading no longer persists on disk unless downloaded; temp files are cleaned on exit/startup (with verbose logs).
- Series Detail V2: Chapters list now supports swipe read/unread and download.
- Series Detail V2: Tapping a genre or tag opens Browse with the filter pre-applied.
- Series Detail V2: Clicking a collection opens Library V2 collections with that collection selected.

### Changed
- Downloads V2: Downloaded PDF items now open with the correct MIME type.
- Downloads V2: Queue/Completed rows now wrap titles cleanly instead of truncating them.
- Reader: Split EpubReaderViewModel and PdfReaderViewModel into separate files.
- Reader: Page navigation now jumps across chapters at the edges (next/previous).
- Reader: Next Chapter now prompts to mark the current chapter as read when leaving early.
- Reader: Image/Archive format routing now preserves format id in navigation.
- UI: Rounded corners aligned across Library V2, Series Detail V2, and Volume Detail V2 covers.
- Series Detail: Removed legacy Series Detail screen/viewmodel implementation.
- Downloads: Removed legacy (v1) download manager/worker/DB tables in favor of V2.
- Library: Removed legacy Library screen/viewmodel and legacy cache APIs; Browse now uses V2 cache lists.

### Fixed
- Cache: Series Detail V2 caching now defaults to enabled to prevent offline cache misses.
- History: Reading history list no longer crashes due to duplicate LazyColumn keys.
- Navigation: Bottom bar now remains visible when opening Library/Browse with query params (collections/tags/genres).

## v0.3.0-beta

### Added
- Library V2: Added a new navigation entry and sliding menu with sections (Home, Want To Read, Collections, Reading Lists, Browse People, libraries list) plus data loading from Kavita endpoints with pagination where applicable.
- Series Detail V2: New screen with summary expand/collapse, chips, metadata layout, action row (collections/want-to-read/web/share), and tabs for Books/Chapters/Specials/Related/Recommendations/Reviews.
- Volume Detail V2: Dedicated screen with volume metadata, summary expand/collapse, and chapters list; supports deep link from series detail volumes.
- Reader: Continue reading button now routes into the correct reader using progress data; volume/series continue labels reflect progress and volume/chapter info.
- UI: Progress overlays on volume/chapters (triangle for unread, progress bar for in-progress).
- Downloads V2: Per-volume and per-chapter download actions, download queue screen wiring, and download state icons for volumes/chapters/pages.
- Downloads V2: Page list supports swipe-to-download/remove with haptic feedback and adjustable swipe distance.
- Downloads V2: Download queue screen redesigned with cards, status chips, progress bars, and empty states.
- Reader: Prefer offline pages now loads downloaded HTML when available and shows an “Offline data” overlay flag.
- Series Detail V2: Specials now open into per-page lists (like Volume Detail) with download/reader actions and long-press download dialog.
- Settings: Added Kavita Images API key field for collection/person cover endpoints.
- Series Detail V2: Added menu actions to mark series read/unread.
- Series Detail V2: Volume long-press actions now include mark volume read/unread.
- Volume Detail V2: Chapter long-press actions now include mark read/unread (progress update).
- Volume Detail V2: Swipe right on a page updates progress (read/unread); swipe left still downloads/removes.
- Volume Detail V2 / Specials: Page titles now pull from EPUB TOC (getBookChapters) instead of generic labels.
- UI: Important update modal now shows once per versionCode.

### Changed
- DTOs: Completed several Kavita DTOs (SeriesMetadataDto, PersonDto, GenreTagDto, VolumeDto, and related detail DTOs) for Detail V2 data aggregation.
- Detail data: Added InkitaDetailV2 aggregator and wiring to fetch full series detail payloads and related data.
- Reader: Remaining time in the overlay updates on page/chapter changes and is rounded to one decimal.
- Downloads V2: Download worker now respects max concurrent downloads and automatic retries/max retry attempts from settings.
- Downloads V2: Download-all now includes volumes, chapters, specials, and storyline chapters.
- Settings: Prefetch switches in Advanced are temporarily disabled until the new prefetch pipeline is implemented.
- Logging: Added verbose logs for Library V2 cache decisions, Series/Volume Detail V2 flows, and Download V2 enqueue/worker events.
- Downloads: Download settings now use dedicated metered/low-battery preferences; download workers respect those constraints.
- Cache: "Cache stale after" now supports minutes or hours with a 15-minute default.
- Network: Increased global HTTP timeouts to 30 seconds.

### Fixed
- Detail V2: Progress and continue point refresh after returning from the reader to avoid stale data.
- Volume detail: Prevent volume name from being overwritten by API responses that return only the numeric label.
- Reader: Remaining time refreshes on page changes.
- Downloads V2: Deduplicate page downloads and avoid re-queuing already downloaded pages.
- Downloads V2: Queue processing continues beyond the first batch of pending jobs.
- Reader: Offline overlays now show page/title data derived from downloaded files when online data is unavailable.
- Reader: Progress sync now respects Kavita timestamps without timezone and avoids overwriting newer server progress.
- Downloads V2: Clearing downloaded pages now removes items from the Downloaded tab.
- Browse: Thumbnail shimmer stays active per-item until the image finishes loading.

## v0.2.0-beta.2

### Added
- Localization: Declared supported locales (EN, CS) via `locale-config` and AppCompat auto locale storage so per-app language works from system settings and the in-app picker.
- Logging: Added rotating on-device log files with export/save/clear controls, a verbose logging toggle, sanitization of hosts/IPs/API keys, config snapshot in exported zips, and automatic pruning (12 days, 5 files).
- Browse: Added shimmer placeholders for grid tiles and thumbnails while covers load.
- Settings: Added “Max thumbnails in parallel” in Advanced to limit concurrent thumbnail downloads.
- Settings: Added option to disable thumbnails in Browse for text-only results.

### Changed
- UI: Switched theme base to `Theme.AppCompat.DayNight.NoActionBar` (required for per-app language support with Compose).
- Localization: Language picker now applies the chosen locale through `AppCompatDelegate` and aligns with the system “App language” setting; Czech strings completed and cleaned up.
- Browse: Progressive grid loading with placeholders sized to the browse page size; images load on-demand through Coil.
- Browse: Enabled Coil memory/disk cache for thumbnails to reduce re-downloads when returning or scrolling.
- Network: Custom Coil `ImageLoader` now respects the max-parallel thumbnails setting via OkHttp dispatcher limits.
- Browse: Guarded paging requests to avoid duplicate page loads during fast scrolling.
- Browse: Search field now includes a clear (X) button that resets the query and reloads results.
- Browse: Fresh cache no longer blocks loading additional pages; pagination continues beyond the first cached page.
- Reader: Refactored to use a shared BaseReader interface with separate EPUB/PDF renderers.
- Reader: Split into BaseReaderScreen with dedicated EPUB/PDF screens for easier per-format customization.
- Reader: Added domain BaseReader + EPUB/PDF reader implementations and per-format ViewModels.

## v0.2.0-beta.1

### Added
- Auth/config: Kavita settings now accept only server URL + API key (username/password/login removed). API key is stored in encrypted prefs; UI masks saved keys and requires re-entry to change.
- Auth/config: Toggle to choose HTTPS/HTTP (default HTTPS). HTTP use prompts a confirmation dialog; cleartext traffic enabled for HTTP servers. Sign-out button clears server/API key.
- Network: All Kavita API calls use `x-api-key` header (Bearer/JWT flow removed). Download manager and page worker send the API key on requests/assets.
- About: Added links to Kavita website and Kavita Discord.
- Settings: Downloads screen is scrollable to fit on smaller displays.
- Updates/notifications: Startup update checker now shows a progress notification and, if a newer build exists, a tap-to-download notification. First app start prompts once to enable notifications; choice is remembered.

### Changed
- Auth: Removed login/refresh endpoints, `AuthManager`, and token/refresh storage. `KavitaApiFactory` injects `x-api-key` instead of Bearer.
- Storage: `AppConfig`/`AppPreferences` now store only server URL, API key, and userId; legacy token fields migrated/cleared.
- Downloads: WorkManager requests no longer use expedited mode (fix crash with battery constraints).
- Settings: Server input takes host only (scheme via HTTPS/HTTP toggle).

## v0.1.0-beta.3

### Added
- Reader: In-app PDF viewer (PdfRenderer) with progress sync; PDFs are downloaded directly via API.

## v0.1.0-beta.1

### Added
- Reader: Offline-first page loading, with "Prefer offline pages" toggle and offline indicator banner.
- Reader: Offline progress cache with timestamp; syncs newer progress between local and server when online.
- Reader: Background ProgressSyncWorker + service locator to sync local progress whenever network is available (enqueued on app start/resume and after saving progress).
- Downloads: Download manager + queue (pause/resume/retry/cancel), concurrency limit, settings for metered/low-battery, Downloaded tab, download actions in series detail menu.
- Downloads: Clear downloaded pages per type; queue cleanup for canceled tasks; show downloaded state for volumes/chapters.
- Settings: Download settings screen; button to open download queue from series detail.
- Downloads: Files now save exclusively to the app sandbox (`Android/data/.../Inkita/downloads/...`) instead of the public Downloads directory.
- Downloads: Configurable automatic retries with max attempt limit; clearing downloads/cache now runs off the main thread to keep UI responsive.
- Core: Unified AppNotificationManager wrapper with shared channels (Downloads/Prefetch/Sync/General), permission-aware progress/info helpers, and foreground notification builder for workers/services.
- Downloads: “Delete after reading” setting added (per-page sliding window and volume completion) with configurable depth; reader now deletes older downloaded pages as you advance.
- Startup: Centralized initialization via `StartupManager`, building shared prefs/DB/cache/repositories/auth and enqueuing progress sync; `MainActivity` now boots through it and passes components to `InkitaApp`.
- Auth: Refresh-token endpoint wired through `AuthManager`; tokens are refreshed and saved automatically via a shared helper in `AppPreferences`.
- Network: Shared `NetworkMonitor` with debounced connectivity status (wifi/cellular/ethernet), offline mode flag, and WorkManager constraint helper for UI/workers.
- Settings: Offline mode toggle to force the app to stay offline (network work skipped even if connectivity exists).
- Series detail: Specials tab shows extra/special volumes from the series detail API and caches their IDs for offline display.

### Changed
- Reader: Prevent navigation to next/prev page when offline and page not downloaded; swap download/read icons.
- Reader: Allow next-page navigation when page count is unknown (offline) instead of snapping back to first page.
- Cache: Remove broken downloaded entries when files are missing; revalidate on read.
- Downloads/Prefetch: Foreground notifications now built through the shared manager and respect POST_NOTIFICATIONS permission; small foreground text tweaks.
- Series detail: Volume cards reserve icon space (no shrink on long titles); removed expand arrows.
- Auth: Token handling now checks JWT expiry/early refresh, exposes `ensureValidToken` for 401 retries, and supports logout; network logging limited to debuggable + attached-debugger builds.
- Auth: Tokens/refresh/API key are now stored in EncryptedSharedPreferences with migration from plain DataStore; DataStore copies are cleared.
- Logging: Centralized `LoggingManager` with controllable debug/info and always-on (configurable) warn/error for consistent, safe logging across the app.

### Fixed
- Download queue cancel/clear handling; avoid duplicate page downloads; validate missing downloads on startup.
- Reader: Safe offline fallback when downloaded file is missing; timestamp comparison uses `lastModifiedUtcMillis`.
- Cache/download clearing from Advanced/Downloads/Detail menus no longer freezes the UI.
- Browse: after hitting offline error, the screen now retries and refreshes automatically once connectivity returns (via NetworkMonitor).

## v0.1.0-alpha.1

### Added
- Series detail: Refactored to MVVM (SeriesDetailViewModel) to keep the UI presentational and move data/actions to the ViewModel.
- Cache: CacheManager now handles caching (DB + thumbnails) with size display, stats export, and a confirmation dialog when clearing.
- Settings: New Advanced screen consolidates all cache settings (global/library/browse, TTL window, prefetch, clear cache, stats); General now only contains language selection.

- **Cache: Offline and metadata caching**
    - Cache series metadata (summary, writers, tags, publication status).
    - Cache pages and chapters for offline mode.
    - Offline fallback for Series Detail: instantly show cached content when offline.

- **Cache: Browse and collections caching**
    - Cache browse results (`cached_browse_refs` table + migration).
    - Cache collections in AppPreferences.

- **Cache: Thumbnail and cover handling**
    - Cache series thumbnails locally.
    - Validate cached cover images (detect corrupted/zero-byte files).
    - Re-download invalid covers.
    - Resize covers to max 512px before saving to reduce storage footprint.

- **Prefetching**
    - Prefetching moved to WorkManager (runs in background as a foreground worker).
    - Prefetch settings for:
        - In-progress series
        - Want-to-read series
        - Dynamic collections
        - Series details (volumes/chapters)
    - Allow selecting specific collections to prefetch.
    - Allow prefetch on metered networks and low battery.
    - Added notification permission request for prefetch progress.

- **UI / Settings**
    - Add clear cache functionality.
    - Clear cache dialog now supports per-type deletion (all / database / details / thumbnails).
    - Add cache statistics screen.
    - Add toast after clearing cache.
    - Display cache size in settings.
    - Add configurable cache refresh window (TTL, in minutes).

### Changed
- Centralized DTO→domain mapping in mapper files (libraries, reader entities, series volumes/TOC).
- Cache flow: Library/Browse/Detail now read/write through CacheManager, respecting TTL/refresh rules.
- Refactor caching logic into CacheManager and CacheManagerImpl.
- Move prefetch/caching code from LibraryViewModel into PrefetchWorker.
- Refactor launchPrefetchIfNeeded call.
- Reordered general settings and reorganized cache section.
- Refactor toggle button color scheme in Advanced settings.
- Load local thumbnails from new cache directory.
- Improved series detail loading state.

### Fixed
- Show cached series detail when offline (fallback without crash).
- Prevent bad continue states after marking read/unread.
- Various fixes in series detail loading and progress handling.

## v0.1.0-alpha

### Added
- Series detail: Swipe volumes/chapters to toggle read/unread.
- Series detail: Share button with link.
- Series detail: Continue reading uses Kavita continue-point.
- About screen with version, build time, GitHub, license.
- Browse filters persist across process death.
- Reader progress improvements.

### Changed
- Refactored series detail loading.
- Updated styling of swipe backgrounds and cards.
- README refreshed with logo and feature overview.

### Fixed
- Restored reading position handling on series detail.
- Prevented broken continue states after marking items read/unread.
