package com.kt.caesuravo.feature.library

import androidx.room.Room
import com.kt.caesuravo.core.database.CaesuravoDatabase
import com.kt.caesuravo.core.database.entity.TombstoneEntity
import com.kt.caesuravo.core.database.model.BookFormat
import com.kt.caesuravo.core.database.repository.*
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class ReadingSessionSyncTest {
    private lateinit var db: CaesuravoDatabase
    private lateinit var books: BookRepositoryImpl
    private lateinit var sessions: ReadingSessionRepositoryImpl

    @BeforeTest fun setup() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), CaesuravoDatabase::class.java)
            .allowMainThreadQueries().build()
        books = BookRepositoryImpl(db, db.bookDao(), db.bookAliasDao(), db.tombstoneDao(), db.readingSessionDao(),
            db.vocabularyCardDao())
        sessions = ReadingSessionRepositoryImpl(db, db.readingSessionDao(), db.bookDao(), db.tombstoneDao())
    }
    @AfterTest fun close() = db.close()

    @Test fun checkpointsSurviveRepositoryRecreationAndOutOfOrderRetriesWithoutDoubleCounting() = runBlocking {
        val book = books.insertOfflineBook("Book", null, BookFormat.PHYSICAL, null, null)
        sessions.recordCheckpoint(book.id, "active", 1000, 61000, 60)
        val recreated = ReadingSessionRepositoryImpl(db, db.readingSessionDao(), db.bookDao(), db.tombstoneDao())
        recreated.recordCheckpoint(book.id, "active", 1000, 181000, 180)
        recreated.recordCheckpoint(book.id, "active", 1000, 61000, 60)
        recreated.recordCheckpoint(book.id, "active", 1000, 181000, 180)
        assertEquals(1, db.readingSessionDao().getAllRows().size)
        assertEquals(180L, db.readingSessionDao().findBySyncId("active")!!.durationSeconds)
        assertEquals(180L, books.getById(book.id)!!.totalReadingSeconds)
    }

    @Test fun invalidOrConflictingCheckpointsAreDroppedWithoutThrowing() = runBlocking {
        val book = books.insertOfflineBook("Book", null, BookFormat.PHYSICAL, null, null)
        sessions.recordCheckpoint(book.id, "backward", 61000, 1000, 60)
        sessions.recordCheckpoint(book.id, "active", 1000, 61000, 60)
        sessions.recordCheckpoint(book.id, "active", 2000, 181000, 180)
        assertNull(db.readingSessionDao().findBySyncId("backward"))
        assertEquals(60L, db.readingSessionDao().findBySyncId("active")!!.durationSeconds)
        assertEquals(60L, books.getById(book.id)!!.totalReadingSeconds)
    }

    @Test fun resetBlocksALateLocalCheckpoint() = runBlocking {
        val book = books.insertOfflineBook("Book", null, BookFormat.PHYSICAL, null, null)
        db.tombstoneDao().upsert(TombstoneEntity(syncId = readingProgressResetTombstoneId(book.syncId),
            entityType = TombstoneEntityType.READING_PROGRESS_RESET.value, deletedAt = 100000))
        sessions.recordCheckpoint(book.id, "local", 1000, 61000, 60)
        assertTrue(db.readingSessionDao().getAllRows().isEmpty())
        assertEquals(0L, books.getById(book.id)!!.totalReadingSeconds)
    }


}
