package com.kt.caesuravo.feature.library

import com.kt.caesuravo.core.database.model.ReadingSession
import kotlin.math.ceil
import kotlin.math.abs

import com.kt.caesuravo.core.common.ReadingInterval
import com.kt.caesuravo.core.common.ReadingIntervals

enum class PhysicalTimerPhase { RUNNING, PAUSED, STOPPED }

/** Monotonic time measures reading; wall-clock time is used only to date the saved log. */
data class PhysicalTimerSession(
    val bookId: Long,
    val bookTitle: String,
    val syncId: String,
    val startedAt: Long,
    val startPage: Int,
    val accumulatedMillis: Long = 0,
    val runningSince: Long,
    val bootCount: Int,
    val phase: PhysicalTimerPhase = PhysicalTimerPhase.RUNNING,
    val endedAt: Long = 0,
    val pageCount: Int? = null,
    val activeIntervals: String? = null,
    val anchorWall: Long = startedAt,
    val anchorMono: Long = runningSince,
    val clockChanged: Boolean = false,
) {
    fun elapsedMillis(now: Long): Long = accumulatedMillis +
        if (phase == PhysicalTimerPhase.RUNNING) (now - runningSince).coerceAtLeast(0) else 0

    fun pause(now: Long): PhysicalTimerSession = if (phase != PhysicalTimerPhase.RUNNING) this
        else copy(accumulatedMillis = elapsedMillis(now), phase = PhysicalTimerPhase.PAUSED,
            activeIntervals = closedIntervals(now))

    fun resume(now: Long): PhysicalTimerSession = if (phase != PhysicalTimerPhase.PAUSED) this
        else copy(runningSince = now, phase = PhysicalTimerPhase.RUNNING)

    fun stop(now: Long, wallTime: Long): PhysicalTimerSession = if (phase == PhysicalTimerPhase.STOPPED) this
        else copy(accumulatedMillis = elapsedMillis(now), phase = PhysicalTimerPhase.STOPPED,
            activeIntervals = closedIntervals(now),
            clockChanged = clockChanged || kotlin.math.abs(wallTime - (anchorWall + (now - anchorMono))) > 60_000,
            endedAt = if (activeIntervals != null) (anchorWall + (now - anchorMono)).coerceAtLeast(startedAt + elapsedMillis(now))
                else wallTime.coerceAtLeast(startedAt + elapsedMillis(now)))

    fun recoverBoot(boot: Int, now: Long, wall: Long): PhysicalTimerSession {
        if (bootCount == boot || phase == PhysicalTimerPhase.STOPPED) return this
        val lastEnd = activeIntervals?.let { ReadingIntervals.decode(it).lastOrNull()?.end } ?: startedAt
        return copy(phase = PhysicalTimerPhase.PAUSED, bootCount = boot, runningSince = now,
            anchorMono = now, anchorWall = maxOf(wall, lastEnd, startedAt + accumulatedMillis), clockChanged = true)
    }

    fun checkpoint(now: Long) = copy(accumulatedMillis = elapsedMillis(now), runningSince = now,
        activeIntervals = closedIntervals(now))

    private fun closedIntervals(now: Long): String? {
        val encoded = activeIntervals ?: return null
        val duration = if (phase == PhysicalTimerPhase.RUNNING) (now - runningSince).coerceAtLeast(0) else 0
        if (duration == 0L) return encoded
        val start = anchorWall + (runningSince - anchorMono)
        return ReadingIntervals.encode(ReadingIntervals.union(ReadingIntervals.decode(encoded) + ReadingInterval(start, start + duration)))
    }
}

internal data class PhysicalSessionRecorded(val pagesRead: Int, val minutesRead: Int)

internal fun physicalSessionRecorded(timer: PhysicalTimerSession, endPage: Int): PhysicalSessionRecorded {
    val pages = abs(endPage.toLong() - timer.startPage).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    val seconds = (timer.accumulatedMillis / 1000).coerceAtLeast(1)
    return PhysicalSessionRecorded(pagesRead = pages, minutesRead = (seconds / 60).coerceAtLeast(1).toInt())
}

internal fun validPhysicalTimerPages(startPage: Int?, endPage: Int?, totalText: String, knownTotal: Int? = null): Boolean {
    if (startPage == null || endPage == null || startPage < 0 || endPage < 0) return false
    val total = if (totalText.isBlank()) knownTotal ?: return true else totalText.toIntOrNull() ?: return false
    return total > 0 && startPage <= total && endPage <= total
}

internal data class PhysicalReadingPace(val pagesPerHour: Double?, val remainingSeconds: Long?,
    val sampleCount: Int = 0, val timedPages: Long = 0)

internal fun physicalReadingPace(sessions: List<ReadingSession>, pageCount: Int?, currentPage: Int?): PhysicalReadingPace {
    // Untimed progress and rereading cannot provide a reliable forward-reading pace.
    var seconds = 0L
    var pages = 0L
    // Keep a bounded newest-first sample instead of allocating and sorting the entire history.
    val recent = ArrayList<ReadingSession>(6)
    for (session in sessions) {
        val start = session.startPage ?: continue
        val end = session.endPage ?: continue
        if (session.durationSeconds <= 0 || start < 0 || end <= start) continue
        val index = recent.indexOfFirst { session.startedAt > it.startedAt }.let { if (it < 0) recent.size else it }
        if (index >= 5) continue
        recent.add(index, session)
        if (recent.size > 5) recent.removeAt(5)
    }
    for (session in recent) {
        seconds += session.durationSeconds
        pages += session.endPage!!.toLong() - session.startPage!!
    }
    if (seconds == 0L || pages == 0L) return PhysicalReadingPace(null, null)
    val pace = pages.toDouble() * 3600 / seconds
    val remaining = if (pageCount != null && currentPage != null && pageCount > 0)
        ceil((pageCount - currentPage).coerceAtLeast(0).toDouble() * seconds / pages).toLong() else null
    return PhysicalReadingPace(pace, remaining, recent.size, pages)
}
