package com.kt.caesuravo.feature.reader

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.kt.caesuravo.core.database.repository.ReadingSessionRepository
import com.kt.caesuravo.reader.api.BookEngine
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class NarrationServiceState(
    val sessionId: String,
    val playing: Boolean,
    val bookTitle: String?,
    val progressPercent: Int?,
)

@Singleton
class NarrationSessionManager internal constructor(
    private val scope: CoroutineScope,
    private val createOutput: () -> SpeechOutput,
    private val createFocus: () -> PlaybackFocus,
    private val showService: (String) -> Unit,
    private val stopService: () -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
    private val persistReadingTime: suspend (Long, ReadingTimeCheckpoint) -> Unit = { _, _ -> },
    private val reportReadingTimeFailure: (Throwable) -> Unit = {},
    private val reactionClock: () -> Long = now,
) {
    @Inject constructor(@ApplicationContext context: Context, sessions: ReadingSessionRepository) : this(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        createOutput = { AndroidSpeechOutput(context) },
        reactionClock = SystemClock::elapsedRealtime,
        createFocus = { AndroidPlaybackFocus(context) },
        showService = { ReadAloudForegroundService.show(context, it) },
        stopService = { ReadAloudForegroundService.stop(context) },
        persistReadingTime = { bookId, checkpoint ->
            sessions.recordCheckpoint(bookId, checkpoint.syncId, checkpoint.startedAt, checkpoint.endedAt,
                checkpoint.durationSeconds, checkpoint.listenedSeconds)
        },
        reportReadingTimeFailure = { Log.e("NarrationSessionManager", "Failed to save reading time", it) },
    )
    private val externalLookups = mutableSetOf<Any>()

    internal fun openDefinition(token: Any) {
        externalLookups.add(token)
        owner?.player?.pauseForLookup()
    }

    internal fun closeDefinition(token: Any) {
        externalLookups.remove(token)
    }

    private var owner: Session? = null
    private val retainedTrackers = mutableMapOf<Long, ReadingTimeTracker>()
    private val pendingReadingTime = linkedMapOf<Pair<Long, String>, ReadingTimeCheckpoint>()
    private var readingTimeWriter: Job? = null
    private val checkpointMutex = Mutex()
    private val _serviceState = MutableStateFlow<NarrationServiceState?>(null)
    internal val serviceState: StateFlow<NarrationServiceState?> = _serviceState
    private val _readingTimeSaveFailed = MutableStateFlow(false)
    internal val readingTimeSaveFailed: StateFlow<Boolean> = _readingTimeSaveFailed
    private val _sessionExpirations = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Emits when the reaction timeout ends a session, so the app can close its listening UI. */
    val sessionExpirations: SharedFlow<Unit> = _sessionExpirations

    internal fun dismissReadingTimeSaveFailed() {
        _readingTimeSaveFailed.value = false
    }

    internal fun attach(
        engine: () -> BookEngine?,
        onSpeaking: () -> Unit,
        onSentenceCompleted: suspend (SpeechUtterance, ReadingTimeCheckpoint?) -> Unit,
        bookId: Long = 0,
        onDetach: () -> Unit = {},
        canPlay: () -> Boolean = { true },
        onBedtimeSegment: (BedtimeSegment) -> Unit = {},
    ): Session {
        owner?.release()
        retryReadingTime()
        val expired = retainedTrackers.iterator()
        while (expired.hasNext()) {
            val (retainedBookId, tracker) = expired.next()
            val update = tracker.flush(now())
            if (update.session != null || !tracker.hasSession) {
                expired.remove()
                saveReadingTime(retainedBookId, update)
            }
        }
        val id = UUID.randomUUID().toString()
        lateinit var session: Session
        val player = ReadAloudPlayer(
            output = createOutput(),
            scope = scope,
            engine = engine,
            onSpeaking = { if (owner?.leaseId == id) onSpeaking() },
            onBedtimeSegment = { if (owner === session) onBedtimeSegment(it) },
            focus = createFocus(),
            reactionClock = reactionClock,
            onSentenceCompleted = {
                if (owner === session) onSentenceCompleted(it, session.captureReadingTime())
            },
        )
        val tracker = retainedTrackers.remove(bookId) ?: ReadingTimeTracker(
            idleTimeoutMillis = IdleSessionTimeoutMs,
            continuationGraceMillis = SessionContinuationGraceMs,
        )
        return Session(id, player, bookId, tracker, onDetach, canPlay).also {
            session = it
            owner = session
            session.observer = scope.launch {
                var wasPlaying = false
                var wasExpired = false
                player.state.collect { state ->
                    if (owner !== session) return@collect
                    if (state.expired != wasExpired) {
                        wasExpired = state.expired
                        if (wasExpired) _sessionExpirations.tryEmit(Unit)
                    }
                    if (state.playing != wasPlaying) {
                        wasPlaying = state.playing
                        session.setListening(state.playing)
                    }
                    if (state.active) {
                        val playbackId = session.playbackId ?: return@collect
                        val needsService = _serviceState.value?.sessionId != playbackId
                        _serviceState.value = NarrationServiceState(playbackId, state.playWhenReady, session.title, session.progress)
                        if (needsService) showService(playbackId)
                    } else if (_serviceState.value != null) {
                        _serviceState.value = null
                        stopService()
                    }
                }
            }
        }
    }

    internal suspend fun <T> withCheckpoint(block: suspend () -> T): T = checkpointMutex.withLock { block() }

    private fun saveReadingTime(bookId: Long, update: ReadingTimeUpdate) {
        val checkpoint = update.checkpoint ?: return
        val key = bookId to checkpoint.syncId
        val previous = pendingReadingTime[key]
        if (previous == null || checkpoint.durationSeconds > previous.durationSeconds ||
            (checkpoint.durationSeconds == previous.durationSeconds && checkpoint.endedAt >= previous.endedAt)) {
            pendingReadingTime[key] = checkpoint
        }
        retryReadingTime()
    }

    private fun retryReadingTime() {
        if (readingTimeWriter?.isActive == true || pendingReadingTime.isEmpty()) return
        readingTimeWriter = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            while (pendingReadingTime.isNotEmpty()) {
                val (key, checkpoint) = pendingReadingTime.entries.first()
                try {
                    withCheckpoint { persistReadingTime(key.first, checkpoint) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    reportReadingTimeFailure(error)
                    _readingTimeSaveFailed.value = true
                    return@launch
                }
                if (pendingReadingTime[key] == checkpoint) pendingReadingTime.remove(key)
            }
        }
    }

    internal fun command(sessionId: String, command: ReadAloudCommand) {
        val session = owner?.takeIf { it.playbackId == sessionId && it.player.state.value.active } ?: return
        when (command) {
            ReadAloudCommand.PLAY -> session.play()
            ReadAloudCommand.PAUSE -> session.player.pause()
            ReadAloudCommand.NEXT -> session.nextSegment()
            ReadAloudCommand.PREVIOUS -> session.previousSegment()
            ReadAloudCommand.STOP -> session.player.stop()
        }
    }

    internal fun serviceDestroyed(sessionId: String) {
        owner?.takeIf { it.playbackId == sessionId && it.player.state.value.active }?.player?.stop()
    }

    internal inner class Session internal constructor(
        internal val leaseId: String,
        internal val player: ReadAloudPlayer,
        private val bookId: Long,
        private val tracker: ReadingTimeTracker,
        private val onDetach: () -> Unit,
        private val canPlayBook: () -> Boolean,
    ) {
        internal var playbackId: String? = null
            private set
        internal val id: String get() = playbackId ?: leaseId
        internal var observer: Job? = null
        internal var title: String? = null
        internal var progress: Int? = null
        private var readerResumed = false
        private var trackingJob: Job? = null
        private val _readingTimeSeconds = MutableStateFlow(tracker.elapsedSeconds)

        val state get() = player.state
        val chapterProgress get() = player.chapterProgress
        val voices get() = player.voices
        val engines get() = player.engines
        val readingTimeSeconds: StateFlow<Long> = _readingTimeSeconds
        val isOwner get() = owner === this
        val isReaderResumed get() = owner === this && readerResumed

        private fun record(update: ReadingTimeUpdate) {
            _readingTimeSeconds.value = update.activeSessionSeconds
            saveReadingTime(bookId, update)
        }

        internal fun setListening(listening: Boolean) {
            val time = now()
            record(tracker.setListening(time, listening))
            if (listening) startTicker()
            else if (!readerResumed) {
                record(tracker.pause(time))
                trackingJob?.cancel()
                trackingJob = null
            }
        }

        private fun startTicker() {
            trackingJob?.cancel()
            trackingJob = scope.launch {
                while (true) {
                    delay(10_000L)
                    record(tracker.flush(now()))
                    if (!tracker.isTimingActive) break
                }
                trackingJob = null
            }
        }

        internal fun captureReadingTime(): ReadingTimeCheckpoint? {
            val update = tracker.flush(now())
            _readingTimeSeconds.value = update.activeSessionSeconds
            return update.checkpoint
        }

        fun readerResumed() {
            // Android may suspend coroutine delays while asleep. Check before accepting input on wake.
            if (owner !== this || player.expireIfDue()) return
            readerResumed = true
            record(tracker.flush(now()))
        }

        fun readerPaused() {
            if (owner !== this) return
            readerResumed = false
            record(tracker.pause(now()))
            if (!tracker.isListening) {
                trackingJob?.cancel()
                trackingJob = null
            }
        }

        fun readerInteraction() {
            if (owner !== this || !readerResumed) return
            record(tracker.interact(now()))
            startTicker()
        }

        private inline fun ifOwner(action: ReadAloudPlayer.() -> Unit) {
            if (owner === this) player.action()
        }

        fun start(rate: Float, pitch: Float, voiceName: String, fromCfi: String? = null,
            furthestCfi: String? = null, speechEngine: String = "", wordHighlight: Boolean = true,
            segment: NarrationSegmentConfig = NarrationSegmentConfig(), restartActiveSession: Boolean = false) {
            if (owner !== this || (player.state.value.active && !restartActiveSession) || !canPlay()) return
            playbackId = UUID.randomUUID().toString()
            player.start(
                rate, pitch, voiceName, fromCfi, furthestCfi, restartActiveSession, speechEngine, wordHighlight, segment,
            )
            if (!player.state.value.active) playbackId = null
        }
        private fun canPlay() = externalLookups.isEmpty() && canPlayBook()
        fun pauseForLookup() = ifOwner { pauseForLookup() }
        fun togglePlayback() = ifOwner { if (state.value.playing || canPlay()) togglePlayback() }
        fun pause() = ifOwner { pause() }
        fun play() = ifOwner { if (canPlay()) play() }
        fun skip(sentences: Int) = ifOwner { if (canPlay()) skip(sentences) }
        fun nextSegment() = ifOwner { if (canPlay()) nextSegment() }
        fun previousSegment() = ifOwner { if (canPlay()) previousSegment() }
        fun repeatSegment() = ifOwner { if (canPlay()) repeatSegment() }
        fun stop() = ifOwner { stop() }
        fun cycleSleepTimer() = ifOwner { cycleSleepTimer() }
        fun dismissVoiceMissing() = ifOwner { dismissVoiceMissing() }
        fun dismissResumeFailed() = ifOwner { dismissResumeFailed() }
        fun dismissCheckpointFailed() = ifOwner { dismissCheckpointFailed() }
        fun dismissSpeechFailed() = ifOwner { dismissSpeechFailed() }
        fun dismissNavigationFailed() = ifOwner { dismissNavigationFailed() }
        fun setRate(rate: Float) = ifOwner { setRate(rate) }
        fun setPitch(pitch: Float) = ifOwner { setPitch(pitch) }
        fun setVoice(name: String) = ifOwner { setVoice(name) }
        fun useEngine(name: String) = ifOwner { useEngine(name) }
        fun loadVoices() = ifOwner { loadVoices() }
        fun setPronunciations(rules: List<SpeechPronunciation>, frenchHonorific: Boolean? = null) =
            ifOwner {
                if (frenchHonorific == null) setPronunciations(rules)
                else setPronunciations(rules, frenchHonorific)
            }

        fun updatePresentation(bookTitle: String?, progressPercent: Int?) {
            if (owner !== this) return
            title = bookTitle
            progress = progressPercent
            _serviceState.value?.takeIf { it.sessionId == id }?.let {
                _serviceState.value = it.copy(bookTitle = title, progressPercent = progress)
            }
        }

        fun release() {
            if (owner !== this) return
            onDetach()
            observer?.cancel()
            observer = null
            trackingJob?.cancel()
            trackingJob = null
            val time = now()
            val stopped = tracker.setListening(time, false)
            val paused = tracker.pause(time)
            record(if (paused.checkpoint != null) paused else stopped.copy(activeSessionSeconds = paused.activeSessionSeconds))
            if (tracker.hasSession) retainedTrackers[bookId] = tracker
            player.release()
            owner = null
            _serviceState.value = null
            stopService()
        }
    }
}

private const val IdleSessionTimeoutMs = 5 * 60 * 1000L
private const val SessionContinuationGraceMs = 60 * 1000L
