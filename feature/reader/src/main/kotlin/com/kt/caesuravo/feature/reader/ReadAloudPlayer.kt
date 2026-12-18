package com.kt.caesuravo.feature.reader

import com.kt.caesuravo.core.datastore.settings.NarrationSegmentMode
import com.kt.caesuravo.core.datastore.settings.SettingsSnapshot
import com.kt.caesuravo.reader.api.BookEngine
import com.kt.caesuravo.reader.api.RecordedSpeech
import com.kt.caesuravo.reader.api.SpeechChunk
import com.kt.caesuravo.reader.api.SpeechSentence
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What the read-aloud bar shows. */
data class ReadAloudState(
    val active: Boolean = false,
    val playing: Boolean = false,
    val playWhenReady: Boolean = false,
    val rate: Float = 1f,
    val pitch: Float = 1f,
    val sleepTimerMinutes: Int = 0,
    val voiceMissing: Boolean = false,
    val resumeFailed: Boolean = false,
    val invalidFurthest: Boolean = false,
    val navigationFailed: Boolean = false,
    val checkpointFailed: Boolean = false,
    val speechFailed: Boolean = false,
    val awaitingContinuation: Boolean = false,
    val canRepeatSegment: Boolean = false,
    val canPlayPreviousSegment: Boolean = false,
    val canSkipCurrentSegment: Boolean = false,
    /** The reaction timeout ended the session; cleared by the next [ReadAloudPlayer.start]. */
    val expired: Boolean = false,
    val bedtime: Boolean = false,
    val recordedBookMinutes: Int? = null,
    val recordedSectionMinutes: Int? = null,
) {
    val canPlayNextSegment: Boolean get() = awaitingContinuation || canSkipCurrentSegment
}

internal data class NarrationSegmentConfig(
    val mode: NarrationSegmentMode = NarrationSegmentMode.SENTENCE,
    val sentenceCount: Int = 3,
    val paragraphCount: Int = 2,
    val durationSeconds: Int = 60,
    val completionSound: Boolean = true,
    /** How long a finished segment may go unanswered before the session ends; 0 disables the timeout. */
    val reactionTimeoutSeconds: Int = 15,
    val bedtime: Boolean = false,
    val reminder: BedtimeSegment? = null,
    val previous: BedtimeSegment? = null,
    /** When Previous starts a silent session, NEXT returns to the original reminder. */
    val returnReminder: BedtimeSegment? = null,
)

internal fun SettingsSnapshot.narrationSegmentConfig(
    bedtime: Boolean = false,
    reminder: BedtimeSegment? = null,
    previous: BedtimeSegment? = null,
    returnReminder: BedtimeSegment? = null,
) = NarrationSegmentConfig(
    returnReminder = returnReminder,
    previous = previous,
    reminder = reminder,
    bedtime = bedtime,
    // Continuous playback has no stop at which to ask for a response.
    mode = if (bedtime && narrationSegmentMode == NarrationSegmentMode.CONTINUOUS)
        NarrationSegmentMode.PARAGRAPH else narrationSegmentMode,
    sentenceCount = narrationSentenceCount,
    paragraphCount = narrationParagraphCount,
    durationSeconds = narrationDurationSeconds,
    completionSound = narrationCompletionSound,
    reactionTimeoutSeconds = narrationReactionTimeoutSeconds,
)

/**
 * Reads the open book aloud a chapter at a time: the engine supplies sentences and highlights the one being
 * spoken word by word (turning pages as speech moves on), [output] speaks them. State changes run on [scope].
 */
