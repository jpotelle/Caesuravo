package com.kt.caesuravo.feature.library

import com.kt.caesuravo.core.database.model.isCurrentlyReading
import com.kt.caesuravo.core.database.model.isFinishedNow
import com.kt.caesuravo.core.database.model.usesAutomaticCompletionThreshold
import com.kt.caesuravo.core.database.model.isActiveForReading
import com.kt.caesuravo.core.database.model.isFinished
import com.kt.caesuravo.core.database.model.hasStartedReading
import com.kt.caesuravo.core.database.model.shownReadingPercent
import com.kt.caesuravo.core.common.IncomingBookFiles
import com.kt.caesuravo.core.resources.UiText
import com.kt.caesuravo.core.resources.R
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kt.caesuravo.core.common.DispatcherProvider
import com.kt.caesuravo.core.common.Hashing
import com.kt.caesuravo.core.common.ParsedQuote
import com.kt.caesuravo.core.common.QuoteParser
import com.kt.caesuravo.core.common.quoteMatchKey
import com.kt.caesuravo.core.common.runCatchingCancellable
import com.kt.caesuravo.core.database.model.normalizedBookTag
import com.kt.caesuravo.core.database.dao.AnnotationDao
import com.kt.caesuravo.core.database.dao.ShelfDao
import com.kt.caesuravo.core.database.dao.VocabularyCardDao
import com.kt.caesuravo.core.database.model.Annotation
import com.kt.caesuravo.core.database.model.AnnotationType
import com.kt.caesuravo.core.database.model.Book
import com.kt.caesuravo.core.database.model.BookFileAvailability
import com.kt.caesuravo.core.database.model.BookFormat
import com.kt.caesuravo.core.database.model.PhysicalBookOwnership
import com.kt.caesuravo.core.database.model.ReadingSession
import com.kt.caesuravo.core.database.model.Shelf
import com.kt.caesuravo.core.database.repository.AnnotationRepository
import com.kt.caesuravo.core.database.repository.BookRepository
import com.kt.caesuravo.core.database.repository.ReadingSessionRepository
import com.kt.caesuravo.core.database.repository.ShelfRepository
import com.kt.caesuravo.core.database.repository.VocabularyCardRepository
import com.kt.caesuravo.core.database.repository.WordLookupStatRepository
import com.kt.caesuravo.core.datastore.settings.DefaultCoverSource
import com.kt.caesuravo.core.datastore.settings.SettingsRepository
import com.kt.caesuravo.core.datastore.settings.SettingsRegistry
import com.kt.caesuravo.core.datastore.settings.SettingsSnapshot
import com.kt.caesuravo.core.datastore.settings.ReadingToolsRepository
import com.kt.caesuravo.core.datastore.settings.SmartShelf
import java.time.LocalDate
import com.kt.caesuravo.core.filesystem.BookFileImporter
import com.kt.caesuravo.core.filesystem.ResolvedBooks
import com.kt.caesuravo.core.filesystem.CoverImages
import com.kt.caesuravo.core.filesystem.StorageRoots
import com.kt.caesuravo.core.homelibrary.HomeLibraryStatus
import com.kt.caesuravo.core.homelibrary.HomeLibrarySync
import com.kt.caesuravo.format.pdf.PdfPasswordProtectedException
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.NonCancellable

/** Result of one import batch, still kept for the final Snackbar summary. */
data class ImportSummary(val imported: Int, val duplicates: Int, val unsupported: Int, val failed: Int)

data class BookCleanupProgress(val bookId: Long, val fraction: Float?)
data class BookCleanupResult(val bookId: Long, val originalSizeBytes: Long, val cleanedSizeBytes: Long)

enum class ImportRowStatus { QUEUED, COPYING, PARSING, IMPORTED, DUPLICATE, UNSUPPORTED, FAILED }

private data class QuoteImportResult(val added: Int, val skipped: Int)

private const val QuoteLocatorPrefix = "quote"
private const val GoodreadsQuoteLocatorPrefix = "goodreads-quote"

sealed interface BookDetailMessage {
    data object METADATA_SAVED : BookDetailMessage
    data object RATING_SAVED : BookDetailMessage
    data object COVER_UPDATED : BookDetailMessage
    data object COVER_REMOVED : BookDetailMessage
    data object COVER_FAILED : BookDetailMessage
    data object SOURCE_REPLACED : BookDetailMessage
    data object CLEANED : BookDetailMessage
    data object NOTHING_TO_CLEAN : BookDetailMessage
    data object SOURCE_DUPLICATE : BookDetailMessage
    data object SOURCE_UNSUPPORTED : BookDetailMessage
    data object SOURCE_FAILED : BookDetailMessage
    data class QUOTES_IMPORTED(val added: Int, val skipped: Int) : BookDetailMessage
    data object MARKED_FINISHED : BookDetailMessage
    data object GOODREADS_APPLIED : BookDetailMessage
    data class GOODREADS_APPLIED_WITH_QUOTES(val quotesAdded: Int, val quotesSkipped: Int) : BookDetailMessage
    data object GOODREADS_COVER_FAILED : BookDetailMessage
    data object GOODREADS_QUOTES_FAILED : BookDetailMessage
    data object GOODREADS_FAILED : BookDetailMessage
    data object READING_STATS_RESET : BookDetailMessage
    data object QUEUE_FULL : BookDetailMessage
    data object READING_STATS_RESET_FAILED : BookDetailMessage
}

data class ImportProgressRow(
    val id: String,
    val fileName: String,
    val status: ImportRowStatus,
)

data class ImportProgressState(
    val rows: List<ImportProgressRow> = emptyList(),
    val isRunning: Boolean = false,
) {
    val summary: ImportSummary
        get() = rows.summarize()
}

enum class LibrarySort { IMPORT_DATE, TITLE, AUTHOR, LAST_READ, LAST_LISTENED, PROGRESS }

enum class LibrarySortDirection { ASCENDING, DESCENDING }

enum class LibraryFilter { ALL, READING, LISTENED, FINISHED, NOT_STARTED, PAUSED, DNF }

enum class LibraryGroupBy { NONE, AUTHOR, SERIES, SERIES_FOLDERS }

enum class LibraryViewMode { THUMBNAILS, LIST }

data class LibraryControls(
    val query: String = "",
    val sort: LibrarySort = LibrarySort.IMPORT_DATE,
    val sortDirection: LibrarySortDirection = LibrarySortDirection.DESCENDING,
    val filter: LibraryFilter = LibraryFilter.ALL,
    val groupBy: LibraryGroupBy = LibraryGroupBy.NONE,
    val viewMode: LibraryViewMode = LibraryViewMode.THUMBNAILS,
)

data class LibraryUiState(
    val books: List<Book> = emptyList(),
    val allBooks: List<Book> = emptyList(),
    val controls: LibraryControls = LibraryControls(),
)

