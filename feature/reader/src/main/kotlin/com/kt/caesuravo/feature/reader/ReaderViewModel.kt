package com.kt.caesuravo.feature.reader

import com.kt.caesuravo.core.resources.R
import com.kt.caesuravo.core.resources.uiText
import com.kt.caesuravo.core.resources.UiText
import androidx.compose.ui.graphics.toArgb
import com.kt.caesuravo.core.database.entity.BookListeningSettings
import com.kt.caesuravo.core.datastore.settings.NarrationSegmentMode
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.core.content.edit
import com.kt.caesuravo.core.database.model.Annotation
import com.kt.caesuravo.core.database.model.AnnotationType
import com.kt.caesuravo.core.database.model.Book
import com.kt.caesuravo.core.database.model.BookFileAvailability
import com.kt.caesuravo.core.database.model.BookFormat
import com.kt.caesuravo.core.common.ApplicationScope
import com.kt.caesuravo.core.common.DispatcherProvider
import com.kt.caesuravo.core.database.repository.AnnotationRepository
import com.kt.caesuravo.core.database.CaesuravoDatabase
import com.kt.caesuravo.core.database.repository.BookRepository
import com.kt.caesuravo.core.database.repository.ReadingSessionRepository
import com.kt.caesuravo.core.database.repository.VocabularyCardRepository
import com.kt.caesuravo.core.database.repository.WordLookupStatRepository
import com.kt.caesuravo.core.datastore.settings.ReaderFontFamily
import com.kt.caesuravo.core.datastore.settings.ReaderHyphenation
import com.kt.caesuravo.core.datastore.settings.ReaderTextAlign
import com.kt.caesuravo.core.datastore.settings.ReaderTheme
import com.kt.caesuravo.core.datastore.settings.SettingsRegistry
import com.kt.caesuravo.core.datastore.settings.SettingsRepository
import com.kt.caesuravo.core.datastore.settings.SettingsSnapshot
import com.kt.caesuravo.core.designsystem.tokens.Palette
import com.kt.caesuravo.core.designsystem.theme.DisplayProfile
import com.kt.caesuravo.core.designsystem.theme.isMonochrome
import com.kt.caesuravo.core.designsystem.theme.ThemeMode
import com.kt.caesuravo.core.filesystem.StorageRoots
import com.kt.caesuravo.dictionary.api.DictionaryEntry
import com.kt.caesuravo.dictionary.api.DictionaryPackState
import com.kt.caesuravo.dictionary.api.DictionaryRepository
import com.kt.caesuravo.dictionary.api.OnlineDictionary
import com.kt.caesuravo.dictionary.api.OnlineDictionarySource
import com.kt.caesuravo.reader.api.BookEngine
import com.kt.caesuravo.reader.api.BookHyphenation
import com.kt.caesuravo.reader.api.BookStyle
import com.kt.caesuravo.reader.api.BookSource
import com.kt.caesuravo.reader.api.BookTextAlign
import com.kt.caesuravo.reader.api.Locator
import com.kt.caesuravo.reader.api.NavTarget
import com.kt.caesuravo.reader.api.OpenBook
import com.kt.caesuravo.reader.api.ReadTheme
import com.kt.caesuravo.reader.api.ReaderAnnotation
import com.kt.caesuravo.reader.api.ReaderAnnotationType
import com.kt.caesuravo.reader.api.ReaderSelection
import com.kt.caesuravo.reader.api.Footnote
import com.kt.caesuravo.reader.api.FootnoteOpened
import com.kt.caesuravo.core.common.runCatchingCancellable
import com.kt.caesuravo.core.database.model.VocabularyCard
import com.kt.caesuravo.core.database.model.isCommunityQuote
import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import com.kt.caesuravo.format.ocr.BookRecognition
import com.kt.caesuravo.format.ocr.OcrModel
import com.kt.caesuravo.format.ocr.OcrReaderSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.yield
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

sealed interface ReaderUiState {
    data object Loading : ReaderUiState
    data class Loaded(
        val bookTitle: String,
        val bookAuthor: String? = null,
        val bookCoverPath: String? = null,
        val bookSeries: String? = null,
        val bookSeriesNumber: String? = null,
        val toc: List<com.kt.caesuravo.reader.api.TocEntry>,
        val currentLocator: Locator?,
        val annotations: List<Annotation> = emptyList(),
        val selection: ReaderSelection? = null,
        val highlightCard: HighlightCardState? = null,
        /** Visual jumps in this open book only. Never part of the narration checkpoint. */
        val returnPositions: List<String> = emptyList(),
        /** A pre-paginated book (PDF): page fit and crop settings take the place of typography. */
        val fixedLayout: Boolean = false,
        /** PDF page labels in physical page order. */
        val pageLabels: List<String> = emptyList(),
        /** The page is larger than the screen (zoomed or fit-width PDF): drags scroll it instead of edge swipes. */
        val pageScrollable: Boolean = false,
        /** Where the PDF page on screen gets its text; null for EPUBs and until the page reports it. */
        val pageText: com.kt.caesuravo.reader.api.PageTextSource? = null,
        /** The book's declared language, so web lookups use that language's Wikipedia and Wiktionary entries. */
        val bookLanguage: String? = null,
    ) : ReaderUiState
    data class Failed(val message: UiText) : ReaderUiState
}

data class HighlightCardState(
    val annotationId: Long,
    val top: Float?,
    val bottom: Float?,
    val page: Int?,
    val sectionCfi: String?,
)

internal fun HighlightCardState.isAnchoredTo(locator: Locator): Boolean {
    val locatorCfi = locator.cfi
    return when {
        page != null && locator.currentPage != null -> page == locator.currentPage
        sectionCfi != null && locatorCfi != null -> sectionCfi == locatorCfi.substringBefore('!')
        else -> true
    }
}

/** The end-of-story question with optional rating/reflection and retryable save state. */
data class BookFinishedPrompt(val rating: Float, val saving: Boolean = false, val error: UiText? = null)

data class PdfPasswordPrompt(val incorrect: Boolean)

/** A scanned book's views: its scan, or its recognised text read as an EPUB once that has been built. */
data class ReadingViewUi(val textActive: Boolean, val textAvailable: Boolean)

/**
 * Text recognition of a scanned PDF (docs/SCANNED_PDF_TEXT_PLAN.md): [recognizedPages] of [totalPages] have text,
 * [running] while the background job works, [installedModels] already downloaded.
 */
data class TextRecognitionUi(
    val recognizedPages: Int,
    val totalPages: Int,
    val running: Boolean,
    val installedModels: Set<OcrModel>,
    /** The sole model offered for new recognition. */
    val suggestedModel: OcrModel = OcrModel.EnglishFast,
)

data class PdfBookPreferences(
    val cropMargins: Boolean = true,
    val fitWidth: Boolean = false,
    val rotationDegrees: Int = 0,
)

/** Shown when a book is reopened after a while: how long since it was last read, and the reader's latest highlight in it. */
data class ReaderRecap(val awayMillis: Long, val highlight: String?, val dueWords: Int = 0, val journalText: String? = null)

/** Whether a looked-up word is already a vocabulary card, and whether it has been marked as known. */
enum class SavedWordStatus { NOT_SAVED, SAVED, KNOWN }

internal fun VocabularyCard?.toSavedWordStatus(): SavedWordStatus = when {
    this == null -> SavedWordStatus.NOT_SAVED
    known -> SavedWordStatus.KNOWN
    else -> SavedWordStatus.SAVED
}

sealed interface DictionaryLookupState {
    data object Hidden : DictionaryLookupState
    data class PackRequired(val word: String) : DictionaryLookupState
    data class LookingUp(val word: String) : DictionaryLookupState
    data class Found(val entry: DictionaryEntry, val savedStatus: SavedWordStatus = SavedWordStatus.NOT_SAVED) : DictionaryLookupState
    data class NotFound(val word: String) : DictionaryLookupState
    data class Installing(val word: String) : DictionaryLookupState
    data class Failed(val word: String, val message: UiText) : DictionaryLookupState

    /** [word] being looked up on, or missing from, [source] on the web; an entry found there is shown as [Found]. */
    data class Online(val word: String, val source: OnlineDictionarySource, val status: OnlineLookupStatus) : DictionaryLookupState

    /** A selected phrase ("Hagia Sophia", "kick the bucket"): not for the one-word dictionary, but for the web. */
    data class Phrase(val phrase: String) : DictionaryLookupState
}

enum class OnlineLookupStatus { LOOKING_UP, NOT_FOUND, FAILED }

internal fun narrationStartCfi(
    selectionCfi: String?,
    fromVisiblePage: Boolean,
    fromFurthest: Boolean,
    savedNarrationCfi: String?,
    furthestCfi: String?,
): String? = when {
    fromFurthest -> furthestCfi
    selectionCfi != null -> selectionCfi
    fromVisiblePage -> null
    else -> savedNarrationCfi
}

