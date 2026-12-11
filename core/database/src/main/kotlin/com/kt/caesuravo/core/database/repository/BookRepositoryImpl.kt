package com.kt.caesuravo.core.database.repository

import androidx.room.withTransaction
import com.kt.caesuravo.core.database.CaesuravoDatabase
import com.kt.caesuravo.core.database.dao.BookAliasDao
import com.kt.caesuravo.core.database.dao.BookDao
import com.kt.caesuravo.core.database.dao.BookNotebookFields
import com.kt.caesuravo.core.database.dao.ReadingSessionDao
import com.kt.caesuravo.core.database.dao.TombstoneDao
import com.kt.caesuravo.core.database.entity.BookEntity
import com.kt.caesuravo.core.database.entity.TombstoneEntity
import com.kt.caesuravo.core.database.search.ftsSearchMatch
import com.kt.caesuravo.core.database.model.Book
import com.kt.caesuravo.core.database.model.BookFileAvailability
import com.kt.caesuravo.core.database.model.BookFormat
import com.kt.caesuravo.core.database.model.OfflinePages
import com.kt.caesuravo.core.database.model.PhysicalBookOwnership
import com.kt.caesuravo.core.database.model.normalizeBorrowReturnAt
import java.util.UUID
import kotlin.math.roundToInt
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import com.kt.caesuravo.core.database.model.normalizedBookTagsCsv
import com.kt.caesuravo.core.database.dao.VocabularyCardDao

