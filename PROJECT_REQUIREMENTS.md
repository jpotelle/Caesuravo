# Caesuravo — Project Requirements

**Document version:** 1.2\
**Status:** Development requirements; proposed defaults and unresolved design choices are explicitly identified.  
**Updated:** 2026-12-17\
**Repository:** `jpotelle/Caesuravo`  
**Development branch:** `main`\
**Application ID:** `com.kt.caesuravo`

## 1. Product objective

Caesuravo is a private, audio-first, but not audio-only, Android ebook reader. It is designed for high-quality spoken narration, precise user-controlled advancement, accessible visual navigation, and independent ownership of books and reading history.

The primary use case is a listener lying in bed, hearing narration through the device's built-in speakers and possibly falling asleep during narration. Headphones and Bluetooth remain supported but are secondary. Routine narration controls must be operable with minimal or no visual interaction. The application must limit unintended narration progress, preserve the listener's place, and make recovery and resumption straightforward. Visual reading remains a first-class capability, particularly for locating passages and selecting narration starting points.

Narration quality takes precedence over specialized pacing functionality. EPUB is the primary book format, but the application must retain flexibility in supported formats. The first personal deployment is on a Pixel 9a. Dedicated E Ink optimization is deferred.

### Requirements terminology

- **Required:** agreed functionality or behavior that the application must provide.
- **Preferred:** a design direction or usability enhancement to retain where practical; details remain subject to implementation review.
- **Proposed default:** a recommended initial configuration, not a fixed user-approved value.
- **Open:** an implementation or product decision not yet finalized.

Existing inherited functionality does not constitute proof that a requirement is implemented. Verify capabilities against source code and actual behavior before claiming completion.

## 2. Narration and speech synthesis

| Capability | Requirement |
|---|---|
| Speech quality | Natural-sounding narration; prefer high-quality local neural TTS. |
| Offline synthesis | Narration must operate without remote synthesis services or a required Internet connection once the necessary voice resources are available. |
| Voice selection | Allow selection among available compatible narration voices. |
| Speech rate | Adjustable playback rate. |
| Voice preview | Preferred: audition a voice before choosing it. |
| Sentence segmentation | Identify natural linguistic sentence boundaries; do not use arbitrary character counts or physical PDF page transitions as user-facing segment boundaries. Count cross-page sentence fragments as one logical sentence. |
| Paragraph segmentation | Preserve meaningful paragraph boundaries where the format provides them. For OCR, reconstruct them deterministically from reliable paragraph metadata and geometry, independent of punctuation and page transitions. |
| Controlled narration | Narrate one configured segment, then stop and wait for explicit user action. |
| Continuous narration | Provide an optional uninterrupted playback mode. |
| Audio output | Support built-in device speakers when no headphones or other selected external audio output are connected. Support Bluetooth and other compatible headphone outputs. Headphones are not required. |
| Screen-off playback | Support narration when the display is off, when desired. |
| Physical and headset controls | Support appropriate media controls and supported device buttons. |
| Language support | Preserve foreign-language book content and narration through compatible voices and engines, independently of the English application UI. |

Prefer embedded Ogg Opus narration for EPUB 3 books with compatible Media Overlays. The recording can be generated offline on a desktop, for example using Kokoro. Preserve Android TTS for ordinary EPUBs and content without a usable recording. Do not assume every language has an installed voice.

Full-length narrated EPUBs must open without loading the entire archive into WebView. Support both stored and ZIP-compressed Opus entries. Use the same segment controls, checkpoints and inactivity rules for both narration sources.

## 3. Controlled narration and segment configuration

Controlled narration is the defining application feature. A segment is a logical unit of narration chosen by the user, distinct from internal TTS utterances or synthesized audio chunks.

Required behavior:

1. The user explicitly initiates a listening session or requests playback of a segment.
2. The application narrates only the selected segment.
3. Persist completed narration progress at each successfully completed sentence.
4. At the segment boundary, stop narration completely and enter a waiting state.
5. Play the segment-completion cue once if enabled.
6. Remain silent indefinitely until the user requests another playback action.
7. Never automatically advance into the following segment in controlled mode.

Required segment configurations:

- One sentence.
- A configurable number of sentences.
- One paragraph.
- A configurable number of paragraphs.
- An approximate narration duration, ending at a natural sentence boundary.
- One chapter.
- Continuous narration (no controlled segment stops).

