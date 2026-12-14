package com.kt.caesuravo.reader.api

/** One validated section. Clip boundaries come from the recording, independent of TTS segmentation. */
data class OpusNarration(val sectionIndex: Int, val clips: List<OpusClip>)

/**
 * [audioEntry] is a book-relative ZIP entry. Times are absolute in that recording, including
 * when several sections share it. [targetId] is scoped to this section's XHTML document.
 * [decorative] clips preserve recorded sound without creating their own paragraph or checkpoint.
 */
data class OpusClip(
    val audioEntry: String,
    val startMs: Long,
    val endMs: Long,
    val targetId: String,
    val startCfi: String,
    val endCfi: String,
    val paragraphBefore: Boolean,
    val decorative: Boolean,
)

/** One timed text span plus any adjacent separator audio. The archive is supplied by the native reader. */
data class RecordedSpeech(val archive: java.io.File, val clips: List<OpusClip>)