@HiltViewModel
class ReaderViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val bookRepository: BookRepository,
    private val chapterTimeEstimates: ChapterTimeEstimates,
    storedAnnotations: AnnotationRepository,
    private val database: CaesuravoDatabase,
    private val storageRoots: StorageRoots,
    private val settingsRepository: SettingsRepository,
    private val dictionaryRepository: DictionaryRepository,
    private val onlineDictionary: OnlineDictionary,
    private val wordLookupStatRepository: WordLookupStatRepository,
    private val readingSessionRepository: ReadingSessionRepository,
    private val narrationSessionManager: NarrationSessionManager,
    private val vocabularyCardRepository: VocabularyCardRepository,
    private val dispatchers: DispatcherProvider,
    @ApplicationScope private val applicationScope: CoroutineScope,
    @param:ApplicationContext private val appContext: Context,
) : ViewModel() {

    val bookId: Long = checkNotNull(savedStateHandle["bookId"])
    val targetLocator: String? = savedStateHandle["targetLocator"]

    /** Consumed by the first open, so a restore after process death resumes where the reader got to instead. */
    private var openFromStart: Boolean = savedStateHandle[FromStartKey] ?: false

    private val _uiState = MutableStateFlow<ReaderUiState>(ReaderUiState.Loading)
    val uiState: StateFlow<ReaderUiState> = _uiState

    private val _dictionaryLookup = MutableStateFlow<DictionaryLookupState>(DictionaryLookupState.Hidden)
    val dictionaryLookup: StateFlow<DictionaryLookupState> = _dictionaryLookup


    private val globalSettings = settingsRepository.snapshot
        .stateIn(viewModelScope, SharingStarted.Eagerly, SettingsSnapshot())
    private val bookListening = MutableStateFlow<BookListeningSettings?>(null)
    internal val customListening = bookListening.map { it != null }.distinctUntilChanged()
    internal val listeningSaveFailed = MutableStateFlow(false)
    val settings = combine(globalSettings, bookListening) { defaults, local -> defaults.withListening(local) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, SettingsSnapshot())

    // How fast this reader reads against the engine's fixed estimate, learned from their own page turns.
    private val paceTracker = ReadingPaceTracker(System::currentTimeMillis)
    private val paceTotals = MutableStateFlow<ReadingPaceTotals?>(null)

    /** What to multiply the engine's "time left" by: 1 until the reader has been measured, or when they turned it off. */
    val paceFactor: StateFlow<Float> = combine(paceTotals, settings.map { it.readerPersonalPace }.distinctUntilChanged()) { totals, enabled ->
        if (enabled && totals != null) ReadingPace.factor(totals) else 1f
    }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 1f)

    private fun learnPace(minutesLeft: Double?) {
        // Pages turned by read aloud go at the narrator's speed, not the reader's.
        if (readAloud.value.active) {
            paceTracker.reset()
            return
        }
        val sample = paceTracker.onRelocate(minutesLeft) ?: return
        paceTotals.update { current -> current?.let { ReadingPace.add(it, sample) } }
    }

    /** Non-null while this book has its own font/line-height/margin overrides (the product specification's per-book reading preferences). */
    private val _bookStyleOverride = MutableStateFlow<BookStyleOverride?>(null)
    private val _pdfBookPreferences = MutableStateFlow<PdfBookPreferences?>(null)
    val pdfBookPreferences: StateFlow<PdfBookPreferences?> = _pdfBookPreferences

    val usingCustomStyle: StateFlow<Boolean> = _bookStyleOverride
        .map { it != null }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** [settings] with this book's overrides layered on top - what the reader actually renders with and the Style panel shows. */
    val effectiveSettings: StateFlow<SettingsSnapshot> = combine(settings, _bookStyleOverride, _pdfBookPreferences) { snapshot, override, pdf ->
        val styled = if (override == null) snapshot else snapshot.copy(
                readerFontSizePercent = override.fontSizePercent ?: snapshot.readerFontSizePercent,
                readerLineHeight = override.lineHeight ?: snapshot.readerLineHeight,
                readerFontFamily = override.fontFamily ?: snapshot.readerFontFamily,
                readerCustomFontId = if (override.fontFamily == null) snapshot.readerCustomFontId else null,
                readerSideMarginPercent = override.sideMarginPercent ?: snapshot.readerSideMarginPercent,
            )
        if (pdf == null) styled else styled.copy(
            readerPdfCropMargins = pdf.cropMargins,
            readerPdfFitWidth = pdf.fitWidth,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsSnapshot())

    private val _pdfPasswordPrompt = MutableStateFlow<PdfPasswordPrompt?>(null)
    val pdfPasswordPrompt: StateFlow<PdfPasswordPrompt?> = _pdfPasswordPrompt

    private val _pdfThumbnails = MutableStateFlow<Map<Int, ByteArray>>(emptyMap())
    val pdfThumbnails: StateFlow<Map<Int, ByteArray>> = _pdfThumbnails
    private val thumbnailJobs = mutableMapOf<Int, Job>()

    /** Monotonic signal from the book document; the screen owns the actual controls visibility. */
    private val _readerControlsRequest = MutableStateFlow(0L)
    val readerControlsRequest: StateFlow<Long> = _readerControlsRequest
    private val _readingInfoRequest = MutableStateFlow(0L)
    val readingInfoRequest: StateFlow<Long> = _readingInfoRequest

    val recentLookups: StateFlow<List<String>> = wordLookupStatRepository.observeRecent(RecentLookupsLimit)
        .map { stats -> stats.map { it.word } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private var boundEngine: BookEngine? = null
    private var ocrReaderSnapshot: OcrReaderSnapshot? = null

    // A scanned book's text view (docs/SCANNED_PDF_TEXT_PLAN.md): its recognised text as an EPUB, read like any other.
    // Its marks are its own (see ViewAnnotations); its reading position is kept as the scan's page.
    private var textView = false
    private var narrationViewGeneration = 0L
    // The printed page to open at after switching views, and that the reopen is a switch, not a return to the book.
    private var viewSwitchPage: Int? = null
    private var switchingView = false
    private var textViewPages = 0
    private val _readingView = MutableStateFlow<ReadingViewUi?>(null)
    val readingView: StateFlow<ReadingViewUi?> = _readingView
    private val annotationRepository: AnnotationRepository = ViewAnnotations(storedAnnotations) { textView }

    private val _textRecognition = MutableStateFlow<TextRecognitionUi?>(null)
    val textRecognition: StateFlow<TextRecognitionUi?> = _textRecognition
    // the open PDF and its SHA-256, which names the folder its recognised text is saved in
    private var recognitionBook: Pair<java.io.File, String>? = null
    private var recognitionJob: Job? = null
    private var bookOpen = false

    /** Bumped each time the reader must build a fresh engine because the WebView's renderer died. */
    private val _engineGeneration = MutableStateFlow(0)
    val engineGeneration: StateFlow<Int> = _engineGeneration
    private val rendererRestartPolicy = RendererRestartPolicy()

    /** Where to reopen after a renderer crash: the position at the crash beats the screen's original target. */
    private var restartCfi: String? = null
    private val engineJobs = mutableListOf<Job>()
    private var dictionaryLookupJob: Job? = null
    private var dictionaryInstallJob: Job? = null
    private var highlightMutationJob: Job? = null
    private var pendingDictionaryWord: String? = null
    private var dictionaryPickerActive = false
    private var lastUsedHighlightColor: String = DefaultAnnotationColor
    private var autoMarkedSelectionCfi: String? = null
    private val _footnote = MutableStateFlow<Footnote?>(null)
    val footnote: StateFlow<Footnote?> = _footnote

    private val _bookFinishedPrompt = MutableStateFlow<BookFinishedPrompt?>(null)

    /** Asks whether the book is finished once the story ends; null while there is nothing to ask. */
    val bookFinishedPrompt: StateFlow<BookFinishedPrompt?> = _bookFinishedPrompt

    /** Only a book that wasn't finished when it was opened is asked about; a reread doesn't finish it again. */
    private var unfinishedWhenOpened = false

    /** Asked at most once while the reader is open, whatever the answer. */
    private var bookFinishedPromptOffered = false

    private val _returnRecap = MutableStateFlow<ReaderRecap?>(null)
    val returnRecap: StateFlow<ReaderRecap?> = _returnRecap
    private val ocrCheckpointRecovery = OcrCheckpointRecoveryGate()
    private val _ocrCheckpointRecoveryRequired = ocrCheckpointRecovery.prompt
    val ocrCheckpointRecoveryRequired: StateFlow<Boolean> = _ocrCheckpointRecoveryRequired
    private val _ocrCheckpointRecoveryFailed = MutableStateFlow(false)
    val ocrCheckpointRecoveryFailed: StateFlow<Boolean> = _ocrCheckpointRecoveryFailed
    private val _ocrContentChanged = MutableStateFlow(false)
    val ocrContentChanged: StateFlow<Boolean> = _ocrContentChanged
    private var ocrContentReloadRequired = false

    private val bedtimeBookMode = BedtimeBookMode(appContext)
    internal val bedtimeEnabled = bedtimeBookMode.enabled
    private val readAloudPlayer = narrationSessionManager.attach(
        engine = { boundEngine?.takeIf { bookOpen } },
        onSpeaking = ::onSpeaking,
        onBedtimeSegment = bedtimeBookMode::save,
        onSentenceCompleted = { utterance, readingTime ->
            utterance.resumeCfi?.let { locator ->
                val ocr = textView
                val ocrRevision = narrationOcrRevision
                val viewGeneration = narrationViewGeneration
                val pendingVisual = takePendingLocatorWrite()
                try {
                    narrationSessionManager.withCheckpoint {
                        if (pendingVisual != null) saveLocator(pendingVisual)
                        persistNarrationCheckpoint(database, bookRepository, readingSessionRepository, bookId,
                            utterance, ocr, readingTime, ocrRevision)
                        if (viewGeneration == narrationViewGeneration) {
                            narrationResumeCfi = locator
                            if (utterance.mayAdvanceFurthest && utterance.progressOrder >= narrationFurthestOrder) {
                                narrationFurthestCfi = locator
                                _hasNarrationFurthestCheckpoint.value = epubFurthestResumeSupported
                                narrationFurthestOrder = utterance.progressOrder
                            }
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Log.e("ReaderViewModel", "Failed to save narration checkpoint", error)
                    throw error
                }
            }
        },
        bookId = bookId,
        onDetach = ::flushPendingLocatorWrite,
        canPlay = { dictionaryLookup.value == DictionaryLookupState.Hidden && ensureOcrCheckpointResolved() },
    )
    private var lastSpeechInteractionAt = 0L
    val readAloud: StateFlow<ReadAloudState> = readAloudPlayer.state
    internal val readAloudChapterProgress: StateFlow<Float> = readAloudPlayer.chapterProgress
    private val pronunciationStore = SpeechPronunciationStore(appContext)
    private var pronunciationBookKey: String? = null
    private var narrationResumeCfi: String? = null
    private var narrationFurthestCfi: String? = null
    private var epubFurthestResumeSupported = false
    private val _hasNarrationFurthestCheckpoint = MutableStateFlow(false)
    val hasNarrationFurthestCheckpoint: StateFlow<Boolean> = _hasNarrationFurthestCheckpoint
    private var narrationFurthestOrder = -1L
    private var narrationOcrRevision: String? = null
    private var startReadAloudJob: Job? = null
    private val _pronunciations = MutableStateFlow<List<SpeechPronunciation>>(emptyList())
    internal val pronunciations: StateFlow<List<SpeechPronunciation>> = _pronunciations
    internal val readAloudVoices: StateFlow<List<SpeechVoiceOption>> = readAloudPlayer.voices
    internal val readAloudEngines: StateFlow<List<SpeechEngineOption>> = readAloudPlayer.engines

    private val _chapterWords = MutableStateFlow<ChapterWordsState>(ChapterWordsState.Idle)
    val chapterWords: StateFlow<ChapterWordsState> = _chapterWords
    private var chapterWordsJob: Job? = null
    private var locatorPersistJob: Job? = null

    /** The locator the debounced write still owes the database, or null once that write has landed. */
    private var pendingLocatorWrite: PendingLocatorWrite? = null
    val activeReadingSessionSeconds: StateFlow<Long> = readAloudPlayer.readingTimeSeconds
    val readingTimeSaveFailed: StateFlow<Boolean> = narrationSessionManager.readingTimeSaveFailed

    fun dismissReadingTimeSaveFailed() = narrationSessionManager.dismissReadingTimeSaveFailed()

    /** Called once the [BookEngine] exists (i.e. once the WebView has been created by the Compose factory). */
    @OptIn(FlowPreview::class)
    fun bindEngine(engine: BookEngine) {
        if (boundEngine === engine) return
        cancelEngineJobs()
        boundEngine?.close()
        releaseOcrSnapshot()
        boundEngine = engine
        bookOpen = false

        engineJobs += viewModelScope.launch {
            narrationFurthestCfi = null
            epubFurthestResumeSupported = false
            _hasNarrationFurthestCheckpoint.value = false
            _ocrCheckpointRecoveryRequired.value = false
            _ocrCheckpointRecoveryFailed.value = false
            _ocrContentChanged.value = false
            ocrContentReloadRequired = false
            ocrCheckpointRecovery.current = null
            ocrCheckpointRecovery.furthest = null
            narrationOcrRevision = null
            val book = narrationSessionManager.withCheckpoint { bookRepository.getById(bookId) }
            unfinishedWhenOpened = book != null && book.finishedReadingAt == null && book.readingPercent < 1f
            if (book == null) {
                _uiState.value = ReaderUiState.Failed(UiText.Res(R.string.reader_error_book_not_found))
                return@launch
            }
            epubFurthestResumeSupported = book.format == BookFormat.EPUB
            _bookStyleOverride.value = book.toStyleOverrideOrNull()
            bookListening.value = narrationSessionManager.withCheckpoint { database.bookListeningDao().get(bookId) }
            bedtimeBookMode.open(book.syncId)
            pronunciationBookKey = book.syncId
            _pronunciations.value = pronunciationStore.load(book.syncId)
            readAloudPlayer.setPronunciations(_pronunciations.value, usesFrenchHonorific(book.tagsCsv))
            _pdfBookPreferences.value = if (book.format == BookFormat.PDF) loadPdfBookPreferences() else null
            _pdfThumbnails.value = emptyMap()
            // Read before recordBookOpened below replaces it; a jump to a note or search hit isn't a "return".
            val restoredCfi = restartCfi?.takeIf { it.isNotBlank() }
            restartCfi = null
            val openTarget = restoredCfi ?: targetLocator
            val fromStart = openFromStart && openTarget.isNullOrBlank()
            if (openFromStart) {
                openFromStart = false
                savedStateHandle[FromStartKey] = false
            }
            // Reading again from the start is not a return to where the reader left off.
            val switchedView = switchingView
            switchingView = false
            val previousReadAt = book.lastReadAt.takeIf { openTarget.isNullOrBlank() && !fromStart && book.readingPercent > 0f && !switchedView }
            if (book.fileAvailability != BookFileAvailability.LOCAL || book.filePath.isBlank()) {
                _uiState.value = ReaderUiState.Failed(UiText.Res(R.string.reader_error_file_unavailable))
                return@launch
            }

            val localFile = storageRoots.resolve(book.filePath)
            if (!withContext(dispatchers.io) { localFile.isFile }) {
                _uiState.value = ReaderUiState.Failed(UiText.Res(R.string.reader_error_file_missing))
                return@launch
            }

            val restoreOcrNarration = !switchedView && openTarget.isNullOrBlank() && !fromStart &&
                book.ocrNarrationActivitySequence > maxOf(book.visualActivitySequence, book.narrationActivitySequence)
            if (restoreOcrNarration) {
                textView = true
            }
            // A mark made in the text view opens there. The text view needs the book's text built; else the scan.
            if (openTarget?.startsWith(TextViewLocatorPrefix) == true) textView = true
            val sha256 = book.fileHash
            var preparedSnapshot: OcrReaderSnapshot? = null
            val snapshot = try {
                sha256?.takeIf { book.format == BookFormat.PDF }
                    ?.let { withContext(dispatchers.io) {
                        BookRecognition.prepareReaderOcr(appContext, it, book.title, book.author, textView)
                            .also { preparedSnapshot = it }
                    } }
            } catch (cancelled: CancellationException) {
                preparedSnapshot?.let(::disposeOcrSnapshot)
                throw cancelled
            } catch (error: Exception) {
                preparedSnapshot?.let(::disposeOcrSnapshot)
                Log.e("ReaderViewModel", "Failed to prepare recognized text", error)
                _uiState.value = ReaderUiState.Failed(UiText.Res(R.string.reader_error_ocr_snapshot))
                return@launch
            }
            ocrReaderSnapshot = snapshot
            val textEpub = snapshot?.textEpub?.takeIf { textView }
            if (restoreOcrNarration && textEpub == null) {
                _uiState.value = ReaderUiState.Failed(UiText.Res(R.string.reader_error_narration_text_missing))
                return@launch
            }
            if (textEpub == null) textView = false
            val ocrTextRevision = snapshot?.revision
            val storedCurrent = if (textView) book.ocrNarrationCurrentLocator else book.narrationCurrentLocator
            val storedFurthest = if (textView) book.ocrNarrationFurthestLocator else book.narrationFurthestLocator
            val ocrCurrent = if (textView) validateOcrNarrationLocator(storedCurrent, ocrTextRevision)
                else validateScanNarrationLocator(storedCurrent, ocrTextRevision)
            val ocrFurthest = if (textView) validateOcrNarrationLocator(storedFurthest, ocrTextRevision)
                else validateScanNarrationLocator(storedFurthest, ocrTextRevision)
            narrationOcrRevision = ocrTextRevision
            narrationResumeCfi = ocrCurrent.locator
            narrationFurthestCfi = ocrFurthest.locator
            _hasNarrationFurthestCheckpoint.value = epubFurthestResumeSupported && ocrFurthest.locator != null
            narrationFurthestOrder = if (ocrFurthest.invalid) -1L
            else if (textView) book.ocrNarrationFurthestOrder else book.narrationFurthestOrder
            ocrCheckpointRecovery.current = storedCurrent?.takeIf { ocrCurrent.invalid }
            ocrCheckpointRecovery.furthest = storedFurthest?.takeIf { ocrFurthest.invalid }
            val textPages = if (textView) snapshot?.textPageMap.orEmpty() else emptyList()
            if (textView) textViewPages = textPages.size
            val viewTarget = openTarget?.removePrefix(TextViewLocatorPrefix)
            val switchPage = viewSwitchPage
            viewSwitchPage = null

            val source = if (textEpub != null) BookSource(textEpub.absolutePath) else BookSource(
                localFile.absolutePath, contentSha256 = sha256, ocrPageDirectory = snapshot?.pageDirectory?.absolutePath,
            )
            val savedLocator = book.lastLocator?.takeIf { it.isNotBlank() }
            val initialLocatorString = viewTarget?.takeIf { it.isNotBlank() }
            val narrationSequence = if (textView) book.ocrNarrationActivitySequence else book.narrationActivitySequence
            val narrationLocator = narrationResumeCfi
                ?.takeIf {
                    initialLocatorString == null &&
                        !switchedView &&
                        !fromStart &&
                        narrationSequence > book.visualActivitySequence
                }
            val resumeLocator = readerResumeLocator(
                explicitTarget = initialLocatorString,
                fromStart = fromStart,
                visualLocator = if (textView) null else savedLocator,
                visualActivitySequence = book.visualActivitySequence,
                narrationLocator = narrationLocator,
                narrationActivitySequence = narrationSequence,
            )?.let {
                Locator(cfi = it, href = null, progression = book.readingPercent, chapterTitle = null)
            }

            engine.open(source, resumeLocator)
                .onSuccess { openBook: OpenBook ->
                    bookOpen = true
                    val ocrCheckpointInvalid = ocrCheckpointRecovery.current != null || ocrCheckpointRecovery.furthest != null
                    if (ocrCheckpointInvalid) readAloudPlayer.stop()
                    // A reopen after a renderer crash is the same reading session, not a new open.
                    if (restoredCfi == null && !switchedView) viewModelScope.launch { bookRepository.recordBookOpened(bookId) }
                    if (!ocrCheckpointInvalid && readAloudPlayer.isReaderResumed) onResume()
                    applyReaderStyle(engine, effectiveSettings.value)
                    _uiState.value = ReaderUiState.Loaded(
                        // A PDF's embedded title is often a file or tool name; the library's title is the one people set.
                        bookTitle = if (openBook.fixedLayout) book.title else openBook.title.ifBlank { book.title },
                        bookAuthor = book.author,
                        // Database paths are library-root relative; the share-card UI needs a real file path so
                        // it can offer and render the cover.
                        bookCoverPath = book.coverPath
                            ?.let(storageRoots::resolve)
                            ?.takeIf { it.isFile }
                            ?.absolutePath,
                        bookSeries = book.series,
                        bookSeriesNumber = book.seriesNumber,
                        toc = openBook.toc,
                        currentLocator = resumeLocator,
                        fixedLayout = openBook.fixedLayout,
                        bookLanguage = openBook.language,
                        pageLabels = openBook.pageLabels,
                    )
                    if (ocrCheckpointInvalid) _ocrCheckpointRecoveryRequired.value = true
                    observeAnnotations(engine)
                    if (book.format == BookFormat.PDF && sha256 != null) {
                        observeTextRecognition(localFile, sha256, if (textView) textPages.size else openBook.pageLabels.size)
                    }

                    showReturnRecap(previousReadAt)
                    if (!viewTarget.isNullOrBlank()) {
                        engine.goTo(NavTarget.ToLocator(Locator(cfi = viewTarget, href = null, progression = 0f, chapterTitle = null)))
                    } else if (textView && narrationLocator == null) {
                        // the printed page being read: the one switched from, else the scan's saved page
                        val page = switchPage ?: savedLocator?.let(::scanPageIndex)
                            ?: ((book.readingPercent * textPages.size).toInt() - 1).takeIf { book.readingPercent > 0.001f }
                        val chapter = page?.let { textPages.getOrNull(it) }
                        if (page != null && chapter != null) {
                            engine.goTo(NavTarget.ToLocator(Locator(cfi = "$chapter#page-$page", href = null, progression = 0f, chapterTitle = null)))
                        }
                    } else if (!fromStart && savedLocator == null && narrationLocator == null && book.readingPercent > 0.001f) {
                        // Older or manually-created rows may have progress without a locator.
                        engine.goTo(NavTarget.ToFraction(book.readingPercent.coerceIn(0f, 0.999f)))
                    }
                }
                .onFailure { throwable ->
                    _uiState.value = ReaderUiState.Failed(throwable.uiText(R.string.reader_error_open_failed))
                }
        }

        engineJobs += viewModelScope.launch {
            engine.location.filterNotNull().collect { shown ->
                _uiState.update { current ->
                    if (current is ReaderUiState.Loaded) current.copy(currentLocator = shown) else current
                }
                if (!shouldPersistVisualPosition(shown)) return@collect
                // the text view's place is kept as the scan's page, so local progress stays on the printed page
                val locator = if (textView) shown.toScanLocator() ?: return@collect else shown
                persistReaderLocator(locator)
            }
        }

        engineJobs += viewModelScope.launch {
            engine.events().collect { event ->
                when (event) {
                    is com.kt.caesuravo.reader.api.EngineEvent.SelectionChanged -> {
                        _uiState.update { current ->
                            if (current is ReaderUiState.Loaded) {
                                current.copy(
                                    selection = event.selection,
                                    highlightCard = if (event.selection != null) null else current.highlightCard,
                                )
                            } else {
                                current
                            }
                        }
                        lookupSelection(event.selection?.selectedText)
                        // A double-tapped word is a lookup by intent.
                        if (event.selection?.isWordLookup == true) countLookupNow()
                        maybeAutoMarkSelection(event.selection)
                    }
                    is com.kt.caesuravo.reader.api.EngineEvent.AnnotationTapped -> {
                        _uiState.update { current ->
                            if (current !is ReaderUiState.Loaded) return@update current
                            val annotationId = event.annotationId?.toLongOrNull()
                            val highlight = current.annotations.firstOrNull { annotation ->
                                annotation.id == annotationId &&
                                    annotation.type == AnnotationType.HIGHLIGHT &&
                                    !annotation.isCommunityQuote()
                            }
                            current.copy(
                                selection = if (highlight != null) null else current.selection,
                                highlightCard = highlight?.let {
                                    HighlightCardState(
                                        annotationId = it.id,
                                        top = event.top,
                                        bottom = event.bottom,
                                        page = current.currentLocator?.currentPage,
                                        sectionCfi = current.currentLocator?.cfi?.substringBefore('!'),
                                    )
                                },
                            )
                        }
                        if (event.annotationId != null) {
                            settleLookupCandidate(nextSelection = null)
                            dictionaryLookupJob?.cancel()
                            pendingDictionaryWord = null
                            _dictionaryLookup.value = DictionaryLookupState.Hidden
                        }
                    }
                    is com.kt.caesuravo.reader.api.EngineEvent.FontSizeStepRequested -> {
                        stepFontSize(event.direction)
                    }
                    is com.kt.caesuravo.reader.api.EngineEvent.SearchCompleted -> {
                        if (event.query == lastSearchQuery) _searchResults.value = event.results
                    }
                    is FootnoteOpened -> _footnote.value = event.footnote
                    com.kt.caesuravo.reader.api.EngineEvent.StoryEndReached -> offerBookFinishedPrompt()
                    com.kt.caesuravo.reader.api.EngineEvent.RendererGone -> onRendererGone()
                    is com.kt.caesuravo.reader.api.EngineEvent.PageScrollableChanged -> _uiState.update { current ->
                        if (current is ReaderUiState.Loaded) current.copy(pageScrollable = event.scrollable) else current
                    }
                    is com.kt.caesuravo.reader.api.EngineEvent.PageTextChanged -> _uiState.update { current ->
                        if (current is ReaderUiState.Loaded) current.copy(pageText = event.source) else current
                    }
                    is com.kt.caesuravo.reader.api.EngineEvent.PdfPasswordRequired -> {
                        _pdfPasswordPrompt.value = PdfPasswordPrompt(event.incorrect)
                    }
                    com.kt.caesuravo.reader.api.EngineEvent.ControlsRequested -> _readerControlsRequest.update { it + 1L }
                    com.kt.caesuravo.reader.api.EngineEvent.ReadingInfoRequested -> _readingInfoRequest.update { it + 1L }
                    is com.kt.caesuravo.reader.api.EngineEvent.Relocated -> {
                        learnPace(event.locator.bookMinutesLeftExact)
                        _uiState.update { current ->
                            if (current is ReaderUiState.Loaded &&
                                current.highlightCard?.isAnchoredTo(event.locator) == false
                            ) {
                                current.copy(highlightCard = null)
                            } else {
                                current
                            }
                        }
                    }
                    is com.kt.caesuravo.reader.api.EngineEvent.Error -> Unit
                }
            }
        }

        engineJobs += viewModelScope.launch {
            // Only what the page is drawn from: a brightness swipe or a read-aloud speed change rewrites the settings too,
            // and re-applying an identical style still re-lays-out the whole chapter.
            combine(effectiveSettings, _pdfBookPreferences) { snapshot, pdf ->
                snapshot.toBookStyle(pdf?.rotationDegrees ?: 0).forReadingView() to snapshot.readTheme
            }
                .distinctUntilChanged()
                .debounce(StyleUpdateDebounceMillis)
                .collectLatest { (style, theme) ->
                    if (bookOpen) engine.applyStyle(style, theme)
                }
        }
    }

    /**
     * The WebView's renderer crashed or was killed (often out of memory), so the engine is dead. Remember where the
     * reader was and ask the screen for a fresh WebView; [bindEngine] then reopens the book at that spot.
     */
    private fun onRendererGone() {
        val position = (_uiState.value as? ReaderUiState.Loaded)?.currentLocator?.cfi
        bookOpen = false
        stopReadAloud()
        flushPendingLocatorWrite()
        if (!rendererRestartPolicy.allowRestart(System.currentTimeMillis())) {
            _uiState.value = ReaderUiState.Failed(UiText.Res(R.string.reader_error_renderer_crashed))
            return
        }
        restartCfi = position
        _uiState.value = ReaderUiState.Loading
        _engineGeneration.update { it + 1 }
    }

    fun releaseEngine(engine: BookEngine) {
        val owned = boundEngine === engine
        if (owned) {
            stopReadAloud()
            cancelEngineJobs()
            boundEngine = null
            bookOpen = false
            thumbnailJobs.values.forEach(Job::cancel)
            thumbnailJobs.clear()
            _pdfPasswordPrompt.value = null
        }
        engine.close()
        if (owned) releaseOcrSnapshot()
    }

    private fun releaseOcrSnapshot() {
        val snapshot = ocrReaderSnapshot ?: return
        ocrReaderSnapshot = null
        disposeOcrSnapshot(snapshot)
    }

    private fun disposeOcrSnapshot(snapshot: OcrReaderSnapshot) {
        applicationScope.launch(dispatchers.io) {
            try {
                snapshot.close()
            } catch (error: Exception) {
                Log.e("ReaderViewModel", "Failed to remove OCR reader snapshot", error)
            }
        }
    }

    private val _searchResults = MutableStateFlow<List<com.kt.caesuravo.reader.api.SearchResult>>(emptyList())
    val searchResults: StateFlow<List<com.kt.caesuravo.reader.api.SearchResult>> = _searchResults
    private var lastSearchQuery: String = ""
    private var searchJob: Job? = null

    fun search(query: String) {
        val trimmed = query.trim()
        lastSearchQuery = trimmed
        searchJob?.cancel()
        if (trimmed.isEmpty()) {
            _searchResults.value = emptyList()
            viewModelScope.launch { boundEngine?.clearSearch() }
            return
        }
        searchJob = viewModelScope.launch {
            delay(SearchDebounceMillis)
            boundEngine?.search(trimmed)
        }
    }

    fun clearSearch() {
        searchJob?.cancel()
        lastSearchQuery = ""
        _searchResults.value = emptyList()
        viewModelScope.launch { boundEngine?.clearSearch() }
    }

    fun openSearchResult(result: com.kt.caesuravo.reader.api.SearchResult) {
        pushReturnLocator()
        dispatch(
            NavTarget.ToLocator(
                Locator(cfi = result.cfi, href = null, progression = 0f, chapterTitle = result.chapterTitle),
            ),
        )
    }

    fun nextPage() = dispatch(NavTarget.NextPage)
    fun previousPage() = dispatch(NavTarget.PreviousPage)

    fun openTocEntry(href: String) {
        if (href.isBlank()) return
        pushReturnLocator()
        dispatch(NavTarget.ToHref(href))
    }

    fun goToProgress(fraction: Float) = dispatch(NavTarget.ToFraction(fraction.coerceIn(0f, 1f)))

    private var pageJumpLocator: Locator? = null

    fun goToPage(pageNumber: Int) {
        val origin = pageJumpLocator ?: (_uiState.value as? ReaderUiState.Loaded)?.currentLocator
        val total = origin?.totalPages ?: return
        if (pageNumber !in 1..total) return
        pushReturnLocator(origin)
        pageJumpLocator = null
        dispatch(NavTarget.ToPage(pageNumber - 1))
    }

    fun preparePageJump(onPrepared: () -> Unit) {
        pageJumpLocator = (_uiState.value as? ReaderUiState.Loaded)?.currentLocator
        viewModelScope.launch {
            boundEngine?.preparePageJump()
            onPrepared()
        }
    }
    fun cancelPageJump() {
        pageJumpLocator = null
        viewModelScope.launch { boundEngine?.cancelPageJump() }
    }

    fun goToPdfPage(pageIndex: Int) {
        pushReturnLocator()
        dispatch(NavTarget.ToPage(pageIndex))
    }

    fun loadPdfThumbnail(pageIndex: Int, maxWidthPx: Int = 240) {
        if (pageIndex < 0 || _pdfThumbnails.value.containsKey(pageIndex) || thumbnailJobs.containsKey(pageIndex)) return
        val engine = boundEngine ?: return
        thumbnailJobs[pageIndex] = viewModelScope.launch {
            try {
                engine.pageThumbnail(pageIndex, maxWidthPx)?.let { bytes ->
                    _pdfThumbnails.update { current ->
                        val next = if (current.size >= MaxPdfThumbnailCache) current - current.keys.first() else current
                        next + (pageIndex to bytes)
                    }
                }
            } finally {
                thumbnailJobs.remove(pageIndex)
            }
        }
    }

    fun providePdfPassword(password: String?) {
        _pdfPasswordPrompt.value = null
        viewModelScope.launch { boundEngine?.providePdfPassword(password) }
    }

    fun openAnnotation(annotation: Annotation) {
        pushReturnLocator()
        dispatch(
            NavTarget.ToLocator(
                Locator(
                    cfi = annotation.locator,
                    href = annotation.chapterHref,
                    progression = 0f,
                    chapterTitle = annotation.chapterTitle,
                ),
            ),
        )
    }

    /** Explicit jumps leave the old speech queue behind. Page turns and highlighting do not. */
    private fun pushReturnLocator(locator: Locator? = (uiState.value as? ReaderUiState.Loaded)?.currentLocator) {
        stopSpeechForJump()
        _uiState.update { existing ->
            if (existing is ReaderUiState.Loaded) existing.rememberJump(locator?.cfi) else existing
        }
    }

    private fun stopSpeechForJump() {
        if (startReadAloudJob?.isActive == true || readAloud.value.active) stopReadAloud()
    }

    fun returnToPreviousPosition() {
        val state = uiState.value as? ReaderUiState.Loaded ?: return
        val target = state.returnPositions.lastOrNull() ?: return
        stopSpeechForJump()
        _uiState.update { existing ->
            if (existing is ReaderUiState.Loaded) existing.copy(returnPositions = existing.returnPositions.dropLast(1))
            else existing
        }
        dispatch(NavTarget.ToHref(target))
    }

    suspend fun saveJournalEntry(text: String) {
        val body = text.trim().take(4000)
        require(body.isNotBlank())
        val state = uiState.value as? ReaderUiState.Loaded ?: error("Book is not open")
        val locator = state.currentLocator ?: error("Reading position unavailable")
        val cfi = locator.cfi?.takeIf { it.isNotBlank() } ?: error("Reading position unavailable")
        annotationRepository.create(
            bookId = bookId,
            type = AnnotationType.NOTE,
            colorKey = "journal",
            locator = cfi,
            chapterTitle = locator.chapterTitle,
            chapterHref = locator.href,
            selectedText = "",
            readerNote = body,
        )
    }

    fun updateFontSize(percent: Int) {
        if (_bookStyleOverride.value != null) {
            updateBookOverride { it.copy(fontSizePercent = percent) }
        } else {
            viewModelScope.launch { settingsRepository.update(SettingsRegistry.ReaderFontSize, percent) }
        }
    }

    private fun stepFontSize(direction: Int) {
        if (direction == 0) return
        val setting = SettingsRegistry.ReaderFontSize
        val current = effectiveSettings.value.readerFontSizePercent
        val next = (current + direction.coerceIn(-1, 1) * setting.step).coerceIn(setting.range)
        if (next != current) updateFontSize(next)
    }

    fun updateLineHeight(lineHeight: Float) {
        if (_bookStyleOverride.value != null) {
            updateBookOverride { it.copy(lineHeight = lineHeight) }
        } else {
            viewModelScope.launch { settingsRepository.update(SettingsRegistry.ReaderLineHeight, lineHeight) }
        }
    }

    fun updateFontFamily(fontFamily: ReaderFontFamily) {
        if (_bookStyleOverride.value != null) {
            updateBookOverride { it.copy(fontFamily = fontFamily) }
        } else {
            viewModelScope.launch {
                settingsRepository.updateReaderCustomFontId(null)
                settingsRepository.update(SettingsRegistry.ReaderFontFamily, fontFamily)
            }
        }
    }

    fun updateCustomFont(fontId: String?) {
        if (_bookStyleOverride.value != null) {
            updateBookOverride { it.copy(fontFamily = null) }
        }
        viewModelScope.launch { settingsRepository.updateReaderCustomFontId(fontId) }
    }

    fun updateTextAlign(align: ReaderTextAlign) {
        if (effectiveSettings.value.readerTextAlign == align) return
        viewModelScope.launch { settingsRepository.update(SettingsRegistry.ReaderTextAlign, align) }
    }

    fun updateReaderTheme(theme: ReaderTheme) {
        viewModelScope.launch { settingsRepository.update(SettingsRegistry.ReaderTheme, theme) }
    }

    fun updateSideMargin(percent: Int) {
        if (_bookStyleOverride.value != null) {
            updateBookOverride { it.copy(sideMarginPercent = percent) }
        } else {
            viewModelScope.launch { settingsRepository.update(SettingsRegistry.ReaderSideMargin, percent) }
        }
    }

    fun updateOverridePublisherTypography(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.update(SettingsRegistry.ReaderPublisherStyles, !enabled)
        }
    }

    /** Turns per-book style overrides on (seeded from the current effective style) or off (reset to the global default). */
    fun setUseCustomStyle(enabled: Boolean) {
        if (enabled) {
            val snapshot = effectiveSettings.value
            updateBookOverride {
                BookStyleOverride(
                    fontSizePercent = snapshot.readerFontSizePercent,
                    lineHeight = snapshot.readerLineHeight,
                    fontFamily = if (snapshot.readerCustomFontId == null) snapshot.readerFontFamily else null,
                    sideMarginPercent = snapshot.readerSideMarginPercent,
                )
            }
        } else {
            _bookStyleOverride.value = null
            viewModelScope.launch { bookRepository.clearReaderPrefs(bookId) }
        }
    }

    private fun updateBookOverride(transform: (BookStyleOverride) -> BookStyleOverride) {
        val updated = transform(_bookStyleOverride.value ?: BookStyleOverride())
        _bookStyleOverride.value = updated
        viewModelScope.launch {
            bookRepository.updateReaderPrefs(
                id = bookId,
                fontSizePercent = updated.fontSizePercent,
                lineHeight = updated.lineHeight,
                fontFamily = updated.fontFamily?.name,
                sideMarginPercent = updated.sideMarginPercent,
            )
        }
    }

    fun updateVolumeKeys(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.update(SettingsRegistry.ReaderVolumeKeys, enabled) }
    }

    fun updateKeepAwake(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.update(SettingsRegistry.ReaderKeepAwake, enabled) }
    }

    fun updateShowHeaders(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.update(SettingsRegistry.ReaderShowHeaders, enabled) }
    }

    fun updateShowFooter(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.update(SettingsRegistry.ReaderShowFooter, enabled) }
    }

    fun updateBionicReading(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.update(SettingsRegistry.ReaderBionicReading, enabled) }
    }

    fun updatePdfCropMargins(enabled: Boolean) {
        updatePdfBookPreferences { it.copy(cropMargins = enabled) }
    }

    fun updatePdfFitWidth(enabled: Boolean) {
        updatePdfBookPreferences { it.copy(fitWidth = enabled) }
    }

    fun rotatePdfClockwise() {
        updatePdfBookPreferences { it.copy(rotationDegrees = (it.rotationDegrees + 90) % 360) }
        _pdfThumbnails.value = emptyMap()
    }

    private fun updatePdfBookPreferences(transform: (PdfBookPreferences) -> PdfBookPreferences) {
        val updated = transform(_pdfBookPreferences.value ?: loadPdfBookPreferences())
        _pdfBookPreferences.value = updated
        appContext.getSharedPreferences(PdfPreferencesFile, Context.MODE_PRIVATE).edit {
            putBoolean("$bookId.crop", updated.cropMargins)
            putBoolean("$bookId.fit", updated.fitWidth)
            putInt("$bookId.rotation", updated.rotationDegrees)
        }
    }

    private fun loadPdfBookPreferences(): PdfBookPreferences {
        val preferences = appContext.getSharedPreferences(PdfPreferencesFile, Context.MODE_PRIVATE)
        return PdfBookPreferences(
            cropMargins = preferences.getBoolean("$bookId.crop", true),
            fitWidth = preferences.getBoolean("$bookId.fit", settings.value.readerPdfFitWidth),
            rotationDegrees = preferences.getInt("$bookId.rotation", 0),
        )
    }

    /** PDF "Darken text" and EPUB "Bolder text" are one setting: both make thin, faint print easier to read. */
    fun updateBolderText(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.update(SettingsRegistry.ReaderBolderText, enabled) }
    }

    fun createHighlight(colorKey: String = DefaultAnnotationColor) {
        lastUsedHighlightColor = colorKey
        createAnnotation(type = AnnotationType.HIGHLIGHT, colorKey = colorKey, readerNote = null)
    }

    private fun maybeAutoMarkSelection(selection: ReaderSelection?) {
        if (selection == null) {
            autoMarkedSelectionCfi = null
            return
        }
        // A double-tapped word is being looked up, not marked.
        if (!settings.value.readerAutoMarkSelection || selection.isWordLookup || selection.cfi == autoMarkedSelectionCfi) return
        autoMarkedSelectionCfi = selection.cfi
        createHighlight(lastUsedHighlightColor)
    }

    private fun offerBookFinishedPrompt() {
        if (!unfinishedWhenOpened || bookFinishedPromptOffered) return
        bookFinishedPromptOffered = true
        viewModelScope.launch {
            val book = bookRepository.getById(bookId) ?: return@launch
            // A book unfinished when opened can still receive a reflection if reaching the end already marked it
            // finished, or it had a rating before this reading session.
            _bookFinishedPrompt.value = BookFinishedPrompt(rating = book.rating)
        }
    }

    /** Keeps the prompt and its text available on failure; the save survives leaving the reader. */
    fun confirmBookFinished(rating: Float, reflection: String) {
        val prompt = _bookFinishedPrompt.value ?: return
        if (prompt.saving) return
        val locator = (uiState.value as? ReaderUiState.Loaded)?.currentLocator
        _bookFinishedPrompt.value = prompt.copy(saving = true, error = null)
        applicationScope.launch {
            runCatchingCancellable {
                finishBookWithReflection(database, bookRepository, annotationRepository, bookId,
                    rating.takeIf { it > 0f && it != prompt.rating }, reflection, locator)
            }.onSuccess {
                _bookFinishedPrompt.value = null
            }.onFailure { failure ->
                _bookFinishedPrompt.value = prompt.copy(error = failure.uiText(R.string.tools_failed))
            }
        }
    }

    fun dismissBookFinishedPrompt() {
        if (_bookFinishedPrompt.value?.saving != true) _bookFinishedPrompt.value = null
    }

    fun dismissFootnote() {
        _footnote.value = null
    }

    /** Leaves the footnote popup for the note itself, with "back to where I was" ready. */
    fun openFootnoteTarget() {
        val href = _footnote.value?.href?.takeIf { it.isNotBlank() } ?: return
        _footnote.value = null
        pushReturnLocator()
        dispatch(NavTarget.ToHref(href))
    }

    fun dismissReturnRecap() {
        _returnRecap.value = null
    }

    /**
     * Listening counts as reading time, just as turning pages does. Throttled: each interaction can save reading time
     * and restart the session ticker, which a new sentence every few seconds would do far too often.
     */
    private fun onSpeaking() {
        val now = System.currentTimeMillis()
        if (now - lastSpeechInteractionAt < SpeechInteractionIntervalMillis) return
        lastSpeechInteractionAt = now
        onReaderInteraction()
    }

    internal suspend fun previousBedtimeSegment(): BedtimeSegment? {
        if (!epubFurthestResumeSupported || !bedtimeEnabled.value || readAloud.value.active) return null
        val cursor = bedtimeBookMode.reminder?.startCfi ?: narrationResumeCfi ?: return null
        val current = settings.value
        return boundEngine?.previousBedtimeSegment(cursor, current.narrationSegmentConfig(true), current.readAloudRate)
    }

    /** Starts read aloud at the top of the page, or, with [fromSelection], at the sentence holding the selection. */
    internal fun startReadAloud(
        fromSelection: Boolean = false,
        fromVisiblePage: Boolean = false,
        fromFurthest: Boolean = false,
        bedtime: Boolean = false,
        resumeBedtime: Boolean = false,
        previousBedtime: BedtimeSegment? = null,
        startPrevious: Boolean = false,
    ) {
        if (startPrevious && (!resumeBedtime || previousBedtime == null)) return
        // The notification permission callback can arrive after the user has left the dialog.
        if (resumeBedtime && (!bedtimeEnabled.value || readAloud.value.active || readAloud.value.expired)) return
        if (!settings.value.readerAudioFeaturesEnabled || !ensureOcrCheckpointResolved()) return
        val selectionCfi = if (fromSelection) (uiState.value as? ReaderUiState.Loaded)?.selection?.cfi else null
        // Selection changes keep the existing stop-before-start behavior. Furthest restarts in the player.
        if (fromSelection && selectionCfi == null) return
        if (selectionCfi != null || fromVisiblePage) {
            dictionaryLookupJob?.cancel()
            _dictionaryLookup.value = DictionaryLookupState.Hidden
            stopReadAloud()
        }
        startReadAloudJob?.cancel()
        startReadAloudJob = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            narrationSessionManager.withCheckpoint {
                val requestedFurthestCfi = narrationFurthestCfi
                if (fromFurthest && (!epubFurthestResumeSupported || requestedFurthestCfi == null)) {
                    return@withCheckpoint
                }
                _returnRecap.value = null
                val reminder = when {
                    startPrevious -> previousBedtime
                    resumeBedtime -> bedtimeBookMode.reminder
                    else -> null
                }
                val savedNarrationCfi = reminder?.startCfi ?: narrationResumeCfi
                readAloudPlayer.start(
                    rate = settings.value.readAloudRate,
                    pitch = settings.value.readAloudPitch,
                    voiceName = settings.value.readAloudVoiceName,
                    fromCfi = narrationStartCfi(
                        selectionCfi, fromVisiblePage, fromFurthest, savedNarrationCfi, requestedFurthestCfi,
                    ),
                    furthestCfi = requestedFurthestCfi,
                    restartActiveSession = fromFurthest,
                    speechEngine = settings.value.readAloudEngine,
                    wordHighlight = settings.value.displayProfile != DisplayProfile.E_INK,
                    segment = settings.value.narrationSegmentConfig(
                        bedtime || resumeBedtime, reminder,
                        previous = previousBedtime.takeIf { resumeBedtime && !startPrevious },
                        returnReminder = bedtimeBookMode.reminder.takeIf { startPrevious },
                    ),
                )
                if (readAloud.value.active && readAloud.value.bedtime) bedtimeBookMode.enable()
            }
        }
        if (selectionCfi != null) clearSelection()
    }

    fun toggleReadAloud() {
        if (startReadAloudJob?.isActive == true && !readAloud.value.active) stopReadAloud()
        else readAloudPlayer.togglePlayback()
    }

    fun pauseReadAloud() {
        if (startReadAloudJob?.isActive == true && !readAloud.value.active) stopReadAloud()
        else readAloudPlayer.pause()
    }

    fun exitBedtime() {
        bedtimeBookMode.exit()
        stopReadAloud()
    }

    fun stopReadAloud() {
        startReadAloudJob?.cancel()
        startReadAloudJob = null
        readAloudPlayer.stop()
    }

    fun cycleReadAloudSleepTimer() = readAloudPlayer.cycleSleepTimer()

    fun nextNarrationSegment() = readAloudPlayer.nextSegment()

    fun previousNarrationSegment() = readAloudPlayer.previousSegment()

    fun repeatNarrationSegment() = readAloudPlayer.repeatSegment()

    fun dismissReadAloudVoiceMissing() = readAloudPlayer.dismissVoiceMissing()

    fun dismissReadAloudResumeFailed() = readAloudPlayer.dismissResumeFailed()

    fun dismissOcrCheckpointRecovery() {
        ocrCheckpointRecovery.dismiss()
    }

    private fun ensureOcrCheckpointResolved(): Boolean {
        if (ocrContentReloadRequired) {
            _ocrContentChanged.value = true
            return false
        }
        return ocrCheckpointRecovery.allowPlayback()
    }

    /** Discards only invalid OCR locators after explicit confirmation; visual progress remains untouched. */
    fun recoverOcrCheckpointFromVisiblePage() {
        if (ocrContentReloadRequired) {
            _ocrCheckpointRecoveryRequired.value = false
            _ocrContentChanged.value = true
            return
        }
        val expectedCurrent = ocrCheckpointRecovery.current
        val expectedFurthest = ocrCheckpointRecovery.furthest
        val expectedTextView = textView
        val expectedGeneration = _engineGeneration.value
        if (expectedCurrent == null && expectedFurthest == null) {
            _ocrCheckpointRecoveryRequired.value = false
            return
        }
        viewModelScope.launch {
            try {
                narrationSessionManager.withCheckpoint {
                    if (expectedGeneration != _engineGeneration.value || expectedTextView != textView) return@withCheckpoint
                    if (ocrContentReloadRequired) {
                        _ocrCheckpointRecoveryRequired.value = false
                        _ocrContentChanged.value = true
                        return@withCheckpoint
                    }
                    val cleared = bookRepository.clearInvalidOcrNarrationCheckpoints(
                        bookId, expectedCurrent, expectedFurthest, expectedTextView,
                    )
                    if (expectedGeneration != _engineGeneration.value || expectedTextView != textView) return@withCheckpoint
                    if (!cleared) {
                        Log.w("ReaderViewModel", "OCR narration checkpoint changed before recovery")
                        _ocrCheckpointRecoveryFailed.value = true
                        return@withCheckpoint
                    }
                    if (expectedCurrent != null) narrationResumeCfi = null
                    if (expectedFurthest != null) {
                        narrationFurthestCfi = null
                        _hasNarrationFurthestCheckpoint.value = false
                        narrationFurthestOrder = -1L
                    }
                    ocrCheckpointRecovery.current = null
                    ocrCheckpointRecovery.furthest = null
                    _ocrCheckpointRecoveryRequired.value = false
                    _ocrCheckpointRecoveryFailed.value = false
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.e("ReaderViewModel", "Failed to recover OCR narration checkpoints", error)
                if (expectedGeneration == _engineGeneration.value && expectedTextView == textView) {
                    _ocrCheckpointRecoveryFailed.value = true
                }
            }
        }
    }

    fun dismissReadAloudCheckpointFailed() = readAloudPlayer.dismissCheckpointFailed()

    fun dismissReadAloudSpeechFailed() = readAloudPlayer.dismissSpeechFailed()

    fun dismissReadAloudNavigationFailed() = readAloudPlayer.dismissNavigationFailed()

    fun startReadAloudFromVisiblePage() {
        readAloudPlayer.dismissResumeFailed()
        startReadAloud(fromVisiblePage = true, bedtime = bedtimeEnabled.value)
    }

    fun resetInvalidNarrationFurthest() {
        if (!ensureOcrCheckpointResolved()) return
        val expected = narrationFurthestCfi ?: return
        val ocr = textView
        val storedExpected = narrationOcrRevision?.let { encodeOcrNarrationLocator(it, expected, scan = !ocr) } ?: expected
        viewModelScope.launch {
            narrationSessionManager.withCheckpoint {
                if (!bookRepository.clearInvalidNarrationFurthest(bookId, storedExpected, ocr)) return@withCheckpoint
                narrationFurthestCfi = null
                _hasNarrationFurthestCheckpoint.value = false
                narrationFurthestOrder = -1
                readAloudPlayer.dismissResumeFailed()
            }
        }
    }

    // Keep the last tap even if the reader closes while Room is writing. The same mutex
    // serializes saves, new opens and the start of the next narration session.
    private fun saveListening(next: BookListeningSettings?) {
        bookListening.value = next
        applicationScope.launch(start = CoroutineStart.UNDISPATCHED) {
            narrationSessionManager.withCheckpoint {
                val dao = database.bookListeningDao()
                runCatchingCancellable {
                    if (next == null) dao.reset(bookId) else dao.save(next)
                }.onFailure {
                    if (bookListening.value == next) listeningSaveFailed.value = true
                }
            }
        }
    }

    internal fun setCustomListening(enabled: Boolean) {
        if (enabled == (bookListening.value != null)) return
        saveListening(if (enabled) globalSettings.value.forBook(bookId) else null)
        if (!enabled) {
            val defaults = globalSettings.value
            readAloudPlayer.useEngine(defaults.readAloudEngine)
            readAloudPlayer.loadVoices()
            readAloudPlayer.setVoice(defaults.readAloudVoiceName)
            readAloudPlayer.setRate(defaults.readAloudRate)
            readAloudPlayer.setPitch(defaults.readAloudPitch)
        }
    }

    internal fun setBookSegment(mode: NarrationSegmentMode) {
        bookListening.value?.let { saveListening(it.copy(segment = mode.name)) }
    }

    internal fun setBookSegmentSize(size: Int) {
        val row = bookListening.value ?: return
        saveListening(when (row.segment) {
            NarrationSegmentMode.SENTENCES.name -> row.copy(sentences = size.coerceIn(SettingsRegistry.NarrationSentenceCount.range))
            NarrationSegmentMode.PARAGRAPHS.name -> row.copy(paragraphs = size.coerceIn(SettingsRegistry.NarrationParagraphCount.range))
            NarrationSegmentMode.DURATION.name -> row.copy(durationSeconds = size.coerceIn(SettingsRegistry.NarrationDurationSeconds.range))
            else -> return
        })
    }

    fun updateReadAloudRate(rate: Float) {
        val next = rate.coerceIn(SettingsRegistry.ReadAloudRate.range)
        readAloudPlayer.setRate(next)
        bookListening.value?.let { return saveListening(it.copy(rate = next)) }
        viewModelScope.launch { settingsRepository.update(SettingsRegistry.ReadAloudRate, next) }
    }

    fun updateReadAloudPitch(pitch: Float) {
        val next = pitch.coerceIn(SettingsRegistry.ReadAloudPitch.range)
        readAloudPlayer.setPitch(next)
        bookListening.value?.let { return saveListening(it.copy(pitch = next)) }
        viewModelScope.launch { settingsRepository.update(SettingsRegistry.ReadAloudPitch, next) }
    }

    fun loadReadAloudVoices() {
        // The panel may open before anything has been read: make sure the voices listed are the chosen engine's.
        readAloudPlayer.useEngine(settings.value.readAloudEngine)
        readAloudPlayer.loadVoices()
    }

    fun updateReadAloudEngine(name: String) {
        readAloudPlayer.useEngine(name)
        readAloudPlayer.loadVoices()
        bookListening.value?.let { return saveListening(it.copy(engine = name, voice = "")) }
        viewModelScope.launch {
            settingsRepository.update(SettingsRegistry.ReadAloudEngine, name)
            // Voice names belong to their engine; the new engine starts on its own default voice.
            settingsRepository.update(SettingsRegistry.ReadAloudVoiceName, "")
        }
    }

    fun updateReadAloudVoice(name: String) {
        readAloudPlayer.setVoice(name)
        bookListening.value?.let { return saveListening(it.copy(voice = name)) }
        viewModelScope.launch { settingsRepository.update(SettingsRegistry.ReadAloudVoiceName, name) }
    }

    internal fun savePronunciation(original: String, spoken: String) {
        val rule = normalizedPronunciations(listOf(SpeechPronunciation(original, spoken))).firstOrNull() ?: return
        updatePronunciations(_pronunciations.value.filterNot { it.original.equals(rule.original, ignoreCase = true) } + rule)
    }

    internal fun removePronunciation(original: String) {
        updatePronunciations(_pronunciations.value.filterNot { it.original.equals(original, ignoreCase = true) })
    }

    private fun updatePronunciations(rules: List<SpeechPronunciation>) {
        val key = pronunciationBookKey ?: return
        val next = normalizedPronunciations(rules)
        pronunciationStore.save(key, next)
        _pronunciations.value = next
        readAloudPlayer.setPronunciations(next)
    }

    fun updateBrightness(percent: Int) {
        viewModelScope.launch { settingsRepository.update(SettingsRegistry.ReaderBrightness, percent) }
    }

    fun updateWarmLight(percent: Int) {
        viewModelScope.launch { settingsRepository.update(SettingsRegistry.ReaderWarmLight, percent) }
    }

    /** Re-runs a dictionary lookup for an arbitrary word (e.g. tapping a synonym), independent of any live selection. */
    fun lookupWord(word: String) {
        lookupSelection(word)
        countLookupNow()
    }

    /** Looks the word the dictionary card is showing up on [source]; only ever on the reader's tap, as it goes online. */
    fun lookupOnline(source: OnlineDictionarySource) {
        val word = currentLookupWord() ?: return
        countLookupNow()
        dictionaryLookupJob?.cancel()
        dictionaryLookupJob = viewModelScope.launch {
            _dictionaryLookup.value = DictionaryLookupState.Online(word, source, OnlineLookupStatus.LOOKING_UP)
            val entry = try {
                onlineDictionary.lookup(word, source, (uiState.value as? ReaderUiState.Loaded)?.bookLanguage)
            } catch (throwable: CancellationException) {
                throw throwable
            } catch (_: Throwable) {
                _dictionaryLookup.value = DictionaryLookupState.Online(word, source, OnlineLookupStatus.FAILED)
                return@launch
            }
            _dictionaryLookup.value = if (entry == null) {
                DictionaryLookupState.Online(word, source, OnlineLookupStatus.NOT_FOUND)
            } else {
                DictionaryLookupState.Found(entry, vocabularyCardRepository.findByWord(entry.headword).toSavedWordStatus())
            }
        }
    }

    fun saveLookupAsNote(entry: DictionaryEntry) {
        val definition = entry.senses.firstOrNull()?.definition ?: return
        createNote("${entry.headword}: $definition")
    }

    /** Saves a dictionary lookup as a vocabulary flashcard, using the current selection as the example sentence. */
    fun saveLookupAsVocabularyCard(entry: DictionaryEntry) {
        val definition = entry.senses.firstOrNull()?.definition ?: return
        val state = uiState.value as? ReaderUiState.Loaded
        val sentence = state?.selection?.selectedText?.takeIf { it.isNotBlank() && !it.equals(entry.headword, ignoreCase = true) }
        countLookupNow()
        viewModelScope.launch {
            vocabularyCardRepository.save(
                word = entry.headword,
                definition = definition,
                sentence = sentence,
                bookId = bookId,
                bookTitle = state?.bookTitle,
            )
            _dictionaryLookup.update { current ->
                if (current is DictionaryLookupState.Found && current.entry.headword == entry.headword) {
                    current.copy(savedStatus = SavedWordStatus.SAVED)
                } else {
                    current
                }
            }
        }
    }

    /**
     * Finds the likeliest unfamiliar words in the chapter on screen - long, rare in the chapter, in the dictionary and
     * not marked as known - with their first definitions.
     */
    fun loadChapterWords() {
        val engine = boundEngine?.takeIf { bookOpen } ?: return
        chapterWordsJob?.cancel()
        chapterWordsJob = viewModelScope.launch {
            if (dictionaryRepository.englishPackState.value !is DictionaryPackState.Installed) {
                _chapterWords.value = ChapterWordsState.DictionaryRequired
                return@launch
            }
            _chapterWords.value = ChapterWordsState.Loading
            val cardsByWord = vocabularyCardRepository.observeAll().first().associateBy { it.word.lowercase() }
            val knownWords = cardsByWord.filterValues { it.known }.keys
            val candidates = unusualWordCandidates(engine.chapterWordCounts(MinUnusualWordLength), knownWords)
            // One hop to IO for all lookups, stopping as soon as there are enough words.
            val bookLanguage = (uiState.value as? ReaderUiState.Loaded)?.bookLanguage
            val words = withContext(dispatchers.io) {
                buildList<ChapterWord> {
                    for (candidate in candidates) {
                        if (size >= MaxChapterWords) break
                        val entry = runCatchingCancellable { dictionaryRepository.lookup(candidate, bookLanguage) }.getOrNull() ?: continue
                        val definition = entry.senses.firstOrNull()?.definition ?: continue
                        if (any { it.word.equals(entry.headword, ignoreCase = true) }) continue
                        add(ChapterWord(word = entry.headword, definition = definition, saved = entry.headword.lowercase() in cardsByWord))
                    }
                }
            }
            _chapterWords.value = ChapterWordsState.Ready(words)
        }
    }

    fun saveChapterWord(word: ChapterWord) {
        val bookTitle = (uiState.value as? ReaderUiState.Loaded)?.bookTitle
        viewModelScope.launch {
            vocabularyCardRepository.save(word = word.word, definition = word.definition, sentence = null, bookId = bookId, bookTitle = bookTitle)
            _chapterWords.update { state ->
                if (state is ChapterWordsState.Ready) {
                    state.copy(words = state.words.map { if (it.word == word.word) it.copy(saved = true) else it })
                } else {
                    state
                }
            }
        }
    }

    fun createUnderline() {
        createAnnotation(type = AnnotationType.UNDERLINE, readerNote = null)
    }

    fun createNote(note: String) {
        createAnnotation(type = AnnotationType.NOTE, readerNote = note)
    }

    /** Edits an existing annotation's note text in place - used by the tablet-landscape side-by-side notes panel. */
    fun updateAnnotationNote(annotation: Annotation, note: String) {
        viewModelScope.launch {
            annotationRepository.update(annotation.copy(readerNote = note.takeIf { it.isNotBlank() }))
        }
    }

    fun updateActiveHighlightColor(colorKey: String) {
        val annotation = activeHighlight() ?: return
        val annotationId = annotation.id
        if (annotation.colorKey.equals(colorKey, ignoreCase = true)) return
        lastUsedHighlightColor = colorKey
        _uiState.update { current ->
            if (current is ReaderUiState.Loaded) {
                current.copy(
                    annotations = current.annotations.map {
                        if (it.id == annotationId) it.copy(colorKey = colorKey) else it
                    },
                )
            } else {
                current
            }
        }
        enqueueHighlightMutation { annotationRepository.update(annotation.copy(colorKey = colorKey)) }
    }

    fun deleteActiveHighlight() {
        val annotation = activeHighlight() ?: return
        _uiState.update { current ->
            if (current is ReaderUiState.Loaded) {
                current.copy(
                    annotations = current.annotations.filterNot { it.id == annotation.id },
                    highlightCard = null,
                )
            } else {
                current
            }
        }
        enqueueHighlightMutation { annotationRepository.softDelete(annotation.id) }
    }

    fun convertActiveHighlightToUnderline() {
        val annotation = activeHighlight() ?: return
        val underline = annotation.copy(type = AnnotationType.UNDERLINE)
        _uiState.update { current ->
            if (current is ReaderUiState.Loaded) {
                current.copy(
                    annotations = current.annotations.map { if (it.id == annotation.id) underline else it },
                    highlightCard = null,
                )
            } else {
                current
            }
        }
        enqueueHighlightMutation { annotationRepository.update(underline) }
    }

    private fun observeTextRecognition(pdf: java.io.File, sha256: String, totalPages: Int) {
        recognitionBook = pdf to sha256
        recognitionJob?.cancel()
        recognitionJob = viewModelScope.launch {
            combine(BookRecognition.progress(appContext, sha256), com.kt.caesuravo.format.ocr.OcrStore.changes) { progress, _ -> progress }
                .conflate().collect { progress ->
                val observation = runCatchingCancellable { withContext(dispatchers.io) {
                    val models = BookRecognition.models(appContext)
                    val store = BookRecognition.store(appContext)
                    val saved = store.savedPages(sha256).size
                    val done = progress?.running != true && totalPages in 1..saved
                    // A book recognised before words broken across lines were joined gets its joins now, once.
                    if (done) {
                        val loaded = uiState.value as? ReaderUiState.Loaded
                        runCatchingCancellable { BookRecognition.finishTextIfComplete(appContext, sha256, totalPages,
                            loaded?.bookTitle.orEmpty(), loaded?.bookAuthor) }
                            .onFailure { Log.e("ReaderViewModel", "Failed to finalize recognized text", it) }
                    }
                    _readingView.value = ReadingViewUi(textActive = textView,
                        textAvailable = (textView && ocrReaderSnapshot?.textEpub != null) || store.textEpub(sha256) != null)
                    Triple(saved, OcrModel.selectableForNewRecognition.filter(models::isInstalled).toSet(), store.textRevision(sha256))
                } }
                val (recognized, installed, revision) = observation.getOrElse {
                    Log.e("ReaderViewModel", "Failed to verify recognized text revision", it)
                    requireOcrReload()
                    return@collect
                }
                if (textView && _readingView.value?.textAvailable == false) {
                    showTextView(false)
                    return@collect
                }
                val suggested = OcrModel.EnglishFast
                _textRecognition.value = TextRecognitionUi(recognized, totalPages, progress?.running == true, installed, suggested)
                // The open engine keeps its immutable snapshot until the user reloads it.
                if (revision != ocrReaderSnapshot?.revision) requireOcrReload()
                delay(RecognitionRefreshMillis)
            }
        }
    }

    private fun requireOcrReload() {
        if (ocrContentReloadRequired) return
        ocrContentReloadRequired = true
        stopReadAloud()
        _ocrCheckpointRecoveryRequired.value = false
        _ocrContentChanged.value = true
    }

    fun dismissOcrContentChanged() {
        _ocrContentChanged.value = false
    }

    fun reloadOcrContent() {
        stopReadAloud()
        flushPendingLocatorWrite()
        restartCfi = (_uiState.value as? ReaderUiState.Loaded)?.currentLocator?.cfi
        _ocrContentChanged.value = false
        bookOpen = false
        _uiState.value = ReaderUiState.Loading
        _engineGeneration.update { it + 1 }
    }

    /**
     * Reads the scanned book as its recognised text (an EPUB, with every style option) or as its scan, at the same
     * printed page. The engine is rebuilt for the other book, as after a renderer restart.
     */
    fun showTextView(text: Boolean) {
        if (text == textView || (text && _readingView.value?.textAvailable != true)) return
        val shown = (uiState.value as? ReaderUiState.Loaded)?.currentLocator
        val page = if (textView) shown?.printedPageIndex else shown?.currentPage?.minus(1)
        flushPendingLocatorWrite()
        stopReadAloud()
        narrationViewGeneration++
        textView = text
        viewSwitchPage = page
        switchingView = true
        restartCfi = if (!text) page?.let(::scanPageCfi) else null
        bookOpen = false
        _readingView.update { it?.copy(textActive = text) }
        _uiState.value = ReaderUiState.Loading
        _engineGeneration.update { it + 1 }
    }

    // A scanned book's text view sets justified text flush left: its long Malayalam words, reflowed from the scan,
    // leave wide gaps when stretched across a line. Any other alignment chosen stands.
    private fun BookStyle.forReadingView(): BookStyle =
        if (textView && textAlign == BookTextAlign.JUSTIFIED) copy(textAlign = BookTextAlign.LEFT) else this

    private fun Locator.toScanLocator(): Locator? {
        val page = printedPageIndex ?: return null
        val total = textViewPages.takeIf { it > 0 } ?: return null
        return Locator(
            cfi = scanPageCfi(page),
            href = null,
            progression = (page + 1f) / total,
            chapterTitle = chapterTitle,
            currentPage = page + 1,
            totalPages = total,
        )
    }

    /** Recognises the open scanned PDF's text in the background, from the page on screen outwards. */
    fun startTextRecognition(model: OcrModel) {
        val (pdf, sha256) = recognitionBook ?: return
        val startPage = ((uiState.value as? ReaderUiState.Loaded)?.currentLocator?.currentPage ?: 1) - 1
        val title = (uiState.value as? ReaderUiState.Loaded)?.bookTitle
        viewModelScope.launch { BookRecognition.start(appContext, pdf, sha256, model, startPage.coerceAtLeast(0), title = title) }
    }

    fun stopTextRecognition() {
        val (_, sha256) = recognitionBook ?: return
        BookRecognition.stop(appContext, sha256)
    }

    /** Stops recognition and deletes the text recognised so far; pages on screen keep theirs until reopened. */
    fun removeRecognizedText() {
        val (_, sha256) = recognitionBook ?: return
        viewModelScope.launch {
            withContext(dispatchers.io) { BookRecognition.remove(appContext, sha256) }
            _textRecognition.update { it?.copy(recognizedPages = 0, running = false) }
            _readingView.update { it?.copy(textAvailable = false) }
        }
    }

    fun dismissActiveHighlight() {
        _uiState.update { current ->
            if (current is ReaderUiState.Loaded) current.copy(highlightCard = null) else current
        }
    }

    fun startReadAloudFromActiveHighlight() {
        if (!settings.value.readerAudioFeaturesEnabled || !ensureOcrCheckpointResolved()) return
        val annotation = activeHighlight() ?: return
        _returnRecap.value = null
        stopReadAloud()
        readAloudPlayer.start(
            rate = settings.value.readAloudRate,
            pitch = settings.value.readAloudPitch,
            voiceName = settings.value.readAloudVoiceName,
            fromCfi = annotation.locator,
            furthestCfi = narrationFurthestCfi,
            speechEngine = settings.value.readAloudEngine,
            wordHighlight = settings.value.displayProfile != DisplayProfile.E_INK,
            segment = settings.value.narrationSegmentConfig(),
        )
        dismissActiveHighlight()
    }

    private fun activeHighlight(): Annotation? {
        val state = uiState.value as? ReaderUiState.Loaded ?: return null
        val annotationId = state.highlightCard?.annotationId ?: return null
        return state.annotations.firstOrNull {
            it.id == annotationId && it.type == AnnotationType.HIGHLIGHT && !it.isCommunityQuote()
        }
    }

    /** Preserve the order of rapid colour/delete/type taps so an older full-row update cannot resurrect stale data. */
    private fun enqueueHighlightMutation(mutation: suspend () -> Unit) {
        val previous = highlightMutationJob
        highlightMutationJob = viewModelScope.launch {
            previous?.join()
            mutation()
        }
    }

    fun createBookmark() {
        val state = uiState.value as? ReaderUiState.Loaded ?: return
        val locator = state.currentLocator ?: return
        val cfi = locator.cfi?.takeIf { it.isNotBlank() } ?: return
        if (state.annotations.any { it.type == AnnotationType.BOOKMARK && it.locator == cfi }) return

        viewModelScope.launch {
            annotationRepository.create(
                bookId = bookId,
                type = AnnotationType.BOOKMARK,
                colorKey = DefaultBookmarkColor,
                locator = cfi,
                chapterTitle = locator.chapterTitle,
                chapterHref = locator.href,
                selectedText = "",
                readerNote = null,
            )
        }
    }

    fun clearSelection() {
        val engine = boundEngine ?: return
        viewModelScope.launch {
            settleLookupCandidate(nextSelection = null)
            engine.clearSelection()
            dictionaryLookupJob?.cancel()
            pendingDictionaryWord = null
            _dictionaryLookup.value = DictionaryLookupState.Hidden
            _uiState.update { current ->
                if (current is ReaderUiState.Loaded) current.copy(selection = null) else current
            }
        }
    }

    fun prepareDictionaryInstall() {
        val word = currentLookupWord() ?: return
        pendingDictionaryWord = word
        dictionaryPickerActive = true
        _dictionaryLookup.value = DictionaryLookupState.Installing(word)
    }

    fun cancelDictionaryInstall() {
        dictionaryPickerActive = false
        pendingDictionaryWord?.let { word ->
            _dictionaryLookup.value = DictionaryLookupState.PackRequired(word)
        }
    }

    fun installEnglishDictionary(sourceUri: String) {
        val word = currentLookupWord() ?: return
        dictionaryPickerActive = false
        // Installing supersedes any pending lookup, but must not itself be cancellable by
        // later selection changes / highlight taps, which only ever touch dictionaryLookupJob.
        dictionaryLookupJob?.cancel()
        dictionaryInstallJob?.cancel()
        dictionaryInstallJob = viewModelScope.launch {
            _dictionaryLookup.value = DictionaryLookupState.Installing(word)
            try {
                dictionaryRepository.installEnglish(sourceUri)
            } catch (throwable: CancellationException) {
                throw throwable
            } catch (throwable: Throwable) {
                _dictionaryLookup.value = DictionaryLookupState.Failed(
                    word,
                    throwable.uiText(R.string.reader_error_dictionary_install_failed),
                )
                return@launch
            }
            dictionaryInstallJob = null
            lookupSelection(word)
        }
    }

    private fun dispatch(target: NavTarget) {
        val engine = boundEngine ?: return
        viewModelScope.launch { engine.goTo(target) }
    }

    private suspend fun applyReaderStyle(engine: BookEngine, snapshot: SettingsSnapshot) {
        engine.applyStyle(
            style = snapshot.toBookStyle(_pdfBookPreferences.value?.rotationDegrees ?: 0).forReadingView(),
            theme = snapshot.readTheme,
        )
    }

    private fun observeAnnotations(engine: BookEngine) {
        engineJobs += viewModelScope.launch {
            // Room's Flow re-emits whenever the annotations table is invalidated by any write
            // (even to a different book), not just when this book's rows actually changed - skip
            // the JS round trip when the content is identical to what we last rendered.
            annotationRepository.observeForBook(bookId).distinctUntilChanged().collectLatest { annotations ->
                val readerAnnotations = withContext(dispatchers.default) { annotations.mapNotNull { it.toReaderAnnotation() } }
                engine.renderAnnotations(readerAnnotations)
                _uiState.update { current ->
                    if (current is ReaderUiState.Loaded) {
                        current.copy(
                            annotations = annotations,
                            highlightCard = current.highlightCard?.takeIf { card ->
                                annotations.any { it.id == card.annotationId && it.type == AnnotationType.HIGHLIGHT }
                            },
                        )
                    } else {
                        current
                    }
                }
            }
        }
    }

    init {
        viewModelScope.launch {
            // Start from what earlier reading measured, then save a few seconds after it last changed: every page
            // turn changes it, and the settings file need not be rewritten that often.
            val saved = settingsRepository.snapshot.first()
            paceTotals.value = ReadingPaceTotals(saved.readerPaceActualSeconds, saved.readerPaceEstimatedSeconds)
            paceTotals.filterNotNull().drop(1).debounce(PaceSaveDebounceMillis).collect { totals ->
                settingsRepository.update(SettingsRegistry.ReaderPaceActualSeconds, totals.actualSeconds)
                settingsRepository.update(SettingsRegistry.ReaderPaceEstimatedSeconds, totals.estimatedSeconds)
            }
        }
        viewModelScope.launch {
            uiState.map { readerState ->
                val loaded = readerState as? ReaderUiState.Loaded
                loaded?.bookTitle to readAloudProgressPercent(loaded?.currentLocator?.progression)
            }
                .distinctUntilChanged()
                .collectLatest { (title, progress) ->
                    readAloudPlayer.updatePresentation(title, progress)
                }
        }
        viewModelScope.launch {
            settings
                .map { it.readerAudioFeaturesEnabled }
                .distinctUntilChanged()
                .collectLatest { enabled ->
                    if (!enabled) stopReadAloud()
                }
        }
    }

    fun onResume() {
        // Time away is not time reading.
        paceTracker.reset()
        readAloudPlayer.readerResumed()
    }

    fun onPause() {
        paceTracker.reset()
        readAloudPlayer.readerPaused()
        flushPendingLocatorWrite()
    }

    /** Guarantees the last-seen position is saved immediately, bypassing the debounce, when the
     *  reader is about to go away (backgrounded or destroyed) and might not get another event. */
    private fun flushPendingLocatorWrite() {
        if (!readAloudPlayer.isOwner) {
            takePendingLocatorWrite()
            return
        }
        val write = takePendingLocatorWrite() ?: return
        // applicationScope, not viewModelScope: same reason - a launch on the cancelled viewModelScope from
        // onCleared() would silently never run its body.
        applicationScope.launch(start = CoroutineStart.UNDISPATCHED) {
            narrationSessionManager.withCheckpoint { saveLocator(write) }
        }
    }

    private fun takePendingLocatorWrite(): PendingLocatorWrite? {
        locatorPersistJob?.cancel()
        locatorPersistJob = null
        // Gate on the owed write, never on the debounce job's isActive: onCleared() runs *after* ViewModel.clear()
        // has already cancelled viewModelScope, so the job is always inactive there and an isActive check would
        // skip exactly the flush this function exists for.
        val write = pendingLocatorWrite
        pendingLocatorWrite = null
        return write
    }

    private suspend fun persistReaderLocator(locator: Locator) {
        if (!readAloudPlayer.isOwner) return
        locator.cfi?.let { cfi ->
            // The WebView bridge can fire several 'relocate' events for a single page turn in
            // quick succession; debounce so each one doesn't hit Room.
            val write = PendingLocatorWrite(cfi, locator.progression, locator.chapterMinutesLeft)
            pendingLocatorWrite = write
            locatorPersistJob?.cancel()
            locatorPersistJob = viewModelScope.launch {
                delay(LocatorPersistDebounceMillis)
                narrationSessionManager.withCheckpoint { saveLocator(write) }
                if (pendingLocatorWrite === write) pendingLocatorWrite = null
            }
        }
    }

    private suspend fun saveLocator(write: PendingLocatorWrite) {
        bookRepository.updateLocator(bookId, write.cfi, write.progression, settings.value.finishedFraction)
        chapterTimeEstimates.record(bookId, write.cfi, write.progression, write.chapterMinutes)
    }

    fun onReaderInteraction() {
        if (bookOpen) readAloudPlayer.readerInteraction()
    }

    override fun onCleared() {
        settleLookupCandidate(nextSelection = null)
        flushPendingLocatorWrite()
        cancelEngineJobs()
        boundEngine?.close()
        boundEngine = null
        releaseOcrSnapshot()
        dictionaryLookupJob?.cancel()
        dictionaryInstallJob?.cancel()
        startReadAloudJob?.cancel()
        readAloudPlayer.release()
    }

    private fun showReturnRecap(previousReadAt: Long?) {
        val awayMillis = System.currentTimeMillis() - (previousReadAt ?: return)
        if (awayMillis < ReturnRecapMinAwayMillis) return
        viewModelScope.launch {
            val annotations = annotationRepository.observeForBook(bookId).first()
            val highlight = annotations
                .firstOrNull { it.type != AnnotationType.BOOKMARK && it.selectedText.isNotBlank() && !it.isCommunityQuote() }
                ?.selectedText
            _returnRecap.value = ReaderRecap(
                awayMillis = awayMillis,
                highlight = highlight,
                dueWords = vocabularyCardRepository.observeDueCount().first(),
                journalText = annotations.filter { it.type == AnnotationType.NOTE && it.colorKey == "journal" }
                    .maxByOrNull { it.createdAt }?.readerNote?.takeIf { it.isNotBlank() },
            )
        }
    }

    private fun cancelEngineJobs() {
        engineJobs.forEach { it.cancel() }
        engineJobs.clear()
    }

    private fun createAnnotation(type: AnnotationType, colorKey: String = DefaultAnnotationColor, readerNote: String?) {
        val engine = boundEngine ?: return
        val selection = (uiState.value as? ReaderUiState.Loaded)?.selection ?: return
        val existing = (uiState.value as? ReaderUiState.Loaded)?.annotations.orEmpty()
        viewModelScope.launch {
            val exact = existing.exactEditableMark(selection.cfi, type)
            // Selecting across a highlight (or underline) of the same kind grows that one instead of stacking a second.
            val candidates = if (type == AnnotationType.NOTE) {
                emptyList()
            } else {
                // Only ranges in the selection's own section (the CFI before '!') can overlap it.
                val section = selection.cfi.substringBefore('!')
                existing.filter {
                    it.type == type && it.locator.startsWith(CfiPrefix) && it.locator != selection.cfi &&
                        it.locator.substringBefore('!') == section
                }
            }
            val union = runCatchingCancellable { engine.mergeRanges(selection.cfi, candidates.map { it.locator }) }.getOrNull()
            val swallowed = union?.merged?.let { merged -> candidates.filter { it.locator in merged } }.orEmpty()
            if (exact != null) {
                annotationRepository.update(
                    exact.copy(
                        colorKey = colorKey,
                        selectedText = selection.selectedText.ifBlank { exact.selectedText },
                        chapterTitle = selection.chapterTitle ?: exact.chapterTitle,
                        readerNote = readerNote?.takeIf { it.isNotBlank() } ?: exact.readerNote,
                    ),
                )
            } else if (union != null && swallowed.isNotEmpty()) {
                val kept = swallowed.minBy { it.createdAt }
                val notes = (swallowed.map { it.readerNote } + readerNote).mapNotNull { it?.trim()?.ifEmpty { null } }.distinct()
                annotationRepository.update(
                    kept.copy(
                        locator = union.cfi,
                        selectedText = union.text.ifBlank { selection.selectedText },
                        colorKey = colorKey,
                        readerNote = notes.joinToString("\n\n").ifEmpty { null },
                    ),
                )
                annotationRepository.softDeleteAll(swallowed.map { it.id } - kept.id)
            } else {
                annotationRepository.create(
                    bookId = bookId,
                    type = type,
                    colorKey = colorKey,
                    locator = selection.cfi,
                    chapterTitle = selection.chapterTitle,
                    chapterHref = null,
                    selectedText = selection.selectedText,
                    readerNote = readerNote?.takeIf { it.isNotBlank() },
                )
            }
            lookupCandidate = null
            engine.clearSelection()
            dictionaryLookupJob?.cancel()
            pendingDictionaryWord = null
            _dictionaryLookup.value = DictionaryLookupState.Hidden
            _uiState.update { current ->
                if (current is ReaderUiState.Loaded) current.copy(selection = null) else current
            }
        }
    }

    /**
     * The single word whose definition card is showing, and since when. It counts toward Learn words only when the
     * lookup looks meant: the card stayed up a moment ([IntentionalLookupMillis]) and the word was then let go as it
     * was. The first word of a highlight-to-be shows its card too; growing into a phrase or becoming a highlight
     * discards it. Reading it online, saving it or tapping a synonym counts at once. Either way only a word the
     * offline dictionary has an entry for is counted: Learn words lists things to learn, not names or typos.
     */
    private var lookupCandidate: LookupCandidate? = null

    private data class LookupCandidate(val word: String, val shownAt: Long, val found: Boolean = false, val wanted: Boolean = false)

    private fun settleLookupCandidate(nextSelection: String?) {
        val candidate = lookupCandidate ?: return
        val next = nextSelection?.trim().orEmpty()
        if (next.equals(candidate.word, ignoreCase = true)) return
        lookupCandidate = null
        if (next.contains(candidate.word, ignoreCase = true) || !candidate.found) return
        if (System.currentTimeMillis() - candidate.shownAt >= IntentionalLookupMillis) countLookup(candidate.word)
    }

    /** Counts the showing word as soon as the dictionary has found it (at once if it already has). */
    private fun countLookupNow() {
        val candidate = lookupCandidate ?: return
        if (!candidate.found) {
            lookupCandidate = candidate.copy(wanted = true)
            return
        }
        lookupCandidate = null
        countLookup(candidate.word)
    }

    private fun countLookup(word: String) {
        // Outlives the reader: the word is usually let go as the reader closes or the page turns.
        applicationScope.launch {
            wordLookupStatRepository.recordLookup(word, settingsRepository.snapshot.first().lookupWriterOrigin())
        }
    }

    private fun lookupSelection(selectedText: String?) {
        if (!selectedText.isNullOrBlank()) {
            startReadAloudJob?.cancel()
            readAloudPlayer.pauseForLookup()
        }
        settleLookupCandidate(selectedText)
        dictionaryLookupJob?.cancel()
        val word = selectedText?.toDictionaryWord()
        if (word == null) {
            if (dictionaryPickerActive) return
            _dictionaryLookup.value = selectedText?.toLookupPhrase()?.let(DictionaryLookupState::Phrase)
                ?: DictionaryLookupState.Hidden
            return
        }
        pendingDictionaryWord = word
        if (dictionaryRepository.englishPackState.value !is DictionaryPackState.Installed) {
            _dictionaryLookup.value = DictionaryLookupState.PackRequired(word)
            return
        }
        if (lookupCandidate?.word != word) lookupCandidate = LookupCandidate(word, System.currentTimeMillis())
        dictionaryLookupJob = viewModelScope.launch {
            _dictionaryLookup.value = DictionaryLookupState.LookingUp(word)
            val entry = try {
                dictionaryRepository.lookup(word, (uiState.value as? ReaderUiState.Loaded)?.bookLanguage)
            } catch (throwable: CancellationException) {
                throw throwable
            } catch (throwable: Throwable) {
                _dictionaryLookup.value = DictionaryLookupState.Failed(
                    word,
                    throwable.uiText(R.string.reader_error_dictionary_lookup_failed),
                )
                return@launch
            }
            if (entry != null) lookupCandidate?.takeIf { it.word == word }?.let { candidate ->
                lookupCandidate = candidate.copy(found = true)
                if (candidate.wanted) countLookupNow()
            }
            _dictionaryLookup.value = if (entry == null) {
                DictionaryLookupState.NotFound(word)
            } else {
                DictionaryLookupState.Found(entry, vocabularyCardRepository.findByWord(entry.headword).toSavedWordStatus())
            }
        }
    }

    private fun currentLookupWord(): String? = when (val state = _dictionaryLookup.value) {
        is DictionaryLookupState.PackRequired -> state.word
        is DictionaryLookupState.Installing -> state.word
        is DictionaryLookupState.Failed -> state.word
        is DictionaryLookupState.NotFound -> state.word
        is DictionaryLookupState.Online -> state.word
        is DictionaryLookupState.Phrase -> state.phrase
        else -> pendingDictionaryWord
    }
}

