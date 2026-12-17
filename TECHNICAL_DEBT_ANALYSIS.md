# Technical Debt Analysis

Assessment date: 2026-12-10  
Repository: `jpotelle/Caesuravo`  
Scope: Technical debt that can affect controlled narration, offline neural TTS, progress persistence, or reliable reader/session management.

This is a source review of remaining debt. Step 31c implementation was also checked with scoped unit tests and a debug APK build; interactive reader acceptance remains pending.

## Status after the 0.1.1 build migration

The assessment below describes the December 10 snapshot. Use [the development handoff](DEVELOPMENT_HANDOFF.md) for current priorities and verification. D1 is resolved. The Android modules build with AGP's built-in Kotlin and current DSL, using the same dependency versions. See [the build decision](docs/DECISIONS.md). I2 and I6 have additional automated coverage for notification actions, audio interruptions and the JavaScript-to-Kotlin media overlay contract. Device behavior remains a separate check.

## Executive summary

The earlier report contained several findings that are now obsolete. The project has since removed legacy branding and compatibility paths, restricted packaging to ARM64/x86_64, removed non-English application UI resources, repaired the reader JavaScript bridge, separated visual and narration progress, corrected monotonic furthest-progress handling, and added durable current/furthest narration checkpoints. The previously reported Java 25/Robolectric test failure is also no longer an accurate description of the current verified baseline.

The remaining risks are concentrated in the boundary between the reader engine, Android TTS, and process lifecycle. Narration checkpoints are now transactional Room state, included in database backups, and ordered by a persisted per-book activity sequence. The highest-priority remaining debt is defining ownership of playback across process/activity/service lifecycles and making sentence/page resume reliable when the WebView is not already positioned at the saved content.

## Findings resolved or obsolete

| Earlier finding | Current assessment |
|---|---|
| Vayana/Narrata user-facing branding and compatibility cleanup | Resolved for the completed cleanup scope. Remaining inherited identifiers are compatibility-sensitive or vendored protocol identifiers and should not be renamed casually. |
| Non-English application UI translations and locale selection | Resolved by the English-only UI cleanup. Multilingual book content, TTS, dictionaries, OCR processing and RTL rendering remain separate concerns. |
| 32-bit ABI support | Resolved intentionally. Packaging retains `arm64-v8a` and `x86_64`. |
| Missing MainActivity launch/file intent filters | Resolved by manifest restoration. |
| Reader “Script error” on EPUB/scanned PDF opening | Resolved by aligning the Kotlin bridge call with the packaged JavaScript bridge export. |
| Visual furthest progress decreasing on rewind | Resolved. Visual current locator and monotonic visual furthest progress are separate. |
| Narration progress absent from durable state | Resolved for the current model. Room atomically stores current/furthest narration locators and ordering, and whole-database backups include the fields. Playback lifecycle ownership remains separate debt. |
| Wall-clock activity recency arbitration | Resolved. Visual and narration checkpoints now use a persisted per-book activity sequence; wall-clock time is no longer used to select the resume source. |
| TTS errors being treated as successful completion | Resolved. The speech-output contract distinguishes started, completed, failed, and cancelled callbacks, including status-bearing Android errors. |
| Sentence completion callback boundary | Resolved for the current Android TTS path. Utterance and playback generations are validated, stale callbacks are ignored, and grouped batches deduplicate sentence completion. |
| OCR paragraph boundaries and regenerated-text locators | Step 31e joins recognized-page sentence fragments before playback, retains page-local highlight and replay locators, and excludes conservatively identified margin lines. OCR revisions protect existing checkpoints. Geometry and page-furniture inference remain heuristic; mixed native/OCR page transitions and device acceptance remain open. See `CAESURAVO_STEP31E_CROSS_PAGE_NARRATION_REPORT.md`. |
| Java 25/Robolectric preventing the suite from reaching assertions | Obsolete relative to the current verified test baseline; keep monitoring the toolchain, but do not retain this as a current blocker without reproducing it. |
| Stale test counts from deleted modules | Resolved by counting result XML only from current Gradle modules. |

## Critical: resolve before further narration development

### C1. Playback ownership is split between ViewModel, foreground service and process-local state

**Evidence:** `ReadAloudPlayer` owns the playback state in the reader ViewModel; `ReadAloudForegroundService` owns a separate notification/`MediaSession`; notification commands use a process-local `MutableSharedFlow`; `ReadingSessionContinuationStore` is an in-memory map.

**Risk:** Activity recreation, ViewModel replacement, process death, service restart and media-button delivery can produce divergent states. `START_NOT_STICKY` avoids unsolicited restart but also means an interrupted session has no durable playback state. Commands sent while no reader collector exists can be lost. This threatens controlled segment boundaries, end-session semantics and reliable session accounting.

**Recommended resolution:** Define one authoritative playback/session state machine. Persist only the minimum recovery state needed for restart (book, current sentence/locator, paused/active state and session ID), route media commands through an explicit durable or lifecycle-aware command boundary, and make service/UI state reconciliation idempotent.

**Complexity:** High.  
**Priority:** First.

### C2. Web speech resume depends on the active WebView content

**Evidence:** `bridge.js` creates sentence-end CFIs and synthetic section/sentence ordering; `FoliateBookEngine.startSpeech(fromCfi)` resolves speech against the currently displayed content. Reader initialization now selects a narration locator, but the engine still needs a reliable cross-page/section navigation path.

**Risk:** Same-page resume works, while a saved sentence in another visual page or section may fall back to the current page, start at the wrong sentence, or require TTS to trigger navigation. Structural changes in sentence extraction can also invalidate the numeric order. This can cause skipped, repeated or falsely completed narration.

