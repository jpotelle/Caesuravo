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
- [ ] Verify full automated suites, update the local release script and release documentation. Check backup size limits, staging space and restoration of a large recorded book. The existing Reading Desk already provides the library continue action.

## Decisions

Keep EPUB and embedded Ogg Opus first. Android TTS covers missing recordings. Keep PDF and OCR operational with minimal changes. Preserve silent Bedtime reopen, Next replay of the last completed group, independent furthest progress and default 15-second reaction timeout. Keep the large Next button and normal volume keys by default. No MP3, Abogen changes, cloud synthesis or new hardware dependencies.

## Verification

Use Gradle tasks scoped to changes, then `testDebugUnitTest :app:assembleDebug` and the reader JavaScript suite at milestones. Record actual results and outstanding work here. Defer physical listening checks, battery measurements, screen lock, calls, Bluetooth, TalkBack and installation of the next signed build. Avoid uninstall, clearing data or restoring over the owner's library.