The default is one sentence. Formats without reliable paragraph or chapter boundaries must use a documented,
non-skipping fallback. A duration is measured during active narration and ends at the first sentence boundary at or
after the configured target.

Waiting for continuation is distinct from a manual pause. Next starts the next unread segment; Repeat replays the
current or most recently completed segment; Previous plays the preceding segment. In EPUB Bedtime Mode this includes unread material outside the session history.
Before a preceding segment exists, Previous does nothing. Repeated or overlapping advancement commands must not
queue or skip segments. Completion cues are enabled by default and use the narration audio route. Manual pauses,
interruptions, failures and continuous narration do not trigger them. An unanswered waiting state ends the session after
a configurable reaction timeout (default 15 seconds; see section 5.1).

When a book ends partway through a configured group, completing the remaining text counts as one completed segment. Play the configured cue once and preserve that final group for Bedtime Mode.

The playback engine must enforce boundaries before queuing or playing audio. Pre-synthesis or prefetching may be used for responsiveness, but must not cause the next segment to play automatically or count as narrated progress.

## 4. Listening sessions and navigation controls

Provide a distinct listening-session interface integrated with the visual reader and library. A listening session is an explicit playback context for one selected book, with its own controls, waiting state, interruption handling, and persisted positions.

### 4.1 Playback controls

| Control | Required behavior |
|---|---|
| Next / Forward | Move to and narrate the following segment. At an automatic stop, this starts the next unread segment from the current playback cursor. |
| Previous / Rewind | Move to the preceding segment and narrate it. |
| Repeat | Replay the most recently played segment without advancing to the next one. |
| Play / Pause | Start or resume deliberately requested playback; interrupt active narration without losing its position. |
| End Session / Return to Library | Save all relevant positions and settings, stop narration, cancel session timers and queued playback, release session resources, and return to book selection. |
| Resume Furthest Position | Return to the furthest successfully narrated position after revisiting earlier material. |
| Resume Last Session | Provide convenient access to the most recently accessed book and its saved session position from the library. |

Previous and Repeat must be distinct actions. Replaying or rewinding must never reduce the recorded furthest narrated position. The precise behavior of navigation during a partially played segment, at chapter/book boundaries, and before the first completed segment must be specified and tested during implementation.

### 4.2 Interface requirements

- Large, widely separated controls in fixed positions, regardless of playback state.
- Clear, readable labels and accessible descriptions; essential controls must not be hidden behind gestures or menus.
- Indicate the selected book, chapter or equivalent location, segment mode, and playback state (e.g., narrating, paused, waiting for input).
- Provide optional passage display and narration highlighting, plus useful book or chapter progress information.
- When waiting, indicate that explicit input is required and, if useful, that an inactivity timeout is active. Avoid continuously refreshing a countdown on E Ink.
- Keep routine playback actions free of confirmation dialogs.
- End Session must be clearly distinguishable from ordinary pause or navigation controls.
- Design for one-handed use and minimal visual interaction where practical.

### 4.3 Bedtime Mode

Choose **Start Bedtime Mode** in Read Aloud before starting playback. **Start Bedtime Mode from displayed page** begins at the top of the displayed page and ignores stored Bedtime metadata. Use the selected narration segment and count. Continuous mode falls back to one paragraph in Bedtime Mode so the listener gets a response window. The same audio selection, completion cue, progress and reaction timeout settings apply. Volume keys adjust volume by default. The optional Bedtime shortcut maps a short Volume Down press to Next and Volume Up to Previous while this window is active.

Bedtime Mode is remembered separately for each book. On reopening, show the listening window silently with no reaction countdown. The first **Next** replays the last fully completed segment from its beginning. Starting, skipping, or interrupting another segment must leave that reminder unchanged. Until the first completion, use the initial starting point. For example, a three-paragraph segment replays all three paragraphs. Preserve furthest progress. Subsequent presses advance using the current settings. **Exit Bedtime** stops playback, clears the preference for this book and returns to its reader. End Session, Back and timeout preserve the preference.

EPUB **Previous** works on the silent reopening screen, during narration and while waiting. Move backwards in book order even across sections that have never been read. At the beginning of the book, disable Previous. Earlier passages with no saved timing use the recorded clip lengths or estimated TTS duration for timed segments.

