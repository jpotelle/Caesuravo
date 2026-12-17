package com.kt.caesuravo.feature.library

import androidx.room.Room
import com.kt.caesuravo.core.database.CaesuravoDatabase
import com.kt.caesuravo.core.database.entity.ReadingSessionEntity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class ListeningOrderTest {
    @Test fun latestSessionWithAudioWinsAcrossBooks() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), CaesuravoDatabase::class.java)
            .allowMainThreadQueries().build()
        try {
            for (id in 1..3) {
                db.openHelper.writableDatabase.execSQL("""
                    INSERT INTO books (id, syncId, title, filePath, format, fileHash, readingPercent, rating,
                        isDeleted, createdAt, updatedAt, totalReadingSeconds, fileAvailability)
                    VALUES ($id, 'item$id', 'Book', 'books/$id.epub', 'EPUB', 'hash$id', 0, 0, 0, 0, 0, 0, 'LOCAL')
                """.trimIndent())
            }
            val dao = db.readingSessionDao()
            suspend fun record(book: Long, end: Long, audio: Long) {
                dao.insert(ReadingSessionEntity(bookId = book, startedAt = end - 10000, endedAt = end,
                    durationSeconds = 10, listenedSeconds = audio))
            }
            record(1, 10000, 5)
            record(2, 20000, 3)
            record(1, 30000, 0)
            record(3, 40000, 0)
            assertEquals(listOf(2L, 1L), dao.observeListeningOrder().first())
            record(1, 50000, 2)
            assertEquals(listOf(1L, 2L), dao.observeListeningOrder().first())
        } finally {
            db.close()
        }
    }
}