internal fun SettingsSnapshot.lookupWriterOrigin(): String =
    deviceName.trim().ifBlank { "Caesuravo" }

private val SettingsSnapshot.selectedImportedFont
    get() = readerCustomFontId?.let { selectedId -> readerImportedFonts.firstOrNull { it.id == selectedId } }

private val SettingsSnapshot.readerFontFamilyCss: String
    get() = if (selectedImportedFont != null) "'CaesuravoImportedReaderFont', serif" else readerFontFamily.cssFamily

internal fun SettingsSnapshot.toBookStyle(pdfRotationDegrees: Int = 0): BookStyle = BookStyle(
    fontSizePercent = readerFontSizePercent,
    lineHeight = readerLineHeight,
    fontFamily = readerFontFamilyCss,
    customFontFileName = selectedImportedFont?.fileName,
    sideMarginPercent = readerSideMarginPercent,
    overridePublisherTypography = !readerUsePublisherStyles,
    bionicReading = readerBionicReading,
    boldText = readerBolderText,
    textAlign = when (readerTextAlign) {
        ReaderTextAlign.BOOK -> BookTextAlign.BOOK
        ReaderTextAlign.JUSTIFIED -> BookTextAlign.JUSTIFIED
        ReaderTextAlign.LEFT -> BookTextAlign.LEFT
        ReaderTextAlign.CENTER -> BookTextAlign.CENTER
        ReaderTextAlign.RIGHT -> BookTextAlign.RIGHT
    },
    hyphenation = when (readerHyphenation) {
        ReaderHyphenation.BOOK -> BookHyphenation.BOOK
        ReaderHyphenation.ON -> BookHyphenation.ON
        ReaderHyphenation.OFF -> BookHyphenation.OFF
    },
    // A sliding page is a run of partial refreshes on E-Ink: all ghosting, and slower than a plain flip.
    pageTurnAnimation = readerPageTurnAnimation && displayProfile != DisplayProfile.E_INK,
    pdfCropMargins = readerPdfCropMargins,
    pdfFitWidth = readerPdfFitWidth,
    pdfRotationDegrees = pdfRotationDegrees,
)