Request upright portrait for the main application even with auto-rotate enabled. Keep the layout usable when Android overrides that request.

Bedtime Mode fits on one dim screen without scrolling. Exit Bedtime and End session share the first row. Previous, Repeat and Play/Pause share the second. NEXT occupies the remaining safe area, including the center and lower screen, with a short playback status. Keep all targets stationary when playback changes. Omit the title, chapter, time estimates and manual touch lock.

Long presses, drags and multi-touch gestures must not trigger a playback action. End Session and Android Back stop narration and return to the library. Expiry closes the activity as described in section 5.1.

Physical and headset button assignments remain device dependent.

## 5. Inactivity timeout, sleep, and accidental activation prevention

### 5.1 Reaction timeout (waiting-state inactivity timeout)

The controlled stopping state has a reaction timeout (approved). This is separate from the continuous-mode sleep timer: it measures how long the listener has not responded after a controlled segment ends, not the total duration of the listening session.

| Event or setting | Required behavior |
|---|---|
| Sequence | Finish the segment; persist completed progress; play the completion sound once if enabled; enter the waiting state; start the timeout. |
| Default | 15 seconds. |
| Configuration | Whole seconds (0–120, step 5); 0 disables the timeout. Persisted in settings (`reader.narration_reaction_timeout_seconds`). |
| Active narration | The timer must not run while a segment is being narrated. A manual pause during narration is not an automatic stop and does not start it. |
| Accepted advancement or repeat | A valid command that resumes narration cancels the timer; a new timer starts at the next controlled stopping point. |
| Deadline | A monotonic deadline is recorded when the timer starts. Every command is validated against it, so the lockout is effective at the deadline even if the scheduled expiry has not yet run. |
| No response before expiry | Invalidate the session at once; reject touchscreen, hardware, headset, notification, media-session and late callbacks belonging to it; preserve current and furthest progress; cancel pending audio; stop the playback service; release audio focus, media session and screen-awake request; finish the application's activity. |
| After expiry | Subsequent input must not restart the expired session. Deliberate application reactivation is required to start another session. |

On Android, close the application's activities and stop the playback service. Do not forcibly kill the process. Turning the display off at the instant of expiry requires device-administrator (`lockNow`) or accessibility-service privileges, which Caesuravo does not request; after the activity finishes and the screen-awake request is released, the display turns off after the system screen timeout. The application can prevent its own expired session from resuming, but cannot guarantee that Android or another app will ignore system-wide hardware input or prevent a user from reopening the application.

### 5.2 Accidental input prevention

- Debounce rapid or duplicate touchscreen and hardware input. One intended action must not inadvertently advance multiple segments.
- Preferred: configurable short post-stop button lockout; proposed initial duration of 500 milliseconds. Do not make this fixed without usability testing.
- Ignored or duplicate input should not inadvertently restart an expired session or extend its lifetime.
- No automatic narration when a book is opened, the app is reopened, the device is restarted, or a listening session has expired.

These safeguards reduce accidental advancement but cannot determine whether the listener is asleep. An accepted intentional-looking button press before timeout may still advance narration.

### 5.3 Continuous-mode sleep timer

Preferred: provide a separate configurable sleep timer for continuous narration. When it expires, stop playback and preserve progress. The duration choices, exact boundary behavior, and whether expiry also closes the UI remain open decisions.

## 6. Persistent reading and narration positions

Maintain the following independent positions for every book:

| Position | Purpose |
|---|---|
| Current visual position | Where the visual reader is displaying content. |
| Current narration position | Where narration is currently located or will begin/resume. |
| Furthest narrated position | The furthest successfully completed narration location, independent of subsequent replay or backward navigation. |

Required invariants:

- Persist narration progress after each successfully completed sentence, including during multi-sentence segments and continuous mode.
- Do not mark queued, prefetched, failed, cancelled, or interrupted sentences as successfully completed merely because playback was requested.
- Replaying earlier material must not reduce the furthest narrated position.
- Merely viewing or navigating to a passage must not count as completed narration.
- Allow the user to select a new narration starting point visually and explicitly start from that point.
- Provide explicit options to resume from the current narration position or the furthest narrated position.
- Maintain independent state for multiple books and preserve that state across application restarts.
- A jump to a later passage is not proof that intervening content has been heard; furthest position is a location, not a complete listening-history metric.
- Recover from unexpected interruption at the last reliably persisted completed-sentence boundary; do not silently skip an unfinished sentence.

