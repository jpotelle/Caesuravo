package com.kt.caesuravo.feature.reader

import androidx.room.withTransaction
import com.kt.caesuravo.core.database.CaesuravoDatabase
import com.kt.caesuravo.core.database.repository.BookRepository
import com.kt.caesuravo.core.database.repository.ReadingSessionRepository

internal suspend fun persistNarrationCheckpoint(
    database: CaesuravoDatabase,
    books: BookRepository,
    sessions: ReadingSessionRepository,
    bookId: Long,
    utterance: SpeechUtterance,
    ocr: Boolean,
    readingTime: ReadingTimeCheckpoint?,
) {
    val locator = requireNotNull(utterance.resumeCfi)
    database.withTransaction {
        readingTime?.let {
            sessions.recordCheckpoint(bookId, it.syncId, it.startedAt, it.endedAt, it.durationSeconds, it.listenedSeconds)
        }
        books.recordNarrationCheckpoint(bookId, locator, utterance.progressOrder, utterance.mayAdvanceFurthest, ocr)
    }
}
