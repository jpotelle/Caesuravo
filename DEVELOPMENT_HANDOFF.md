# Caesuravo development handoff

## Start here

Work on `caesuravo-dev` in `jpotelle/Caesuravo`. Continue the next open item below. Review the relevant source and current working tree before editing. Keep this file current in each tested commit. The owner explicitly requested regular commits and pushes to the development branch. Keep them fast-forward only. Never publish APKs, personal books, machine-specific configuration or credentials.

The working phone release is **0.1.0 (1)**, source baseline `3cbe13d`, package `com.kt.caesuravo`. The owner tested a full 16 kbps Opus EPUB, Calibre OPDS, playback and timeout shutdown on a physical Pixel 9a. Protect that installation. No phone or emulator steps that require the owner during this development pass. The real signing key stays on the owner's Windows PC. Use PowerShell 7 on Windows. Keep the signed app separate from debug deployments.

## Current milestone

0.1.1 (2) is in development. Schema 3 is the compatibility floor. Room migrates 3 to 4 by adding opt-in per-book listening settings. Backup format 3 stays unchanged. Restore migrates the staged copy before replacing live files. Never drop or overwrite historical schemas. Backups from the new version cannot be restored by 0.1.0.

- [x] Upgrade and restore protection. Passed 29 settings backup tests including a schema 3 fixture with independent visual, current and furthest locators.
- [x] Read Aloud supports opt-in per-book listening settings, reset to current defaults and an explicit displayed-page start. Passed BookListeningTest, NarrationStartTest and ReaderCustomizationsBackupTest including saved settings after a backup and cold reopen.
- [x] Bedtime touch lock and optional Volume Down for Next and Volume Up for Previous. Check the active dialog before mapping buttons. Normal volume is the default. Guard against delayed audio-focus events, return from media notifications and estimate remaining recorded section time using clip lengths and playback speed. Passed the reader unit suite and 255 JavaScript tests.
- [x] Added numeric keyboard entry on the slider controls and wrapped choices in Settings and the reader. Design system tests and app:assembleDebug passed.
- [x] Dictionary TTS uses a separate offline output for the selected word, individual senses and examples. Opening it pauses the book, with no automatic resumption. Passed 268 reader tests including stale events, offline voice choice and media commands during an external lookup.
- [x] Added an offline sample beside eligible voices in the Read Aloud menu. Samples are independent of book progress and require the exact selected voice.
- [x] Backup creation validates sizes and names before opening the output. Restore stages books and covers on the library volume, validates the staged database and moves the files into place. Preview checks free space. The archive limit stays at 20 GiB. Regression tests exercise restoration and rollback after a failed settings write.
- [x] Release automation: version lives in `gradle.properties` (`caesuravo.versionName`, `caesuravo.versionCode`; bump both for each signed build). `tools\release.ps1 -KeystoreProperties <path outside repo>` runs the unit suite (skip with `-SkipTests`), builds signed release APKs, verifies signatures, package and version, requires one signing certificate, and copies APKs plus SHA256SUMS to `%USERPROFILE%\CaesuravoReleases\<name> (<code>)`. It publishes nothing. Tested end to end with a disposable 2-day key in `%TEMP%` (deleted afterwards; `-SkipTests`): arm64, x86_64 and universal APKs, 0.1.1 (2), signature verified. The real key stays on the owner's PC.
- [x] Gradle daemon runs with `--enable-native-access=ALL-UNNAMED` (`gradle.properties`) so Java 25 native-access warnings no longer appear. The only warning I saw came from the Android SDK's own `apksigner`, which the repo cannot change.
- [x] User guide Read aloud section covers recorded narration, segments, reaction timeout, per-book settings, Bedtime Mode and dictionary speech (documentation only; diff inspected, no tests needed). Other-language guides (`USER_GUIDE.*.md`) were not updated.
- [x] Guards: `ColorContrastTest` (WCAG AA 4.5:1 for text, fill and accent roles in every theme; no palette change needed) and `SchemaCompatibilityPolicyTest` (schemas 3..current exist, none ahead of `DATABASE_VERSION`, no destructive-migration fallback in `src/main`).
- [x] Help screen tips cover recorded narration, per-book settings, Bedtime and the reaction timeout, dictionary speech, touch lock, volume buttons and typed slider values (`core/resources` strings).
- Investigated, deliberately skipped: book-wide remaining-time estimate (needs a whole-book audio index; only per-section minutes exist), backup management (last result, errors and retention already shown), `TECHNICAL_DEBT_ANALYSIS.md` items (heavy architecture work needing a design decision).