class BookRepositoryImpl @Inject constructor(
    private val database: CaesuravoDatabase,
    private val bookDao: BookDao,
    private val bookAliasDao: BookAliasDao,
    private val tombstoneDao: TombstoneDao,
    private val readingSessionDao: ReadingSessionDao,
    private val vocabularyCardDao: VocabularyCardDao,
    private val localDeviceName: LocalDeviceName = LocalDeviceName(),
) : BookRepository {
    override suspend fun referencedCoverPaths(): Set<String> = bookDao.referencedCoverPaths().toSet()

    override suspend fun referencedFileHashes(): Set<String> = bookDao.referencedFileHashes().toSet()

    override fun observeAll(): Flow<List<Book>> =
        bookDao.observeAll().map { entities -> entities.map { it.toDomain() } }

    override fun observePhysical(): Flow<List<Book>> =
        bookDao.observePhysical().map { entities -> entities.map { it.toDomain() } }

    override fun observeNotebookFields(): Flow<List<BookNotebookFields>> = bookDao.observeNotebookFields()

    override fun observeContinueReading(): Flow<Book?> = bookDao.observeContinueReading().map { it?.toDomain() }

    override fun observeDeleted(): Flow<List<Book>> =
        bookDao.observeDeleted().map { entities -> entities.map { it.toDomain() } }

    override suspend fun deletedBookIdsBefore(cutoff: Long): List<Long> = bookDao.deletedIdsBefore(cutoff)

    override suspend fun getById(id: Long): Book? = bookDao.getById(id)?.toDomain()

    override suspend fun addTags(id: Long, tagsCsv: String): Boolean = database.withTransaction {
        val book = bookDao.getById(id) ?: return@withTransaction false
        if (book.isDeleted || book.source == "home_library") return@withTransaction false
        val merged = listOfNotNull(book.tagsCsv, tagsCsv).joinToString(",").normalizedBookTagsCsv()
        if (merged == book.tagsCsv) return@withTransaction false
        bookDao.updateTags(id, merged, System.currentTimeMillis())
        true
    }

    override suspend fun findActiveBySyncIdOrHash(syncId: String, fileHash: String): Book? =
        (bookDao.findBySyncId(syncId) ?: bookDao.findByHash(fileHash))?.toDomain()

    override suspend fun updateLocator(id: Long, locator: String, readingPercent: Float, finishedThreshold: Float) {
        bookDao.updateLocator(
            id,
            locator,
            readingPercent.sanitizedReadingPercent(),
            finishedThreshold,
            System.currentTimeMillis(),
        )
    }

    override suspend fun recordNarrationCheckpoint(id: Long, locator: String, order: Long, mayAdvanceFurthest: Boolean, ocr: Boolean) {
        require(locator.isNotBlank()) { "Narration locator must not be blank" }
        val now = System.currentTimeMillis()
        if (ocr) bookDao.recordOcrNarrationCheckpoint(id, locator, order, now, mayAdvanceFurthest)
        else bookDao.recordNarrationCheckpoint(id, locator, order, now, mayAdvanceFurthest)
    }

    override suspend fun clearInvalidNarrationFurthest(id: Long, expected: String, ocr: Boolean): Boolean =
        (if (ocr) bookDao.clearInvalidOcrNarrationFurthest(id, expected) else bookDao.clearInvalidNarrationFurthest(id, expected)) == 1

    override suspend fun clearInvalidOcrNarrationCheckpoints(id: Long, expectedCurrent: String?, expectedFurthest: String?, ocr: Boolean): Boolean {
        require(expectedCurrent != null || expectedFurthest != null) { "At least one invalid OCR checkpoint must be supplied" }
        return (if (ocr) bookDao.clearInvalidOcrNarrationCheckpoints(id, expectedCurrent, expectedFurthest)
            else bookDao.clearInvalidScanNarrationCheckpoints(id, expectedCurrent, expectedFurthest)) == 1
    }

    override suspend fun addReadingTime(id: Long, addedSeconds: Long) {
        bookDao.addReadingTime(id, addedSeconds, System.currentTimeMillis())
    }

    override suspend fun recordBookOpened(id: Long) {
        database.withTransaction {
            val now = System.currentTimeMillis()
            val book = bookDao.getById(id)
            if (book != null && book.readingDisposition != "ACTIVE" && book.readingDisposition != "READING") bookDao.updateDisposition(id, "ACTIVE", null,
                maxOf(now, (book.dispositionUpdatedAt ?: 0L) + 1))
            bookDao.recordBookOpened(id, now)
        }
    }

    override suspend fun updateMetadata(id: Long, title: String, author: String?, series: String?, seriesNumber: String?, description: String?, tagsCsv: String?) {
        bookDao.updateMetadata(id, title, author, series, seriesNumber, description, tagsCsv.normalizedBookTagsCsv(), System.currentTimeMillis())
    }

    override suspend fun updateRating(id: Long, rating: Float) {
        bookDao.updateRating(id, rating.coerceIn(0f, 5f), System.currentTimeMillis())
    }

    override suspend fun updateReadingDates(id: Long, startedAt: Long?, finishedAt: Long?) {
        val now = System.currentTimeMillis()
        database.withTransaction {
            val existing = bookDao.getById(id) ?: return@withTransaction
            // Re-saving the dates shown would still bump the version: every library observer re-queries and the
            // next sync uploads the book again, for nothing.
            if (existing.startedReadingAt == startedAt && existing.finishedReadingAt == finishedAt) return@withTransaction
            if (!BookFormat.valueOf(existing.format).isOffline) {
                bookDao.updateReadingDates(id, startedAt, finishedAt, now)
                return@withTransaction
            }
            // A book read outside the app has no reader position: a finish date puts it at the last page, and
            // clearing one takes a finished book back to the start (its page progress is kept otherwise).
            val percent = when {
                finishedAt != null -> 1f
                existing.readingPercent >= 1f -> 0f
                else -> existing.readingPercent
            }
            bookDao.update(
                existing.copy(startedReadingAt = startedAt, finishedReadingAt = finishedAt, readingPercent = percent, updatedAt = now),
            )
        }
    }

    override suspend fun updateOfflinePages(id: Long, pageCount: Int?, currentPage: Int?) {
        database.withTransaction {
            val existing = bookDao.getById(id)?.takeIf { BookFormat.valueOf(it.format).tracksPages } ?: return@withTransaction
            val pages = OfflinePages.of(pageCount, currentPage)
            val now = System.currentTimeMillis()
            val percent = pages.percent
            val previousPage = existing.pageEstimate?.let { (existing.readingPercent * it).roundToInt() }
            val pageChanged = pages.current != null && pages.current != previousPage &&
                (pages.current!! > 0 || existing.startedReadingAt != null)
            val updated = if (percent == null) {
                existing.copy(pageEstimate = pages.total, updatedAt = now)
            } else {
                // The page decides where the reader is: reaching the last page finishes the book, and going back
                // from it (a reread, or a mistyped page) makes it unfinished again.
                val finished = percent >= 1f
                existing.copy(
                    pageEstimate = pages.total,
                    readingPercent = percent,
                    startedReadingAt = existing.startedReadingAt ?: now.takeIf { percent > 0f },
                    finishedReadingAt = if (finished) existing.finishedReadingAt ?: now else null,
                    lastReadAt = if (existing.format == BookFormat.PHYSICAL.name && pageChanged)
                        existing.lastReadAt?.coerceAtLeast(now) ?: now else existing.lastReadAt,
                    updatedAt = now,
                )
            }
            // Saving the pages dialog unchanged is not an edit (see updateReadingDates).
            if (updated.copy(updatedAt = existing.updatedAt) != existing) bookDao.update(updated)
        }
    }

    override suspend fun markPhysicalBookReading(id: Long) {
        database.withTransaction {
            val book = requireNotNull(bookDao.getById(id)) { "Book no longer exists" }
            require(!book.isDeleted && book.format == BookFormat.PHYSICAL.name)
            val now = System.currentTimeMillis()
            bookDao.update(book.copy(
                readingDisposition = "ACTIVE",
                dispositionReason = if (book.readingDisposition != "ACTIVE") null else book.dispositionReason,
                dispositionUpdatedAt = if (book.readingDisposition != "ACTIVE") maxOf(now, (book.dispositionUpdatedAt ?: 0L) + 1) else book.dispositionUpdatedAt,
                startedReadingAt = book.startedReadingAt ?: now,
                finishedReadingAt = null,
                readingPercent = if (book.finishedReadingAt != null || book.readingPercent >= 1f) 0f else book.readingPercent,
                lastReadAt = book.lastReadAt?.coerceAtLeast(now) ?: now,
                updatedAt = now,
            ))
        }
    }

    override suspend fun recordPhysicalReadingSession(id: Long, syncId: String, startedAt: Long, endedAt: Long,
        durationSeconds: Long, startPage: Int, endPage: Int, pageCount: Int?, updateProgress: Boolean, activeIntervals: String?) {
        require(syncId.isNotBlank() && startedAt > 0 && endedAt >= startedAt && durationSeconds > 0)
        require(startPage >= 0 && endPage >= 0 && (pageCount == null || (pageCount > 0 && endPage <= pageCount)))
        activeIntervals?.let { encoded ->
            val spans = com.kt.caesuravo.core.common.ReadingIntervals.decode(encoded)
            require(spans.all { it.start >= startedAt && it.end <= endedAt })
            require((com.kt.caesuravo.core.common.ReadingIntervals.millis(spans) / 1000).coerceAtLeast(1) == durationSeconds)
        }
        database.withTransaction {
            val book = requireNotNull(bookDao.getById(id)) { "Book no longer exists" }
            require(!book.isDeleted && book.format == BookFormat.PHYSICAL.name) { "Book is no longer physical" }
            val inserted = readingSessionDao.insertIgnore(com.kt.caesuravo.core.database.entity.ReadingSessionEntity(
                syncId = syncId, bookId = id, startedAt = startedAt, endedAt = endedAt,
                durationSeconds = durationSeconds, startPage = startPage, endPage = endPage, activeIntervals = activeIntervals,
                deviceName = localDeviceName.value,
            ))
            if (inserted == -1L) return@withTransaction
            val total = pageCount ?: book.pageEstimate
            require(total == null || (startPage <= total && endPage <= total))
            val percent = total?.takeIf { it > 0 }?.let { endPage.toFloat() / it } ?: book.readingPercent
            bookDao.update(book.copy(
                pageEstimate = if (updateProgress) total else book.pageEstimate,
                readingPercent = if (updateProgress) percent else book.readingPercent,
                totalReadingSeconds = book.totalReadingSeconds + durationSeconds,
                startedReadingAt = book.startedReadingAt?.coerceAtMost(startedAt) ?: startedAt,
                finishedReadingAt = if (!updateProgress) book.finishedReadingAt
                    else if (percent >= 1f) book.finishedReadingAt ?: endedAt else null,
                lastReadAt = book.lastReadAt?.coerceAtLeast(endedAt) ?: endedAt,
                updatedAt = System.currentTimeMillis(),
            ))
        }
    }

    override suspend fun recordExternalReadingSession(id: Long, syncId: String, startedAt: Long,
        endedAt: Long, durationSeconds: Long, percent: Float?) {
        require(syncId.isNotBlank() && startedAt > 0 && endedAt > startedAt && endedAt <= System.currentTimeMillis())
        require(durationSeconds > 0 && durationSeconds <= (endedAt - startedAt) / 1000)
        require(percent == null || (percent.isFinite() && percent in 0f..1f))
        database.withTransaction {
            val book = requireNotNull(bookDao.getById(id))
            val format = BookFormat.valueOf(book.format)
            require(!book.isDeleted && format.isOffline)
            if (tombstoneDao.findBySyncId(syncId) != null) return@withTransaction
            val reset = tombstoneDao.findBySyncId(readingProgressResetTombstoneId(book.syncId))
            require(reset == null || startedAt > reset.deletedAt) { "Session predates the reading reset" }
            val inserted = readingSessionDao.insertIgnore(com.kt.caesuravo.core.database.entity.ReadingSessionEntity(
                syncId = syncId, bookId = id, startedAt = startedAt, endedAt = endedAt,
                durationSeconds = durationSeconds, deviceName = localDeviceName.value,
                listenedSeconds = if (format == BookFormat.AUDIOBOOK) durationSeconds else 0L))
            if (inserted == -1L) return@withTransaction
            val progress = percent?.takeIf { endedAt >= (book.lastReadAt ?: 0L) } ?: book.readingPercent
            bookDao.update(book.copy(totalReadingSeconds = book.totalReadingSeconds + durationSeconds,
                startedReadingAt = book.startedReadingAt?.coerceAtMost(startedAt) ?: startedAt,
                lastReadAt = maxOf(book.lastReadAt ?: 0L, endedAt), readingPercent = progress,
                finishedReadingAt = if (progress >= 1f) book.finishedReadingAt ?: endedAt else book.finishedReadingAt,
                updatedAt = maxOf(book.updatedAt, System.currentTimeMillis())))
        }
    }

    override suspend fun updateOfflineFormat(id: Long, format: BookFormat) {
        require(format.isOffline) { "Only books read outside the app can switch format" }
        database.withTransaction {
            val existing = bookDao.getById(id)?.takeIf { BookFormat.valueOf(it.format).isOffline } ?: return@withTransaction
            bookDao.update(
                existing.copy(
                    format = format.name,
                    physicalOwnership = if (format == BookFormat.PHYSICAL) {
                        existing.physicalOwnership ?: PhysicalBookOwnership.OWNED.name
                    } else {
                        null
                    },
                    borrowReturnAt = existing.borrowReturnAt.takeIf {
                        format == BookFormat.PHYSICAL && existing.physicalOwnership == PhysicalBookOwnership.BORROWED.name
                    },
                    updatedAt = System.currentTimeMillis(),
                ),
            )
        }
    }

    override suspend fun updatePhysicalBookLoan(
        id: Long,
        ownership: PhysicalBookOwnership,
        borrowReturnAt: Long?,
    ) {
        bookDao.updatePhysicalBookLoan(
            id = id,
            ownership = ownership.name,
            borrowReturnAt = normalizeBorrowReturnAt(borrowReturnAt)
                .takeIf { ownership == PhysicalBookOwnership.BORROWED },
            updatedAt = System.currentTimeMillis(),
        )
    }

    override suspend fun insertOfflineBook(
        title: String,
        author: String?,
        format: BookFormat,
        startedAt: Long?,
        finishedAt: Long?,
        pageCount: Int?,
        currentPage: Int?,
        physicalOwnership: PhysicalBookOwnership,
        borrowReturnAt: Long?,
    ): Book {
        require(format.isOffline) { "Offline books must be PHYSICAL, AUDIOBOOK or OTHER_EBOOK" }
        val pages = if (format.tracksPages) OfflinePages.of(pageCount, currentPage) else OfflinePages(null, null)
        val completedAt = finishedAt ?: System.currentTimeMillis().takeIf { pages.percent == 1f }
        val entity = newLocalBookEntity(
            title = title,
            author = author,
            format = format,
            filePath = "",
            // Unique per entry: two paper copies of the same title are still separate reads.
            fileHash = "${format.name.lowercase()}:${UUID.randomUUID()}",
        ).copy(
            readingPercent = if (completedAt != null) 1f else pages.percent ?: 0f,
            pageEstimate = pages.total,
            startedReadingAt = startedAt,
            finishedReadingAt = completedAt,
            physicalOwnership = physicalOwnership.name.takeIf { format == BookFormat.PHYSICAL },
            borrowReturnAt = normalizeBorrowReturnAt(borrowReturnAt)
                .takeIf { format == BookFormat.PHYSICAL && physicalOwnership == PhysicalBookOwnership.BORROWED },
        )
        val id = bookDao.insert(entity)
        return entity.copy(id = id).toDomain()
    }

    override suspend fun updateCover(id: Long, coverPath: String?) {
        bookDao.updateCover(id, coverPath, System.currentTimeMillis())
    }

    override suspend fun updateGoodreadsInfo(
        id: Long,
        goodreadsUrl: String?,
        rating: Float?,
        ratingsCount: Int?,
        originalPublicationYear: Int?,
    ) {
        bookDao.updateGoodreadsInfo(id, goodreadsUrl, rating, ratingsCount, originalPublicationYear)
    }

    override suspend fun updateCoverAlternates(id: Long, customCoverPath: String?, goodreadsCoverPath: String?) {
        bookDao.updateCoverAlternates(id, customCoverPath, goodreadsCoverPath)
    }

    override suspend fun insertIfNew(
        title: String,
        author: String?,
        series: String?,
        seriesNumber: String?,
        description: String?,
        tagsCsv: String?,
        coverPath: String?,
        filePath: String,
        format: BookFormat,
        fileHash: String,
        gutenbergId: Long?,
    ): Book? = database.withTransaction {
        if (bookDao.findByHash(fileHash) != null) return@withTransaction null
        if (gutenbergId != null && bookDao.findByGutenbergId(gutenbergId) != null) return@withTransaction null

        val entity = newLocalBookEntity(
            title = title,
            author = author,
            format = format,
            filePath = filePath,
            fileHash = fileHash,
            series = series,
            seriesNumber = seriesNumber,
            description = description,
            tagsCsv = tagsCsv.normalizedBookTagsCsv(),
            coverPath = coverPath,
            gutenbergId = gutenbergId,
        )
        val id = bookDao.insert(entity)
        entity.copy(id = id).toDomain()
    }

    override suspend fun replaceSource(
        id: Long,
        title: String,
        author: String?,
        series: String?,
        seriesNumber: String?,
        description: String?,
        coverPath: String?,
        filePath: String,
        format: BookFormat,
        fileHash: String,
    ): Boolean = database.withTransaction {
        val existing = bookDao.findByHash(fileHash)
        if (existing != null && existing.id != id) return@withTransaction false
        bookDao.replaceSource(
            id = id,
            title = title,
            author = author,
            series = series,
            seriesNumber = seriesNumber,
            description = description,
            coverPath = coverPath,
            filePath = filePath,
            format = format.name,
            fileHash = fileHash,
            updatedAt = System.currentTimeMillis(),
        )
        true
    }

    override suspend fun softDelete(id: Long) {
        val now = System.currentTimeMillis()
        database.withTransaction {
            bookDao.getById(id)?.let { book ->
                tombstoneDao.upsert(TombstoneEntity(syncId = book.syncId, entityType = TombstoneEntityType.BOOK.value, deletedAt = now))
            }
            bookDao.softDelete(id, now)
        }
    }

    override suspend fun restore(id: Long) {
        database.withTransaction {
            bookDao.getById(id)?.let { book -> tombstoneDao.deleteBySyncId(book.syncId) }
            bookDao.restore(id, System.currentTimeMillis())
        }
    }

    override suspend fun purgeEverywhere(id: Long): PurgedBook? = database.withTransaction {
        val book = bookDao.getById(id) ?: return@withTransaction null
        val now = System.currentTimeMillis()
        // App versions that don't know book_purge still move the book to Recently deleted on this tombstone.
        tombstoneDao.upsert(TombstoneEntity(syncId = book.syncId, entityType = TombstoneEntityType.BOOK.value, deletedAt = now))
        purgeLocked(book, deletedAt = now)
    }

    private suspend fun purgeLocked(book: BookEntity, deletedAt: Long): PurgedBook {
        upsertPurgeTombstone(book.syncId, deletedAt)
        // A copy of the same file imported on another device and folded in under its own sync id mustn't bring it back.
        bookAliasDao.findByFileHash(book.fileHash)?.let { alias -> upsertPurgeTombstone(alias.syncId, deletedAt) }
        vocabularyCardDao.detachBook(book.id)
        bookAliasDao.deleteForBook(book.syncId, book.fileHash)
        bookDao.deleteById(book.id)
        return PurgedBook(
            syncId = book.syncId,
            title = book.title,
            localFilePaths = listOfNotNull(book.filePath, book.coverPath, book.customCoverPath, book.goodreadsCoverPath)
                .filter { it.isNotBlank() }
                .distinct(),
        )
    }

    private suspend fun upsertPurgeTombstone(bookSyncId: String, deletedAt: Long) {
        tombstoneDao.upsert(
            TombstoneEntity(
                syncId = bookPurgeTombstoneId(bookSyncId),
                entityType = TombstoneEntityType.BOOK_PURGE.value,
                deletedAt = deletedAt,
            ),
        )
    }

    override suspend fun markFinished(id: Long) {
        database.withTransaction {
            val book = bookDao.getById(id) ?: return@withTransaction
            if (book.isDeleted) return@withTransaction
            val now = maxOf(System.currentTimeMillis(), book.updatedAt)
            if (book.readingDisposition == "READING") {
                bookDao.update(book.copy(
                    readingDisposition = "ACTIVE", dispositionReason = null,
                    dispositionUpdatedAt = maxOf(now, (book.dispositionUpdatedAt ?: 0L) + 1),
                    startedReadingAt = book.startedReadingAt ?: now,
                    finishedReadingAt = book.finishedReadingAt ?: now,
                    readingPercent = 1f, updatedAt = now,
                ))
            } else {
                bookDao.markFinished(id, now)
            }
        }
    }

    override suspend fun resetReadingStats(id: Long) {
        database.withTransaction {
            val book = bookDao.getById(id) ?: return@withTransaction
            val now = System.currentTimeMillis()
            readingSessionDao.syncIdsForBook(id).forEach { sessionSyncId ->
                tombstoneDao.upsert(TombstoneEntity(syncId = sessionSyncId, entityType = TombstoneEntityType.READING_SESSION.value, deletedAt = now))
            }
            readingSessionDao.deleteForBook(id)
            tombstoneDao.upsert(
                TombstoneEntity(
                    syncId = readingProgressResetTombstoneId(book.syncId),
                    entityType = TombstoneEntityType.READING_PROGRESS_RESET.value,
                    deletedAt = now,
                ),
            )
            bookDao.resetReadingStats(id, now)
        }
    }

    override suspend fun updateReaderPrefs(id: Long, fontSizePercent: Int?, lineHeight: Float?, fontFamily: String?, sideMarginPercent: Int?) {
        bookDao.updateReaderPrefs(id, fontSizePercent, lineHeight, fontFamily, sideMarginPercent, System.currentTimeMillis())
    }

    override suspend fun clearReaderPrefs(id: Long) {
        bookDao.clearReaderPrefs(id, System.currentTimeMillis())
    }

    override suspend fun hasAnyBooks(): Boolean = bookDao.hasAnyBooks()

    override suspend fun lastReadOpenableBookId(): Long? = bookDao.lastReadOpenableBookId()

    override suspend fun lastReadBookId(): Long? = bookDao.lastReadBookId()

    override fun observeSearchIds(text: String, limit: Int, bookId: Long?, shelfId: Long?): Flow<List<Long>> {
        val match = ftsSearchMatch(text) ?: return flowOf(emptyList())
        return bookDao.observeSearchIds(match, limit, bookId, shelfId)
    }

    override suspend fun setReadNext(id: Long, queued: Boolean, capacity: Int): List<Book> =
        database.withTransaction {
            require(capacity in 2..50)
            val book = bookDao.getById(id) ?: return@withTransaction emptyList()
            if (book.isDeleted) return@withTransaction emptyList()
            val queue = bookDao.getReadNextQueueIdsNewestFirst()
            if (queued && id !in queue && queue.size >= capacity) throw ReadNextQueueFullException()
            if (queued && id in queue) return@withTransaction emptyList()
            val timestamp = maxOf(System.currentTimeMillis(), (book.readNextUpdatedAt ?: 0L) + 1)
            bookDao.setReadNext(id, if (queued) timestamp else null, timestamp)
            emptyList()
        }

    override suspend fun reorderReadNext(ids: List<Long>) {
        database.withTransaction {
            val queued = bookDao.getReadNextQueueIdsNewestFirst().toSet()
            require(ids.distinct().size == ids.size && ids.all { it in queued })
            val now = maxOf(System.currentTimeMillis(), bookDao.latestReadNextUpdate() + 1)
            val order = ids + (queued - ids.toSet()).sorted()
            order.forEachIndexed { index, id -> bookDao.reorderReadNext(id, now - order.size + index, now) }
        }
    }

    override suspend fun pinReadNext(id: Long, pinned: Boolean) {
        database.withTransaction {
            val book = bookDao.getById(id) ?: return@withTransaction
            bookDao.pinReadNext(id, pinned, maxOf(System.currentTimeMillis(), (book.readNextUpdatedAt ?: 0L) + 1))
        }
    }

    override suspend fun updateDisposition(id: Long, disposition: String, reason: String?) {
        require(disposition in setOf("ACTIVE", "READING", "PAUSED", "DNF", "NOT_READING"))
        database.withTransaction {
            val book = bookDao.getById(id) ?: return@withTransaction
            if (book.isDeleted) return@withTransaction
            val normalizedReason = reason?.trim()?.take(2000)?.takeIf { it.isNotBlank() }
            val needsRestart = disposition == "READING" &&
                (book.finishedReadingAt != null || book.readingPercent >= 1f || book.startedReadingAt == null)
            if (book.readingDisposition == disposition && book.dispositionReason == normalizedReason && !needsRestart) return@withTransaction
            val now = maxOf(System.currentTimeMillis(), book.updatedAt, (book.dispositionUpdatedAt ?: 0L) + 1)
            if (disposition == "READING") {
                val completed = book.readingPercent >= 1f
                bookDao.update(book.copy(
                    readNextAddedAt = null,
                    readNextPinned = false,
                    readNextUpdatedAt = maxOf(now, (book.readNextUpdatedAt ?: 0L) + 1),
                    readingDisposition = "READING",
                    dispositionReason = normalizedReason,
                    dispositionUpdatedAt = now,
                    finishedReadingAt = null,
                    startedReadingAt = book.startedReadingAt ?: now,
                    readingPercent = if (completed) 0f else book.readingPercent,
                    lastLocator = if (completed) null else book.lastLocator,
                    lastReadAt = book.lastReadAt,
                    updatedAt = maxOf(book.updatedAt, now),
                ))
            } else {
                bookDao.updateDisposition(id, disposition, normalizedReason, now)
            }
        }
    }

    override suspend fun attachCleanedSource(id: Long, expectedHash: String, filePath: String, fileHash: String, restoredLocator: String?): Boolean =
        database.withTransaction {
            val book = bookDao.getById(id) ?: return@withTransaction false
            if (book.isDeleted || book.fileHash != expectedHash) return@withTransaction false
            if (bookDao.findByHash(fileHash)?.id?.let { it != id } == true) return@withTransaction false
            bookDao.update(book.copy(filePath = filePath, fileHash = fileHash,
                fileAvailability = BookFileAvailability.LOCAL.name,
                fileAssetId = null, fileAssetSha256 = null, fileAssetSizeBytes = null, fileAssetUploadedAt = null,
                lastLocator = restoredLocator, wordCount = null, pageEstimate = null, updatedAt = System.currentTimeMillis()))
            true
        }


}

