<div align="center">
  <h1>Caesuravo</h1>

  <p><strong>Listen at your own pace.</strong></p>
  <p>An audio-first, local <a href="docs/USER_GUIDE.md#reading-epub-books">EPUB</a> and <a href="docs/USER_GUIDE.md#reading-pdf-books">PDF</a> reader for Android, built for regular screens and <a href="docs/USER_GUIDE.md#e-ink-and-accessibility">E‑Ink devices</a>.</p>

  <p>
    <a href="docs/USER_GUIDE.md#read-aloud"><strong>Listening guide</strong></a>
    ·
    <a href="https://github.com/jpotelle/Caesuravo"><strong>Caesuravo repository</strong></a>
    ·
    <a href="DEVELOPMENT_HANDOFF.md">Development status</a>
    ·
    <a href="docs/USER_GUIDE.md">User guide</a>
    ·
    <a href="docs/FEATURES.md">Feature documentation</a>
  </p>

  <p>
    <img alt="Android 8.0 and newer" src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white">
    <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-2.3-7F52FF?style=flat-square&logo=kotlin&logoColor=white">
    <img alt="Material 3" src="https://img.shields.io/badge/Material-3-6750A4?style=flat-square&logo=materialdesign&logoColor=white">
  </p>

</div>

**Application interface:** English only. Scanned-PDF OCR recognizes English only; book content, dictionaries, and narration retain their own languages.

## Listening in Caesuravo

Choose a DRM-free EPUB with embedded Ogg Opus narration or use Android speech. Decide how much to hear before each pause. Bedtime Mode remembers the last completed group and replays it when you reopen the book and press Next. A configurable timeout ends an unattended session. Books and listening progress stay on the device. No account is required.

