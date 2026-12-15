package com.kt.caesuravo.reader.api

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * The reader engine contract (docs/PRODUCT_SPEC.md §3). Kept honest enough that a future native
 * Readium engine could implement it too — nothing here is foliate-js- or WebView-specific.
 * Uses plain [kotlin.Result], not `:core:common`'s `AppResult`, on purpose: this module is pure
 * Kotlin/JVM (§0.5, "domain has zero Android imports") and must not depend on an
 * `com.android.library` module like `:core:common` even transitively.
 */
interface BookEngine {
    /** [resumeLocator] (its `cfi`) is applied atomically with the first render — the underlying
     * renderer's one-shot init step can't be safely followed by a separate `goTo` call. */
    suspend fun open(source: BookSource, resumeLocator: Locator?): Result<OpenBook>
    val location: StateFlow<Locator?>
    suspend fun goTo(target: NavTarget)
    /** Preserve the page layout before an input keyboard can repaginate the book. */
    suspend fun preparePageJump() = Unit
    suspend fun cancelPageJump() = Unit
    suspend fun applyStyle(style: BookStyle, theme: ReadTheme)
    suspend fun renderAnnotations(annotations: List<ReaderAnnotation>)
    suspend fun clearSelection()

    /** Text recognised in the open scanned PDF has reached more pages: pages on screen without text pick it up. */
    suspend fun refreshRecognizedText() {}
    suspend fun search(query: String)
    suspend fun clearSearch()
    fun events(): Flow<EngineEvent>

    /** Opus clips in reading order for the requested spine section (default: visible section).
     * Returns null for missing or unsupported overlays. Does not move the reader or begin playback. */
    suspend fun opusNarration(sectionIndex: Int? = null): OpusNarration? = null

    /**
     * Sentences from the current page to the end of its chapter. A [fromCfi] may identify a position
     * anywhere in the book; failure to resolve its sentence is reported in [SpeechChunk.resumeFailed].
     */
    suspend fun startSpeech(fromCfi: String? = null, furthestCfi: String? = null): SpeechChunk

    /** Inspect the EPUB section containing [cfi], or the preceding linear section before [beforeSection].
     * Does not navigate, start playback, or replace the active highlighting ranges. */
    suspend fun inspectSpeechSection(cfi: String, beforeSection: Int? = null): SpeechChunk? = null

    /** Moves to the next speech section; reports navigation errors separately from a genuine end of book. */
    suspend fun nextSpeechChunk(): SpeechChunk

    /** Highlights [start, end) within sentence [id] and turns the page once that range is past the one on screen. */
    suspend fun markSpeech(id: String, start: Int, end: Int)

    suspend fun stopSpeech()

    /** Each all-letter word of at least [minLength] letters in the chapter on screen, as written, with how often it appears. */
    suspend fun chapterWordCounts(minLength: Int): Map<String, Int>

    /**
     * The smallest range covering [cfi] and every one of [others] that overlaps it (directly or through another
     * overlapping one), with its text. Null when none overlap or the ranges can't be resolved on screen.
     */
    suspend fun mergeRanges(cfi: String, others: List<String>): MergedRange?

    /** Small encoded preview of a fixed-layout page, or null when this engine/book has no page previews. */
    suspend fun pageThumbnail(pageIndex: Int, maxWidthPx: Int): ByteArray? = null

    /** Continues a password-protected PDF open. Null cancels the pending prompt. */
    suspend fun providePdfPassword(password: String?) = Unit

    fun close()
}