internal fun BookEntity.toDomain(): Book {
    val bookFormat = BookFormat.valueOf(format)
    val ownership = physicalOwnership
        ?.let { runCatching { PhysicalBookOwnership.valueOf(it) }.getOrNull() }
        .takeIf { bookFormat == BookFormat.PHYSICAL }
    val normalizedBorrowReturnAt = borrowReturnAt
        ?.takeIf { bookFormat == BookFormat.PHYSICAL && ownership == PhysicalBookOwnership.BORROWED }
        ?.let(::normalizeBorrowReturnAt)
    val storedAvailability = runCatching { BookFileAvailability.valueOf(fileAvailability) }.getOrDefault(BookFileAvailability.LOCAL)
    val availability = when (storedAvailability) {
        BookFileAvailability.CLOUD_ONLY, BookFileAvailability.UPLOAD_PENDING -> BookFileAvailability.MISSING
        else -> storedAvailability
    }

    return Book(
        id = id,
        syncId = syncId,
        title = title,
        author = author,
        series = series,
        seriesNumber = seriesNumber,
        description = description,
        tagsCsv = tagsCsv,
        coverPath = coverPath,
        filePath = filePath,
        fileAvailability = availability,
        format = bookFormat,
        fileHash = fileHash,
        fileAssetId = fileAssetId,
        fileAssetSha256 = fileAssetSha256,
        fileAssetSizeBytes = fileAssetSizeBytes,
        fileAssetUploadedAt = fileAssetUploadedAt,
        coverAssetId = coverAssetId,
        coverAssetSha256 = coverAssetSha256,
        coverAssetSizeBytes = coverAssetSizeBytes,
        coverAssetUploadedAt = coverAssetUploadedAt,
        readingPercent = readingPercent.sanitizedReadingPercent(),
        rating = rating,
        createdAt = createdAt,
        updatedAt = updatedAt,
        lastReadAt = lastReadAt,
        lastLocator = lastLocator,
        narrationCurrentLocator = narrationCurrentLocator,
        narrationCurrentOrder = narrationCurrentOrder,
        narrationFurthestLocator = narrationFurthestLocator,
        narrationFurthestOrder = narrationFurthestOrder,
        ocrNarrationCurrentLocator = ocrNarrationCurrentLocator,
        ocrNarrationCurrentOrder = ocrNarrationCurrentOrder,
        ocrNarrationFurthestLocator = ocrNarrationFurthestLocator,
        ocrNarrationFurthestOrder = ocrNarrationFurthestOrder,
        ocrNarrationActivitySequence = ocrNarrationActivitySequence,
        activitySequence = activitySequence,
        visualActivitySequence = visualActivitySequence,
        narrationActivitySequence = narrationActivitySequence,
        startedReadingAt = startedReadingAt,
        finishedReadingAt = finishedReadingAt,
        totalReadingSeconds = totalReadingSeconds,
        customFontSizePercent = customFontSizePercent,
        customLineHeight = customLineHeight,
        customFontFamily = customFontFamily,
        customSideMarginPercent = customSideMarginPercent,
        readNextAddedAt = readNextAddedAt,
        readNextUpdatedAt = readNextUpdatedAt,
        readNextPinned = readNextPinned,
        readingDisposition = readingDisposition,
        dispositionReason = dispositionReason,
        dispositionUpdatedAt = dispositionUpdatedAt,
        goodreadsUrl = goodreadsUrl,
        goodreadsRating = goodreadsRating,
        goodreadsRatingsCount = goodreadsRatingsCount,
        originalPublicationYear = originalPublicationYear,
        customCoverPath = customCoverPath,
        goodreadsCoverPath = goodreadsCoverPath,
        // Kept when an audiobook was switched from a paper book, but an audiobook has no pages to show.
        pageCount = pageEstimate?.takeIf { it > 0 && bookFormat.tracksPages },
        physicalOwnership = ownership,
        borrowReturnAt = normalizedBorrowReturnAt,
        gutenbergId = gutenbergId,
        syncUuid = syncUuid,
        source = source,
        sourceMetadata = sourceMetadata,
    )
}