internal class ReadAloudPlayer(
    private val output: SpeechOutput,
    private val scope: CoroutineScope,
    private val engine: () -> BookEngine?,
    private val onSpeaking: () -> Unit,
    private val focus: PlaybackFocus,
    private val onSentenceCompleted: suspend (SpeechUtterance) -> Unit = {},
    private val nowMillis: () -> Long = { System.nanoTime() / 1_000_000L },
    // Android supplies elapsedRealtime for deadlines, independently of active narration duration.
    private val reactionClock: () -> Long = nowMillis,
    private val onBedtimeSegment: (BedtimeSegment) -> Unit = {},
) : SpeechOutput.Listener {
    private val _state = MutableStateFlow(ReadAloudState())
    val state: StateFlow<ReadAloudState> = _state
    private val _chapterProgress = MutableStateFlow(0f)
    val chapterProgress: StateFlow<Float> = _chapterProgress
    val voices: StateFlow<List<SpeechVoiceOption>> = output.voices
    val engines: StateFlow<List<SpeechEngineOption>> = output.engines

    private var queue: List<SpeechUtterance> = emptyList()
    private var sourceSentences: List<SpeechSentence> = emptyList()
    private var pronunciations: List<SpeechPronunciation> = emptyList()
    private var frenchHonorific = false
    private var pronouncer = SpeechPronouncer(emptyList())
    private var batchesById = mutableMapOf<String, SpeechBatch>()
    private var completedPartsByBatch = mutableMapOf<String, MutableSet<Int>>()
    private var lastMarkedSource: String? = null
    private var lastMarkedStart = 0
    private var lastMarkedEnd = 0
    private var position = 0
    private var chapterStartProgress = 0f
    private var progressOffsets = IntArray(1)

    // Each recorded queue contains the remainder of one EPUB section. The audio
    // timestamps may be book-wide and discontinuous, so sum only the clips we play.
    private var laterAudioMs: Long? = null
    private var recordedRemaining: LongArray? = null

    private fun recordedDurations(): LongArray? {
        if (queue.firstOrNull()?.recording == null) return null
        val suffix = LongArray(queue.size + 1)
        for (i in queue.indices.reversed()) {
            val clips = queue[i].recording?.clips ?: return null
            var duration = suffix[i + 1]
            for (clip in clips) {
                if (clip.startMs < 0 || clip.endMs <= clip.startMs) return null
                val length = clip.endMs - clip.startMs
                if (Long.MAX_VALUE - duration < length) return null
                duration += length
            }
            suffix[i] = duration
        }
        return suffix
    }

    private fun updateRecordedTime(index: Int) {
        val remainingMs = recordedRemaining?.getOrNull(index) ?: 0L
        val rate = _state.value.rate
        val minutes = if (remainingMs > 0 && rate > 0 && rate.isFinite()) {
            kotlin.math.ceil(remainingMs / (60_000.0 * rate)).toInt()
        } else null
        val bookMinutes = laterAudioMs?.takeIf { minutes != null && it > 0 && it <= Long.MAX_VALUE - remainingMs }
            ?.let { kotlin.math.ceil((remainingMs + it) / (60_000.0 * rate)) }
            ?.takeIf { it <= Int.MAX_VALUE }?.toInt()
        if (minutes != _state.value.recordedSectionMinutes || bookMinutes != _state.value.recordedBookMinutes) {
            _state.update { it.copy(recordedSectionMinutes = minutes, recordedBookMinutes = bookMinutes) }
        }
    }

    private fun rebuildProgressOffsets() {
        recordedRemaining = recordedDurations()
        progressOffsets = IntArray(queue.size + 1)
        queue.forEachIndexed { index, utterance ->
            progressOffsets[index + 1] = progressOffsets[index] + utterance.text.length
        }
    }

    private fun updateChapterProgress(index: Int = position, offset: Int = 0) {
        if (recordedRemaining != null) updateRecordedTime(index)
        val total = progressOffsets.last()
        val completed = progressOffsets.getOrElse(index) { total } + offset
        val fraction = if (total > 0) completed.toFloat() / total else 0f
        _chapterProgress.value = (chapterStartProgress + (1f - chapterStartProgress) * fraction).coerceIn(0f, 1f)
    }
    private var playbackGeneration = 0L
    private var queueGeneration = 0L
    private val callbackMutex = Mutex()
    private var segmentConfig = NarrationSegmentConfig(mode = NarrationSegmentMode.CONTINUOUS)
    private var sessionConfig = segmentConfig
    private var segmentSentences = 0
    private var segmentParagraphs = 0
    private var segmentElapsedMs = 0L
    private var segmentPlayingSince: Long? = null
    private val segmentHistory = mutableListOf<SegmentHistoryEntry>()
    private var segmentHistoryIndex = -1
    private var activeSegmentHistory: SegmentHistoryEntry? = null
    private var pendingSegmentEndLocator: String? = null
    private var pendingSegmentEndSourceId: String? = null
    private var segmentStartPending = false
    private var replayingSegment = false
    private var segmentChapterKey: String? = null
    private var chapterBoundaryPending = false
    private var paragraphSectionEndPending = false
    private var seekingNextParagraph = false
    private var furthestLocator: String? = null
    private var lastSegmentActionAt: Long? = null
    private enum class SegmentAction { NEXT, PREVIOUS, REPEAT }
    private var lastSegmentAction: SegmentAction? = null
    private var needsBedtimeOrigin = false
    private var previousLookup: Job? = null

    /** Last queued TTS utterance or final target in the active recording window. */
    private var enqueued = -1
    private var endOfBook = false
    private var navigationRetryPending = false

    private var ttsReady = false

    /** Set once the speech engine sends a word range; not every engine does. */
    private var reportsWordRanges = false

    /** Off for E-Ink: a highlight that moves every word is a partial panel refresh every few hundred ms. */
    private var wordHighlight = true
    private var sleepJob: Job? = null
    private var waitingJob: Job? = null
    private var waitingDeadline: Long? = null
    private var initialJob: Job? = null
    private var chunkJob: Job? = null
    private var chunkRequest: Any? = null
    private var pendingSpeechStart: Pair<String?, String?>? = null

    /** Paused only because another app took audio focus for a moment, so reading picks up again when it is back. */
    private var resumeOnFocusGain = false

    init {
        output.listener = this
    }

    /** With [wordHighlight] off the page marks the sentence being read instead of following each word. */
    fun start(
        rate: Float,
        pitch: Float,
        voiceName: String,
        fromCfi: String? = null,
        furthestCfi: String? = null,
        restartActiveSession: Boolean = false,
        speechEngine: String = "",
        wordHighlight: Boolean = true,
        segment: NarrationSegmentConfig = NarrationSegmentConfig(mode = NarrationSegmentMode.CONTINUOUS),
    ) {
        // Resume Furthest restarts playback and would otherwise cancel an overdue timer.
        if (expireIfDue() || (restartActiveSession && _state.value.expired)) return
        val sleepTimerMinutes = _state.value.sleepTimerMinutes.takeIf { restartActiveSession } ?: 0
        if (_state.value.active) {
            if (!restartActiveSession) return
            stop(preserveSleepTimer = true)
        }
        val bookEngine = engine() ?: return
        ++playbackGeneration
        this.wordHighlight = wordHighlight
        sessionConfig = segment
        segmentConfig = segment
        furthestLocator = furthestCfi
        segmentHistory.clear()
        segmentHistoryIndex = -1
        activeSegmentHistory = null
        pendingSegmentEndLocator = null
        pendingSegmentEndSourceId = null
        navigationRetryPending = false
        needsBedtimeOrigin = segment.bedtime && segment.reminder == null
        lastSegmentAction = when {
            segment.returnReminder != null -> SegmentAction.PREVIOUS
            segment.reminder != null -> SegmentAction.NEXT
            else -> null
        }
        lastSegmentActionAt = lastSegmentAction?.let { nowMillis() }
        segmentStartPending = true
        replayingSegment = false
        chapterBoundaryPending = false
        paragraphSectionEndPending = false
        resetSegmentCounters()
        reportsWordRanges = false
        output.setEngine(speechEngine)
        _state.value = ReadAloudState(
            active = true,
            bedtime = segment.bedtime,
            playWhenReady = true,
            rate = rate,
            pitch = pitch,
            sleepTimerMinutes = sleepTimerMinutes,
        )
        output.setRate(rate)
        output.setPitch(pitch)
        output.setVoice(voiceName)
        ttsReady = false
        requestSpeechStart(bookEngine, fromCfi, furthestCfi)
    }

    // An EPUB with its own narration can play even on a device without a TTS voice.
    private suspend fun prepareChunk(chunk: SpeechChunk): Boolean {
        if (chunk.navigationFailed || chunk.resumeFailed || chunk.sentences.isEmpty() ||
            chunk.sentences.first().recording != null || ttsReady) return true
        ttsReady = suspendCancellableCoroutine { continuation ->
            output.prepare { available -> if (continuation.isActive) continuation.resume(available) }
        }
        return ttsReady
    }

    private fun voiceUnavailable() {
        stop()
        _state.update { it.copy(voiceMissing = true) }
    }

    fun togglePlayback() {
        if (expireIfDue()) return
        val current = _state.value
        if (!current.active) return
        if (current.playWhenReady) pause() else play()
    }

    /** Deliberate interaction suspends a pending reaction deadline. Keep the next segment intact. */
    fun pauseForLookup() {
        if (expireIfDue() || !_state.value.active) return
        pause()
        cancelWaitingTimeout()
    }

    fun pause() {
        if (expireIfDue() || !_state.value.active) return
        val releaseFocus = resumeOnFocusGain || _state.value.playWhenReady
        resumeOnFocusGain = false
        val wasPlaying = _state.value.playing
        if (wasPlaying) stopSegmentClock()
        _state.update { it.copy(playing = false, playWhenReady = false) }
        if (wasPlaying) {
            batchesById.clear()
            completedPartsByBatch.clear()
            output.stop()
        }
        if (wasPlaying || releaseFocus) focus.abandon()
    }

    /** Plays if paused, from the sentence that was being read. */
    fun play() {
        if (expireIfDue() || !_state.value.active || _state.value.playing) return
        if (navigationRetryPending) {
            navigationRetryPending = false
            _state.update { it.copy(navigationFailed = false, playing = false, playWhenReady = true) }
            val start = pendingSpeechStart
            val bookEngine = engine()
            if (start != null && bookEngine != null) requestSpeechStart(bookEngine, start.first, start.second)
            else nextChapter()
            return
        }
        if (chapterBoundaryPending) {
            chapterBoundaryPending = false
            paragraphSectionEndPending = false
            enterAwaitingContinuation()
            return
        }
        if (_state.value.awaitingContinuation) {
            advanceSegment()
            return
        }
        resumeOnFocusGain = false
        _state.update { it.copy(playWhenReady = true) }
        if (queue.isNotEmpty() && chunkRequest == null) resume()
    }

    /** Jumps [sentences] forward (positive) or back (negative) and reads from there; past the chapter's end, moves on. */
    fun skip(sentences: Int) {
        if (expireIfDue() || !_state.value.active || queue.isEmpty() || chunkRequest != null) return
        val target = position + sentences
        if (target > queue.lastIndex) {
            if (!endOfBook) {
                resumeOnFocusGain = false
                _state.update { it.copy(playWhenReady = true) }
                output.stop()
                nextChapter()
            }
            return
        }
        position = target.coerceAtLeast(0)
        resumeOnFocusGain = false
        resume()
    }

    fun stop() = stop(preserveSleepTimer = false)

    private fun stop(preserveSleepTimer: Boolean) {
        ++playbackGeneration
        cancelWaitingTimeout()
        if (!preserveSleepTimer) {
            sleepJob?.cancel()
            sleepJob = null
        }
        previousLookup?.cancel()
        previousLookup = null
        initialJob?.cancel()
        initialJob = null
        chunkJob?.cancel()
        chunkJob = null
        chunkRequest = null
        pendingSpeechStart = null
        output.stop()
        focus.abandon()
        resumeOnFocusGain = false
        stopSegmentClock()
        segmentHistory.clear()
        segmentHistoryIndex = -1
        activeSegmentHistory = null
        pendingSegmentEndLocator = null
        pendingSegmentEndSourceId = null
        navigationRetryPending = false
        chapterBoundaryPending = false
        seekingNextParagraph = false
        val wasActive = _state.value.active
        queue = emptyList()
        sourceSentences = emptyList()
        laterAudioMs = null
        recordedRemaining = null
        progressOffsets = IntArray(1)
        chapterStartProgress = 0f
        _chapterProgress.value = 0f
        batchesById.clear()
        completedPartsByBatch.clear()
        position = 0
        enqueued = -1
        _state.value = ReadAloudState(
            rate = _state.value.rate,
            pitch = _state.value.pitch,
            sleepTimerMinutes = _state.value.sleepTimerMinutes.takeIf { preserveSleepTimer } ?: 0,
        )
        if (wasActive) {
            val stoppedGeneration = playbackGeneration
            val bookEngine = engine()
            scope.launch { if (stoppedGeneration == playbackGeneration) bookEngine?.stopSpeech() }
        }
    }

    fun dismissVoiceMissing() {
        _state.update { it.copy(voiceMissing = false) }
    }

    fun dismissResumeFailed() {
        _state.update { it.copy(resumeFailed = false, invalidFurthest = false) }
    }

    fun dismissCheckpointFailed() {
        _state.update { it.copy(checkpointFailed = false) }
    }

    fun dismissSpeechFailed() {
        _state.update { it.copy(speechFailed = false) }
    }

    fun dismissNavigationFailed() {
        _state.update { it.copy(navigationFailed = false) }
    }

    fun setRate(rate: Float) {
        output.setRate(rate)
        _state.update { it.copy(rate = rate) }
        if (chunkRequest == null) updateRecordedTime(position)
        // A new rate only applies to what the engine is asked to speak next, so restart the current sentence.
        if (_state.value.playing && chunkRequest == null) speakFromPosition()
    }

    fun setPitch(pitch: Float) {
        output.setPitch(pitch)
        _state.update { it.copy(pitch = pitch) }
        // Android only applies pitch to newly queued speech, so restart the current sentence.
        if (_state.value.playing && chunkRequest == null) speakFromPosition()
    }

    /** Reads with the text-to-speech engine of package [name] (blank: default). A different engine ends any reading in progress. */
    fun useEngine(name: String) {
        if (!output.setEngine(name)) return
        if (_state.value.active) stop()
        reportsWordRanges = false
    }

    fun loadVoices() {
        output.prepare { }
    }

    fun setVoice(name: String) {
        output.setVoice(name)
        if (queue.firstOrNull()?.recording != null) return
        // A different voice may come from an engine that does (or does not) report word ranges; learn it again.
        reportsWordRanges = false
        if (_state.value.playing && chunkRequest == null) speakFromPosition()
    }

    fun setPronunciations(rules: List<SpeechPronunciation>, frenchHonorific: Boolean = this.frenchHonorific) {
        val next = normalizedPronunciations(rules)
        if (next == pronunciations && frenchHonorific == this.frenchHonorific) return
        pronunciations = next
        this.frenchHonorific = frenchHonorific
        pronouncer = SpeechPronouncer(next, frenchHonorific)
        if (queue.firstOrNull()?.recording != null) return
        val afterChapter = position >= queue.size
        val current = queue.getOrNull(position)
        val sourceStart = current?.sourceRange(0, 1)?.first ?: 0
        queue = sourceSentences.flatMap { it.splitForSpeech(pronouncer) }
        rebuildProgressOffsets()
        position = if (afterChapter) queue.size else queue.indexOfFirst {
            it.sourceId == current?.sourceId && it.sourceRange(0, it.text.length).second > sourceStart
        }.coerceAtLeast(0)
        updateChapterProgress()
        batchesById.clear()
        output.stop()
        if (_state.value.playing && queue.isNotEmpty() && chunkRequest == null) speakFromPosition()
    }

    fun cycleSleepTimer() {
        val minutes = SleepTimerSteps[(SleepTimerSteps.indexOf(_state.value.sleepTimerMinutes) + 1) % SleepTimerSteps.size]
        sleepJob?.cancel()
        _state.update { it.copy(sleepTimerMinutes = minutes) }
        if (minutes > 0) {
            sleepJob = scope.launch {
                delay(minutes * 60_000L)
                pause()
                _state.update { it.copy(sleepTimerMinutes = 0) }
            }
        }
    }

    fun release() {
        stop()
        output.shutdown()
    }

    private fun handleCallback(block: suspend () -> Unit) {
        scope.launch { callbackMutex.withLock { block() } }
    }

    override fun onStarted(utteranceId: String, playbackGeneration: Long) {
        handleCallback {
            if (!isCurrentCallback(utteranceId, playbackGeneration) || !_state.value.playing) return@handleCallback
            if (segmentConfig.mode != NarrationSegmentMode.CONTINUOUS && segmentPlayingSince == null) {
                segmentPlayingSince = nowMillis()
            }
            if (utteranceId.endsWith(":pause")) {
                // A pause belongs to the upcoming sentence. Pausing/focus loss during it must resume that
                // sentence, rather than replaying the preceding paragraph. No highlighting occurs here.
                batchesById[utteranceId.removeSuffix(":pause")]?.let { position = it.firstIndex }
                return@handleCallback
            }
            val index = batchesById[utteranceId]?.firstIndex ?: return@handleCallback
            position = index
            updateChapterProgress()
            // The engine was fed only a few sentences ahead; keep it that far ahead as reading moves on.
            if (_state.value.playing) enqueueAhead()
            rememberBedtimeSegment()
            onSpeaking()
            val utterance = queue[index]
            // Until the engine has proven it reports word timings, highlight the whole sentence: engines that never
            // send them would otherwise show only the first word. Word timings then narrow it as they arrive.
            val range = if (utterance.recording == null && wordHighlight && reportsWordRanges) {
                firstSpokenWordRange(utterance.text)
            } else 0 until utterance.text.length
            if (range != null && !range.isEmpty()) {
                val sourceRange = utterance.sourceRange(range.first, range.last + 1)
                markSpeech(utterance.sourceId, sourceRange.first, sourceRange.second)
            }
        }
    }

    override fun onRangeStart(utteranceId: String, playbackGeneration: Long, start: Int, end: Int) {
        handleCallback {
            if (!isCurrentCallback(utteranceId, playbackGeneration) || !_state.value.playing) return@handleCallback
            val batch = batchesById[utteranceId] ?: return@handleCallback
            reportsWordRanges = true
            val safeStart = start.coerceIn(0, batch.text.length)
            val safeEnd = end.coerceIn(safeStart, batch.text.length)
            if (safeStart == safeEnd) return@handleCallback
            val previousPosition = position
            var previousUtterance: SpeechUtterance? = null
            for (part in batch.parts) {
                if (!isCurrentCallback(utteranceId, playbackGeneration) || !_state.value.playing) return@handleCallback
                val utterance = queue[part.index]
                val localStart = (safeStart - part.offset).coerceAtLeast(0)
                val localEnd = (safeEnd - part.offset).coerceAtMost(utterance.text.length)
                if (localStart >= localEnd) continue
                if (previousUtterance?.sourceId != utterance.sourceId) {
                    previousUtterance?.let {
                        if (!completeSentence(utteranceId, it)) return@handleCallback
                        if (!isCurrentCallback(utteranceId, playbackGeneration) || !_state.value.playing) return@handleCallback
                    }
                }
                val changedSentence = position != part.index
                position = part.index
                previousUtterance = utterance
                if (wordHighlight || changedSentence) updateChapterProgress(part.index, if (wordHighlight) localEnd else 0)
                // Timing still tracks navigation on E-Ink, but the panel only updates once per sentence.
                if (wordHighlight || changedSentence) {
                    val range = if (wordHighlight) utterance.sourceRange(localStart, localEnd)
                        else utterance.sourceRange(0, utterance.text.length)
                    markSpeech(utterance.sourceId, range.first, range.second)
                }
            }
            if (position != previousPosition) enqueueAhead()
        }
    }

    // Until any segment has finished, retain the start of the very first one as a fallback.
    // Only a full segment boundary can replace that start or a previously completed reminder.
    private fun rememberBedtimeSegment(completed: Boolean = false) {
        if (!segmentConfig.bedtime || (!completed && !needsBedtimeOrigin)) return
        val entry = activeSegmentHistory ?: return
        needsBedtimeOrigin = false
        entry.completedReminder?.let {
            onBedtimeSegment(it)
            return
        }
        val mode = segmentConfig.mode
        // A finished timed passage must end on the same sentence even if the speech rate changes.
        val timedReplay = completed && mode == NarrationSegmentMode.DURATION && segmentSentences > 0
        val size = when (mode) {
            NarrationSegmentMode.SENTENCES -> segmentConfig.sentenceCount
            NarrationSegmentMode.PARAGRAPHS -> segmentConfig.paragraphCount
            NarrationSegmentMode.DURATION -> if (timedReplay) segmentSentences else segmentConfig.durationSeconds
            else -> 1
        }
        val reminder = BedtimeSegment(entry.startLocator,
            if (timedReplay) NarrationSegmentMode.SENTENCES else mode, size)
        if (completed) entry.completedReminder = reminder
        onBedtimeSegment(reminder)
    }

    override fun onCompleted(utteranceId: String, playbackGeneration: Long) {
        handleCallback {
            if (playbackGeneration != this@ReadAloudPlayer.playbackGeneration) return@handleCallback
            val completed = batchesById.remove(utteranceId) ?: return@handleCallback
            val completedQueueGeneration = queueGeneration
            val completedParts = completedPartsByBatch[utteranceId].orEmpty()
            if (_state.value.playing) {
                for (part in completed.parts.filterNot { it.index in completedParts }) {
                    val utterance = queue.getOrNull(part.index) ?: continue
                    // Some output engines report completion without a start callback.
                    rememberBedtimeSegment()
                    if (!completeSentence(utteranceId, utterance)) return@handleCallback
                    if (playbackGeneration != this@ReadAloudPlayer.playbackGeneration ||
                        completedQueueGeneration != queueGeneration || !_state.value.playing) return@handleCallback
                    if (segmentConfig.mode != NarrationSegmentMode.CONTINUOUS && utterance.resumeCfi != null) {
                        val boundary = activeSegmentHistory
                        val reachedStoredBoundary = boundary?.endLocator != null &&
                            (boundary.endLocator == utterance.resumeCfi ||
                                (boundary.endSourceId == utterance.sourceId && utterance.resumeCfi != null))
                        if (reachedStoredBoundary) {
                            position = part.index + 1
                            enterAwaitingContinuation()
                            completedPartsByBatch.remove(utteranceId)
                            return@handleCallback
                        }
                        if (boundary?.endLocator == null) {
                            pendingSegmentEndLocator = utterance.resumeCfi
                            pendingSegmentEndSourceId = utterance.sourceId
                        }
                    }
                }
                if (completed.lastIndex >= position) {
                    updateChapterProgress(completed.lastIndex + 1)
                }
                if (segmentConfig.mode != NarrationSegmentMode.CONTINUOUS) {
                    val last = completed.lastIndex
                    val next = queue.getOrNull(last + 1)
                    if (next == null || next.sourceId != queue[last].sourceId) {
                        segmentSentences++
                        val paragraphMode = segmentConfig.mode == NarrationSegmentMode.PARAGRAPH ||
                            segmentConfig.mode == NarrationSegmentMode.PARAGRAPHS
                        val paragraphEnded = next?.paragraphBefore == true || (next == null && endOfBook && paragraphMode)
                        if (next == null && paragraphMode && !endOfBook) paragraphSectionEndPending = true
                        if (paragraphEnded) segmentParagraphs++
                        val chapterEnded = next != null && next.chapterKey != queue[last].chapterKey
                        if (activeSegmentHistory?.endLocator == null &&
                            (segmentComplete(paragraphEnded, chapterEnded) || (next == null && endOfBook))) {
                            position = last + 1
                            enterAwaitingContinuation()
                            completedPartsByBatch.remove(utteranceId)
                            return@handleCallback
                        }
                    }
                }
                if (completed.lastIndex == queue.lastIndex) {
                    nextChapter()
                } else if (segmentConfig.mode != NarrationSegmentMode.CONTINUOUS) {
                    position = completed.lastIndex + 1
                    enqueueAhead()
                }
            }
            completedPartsByBatch.remove(utteranceId)
        }
    }

    override fun onFailed(utteranceId: String, playbackGeneration: Long, errorCode: Int?) {
        handleCallback {
            if (playbackGeneration != this@ReadAloudPlayer.playbackGeneration) return@handleCallback
            val batchId = utteranceId.removeSuffix(":pause")
            if (batchesById.remove(batchId) == null) return@handleCallback
            completedPartsByBatch.remove(batchId)
            pause()
            _state.update { it.copy(speechFailed = true, canSkipCurrentSegment = false) }
        }
    }

    override fun onCancelled(utteranceId: String, playbackGeneration: Long) {
        handleCallback {
            if (playbackGeneration != this@ReadAloudPlayer.playbackGeneration) return@handleCallback
            batchesById.remove(utteranceId)
            completedPartsByBatch.remove(utteranceId)
        }
    }

    private fun isCurrentCallback(utteranceId: String, callbackGeneration: Long): Boolean =
        callbackGeneration == playbackGeneration &&
            batchesById.containsKey(utteranceId.removeSuffix(":pause"))

    private suspend fun completeSentence(batchId: String, utterance: SpeechUtterance): Boolean {
        val sourceCfi = utterance.resumeCfi ?: return true
        val completed = completedPartsByBatch.getOrPut(batchId) { mutableSetOf() }
        val index = queue.indexOfFirst { it === utterance }
        if (index >= 0 && completed.add(index)) {
            val generation = playbackGeneration
            try {
                onSentenceCompleted(utterance.copy(resumeCfi = sourceCfi))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (generation == playbackGeneration) stop()
                _state.update { it.copy(checkpointFailed = true) }
                return false
            }
        }
        return true
    }

    /** A phonetic replacement can report several spoken words for the same source word. Draw it once. */
    private suspend fun markSpeech(sourceId: String, start: Int, end: Int) {
        if (sourceId == lastMarkedSource && start == lastMarkedStart && end == lastMarkedEnd) return
        val bookEngine = engine() ?: return
        lastMarkedSource = sourceId
        lastMarkedStart = start
        lastMarkedEnd = end
        bookEngine.markSpeech(sourceId, start, end)
    }

    /** Starts or resumes speaking at [position], unless another app (a call, say) will not give up the audio. */
    private fun resume() {
        if (!focus.request(::onFocusEvent)) {
            _state.update { it.copy(playing = false, playWhenReady = false) }
            return
        }
        _state.update { it.copy(playing = true, playWhenReady = true) }
        speakFromPosition()
    }

    private fun onFocusEvent(event: PlaybackFocusEvent) {
        if (expireIfDue()) return
        val current = _state.value
        when (event) {
            PlaybackFocusEvent.LOST_TEMPORARILY -> if (current.playWhenReady || current.playing) {
                stopSegmentClock()
                resumeOnFocusGain = true
                _state.update { it.copy(playing = false, playWhenReady = false) }
                batchesById.clear()
                completedPartsByBatch.clear()
                output.stop()
            }
            // An unplug or permanent loss can follow a transient loss, while already paused.
            PlaybackFocusEvent.LOST, PlaybackFocusEvent.BECOMING_NOISY ->
                if (current.playing || current.playWhenReady || resumeOnFocusGain) pause()
            PlaybackFocusEvent.REGAINED -> if (resumeOnFocusGain && current.active && !current.playing) {
                resumeOnFocusGain = false
                if (chunkRequest != null) {
                    _state.update { it.copy(playWhenReady = true) }
                } else if (chapterBoundaryPending) {
                    chapterBoundaryPending = false
                    enterAwaitingContinuation()
                } else {
                    resume()
                }
            }
        }
    }

    private fun load(chunk: SpeechChunk) {
        if (chunk.navigationFailed) {
            navigationRetryPending = true
            stopSegmentClock()
            output.stop()
            focus.abandon()
            batchesById.clear()
            completedPartsByBatch.clear()
            _state.update { it.copy(playing = false, playWhenReady = false, navigationFailed = true) }
            return
        }

        chapterStartProgress = chunk.chapterStartProgress.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        laterAudioMs = chunk.laterAudioMs
        sourceSentences = chunk.sentences
        queue = sourceSentences.flatMap { sentence ->
            if (sentence.recording == null) sentence.splitForSpeech(pronouncer)
            else listOf(SpeechUtterance(
                id = sentence.id, text = sentence.text, sourceId = sentence.id, sourceOffset = 0,
                resumeCfi = sentence.resumeCfi, progressOrder = sentence.progressOrder,
                mayAdvanceFurthest = sentence.mayAdvanceFurthest, startCfi = sentence.startCfi,
                paragraphBefore = sentence.paragraphBefore, chapterKey = sentence.chapterKey,
                recording = sentence.recording,
            ))
        }
        rebuildProgressOffsets()
        batchesById.clear()
        position = 0
        enqueued = -1
        endOfBook = chunk.endOfBook
        if (seekingNextParagraph) {
            // A page or section can continue the paragraph interrupted by Next.
            position = nextParagraphStart(0)
            if (position == queue.size) {
                nextChapter()
                return
            }
            seekingNextParagraph = false
        }
        updateRecordedTime(position)
        if (paragraphSectionEndPending && (queue.isNotEmpty() || endOfBook)) {
            paragraphSectionEndPending = false
            val atEnd = queue.isEmpty() && endOfBook
            val paragraphEnded = atEnd || queue.first().paragraphBefore
            if (paragraphEnded) {
                segmentParagraphs++
                if (activeSegmentHistory?.endLocator == null &&
                    (atEnd || segmentComplete(paragraphEnded = true, chapterEnded = false))) {
                    finishChapterAfterLoad()
                    return
                }
            }
        }
        if (queue.isEmpty()) {
            // A final group can be shorter than its configured count or duration. Some engines
            // report EOF only on this empty read. Next after the cue must not finish it twice.
            if (endOfBook && segmentConfig.mode != NarrationSegmentMode.CONTINUOUS &&
                !segmentStartPending && segmentSentences > 0) {
                finishChapterAfterLoad()
                return
            }
            // A chapter with nothing to read (e.g. only an image): move straight on.
            nextChapter()
            return
        }
        if (segmentConfig.mode == NarrationSegmentMode.CHAPTER && !segmentStartPending &&
            segmentSentences > 0 && queue.first().chapterKey != segmentChapterKey) {
            finishChapterAfterLoad()
            return
        }
        if (segmentStartPending) beginSegment()
        if (_state.value.playWhenReady) resume()
    }

    private fun requestSpeechStart(bookEngine: BookEngine, fromCfi: String?, furthestCfi: String?) {
        val generation = playbackGeneration
        val request = Any()
        pendingSpeechStart = fromCfi to furthestCfi
        chunkRequest = request
        _state.update { it.copy(canSkipCurrentSegment = false, recordedSectionMinutes = null, recordedBookMinutes = null) }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val chunk = bookEngine.startSpeech(fromCfi, furthestCfi)
                val available = prepareChunk(chunk)
                if (chunkRequest !== request || generation != playbackGeneration || !_state.value.active) return@launch
                chunkRequest = null
                if (!available) {
                    voiceUnavailable()
                } else if (chunk.resumeFailed) {
                    pendingSpeechStart = null
                    stop()
                    _state.update { it.copy(resumeFailed = true, invalidFurthest = chunk.invalidFurthest) }
                } else {
                    if (!chunk.navigationFailed) pendingSpeechStart = null
                    load(chunk)
                }
            } finally {
                if (chunkRequest === request) chunkRequest = null
            }
        }
        initialJob = job
        job.start()
    }

    private fun nextChapter() {
        val bookEngine = engine()
        if (endOfBook || bookEngine == null) {
            stop()
            return
        }
        if (chunkRequest != null) return
        if (segmentConfig.mode != NarrationSegmentMode.CONTINUOUS) stopSegmentClock()
        val request = Any()
        val generation = playbackGeneration
        chunkRequest = request
        _state.update { it.copy(canSkipCurrentSegment = false, recordedSectionMinutes = null, recordedBookMinutes = null) }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val chunk = bookEngine.nextSpeechChunk()
                val available = prepareChunk(chunk)
                if (chunkRequest !== request || generation != playbackGeneration || !_state.value.active) return@launch
                chunkRequest = null
                if (available) load(chunk) else voiceUnavailable()
            } finally {
                if (chunkRequest === request) chunkRequest = null
            }
        }
        chunkJob = job
        job.start()
    }

    /** Restarts speech at [position]. Each hand-over to the engine is a binder call, so only the next few are sent. */
    private fun speakFromPosition() {
        updateChapterProgress()
        ++queueGeneration
        batchesById.clear()
        completedPartsByBatch.clear()
        lastMarkedSource = null
        enqueued = position - 1
        enqueueAhead(flush = true)
    }

    /** Tops the engine's queue up to [LookaheadUtterances] utterances from [position]; [flush] drops what it held. */
    private fun enqueueAhead(flush: Boolean = false) {
        if (queue.getOrNull(position)?.recording != null) {
            if (enqueued < position && _state.value.playing) enqueueRecording()
            return
        }
        if (flush && (segmentConfig.bedtime || segmentConfig.mode == NarrationSegmentMode.PARAGRAPH)) {
            val canSkip = forwardBedtimeEntry() != null || nextSpeechSegmentStart() != null
            _state.update { it.copy(canSkipCurrentSegment = canSkip) }
        }
        val last = if (segmentConfig.mode == NarrationSegmentMode.CONTINUOUS) {
            minOf(position + LookaheadUtterances - 1, queue.lastIndex)
        } else {
            position
        }
        var first = flush
        while (enqueued < last && _state.value.playing) {
            // A group may extend two sentences beyond the window so steady one-sentence progress
            // can actually create groups instead of topping up with one isolated sentence every time.
            val canGroup = reportsWordRanges && segmentConfig.mode == NarrationSegmentMode.CONTINUOUS
            val batch = speechBatch(queue, enqueued + 1,
                minOf(last + if (canGroup) 2 else 0, queue.lastIndex), canGroup)
            val utterance = queue[batch.firstIndex]
            val id = "$playbackGeneration-$queueGeneration|${utterance.id}"
            batchesById[id] = batch
            completedPartsByBatch[id] = mutableSetOf()
            enqueued = batch.lastIndex
            // Do not repeat the paragraph pause when resuming/skipping directly to a sentence. Silence IDs
            // use the upcoming batch's ID, but cannot mark words or advance chapters.
            val pause = additionalSpeechPause(utterance.pauseBeforeMs,
                queue.getOrNull(batch.firstIndex - 1)?.text.orEmpty(), _state.value.rate)
            if (pause > 0 && !first) {
                output.silence("$id:pause", pause, flush = false)
            }
            output.speak(id, batch.text, flush = first)
            first = false
        }
    }

    // Bound the decoder at the actual stop. Consecutive clips within it play as one
    // stream, even while a previous checkpoint is being written to disk.
    private fun enqueueRecording() {
        val items = mutableListOf<RecordedItem>()
        var paragraphs = segmentParagraphs
        for (i in position..queue.lastIndex) {
            val utterance = queue[i]
            val id = "$playbackGeneration-$queueGeneration|${utterance.id}"
            batchesById[id] = speechBatch(queue, i, i, false)
            items += RecordedItem(id, requireNotNull(utterance.recording))
            enqueued = i
            val next = queue.getOrNull(i + 1) ?: break
            val boundary = activeSegmentHistory
            if (boundary?.endLocator != null) {
                if (boundary.endLocator == utterance.resumeCfi || boundary.endSourceId == utterance.sourceId) break
                continue
            }
            if (next.paragraphBefore) paragraphs++
            // Elapsed-time mode decides after each completed target, including any focus interruptions.
            if (segmentConfig.mode == NarrationSegmentMode.DURATION ||
                segmentComplete(next.paragraphBefore, next.chapterKey != utterance.chapterKey,
                    segmentSentences + items.size, paragraphs)) break
        }
        // Without a known return point, only skip recordings with a known segment end.
        // A duration window, for example, may end before the requested segment does.
        val bounded = when (segmentConfig.mode) {
            NarrationSegmentMode.PARAGRAPH, NarrationSegmentMode.SENTENCE -> true
            NarrationSegmentMode.PARAGRAPHS, NarrationSegmentMode.SENTENCES,
            NarrationSegmentMode.CHAPTER -> enqueued < queue.lastIndex
            else -> false
        }
        val canSkip = forwardBedtimeEntry() != null || (bounded && (enqueued < queue.lastIndex || !endOfBook))
        _state.update { it.copy(canSkipCurrentSegment = canSkip) }
        output.playRecording(items)
    }

    private fun resetSegmentCounters() {
        segmentSentences = 0
        segmentParagraphs = 0
        segmentElapsedMs = 0L
        segmentPlayingSince = null
    }

    private fun stopSegmentClock() {
        segmentPlayingSince?.let { segmentElapsedMs += (nowMillis() - it).coerceAtLeast(0) }
        segmentPlayingSince = null
    }

    private fun beginSegment() {
        segmentStartPending = false
        paragraphSectionEndPending = false
        resetSegmentCounters()
        segmentChapterKey = queue.getOrNull(position)?.chapterKey
        if (segmentConfig.mode == NarrationSegmentMode.CONTINUOUS) return
        val locator = queue.getOrNull(position)?.startCfi
        // Reuse the lookup made while the reopened book was silent.
        if (segmentHistory.isEmpty() && sessionConfig.bedtime && locator != null &&
            locator == sessionConfig.reminder?.startCfi) {
            sessionConfig.previous?.let {
                segmentHistory += SegmentHistoryEntry(it.startCfi, definition = it)
                segmentHistoryIndex = segmentHistory.lastIndex
            }
        }
        if (!replayingSegment && locator != null) {
            if (segmentHistory.getOrNull(segmentHistoryIndex + 1)?.startLocator == locator) {
                segmentHistoryIndex++
            } else {
                while (segmentHistory.lastIndex > segmentHistoryIndex) segmentHistory.removeAt(segmentHistory.lastIndex)
                segmentHistory += SegmentHistoryEntry(locator)
                segmentHistoryIndex = segmentHistory.lastIndex
                if (segmentHistoryIndex == 0 && locator == sessionConfig.reminder?.startCfi) {
                    sessionConfig.returnReminder?.let {
                        segmentHistory += SegmentHistoryEntry(it.startCfi, definition = it)
                    }
                }
            }
        }
        activeSegmentHistory = segmentHistory.getOrNull(segmentHistoryIndex)
        // A settings change affects new segments, never a replay of an earlier group.
        val saved = activeSegmentHistory?.definition ?: sessionConfig.reminder?.takeIf { it.startCfi == locator }
        segmentConfig = saved?.replay(sessionConfig) ?: sessionConfig
        pendingSegmentEndLocator = null
        pendingSegmentEndSourceId = null
        replayingSegment = false
        _state.update { it.copy(canRepeatSegment = segmentHistoryIndex >= 0, canPlayPreviousSegment = segmentHistoryIndex > 0) }
        previousLookup?.cancel()
        if (sessionConfig.bedtime && segmentHistoryIndex == 0 && locator != null) {
            val entry = activeSegmentHistory
            val generation = playbackGeneration
            previousLookup = scope.launch {
                val earlier = engine()?.previousBedtimeSegment(locator, sessionConfig, _state.value.rate) ?: return@launch
                if (generation != playbackGeneration || activeSegmentHistory !== entry ||
                    segmentHistoryIndex != 0 || segmentStartPending || earlier.startCfi == locator) return@launch
                segmentHistory.add(0, SegmentHistoryEntry(earlier.startCfi, definition = earlier))
                segmentHistoryIndex = 1
                _state.update { it.copy(canPlayPreviousSegment = true) }
            }
        }
    }

    private fun segmentComplete(
        paragraphEnded: Boolean,
        chapterEnded: Boolean,
        sentences: Int = segmentSentences,
        paragraphs: Int = segmentParagraphs,
    ): Boolean {
        val elapsed = segmentElapsedMs + (segmentPlayingSince?.let { (nowMillis() - it).coerceAtLeast(0) } ?: 0L)
        return when (segmentConfig.mode) {
            NarrationSegmentMode.SENTENCE -> true
            NarrationSegmentMode.SENTENCES -> sentences >= segmentConfig.sentenceCount.coerceAtLeast(1)
            NarrationSegmentMode.PARAGRAPH -> paragraphEnded
            NarrationSegmentMode.PARAGRAPHS -> paragraphEnded && paragraphs >= segmentConfig.paragraphCount.coerceAtLeast(1)
            NarrationSegmentMode.DURATION -> elapsed >= segmentConfig.durationSeconds.coerceAtLeast(1) * 1_000L
            NarrationSegmentMode.CHAPTER -> chapterEnded
            NarrationSegmentMode.CONTINUOUS -> false
        }
    }

    private fun enterAwaitingContinuation() {
        stopSegmentClock()
        rememberBedtimeSegment(completed = true)
        activeSegmentHistory?.let { entry ->
            if (entry.endLocator == null) {
                entry.endLocator = pendingSegmentEndLocator
                entry.endSourceId = pendingSegmentEndSourceId
            }
        }
        pendingSegmentEndLocator = null
        pendingSegmentEndSourceId = null
        _state.update { it.copy(playing = false, playWhenReady = false, awaitingContinuation = true, canSkipCurrentSegment = false) }
        if (segmentConfig.completionSound) output.playCompletionCue()
        focus.abandon()
        startWaitingTimeout()
    }

    // Unlike the sleep timer, this measures only how long the listener has left a finished segment unanswered.
    // The monotonic deadline, not the coroutine, is authoritative: every command checks it before acting.
    private fun startWaitingTimeout() {
        cancelWaitingTimeout()
        val timeoutMs = segmentConfig.reactionTimeoutSeconds.coerceAtLeast(0) * 1_000L
        if (timeoutMs <= 0) return
        val deadline = reactionClock() + timeoutMs
        waitingDeadline = deadline
        val generation = playbackGeneration
        waitingJob = scope.launch {
            while (true) {
                val remaining = deadline - reactionClock()
                if (remaining <= 0) break
                delay(remaining)
            }
            callbackMutex.withLock {
                if (generation == playbackGeneration && _state.value.awaitingContinuation) expire()
            }
        }
    }

    private fun cancelWaitingTimeout() {
        waitingJob?.cancel()
        waitingJob = null
        waitingDeadline = null
    }

    /** Ends the session at once if the reaction deadline has passed, so no later input can restart playback. */
    internal fun expireIfDue(): Boolean {
        val deadline = waitingDeadline ?: return false
        if (!_state.value.active || !_state.value.awaitingContinuation || reactionClock() < deadline) return false
        expire()
        return true
    }

    private fun expire() {
        stop()
        _state.update { it.copy(expired = true) }
    }

    private fun finishChapterAfterLoad() {
        if (_state.value.playWhenReady) enterAwaitingContinuation()
        else chapterBoundaryPending = true
    }

    private fun nextParagraphStart(from: Int): Int =
        (from until queue.size).firstOrNull { queue[it].paragraphBefore } ?: queue.size

    // TTS only queues one sentence. Count the rest of the selected group before allowing an early Next.
    private fun nextSpeechSegmentStart(): Int? {
        if (segmentConfig.mode == NarrationSegmentMode.PARAGRAPH) {
            return nextParagraphStart(position + 1).takeIf { it < queue.size || !endOfBook }
        }
        if (!segmentConfig.bedtime || segmentConfig.mode == NarrationSegmentMode.DURATION) return null
        var sentences = segmentSentences
        var paragraphs = segmentParagraphs
        for (i in position..queue.lastIndex) {
            val current = queue[i]
            val next = queue.getOrNull(i + 1)
            if (next?.sourceId == current.sourceId) continue
            sentences++
            if (next?.paragraphBefore == true) paragraphs++
            if (segmentComplete(next?.paragraphBefore == true, next != null && next.chapterKey != current.chapterKey,
                    sentences, paragraphs)) {
                return (i + 1).takeIf { it < queue.size || !endOfBook }
            }
        }
        return null
    }

    // After Previous the exact return point is known, even for a partial group or a
    // different EPUB section. Never infer it from the end of a decoder buffer.
    private fun forwardBedtimeEntry(): SegmentHistoryEntry? =
        if (sessionConfig.bedtime && segmentHistoryIndex >= 0) segmentHistory.getOrNull(segmentHistoryIndex + 1)
        else null

    private fun advanceSegment() {
        val state = _state.value
        if (!state.canPlayNextSegment || chunkRequest != null || callbackMutex.isLocked) return
        val forward = forwardBedtimeEntry()?.takeUnless { state.awaitingContinuation }
        val inQueue = forward?.let { entry ->
            (position + 1 until queue.size).firstOrNull { queue[it].startCfi == entry.startLocator }
        }
        if (forward != null && inQueue == null) {
            navigateSegment(segmentHistoryIndex + 1)
            return
        }
        if (!acceptSegmentAction(SegmentAction.NEXT)) return
        cancelWaitingTimeout()
        if (!state.awaitingContinuation) {
            val recorded = queue[position].recording != null
            val target = inQueue ?: (if (recorded) enqueued + 1 else nextSpeechSegmentStart()) ?: return
            // Invalidate late callbacks before stopping, without a cue or checkpoint.
            stopSegmentClock()
            resumeOnFocusGain = false
            batchesById.clear()
            completedPartsByBatch.clear()
            output.stop()
            focus.abandon()
            position = target
            seekingNextParagraph = !recorded && position == queue.size && segmentConfig.mode == NarrationSegmentMode.PARAGRAPH
        }
        navigationRetryPending = false
        _state.update { it.copy(playing = false, awaitingContinuation = false, canSkipCurrentSegment = false,
            navigationFailed = false, playWhenReady = true) }
        segmentStartPending = true
        if (position >= queue.size) {
            nextChapter()
        } else {
            beginSegment()
            resume()
        }
    }

    fun repeatSegment() {
        if (expireIfDue()) return
        navigateSegment(segmentHistoryIndex)
    }

    fun previousSegment() {
        if (expireIfDue()) return
        if (segmentConfig.mode == NarrationSegmentMode.CONTINUOUS) skip(-1)
        else navigateSegment(segmentHistoryIndex - 1)
    }

    fun nextSegment() {
        if (expireIfDue()) return
        if (segmentConfig.mode == NarrationSegmentMode.CONTINUOUS) skip(1) else advanceSegment()
    }

    private fun navigateSegment(target: Int) {
        if (!_state.value.active || chunkRequest != null) return
        val locator = segmentHistory.getOrNull(target)?.startLocator ?: return
        val bookEngine = engine() ?: return
        val action = when {
            target < segmentHistoryIndex -> SegmentAction.PREVIOUS
            target > segmentHistoryIndex -> SegmentAction.NEXT
            else -> SegmentAction.REPEAT
        }
        if (!acceptSegmentAction(action)) return
        cancelWaitingTimeout()
        navigationRetryPending = false
        segmentHistoryIndex = target
        resumeOnFocusGain = false
        replayingSegment = true
        segmentStartPending = true
        chapterBoundaryPending = false
        paragraphSectionEndPending = false
        seekingNextParagraph = false
        stopSegmentClock()
        // Ignore callbacks from the interrupted item, including while the new location is loading.
        batchesById.clear()
        completedPartsByBatch.clear()
        output.stop()
        focus.abandon()
        _state.update { it.copy(playing = false, awaitingContinuation = false, navigationFailed = false, playWhenReady = true) }
        requestSpeechStart(bookEngine, locator, furthestLocator)
    }

    private fun acceptSegmentAction(action: SegmentAction): Boolean {
        val now = nowMillis()
        // Reversing direction is deliberate. Keep the lockout for duplicates and Repeat.
        val correction = segmentConfig.bedtime && when (action) {
            SegmentAction.NEXT -> lastSegmentAction == SegmentAction.PREVIOUS
            SegmentAction.PREVIOUS -> lastSegmentAction == SegmentAction.NEXT
            SegmentAction.REPEAT -> false
        }
        if (!correction && lastSegmentActionAt?.let { now - it in 0 until SegmentActionLockoutMs } == true) return false
        lastSegmentAction = action
        lastSegmentActionAt = now
        return true
    }
}