Preferred: configurable resume overlap that replays one or two preceding sentences when a new session starts, providing narrative context without decreasing the furthest position. The overlap length and default enablement are open.

Preferred: an undo-navigation action to recover from accidental advancement or rewinding, with semantics that do not corrupt progress.

## 7. Audio routing and interruption behavior

- Play narration through the selected audio output. In the normal absence of headphones or another selected external output, use the device's built-in speakers.
- Support Bluetooth headphones and their compatible media controls, as well as other audio outputs exposed by Android.
- On unexpected headphone disconnection during active narration, pause and save position to avoid an unintended transition to loudspeaker playback. The user can deliberately resume through the device speakers or another available output. If disconnection or permanent focus loss occurs during a temporary interruption, returning focus must leave narration paused until the user resumes.
- Handle phone calls, competing audio, and audio-focus loss without losing narration progress. Prefer pausing over silently skipping content.
- Do not automatically restart an ended or expired session following audio focus changes, device reconnection, or media-button input.
- Preferred: optional brief audio cues for controlled segment completion and session termination, and optional spoken feedback for important actions. Keep these configurable and distinct from book narration.
- Read Aloud can save engine, voice, pitch, rate and segment settings for the current book. Turning off the override returns to current global defaults. Reaction timeout and completion sound remain global.
- Preferred: estimated remaining listening time for the chapter or book at the selected rate, when reliable text information is available.

## 8. Visual reading and navigation

Retain a usable visual ebook reader, not merely a text-to-speech controller.

| Capability | Requirement |
|---|---|
| Paginated reading | Retain. |
| Table of contents and chapter navigation | Retain where available in the source format. |
| Full-text search | Retain. |
| Visual selection of narration starting point | Essential. |
| Adjustable font size and typography | Retain where the format allows. |
| Bookmarks | Retain. |
| Notes and annotations | Retain. |
| Narration highlighting | Optional; prefer sentence-level highlighting on E Ink. |
| Offline dictionary | Retain. |
| Reading statistics | Retain. |

Visual navigation and listening navigation must cooperate without conflating their persisted positions. The user must be able to return to the library, visual reader, or relevant passage without inadvertently restarting narration.

### 8.1 Dictionary lookup and spoken dictionary access

- Offline dictionary lookup is the preferred lookup method.
- Online dictionary lookup is available only after explicit user initiation; an unsuccessful
  offline lookup must not automatically fall back to an online service.
- The application must provide spoken pronunciation of a selected word.
- The application must provide on-demand narration of dictionary definitions.
- Narration of usage examples is optional for the user.
- Allow navigation between multiple definitions and senses.
- Provide accessible pronunciation, playback and dismissal controls.
- Use the configured text-to-speech engine with an appropriate dictionary language and voice.
- Support playback through device speakers and connected headphones.
- If a dictionary is opened during a listening session, suspend book narration while the
  dictionary is active.
- Preserve the exact book narration position while accessing a dictionary.
- Dictionary narration must never modify current or furthest book narration positions.
- Dismissing the dictionary returns to the previous reading context without automatically
  resuming book narration.
- Book narration resumes only after explicit user action.

Spoken dictionary playback uses an installed offline Android voice for the requested language.
It has its own player and audio focus. A deliberate lookup pauses narration and suspends a pending reaction timeout until playback continues.

## 9. Book formats, conversion, and OCR

Do not remove inherited book-format support, conversion modules, PDF support, or OCR during current scope reduction. Actual format support must be audited before claiming support for particular formats or adding new ones.

| Format | Intended disposition |
|---|---|
| EPUB | Primary format; retain. |
| Text-based PDF | Retain; narrate extracted text where reading order is reliable. |
| Scanned PDF with searchable text layer | Retain; use available text when suitable. |
| Image-only scanned PDF | Retain OCR functionality provisionally to enable narration. |
| MOBI | Retain existing DRM-free support. |
| AZW3 | Retain existing DRM-free support, if present. |
| FB2 | Retain existing support, if present. |
| TXT | Retain existing support or consider implementation if absent. |
| HTML | Retain existing support or consider implementation if absent. |
| Other inherited formats | Retain provisionally and evaluate individually; do not remove without review. |
| CBZ / CBR | Low priority for new development; image-oriented formats may have limited narration usefulness. |
| DOCX | Future consideration, not a committed implementation requirement. |

