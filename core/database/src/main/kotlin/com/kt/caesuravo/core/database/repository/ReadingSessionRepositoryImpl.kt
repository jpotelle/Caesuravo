package com.kt.caesuravo.core.database.repository

import androidx.room.withTransaction
import com.kt.caesuravo.core.database.CaesuravoDatabase
import com.kt.caesuravo.core.database.dao.BookDao
import com.kt.caesuravo.core.database.dao.ReadingSessionDao
import com.kt.caesuravo.core.database.dao.TombstoneDao
import com.kt.caesuravo.core.database.entity.ReadingSessionEntity
import com.kt.caesuravo.core.database.model.BookFormat
import com.kt.caesuravo.core.database.model.ReadingSession
import com.kt.caesuravo.core.database.model.StartedReadingSeconds
import com.kt.caesuravo.core.database.model.PhysicalReadingSessionSummary
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class ReadingSessionRepositoryImpl @Inject constructor(
    private val database: CaesuravoDatabase,
    private val readingSessionDao: ReadingSessionDao,
    private val bookDao: BookDao,
    private val tombstoneDao: TombstoneDao,
    private val localDeviceName: LocalDeviceName = LocalDeviceName(),
) : ReadingSessionRepository {

    override fun observeListeningOrder(): Flow<List<Long>> = readingSessionDao.observeListeningOrder()

    override fun observeAll(): Flow<List<ReadingSession>> =
        readingSessionDao.observeAll().map { entities -> entities.map { it.toDomain() } }

    override fun observePhysical(): Flow<List<ReadingSession>> =
        readingSessionDao.observePhysical().map { entities -> entities.map { it.toDomain() } }

    override fun observeSince(since: Long): Flow<List<ReadingSession>> =
        readingSessionDao.observeSince(since).map { entities -> entities.map { it.toDomain() } }

    override fun observeOverlappingSince(since: Long): Flow<List<ReadingSession>> =
        readingSessionDao.observeOverlappingSince(since).map { entities -> entities.map { it.toDomain() } }

    override fun observeSecondsSince(since: Long): Flow<Long> = readingSessionDao.observeSecondsSince(since)

    override fun observeForBook(bookId: Long): Flow<List<ReadingSession>> =
        readingSessionDao.observeForBook(bookId).map { entities -> entities.map { it.toDomain() } }

    override fun observePhysicalSummary(bookId: Long): Flow<PhysicalReadingSessionSummary> =
        readingSessionDao.observePhysicalSummary(bookId)

    override fun observeRecentPhysicalSessions(bookId: Long, limit: Int, forwardOnly: Boolean): Flow<List<ReadingSession>> {
        require(limit > 0)
        return readingSessionDao.observeRecentPhysicalSessions(bookId, limit, forwardOnly)
            .map { entities -> entities.map { it.toDomain() } }
    }

    override suspend fun record(bookId: Long, startedAt: Long, endedAt: Long, durationSeconds: Long?) {
        val durationSeconds = (durationSeconds ?: ((endedAt - startedAt) / 1000L)).coerceAtLeast(0L)
        if (durationSeconds <= 0L) return
        readingSessionDao.insert(
            ReadingSessionEntity(
                bookId = bookId,
                startedAt = startedAt,
                endedAt = endedAt,
                durationSeconds = durationSeconds,
                deviceName = localDeviceName.value,
            ),
        )
    }

    override suspend fun recordCheckpoint(bookId: Long, syncId: String, startedAt: Long, endedAt: Long, durationSeconds: Long, listenedSeconds: Long) {
        val listened = listenedSeconds.coerceIn(0L, durationSeconds.coerceAtLeast(0L))
        // Called from fire-and-forget app-scope launches: invalid input is dropped, never thrown.
        if (syncId.isBlank() || startedAt <= 0 || endedAt < startedAt || durationSeconds <= 0) return
        database.withTransaction {
            val book = bookDao.getById(bookId)?.takeUnless { it.isDeleted } ?: return@withTransaction
            if (tombstoneDao.findBySyncId(syncId) != null) return@withTransaction
            val resetAt = tombstoneDao.findBySyncId(readingProgressResetTombstoneId(book.syncId))?.deletedAt
            if (resetAt != null && startedAt <= resetAt) return@withTransaction
            val existing = readingSessionDao.findBySyncId(syncId)
            if (existing != null) {
                if (existing.bookId != bookId || existing.startedAt != startedAt) return@withTransaction
                if (durationSeconds <= existing.durationSeconds || endedAt < existing.endedAt) return@withTransaction
                readingSessionDao.update(existing.copy(endedAt = endedAt, durationSeconds = durationSeconds,
                    listenedSeconds = maxOf(existing.listenedSeconds, listened)))
            } else {
                readingSessionDao.insert(ReadingSessionEntity(syncId = syncId, bookId = bookId,
                    startedAt = startedAt, endedAt = endedAt, durationSeconds = durationSeconds,
                    deviceName = localDeviceName.value, listenedSeconds = listened))
            }
            val addedSeconds = durationSeconds - (existing?.durationSeconds ?: 0L)
            val total = maxOf(book.totalReadingSeconds + addedSeconds, readingSessionDao.totalSecondsForBook(bookId))
            bookDao.update(book.copy(
                totalReadingSeconds = total,
                // An ebook is started by reading it a while, not by opening it (see Book.hasStartedReading).
                startedReadingAt = book.startedReadingAt ?: startedAt.takeIf {
                    total >= StartedReadingSeconds || BookFormat.valueOf(book.format).isOffline
                },
                lastReadAt = maxOf(book.lastReadAt ?: 0L, endedAt),
                updatedAt = maxOf(book.updatedAt, endedAt),
            ))
        }
    }

    override suspend fun updatePages(
        syncId: String,
        startPage: Int,
        endPage: Int,
        pageCount: Int?,
    ): Boolean {
        require(syncId.isNotBlank() && startPage >= 0 && endPage >= 0)
        require(pageCount == null || (pageCount > 0 && startPage <= pageCount && endPage <= pageCount))
        return readingSessionDao.updatePages(syncId, startPage, endPage) == 1
    }

    override suspend fun deletePhysicalSession(bookId: Long, syncId: String): Boolean = database.withTransaction {
        require(syncId.isNotBlank())
        val session = readingSessionDao.findBySyncId(syncId) ?: return@withTransaction false
        require(session.bookId == bookId) { "Session belongs to another book" }
        val book = bookDao.getById(bookId) ?: return@withTransaction false
        require(BookFormat.valueOf(book.format).isOffline) { "Book is no longer read externally" }
        val now = System.currentTimeMillis()
        tombstoneDao.upsert(com.kt.caesuravo.core.database.entity.TombstoneEntity(
            syncId = syncId, entityType = TombstoneEntityType.READING_SESSION.value, deletedAt = now))
        readingSessionDao.deleteBySyncId(syncId)
        bookDao.update(book.copy(
            totalReadingSeconds = (book.totalReadingSeconds - session.durationSeconds.coerceAtLeast(0)).coerceAtLeast(0),
            updatedAt = maxOf(book.updatedAt, now),
        ))
        true
    }

    override suspend fun deleteBySyncId(syncId: String): Int = database.withTransaction {
        val session = readingSessionDao.findBySyncId(syncId) ?: return@withTransaction 0
        val deleted = readingSessionDao.deleteBySyncId(syncId)
        if (deleted > 0) bookDao.getById(session.bookId)?.let { book ->
            bookDao.update(book.copy(totalReadingSeconds =
                (book.totalReadingSeconds - session.durationSeconds.coerceAtLeast(0)).coerceAtLeast(0)))
        }
        deleted
    }


}

private fun ReadingSessionEntity.toDomain(): ReadingSession = ReadingSession(
    id = id,
    syncId = syncId,
    bookId = bookId,
    startedAt = startedAt,
    endedAt = endedAt,
    durationSeconds = durationSeconds,
    startPage = startPage,
    endPage = endPage,
    activeIntervals = activeIntervals,
    deviceName = deviceName,
    listenedSeconds = listenedSeconds,
)