internal data class SpeechBatchPart(val index: Int, val offset: Int)
private data class SegmentHistoryEntry(
    val startLocator: String,
    var endLocator: String? = null,
    var endSourceId: String? = null,
    var completedReminder: BedtimeSegment? = null,
    val definition: BedtimeSegment? = null,
)

internal data class SpeechBatch(val text: String, val parts: List<SpeechBatchPart>) {
    val firstIndex: Int get() = parts.first().index
    val lastIndex: Int get() = parts.last().index
}

/** Give a timing-capable voice context without crossing paragraph boundaries or creating long utterances. */
internal fun speechBatch(queue: List<SpeechUtterance>, start: Int, last: Int, group: Boolean): SpeechBatch {
    val text = StringBuilder(queue[start].text)
    val parts = mutableListOf(SpeechBatchPart(start, 0))
    if (group) {
        for (index in start + 1..last) {
            val next = queue[index]
            if (parts.size == 3 || next.pauseBeforeMs > 0 ||
                text.length + 1 + next.text.length > 700 || next.sourceId == queue[index - 1].sourceId) break
            text.append(' ')
            parts += SpeechBatchPart(index, text.length)
            text.append(next.text)
        }
    }
    return SpeechBatch(text.toString(), parts)
}

/** Shorten added silence after punctuation that already prompts a pause, and follow the selected speed. */
internal fun additionalSpeechPause(requestedMs: Long, previous: String, rate: Float): Long {
    if (requestedMs <= 0) return 0
    val ending = previous.trimEnd().trimEnd('"', '\'', '”', '’', ')', ']')
    val punctuationAllowance = when {
        ending.endsWith("...") || ending.endsWith('…') -> 250L
        ending.endsWith('?') || ending.endsWith('!') -> 175L
        ending.endsWith('.') -> 150L
        ending.endsWith(';') || ending.endsWith(':') || ending.endsWith('—') -> 75L
        else -> 0L
    }
    val speed = if (rate.isFinite()) rate.coerceIn(0.5f, 2f) else 1f
    return ((requestedMs.coerceAtMost(1_500) - punctuationAllowance).coerceAtLeast(0) / speed).toLong()
}