The narration architecture should be format-independent wherever feasible: format adapters or conversion paths should expose text, meaningful segment boundaries and stable navigation locations to a common narration layer. Avoid duplicating playback and progress logic for individual formats.

OCR is necessary for image-only content without a suitable text layer. Restrict new OCR recognition to English, regardless of the book language or Android system language, while preserving previously recognized text and multilingual non-OCR processing. Keep the existing ML Kit and Tesseract engines while evaluating recognition quality, reading order, resource use, and maintenance costs; do not remove either engine without separate approval. Preferred: cache recognized text locally to avoid reprocessing unchanged pages.

Reconstruct OCR paragraph boundaries with one deterministic layout algorithm shared by scanned-PDF text layers and generated text EPUBs. Use Tesseract paragraph metadata when available, first-line indentation, relative vertical line spacing, and other reliable geometric evidence. At physical page transitions, consider surrounding body layout and word-continuation evidence; a page-local Tesseract paragraph marker, sentence punctuation, or the page transition alone is insufficient. Keep ordinary wrapped lines and paragraphs continuing across pages intact.

In scan narration, exclude confidently identified page numbers and running headers without discarding body text. Cross-page sentences must retain word highlighting, replay boundaries, and revision-safe checkpoints.

Bind scanned-page OCR and generated-text narration checkpoints independently to the finalized OCR content actually loaded by the reader. Pin that content for the open reading session; if it changes, stop narration and require a reload before further playback. Validate saved locators against the loaded revision and require explicit recovery if they no longer match; cancelling recovery must preserve checkpoints and prevent all narration entry points until resolved. Never guess a replacement passage. OCR accuracy, multi-column reading order, headings, headers/footers and page numbers may still affect narration quality. The OCR engine and caching strategy remain open.

DRM removal, recovery of previously purchased DRM-locked books, and commercial ebook account integration are outside this project's scope.

## 10. Library management and book sources

| Capability | Requirement |
|---|---|
| Local book library | Essential. |
| Android document/file picker import | Essential. |
| Network file import through document providers | Retain. |
| Calibre integration | Essential; use the existing NAS-hosted Calibre library as a primary external book source. |
| OPDS catalogs | Retain; compatible local network sources are a priority. |
| Project Gutenberg | Retain as an optional source of DRM-free books. |
| Book covers | Retain local and embedded covers. |
| Book metadata | Retain embedded/local metadata. |
| Library search and organization | Retain. |
| Multiple books and independent reading histories | Essential. |
| Online cover and metadata searches | Retain only as explicitly user-initiated actions, including manual Goodreads import and cover-image search. Do not start unsolicited third-party metadata or cover requests during startup, local import, book opening, library display, missing-metadata/cover handling, or background work. Requests directly associated with a catalog the user has explicitly opened remain permitted. |

The depth of Calibre integration beyond OPDS and ordinary import is an open decision. Network sources may require connectivity and source-specific authentication, but the core application must not require a commercial account or Internet service.

## 11. Accessibility and E Ink

Accessibility applies to the current phone release. The E Ink items below remain future considerations.

- Provide large playback controls, legible text, high contrast, and an uncluttered interface.
- Minimize unnecessary animations and refreshes, especially during waiting and narration.
- Prefer sentence-level rather than word-level narration highlighting on E Ink; allow disabling highlighting.
- Avoid animated countdowns, constantly updating progress bars, and frequent nonessential screen updates.
- Offer a configurable keep-screen-awake option during active use; also support screen-off playback.
- Support one-handed operation and appropriate physical device controls where available.
- Preferred: configurable physical button assignments for Next, Previous, Repeat and Pause, subject to Android and device limitations.
- Use meaningful accessibility labels and make essential actions discoverable without relying solely on color, small text or hidden gestures.

The final E Ink refresh strategy, button mapping and device-specific API integration require validation on actual hardware. Emulator testing is necessary but cannot establish physical E Ink behavior.

## 12. Data ownership, privacy, and backup

Caesuravo must be local-first and usable without a required Internet connection, commercial cloud service, application account, advertising, subscription, or dependence on DRM-locked media.

Required:

