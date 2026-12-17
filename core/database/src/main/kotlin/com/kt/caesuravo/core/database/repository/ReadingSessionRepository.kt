package com.kt.caesuravo.core.database.repository

import com.kt.caesuravo.core.database.model.ReadingSession
import com.kt.caesuravo.core.database.model.PhysicalReadingSessionSummary
import kotlinx.coroutines.flow.Flow

interface ReadingSessionRepository {
    fun observeListeningOrder(): Flow<List<Long>>
    fun observeAll(): Flow<List<ReadingSession>>
    fun observePhysical(): Flow<List<ReadingSession>>
    fun observeForBook(bookId: Long): Flow<List<ReadingSession>>
    fun observePhysicalSummary(bookId: Long): Flow<PhysicalReadingSessionSummary>
    fun observeRecentPhysicalSessions(bookId: Long, limit: Int, forwardOnly: Boolean = false): Flow<List<ReadingSession>>

    /** Sessions started at or after [since], epoch millis. */
    fun observeSince(since: Long): Flow<List<ReadingSession>>

    /** Includes sessions that began before the window and continued into it. */
    fun observeOverlappingSince(since: Long): Flow<List<ReadingSession>>

    /** Aggregate without loading or mapping the session rows. Same start-time boundary as [observeSince]. */
    fun observeSecondsSince(since: Long): Flow<Long>

    /** Records a finished session. Callers should drop sessions that never really started (0s). */
    suspend fun record(bookId: Long, startedAt: Long, endedAt: Long, durationSeconds: Long? = null)

    /** Saves cumulative active time atomically with the book total; older retries cannot reduce it. */
    suspend fun recordCheckpoint(bookId: Long, syncId: String, startedAt: Long, endedAt: Long, durationSeconds: Long, listenedSeconds: Long = 0L)

    /** Changes only a physical session's page range, preserving its time and duration. */
    suspend fun updatePages(syncId: String, startPage: Int, endPage: Int, pageCount: Int?): Boolean

    /** User deletion of an externally read book session: subtracts time and writes a sync tombstone. */
    suspend fun deletePhysicalSession(bookId: Long, syncId: String): Boolean


    /** Removes one session and adjusts the book's reading time. Returns how many rows went (0 or 1). */
    suspend fun deleteBySyncId(syncId: String): Int

}
