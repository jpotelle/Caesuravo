# Caesuravo 1.0.2 (14) · Unreleased

- During Bedtime playback, **NEXT** can immediately undo **Previous**, including across EPUB sections. It returns to the start of the group you left. A duplicate tap in the same direction is still ignored.

# Caesuravo 1.0.1 (13) · Unreleased

- On phones, Caesuravo requests portrait even when auto-rotate is enabled.
- Bedtime Mode has two fixed rows at the top. Tap the center or lower screen for **NEXT**. All controls fit without scrolling, including at large text sizes. Book details, time estimates and the manual touch lock are gone from this screen. The reaction timeout still ends the session.

# Caesuravo 1.0.0 (12) · Release candidate

This candidate includes all changes below. Back up the installed 0.1.0 library before an in-place upgrade. Use the original signing key and keep the original backup for recovery. Intermediate installs are unnecessary.

- In-app help covers Bedtime replay, chapter navigation, listening history, Calibre and backup recovery. The release script can recheck an existing APK set without requesting the signing key.

# Caesuravo 0.9.0 (11) · Unreleased

- Opening an EPUB chapter no longer searches the book for a filename when a link fails or lacks an HTML extension. Search matches ending in a filename and quote IDs containing a hash keep their original meaning.

# Caesuravo 0.8.0 (10) · Unreleased

- Opening unrelated settings no longer scans the backup folder. Backup listings request names, sizes and dates in one query. Checking a new folder leaves the interface responsive.

# Caesuravo 0.7.0 (9) · Unreleased

- Backup creation now catches missing local books and covers before opening the destination. Restore preview checks required files, fonts, database migration and references without extracting another copy of your books.

# Caesuravo 0.6.0 (8) · Unreleased

- Contents gains Previous chapter and Next chapter. You can retrace up to 20 jumps while a book is open. Selecting a chapter, page number, annotation or search result stops narration so the old passage cannot pull you back.

# Caesuravo 0.5.0 (7) · Unreleased

- Changing folders or repeating a Calibre search discards late results from the previous request. Large catalog pages are decoded and deduplicated off the main thread.

- If Android terminates the reader renderer, pending requests finish promptly and late replies are ignored.

# Caesuravo 0.4.0 · Unreleased

- **Settings → Library → Listening Desk** replaces the dashboard with large shortcuts to recent listening, newly added books, catalog browsing, search and settings. The full desk remains the default.
- Playback actions stay together. Screen readers can distinguish between returning to the regular reader and ending the session.

# Caesuravo 0.3.0 · Unreleased

- Filter Calibre and other OPDS catalogs by EPUB availability or hide likely library matches. Refresh after adding a book and retry a failed page without losing earlier results.
- Find books with listening history and sort by the last listening session, independent of visual browsing.
- Optionally schedule backups only while charging. Scheduled backups are read back and verified before older copies are removed.

# Caesuravo 0.1.1 (2) · Unreleased

Upgrading from 0.1.0 keeps the library and reading positions. Keep a backup from 0.1.0 before installing the update. Version 0.1.1 can restore the earlier backup, but 0.1.0 cannot open a backup created with the new database.

- **Reading Desk** can reopen the last unfinished book you listened to after browsing other titles. Opening it stays silent.
- **Read aloud** can save a book's voice, speed, pitch and segment length. Preview offline voices or start narration from the displayed page.
- **ChapterReview** passages marked silent stay visible. Read aloud skips them and keeps playing the embedded Opus recording when it covers all the spoken text.
- **Bedtime Mode** can start from the displayed page. Optionally use Volume Down for Next and Volume Up for Previous. By default the buttons still control volume.
- **Recorded narration** shows time left in the section and, when the book supplies the necessary durations, the whole book. Estimates reflect playback speed and exclude waiting time.
- **Dictionary** can speak a word, definition or example offline. Book playback stays paused until you resume it.
- **Accessibility** improvements include typed slider values and wrapping choices. The launcher icon now shows headphones over a V.

## Inherited development notes

