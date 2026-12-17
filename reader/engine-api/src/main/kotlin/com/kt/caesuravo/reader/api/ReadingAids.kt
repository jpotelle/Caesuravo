package com.kt.caesuravo.reader.api

/** A footnote's text, shown in place of jumping to it; [href] still leads to where the note lives. */
data class Footnote(val text: String, val href: String)

/** The book asked to open a footnote (a tapped note reference). */
data class FootnoteOpened(val footnote: Footnote) : EngineEvent

/**
 * One sentence to read aloud; [id] identifies its source range for word-level highlighting.
 * [resumeCfi] is the position after the sentence, and [progressOrder] is monotonic within a book.
 */
data class SpeechSentence(
    val id: String,
    val text: String,
    val pauseBeforeMs: Long = 0,
    val resumeCfi: String? = null,
    val progressOrder: Long = 0L,
    /** False when this sentence precedes the furthest locator at the start of playback. */
    val mayAdvanceFurthest: Boolean = true,
    /** A locator inside this sentence, suitable for returning to it. */
    val startCfi: String? = null,
    val paragraphBefore: Boolean = pauseBeforeMs > 0,
    /** Stable table-of-contents entry, or a section fallback when none is available. */
    val chapterKey: String? = null,
    /** Present only for a validated EPUB media overlay. */
    val recording: RecordedSpeech? = null,
)

/** Sentences to read aloud next; [endOfBook] means nothing comes after them. */
data class SpeechChunk(
    val sentences: List<SpeechSentence>,
    val endOfBook: Boolean,
    /** Fraction of the chapter before the first returned sentence, including when starting from a selection. */
    val chapterStartProgress: Float = 0f,
    /** The requested start location could not be resolved; callers must not advance to another section. */
    val resumeFailed: Boolean = false,
    val invalidFurthest: Boolean = false,
    /** A requested speech-section navigation failed; unlike [endOfBook], it may be retried. */
    val navigationFailed: Boolean = false,
    /** The section containing these sentences, used to retry against the last accepted speech position. */
    val sectionIndex: Int? = null,
    /** Declared duration of subsequent linear overlays only, before speed adjustment. */
    val laterAudioMs: Long? = null,
)
