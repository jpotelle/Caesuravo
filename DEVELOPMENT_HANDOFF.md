# Caesuravo development handoff

## Start here

Use [main](https://github.com/jpotelle/Caesuravo/tree/main) for routine development. The owner approved direct development on main after the 1.0.0 candidate at b18f34c5. Check the branch, recent commits and working tree before editing. Preserve local changes. Keep this handoff current and push tested commits regularly, fast-forward only. Use temporary branches for substantial or experimental work. Tag stable releases after the owner approves them. Never publish APKs, personal books, credentials or machine-specific settings. Use PowerShell 7 on Windows.

The owner installed the signed build from main on the Pixel 9a and confirmed that a newly generated Abogen book starts in Bedtime Mode from the desired page. Keep compatibility with the first personal build **0.1.0 (1)**, source baseline `3cbe13d`, package `com.kt.caesuravo`. A physical Pixel 9a passed full-book 16 kbps Opus playback, Calibre OPDS, the reaction timer and automatic shutdown. Preserve that installation and library. The owner deferred interactive tests. Do not deploy, uninstall, clear data or restore over the owner's library.

## 1.0.2 (14) · Bedtime navigation

The owner confirmed the 1.0.1 layout on the phone and reported NEXT becoming unavailable after Previous. The player now uses the exact forward history entry when available, including the original reminder when starting with Previous after reopening. Reuse the queue for local jumps and seek directly for other sections. Debounce duplicates in the same direction while accepting immediate direction changes in Bedtime.

Three regression tests failed before the change, covering recorded and TTS section boundaries and immediate reversal. Afterward, all 286 feature/reader tests passed, including a fourth case for Previous on silent reopening. Debug assembly passed and the ARM64 manifest reports 1.0.2 (14). The exact phone sequence still needs confirmation during use.

## 1.0.1 (13) · Bedtime controls

The owner found the scrolling layout difficult to use with eyes closed. Keep two fixed rows above one large NEXT target. No book or chapter labels, time estimates or manual touch lock in Bedtime. The timeout still invalidates all input. MainActivity requests portrait across the app. Keep handling landscape for Android window modes that override orientation. The external text-selection dictionary overlay follows its host.

Debug assembly passed. The packaged ARM64 manifest confirms portrait and 1.0.1 (13). All 282 feature/reader tests passed, up from 280. Robolectric compared all six targets in five separately rendered playback states at 412 × 892 dp and at 200% text in 320 × 568 and 640 × 320 dp. Tests check label overflow, no scrolling, center and lower taps, and at least 70% of portrait height for NEXT. Real-device rotation and eyes-closed use remain unverified.

## 1.0.0 (12) personal release candidate

One upgrade from 0.1.0 includes every milestone below. Test on the phone when the owner is ready. The candidate is untagged and unpublished. The database remains at schema 4 and the archive at format 3.

- All 933 Android JVM and Robolectric tests passed uncached across 20 modules. The increase from 921 is accounted for by two OPDS, two bridge lifecycle, four reader and four settings tests. App and baseline profile debug assembly passed.
- All 267 JavaScript tests passed, including four new chapter and search navigation cases.
- A separate restore test with a synthetic 1,292,830,509-byte narrated EPUB passed. It checks SHA-256 equality, per-book listening settings, the completed Bedtime group, and rejection of an incomplete archive before touching the live library.
- PowerShell 7 release assembly and Android release lint passed with a mock 1Password provider and a disposable test key. ARM64, x86-64 and universal APKs passed signature, package, version, architecture, alignment and checksum checks. The new -VerifyOnly mode passed after removing the key. It rejected a missing certificate pin, a wrong pin and an altered checksum list. The test packages were removed. No installation or publication.
- The Help and About links now open the user guide on main. Debug and release Android resource processing passed after this link change.
- In-app help now describes the listening and navigation controls, Calibre, and automatic backups.

## Consolidated milestones

| Version | Commit | Changes |
| --- | --- | --- |
| 0.9.0 (11) | [dcfda069](https://github.com/jpotelle/Caesuravo/commit/dcfda06966041ca847c6eab3403f1b88404f0f56) | Recognize extensionless EPUB spine links and distinguish chapters from search and quote locators. |
| 0.8.0 (10) | 185cb599 | Query backup folders when the backup screen opens. Check provider access off the UI thread and list metadata in one query. |
| 0.7.0 (9) | 713faa4c | Reject missing files before opening the backup destination. Preview checks required files and runs the restore validator on a private database copy. |
| 0.6.0 (8) | 4a755bdc | Previous and Next chapter in Contents. Retrace 20 visual jumps without changing furthest narration progress. Chapter controls tested at 320 dp with 200% text. |
| 0.5.0 (7) | ef59332e, 023e3606 | Discard stale Calibre results and remove URLs from error logs. Retire WebView requests and close the book archive on renderer loss. |

## Earlier checkpoints

- 0.3.0 (5) adds an optional charging constraint for scheduled backups. Verify the closed temporary archive against the SHA-256 of the bytes written before publication and retention. Sort both automatic filename prefixes by timestamp. Older copies are retained on verification failure. All 37 settings tests passed including a verified archive round trip, corruption and truncation checks.
- Calibre/OPDS supports manual refresh, EPUB-only and hide-in-library filters, explicit filtered pagination, cycle detection and retry of failed pages. Matching uses existing title and author heuristics. No automatic server scans. All 20 OPDS tests passed.
- Books now has Listened to and Last listened controls. Listening history is queried only while needed and unplayed books always sort last. All 249 library tests and the app debug build passed.
- 0.3.0 passed all 917 Android tests in 20 modules without test caching. Debug and baseline-profile APK builds passed. No device deployment.
- 0.3.0 checkpoint is dea4322. 0.4.0 (6) adds an opt-in Listening Desk under Settings → Library, keeping full dashboard preferences and access to active reading timers. Catalog imports return to Books. Passed 15 datastore, 250 library and 37 settings tests plus app debug assembly.
- The 0.4.0 scrolling Bedtime layout was superseded in 1.0.1. Read Aloud groups the five playback actions and wraps the adjustments. Tests at 320 dp width and 200% text exercised the five actions, timer state, Next, locking and the unlock prompt. The full uncached Android run passed all 921 tests in 20 modules and built both debug APK targets. No JavaScript changed.
- 0.4.0 code checkpoint d7fc2ec passed release lint and packaging with PowerShell 7, a mock credential provider and a disposable key. Verified signatures, ABIs, package, version, ZIP alignment and checksums on ARM64, x86-64 and universal APKs. Removed the test key and packages. No owner credentials, installations or releases.
- Earlier checkpoints are historical. Never downgrade or uninstall to test them on the owner’s phone.

## Compatibility and behavior carried forward from 0.1.1

Changes since 0.1.0 are summarized in [the release notes](docs/releases/UNRELEASED.md). The [requirements](PROJECT_REQUIREMENTS.md) section 20 defines current priorities. The four Copilot commits through `9f5be3c` have been reviewed and integrated.

- **Upgrades.** Schema 3 and archive format 3 are the compatibility floor. Room auto-migrates 3 to 4 for per-book settings. Restore migrates a staged database before replacing live files. Preserve all exported schemas. Every future schema change needs a tested migration. Keep an original 0.1.0 backup because 0.1.0 cannot read newer schema 4 backups.
- **Narration.** Recorded Ogg Opus first, Android TTS for missing coverage. Start from the displayed page in standard and Bedtime modes. Reopen Bedtime silently. Next repeats the last completed group. Reviewing earlier groups must not lower furthest progress. Keep the default 15-second reaction timeout. Normal volume keys are the default. Volume navigation is opt-in.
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

## Deferred feature review

The [Vayana feature review](docs/VAYANA_FEATURE_REVIEW.md) preserves the original 51 numbered options. Leave all items deferred until the owner selects specific IDs. The review does not change the release candidate or current requirements.

## Where to continue

The next phone update is 1.0.2 (14). Increment both version fields again for the following build. Preserve the original certificate. The [verification procedure](README.md#verify-a-copied-release) also works for APKs copied to another drive.

1. Phone testing remains deferred. The candidate remains untagged pending phone testing. Do not publish a release without the owner requesting it. When requested, back up the installed library, sign locally with the same key, verify the certificate and update in place using the ARM64 APK. Stop on a signature mismatch. Verify the existing library, reading positions and Bedtime reminder before a new listening session.
2. Defer nightly checks until the owner is ready. Prioritize calls, Bluetooth disconnection, screen lock, device restart, TalkBack, accidental controls and overnight battery use. Validate displayed-page Bedtime, a multi-paragraph replay after interruption, and the Reading Desk shortcut after browsing another title.
3. On that build, check chapter jumps during narration and Back to where you were. Verify NAS backup read-back with charging-only enabled, catalog filters with another edition of a known title, recovery after a failed page, and switching between Listening Desk and the full dashboard. Check large text and TalkBack with NEXT, Exit Bedtime and End session. Verify upright portrait with auto-rotate enabled and check that center and lower taps advance with eyes closed. Real NAS behavior and physical accessibility testing are outstanding.
4. Use `feature/reader` for playback and dictionary work, `reader/engine-web` for audio indexing and the browser bridge, `feature/library` for Reading Desk and `feature/settings/backup` for archives. Run scoped tests, then full tests at milestones. Record actual results here. If an operation is denied, report it and continue independent work. Avoid a repeat general audit.
5. Keep catalog traffic user-initiated. Keep PDF/OCR operational with minimal changes. Defer neural TTS, additional codecs including MP3, large-book optimization, new formats, E Ink tuning, Studio and Play publication. Abogen development is separate.