private val ReaderFontFamily.cssFamily: String
    get() = when (this) {
        ReaderFontFamily.SERIF -> "'Libron', serif"
        ReaderFontFamily.SANS -> "sans-serif"
        ReaderFontFamily.MONO -> "monospace"
    }

internal val SettingsSnapshot.readTheme: ReadTheme
    get() = when {
        displayProfile.isMonochrome(einkPalette) -> Palette.EinkBackground.toReadTheme(Palette.EinkForeground)
        readerTheme == ReaderTheme.LIGHT -> Palette.ReaderLightBackground.toReadTheme(Palette.ReaderLightText)
        readerTheme == ReaderTheme.PAPER -> Palette.ReaderPaperBackground.toReadTheme(Palette.ReaderPaperText)
        readerTheme == ReaderTheme.SEPIA -> Palette.ReaderSepiaBackground.toReadTheme(Palette.ReaderSepiaText)
        readerTheme == ReaderTheme.MINT -> Palette.ReaderMintBackground.toReadTheme(Palette.ReaderMintText)
        readerTheme == ReaderTheme.SKY -> Palette.ReaderSkyBackground.toReadTheme(Palette.ReaderSkyText)
        readerTheme == ReaderTheme.ROSE -> Palette.ReaderRoseBackground.toReadTheme(Palette.ReaderRoseText)
        readerTheme == ReaderTheme.DARK -> Palette.ReaderDarkBackground.toReadTheme(Palette.ReaderDarkText)
        readerTheme == ReaderTheme.OLED -> Palette.ReaderOledBackground.toReadTheme(Palette.ReaderOledText)
        themeMode == ThemeMode.DARK -> Palette.ReaderDarkBackground.toReadTheme(Palette.ReaderDarkText)
        else -> Palette.ReaderPaperBackground.toReadTheme(Palette.ReaderPaperText)
    }.copy(
        eink = displayProfile == DisplayProfile.E_INK,
        monochrome = displayProfile.isMonochrome(einkPalette),
    )