internal fun Float.sanitizedReadingPercent(): Float =
    if (isFinite()) coerceIn(0f, 1f) else 0f


/** A new, unread book row with its file on this device (none for a book read outside the app). */
private fun newLocalBookEntity(
    title: String,
    author: String?,
    format: BookFormat,
    filePath: String,
    fileHash: String,
    series: String? = null,
    seriesNumber: String? = null,
    description: String? = null,
    tagsCsv: String? = null,
    coverPath: String? = null,
    gutenbergId: Long? = null,
): BookEntity {
    val now = System.currentTimeMillis()
    return BookEntity(
        title = title,
        author = author,
        series = series,
        seriesNumber = seriesNumber,
        description = description,
        tagsCsv = tagsCsv,
        coverPath = coverPath,
        filePath = filePath,
        fileAvailability = BookFileAvailability.LOCAL.name,
        format = format.name,
        fileHash = fileHash,
        lastLocator = null,
        readingPercent = 0f,
        rating = 0f,
        groupId = null,
        isDeleted = false,
        wordCount = null,
        pageEstimate = null,
        createdAt = now,
        updatedAt = now,
        lastReadAt = null,
        startedReadingAt = null,
        finishedReadingAt = null,
        totalReadingSeconds = 0L,
        gutenbergId = gutenbergId,
    )
}