/** Splits a sentence longer than one utterance may be into parts whose ids keep the sentence id before [PartSeparator]. */
internal data class SpeechUtterance(
    val id: String,
    val text: String,
    val sourceId: String,
    val sourceOffset: Int,
    val pauseBeforeMs: Long = 0,
    val pronounced: PronouncedSpeechText = PronouncedSpeechText(text),
    val resumeCfi: String? = null,
    val progressOrder: Long = 0L,
    val mayAdvanceFurthest: Boolean = true,
    val startCfi: String? = null,
    val paragraphBefore: Boolean = pauseBeforeMs > 0,
    val chapterKey: String? = null,
    val recording: RecordedSpeech? = null,
) {
    fun sourceRange(start: Int, end: Int): Pair<Int, Int> = pronounced.sourceRange(sourceOffset + start, sourceOffset + end)
}

internal fun SpeechSentence.splitForSpeech(pronunciations: List<SpeechPronunciation> = emptyList()): List<SpeechUtterance> =
    splitForSpeech(SpeechPronouncer(pronunciations))

internal fun SpeechSentence.splitForSpeech(pronouncer: SpeechPronouncer): List<SpeechUtterance> {
    val pronounced = pronouncer.prepare(this.text)
    val text = pronounced.text
    val parts = mutableListOf<SpeechUtterance>()
    var start = 0
    while (start < text.length) {
        var end = minOf(start + MaxUtteranceChars, text.length)
        if (end < text.length) {
            // Prefer a clause boundary in the latter half, otherwise split between words. A pathological
            // token longer than the engine limit still needs a hard split, but never between a surrogate pair.
            val minimum = start + MaxUtteranceChars / 2
            val clause = (end - 1 downTo minimum).firstOrNull {
                text[it].isWhitespace() && text[it - 1] in ",;:!?—"
            }
            val space = clause ?: (end - 1 downTo start + 1).firstOrNull { text[it].isWhitespace() }
            if (space != null) end = space + 1
            if (Character.isHighSurrogate(text[end - 1]) && Character.isLowSurrogate(text[end])) end--
        }
        parts += SpeechUtterance(
            id = if (text.length <= MaxUtteranceChars) id else "$id$PartSeparator${parts.size}",
            text = text.substring(start, end), sourceId = id, sourceOffset = start,
            pauseBeforeMs = if (start == 0) pauseBeforeMs else 0,
            pronounced = pronounced,
            resumeCfi = if (end >= text.length) resumeCfi else null,
            progressOrder = progressOrder,
            mayAdvanceFurthest = mayAdvanceFurthest,
            startCfi = startCfi,
            paragraphBefore = start == 0 && paragraphBefore,
            chapterKey = chapterKey,
        )
        start = end
    }
    return parts
}

private fun firstSpokenWordRange(text: String): IntRange? = SpokenWordRegex.find(text)?.range

private const val PartSeparator = '#'
private const val MaxUtteranceChars = 3_000
private const val LookaheadUtterances = 8
private const val SegmentActionLockoutMs = 500L
private val SleepTimerSteps = listOf(0, 15, 30, 60)
private val SpokenWordRegex = Regex("[\\p{L}\\p{N}]+(?:['’\\-][\\p{L}\\p{N}]+)*")