**Recommended resolution:** Make `startSpeech` accept a book-global locator and navigate to its section before extracting sentences. Validate that the resolved sentence matches the requested CFI, define fallback behavior for invalid locators, and use stable document-order metadata rather than an unbounded constant-based order if the engine can expose a better identity.

**Complexity:** High.  
**Priority:** Second.

## Important: resolve during narration development

### I1. Controlled segment boundaries and lookahead need an explicit invariant

`ReadAloudPlayer` intentionally queues several utterances ahead and can advance chapters automatically. The requirements also call for sentence/paragraph controlled modes, waiting, next/previous/repeat and no following-segment leakage. The implementation and tests should make the segment boundary an explicit state-machine invariant rather than relying on queue timing.

**Recommended resolution:** Model segment ownership, queued batches and next-segment permission separately; add tests for rapid duplicate input, pause at a boundary, grouped speech, engine callbacks after stop, and next-after-waiting.

**Complexity:** High.

### I2. Audio-focus, headset and media-command behavior is mostly unit-isolated

`AndroidPlaybackFocus` handles transient/permanent focus loss and becoming-noisy events, while the foreground service exposes media controls. These paths are platform callbacks and are not fully proven by JVM tests.

**Risk:** An interruption may pause without losing the saved sentence, or a headset disconnect may incorrectly resume through speakers. Media commands may arrive while the reader is not resumed.

**Recommended resolution:** Add focused instrumentation tests or a deterministic platform adapter test harness for focus loss/regain, noisy events, notification commands, screen-off playback and service/UI reconciliation.

**Complexity:** Medium.

### I4. Offline neural TTS has no product-level engine/model abstraction

`AndroidSpeechOutput` delegates to whatever Android TTS engine and voices are installed. This supports offline operation only when the device has a suitable offline voice; it does not provide model selection, download, storage accounting, compatibility checks or fallback policy for a bundled/offline neural engine.

**Risk:** A future neural TTS implementation could bypass current voice controls, progress callbacks, audio-focus handling or session accounting. Large model downloads and native libraries could also interact badly with backup, ABI and storage policies.

**Recommended resolution:** Before selecting an engine, define a `SpeechEngine` capability contract covering offline availability, model lifecycle, streaming/chunk completion, cancellation, language/voice identity, storage and ABI requirements. Keep Android system TTS as one implementation behind that contract.

**Complexity:** High.

### I5. Session checkpoints are asynchronous and only repository-idempotent

`ReaderViewModel` sends reading-session checkpoints through `applicationScope`; the repository uses session IDs to avoid double counting. This is better than direct UI writes, but there is no durable outbox or acknowledgement path if the process is killed during the write.

**Risk:** A final narration or reading-time checkpoint can be lost at process death, while an in-memory continuation tracker can disappear. Progress and statistics may disagree at the exact lifecycle boundary.

**Recommended resolution:** Use a durable pending-checkpoint table or reuse the database transaction that owns the session record; make retry, completion and tombstone behavior explicit for narration and visual sessions.

**Complexity:** Medium to high.

### I6. Vendored reader assets and bridge contracts lack automated compatibility enforcement

Foliate/PDF.js assets and local bridge code are maintained under `reader/engine-web/src/main/assets`. The bridge contract has focused tests, but WebView package drift, renderer death, section navigation, range loading and sentence extraction remain runtime-sensitive.

**Recommended resolution:** Maintain a vendored-version/patch manifest and add device tests for cold start, renderer restart, cross-section speech resume, PDF/OCR reading, WebView process death and offline operation.

**Complexity:** High.

## Deferred: address later

### D2. Compose/Material experimental API churn

Experimental design-system APIs increase upgrade cost but are not a current narration reliability defect. Keep wrappers centralized and migrate when the design-system baseline changes.

**Complexity:** Medium.

### D3. Wear deprecations and window behavior

Wear permission callbacks and window flags should be modernized when Wear functionality is actively changed. They do not block phone narration development.

**Complexity:** Low to medium.

### D4. Secondary WebView hardening and global cleartext policy

Goodreads, cover-search and OPDS networking remain security/maintenance concerns. They should be tightened before expanding online features, but they are not prerequisites for offline narration unless shared WebView/network code is changed.

**Complexity:** Medium.

### D5. `org.json` and native OCR dependency maintenance

These remain dependency-review items for untrusted metadata and OCR/native stability. They should be handled before broad ingestion or OCR redesign, not as narration prerequisites.

**Complexity:** Medium to high.

### D6. Test gaps outside the reader/persistence path

Modules such as build conventions, resources, onboarding and some API-only modules have thinner direct coverage. Add tests opportunistically after the narration/session reliability baseline is established.

**Complexity:** Medium.

## Recommended resolution order

1. Define and implement one durable checkpoint model covering narration current/furthest state, visual activity arbitration, session identity and backup/restore.
2. Establish the playback/session state machine and lifecycle ownership across ViewModel, foreground service, media commands and process death.
3. Make global CFI/section resume deterministic in the WebView engine, including invalid-locator and cross-page behavior.
4. Formalize TTS completion/failure/cancellation callbacks and generation handling.
5. Add instrumentation coverage for audio focus, headset changes, media controls, screen-off playback and process restart.
6. Design the offline neural TTS capability/model contract before adding a concrete engine or model downloads.
7. Address vendored WebView asset compatibility and remaining platform/toolchain debt in parallel with later feature work.

## Overall assessment

The project is no longer blocked by the earlier branding, ABI, translation, reader-bridge, visual-progress or test-count cleanup issues. The remaining narration risk is architectural at the persistence and lifecycle boundaries, not a need for cosmetic renaming. Controlled narration should not expand substantially until checkpoint durability, playback ownership and cross-page resume semantics are defined and tested together.
