package com.kt.caesuravo.feature.reader

import android.content.Context
import androidx.room.Room
import com.kt.caesuravo.core.database.CaesuravoDatabase
import com.kt.caesuravo.core.database.entity.BookEntity
import com.kt.caesuravo.core.database.repository.BookRepository
import com.kt.caesuravo.core.database.repository.BookRepositoryImpl
import com.kt.caesuravo.core.database.repository.ReadingSessionRepositoryImpl
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class NarrationCheckpointTest {
    @Test
    fun narrationAndListeningTimeCommitTogetherAndSurviveReopen() = runBlocking {
        val name = "checkpoint-${UUID.randomUUID()}.db"
        fun open() = Room.databaseBuilder(
            RuntimeEnvironment.getApplication() as Context, CaesuravoDatabase::class.java, name,
        ).allowMainThreadQueries().build()
        var db = open()
        val id = db.bookDao().insert(book())
        db.bookDao().recordNarrationCheckpoint(id, "scan", 8, 100)
        val (books, sessions) = repositories(db)
        persistNarrationCheckpoint(db, books, sessions, id, utterance(), true, readingTime(), ocrRevision())
        db.close()

        db = open()
        val saved = db.bookDao().getById(id)!!
        assertEquals("scan", saved.narrationCurrentLocator)
        assertEquals(encodeOcrNarrationLocator(ocrRevision(), "ocr"), saved.ocrNarrationCurrentLocator)
        assertEquals(encodeOcrNarrationLocator(ocrRevision(), "ocr"), saved.ocrNarrationFurthestLocator)
        assertEquals(4L, saved.totalReadingSeconds)
        assertEquals(4L, db.readingSessionDao().findBySyncId("session-test")!!.listenedSeconds)
        db.close()
    }

    @Test
    fun checkpointFailureRollsBackListeningTime() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication() as Context, CaesuravoDatabase::class.java,
        ).allowMainThreadQueries().build()
        val id = db.bookDao().insert(book())
        val (books, sessions) = repositories(db)
        val failing = object : BookRepository by books {
            override suspend fun recordNarrationCheckpoint(
                id: Long, locator: String, order: Long, mayAdvanceFurthest: Boolean, ocr: Boolean,
            ) {
                error("checkpoint failed")
            }
        }
        assertFailsWith<IllegalStateException> {
            persistNarrationCheckpoint(db, failing, sessions, id, utterance(), true, readingTime(), ocrRevision())
        }
        assertEquals(0L, db.bookDao().getById(id)!!.totalReadingSeconds)
        assertNull(db.readingSessionDao().findBySyncId("session-test"))
        db.close()
    }

    @Test
    fun replayKeepsFurthestAfterReopen() = runBlocking {
        val name = "s-${UUID.randomUUID()}.db"
        fun open() = Room.databaseBuilder(
            RuntimeEnvironment.getApplication() as Context, CaesuravoDatabase::class.java, name,
        ).allowMainThreadQueries().build()
        var db = open()
        val id = db.bookDao().insert(book())
        val (books, sessions) = repositories(db)
        persistNarrationCheckpoint(db, books, sessions, id,
            utterance().copy(resumeCfi = "later", progressOrder = 8), false, null)
        persistNarrationCheckpoint(db, books, sessions, id,
            utterance().copy(resumeCfi = "earlier", progressOrder = 2), false, null)
        db.close()

        db = open()
        val saved = db.bookDao().getById(id)!!
        assertEquals("earlier", saved.narrationCurrentLocator)
        assertEquals("later", saved.narrationFurthestLocator)
        assertEquals(8L, saved.narrationFurthestOrder)
        db.close()
    }

    @Test
    fun changedOcrRevisionRejectsTheSavedLocatorUntilExplicitRecovery() {
        val locator = encodeOcrNarrationLocator(ocrRevision(), "epubcfi(/6/4!/4/2:12)")
        assertEquals("epubcfi(/6/4!/4/2:12)", validateOcrNarrationLocator(locator, ocrRevision()).locator)
        assertEquals(true, validateOcrNarrationLocator(locator, "b".repeat(64)).invalid)
        assertEquals(true, validateOcrNarrationLocator("epubcfi(/6/4!/4/2:12)", ocrRevision()).invalid)
        assertEquals(false, validateOcrNarrationLocator(null, ocrRevision()).invalid)
    }

    @Test
    fun explicitOcrRecoveryClearsOnlyTheStaleCheckpoints() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication() as Context, CaesuravoDatabase::class.java,
        ).allowMainThreadQueries().build()
        val id = db.bookDao().insert(book())
        val staleCurrent = encodeOcrNarrationLocator(ocrRevision(), "current")
        val staleFurthest = encodeOcrNarrationLocator(ocrRevision(), "furthest")
        db.bookDao().recordOcrNarrationCheckpoint(id, staleFurthest, 8, 100, true)
        db.bookDao().recordOcrNarrationCheckpoint(id, staleCurrent, 2, 101, false)
        val (books, _) = repositories(db)

        assertEquals(true, books.clearInvalidOcrNarrationCheckpoints(id, staleCurrent, staleFurthest, true))
        val saved = db.bookDao().getById(id)!!
        assertNull(saved.ocrNarrationCurrentLocator)
        assertEquals(-1L, saved.ocrNarrationCurrentOrder)
        assertNull(saved.ocrNarrationFurthestLocator)
        assertEquals(-1L, saved.ocrNarrationFurthestOrder)
        assertNull(saved.lastLocator)
        db.close()
    }

    @Test
    fun scannedOcrCheckpointRevisionIsValidatedAndRecoveredIndependently() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication() as Context, CaesuravoDatabase::class.java,
        ).allowMainThreadQueries().build()
        val id = db.bookDao().insert(book())
        val (books, sessions) = repositories(db)
        persistNarrationCheckpoint(db, books, sessions, id, utterance(), false, null, ocrRevision())
        persistNarrationCheckpoint(db, books, sessions, id, utterance().copy(resumeCfi = "text"), true, null, ocrRevision())
        val saved = db.bookDao().getById(id)!!
        assertEquals("ocr", validateScanNarrationLocator(saved.narrationCurrentLocator, ocrRevision()).locator)
        assertEquals(true, validateScanNarrationLocator(saved.narrationCurrentLocator, "b".repeat(64)).invalid)
        assertEquals("native", validateScanNarrationLocator("native", null).locator)
        assertEquals(false, books.clearInvalidOcrNarrationCheckpoints(id, "changed", null, false))
        assertEquals(saved.narrationCurrentLocator, db.bookDao().getById(id)!!.narrationCurrentLocator)
        assertEquals(true, books.clearInvalidOcrNarrationCheckpoints(id, saved.narrationCurrentLocator, saved.narrationFurthestLocator, false))
        val recovered = db.bookDao().getById(id)!!
        assertNull(recovered.narrationCurrentLocator)
        assertEquals(saved.ocrNarrationCurrentLocator, recovered.ocrNarrationCurrentLocator)
        db.close()
    }

    @Test
    fun legacyScanCheckpointsRequireExplicitRecoveryWithoutChangingTextProgress() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication() as Context, CaesuravoDatabase::class.java,
        ).allowMainThreadQueries().build()
        val id = db.bookDao().insert(book())
        val (books, sessions) = repositories(db)
        persistNarrationCheckpoint(db, books, sessions, id, utterance().copy(resumeCfi = "text"), true, null, ocrRevision())
        val legacy = encodeOcrNarrationLocator(ocrRevision(), "legacy-scan")
        db.bookDao().recordNarrationCheckpoint(id, legacy, 8, 100, true)
        val before = db.bookDao().getById(id)!!

        assertEquals(true, validateScanNarrationLocator(legacy, ocrRevision()).invalid)
        assertEquals(true, validateScanNarrationLocator(legacy, null).invalid)
        assertEquals("legacy-scan", validateOcrNarrationLocator(legacy, ocrRevision()).locator)
        assertEquals(true, books.clearInvalidOcrNarrationCheckpoints(id, legacy, null, false))
        val currentCleared = db.bookDao().getById(id)!!
        assertNull(currentCleared.narrationCurrentLocator)
        assertEquals(legacy, currentCleared.narrationFurthestLocator)
        assertEquals(8L, currentCleared.narrationFurthestOrder)
        assertEquals(before.ocrNarrationCurrentLocator, currentCleared.ocrNarrationCurrentLocator)
        assertEquals(before.ocrNarrationFurthestLocator, currentCleared.ocrNarrationFurthestLocator)

        assertEquals(true, books.clearInvalidOcrNarrationCheckpoints(id, null, legacy, false))
        persistNarrationCheckpoint(db, books, sessions, id, utterance().copy(resumeCfi = "later", progressOrder = 8), false, null, ocrRevision())
        persistNarrationCheckpoint(db, books, sessions, id, utterance().copy(resumeCfi = "earlier", progressOrder = 2), false, null, ocrRevision())
        val fresh = db.bookDao().getById(id)!!
        assertEquals("earlier", validateScanNarrationLocator(fresh.narrationCurrentLocator, ocrRevision()).locator)
        assertEquals("later", validateScanNarrationLocator(fresh.narrationFurthestLocator, ocrRevision()).locator)
        assertEquals(8L, fresh.narrationFurthestOrder)
        assertEquals(true, validateScanNarrationLocator(fresh.narrationCurrentLocator, "b".repeat(64)).invalid)
        assertEquals(true, validateOcrNarrationLocator(fresh.narrationCurrentLocator, ocrRevision()).invalid)
        assertEquals(before.ocrNarrationCurrentLocator, fresh.ocrNarrationCurrentLocator)
        db.close()
    }

    @Test
    fun crossPageCheckpointPersists() = runBlocking {
        val name = "x-${UUID.randomUUID()}.db"
        fun open() = Room.databaseBuilder(
            RuntimeEnvironment.getApplication() as Context, CaesuravoDatabase::class.java, name,
        ).allowMainThreadQueries().build()
        var db = open()
        val id = db.bookDao().insert(book())
        val (books, sessions) = repositories(db)
        val endOnNextPage = "epubcfi(/6/4!/4/2/1:19)"
        persistNarrationCheckpoint(db, books, sessions, id, utterance().copy(
            text = "A sentence continuing on the next page.",
            startCfi = "epubcfi(/6/2!/4/2/1:0)",
            resumeCfi = endOnNextPage,
        ), false, null, ocrRevision())
        db.close()

        db = open()
        val saved = db.bookDao().getById(id)!!
        assertEquals(endOnNextPage, validateScanNarrationLocator(saved.narrationCurrentLocator, ocrRevision()).locator)
        assertEquals(endOnNextPage, validateScanNarrationLocator(saved.narrationFurthestLocator, ocrRevision()).locator)
        assertEquals(true, validateScanNarrationLocator(saved.narrationCurrentLocator, "b".repeat(64)).invalid)
        db.close()
    }

    @Test
    fun managerCommitsVisualTimeBeforeDatabaseReopen() = runBlocking {
        val name = "session-${UUID.randomUUID()}.db"
        fun open() = Room.databaseBuilder(
            RuntimeEnvironment.getApplication() as Context, CaesuravoDatabase::class.java, name,
        ).allowMainThreadQueries().build()
        var db = open()
        val id = db.bookDao().insert(book())
        val (_, sessions) = repositories(db)
        var now = 1_000L
        var syncId = ""
        val manager = NarrationSessionManager(CoroutineScope(coroutineContext),
            { ReadAloudPlayerTest.FakeOutput() }, { PlaybackFocus.Unmanaged }, {}, {},
            now = { now }, persistReadingTime = { bookId, checkpoint ->
                syncId = checkpoint.syncId
                sessions.recordCheckpoint(bookId, checkpoint.syncId, checkpoint.startedAt, checkpoint.endedAt,
                    checkpoint.durationSeconds, checkpoint.listenedSeconds)
            })
        val reader = manager.attach({ null }, {}, { _, _ -> }, bookId = id)
        reader.readerResumed()
        reader.readerInteraction()
        now = 11_000L
        reader.readerPaused()
        manager.withCheckpoint { }
        reader.release()
        manager.withCheckpoint { }
        db.close()

        db = open()
        assertEquals(10L, db.bookDao().getById(id)!!.totalReadingSeconds)
        assertEquals(10L, db.readingSessionDao().findBySyncId(syncId)!!.durationSeconds)
        db.close()
    }

    private fun repositories(db: CaesuravoDatabase): Pair<BookRepository, ReadingSessionRepositoryImpl> =
        BookRepositoryImpl(db, db.bookDao(), db.bookAliasDao(), db.tombstoneDao(), db.readingSessionDao(),
            db.vocabularyCardDao()) to ReadingSessionRepositoryImpl(
            db, db.readingSessionDao(), db.bookDao(), db.tombstoneDao(),
        )

    private fun book() = BookEntity(
        title = "Fixture", author = null, series = null, seriesNumber = null, description = null,
        coverPath = null, filePath = "fixture.pdf", format = "PDF", fileHash = "fixture",
        lastLocator = null, readingPercent = 0f, rating = 0f, groupId = null, isDeleted = false,
        wordCount = null, pageEstimate = null, createdAt = 1, updatedAt = 1, lastReadAt = null,
    )

    private fun utterance() = SpeechUtterance(
        id = "sentence", text = "Sentence.", sourceId = "sentence", sourceOffset = 0,
        resumeCfi = "ocr", progressOrder = 2,
    )

    private fun readingTime() = ReadingTimeCheckpoint("session-test", 1_000, 5_000, 4, 4)

    private fun ocrRevision() = "a".repeat(64)
}