- [x] **Start Bedtime Mode from displayed page**: new Read aloud button (`ReadAloudStartMode.BEDTIME_VISIBLE` = bedtime + visible page, no stored reminder, so the new start becomes the Bedtime origin). Reader unit tests and `installDebug` pass. Not run on the emulator (it would change the library's narration state); owner should try: exit Bedtime, turn to a page, Read aloud > the new button.

## Roadmap (owner-approved; full text in PROJECT_REQUIREMENTS.md section 20)

1. Release and data integrity: done for 0.1.1 (above). Ongoing rule: every schema change gets a tested non-destructive migration.
2. Playback reliability: mostly automated coverage exists; remaining checks (calls, screen lock, Bluetooth, battery, restart) need the owner's phone.
3. Accessibility and interface: start-from-here, wrapping choices, numeric entry, optional volume buttons and touch lock done. Contrast verified by test. Open: TalkBack (owner).
4. Spoken dictionary: done.
5. Library and usability: per-book settings done; resume via Reading Desk. Open: remaining chapter/book listening-time estimates, backup management.
6. Technical cleanup, help text, artwork: icon done (owner-approved headphones-over-V mark replaces the circle in `caesuravo_app_mark`, `ic_launcher_monochrome`, `ic_caesuravo_mark`, `ic_caesuravo_app`; built, installed and checked in the emulator launcher). Open: any other branding art, technical debt.
Deferred indefinitely: neural TTS, more codecs, advanced PDF/OCR, more formats, E Ink tuning, Caesuravo Studio, Play publication. Narrated EPUBs stay under about 200 MB (16 kbps Opus), so ignore very-large-book work.

## Where to continue

1. Check `git status -sb` and the latest commits on `caesuravo-dev`. Preserve local changes. Review only the next relevant source and tests.
2. Use `feature/reader` for playback, Bedtime and dictionary work. Use `feature/settings/backup` for archive handling. Book preferences live in Room. The audio index and browser bridge are in `reader/engine-web`.
3. Keep this log concise. Record actual tests, remaining work and the next action with each push. Do not spend Copilot credits generating another general audit. If assisted permissions block a command, report the exact blocked operation and continue independent coding.

## Decisions

Keep EPUB and embedded Ogg Opus first. Android TTS covers missing recordings. Keep PDF and OCR operational with minimal changes. Preserve silent Bedtime reopen, Next replay of the last completed group, independent furthest progress and default 15-second reaction timeout. Keep the large Next button and normal volume keys by default. No MP3, Abogen changes, cloud synthesis or new hardware dependencies.

## Verification

The full uncached 0.1.1 development run passed 898 Android unit tests in 20 modules, 255 web reader tests and :app:assembleDebug. No skips. After the contrast, schema-policy and help-text changes, `testDebugUnitTest :app:assembleDebug` passed with 904 Android tests, 0 failures (JS tests unchanged, not re-run). The settings test used a synthetic 1,292,830,509-byte EPUB, compared SHA-256 after restore and checked the reminder and per-book preferences. A separate forced failure verified rollback. Set CAESURAVO_TEST_EPUB to an absolute local test path to exercise another fixture. Use disk-backed temporary storage for large tests.

Use Gradle tasks scoped to changes, then `testDebugUnitTest :app:assembleDebug` and the reader JavaScript suite at milestones. Record actual results and outstanding work here. Defer physical listening checks, battery measurements, screen lock, calls, Bluetooth, TalkBack and installation of the next signed build. Avoid uninstall, clearing data or restoring over the owner's library.