- Local book storage and library management.
- Local reading and narration positions, preferences, and reading history.
- Backup and restoration include the independent visual, current and furthest narration positions, listening settings, and each book’s Bedtime Mode preference and saved reminder (start, mode and group size). Restore the EPUB itself with its embedded recordings. Omit temporary playback files.
- Ability to transfer supported data between devices using backups.
- Preserve existing local backup and restoration functionality during scope reduction.
- Preserve upgrades and backups from the first personal release, 0.1.0 (Room schema 3, archive format 3). Preserve book files, library data, preferences, bookmarks, reading positions and Bedtime reminders. Only pre-release databases and unrelated reader applications are outside this guarantee.
- Maintain exported Room schemas and forward migrations for live installations and staged backups. Validate before replacing live files. Reject future or unsupported versions without clearing data.
- No mandatory cloud synchronization or remote speech synthesis.
- Optional network access for explicitly opened Calibre/OPDS/Project Gutenberg or Home Library catalogs, explicitly initiated Goodreads and cover-image searches, and acquisition of compatible voice resources is consistent with the local-first goal. The application must not perform unsolicited third-party metadata or cover searches.

The exact backup payload (book files, covers, settings, annotations, bookmarks, history, OCR data, and other content) remains to be finalized. Reading and narration position restoration must be verified. Prefer user-controlled backup locations and document what is and is not included. Pre-release archives remain unsupported.

## 13. Session lifecycle and recovery

| Event | Expected behavior |
|---|---|
| Controlled segment completed | Persist successful progress, stop and wait, arm timeout if enabled. |
| Waiting timeout expired | Save state, terminate session, release resources, close app UI; no accidental resumption. |
| End Session button | Save state and return to the library/book selection screen. |
| Android Back during listening | Save state and end the listening session, leaving the listening screen through the normal navigation path. |
| Headphones disconnected | Pause; deliberate resumption may use device speakers. |
| Call or competing audio | Pause as appropriate and preserve progress. |
| Process crash, forced stop, or battery exhaustion | Recover from last durably persisted progress on next launch; no automatic narration. |
| Device restarted | No automatic narration. |
| Book reopened | Allow explicit resumption from current or furthest narrated position. |
| End of book | Stop without advancing beyond available content; preserve progress and allow return to library. |

End Session, automatic timeout, and pause are distinct operations. Pending audio callbacks or queued utterances from a terminated session must not restart playback or alter its progress afterward. Ensure appropriate audio-focus, media-session, timer, foreground-service, and screen-awake resource cleanup.

## 14. Explicitly excluded features

Remove the following inherited features in controlled, independently tested changes:

- Wear OS companion and Wear-specific integration.
- Kindle / KOReader companion (this does not mean removing DRM-free Kindle book formats).
- BatteryWidget integration.
- Home-screen widgets.
- GitHub-based cloud synchronization (retain GitHub as the development repository).
- Unsolicited online cover and metadata enrichment or retrieval. Explicitly user-initiated Goodreads and cover-image searches, and metadata or covers returned by an explicitly opened supported catalog, remain permitted.
- Automatic online dictionary fallback or background dictionary requests. Explicitly
  user-initiated online dictionary lookup remains permitted; retain offline dictionary support.
- Reading and borrowed-book reminder notifications and their scheduling.
- Non-English application UI translations (the application interface is English-only regardless of the Android system language; retain foreign-language book content, metadata, dictionaries, OCR, translation and narration).
- 32-bit ARM and 32-bit x86 Android support.

Retain notes, annotations, bookmarks, reading statistics, local backups, Project Gutenberg, OPDS, embedded book metadata, all existing book-format conversion capabilities, PDF and OCR. Do not remove shared code or dependencies merely because an excluded feature uses them.

## 15. Technical direction