private fun androidx.compose.ui.graphics.Color.toReadTheme(textColor: androidx.compose.ui.graphics.Color): ReadTheme =
    ReadTheme(backgroundColorArgb = toArgb(), textColorArgb = textColor.toArgb())

/** A locator write the debounce still owes the database, kept so teardown can flush it without the job. */
private data class PendingLocatorWrite(
    val cfi: String,
    val progression: Float,
    val chapterMinutes: Int?,
)

private data class BookStyleOverride(
    val fontSizePercent: Int? = null,
    val lineHeight: Float? = null,
    val fontFamily: ReaderFontFamily? = null,
    val sideMarginPercent: Int? = null,
)

private fun Book.toStyleOverrideOrNull(): BookStyleOverride? {
    if (customFontSizePercent == null && customLineHeight == null && customFontFamily == null && customSideMarginPercent == null) {
        return null
    }
    return BookStyleOverride(
        fontSizePercent = customFontSizePercent,
        lineHeight = customLineHeight,
        fontFamily = customFontFamily?.let { name -> ReaderFontFamily.entries.firstOrNull { it.name == name } },
        sideMarginPercent = customSideMarginPercent,
    )
}

private fun Annotation.toReaderAnnotation(): ReaderAnnotation? {
    if (type == AnnotationType.BOOKMARK || (type == AnnotationType.NOTE && colorKey == "journal")) return null
    val cfi = locator.ifBlank { "text:${id}" }
    return ReaderAnnotation(
        id = id.toString(),
        type = type.toReaderAnnotationType(),
        cfi = cfi,
        colorKey = colorKey,
        note = readerNote,
        text = selectedText,
    )
}

