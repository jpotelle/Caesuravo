# Caesuravo · Inherited Vayana feature review

**Deferred by the owner on December 18, 2026. No removals are approved or scheduled.**

This reference supports the technical cleanup item in [the development roadmap](../PROJECT_REQUIREMENTS.md#20-development-roadmap-and-priorities). The owner will revisit these choices after using Caesuravo. The recommendations below came from the review of [Caesuravo 1.0.0 candidate, build 12](https://github.com/jpotelle/Caesuravo/tree/16d00d07df52ba911d02d90bc661fed3190f02c5) against the [Vayana baseline](https://github.com/jpotelle/Caesuravo/tree/e16aeb584e50db612b2eb757334a32d54bd1a172).

The original recommendation was to remove **1–35** and decide **36–51** individually. Keep these numbers stable so the owner can refer to a feature by number. The [project requirements](../PROJECT_REQUIREMENTS.md) remain in effect until the owner changes them.

## A. Strongest candidates for removal

These features mainly serve readers who track print books, study passages, or publish reading summaries.

| ID | Feature | What removal would affect |
| --- | --- | --- |
| 1 | Physical books | Catalog entries for paper books without a local ebook file. |
| 2 | Borrowed books | Ownership, lender and return-date tracking. |
| 3 | External audiobooks | Manual catalog and listening records for audiobooks played in another app. Embedded EPUB narration is separate. |
| 4 | Physical reading timer | Start, pause, resume and stop a timer for a paper book. |
| 5 | Manual reading sessions | Enter reading times, pages or listening progress by hand. |
| 6 | Home Library integration | Mirror the separate Home Library Android app’s catalog. Calibre and OPDS do not depend on this mirror. |
| 7 | Photo highlights | Extract a passage from a gallery image with OCR and save it as a highlight. Keep scanned PDF recognition. |
| 8 | Kindle clippings | Import highlights from Kindle’s `My Clippings.txt`. |
| 9 | Vocabulary learning | Save lookup history, track unfamiliar words and mark words as known. Keep dictionary lookup and speech. |
| 10 | Vocabulary review | Study saved words using flashcards and spaced repetition. |
| 11 | Chapter vocabulary | Identify unusual words in the current chapter. |
| 12 | Anki export | Export vocabulary for external flashcard applications. |
| 13 | Highlight review | Schedule and grade reviews of personal highlights. Keep ordinary highlighting. |
| 14 | Review questions | Create flashcard questions with a highlighted passage as the answer. |
| 15 | Reading journal | Write journal entries tied to a reading position. Existing entries are stored as notes. |
| 16 | Finish-book reflection | Offer a written reflection at the end of a book. Completion tracking is separate. |
| 17 | Goodreads community quotes | Import and display popular quotations. Keep manual Goodreads metadata and cover lookup. |
| 18 | Quote cards | Turn selected passages into decorative images for sharing. |
| 19 | Book sharing cards | Generate graphical summaries of books, progress and reading statistics. |
| 20 | Share profile and seal | Personalize shared images with a profile name and a custom seal. |
| 21 | Year in Books | Create and share a graphical annual review using six layouts. |
| 22 | Markdown notebooks | Export annotated books as individual Markdown files in a ZIP. |
| 23 | Automatic notebook export | Keep Markdown notebooks updated in a selected folder through background work. Automatic library backups are separate. |

## B. Candidates for a simpler interface

These are secondary to finding a book, listening at a comfortable pace and resuming reliably.

| ID | Feature | What removal would affect |
| --- | --- | --- |
| 24 | Daily reading goals | Set and track daily reading-minute targets. |
| 25 | Annual reading goals | Set and track yearly book-completion targets. |
| 26 | Finish-by plans | Calculate pages, minutes or percentage per day to meet a deadline. |
| 27 | Reading streaks | Count consecutive days of reading. |
| 28 | Today dashboard | Summarize goals, reviews due and upcoming finish dates on the Today card. Keep the Listening Desk and resume shortcut. |
| 29 | Reading habits analytics | Analyze sessions by time of day, weekday and duration. |
| 30 | Device statistics | Compare reading time by device label. |
| 31 | Reading suggestions | Recommend books based on the current title. The manually ordered Read Next queue is item 37. |
| 32 | Dashboard customization | Edit the featured card’s height, spacing and weekly chart. |
| 33 | Bionic reading | Emphasize the beginning of each word in visual reading mode. |
| 34 | Network data usage | Display the app’s Wi-Fi and mobile data consumption over time. |
| 35 | Share Caesuravo | Share a promotional message about the app from About. |

## C. Decisions to make individually

| ID | Feature | Original recommendation | Reason or boundary |
| --- | --- | --- | --- |
| 36 | Smart shelves | Remove | Automatic membership rules add complexity. Keep ordinary shelves, tags and search. |
| 37 | Read Next queue | Keep | An ordered shortlist makes the next book easier to find. |
| 38 | Personal book ratings | Remove | Personal star ratings are independent of Goodreads metadata. |
| 39 | Paused and Did Not Finish statuses | Keep | These distinguish deliberately set-aside books from active listening. |
| 40 | Welcome Back recap | Remove | This visual recap is separate from Bedtime’s replay of the last completed group. |
| 41 | Online Wikipedia and Wiktionary lookup | Keep | Optional, explicitly requested lookup can fill gaps in offline dictionaries. |
| 42 | Foreign-language translation | Remove only if reading exclusively in English | Section 14 currently retains translation. Confirm a requirements change first. |
| 43 | Third-party and bilingual dictionary installation | Simplify | Identify which dictionaries the owner uses before narrowing installation options. |
| 44 | E Ink profiles and refresh management | Defer | Revisit if E Ink hardware becomes a target. Preserve phone contrast and reduced motion. |
| 45 | Two-column landscape reading | Remove | Mainly useful for visual reading on wider screens. |
| 46 | Page-turn animations | Remove | Keep page turns and gestures functional without the transition effect. |
| 47 | Custom font importing | Keep | Supports legibility and preserves the usefulness of fonts restored from backups. |
| 48 | EPUB cleanup utility | Remove | It can strip embedded audio and synchronized narration from a reading copy. See the distinction below. |
| 49 | First-run onboarding | Simplify | Keep essential setup and make advanced options available later in Settings. |
| 50 | Android launcher shortcuts | Keep | Direct access to Continue Reading, Search and Free books reduces navigation. |
| 51 | Developer diagnostic report sharing | Remove | Retain local crash history and the ability to inspect diagnostics. |

## Features to protect

- Embedded Ogg Opus narration, Android TTS fallback, speech controls and audio interruption handling.
- Bedtime Mode, including silent reopening, replay of the last completed group, the reaction timeout and accidental-input protection.
- Independent visual, current and furthest narration positions, per-book preferences, listening history and basic reading statistics.
- EPUB, PDF, OCR, existing conversion paths, visual reading controls and accessibility settings.
- Local and network file import, Calibre via OPDS, Project Gutenberg, local metadata and covers, and user-initiated Goodreads searches.
- Library search and organization, regular shelves, series, bookmarks, highlights, annotations and notes.
- Offline dictionary lookup, spoken pronunciation, definitions and examples.
- Backup and restore, upgrades from 0.1.0, existing user data and local diagnostics.

## When the owner revisits the list

Record decisions by ID in the [development handoff](../DEVELOPMENT_HANDOFF.md). Leave unselected items deferred. Distinguish hiding a control from removing its functionality or deleting stored data.

- **Shared features.** Review 1–7 together for shared catalog and timer dependencies, 9–14 for study tools, 18–21 for image sharing, and 22–23 for notebook export. A decision about one ID does not imply approval for the rest.
- **Existing records.** Preserve prior notes, sessions and backup compatibility even if the interface that created them is retired. Check sections 8, 10, 12 and 14 of the requirements before changing a retained capability.
- **EPUB cleanup (48).** The current tool creates a separate reading copy and retains the original. Removing only the media-stripping option would preserve cleanup of Gutenberg boilerplate and text artifacts. The separate Abogen workflow and EPUB repair utility are outside this item.