| Component | Direction |
|---|---|
| Application | Native Android. |
| Language and UI | Kotlin and Jetpack Compose. |
| Foundation | Fork of Vayana; preserve applicable GPL-3.0 obligations, copyright and upstream attribution. |
| Project / branding | Caesuravo. |
| Application ID | `com.kt.caesuravo`. |
| Root Kotlin namespace | `com.kt.caesuravo`, retaining module-specific suffixes. |
| Minimum SDK | API 26. |
| Target SDK | API 37. |
| Compile SDK | API 37. |
| Native architectures | ARM64 (`arm64-v8a`) and x86-64 (`x86_64`) for physical devices and emulator testing respectively. |
| UI language | English-only, independent of the Android system language; do not expose an application-language selector. |
| Development | Android Studio, GitHub Copilot, GitHub Desktop, local Git repository. |
| Build baseline | Gradle 9.7.1, AGP 9.4.0, Java 25 Gradle daemon, Java 17 production target and unit-test workers, Robolectric 4.13; these describe the established baseline, not permanent version constraints. |
| Test baseline | See `DEVELOPMENT_HANDOFF.md` for the most recent counts and scope. |

Keep the existing modular architecture where useful. Build the narration functionality around shared session state, segmentation, format adapters, speech-output abstraction, and durable progress tracking. Prefer small, reviewable changes over broad simultaneous migrations.

## 16. Development and verification workflow

1. Define the scope and acceptance criteria for each task before implementation.
2. Use GitHub Copilot for source, resource and build-configuration edits, with a scoped implementation prompt.
3. Require Copilot to create a named Markdown implementation or audit report in the project root, reporting actual changes, verification results, risks, and outstanding issues.
4. Review the report before approving changes; inspect actual source or diffs when a report is insufficient.
5. Run applicable builds and the complete regression suite at appropriate milestones. Reconcile changes in test counts when features or tests are intentionally added or removed. Do not weaken surviving tests to obtain a passing result.
6. Verify relevant functionality on the Pixel 9a emulator. Test on physical target hardware before claiming device-specific behavior.
7. Commit and push approved changes separately through GitHub Desktop. Do not allow Copilot to commit or push without explicit authorization.
8. Maintain this document as the canonical product-requirements reference. Update it when requirements change rather than allowing implementation decisions to silently redefine the product.

Scope reduction must not remove required functionality. Keep schema and backup changes deliberate and test migrations where necessary. Preserve attribution and license obligations. Avoid committing credentials, private configuration, or incidental development reports.

## 17. Core acceptance scenarios for listening functionality

The following scenarios should be covered by automated tests where practical and by emulator/device validation as appropriate:

| Scenario | Expected result |
|---|---|
| Sentence or paragraph controlled mode | Narrates the requested segment only and waits without automatically advancing. |
| Multi-sentence segment | Persists each successful sentence; no audio from the following segment leaks past the boundary. |
| Next after waiting | Starts precisely the intended next segment. |
| Previous and Repeat | Replays the intended material and never decreases furthest progress. |
| Visual navigation | Does not mark unspoken content as narrated. |
| TTS error or cancellation | Does not mark an unfinished sentence complete. |
| Waiting timeout | Saves state, closes UI and stops playback; subsequent media input cannot restart the expired session. |
| Rapid duplicate input | Does not unintentionally skip or queue multiple segments. |
| End Session | Stops audio and returns to library with durable progress. |
| Speaker-only listening | Narrates through built-in speakers with no headphones attached. |
| Headphone listening and disconnect | Plays via headphones; pauses on unexpected disconnect; deliberate speaker resumption works. |
| Audio-focus interruption | Pauses as appropriate without losing saved position. |
| Process restart | Recovers saved positions without unsolicited playback. |
| Multiple books | Maintains independent visual, current narration and furthest narration positions. |
| Backup/restore | Restores supported data and narration positions correctly. A restored Bedtime book opens silently and Next replays its saved group. |
| Full-length narrated EPUB | Narrated EPUBs use 16 kbps Opus and are expected to stay under 200 MB. Import one locally or over OPDS, open it, and start embedded narration near the end without copying the whole book into WebView. Larger books need no special optimization. |
| Offline use | Imported books and installed voices remain usable without Internet access. |
| PDF/OCR and other formats | Existing supported reading and extraction capabilities survive scope reduction. |
| E Ink operation | Essential controls remain legible and accessible without unnecessary refreshes. |

## 18. Open decisions and proposed defaults

Section 20 sets current priorities. These decisions reflect the first phone deployment and work toward 0.1.1.