internal fun List<Annotation>.exactEditableMark(selectionCfi: String, type: AnnotationType): Annotation? =
    takeUnless { type == AnnotationType.NOTE }
        ?.firstOrNull { it.type == type && it.locator == selectionCfi && !it.isCommunityQuote() }

private fun AnnotationType.toReaderAnnotationType(): ReaderAnnotationType = when (this) {
    AnnotationType.HIGHLIGHT -> ReaderAnnotationType.HIGHLIGHT
    AnnotationType.UNDERLINE -> ReaderAnnotationType.UNDERLINE
    AnnotationType.BOOKMARK -> ReaderAnnotationType.BOOKMARK
    AnnotationType.NOTE -> ReaderAnnotationType.NOTE
}

internal fun String.toDictionaryWord(): String? {
    val candidate = trim().trim(*SelectionEdgePunctuation)
    return candidate.takeIf { DictionarySelectionWordRegex.matches(it) }
}

/**
 * A short multi-word selection to look up whole on the web, with its line breaks and runs of spaces made single
 * spaces. Null for one word, a long passage, or text broken by quotes, brackets or sentence punctuation: those are
 * reading, not a name or an idiom. Full stops stay allowed, for "St. Petersburg" and "J. R. R. Tolkien".
 */
internal fun String.toLookupPhrase(): String? {
    // Selections change on every handle drag and can span pages: rule long ones out before any regex work. Even
    // collapsed whitespace can't shrink a phrase's worth of text past this.
    if (length > MaxLookupPhraseChars * MaxRawPhraseCharsFactor) return null
    val phrase = trim().trim(*SelectionEdgePunctuation).replace(SelectionWhitespaceRegex, " ")
    if (phrase.length > MaxLookupPhraseChars || phrase.any { it in PhraseBreakCharacters }) return null
    val words = phrase.split(' ')
    if (words.size !in 2..MaxLookupPhraseWords || words.none { word -> word.any(Char::isLetter) }) return null
    return phrase
}