For a simpler home screen, turn on [Listening Desk](docs/USER_GUIDE.md#listening-desk) in **Settings → Library**. Use **Listened to** and **Last listened** in Books to find earlier sessions.

## Highlights

- **[A real E‑Ink mode](docs/USER_GUIDE.md#e-ink-and-accessibility):** no animation, hardware page keys, paged app screens, timed clean refreshes and a monochrome or colour palette made for E‑Ink panels.
- **[Reading that becomes learning](docs/USER_GUIDE.md#dictionary-translation-and-vocabulary):** double-tap a word for offline definitions from dictionaries chosen by the book's language, with its meaning in your language too; keep the words you meant to look up, review them with spaced repetition and export them to Anki.
- **[Statistics that tell you something](docs/USER_GUIDE.md#statistics-and-goals):** how this week, month or year compares with the last, when you read, which books took your time, how much you listened, and on which device.
- **[Read aloud that follows the text](docs/USER_GUIDE.md#read-aloud):** sentence-by-sentence speech with the spoken words marked, natural pauses, per-book pronunciations, and listening that keeps counting with the screen off.
- **[Free books built in](docs/USER_GUIDE.md#adding-books):** download from Project Gutenberg or your OPDS catalogs (Calibre, Calibre-Web, Standard Ebooks), and enrich books with Goodreads details and quotes.

## Screenshots

<table>
  <tr>
    <td width="50%" align="center">
      <img src="docs/assets/screenshots/01-notes-and-highlights.png" alt="Book notes and highlights with filters, search, and community annotations" width="100%"><br>
      <sub><a href="docs/USER_GUIDE.md#highlights-notes-bookmarks-and-quotes"><strong>Highlights and notes</strong></a> — search, filter, edit, share, and distinguish personal annotations from community quotes.</sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/assets/screenshots/02-notes-library.png" alt="Notes library grouped by book" width="100%"><br>
      <sub><a href="docs/USER_GUIDE.md#notes-library"><strong>Notes library</strong></a> — browse annotations by book with chapter and note counts at a glance.</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" align="center">
      <img src="docs/assets/screenshots/03-book-library.png" alt="Caesuravo book library with Currently Reading card and cover grid" width="100%"><br>
      <sub><a href="docs/USER_GUIDE.md#managing-the-library"><strong>Library</strong></a> — continue reading, search and filter a cover-first collection.</sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/assets/screenshots/04-book-details.png" alt="Book details with Goodreads metadata, reading progress, and statistics" width="100%"><br>
      <sub><a href="docs/USER_GUIDE.md#book-details-and-reading-status"><strong>Book details</strong></a> — metadata, community quotes, personal rating, progress, and reading statistics in one place.</sub>
    </td>
  </tr>
</table>

## What makes it different

### [A real E‑Ink mode](docs/USER_GUIDE.md#e-ink-and-accessibility)

E‑Ink is a first-class display profile rather than a colour filter:

- Continuous motion is removed, including a static squiggly reading-progress line.
- Page-turn animation is disabled and the reader clock updates only on page turns.
- Choose **Monochrome** or **Color** under **Settings → Appearance → E-ink palette**, or during onboarding. Monochrome remains the default: covers use high-contrast greyscale and highlights become black shape-coded marks. Color preserves covers, illustrations, highlights and theme accents for color E-Ink panels.
- Both palettes retain E-Ink motion, paging and refresh behavior; color capability does not re-enable animation.
- Color E-Ink uses a dedicated high-contrast palette: neutral surfaces, black/white text, solid outlines and teal/blue/berry accents. Light and dark are supported; wallpaper colors and OLED surface variants are bypassed in this profile. Covers and reader page-theme choices remain intact. Digital contrast checks do not replace testing on the panel with its front light and refresh settings.
- Hardware page keys turn reader pages and page through long app screens.
- Library, Notes, Search, Settings, Shelves and Statistics gain screen-sized paging controls.
- Clean reader refreshes can run every chosen number of pages and at chapter/menu transitions.
- Typography controls include bolder text, alignment and hyphenation.

### [Reading that becomes learning](docs/USER_GUIDE.md#dictionary-translation-and-vocabulary)

- Double-tap a word for an offline definition. Caesuravo picks dictionaries by the book's language and can add the meaning in your language: install Open English WordNet, GCIDE (Webster's 1913), Olam English→Malayalam, any of FreeDict's 300+ bilingual dictionaries or your own StarDict file. Words still missing can be looked up on Wiktionary or Wikipedia with a tap.
- Only deliberate lookups of real dictionary words go to **Learn**; tap a word there to see its meaning, or remove it.
- Save looked-up words directly to a spaced-review deck.
- Discover unusual words from the current chapter with definitions.
- Export vocabulary to Anki-compatible CSV or readable Markdown.
- Review your own highlights with spaced intervals: **See soon**, **Got it**, or **Know it well**.
- Return after time away to a recap with a recent highlight and due vocabulary.

### [Read aloud that follows the book](docs/USER_GUIDE.md#read-aloud)

- Android text-to-speech reads sentence by sentence and advances through chapters.
- Spoken words or sentences are marked directly in the text.
- Start playback from a selected passage; tap anywhere in the reader to pause.
- Choose the installed TTS engine, voice, speed and pitch, and teach it how to say names and words in each book.
- Natural pauses between sentences, paragraphs and scenes; numbers, dates and Roman numerals are read the way they're meant.
- Listening keeps playing, and counts as reading time, with the screen off.
- Use a sleep timer, audio-focus handling, headset/Bluetooth controls, lock-screen controls and notification actions.

## Features

| Area | Highlights |
| --- | --- |
| [**Library**](docs/USER_GUIDE.md#managing-the-library) | EPUB/PDF import, folder scanning, Android **Open with**, duplicate detection, grid/list views, filters, sorting, Currently Reading, Read Next, shelves, series folders and Recently Deleted |
| [**Offline and physical books**](docs/USER_GUIDE.md#offline-physical-borrowed-and-other-books) | Track books without a local file, reading progress and timers, owned/borrowed status and return dates; optionally mirror the catalog shared by Home Library |
| [**Book details**](docs/USER_GUIDE.md#book-details-and-reading-status) | Editable metadata, series and tags, ratings, reading dates, time spent, custom covers, source-file replacement, file sharing and visual reading cards |
| [**Goodreads**](docs/USER_GUIDE.md#book-details-and-reading-status) | Preview and import series details, genres, description, cover, publication year, rating and popular quotes; browser fallback when direct fetching is blocked |
| [**Book discovery**](docs/USER_GUIDE.md#adding-books) | Browse and download from Project Gutenberg by topic or language, and connect OPDS catalogs including Calibre, Calibre-Web and Standard Ebooks |
| [**EPUB reader**](docs/USER_GUIDE.md#reading-epub-books) | Contents navigation, remembered position, per-book preferences, imported fonts, themes, margins, headers/footers, publisher styles, tap zones, volume keys, fullscreen and two-column landscape layout |
| [**PDF reader**](docs/USER_GUIDE.md#reading-pdf-books) | Page and outline navigation, fit/zoom controls, text selection, dictionary lookup, highlights, underlines, notes, bookmarks, copy and quote cards for text PDFs |
| [**Typography**](docs/USER_GUIDE.md#typography-and-page-appearance) | Font family and size, line height, custom fonts, alignment, hyphenation, bolder text and optional bionic reading |
| [**Annotations**](docs/USER_GUIDE.md#highlights-notes-bookmarks-and-quotes) | Highlights, underlines, bookmarks, notes, annotation tags, overlapping-highlight merge, footnote popups and direct navigation back to a passage |
| [**Notes and quotes**](docs/USER_GUIDE.md#notes-library) | Global and per-book Notes views, Kindle `My Clippings.txt` import, Markdown export, Goodreads quote import and shareable quote-card images |
| [**Dictionary and translation**](docs/USER_GUIDE.md#dictionary-translation-and-vocabulary) | Several offline dictionaries (WordNet, GCIDE, Olam English→Malayalam, FreeDict's 300+ bilingual dictionaries, StarDict import) chosen by the book's language, with meanings in your language; phrase search, Wiktionary/Wikipedia fallback, translation, saved vocabulary, Learn words with meanings, chapter words, spaced review, known-word tracking and Anki/Markdown export |
| [**Read aloud**](docs/USER_GUIDE.md#read-aloud) | Sentence-following Android TTS with chapter advance, selection start, natural pauses, per-book pronunciations, sleep timer, voice/speed/pitch controls, audio focus, headset/Bluetooth and notification controls; listening counts as reading time, even with the screen off |
| [**Search**](docs/USER_GUIDE.md#search) | Full-text search across book text, metadata, highlights, notes and chapter names; exact phrases in quotes, results scoped by book or shelf, prefix matching and recent searches |
| [**Statistics**](docs/USER_GUIDE.md#statistics-and-goals) | Week, month, year and all-time views compared with the previous period, bar or line charts, when you read (time of day, weekday, session length), most-read books, reading time per device, listened-versus-read time, streaks, daily/yearly goals, finished books, date-based activity, book-level reading history and storage used on the device |

| [**App shortcuts**](docs/USER_GUIDE.md#app-shortcuts) | Long-press shortcuts to Free books and Search, plus a dynamic shortcut to the book you were reading |
| [**Backup**](docs/USER_GUIDE.md#backup-and-restore) | Manual portable ZIP backup/restore and automatic backups to a selected folder with daily, weekly or 30-day schedules and retention controls |
| [**Diagnostics**](docs/USER_GUIDE.md#diagnostics-and-support) | Local crash and app issue history, environment details, sensitive-data sanitization, copy/share actions and a one-tap developer support path |
| [**Privacy and data**](docs/USER_GUIDE.md#privacy-and-online-services) | A Privacy & data screen showing where your data lives and what leaves the device; Data usage summarizes app Wi-Fi/mobile traffic |
| [**Languages**](docs/USER_GUIDE.md#settings) | English-only application interface; multilingual book content, dictionaries, OCR and narration remain supported |
| [**Appearance**](docs/USER_GUIDE.md#settings-and-languages) | Material 3, system/light/dark modes, true black, optional Material You colour, Standard/E‑Ink profiles, motion controls and adaptive phone/tablet navigation |

Caesuravo can also [track physical and borrowed books](docs/USER_GUIDE.md#offline-physical-borrowed-and-other-books) without a digital file, including progress, dates, ratings, notes and statistics.

## Install

Caesuravo supports **Android 8.0 (API 26) and newer**.

For a first-run walkthrough, see the [Quick start guide](docs/USER_GUIDE.md#quick-start).

Use a [locally signed release](#release-signing). Updating the existing app requires the original signing key. Back up the library first. If Android rejects the signature, stop and verify the key. Uninstalling removes the local library. Keep debug builds on a separate emulator.

## Current scope

- **Readable ebook formats:** [EPUB](docs/USER_GUIDE.md#reading-epub-books) and [PDF](docs/USER_GUIDE.md#reading-pdf-books). Run text recognition on scans to use text features. [Physical books](docs/USER_GUIDE.md#offline-physical-borrowed-and-other-books) can be tracked without a file.
- **Online access:** Core reading, notes, dictionary and statistics work locally. [Project Gutenberg](docs/USER_GUIDE.md#download-free-books-from-project-gutenberg), [OPDS](docs/USER_GUIDE.md#connect-an-opds-catalog), Goodreads enrichment, cover browsing, translation, Wiktionary/Wikipedia lookups and dictionary downloads require internet access when used; selected text is sent to an online provider only when you choose that action. See the [privacy and online-services guide](docs/USER_GUIDE.md#privacy-and-online-services).
- **E‑Ink refresh:** [Portable E‑Ink behavior](docs/USER_GUIDE.md#e-ink-display-profile) is implemented. Vendor-specific refresh modes such as Onyx/Boox SDK modes are not yet integrated.

## Build from source

### Requirements

- JDK 25 for Gradle and JDK 17 for compilation and tests
- Android SDK 37
- Git

Commit and push tested changes directly to `main`. Use temporary branches for substantial or experimental changes and version tags for stable releases. Build a debug APK with the included Gradle wrapper.

```bash
git clone --branch main https://github.com/jpotelle/Caesuravo.git
cd Caesuravo
./gradlew :app:assembleDebug
```

On Windows:

```powershell
.\gradlew.bat :app:assembleDebug
```

The debug APK is written under `app/build/outputs/apk/debug/`.

### Release signing

Use PowerShell 7 from the repository root. The default workflow uses the 1Password CLI, the existing PKCS12 key at `$HOME/.android/keystores/Caesuravo.p12` and alias `caesuravo`. Use `-PasswordReference` to select a different 1Password item. The optional `-ExpectedCertificate` parameter accepts the known signing certificate SHA-256 as 64 hexadecimal digits.

```powershell
pwsh.exe -NoProfile -File .\tools\release.ps1
```

For an existing external signing configuration, pass `-KeystoreProperties` with the path to the properties file containing `storeFile`, `storePassword`, `keyAlias`, `keyPassword` and optionally `storeType`. Keep all credentials and keys outside the repository.

Set both version properties in `gradle.properties` before a new release. The script runs the unit suite unless `-SkipTests` is specified. It checks all three APKs for the expected app, version, architecture, signature and 16 KiB ZIP alignment. It collects them with `SHA256SUMS.txt` under `$HOME/CaesuravoReleases`. Repeated builds get separate folders. Use the ARM64 APK for the Pixel 9a. Installation and publication are separate.

### Verify a copied release

From a checkout with the same version as the APKs, use PowerShell 7 with the Android SDK and Java available. Set `$certificate` to the SHA-256 fingerprint recorded independently from the original installation and `$folder` to the directory containing all three APKs and `SHA256SUMS.txt`. This check needs no keystore or 1Password access.

```powershell
pwsh.exe -NoProfile -File .\tools\release.ps1 -VerifyOnly $folder -ExpectedCertificate $certificate
```

The command verifies each APK signature, certificate, package name, version, release flags, architecture, ZIP alignment and checksum. It leaves the directory unchanged.

## Project structure

```text
app/                    Phone application shell and navigation

core/                   Database, settings, files, backup, diagnostics, Home Library integration and design system
feature/                Library, reader, discovery, notes, search, statistics, settings and onboarding
reader/engine-api/      Reader engine contract
reader/engine-web/      Foliate-based EPUB engine and WebView bridge
format/epub/            EPUB metadata and import support
format/pdf/             PDF metadata, rendering and text support
format/convert/         Shared document conversion support
dictionary/             Dictionary API, offline dictionaries (WordNet, GCIDE, Olam, FreeDict/StarDict) and online lookup
build-logic/            Shared Android and Kotlin build conventions
```

The app uses Kotlin, Jetpack Compose, Material 3, Room, DataStore, Hilt, WorkManager and a focused vendoring of Foliate's EPUB rendering stack.

## Documentation

- [Upstream project website (historical)](https://ranjithj.in/vayana/)
- [User guide and detailed feature help](docs/USER_GUIDE.md)
- [Documentation index](docs/README.md)
- [Feature behavior and invariants](docs/FEATURES.md)

- [Architecture and implementation decisions](docs/DECISIONS.md)
- [Database changelog](docs/DATABASE_CHANGELOG.md)

## Feedback

Use [GitHub Issues](https://github.com/jpotelle/Caesuravo/issues) for reproducible bugs and focused feature requests. When reporting reader problems, include the Android version, device model, display profile, and the [diagnostic export](docs/USER_GUIDE.md#diagnostics-and-support) where available.

## License

Copyright (C) 2026 Ranjith Jayadevan

Caesuravo is free software: you can redistribute it and/or modify it under the terms of the [GNU General Public License](LICENSE) as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.

Caesuravo is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the [LICENSE](LICENSE) file for details.

In short: you're free to use, study, modify and share Caesuravo. If you distribute a modified version, it must also be released under the GPL with its source code available.