- Library: a finished book read again later and now short of the end counts as Reading. It leaves the **Finished** filter and its Finished badge until you reach the end again, and appears under **Reading** and on the Desk; its finish date is kept, so it still counts in the year you finished it. A quick look back at a passage within an hour of finishing doesn't count.
- Year in books: **See your year** opens a full-screen share editor with six layouts, real book covers (or styled placeholders), only books finished that year, and no empty placeholder tiles; previews draw much faster.
- Today card: one set of margin sliders for all sides, plus a height control. Yearly reading card and Read next controls can be customised.
- Search: recognized PDF text is now included in library-wide Book contents search after recognition finishes. Results open the matching scan page; re-recognition and text removal invalidate the derived index.
- Bulk actions: Prepare offline queues durable book downloads with optional PDF recognition and a language-model choice. The queue shows waiting, working, ready and failed states, with cancel/retry. Recognition can resume saved pages; batch downloads and recognition are bounded to one book each to limit memory use.
- Privacy & data: view installed recognition-model sizes and recognized text by book, remove unused models or individual books’ derived text, and see OCR storage categories in Statistics. Active/queued models are protected. Clearing text stops related preparation/recognition and keeps the source book, highlights and reading position.
- Backups: imported font files, font selection and per-book pronunciation corrections are now included. Restore preview shows their counts. Older backups remain readable and keep existing device customizations; new backups require the updated app.
- Dictionaries: stop searching additional translation dictionaries once two distinct extra languages have been found, keeping the same preference order and fallback definitions.
- Text recognition: blank and page-number-only results no longer offer an empty Text view; empty-spine EPUBs generated by earlier versions are ignored.
- Reader: keeping the current position in a scanned book's Text view saves its printed PDF page. Scan-view progress stays unchanged.
- Reader: position prompt buttons always close the prompt, even before the printed page or text page map is available; a missing position skips only the save or jump.
- Text recognition: search reloads recognised text after words broken across lines are joined, including when the final page count stays the same. Concurrent downloads of the same language model use separate verified temporary files.
- Text recognition: abandoned model-download partial files older than 24 hours are removed when model storage opens; recent downloads and installed models are kept.
- Help: tips now cover the Statistics periods and chart switch, dictionaries in more languages, exact-phrase and scoped search, pronunciations, Data usage and Privacy & data, and correctly say a cover opens Book details and a double-tap opens the reader tools. In all nine app languages.
- Fix the Today card's Continue button picking another book when the one you're reading had been marked finished (by hand or a Goodreads import) and was then read again.
- Book details: Mark as reading takes a book marked finished before its end back to Reading, so its progress, time and finish-by plan show again.
- An EPUB or PDF counts as Reading only after 5 minutes of reading. Opening a book or leafing through its contents still saves your place, but no longer gives it a start date, a progress bar, a place in the Reading filter or the Continue cards; jumping to the last chapter no longer finishes it. Books already opened that way count as not started until read for 5 minutes.
- Quote cards open in a full-screen editor: a large live preview with Text (edit the quote; Serif, Sans or Mono for the quote and, separately, the book title; Light to Bold weight; italic; size, with Fit to card (on by default) shrinking a long quote until all of it shows; alignment), Layout (square, 4:5 portrait or 9:16 story, four layouts, space before the book details, an optional divider, backdrop opacity), Colors (the app's light or dark colours, or Paper, Sepia, Rose, Forest, Midnight and Ink) and Show tabs, and Share text / Share image always at the bottom. Add your own seal (a PNG, ideally a white shape on transparent) in Settings → Profile or the editor's Show tab: it sits at the top right of the card in the card's accent colour, with its own size slider and a crop screen (drag the frame, or Fit to shape to trim transparent margins). The editor remembers your last look across quotes and restarts. Images export at full resolution in the chosen shape.
- Book cards get the same full-screen editor: Text (per-image title, title font, weight, italic and size, a font for the author and stats), Layout (square, portrait or story, where the cover moves above the details, plus the four layouts and backdrop opacity), Colors (the same palettes) and Show (every detail chip, plus your seal and its size). The last look is remembered.
- Share cards: add your profile name in Settings → Profile and show it at the bottom right of book and quote cards (Profile name chip), with the tagline on the left. Book cards no longer show the imported or added date.

See [Vayana 0.93](v0.93.md) for the previously released changes since v0.92.
