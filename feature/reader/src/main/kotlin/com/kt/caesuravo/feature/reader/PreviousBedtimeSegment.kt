package com.kt.caesuravo.feature.reader

import com.kt.caesuravo.core.datastore.settings.NarrationSegmentMode
import com.kt.caesuravo.reader.api.BookEngine
import com.kt.caesuravo.reader.api.SpeechSentence

/**
 * Count backwards from a real speech boundary, including unread sections. Express the result in
 * source units so a short first group or a mid-paragraph starting point stops exactly at the cursor.
 * A source unit is a TTS sentence or a timed prose target, never a split utterance or decorative clip.
 */
internal suspend fun BookEngine.previousBedtimeSegment(
    cursor: String,
    config: NarrationSegmentConfig,
    rate: Float,
): BedtimeSegment? {
    var section = inspectSpeechSection(cursor) ?: return null
    var end = section.sentences.indexOfFirst { it.startCfi == cursor }
    if (end < 0) end = section.sentences.indexOfFirst { it.resumeCfi == cursor }
    if (end < 0) return null
    var count = 0
    var paragraphs = 0
    var durationMs = 0L
    var first: SpeechSentence? = null
    fun result() = first?.startCfi?.let { BedtimeSegment(it, NarrationSegmentMode.SENTENCES, count) }
    while (true) {
        for (i in end - 1 downTo 0) {
            val item = section.sentences[i]
            if (config.mode == NarrationSegmentMode.CHAPTER && first != null && item.chapterKey != first.chapterKey) {
                return result()
            }
            first = item
            count++
            if (i == 0 || item.paragraphBefore) paragraphs++
            val done = when (config.mode) {
                NarrationSegmentMode.SENTENCE -> true
                NarrationSegmentMode.SENTENCES -> count >= config.sentenceCount
                NarrationSegmentMode.PARAGRAPH -> paragraphs >= 1
                NarrationSegmentMode.PARAGRAPHS -> paragraphs >= config.paragraphCount
                NarrationSegmentMode.CHAPTER -> false
                NarrationSegmentMode.DURATION -> {
                    // Unread TTS has no timings. Estimate at 150 words/minute at normal speed.
                    val audioMs = item.recording?.clips?.sumOf { it.endMs - it.startMs }
                        ?: (item.text.count { it.isWhitespace() } + 1) * 400L
                    durationMs += (audioMs / rate.coerceAtLeast(0.1f)).toLong()
                    durationMs >= config.durationSeconds * 1000L
                }
                NarrationSegmentMode.CONTINUOUS -> return null
            }
            if (done) return result()
        }
        val index = section.sectionIndex ?: return result()
        if (index <= 0) return result()
        section = inspectSpeechSection(cursor, index) ?: return result()
        if ((section.sectionIndex ?: return null) >= index) return null
        end = section.sentences.size
    }
}