| Decision | Current direction |
|---|---|
| Neural TTS engine | Prefer embedded Ogg Opus narration with Android TTS fallback. On-device neural synthesis is deferred. |
| Voice model distribution | No in-app model distribution planned. |
| Audio caching | None, temporary or persistent; evaluate latency, storage and privacy. |
| Segment timing options | Time-targeted segmentation stops at a sentence boundary; evaluate useful duration choices. |
| Reaction timeout | Approved default 15 seconds, configurable in seconds or disabled (0). |
| Input lockout | Proposed optional 500 ms; test usability. |
| Resume overlap | Reopen Bedtime silently. Next replays the last completed group at its saved size. |
| Listening screen | Two fixed rows and a large NEXT target. No scrolling or book details. |
| Headset and physical button mappings | Optional Bedtime volume controls map Down to Next and Up to Previous. Keep normal volume as the default. |
| Continuous-mode sleep timer | Duration options, stopping boundary and UI closure behavior open. |
| Spoken feedback | Optional and configurable; behavior open. Segment completion sound defaults to enabled. |
| Per-book settings and global defaults | Opt-in book settings cover voice, speed, pitch and segment length. Disabling restores current global defaults. |
| Calibre integration | OPDS browsing and import tested on the Pixel 9a. Revisit if real use shows a gap. |
| Backup contents and data transfer | Define exact included data and restoration semantics. |
| Book-format support | Audit actual inherited capabilities before promising additional formats. |
| OCR implementation | Retain current capability provisionally; assess quality and caching. |
| Minimum/target Android version | Minimum API 26, target API 37. |
| Physical device | Pixel 9a. Dedicated E Ink work is deferred. |
| Original Caesuravo artwork | The approved headphones-over-V icon is in place. |

## 19. Product success criteria

Caesuravo succeeds when the user can import a DRM-free book, find a desired passage visually, listen to natural-sounding narration through the device speakers or headphones without a required cloud service, advance or replay at will, and recover the correct listening position after interruption or sleep. It must remain a usable visual reader and preserve the user's control of books, data, and playback.

The core differentiator is not simply text-to-speech: it is reliable, accessible, explicitly controlled narration with durable progress and safe session termination.

## 20. Development roadmap and priorities

Owner-approved order after the 0.1.0 release. Real nightly use should drive further priorities.

1. **Release and data integrity (milestone 0.1.1).** 0.1.0 (Room schema 3, archive format 3) is the permanent compatibility baseline. The earlier policy allowing incompatible database changes and fresh installs has ended: every future schema change needs a tested, non-destructive migration, never a destructive fallback, and must preserve books, settings, bookmarks and narration progress. Back up and restore must be verified, including with a full-length narrated EPUB. Version numbers live in `gradle.properties` and releases are built, verified and collected by `tools/release.ps1`. Gradle runs with native access enabled so the Java native-access warning no longer appears.
2. **Playback reliability.** Verify incoming calls and audio interruptions, screen-off and locked-screen playback, process death and device restart, Bluetooth and headphone disconnection, chapter transitions and end of book, rapid or accidental controls, battery use over long sessions, and add reader-engine integration tests. Most of this needs the owner's phone.
3. **Accessibility and interface.** Start narration from the displayed page without multi-word selection; wrapping buttons and settings choices; numeric entry beside sliders; improved contrast; optional physical-button assignments; fixed Bedtime targets; TalkBack verification.
4. **Spoken dictionary.** Pronounce the selected word, read definitions and optional examples aloud, move between senses, pause the book during lookup and return to the exact position without restarting.
5. **Library and usability.** Per-book narration preferences, convenient resume of the last listening session, estimated remaining chapter and book listening time, backup management, and further Calibre integration only if real use shows a need.
6. **Technical cleanup.** Inherited technical debt and build-system issues, documentation and help, unnecessary inherited features, regression testing for signed releases, and original application artwork and branding.

**Deferred feature review.** [Inherited Vayana feature review](docs/VAYANA_FEATURE_REVIEW.md) records 51 options for item 6. The owner will revisit them later. No removals are approved.

**Deferred indefinitely:** on-device neural TTS synthesis, additional embedded audio codecs, advanced PDF/OCR work, additional ebook formats, dedicated E Ink optimization, a separate Caesuravo Studio application, and Google Play publication.

The owner consolidated development on `main` on December 17. Push tested changes directly to `main`. Use temporary branches for substantial or experimental work and tag stable releases. Keep the Listening Desk optional. Interactive testing can wait. Keep existing libraries compatible.

Current status of each item is tracked in `DEVELOPMENT_HANDOFF.md`.