package com.kt.caesuravo.feature.library

import android.content.Context
import androidx.work.*
import com.kt.caesuravo.core.database.model.Book
import com.kt.caesuravo.core.database.model.BookFileAvailability
import com.kt.caesuravo.core.database.model.BookFormat
import com.kt.caesuravo.core.database.repository.BookRepository
import com.kt.caesuravo.core.filesystem.StorageRoots
import com.kt.caesuravo.core.resources.R
import com.kt.caesuravo.core.resources.LocalizedException
import com.kt.caesuravo.format.ocr.BookRecognition
import com.kt.caesuravo.format.ocr.OcrModel
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal enum class PreparationState { WAITING, RECOGNIZING, READY, FAILED, CANCELLED }

/** WorkManager persists one local PDF OCR request per book. */
@Singleton
class OfflinePreparation @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val books: BookRepository,
    private val roots: StorageRoots,
) {
    private val manager get() = WorkManager.getInstance(context)
    val jobs get() = manager.getWorkInfosByTagFlow(PreparationTag)

    suspend fun enqueue(selected: List<Book>, model: OcrModel) = withContext(Dispatchers.IO) {
        for (book in selected.filter { it.format == BookFormat.PDF && it.fileAvailability == BookFileAvailability.LOCAL }) {
            if (book.filePath.isBlank() || !roots.resolve(book.filePath).isFile) continue
            manager.enqueueUniqueWork(workName(book.id), ExistingWorkPolicy.KEEP, request(book, model)).await()
        }
    }

    suspend fun cancel(book: Book, hash: String = book.fileHash) {
        manager.cancelUniqueWork(workName(book.id)).await()
        BookRecognition.stop(context, hash)
    }

    suspend fun prepare(id: Long, syncId: String, hash: String, modelId: String?): String? = withContext(Dispatchers.IO) {
        val book = currentBook(id, syncId, hash)
        val model = modelId?.let { OcrModel.byId(it) ?: throw LocalizedException(R.string.reader_error_file_unavailable) }
        if (book.format != BookFormat.PDF || book.filePath.isBlank() || !roots.resolve(book.filePath).isFile) {
            throw LocalizedException(R.string.reader_error_file_missing)
        }
        currentCoroutineContext().ensureActive()
        BookRecognition.start(context, roots.resolve(book.filePath), hash, model ?: return@withContext null, 0, title = book.title)
        hash
    }

    private suspend fun currentBook(id: Long, syncId: String, hash: String): Book =
        books.findActiveBySyncIdOrHash(syncId, hash)?.takeIf { it.id == id && it.syncId == syncId && it.fileHash == hash }
            ?: throw LocalizedException(R.string.reader_error_file_unavailable)

    companion object {
        internal const val PreparationTag = "caesuravo-offline-preparation"
        internal const val BookTagPrefix = "prepare-book:"
        internal const val HashTagPrefix = "prepare-hash:"
        internal const val ModelTagPrefix = "prepare-model:"
        internal const val KeyId = "bookId"
        internal const val KeySync = "syncId"
        internal const val KeyHash = "hash"
        internal const val KeyModel = "model"
        internal const val KeyOcrHash = "ocrHash"
        internal const val KeyError = "errorResource"
        private fun workName(id: Long) = "caesuravo-prepare-$id"

        internal fun request(book: Book, model: OcrModel): OneTimeWorkRequest {
            val ocr = model.takeIf { book.format == BookFormat.PDF }
            return OneTimeWorkRequestBuilder<OfflinePreparationWorker>()
                .keepResultsForAtLeast(30, TimeUnit.DAYS)
                .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
                .setInputData(workDataOf(KeyId to book.id, KeySync to book.syncId, KeyHash to book.fileHash, KeyModel to ocr?.id))
                .setConstraints(Constraints.Builder().setRequiresStorageNotLow(true).build())
                .addTag(PreparationTag).addTag("$BookTagPrefix${book.id}").addTag("$HashTagPrefix${book.fileHash}")
                .apply { if (ocr != null) {
                    addTag("$ModelTagPrefix${ocr.id}")
                    addTag(BookRecognition.modelTag(ocr))
                    addTag(BookRecognition.PreparationTag)
                    addTag(BookRecognition.preparationTag(book.fileHash))
                } }.build()
        }
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface OfflinePreparationEntryPoint { fun offlinePreparation(): OfflinePreparation }

class OfflinePreparationWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val preparer = EntryPointAccessors.fromApplication(applicationContext, OfflinePreparationEntryPoint::class.java).offlinePreparation()
        return try {
            val hash = preparer.prepare(inputData.getLong(OfflinePreparation.KeyId, -1),
                inputData.getString(OfflinePreparation.KeySync).orEmpty(), inputData.getString(OfflinePreparation.KeyHash).orEmpty(),
                inputData.getString(OfflinePreparation.KeyModel))
            Result.success(workDataOf(OfflinePreparation.KeyOcrHash to hash))
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: LocalizedException) { Result.failure(workDataOf(OfflinePreparation.KeyError to "missingFile")) }
        catch (_: Exception) { Result.failure(workDataOf(OfflinePreparation.KeyError to "failed")) }
    }
}

internal fun preparationState(job: WorkInfo, recognition: List<WorkInfo>, legacy: WorkInfo? = null): PreparationState = when (job.state) {
    WorkInfo.State.CANCELLED -> PreparationState.CANCELLED
    WorkInfo.State.FAILED -> PreparationState.FAILED
    WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> PreparationState.WAITING
    WorkInfo.State.RUNNING -> PreparationState.RECOGNIZING
    WorkInfo.State.SUCCEEDED -> {
        val hash = job.outputData.getString(OfflinePreparation.KeyOcrHash)
        if (hash == null) PreparationState.READY else {
            val ocr = recognition.lastOrNull { BookRecognition.bookTag(hash) in it.tags } ?: legacy
            when (ocr?.state) {
                WorkInfo.State.SUCCEEDED -> PreparationState.READY
                WorkInfo.State.FAILED -> PreparationState.FAILED
                WorkInfo.State.CANCELLED -> PreparationState.CANCELLED
                WorkInfo.State.RUNNING -> PreparationState.RECOGNIZING
                else -> PreparationState.WAITING
            }
        }
    }
}