private val SelectionEdgePunctuation = charArrayOf('“', '”', '‘', '’', '\'', '"', '.', ',', ';', ':', '!', '?', '(', ')', '[', ']')
private const val PhraseBreakCharacters = "!?;:\"“”()[]{}…"
private val SelectionWhitespaceRegex = Regex("\\s+")
private const val MaxLookupPhraseWords = 6
private const val MaxLookupPhraseChars = 80
private const val MaxRawPhraseCharsFactor = 2

/** How long a word's definition must stay up before letting it go counts as a lookup. */
private const val IntentionalLookupMillis = 1_500L
private const val SpeechInteractionIntervalMillis = 30_000L
private const val MaxChapterWords = 25

/** Reopening a book within this long of last reading it is just carrying on, not a return worth a recap. */
private const val ReturnRecapMinAwayMillis = 12 * 60 * 60 * 1000L

private const val DefaultAnnotationColor = "yellow"
private const val CfiPrefix = "epubcfi("
private const val DefaultBookmarkColor = "bookmark"
private const val StyleUpdateDebounceMillis = 80L
private const val PaceSaveDebounceMillis = 10_000L
private const val LocatorPersistDebounceMillis = 400L
private const val RecentLookupsLimit = 5
private const val MaxPdfThumbnailCache = 72
private const val PdfPreferencesFile = "pdf_reader_preferences"

