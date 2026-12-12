package com.kt.caesuravo.feature.reader

import androidx.room.withTransaction
import com.kt.caesuravo.core.database.CaesuravoDatabase
import com.kt.caesuravo.core.database.repository.BookRepository
import com.kt.caesuravo.core.database.repository.ReadingSessionRepository
import kotlinx.coroutines.flow.MutableStateFlow

internal data class ValidatedOcrNarrationLocator(val locator: String?, val invalid: Boolean)

internal class OcrCheckpointRecoveryGate {
    var current: String? = null
    var furthest: String? = null
    val prompt = MutableStateFlow(false)

    fun allowPlayback(): Boolean {
        if (current == null && furthest == null) return true
        prompt.value = true
        return false
    }

    fun dismiss() {
        prompt.value = false
    }
}

internal fun encodeOcrNarrationLocator(revision: String, locator: String, scan: Boolean = false): String {
    require(OcrRevisionPattern.matches(revision)) { "OCR text revision must be a SHA-256 digest" }
    require(locator.isNotBlank()) { "OCR narration locator must not be blank" }
    val prefix = if (scan) ScanOcrNarrationLocatorPrefix else OcrNarrationLocatorPrefix
    return "$prefix$revision:$locator"
}

private fun validateOcrNarrationLocator(
    stored: String?, revision: String?, prefix: String,
): ValidatedOcrNarrationLocator {
    if (stored.isNullOrBlank()) return ValidatedOcrNarrationLocator(null, false)
    if (revision == null || !stored.startsWith(prefix)) return ValidatedOcrNarrationLocator(null, true)
    val value = stored.removePrefix(prefix)
    val separator = value.indexOf(':')
    if (separator != 64 || value.substring(0, separator) != revision) {
        return ValidatedOcrNarrationLocator(null, true)
    }
    return value.substring(separator + 1).takeIf { it.isNotBlank() }
        ?.let { ValidatedOcrNarrationLocator(it, false) }
        ?: ValidatedOcrNarrationLocator(null, true)
}

internal fun validateOcrNarrationLocator(stored: String?, revision: String?): ValidatedOcrNarrationLocator =
    validateOcrNarrationLocator(stored, revision, OcrNarrationLocatorPrefix)

internal fun validateScanNarrationLocator(stored: String?, revision: String?): ValidatedOcrNarrationLocator =
    if (revision != null || stored?.startsWith(OcrNarrationLocatorFamilyPrefix) == true) {
        validateOcrNarrationLocator(stored, revision, ScanOcrNarrationLocatorPrefix)
    } else {
        ValidatedOcrNarrationLocator(stored, false)
    }

internal suspend fun persistNarrationCheckpoint(
    database: CaesuravoDatabase,
    books: BookRepository,
    sessions: ReadingSessionRepository,
    bookId: Long,
    utterance: SpeechUtterance,
    ocr: Boolean,
    readingTime: ReadingTimeCheckpoint?,
    ocrRevision: String? = null,
) {
    val locator = requireNotNull(utterance.resumeCfi)
    val storedLocator = if (ocr || ocrRevision != null) encodeOcrNarrationLocator(requireNotNull(ocrRevision) {
        "OCR text revision is required for narration checkpoints"
    }, locator, scan = !ocr) else locator
    database.withTransaction {
        readingTime?.let {
            sessions.recordCheckpoint(bookId, it.syncId, it.startedAt, it.endedAt, it.durationSeconds, it.listenedSeconds)
        }
        books.recordNarrationCheckpoint(bookId, storedLocator, utterance.progressOrder, utterance.mayAdvanceFurthest, ocr)
    }
}

private const val OcrNarrationLocatorFamilyPrefix = "caesuravo-ocr-"
private const val OcrNarrationLocatorPrefix = "caesuravo-ocr-v1:"
private const val ScanOcrNarrationLocatorPrefix = "caesuravo-ocr-v2:"
private val OcrRevisionPattern = Regex("[0-9a-f]{64}")
