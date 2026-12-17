# Caesuravo development handoff

## Start here

Use [caesuravo-dev](https://github.com/jpotelle/Caesuravo/tree/caesuravo-dev) for all new work. The two branches were consolidated at 5846fe57. The former caesuravo-next branch was removed. Check the branch, recent commits and working tree before editing. Preserve local changes. Keep this handoff current and push tested commits regularly to the development branch, fast-forward only. Never publish APKs, personal books, credentials or machine-specific settings. Use PowerShell 7 on Windows.

The owner uses **0.1.0 (1)**, source baseline `3cbe13d`, package `com.kt.caesuravo`. A physical Pixel 9a passed full-book 16 kbps Opus playback, Calibre OPDS, the reaction timer and automatic shutdown. Preserve that installation and library. The owner deferred interactive tests. Do not deploy, uninstall, clear data or restore over the owner's library.

## Active development

0.9.0 (11) recognizes extensionless EPUB spine links and separates chapter targets from search and quote locators. All 267 JavaScript tests passed.

0.8.0 (10) moves backup folder selection off the UI thread and queries the provider only when the backup screen needs its listing. All 41 settings tests passed, including missing metadata, large files, unusual document IDs, provider errors and partial results.

0.7.0 (9) checks the planned archive against the database and verifies the preview with the restore validator. All 38 settings tests passed, including schema 3 inspection, missing font and missing book failures, preserving an existing destination and restoring an audio book with its Bedtime reminder.

0.6.0 (8) at 4a755bdc adds EPUB chapter controls and a 20-position visual return history. Jumping stops stale playback and preserves narration checkpoints. All 280 reader tests and app debug assembly passed, including repeated links and both chapter buttons at 320 dp with 200% text.

0.5.0 (7) covers technical cleanup and reliability. Keep advancing while phone tests wait. No database or archive format change.

- Calibre requests now ignore superseded completions, clear paging state on navigation and keep URLs out of load and download warnings. All 22 OPDS tests passed, including delayed success and failure.

- Losing the renderer or closing the reader retires the bridge, unblocks pending calls and releases the ZIP handle. Reentrant completion and late replies are covered. All 925 Android tests in 20 modules ran uncached and passed. Debug app and baseline profile assembly passed.

## Earlier checkpoints

- 0.3.0 (5) adds an optional charging constraint for scheduled backups. Verify the closed temporary archive against the SHA-256 of the bytes written before publication and retention. Sort both automatic filename prefixes by timestamp. Older copies are retained on verification failure. All 37 settings tests passed including a verified archive round trip, corruption and truncation checks.
- Calibre/OPDS supports manual refresh, EPUB-only and hide-in-library filters, explicit filtered pagination, cycle detection and retry of failed pages. Matching uses existing title and author heuristics. No automatic server scans. All 20 OPDS tests passed.
- Books now has Listened to and Last listened controls. Listening history is queried only while needed and unplayed books always sort last. All 249 library tests and the app debug build passed.
- 0.3.0 passed all 917 Android tests in 20 modules without test caching. Debug and baseline-profile APK builds passed. No device deployment.
- 0.3.0 checkpoint is dea4322. 0.4.0 (6) adds an opt-in Listening Desk under Settings → Library, keeping full dashboard preferences and access to active reading timers. Catalog imports return to Books. Passed 15 datastore, 250 library and 37 settings tests plus app debug assembly.
- Bedtime now keeps the exit and unlock controls above a scrollable layout on narrow or large-text screens. Read Aloud groups the five playback actions and wraps the adjustments. Tests at 320 dp width and 200% text exercised the five actions, timer state, Next, locking and the unlock prompt. The full uncached Android run passed all 921 tests in 20 modules and built both debug APK targets. No JavaScript changed.
- 0.4.0 code checkpoint d7fc2ec passed release lint and packaging with PowerShell 7, a mock credential provider and a disposable key. Verified signatures, ABIs, package, version, ZIP alignment and checksums on ARM64, x86-64 and universal APKs. Removed the test key and packages. No owner credentials, installations or releases.
- Earlier checkpoints are historical. Never downgrade or uninstall to test them on the owner’s phone.

## 0.1.1 (2) candidate

Changes since 0.1.0 are summarized in [the release notes](docs/releases/UNRELEASED.md). The [requirements](PROJECT_REQUIREMENTS.md) section 20 defines current priorities. The four Copilot commits through `9f5be3c` have been reviewed and integrated.

- **Upgrades.** Schema 3 and archive format 3 are the compatibility floor. Room auto-migrates 3 to 4 for per-book settings. Restore migrates a staged database before replacing live files. Preserve all exported schemas. Every future schema change needs a tested migration. Keep an original 0.1.0 backup because 0.1.0 cannot read a 0.1.1 backup.
- **Narration.** Recorded Ogg Opus first, Android TTS for missing coverage. Start from the displayed page in standard and Bedtime modes. Reopen Bedtime silently. Next repeats the last completed group. Reviewing earlier groups must not lower furthest progress. Keep the default 15-second reaction timeout. Normal volume keys are the default. Touch lock and volume navigation are opt-in.
- **ChapterReview.** Speech skips only marked rows in ChapterReview v1 or the corresponding Abogen review layout. Keep them visible, searchable and in the contents. Unmarked missing prose or a clip targeting a silent row still triggers Android TTS. Verified 263 JavaScript tests and 306 Android reader unit tests, plus four generated sample books with the dedication enabled and disabled. Physical playback remains to be verified.
- **Reading and accessibility.** Per-book voice, pitch, rate and segment settings, offline voice previews, typed slider values, wrapping buttons, contrast regression checks and offline dictionary pronunciation, senses and examples. Opening a definition pauses the book. Help and the approved headphones-over-V icon are included.
- **Library.** Reading Desk uses listening history to reopen the last available unfinished title silently. Recorded time remaining reflects speed and skips waiting time. Use the current section alone when later linear overlay durations are missing or ambiguous. No extra chapter or audio loads.
- **Build.** Version properties live in `gradle.properties`. Use the [release procedure](README.md#release-signing) and `tools/release.ps1` with the existing 1Password entry and PKCS12 key on the owner's PC. External signing properties are also supported. Pin the existing signing certificate with `-ExpectedCertificate` for upgrades. Keep debug builds separate.

## Prior 0.1.1 verification

- The built-in Kotlin and Android DSL migration keeps all existing dependency versions. JUnit 4 modules use the explicit Kotlin JUnit adapter. The full Android run passed 909 tests across 20 modules without test-result caching. Adding three reader contract tests and rerunning the 32 web engine tests brings the total to 912, with no failures or skips. Debug app and baseline-profile APK builds passed. The debug build also stored the Gradle configuration cache. All 257 JavaScript tests passed. No device tests were run in this pass.
- The PowerShell 7 release check used a disposable key with both a mock 1Password provider and an external properties file. All three APK checksums matched for both runs. It verified package ID, version, ABIs, signer, release flags and 16 KiB ZIP alignment. The negative check rejected a different expected certificate. Removed the disposable key and signed test APKs. No personal release was signed or installed.
- Backup coverage includes schema 3, separate visual, current and furthest locators, rollback on settings failure, and a SHA-256 round trip of a synthetic 1,292,830,509-byte EPUB with Bedtime and per-book state. Use `CAESURAVO_TEST_EPUB` only if a different local fixture is needed.
- `reader/engine-web` tests share `src/test/resources/resumed-overlay.json` across live JavaScript and Kotlin. The fixture checks a resumed anchor, Previous context, a decorative separator, time estimates and furthest protection. ReaderBridgeContractTest checks direct calls and asynchronous requests against JavaScript exports, verifies annotated Android callbacks and follows supported local module imports. Run `npm test` from `reader/engine-web/tests` after JavaScript changes.
- Robolectric exercises notification actions across sessions, audio focus callbacks and headset disconnection during a transient interruption. Physical interruptions and audio routing still need the phone.

## Where to continue

1. Phone testing remains deferred. Test the consolidated build directly from 0.1.0. When requested, back up 0.1.0, sign locally with the same key, verify the certificate and update in place using the ARM64 APK. Stop on a signature mismatch. Verify the existing library, reading positions and Bedtime reminder before a new listening session.
2. Defer nightly checks until the owner is ready. Prioritize calls, Bluetooth disconnection, screen lock, device restart, TalkBack, accidental controls and overnight battery use. Validate displayed-page Bedtime, a multi-paragraph replay after interruption, and the Reading Desk shortcut after browsing another title.
3. On that build, verify NAS backup read-back with charging-only enabled, catalog filters with another edition of a known title, recovery after a failed page, and switching between Listening Desk and the full dashboard. Check large text and TalkBack with the lock, Next, Exit Bedtime and End session controls. Real NAS behavior and physical accessibility testing are outstanding.
4. Use `feature/reader` for playback and dictionary work, `reader/engine-web` for audio indexing and the browser bridge, `feature/library` for Reading Desk and `feature/settings/backup` for archives. Run scoped tests, then full tests at milestones. Record actual results here. If an operation is denied, report it and continue independent work. Avoid a repeat general audit.
5. Keep catalog traffic user-initiated. Keep PDF/OCR operational with minimal changes. Defer neural TTS, additional codecs including MP3, large-book optimization, new formats, E Ink tuning, Studio and Play publication. Abogen development is separate.
