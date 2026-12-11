package com.kt.caesuravo.feature.library

import android.content.Context
import androidx.room.Room
import com.kt.caesuravo.core.database.CaesuravoDatabase
import com.kt.caesuravo.core.database.entity.BookEntity
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class NarrationCheckpointDaoTest {
    private lateinit var database: CaesuravoDatabase

    @BeforeTest
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication() as Context,
            CaesuravoDatabase::class.java,
        ).allowMainThreadQueries().build()
    }

    @AfterTest
    fun tearDown() {
        database.close()
    }

    @Test
    fun currentNarrationRewindsWithoutReducingFurthestAndActivitySequenceOrdersActivity() = runBlocking {
        val bookId = database.bookDao().insert(
            BookEntity(
                title = "Checkpoint book",
                author = null,
                series = null,
                seriesNumber = null,
                description = null,
                coverPath = null,
                filePath = "book.epub",
                format = "EPUB",
                fileHash = "hash",
                lastLocator = null,
                readingPercent = 0f,
                rating = 0f,
                groupId = null,
                isDeleted = false,
                wordCount = null,
                pageEstimate = null,
                createdAt = 1L,
                updatedAt = 1L,
                lastReadAt = null,
            ),
        )
        database.bookDao().updateLocator(bookId, "visual:cfi", 0.1f, 0.9f, 100L)
        database.bookDao().recordNarrationCheckpoint(bookId, "narration:5", 5L, 200L)
        database.bookDao().recordNarrationCheckpoint(bookId, "narration:2", 2L, 300L)

        var book = database.bookDao().getById(bookId)!!
        assertEquals("narration:2", book.narrationCurrentLocator)
        assertEquals(2L, book.narrationCurrentOrder)
        assertEquals("narration:5", book.narrationFurthestLocator)
        assertEquals(5L, book.narrationFurthestOrder)
        assertEquals(1L, book.visualActivitySequence)
        assertEquals(3L, book.narrationActivitySequence)

        database.bookDao().updateLocator(bookId, "visual:later", 0.2f, 0.9f, 400L)
        book = database.bookDao().getById(bookId)!!
        assertEquals(4L, book.visualActivitySequence)
        assertEquals(3L, book.narrationActivitySequence)
    }
}