/** No page turn for this long ends the current reading session (PROMPT: idle stops a session). */

private const val SearchDebounceMillis = 400L
// Letters and the marks joined to them: Malayalam and Tamil vowel signs (and viramas) are marks, not letters.
private val DictionarySelectionWordRegex = Regex("^[\\p{L}\\p{M}]+(?:['’\\-][\\p{L}\\p{M}]+)*$")

internal fun readAloudProgressPercent(progression: Float?): Int? =
    progression?.times(100)?.roundToInt()?.coerceIn(0, 100)

private const val FromStartKey = "fromStart"

// How often pages on screen pick up newly recognised text while recognition runs.
private const val RecognitionRefreshMillis = 2_000L

// A scanned PDF's page as the reader locates it: the page's section in pdf.js's spine.
internal fun scanPageCfi(pageIndex: Int) = "epubcfi(/6/${2 * (pageIndex + 1)})"

internal fun scanPageIndex(cfi: String): Int? =
    Regex("^epubcfi\\(/6/(\\d+)\\)$").matchEntire(cfi)?.groupValues?.get(1)?.toIntOrNull()?.let { it / 2 - 1 }?.takeIf { it >= 0 }

internal fun readerResumeLocator(
    explicitTarget: String?,
    fromStart: Boolean,
    visualLocator: String?,
    visualActivitySequence: Long,
    narrationLocator: String?,
    narrationActivitySequence: Long,
): String? =
    explicitTarget
        ?: if (!fromStart && narrationActivitySequence > visualActivitySequence) narrationLocator ?: visualLocator
        else visualLocator

internal fun shouldPersistVisualPosition(locator: Locator): Boolean = !locator.preserveVisualPosition
