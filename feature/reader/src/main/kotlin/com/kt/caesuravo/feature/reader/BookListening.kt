package com.kt.caesuravo.feature.reader

import com.kt.caesuravo.core.database.entity.BookListeningSettings
import com.kt.caesuravo.core.datastore.settings.NarrationSegmentMode
import com.kt.caesuravo.core.datastore.settings.SettingsRegistry
import com.kt.caesuravo.core.datastore.settings.SettingsSnapshot

internal fun SettingsSnapshot.forBook(id: Long) = BookListeningSettings(
    id, readAloudEngine, readAloudVoiceName, readAloudRate, readAloudPitch,
    narrationSegmentMode.name, narrationSentenceCount, narrationParagraphCount, narrationDurationSeconds,
)

// Keep the timeout, completion sound, accessibility and visual settings global.
internal fun SettingsSnapshot.withListening(book: BookListeningSettings?): SettingsSnapshot {
    book ?: return this
    return copy(
        readAloudEngine = book.engine,
        readAloudVoiceName = book.voice,
        readAloudRate = book.rate.takeIf { it in SettingsRegistry.ReadAloudRate.range } ?: readAloudRate,
        readAloudPitch = book.pitch.takeIf { it in SettingsRegistry.ReadAloudPitch.range } ?: readAloudPitch,
        narrationSegmentMode = NarrationSegmentMode.entries.find { it.name == book.segment } ?: narrationSegmentMode,
        narrationSentenceCount = book.sentences.coerceIn(SettingsRegistry.NarrationSentenceCount.range),
        narrationParagraphCount = book.paragraphs.coerceIn(SettingsRegistry.NarrationParagraphCount.range),
        narrationDurationSeconds = book.durationSeconds.coerceIn(SettingsRegistry.NarrationDurationSeconds.range),
    )
}