@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val bookRepository: BookRepository,
    private val annotationRepository: AnnotationRepository,
    private val readingSessionRepository: ReadingSessionRepository,
    private val physicalReadingTimerController: PhysicalReadingTimerController,
    private val wordLookupStatRepository: WordLookupStatRepository,
    private val bookFileImporter: BookFileImporter,
    private val shelfRepository: ShelfRepository,
    private val vocabularyCardRepository: VocabularyCardRepository,
    private val settingsRepository: SettingsRepository,
    private val readingTools: ReadingToolsRepository,
    private val resolvedBooks: ResolvedBooks,
    private val goodreadsMetadataFetcher: GoodreadsMetadataFetcher,
    private val coverImageFetcher: CoverImageFetcher,
    private val dispatchers: DispatcherProvider,
    private val vocabularyCardDao: VocabularyCardDao,
    private val annotationDao: AnnotationDao,
    private val incomingBookFiles: IncomingBookFiles,
    homeLibrarySync: HomeLibrarySync,
    private val storageRoots: StorageRoots,
    private val recentlyDeletedAutoPurge: RecentlyDeletedAutoPurge,
    @param:ApplicationContext private val appContext: Context,
) : ViewModel() {

    /** Whether the Home Library mirror can reach Home Library; Offline books says so quietly when it cannot. */
    val homeLibraryStatus: StateFlow<HomeLibraryStatus> = homeLibrarySync.status

    private val controls = MutableStateFlow(LibraryControls())

    /** Active books with absolute paths, shared app-wide through [ResolvedBooks]. */
    val libraryBooks: StateFlow<List<Book>> =
        resolvedBooks.all.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** What can be read here: the Books screen and series folders list only these. */
    val readableBooks: StateFlow<List<Book>> = libraryBooks
        .map { books -> books.filterNot { it.format.isOffline } }
        .flowOn(dispatchers.default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Books read outside the app, most recently finished (or started, or added) first. */
    val offlineBooks: StateFlow<List<Book>> = libraryBooks
        .map { books ->
            books.filter { it.format.isOffline }.sortedByDescending { it.finishedReadingAt ?: it.startedReadingAt ?: it.createdAt }
        }
        .flowOn(dispatchers.default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val finishedThreshold: Flow<Float> = settingsRepository.snapshot
        .map { it.finishedFraction }
        .distinctUntilChanged()

    /** The reading position that counts as the end of a book (Settings, 98% by default). */
    val finishedFraction: StateFlow<Float> = finishedThreshold
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DefaultFinishedFraction)

    val yearlyBooksGoal: StateFlow<Int> = settingsRepository.snapshot
        .map { it.yearlyBooksGoal }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    private val librarySelection = LibrarySelection()
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val listeningOrder = controls
        .map { it.filter == LibraryFilter.LISTENED || it.sort == LibrarySort.LAST_LISTENED }
        .distinctUntilChanged()
        .flatMapLatest { needed ->
            if (needed) readingSessionRepository.observeListeningOrder() else flowOf(emptyList())
        }.distinctUntilChanged()

    private val listState = combine(
        libraryBooks,
        controls,
        finishedThreshold,
        listeningOrder,
    ) { books, controls, finishedThreshold, listened ->
        LibraryUiState(
            allBooks = books,
            // Books read outside the app live on their own screen; the library is what can be opened here. Filtered
            // here rather than by combining [readableBooks], which would run this whole pass twice per change.
            books = librarySelection.select(books, controls, finishedThreshold, listened),
            controls = controls,
        )
    }
        .flowOn(dispatchers.default)

    val uiState: StateFlow<LibraryUiState> =
        listState.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LibraryUiState())

    fun observeBook(bookId: Long): StateFlow<Book?> = libraryBooks
        .map { books -> books.firstOrNull { it.id == bookId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _importSummary = MutableStateFlow<ImportSummary?>(null)
    val importSummary: StateFlow<ImportSummary?> = _importSummary

    private val _importProgress = MutableStateFlow<ImportProgressState?>(null)
    val importProgress: StateFlow<ImportProgressState?> = _importProgress

    private val _bookDetailMessage = MutableStateFlow<BookDetailMessage?>(null)
    val bookDetailMessage: StateFlow<BookDetailMessage?> = _bookDetailMessage
    private val _cleanupProgress = MutableStateFlow<BookCleanupProgress?>(null)
    val cleanupProgress: StateFlow<BookCleanupProgress?> = _cleanupProgress
    private val _cleanupResult = MutableStateFlow<BookCleanupResult?>(null)
    val cleanupResult: StateFlow<BookCleanupResult?> = _cleanupResult

    private val _coverImageDownloadInProgress = MutableStateFlow(false)
    val coverImageDownloadInProgress: StateFlow<Boolean> = _coverImageDownloadInProgress

    /**
     * The search box's text. Compose state rather than a flow value, so the field updates in the same frame as the
     * keystroke: echoing it back through [uiState] (which filters the library off the main thread) let stale text
     * overwrite new typing and made the cursor jump.
     */
    var searchText by mutableStateOf("")
        private set

    fun updateQuery(query: String) {
        searchText = query
        controls.update { it.copy(query = query) }
    }

    fun updateSort(sort: LibrarySort) {
        controls.update { controls ->
            if (controls.sort == sort) {
                controls.copy(sortDirection = controls.sortDirection.toggled())
            } else {
                controls.copy(sort = sort, sortDirection = if (sort == LibrarySort.LAST_LISTENED)
                    LibrarySortDirection.DESCENDING else LibrarySortDirection.ASCENDING)
            }
        }
    }

    fun updateFilter(filter: LibraryFilter) {
        controls.update { it.copy(filter = filter) }
    }

    fun updateGroupBy(groupBy: LibraryGroupBy) {
        controls.update { it.copy(groupBy = groupBy) }
    }

    fun updateViewMode(viewMode: LibraryViewMode) {
        controls.update { it.copy(viewMode = viewMode) }
        viewModelScope.launch {
            settingsRepository.update(SettingsRegistry.LibraryViewMode, viewMode.name)
        }
    }

    /** Moves a book to Recently deleted. Finishes even when the calling screen closes straight away. */
    fun deleteBook(bookId: Long) {
        viewModelScope.launch {
            withContext(NonCancellable) {
                bookRepository.softDelete(bookId)
            }
        }
    }

    /** Permanently deletes a recently deleted book and its local files. */
    fun deletePermanently(bookId: Long) {
        viewModelScope.launch {
            withContext(NonCancellable) {
                recentlyDeletedAutoPurge.purgeBook(bookId) ?: return@withContext
            }
        }
    }

    fun observeAnnotationCount(bookId: Long): Flow<Int> = annotationRepository.observeCountForBook(bookId)

    val recentlyDeletedBooks: StateFlow<List<Book>> = bookRepository.observeDeleted()
        .withAbsolutePaths()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun restoreBook(bookId: Long) {
        viewModelScope.launch { bookRepository.restore(bookId) }
    }

    val shelves: StateFlow<List<Shelf>> = shelfRepository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val smartShelfBooks = libraryBooks.map { books ->
        books.sortedBy { it.title.lowercase() }
    }.flowOn(dispatchers.default)

    internal val smartShelfItems = observeSmartShelfItems(
        books = smartShelfBooks,
        definitions = readingTools.smartShelves,
        notes = annotationRepository::observePersonalNotesBookIds,
        threshold = finishedThreshold,
        clock = kotlinx.coroutines.flow.flow {
            while (true) { emit(System.currentTimeMillis()); kotlinx.coroutines.delay(60_000) }
        },
    ).flowOn(dispatchers.default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val finishByDates = readingTools.plans.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    internal suspend fun saveSmartShelf(shelf: SmartShelf) = readingTools.saveShelf(shelf)
    internal suspend fun deleteSmartShelf(id: String) = readingTools.deleteShelf(id)
    suspend fun setFinishBy(syncId: String, date: LocalDate?) = readingTools.setFinishBy(syncId, date)

    internal suspend fun bulkAction(ids: Set<Long>, action: BulkLibraryAction): BulkLibraryResult = withContext(dispatchers.io) {
        var completed = 0
        var failed = 0
        var skipped = 0
        for (id in ids) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val outcome = runCatchingCancellable {
                val book = bookRepository.getById(id)
                if (book == null || libraryBooks.value.none { it.id == id }) return@runCatchingCancellable false
                when (action) {
                    is BulkLibraryAction.AddToShelf -> { shelfRepository.addBookToShelf(id, action.shelfId); true }
                    is BulkLibraryAction.AddTags -> { bookRepository.addTags(id, action.tags); true }
                }
            }
            when {
                outcome.isFailure -> failed++
                outcome.getOrDefault(false) -> completed++
                else -> skipped++
            }
        }
        BulkLibraryResult(completed, failed, skipped)
    }

    val landscapeTwoColumnLayout: StateFlow<Boolean> = settingsRepository.snapshot
        .map { it.landscapeTwoColumnLayout }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    /** Queued books in queue order (earliest added = next up), taken from the library already in memory. */
    val readNextQueue: StateFlow<List<Book>> = libraryBooks
        .map { books -> books.filter { it.readNextAddedAt != null }.sortedWith(compareByDescending<Book> { it.readNextPinned }.thenBy { it.readNextAddedAt }) }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun observeBooksForShelf(shelfId: Long): StateFlow<List<Book>> = shelfRepository.observeBooksForShelf(shelfId)
        .withAbsolutePaths()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun observeShelvesForBook(bookId: Long): StateFlow<List<Shelf>> = shelfRepository.observeShelvesForBook(bookId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Books per shelf id, for the Shelves list: one query for every row instead of one per row. */
    val shelfBookCounts: StateFlow<Map<Long, Int>> = shelfRepository.observeShelfBookCounts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    fun observeShelf(shelfId: Long): StateFlow<Shelf?> = shelves
        .map { list -> list.firstOrNull { it.id == shelfId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun createShelf(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch { shelfRepository.create(trimmed) }
    }

    fun deleteShelf(shelfId: Long) {
        viewModelScope.launch { shelfRepository.delete(shelfId) }
    }

    fun addBookToShelf(bookId: Long, shelfId: Long) {
        viewModelScope.launch { shelfRepository.addBookToShelf(bookId, shelfId) }
    }

    fun removeBookFromShelf(bookId: Long, shelfId: Long) {
        viewModelScope.launch { shelfRepository.removeBookFromShelf(bookId, shelfId) }
    }

    private val readNextBumpedEvents = MutableSharedFlow<List<Book>>(extraBufferCapacity = 1)

    /** Books that left "Read next" because queueing another went past its cap. */
    val readNextBumped: SharedFlow<List<Book>> = readNextBumpedEvents.asSharedFlow()

    fun setReadNext(bookId: Long, queued: Boolean) {
        viewModelScope.launch {
            val capacity = settingsRepository.observe(SettingsRegistry.ReadNextCapacity).first()
            val bumped = try { bookRepository.setReadNext(bookId, queued, capacity) }
            catch (_: com.kt.caesuravo.core.database.repository.ReadNextQueueFullException) {
                _bookDetailMessage.value = BookDetailMessage.QUEUE_FULL
                return@launch
            }
            if (bumped.isNotEmpty()) readNextBumpedEvents.emit(bumped)
        }
    }

    fun updateMetadata(bookId: Long, title: String, author: String, series: String, seriesNumber: String, description: String, tagsCsv: String) {
        val normalizedTitle = title.trim()
        if (normalizedTitle.isBlank()) return
        viewModelScope.launch {
            bookRepository.updateMetadata(
                id = bookId,
                title = normalizedTitle,
                author = author.trim().ifBlank { null },
                series = series.trim().ifBlank { null },
                seriesNumber = seriesNumber.trim().ifBlank { null },
                description = description.trim().ifBlank { null },
                tagsCsv = tagsCsv,
            )
            _bookDetailMessage.value = BookDetailMessage.METADATA_SAVED
        }
    }

    fun updateReadingDates(bookId: Long, startedAt: Long?, finishedAt: Long?) {
        viewModelScope.launch { bookRepository.updateReadingDates(bookId, startedAt, finishedAt) }
    }

    fun updateRating(bookId: Long, rating: Float) {
        val normalizedRating = ((rating * 2f).roundToInt() / 2f).coerceIn(0f, 5f)
        viewModelScope.launch {
            bookRepository.updateRating(bookId, normalizedRating)
            _bookDetailMessage.value = BookDetailMessage.RATING_SAVED
        }
    }

    private val _goodreadsImport = MutableStateFlow<GoodreadsImportState>(GoodreadsImportState.Idle)
    val goodreadsImport: StateFlow<GoodreadsImportState> = _goodreadsImport
    private var goodreadsImportJob: Job? = null

    /** Fetches [link] and pauses on a preview; applying still uses the same import path after confirmation. */
    fun importFromGoodreads(bookId: Long, link: String) {
        if (_goodreadsImport.value is GoodreadsImportState.Working) return
        _goodreadsImport.value = GoodreadsImportState.Working(GoodreadsImportStep.FETCHING_BOOK)
        goodreadsImportJob = viewModelScope.launch {
            when (val result = goodreadsMetadataFetcher.fetch(link)) {
                is GoodreadsFetchResult.Failure -> _goodreadsImport.value = GoodreadsImportState.Failed(result.error)
                is GoodreadsFetchResult.Success -> {
                    _goodreadsImport.value = GoodreadsImportState.Working(GoodreadsImportStep.FETCHING_QUOTES)
                    val quotes = result.metadata.workId?.let { id ->
                        goodreadsMetadataFetcher.fetchQuotes(id) { progress ->
                            _goodreadsImport.value = GoodreadsImportState.Working(GoodreadsImportStep.FETCHING_QUOTES, progress)
                        }
                    }
                    prepareGoodreadsPreview(result.metadata, quotes)
                }
            }
        }
    }

    /** What the in-app Goodreads browser captured: previewed like a direct import, with the quotes it already read. */
    fun importFromGoodreadsCapture(bookId: Long, metadata: GoodreadsBookMetadata, quotes: List<ParsedQuote>?) {
        if (_goodreadsImport.value is GoodreadsImportState.Working) return
        _goodreadsImport.value = GoodreadsImportState.Working(GoodreadsImportStep.DETECTING_LANGUAGES)
        goodreadsImportJob = viewModelScope.launch { prepareGoodreadsPreview(metadata, quotes) }
    }

    private suspend fun prepareGoodreadsPreview(metadata: GoodreadsBookMetadata, quotes: List<ParsedQuote>?) {
        _goodreadsImport.value = GoodreadsImportState.Working(GoodreadsImportStep.DETECTING_LANGUAGES)
        val languages = quotes?.let {
            withContext(dispatchers.default) {
                detectGoodreadsQuoteLanguages(it, onProgress = { progress ->
                    _goodreadsImport.value = GoodreadsImportState.Working(GoodreadsImportStep.DETECTING_LANGUAGES, progress)
                })
            }
        }
        _goodreadsImport.value = GoodreadsImportState.Preview(metadata, languages)
    }

    fun applyPendingGoodreads(bookId: Long, options: GoodreadsImportOptions = GoodreadsImportOptions()) {
        val preview = _goodreadsImport.value as? GoodreadsImportState.Preview ?: return
        if (!options.hasAnySelection) return
        val selectedQuotes = preview.quoteLanguages?.quotesFor(options.quoteLanguageTag).orEmpty()
        if (options.quotes && selectedQuotes.isEmpty()) return
        _goodreadsImport.value = GoodreadsImportState.Working(
            step = GoodreadsImportStep.FETCHING_COVER_AND_QUOTES,
            quoteProgress = selectedQuotes
                .takeIf { options.quotes }
                ?.size
                ?.let { GoodreadsQuoteProgress(processed = it, total = it) },
        )
        goodreadsImportJob = viewModelScope.launch {
            _bookDetailMessage.value = withContext(dispatchers.io) {
                applyGoodreadsInLibrary(
                    bookId = bookId,
                    metadata = preview.metadata,
                    options = options,
                    selectedQuotes = selectedQuotes,
                )
            }
            _goodreadsImport.value = GoodreadsImportState.Done
        }
    }

    fun dismissGoodreadsImport() {
        goodreadsImportJob?.cancel()
        goodreadsImportJob = null
        _goodreadsImport.value = GoodreadsImportState.Idle
    }

    fun useCover(bookId: Long, source: CoverSource) {
        viewModelScope.launch {
            _bookDetailMessage.value = withContext(dispatchers.io) { useCoverInLibrary(bookId, source) }
        }
    }

    fun resetReadingStats(bookId: Long) {
        viewModelScope.launch {
            _bookDetailMessage.value = withContext(dispatchers.io) {
                runCatchingCancellable {
                    bookRepository.resetReadingStats(bookId)
                    BookDetailMessage.READING_STATS_RESET
                }.getOrElse { BookDetailMessage.READING_STATS_RESET_FAILED }
            }
        }
    }

    /** [announce] posts the detail-screen snackbar; the library grid shows its own instead. */
    fun markFinished(bookId: Long, announce: Boolean = true) {
        viewModelScope.launch {
            bookRepository.markFinished(bookId)
            if (announce) _bookDetailMessage.value = BookDetailMessage.MARKED_FINISHED
        }
    }

    fun replaceSource(bookId: Long, contentResolver: ContentResolver, uri: Uri) {
        viewModelScope.launch {
            _bookDetailMessage.value = withContext(dispatchers.io) {
                replaceSourceInLibrary(bookId, contentResolver, uri)
            }
        }
    }

    suspend fun inspectBookCleanup(bookId: Long): com.kt.caesuravo.format.epub.EpubCleanupInventory = withContext(dispatchers.io) {
        val book = requireNotNull(bookRepository.getById(bookId))
        require(book.format == BookFormat.EPUB && book.fileAvailability == BookFileAvailability.LOCAL)
        val context = kotlinx.coroutines.currentCoroutineContext()
        com.kt.caesuravo.format.epub.EpubCleanup.inspect(storageRoots.resolve(book.filePath)) { context.ensureActive() }
    }

    fun dismissCleanupResult(bookId: Long) {
        val result = _cleanupResult.value
        if (result?.bookId == bookId) _cleanupResult.compareAndSet(result, null)
    }

    fun cleanUpBook(bookId: Long, options: com.kt.caesuravo.format.epub.EpubCleanupOptions) {
        if (!options.hasSelection) return
        if (!_cleanupProgress.compareAndSet(null, BookCleanupProgress(bookId, null))) return
        _cleanupResult.value = null
        viewModelScope.launch {
            try {
                _bookDetailMessage.value = withContext(dispatchers.io) {
                        val book = bookRepository.getById(bookId) ?: return@withContext BookDetailMessage.SOURCE_FAILED
                        if (book.format != BookFormat.EPUB || book.fileAvailability != BookFileAvailability.LOCAL) {
                            return@withContext BookDetailMessage.SOURCE_UNSUPPORTED
                        }
                        val destination = File(storageRoots.booksDir, "${java.util.UUID.randomUUID()}.epub")
                        var installed = false
                        try {
                            val cleanupContext = kotlinx.coroutines.currentCoroutineContext()
                            val source = storageRoots.resolve(book.filePath)
                            val originalSizeBytes = source.length()
                            val removed = com.kt.caesuravo.format.epub.EpubCleanup.clean(source, destination, options,
                                onProgress = { completed, total ->
                                    _cleanupProgress.value = BookCleanupProgress(bookId, completed.toFloat() / total.coerceAtLeast(1))
                                }, checkCancelled = { cleanupContext.ensureActive() })
                            if (removed == 0) return@withContext BookDetailMessage.NOTHING_TO_CLEAN
                            // The original is retained, so only resolve its position when a copy actually changed.
                            val restoredLocator = com.kt.caesuravo.format.epub.EpubCleanupPosition.capture(source, book.lastLocator) {
                                cleanupContext.ensureActive()
                            }
                            installed = bookRepository.attachCleanedSource(bookId, book.fileHash,
                                storageRoots.relativize(destination), com.kt.caesuravo.core.common.Hashing.sha256(destination.inputStream()), restoredLocator)
                            if (installed) {
                                _cleanupResult.value = BookCleanupResult(bookId, originalSizeBytes, destination.length())
                                BookDetailMessage.CLEANED
                            } else BookDetailMessage.SOURCE_FAILED
                        } catch (failure: Exception) {
                            if (failure is kotlinx.coroutines.CancellationException) throw failure
                            BookDetailMessage.SOURCE_FAILED
                        } finally {
                            if (!installed) destination.delete()
                        }
                }.takeUnless { it == BookDetailMessage.CLEANED }
            } finally {
                _cleanupProgress.value = null
            }
        }
    }

    fun replaceCover(bookId: Long, contentResolver: ContentResolver, uri: Uri) {
        viewModelScope.launch {
            _bookDetailMessage.value = withContext(dispatchers.io) { replaceCoverInLibrary(bookId, contentResolver, uri) }
        }
    }

    internal fun replaceCoverFromWeb(bookId: Long, request: CoverImageRequest) {
        if (_coverImageDownloadInProgress.value) return
        _coverImageDownloadInProgress.value = true
        viewModelScope.launch {
            try {
                _bookDetailMessage.value = withContext(dispatchers.io) { replaceCoverFromWebInLibrary(bookId, request) }
            } finally {
                _coverImageDownloadInProgress.value = false
            }
        }
    }

    fun removeCover(bookId: Long) {
        viewModelScope.launch {
            _bookDetailMessage.value = withContext(dispatchers.io) { removeCoverFromLibrary(bookId) }
        }
    }

    fun importQuotes(bookId: Long, quotesText: String) {
        viewModelScope.launch {
            val quotes = withContext(dispatchers.default) {
                QuoteParser.parse(quotesText)
            }
            if (quotes.isEmpty()) return@launch

            val result = withContext(dispatchers.io) { addGoodreadsQuotes(bookId, quotes) }
            _bookDetailMessage.value = BookDetailMessage.QUOTES_IMPORTED(result.added, result.skipped)
        }
    }

    /** A quote as a "popular" underline: the reader finds [ParsedQuote.quoteText] in the book and draws it there. */
    private fun ParsedQuote.toPopularHighlight(
        bookId: Long,
        index: Int,
        now: Long,
        locatorPrefix: String = QuoteLocatorPrefix,
    ): Annotation = Annotation(
        id = 0,
        bookId = bookId,
        type = AnnotationType.UNDERLINE,
        colorKey = "popular",
        locator = "$locatorPrefix:$index:${UUID.randomUUID()}",
        chapterTitle = sourceTitle ?: author,
        chapterHref = null,
        selectedText = quoteText,
        readerNote = "$highlightsCount highlights",
        createdAt = now,
        updatedAt = now,
    )

    fun importQuotesFromFile(bookId: Long, contentResolver: ContentResolver, uri: Uri) {
        viewModelScope.launch {
            val text = withContext(dispatchers.io) {
                try {
                    contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Throwable) {
                    null
                }
            } ?: return@launch
            importQuotes(bookId, text)
        }
    }

    fun onBookDetailMessageShown() {
        _bookDetailMessage.value = null
    }

    fun onImportSummaryShown() {
        _importSummary.value = null
    }

    fun onImportProgressDismissed() {
        if (_importProgress.value?.isRunning == false) {
            _importProgress.value = null
        }
    }

    fun importFiles(contentResolver: ContentResolver, uris: List<Uri>) {
        viewModelScope.launch {
            val candidates = uris.map { uri -> ImportCandidate(uri, displayNameOf(contentResolver, uri)) }
            startImportProgress(candidates)
            val results = withContext(dispatchers.io) {
                candidates.map { candidate -> importOne(contentResolver, candidate) }
            }
            _importSummary.value = results.summarize()
            markImportComplete()
        }
    }

    fun importFolder(contentResolver: ContentResolver, treeUri: Uri) {
        viewModelScope.launch {
            val candidates = withContext(dispatchers.io) {
                DocumentFile.fromTreeUri(appContext, treeUri)
                    ?.listFiles()
                    ?.filter { it.isFile }
                    ?.map { doc -> ImportCandidate(doc.uri, doc.name.orEmpty()) }
                    .orEmpty()
            }
            startImportProgress(candidates)
            val results = withContext(dispatchers.io) {
                candidates.map { candidate -> importOne(contentResolver, candidate) }
            }
            _importSummary.value = results.summarize()
            markImportComplete()
        }
    }

    /**
     * Adds a book read outside the app (paper, audiobook or another app's ebook). [onCreated] fires with the new book's id once it lands,
     * so the caller can open its details (e.g. to fetch Goodreads data).
     */
    internal fun addOfflineBook(draft: OfflineBookDraft, onCreated: (Long) -> Unit = {}) {
        if (draft.title.isBlank()) return
        viewModelScope.launch {
            val book = withContext(dispatchers.io) {
                bookRepository.insertOfflineBook(
                    title = draft.title,
                    author = draft.author,
                    format = draft.format,
                    startedAt = draft.startedAt,
                    finishedAt = draft.finishedAt,
                    pageCount = draft.pageCount,
                    currentPage = draft.currentPage,
                    physicalOwnership = draft.physicalOwnership,
                    borrowReturnAt = draft.borrowReturnAt,
                )
            }
            onCreated(book.id)
        }
    }

    fun updateOfflinePages(bookId: Long, pageCount: Int?, currentPage: Int?) {
        viewModelScope.launch { bookRepository.updateOfflinePages(bookId, pageCount, currentPage) }
    }

    internal val physicalReadingTimer get() = physicalReadingTimerController
    internal fun observeReadingSessionsForBook(bookId: Long) = readingSessionRepository.observeForBook(bookId)
    internal fun observePhysicalSessionSummary(bookId: Long) = readingSessionRepository.observePhysicalSummary(bookId)
    internal fun observeRecentPhysicalSessions(bookId: Long, limit: Int, forwardOnly: Boolean = false) =
        readingSessionRepository.observeRecentPhysicalSessions(bookId, limit, forwardOnly)

    internal suspend fun updatePhysicalReadingSessionPages(
        syncId: String,
        startPage: Int,
        endPage: Int,
        pageCount: Int?,
    ) = withContext(dispatchers.io) {
        check(readingSessionRepository.updatePages(syncId, startPage, endPage, pageCount)) {
            "Reading session no longer exists"
        }
    }

    internal suspend fun deletePhysicalReadingSession(bookId: Long, syncId: String) = withContext(dispatchers.io) {
        readingSessionRepository.deletePhysicalSession(bookId, syncId)
        Unit
    }

    internal suspend fun markPhysicalBookReading(bookId: Long) = withContext(dispatchers.io) {
        bookRepository.markPhysicalBookReading(bookId)
    }

    internal suspend fun saveManualPhysicalReadingSession(bookId: Long, syncId: String,
        session: ManualPhysicalReadingSession, updateProgress: Boolean) {
        kotlinx.coroutines.withContext(dispatchers.io) {
            bookRepository.recordPhysicalReadingSession(bookId, syncId, session.startedAt, session.endedAt,
                session.durationSeconds, session.startPage, session.endPage, session.pageCount, updateProgress)
        }
    }

    fun updateOfflineFormat(bookId: Long, format: BookFormat) {
        viewModelScope.launch { bookRepository.updateOfflineFormat(bookId, format) }
    }

    fun updatePhysicalBookLoan(
        bookId: Long,
        ownership: PhysicalBookOwnership,
        borrowReturnAt: Long?,
    ) {
        viewModelScope.launch { bookRepository.updatePhysicalBookLoan(bookId, ownership, borrowReturnAt) }
    }

    private data class ImportCandidate(val uri: Uri, val displayName: String) {
        val id: String = "${uri}#${displayName}"
        val rowName: String = displayName.ifBlank { uri.lastPathSegment.orEmpty() }
    }

    private sealed interface ImportResult {
        val status: ImportRowStatus

        data object Imported : ImportResult {
            override val status = ImportRowStatus.IMPORTED
        }

        data object Duplicate : ImportResult {
            override val status = ImportRowStatus.DUPLICATE
        }

        data object Unsupported : ImportResult {
            override val status = ImportRowStatus.UNSUPPORTED
        }

        data object Failed : ImportResult {
            override val status = ImportRowStatus.FAILED
        }
    }

    private suspend fun importOne(contentResolver: ContentResolver, candidate: ImportCandidate): ImportResult {
        val uri = candidate.uri
        val displayName = candidate.displayName
        // Files opened from a browser or mail app often have no usable extension; their MIME type still says what they are.
        val extension = readableExtension(displayName, contentResolver.getType(uri))
        val format = BookFormat.entries.firstOrNull { it.name.equals(extension, ignoreCase = true) }
            ?: return finishImportRow(candidate.id, ImportResult.Unsupported)
        if (format !in ReadableBookFormats) return finishImportRow(candidate.id, ImportResult.Unsupported)

        var importedFile: File? = null
        var coverFile: File? = null
        return runCatchingCancellable {
            updateImportRow(candidate.id, ImportRowStatus.COPYING)
            val imported = bookFileImporter.import(uri, extension)
            importedFile = imported.file
            updateImportRow(candidate.id, ImportRowStatus.PARSING)
            val metadata = readBookFileMetadata(
                imported.file,
                format,
                displayName,
                appContext.getString(R.string.library_untitled_book),
            )
            coverFile = metadata.coverBytes?.let { bytes -> saveCover(bytes) }

            val book = bookRepository.insertIfNew(
                title = metadata.title,
                author = metadata.author,
                series = metadata.series,
                seriesNumber = metadata.seriesNumber,
                description = metadata.description,
                tagsCsv = metadata.tags.joinToString(",").ifBlank { null },
                coverPath = coverFile?.let { storageRoots.relativize(it) },
                filePath = storageRoots.relativize(imported.file),
                format = format,
                fileHash = imported.sha256,
                gutenbergId = gutenbergBookIdFromFileName(displayName),
            )
            if (book != null) {
                importedFile = null
                coverFile = null
                ImportResult.Imported
            } else {
                ImportResult.Duplicate
            }
        }.getOrElse { error -> if (error is PdfPasswordProtectedException) ImportResult.Unsupported else ImportResult.Failed }
            .also { result ->
                if (result != ImportResult.Imported) {
                    importedFile?.delete()
                    coverFile?.delete()
                }
            }
            .also { result -> updateImportRow(candidate.id, result.status) }
    }

    private suspend fun replaceSourceInLibrary(bookId: Long, contentResolver: ContentResolver, uri: Uri): BookDetailMessage {
        val existingBook = bookRepository.getById(bookId)?.withAbsolutePaths() ?: return BookDetailMessage.SOURCE_FAILED
        val displayName = displayNameOf(contentResolver, uri)
        val extension = readableExtension(displayName, contentResolver.getType(uri))
        val format = BookFormat.entries.firstOrNull { it.name.equals(extension, ignoreCase = true) }
            ?: return BookDetailMessage.SOURCE_UNSUPPORTED
        if (format !in ReadableBookFormats) return BookDetailMessage.SOURCE_UNSUPPORTED

        var importedFile: File? = null
        var coverFile: File? = null
        return runCatchingCancellable {
            val imported = bookFileImporter.import(uri, extension)
            importedFile = imported.file
            val metadata = readBookFileMetadata(
                imported.file,
                format,
                displayName,
                appContext.getString(R.string.library_untitled_book),
            )
            coverFile = metadata.coverBytes?.let { bytes -> saveCover(bytes) }
            val replaced = bookRepository.replaceSource(
                id = bookId,
                title = metadata.title,
                author = metadata.author,
                series = existingBook.series,
                seriesNumber = existingBook.seriesNumber,
                description = metadata.description,
                coverPath = coverFile?.let { storageRoots.relativize(it) },
                filePath = storageRoots.relativize(imported.file),
                format = format,
                fileHash = imported.sha256,
            )
            if (replaced) {
                importedFile = null
                coverFile = null
                // A re-exported calibre file may carry new tags (or a series the book lacked). Merge them in
                // rather than replace, so tags the user added by hand survive.
                val fileSeriesMissing = existingBook.series.isNullOrBlank() && metadata.series != null
                if (metadata.tags.isNotEmpty() || fileSeriesMissing) {
                    bookRepository.getById(bookId)?.let { current ->
                        bookRepository.updateMetadata(
                            id = bookId,
                            title = current.title,
                            author = current.author,
                            series = if (fileSeriesMissing) metadata.series else current.series,
                            seriesNumber = if (fileSeriesMissing) metadata.seriesNumber else current.seriesNumber,
                            description = current.description,
                            tagsCsv = current.tagsCsv.withMergedTags(metadata.tags),
                        )
                    }
                }
                File(existingBook.filePath).delete()
                existingBook.coverPath?.let { File(it).delete() }
                BookDetailMessage.SOURCE_REPLACED
            } else {
                BookDetailMessage.SOURCE_DUPLICATE
            }
        }.getOrElse { error ->
            if (error is PdfPasswordProtectedException) BookDetailMessage.SOURCE_UNSUPPORTED else BookDetailMessage.SOURCE_FAILED
        }
            .also { result ->
                if (result != BookDetailMessage.SOURCE_REPLACED) {
                    importedFile?.delete()
                    coverFile?.delete()
                }
            }
    }

    private suspend fun replaceCoverInLibrary(bookId: Long, contentResolver: ContentResolver, uri: Uri): BookDetailMessage {
        // Root-relative paths throughout: they're compared against the stored alternates, not just deleted.
        val existingBook = bookRepository.getById(bookId) ?: return BookDetailMessage.COVER_FAILED
        var coverFile: File? = null
        return runCatchingCancellable {
            val pickedCover = savePickedCover(contentResolver, uri)
            coverFile = pickedCover
            applyCustomCover(existingBook, pickedCover)
            coverFile = null
            BookDetailMessage.COVER_UPDATED
        }.getOrElse { BookDetailMessage.COVER_FAILED }
            .also { result ->
                if (result != BookDetailMessage.COVER_UPDATED) {
                    coverFile?.delete()
                }
            }
    }

    private suspend fun replaceCoverFromWebInLibrary(bookId: Long, request: CoverImageRequest): BookDetailMessage {
        val existingBook = bookRepository.getById(bookId) ?: return BookDetailMessage.COVER_FAILED
        var coverFile: File? = null
        return runCatchingCancellable {
            val downloaded = coverImageFetcher.fetch(request) ?: error("Cover image could not be downloaded")
            val pickedCover = saveCover(downloaded.bytes, downloaded.extension)
            coverFile = pickedCover
            applyCustomCover(existingBook, pickedCover)
            coverFile = null
            BookDetailMessage.COVER_UPDATED
        }.getOrElse { BookDetailMessage.COVER_FAILED }
            .also { result ->
                if (result != BookDetailMessage.COVER_UPDATED) coverFile?.delete()
            }
    }

    private suspend fun applyCustomCover(existingBook: Book, coverFile: File) {
        val pickedPath = storageRoots.relativize(coverFile)
        bookRepository.updateCover(existingBook.id, pickedPath)
        // A downloaded or picked image becomes "your cover"; Goodreads stays available to switch back to.
        bookRepository.updateCoverAlternates(
            existingBook.id,
            customCoverPath = pickedPath,
            goodreadsCoverPath = existingBook.goodreadsCoverPath,
        )
        listOfNotNull(existingBook.coverPath, existingBook.customCoverPath)
            .distinct()
            .filter { it != existingBook.goodreadsCoverPath }
            .forEach { storageRoots.resolve(it).delete() }
    }

    private suspend fun removeCoverFromLibrary(bookId: Long): BookDetailMessage {
        val existingBook = bookRepository.getById(bookId) ?: return BookDetailMessage.COVER_FAILED
        return runCatchingCancellable {
            val current = existingBook.coverPath
            val custom = existingBook.customCoverPath?.takeIf { it != current }
            val goodreads = existingBook.goodreadsCoverPath?.takeIf { it != current }
            // Fall back to the other stored cover, if there is one, rather than leaving the book bare.
            bookRepository.updateCover(bookId, custom ?: goodreads)
            bookRepository.updateCoverAlternates(bookId, customCoverPath = custom, goodreadsCoverPath = goodreads)
            current?.let { storageRoots.resolve(it).delete() }
            BookDetailMessage.COVER_REMOVED
        }.getOrElse { BookDetailMessage.COVER_FAILED }
    }

    private suspend fun useCoverInLibrary(bookId: Long, source: CoverSource): BookDetailMessage {
        val book = bookRepository.getById(bookId) ?: return BookDetailMessage.COVER_FAILED
        val target = when (source) {
            CoverSource.CUSTOM -> book.customCoverPath
            CoverSource.GOODREADS -> book.goodreadsCoverPath
        }
        if (target == null || !storageRoots.resolve(target).isFile) return BookDetailMessage.COVER_FAILED
        if (target != book.coverPath) bookRepository.updateCover(bookId, target)
        return BookDetailMessage.COVER_UPDATED
    }

    /**
     * Series, genres and description go through [BookRepository.updateMetadata] like a manual edit, so they sync;
     * Goodreads rating, year and link travel as optional sync metadata. Fields the page didn't have leave the book's
     * own values alone. Quotes are added last, as popular highlights, skipping any the book already has.
     */
    private suspend fun applyGoodreadsInLibrary(
        bookId: Long,
        metadata: GoodreadsBookMetadata,
        options: GoodreadsImportOptions,
        selectedQuotes: List<ParsedQuote>,
    ): BookDetailMessage {
        val book = bookRepository.getById(bookId) ?: return BookDetailMessage.GOODREADS_FAILED
        return runCatchingCancellable {
            val applySeries = options.series && metadata.series != null
            val applyDescription = options.description && !metadata.description.isNullOrBlank()
            val applyGenres = options.genres && metadata.genres.isNotEmpty()
            if (applySeries || applyDescription || applyGenres) {
                bookRepository.updateMetadata(
                    id = bookId,
                    title = book.title,
                    author = book.author,
                    series = if (applySeries) metadata.series else book.series,
                    seriesNumber = if (applySeries) metadata.seriesNumber else book.seriesNumber,
                    description = if (applyDescription) metadata.description else book.description,
                    tagsCsv = if (applyGenres) book.tagsCsv.withGoodreadsGenres(metadata.genres) else book.tagsCsv,
                )
            }
            if (options.goodreadsInfo) {
                bookRepository.updateGoodreadsInfo(
                    id = bookId,
                    goodreadsUrl = metadata.canonicalUrl,
                    rating = metadata.averageRating ?: book.goodreadsRating,
                    ratingsCount = metadata.ratingsCount ?: book.goodreadsRatingsCount,
                    originalPublicationYear = metadata.originalPublicationYear ?: book.originalPublicationYear,
                )
            }
            // Import the exact language batch reviewed by the user; never fetch an unfiltered replacement.
            val coverUrl = metadata.coverUrl?.takeIf { options.cover }
            val coverBytes = coverUrl?.let { goodreadsMetadataFetcher.downloadCover(it) }
            val coverApplied = coverUrl == null || coverBytes?.let { bytes ->
                applyGoodreadsCover(book, bytes, settingsRepository.snapshot.first().defaultCoverSource)
            } != null
            val quotesResult = if (options.quotes) {
                addGoodreadsQuotes(bookId, selectedQuotes, GoodreadsQuoteLocatorPrefix)
            } else QuoteImportResult(added = 0, skipped = 0)
            when {
                !coverApplied -> BookDetailMessage.GOODREADS_COVER_FAILED
                quotesResult.added > 0 || quotesResult.skipped > 0 -> BookDetailMessage.GOODREADS_APPLIED_WITH_QUOTES(
                    quotesResult.added,
                    quotesResult.skipped,
                )
                else -> BookDetailMessage.GOODREADS_APPLIED
            }
        }.getOrElse { BookDetailMessage.GOODREADS_FAILED }
    }

    /**
     * Adds [quotes] exactly as a pasted-quotes import does ([importQuotes]) - popular-highlight underlines the reader
     * places in the text - minus any whose text the book already has, so importing the same link again is harmless.
     */
    private suspend fun addGoodreadsQuotes(
        bookId: Long,
        quotes: List<ParsedQuote>,
        locatorPrefix: String = QuoteLocatorPrefix,
    ): QuoteImportResult {
        // Compared on letters and digits only, so curly-vs-straight quotes or spacing can't sneak a duplicate in.
        val known = annotationRepository.observeForBook(bookId).first()
            .mapTo(HashSet()) { quoteMatchKey(it.selectedText.orEmpty()) }
        val fresh = quotes.filter { quote ->
            val key = quoteMatchKey(quote.quoteText)
            key.isNotEmpty() && known.add(key)
        }
        if (fresh.isEmpty()) return QuoteImportResult(added = 0, skipped = quotes.size)
        val now = System.currentTimeMillis()
        annotationRepository.createAll(fresh.mapIndexed { index, quote -> quote.toPopularHighlight(bookId, index, now, locatorPrefix) })
        return QuoteImportResult(added = fresh.size, skipped = quotes.size - fresh.size)
    }

    /** [book] must carry root-relative paths; [bytes] is an already-validated image from Goodreads. */
    private suspend fun applyGoodreadsCover(book: Book, bytes: ByteArray, defaultCoverSource: DefaultCoverSource) {
        val goodreadsPath = storageRoots.relativize(saveCover(bytes))
        val previousGoodreads = book.goodreadsCoverPath
        // Whatever was showing before stays switchable as "your cover", unless it was itself a Goodreads one.
        val custom = book.customCoverPath ?: book.coverPath?.takeIf { it != previousGoodreads }
        bookRepository.updateCoverAlternates(book.id, customCoverPath = custom, goodreadsCoverPath = goodreadsPath)
        val activeCover = when (defaultCoverSource) {
            DefaultCoverSource.YOURS -> custom ?: goodreadsPath
            DefaultCoverSource.GOODREADS -> goodreadsPath
        }
        bookRepository.updateCover(book.id, activeCover)
        previousGoodreads?.takeIf { it != custom }?.let { storageRoots.resolve(it).delete() }
    }

    private fun String?.withGoodreadsGenres(genres: List<String>): String =
        withMergedTags(genres.take(GoodreadsMaxGenreTags))

    private fun String?.withMergedTags(tags: List<String>): String =
        (orEmpty().split(",").map { it.normalizedBookTag() } + tags)
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .joinToString(",")

    private fun finishImportRow(rowId: String, result: ImportResult): ImportResult {
        updateImportRow(rowId, result.status)
        return result
    }

    private fun startImportProgress(candidates: List<ImportCandidate>) {
        _importProgress.value = ImportProgressState(
            rows = candidates.map { candidate ->
                ImportProgressRow(
                    id = candidate.id,
                    fileName = candidate.rowName,
                    status = ImportRowStatus.QUEUED,
                )
            },
            isRunning = candidates.isNotEmpty(),
        )
    }

    private fun markImportComplete() {
        _importProgress.update { state -> state?.copy(isRunning = false) }
    }

    private fun updateImportRow(rowId: String, status: ImportRowStatus) {
        _importProgress.update { state ->
            state?.copy(
                rows = state.rows.map { row ->
                    if (row.id == rowId) row.copy(status = status) else row
                },
            )
        }
    }

    private fun Book.withAbsolutePaths(): Book = resolvedBooks.resolve(this)

    private fun Flow<List<Book>>.withAbsolutePaths(): Flow<List<Book>> = resolvedBooks.resolveAll(this)

    /** Stored shrunk to the size covers are shown at (see [CoverImages]); books and Goodreads supply megabytes. */
    private fun saveCover(bytes: ByteArray, extension: String = "jpg"): File {
        val safeExtension = extension.takeIf { it in SupportedCoverExtensions } ?: "jpg"
        val coverFile = File(storageRoots.coversDir, "${UUID.randomUUID()}.$safeExtension")
        coverFile.writeBytes(CoverImages.compact(bytes, safeExtension))
        return coverFile
    }

    private fun savePickedCover(contentResolver: ContentResolver, uri: Uri): File {
        val extension = displayNameOf(contentResolver, uri)
            .substringAfterLast('.', missingDelimiterValue = "")
            .lowercase()
            .takeIf { it in SupportedCoverExtensions }
            ?: "jpg"
        val coverFile = File(storageRoots.coversDir, "${UUID.randomUUID()}.$extension")
        contentResolver.openInputStream(uri)?.use { input ->
            coverFile.outputStream().use { output -> input.copyTo(output) }
        } ?: error("Cover image could not be opened")
        // A photo picked as a cover is usually camera-sized.
        CoverImages.compactFile(coverFile)
        return coverFile
    }

    private fun displayNameOf(contentResolver: ContentResolver, uri: Uri): String {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) return cursor.getString(index)
            }
        }
        return uri.lastPathSegment.orEmpty()
    }

    private fun List<ImportResult>.summarize(): ImportSummary = ImportSummary(
        imported = count { it is ImportResult.Imported },
        duplicates = count { it is ImportResult.Duplicate },
        unsupported = count { it is ImportResult.Unsupported },
        failed = count { it is ImportResult.Failed },
    )

    // Init blocks stay last: Kotlin runs initializers top to bottom, and viewModelScope (Main.immediate) runs a
    // launch synchronously until it first suspends, so everything an init reaches must be declared above it.
    init {
        viewModelScope.launch {
            settingsRepository.observe(SettingsRegistry.LibraryViewMode).collect { storedMode ->
                val viewMode = runCatching { LibraryViewMode.valueOf(storedMode) }
                    .getOrDefault(LibraryViewMode.THUMBNAILS)
                controls.update { it.copy(viewMode = viewMode) }
            }
        }
        // Books other apps opened or shared into Caesuravo are imported like any picked file, as soon as the library exists.
        viewModelScope.launch {
            incomingBookFiles.pending.filter { it.isNotEmpty() }.collect {
                val uris = incomingBookFiles.drain()
                if (uris.isNotEmpty()) importFiles(appContext.contentResolver, uris)
            }
        }
    }

}

/** Downloaded Gutenberg files are deliberately named `pg<id>(-images).epub`; no metadata guess is needed. */
internal fun gutenbergBookIdFromFileName(fileName: String): Long? =
    GutenbergFileName.matchEntire(fileName.trim())?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0L }

private val GutenbergFileName = Regex("pg(\\d+)(?:-images)?\\.epub", RegexOption.IGNORE_CASE)


private fun List<ImportProgressRow>.summarize(): ImportSummary = ImportSummary(
    imported = count { it.status == ImportRowStatus.IMPORTED },
    duplicates = count { it.status == ImportRowStatus.DUPLICATE },
    unsupported = count { it.status == ImportRowStatus.UNSUPPORTED },
    failed = count { it.status == ImportRowStatus.FAILED },
)

private fun List<Book>.filterBy(filter: LibraryFilter, finishedThreshold: Float, ranks: Map<Long, Int>): List<Book> = when (filter) {
    LibraryFilter.ALL -> this
    LibraryFilter.LISTENED -> filter { it.id in ranks }
    LibraryFilter.READING -> filter { it.isCurrentlyReading(finishedThreshold) }
    LibraryFilter.FINISHED -> filter {
        it.isFinishedNow(finishedThreshold) || (it.usesAutomaticCompletionThreshold() && it.shownReadingPercent >= finishedThreshold)
    }
    LibraryFilter.PAUSED -> filter { it.readingDisposition == "PAUSED" }
    LibraryFilter.DNF -> filter { it.readingDisposition == "DNF" }
    LibraryFilter.NOT_STARTED -> filter { it.isActiveForReading() && !it.hasStartedReading() }
}

private fun List<Book>.filterByQuery(query: String): List<Book> {
    val normalizedQuery = query.trim()
    if (normalizedQuery.isEmpty()) return this
    return filter { book ->
        book.title.contains(normalizedQuery, ignoreCase = true) ||
            book.author.orEmpty().contains(normalizedQuery, ignoreCase = true) ||
            book.series.orEmpty().contains(normalizedQuery, ignoreCase = true) ||
            book.seriesNumber.orEmpty().contains(normalizedQuery, ignoreCase = true) ||
            book.tagsCsv.orEmpty().contains(normalizedQuery, ignoreCase = true) ||
            book.description.orEmpty().contains(normalizedQuery, ignoreCase = true)
    }
}

private fun LibrarySortDirection.toggled(): LibrarySortDirection = when (this) {
    LibrarySortDirection.ASCENDING -> LibrarySortDirection.DESCENDING
    LibrarySortDirection.DESCENDING -> LibrarySortDirection.ASCENDING
}

/** A book with its text sort keys lower-cased once, instead of on every comparison of the sort. */
private class SortEntry(val book: Book) {
    val title: String = book.title.lowercase()
    val author: String = book.author.orEmpty().lowercase()
}

private fun List<Book>.sortedBy(sort: LibrarySort, direction: LibrarySortDirection, ranks: Map<Long, Int>): List<Book> {
    if (size < 2) return this
    val ascending = direction == LibrarySortDirection.ASCENDING
    fun <T : Comparable<T>> primary(selector: (SortEntry) -> T): Comparator<SortEntry> =
        if (ascending) compareBy(selector) else compareByDescending(selector)
    val comparator = when (sort) {
        LibrarySort.IMPORT_DATE -> primary { it.book.createdAt }.thenBy { it.title }
        LibrarySort.TITLE -> primary { it.title }.thenByDescending { it.book.createdAt }
        LibrarySort.AUTHOR -> primary { it.author }.thenBy { it.title }
        LibrarySort.LAST_READ -> primary { it.book.lastReadAt ?: 0L }.thenBy { it.title }
        // Unplayed books follow the listening history in either direction.
        LibrarySort.LAST_LISTENED -> compareBy<SortEntry> { it.book.id !in ranks }
            .then(primary { -(ranks[it.book.id] ?: 0) }).thenBy { it.title }
        LibrarySort.PROGRESS -> primary { it.book.readingPercent }.thenBy { it.title }
    }
    return map(::SortEntry).sortedWith(comparator).map { it.book }
}

/** One cached selection; presentation controls do not invalidate filtering and sorting. */
internal class LibrarySelection {
    private var inputs: Inputs? = null
    private var selected: List<Book> = emptyList()

    fun select(books: List<Book>, controls: LibraryControls, finishedThreshold: Float, listened: List<Long> = emptyList()): List<Book> {
        // Grouping and grid/list changes do not affect membership or ordering.
        val next = Inputs(books, controls.query, controls.filter, controls.sort, controls.sortDirection, finishedThreshold, listened)
        if (inputs != next) {
            val ranks = listened.withIndex().associate { it.value to it.index }
            selected = books.filterNot { it.format.isOffline }
                .filterBy(controls.filter, finishedThreshold, ranks)
                .filterByQuery(controls.query)
                .sortedBy(controls.sort, controls.sortDirection, ranks)
            inputs = next
        }
        return selected
    }

    private data class Inputs(
        val books: List<Book>, val query: String, val filter: LibraryFilter,
        val sort: LibrarySort, val direction: LibrarySortDirection, val finishedThreshold: Float, val listened: List<Long>,
    )
}

private val SupportedCoverExtensions = setOf("jpg", "jpeg", "png", "webp")
