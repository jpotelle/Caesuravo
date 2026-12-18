package com.kt.caesuravo.feature.reader

import com.kt.caesuravo.core.datastore.settings.NarrationSegmentMode
import com.kt.caesuravo.core.datastore.settings.SettingsSnapshot
import com.kt.caesuravo.reader.api.BookEngine
import com.kt.caesuravo.reader.api.BookSource
import com.kt.caesuravo.reader.api.BookStyle
import com.kt.caesuravo.reader.api.EngineEvent
import com.kt.caesuravo.reader.api.Locator
import com.kt.caesuravo.reader.api.MergedRange
import com.kt.caesuravo.reader.api.NavTarget
import com.kt.caesuravo.reader.api.OpenBook
import com.kt.caesuravo.reader.api.OpusClip
import com.kt.caesuravo.reader.api.RecordedSpeech
import com.kt.caesuravo.reader.api.ReadTheme
import com.kt.caesuravo.reader.api.ReaderAnnotation
import com.kt.caesuravo.reader.api.SpeechChunk
import com.kt.caesuravo.reader.api.SpeechSentence
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class ReadAloudPlayerTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    private fun recordedSection(count: Int = 3) = (0 until count).map { i ->
        val clip = OpusClip("audio.ogg", 8_000L + 500 * i, 8_500L + 500 * i,
            "t$i", "start$i", "end$i", paragraphBefore = i != 1, decorative = false)
        SpeechSentence("opus:0:$i", "Span $i.", startCfi = clip.startCfi, resumeCfi = clip.endCfi,
            progressOrder = i.toLong(), paragraphBefore = clip.paragraphBefore, mayAdvanceFurthest = i == 2,
            recording = RecordedSpeech(java.io.File("book.epub"), listOf(clip)))
    }

    @Test
    fun estimatesRemainingRecordedSectionAtSelectedSpeedAndClearsOnStop() {
        val output = FakeOutput()
        val section = recordedSection(3).mapIndexed { index, sentence ->
            val recording = requireNotNull(sentence.recording)
            val clip = recording.clips.single()
            val start = 80_000_000L + index * 90_000L
            sentence.copy(recording = recording.copy(clips = listOf(
                clip.copy(startMs = start, endMs = start + 39_000),
                clip.copy(startMs = start + 39_000, endMs = start + 41_000, decorative = true),
            )))
        }
        val engine = object : BookEngine by FakeEngine(emptyList()) {
            override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?) = SpeechChunk(section, false, laterAudioMs = 3_600_000L)
        }
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
        player.start(1f, 1f, "", segment = NarrationSegmentConfig(mode = NarrationSegmentMode.SENTENCE))
        assertEquals(63, player.state.value.recordedBookMinutes)
        assertEquals(3, player.state.value.recordedSectionMinutes)
        output.sendRawDone(output.recordings.single().single().id)
        assertEquals(62, player.state.value.recordedBookMinutes)
        assertEquals(2, player.state.value.recordedSectionMinutes)
        player.setRate(2f)
        assertEquals(31, player.state.value.recordedBookMinutes)
        assertEquals(1, player.state.value.recordedSectionMinutes)
        player.stop()
        assertEquals(null, player.state.value.recordedBookMinutes)
        assertEquals(null, player.state.value.recordedSectionMinutes)
    }

    @Test
    fun nextDuringTtsParagraphSkipsBeyondFurthestWithoutSavingSkippedSpeech() {
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("One.", "Two.", "Three.", "Four.", "Five.")),
            paragraphStarts = setOf("0:3", "0:4"))
        val saved = mutableListOf<String?>()
        var clock = 0L
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged,
            onSentenceCompleted = { saved += it.resumeCfi }, nowMillis = { clock })
        player.start(1f, 1f, "", furthestCfi = "end:0:0",
            segment = NarrationSegmentConfig(mode = NarrationSegmentMode.PARAGRAPH))
        output.sendRawDone(output.rawQueued.last())
        val interrupted = output.rawQueued.last()
        output.sendRawStart(interrupted)
        assertTrue(player.state.value.canPlayNextSegment)
        player.nextSegment()
        output.sendRawDone(interrupted)
        assertEquals(listOf("One.", "Two.", "Four."), output.spoken)
        assertEquals(listOf("end:0:0"), saved.toList())
        assertEquals(0, output.cues)
        output.sendRawDone(output.rawQueued.last())
        assertEquals(1, output.cues)
        assertTrue(player.state.value.awaitingContinuation)
        clock += 1000
        player.nextSegment()
        assertEquals("Five.", output.spoken.last())
    }

    @Test
    fun nextDuringTtsPauseSkipsContinuationsAcrossChunks() {
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("A.", "B."), listOf("Continued."), listOf("Still.", "Next.")),
            paragraphStarts = setOf("2:1"))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
        player.start(1f, 1f, "", segment = NarrationSegmentConfig(mode = NarrationSegmentMode.PARAGRAPH))
        player.pause()
        assertTrue(player.state.value.canPlayNextSegment)
        player.nextSegment()
        assertEquals(listOf("A.", "Next."), output.spoken)
        assertEquals(0, output.cues)
    }

    @Test
    fun nextDuringTtsIgnoresFormattingPausesAndDisablesAtKnownLastParagraph() {
        val output = FakeOutput()
        val engine = object : BookEngine by FakeEngine(emptyList()) {
            override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?) = SpeechChunk(listOf(
                SpeechSentence("a", "First."),
                SpeechSentence("b", "Same paragraph.", pauseBeforeMs = 300, paragraphBefore = false),
                SpeechSentence("c", "Last.", paragraphBefore = true),
            ), endOfBook = true)
        }
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
        player.start(1f, 1f, "", segment = NarrationSegmentConfig(mode = NarrationSegmentMode.PARAGRAPH))
        player.nextSegment()
        assertEquals(listOf("First.", "Last."), output.spoken)
        assertFalse(player.state.value.canPlayNextSegment)
    }

    @Test
    fun nextDuringRecordedParagraphSkipsRemainingClipsWithoutAFalseCheckpoint() {
        val output = FakeOutput()
        val section = recordedSection()
        val engine = object : BookEngine by FakeEngine(emptyList()) {
            override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?) =
                SpeechChunk(section.dropWhile { fromCfi != null && it.startCfi != fromCfi }, true)
        }
        val saved = mutableListOf<String?>()
        var clock = 0L
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged,
            onSentenceCompleted = { saved += it.resumeCfi }, nowMillis = { clock })
        player.start(1f, 1f, "", segment = NarrationSegmentConfig(mode = NarrationSegmentMode.PARAGRAPH))
        val first = output.recordings.single()
        output.sendRawStart(first.first().id)
        assertTrue(player.state.value.canPlayNextSegment)
        player.nextSegment()
        assertEquals(2, output.recordings.size)
        val next = output.recordings.last().single()
        assertEquals(9_000L, next.speech.clips.single().startMs)
        first.forEach { output.sendRawDone(it.id) }
        player.nextSegment()
        assertEquals(2, output.recordings.size)
        assertTrue(saved.isEmpty())
        assertEquals(0, output.cues)
        output.sendRawDone(next.id)
        assertEquals(listOf("end2"), saved.toList())
        assertEquals(1, output.cues)
        clock += 1_000
        player.previousSegment()
        assertEquals(2, output.recordings.last().size)
    }

    @Test
    fun nextDuringManualPauseAndAfterDingUseDifferentRecordedParagraphBoundaries() {
        val output = FakeOutput()
        val section = recordedSection(4)
        val engine = object : BookEngine by FakeEngine(emptyList()) {
            override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?) = SpeechChunk(section, true)
        }
        var clock = 0L
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged, nowMillis = { clock })
        player.start(1f, 1f, "", segment = NarrationSegmentConfig(mode = NarrationSegmentMode.PARAGRAPH))
        player.pause()
        assertFalse(player.state.value.awaitingContinuation)
        assertTrue(player.state.value.canPlayNextSegment)
        player.nextSegment()
        val third = output.recordings.last().single()
        assertTrue(third.id.endsWith("|opus:0:2"))
        output.sendRawDone(third.id)
        assertTrue(player.state.value.canPlayNextSegment)
        assertTrue(player.state.value.awaitingContinuation)
        clock += 1_000
        player.nextSegment()
        assertTrue(output.recordings.last().single().id.endsWith("|opus:0:3"))
        assertEquals(1, output.cues)
    }

    @Test
    fun nextCannotOvertakeRecordedCheckpointOrStartTwoChapterLoads() {
        val output = FakeOutput()
        val saved = CompletableDeferred<Unit>()
        val next = CompletableDeferred<SpeechChunk>()
        var loads = 0
        val engine = object : BookEngine by FakeEngine(emptyList()) {
            override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?) =
                SpeechChunk(recordedSection(2), false)
            override suspend fun nextSpeechChunk(): SpeechChunk {
                loads++
                return next.await()
            }
        }
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged,
            onSentenceCompleted = { saved.await() })
        player.start(1f, 1f, "", segment = NarrationSegmentConfig(mode = NarrationSegmentMode.PARAGRAPH))
        val first = output.recordings.single()
        output.sendRawDone(first.first().id)
        player.nextSegment()
        assertEquals(0, loads)
        saved.complete(Unit)
        player.nextSegment()
        assertFalse(player.state.value.canPlayNextSegment)
        player.nextSegment()
        output.sendRawDone(first.last().id)
        assertEquals(1, loads)
        val newChapter = recordedSection().last().copy(id = "opus:1:0", startCfi = "chapter2")
        next.complete(SpeechChunk(listOf(newChapter), true))
        assertTrue(output.recordings.last().single().id.endsWith("|opus:1:0"))
        assertEquals(0, output.cues)
    }

    @Test
    fun recordingUsesTimedParagraphsWithoutAVoiceAndReplaysTheSameBoundary() {
        val output = FakeOutput(available = false)
        val base = FakeEngine(emptyList())
        val section = recordedSection()
        val engine = object : BookEngine by base {
            override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?) =
                SpeechChunk(section.dropWhile { fromCfi != null && it.startCfi != fromCfi }, true)
        }
        val completed = mutableListOf<Pair<String?, Boolean>>()
        var clock = 0L
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged,
            onSentenceCompleted = { completed += it.resumeCfi to it.mayAdvanceFurthest }, nowMillis = { clock })
        player.start(1f, 1f, "", segment = NarrationSegmentConfig(mode = NarrationSegmentMode.PARAGRAPH))
        assertTrue(output.spoken.isEmpty())
        assertFalse(player.state.value.voiceMissing)
        val listener = output.listener!!
        val cursor = RecordingCursor(recordingWindows(output.recordings.single()).single())
        assertEquals(8_000L, cursor.startMs)
        assertEquals(9_000L, cursor.endMs)
        cursor.advance(0, false, listener)
        cursor.advance(499, false, listener)
        assertTrue(completed.isEmpty())
        cursor.advance(500, false, listener)
        assertEquals(listOf(MarkedSpeech("opus:0:0", 0, 7), MarkedSpeech("opus:0:1", 0, 7)), base.marked)
        assertEquals(1, completed.size)
        assertEquals(0, output.cues)
        cursor.advance(1_000, true, listener)
        assertTrue(player.state.value.awaitingContinuation)
        assertEquals(listOf("end0", "end1"), completed.map { it.first })
        assertTrue(completed.none { it.second })
        assertEquals(1, output.cues)
        player.repeatSegment()
        assertEquals(2, output.recordings.last().size)
        RecordingCursor(recordingWindows(output.recordings.last()).single()).advance(1_000, true, listener)
        assertEquals(2, output.cues)
        clock += 1_000
        player.nextSegment()
        assertEquals(9_000L, output.recordings.last().single().speech.clips.single().startMs)
        RecordingCursor(recordingWindows(output.recordings.last()).single()).advance(500, true, listener)
        assertTrue(completed.last().second)
        assertEquals(3, output.cues)
    }

    @Test
    fun recordedPlaybackDiscardsCallbacksAfterFocusLossSkipAndError() {
        val output = FakeOutput()
        val focus = FakeFocus()
        val engine = object : BookEngine by FakeEngine(emptyList()) {
            override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?) = SpeechChunk(recordedSection(), true)
        }
        val saved = mutableListOf<String?>()
        val player = ReadAloudPlayer(output, scope, { engine }, {}, focus,
            onSentenceCompleted = { saved += it.resumeCfi })
        player.start(1f, 1f, "")
        val cursor = RecordingCursor(recordingWindows(output.recordings.single()).single())
        cursor.advance(510, false, output.listener!!)
        focus.send(PlaybackFocusEvent.LOST_TEMPORARILY)
        assertFalse(player.state.value.playing)
        focus.send(PlaybackFocusEvent.REGAINED)
        assertEquals(2, output.recordings.last().size)
        cursor.advance(1_500, true, output.listener!!)
        assertEquals(listOf("end0"), saved.toList())
        player.skip(1)
        val id = output.recordings.last().single().id
        output.listener!!.onFailed(id, speechPlaybackGeneration(id), null)
        output.sendRawDone(id)
        assertTrue(player.state.value.speechFailed)
        assertFalse(player.state.value.playing)
        assertEquals(1, saved.size)
    }

    @Test
    fun staleRecordingCursorAfterRepeatNeitherCompletesNorSignalsTheParagraph() {
        val output = FakeOutput(available = false)
        val base = FakeEngine(emptyList())
        val section = recordedSection()
        val engine = object : BookEngine by base {
            override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?) =
                SpeechChunk(section.dropWhile { fromCfi != null && it.startCfi != fromCfi }, true)
        }
        val completed = mutableListOf<String?>()
        var clock = 0L
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged,
            onSentenceCompleted = { completed += it.resumeCfi }, nowMillis = { clock })
        player.start(1f, 1f, "", segment = NarrationSegmentConfig(mode = NarrationSegmentMode.PARAGRAPH))
        val stale = RecordingCursor(recordingWindows(output.recordings.single()).single())
        stale.advance(250, false, output.listener!!)
        clock += 1_000
        player.repeatSegment()
        stale.advance(1_000, true, output.listener!!)
        assertTrue(completed.isEmpty())
        assertEquals(0, output.cues)
        assertFalse(player.state.value.awaitingContinuation)
    }

    @Test
    fun recordedPlaybackFailureAllowsExplicitRetryWithoutAFalseCheckpoint() {
        val output = FakeOutput(available = false)
        val section = recordedSection()
        val engine = object : BookEngine by FakeEngine(emptyList()) {
            override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?) = SpeechChunk(section, true)
        }
        val completed = mutableListOf<String?>()
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged,
            onSentenceCompleted = { completed += it.resumeCfi })
        player.start(1f, 1f, "")
        val id = output.recordings.single().first().id
        output.listener!!.onFailed(id, speechPlaybackGeneration(id), null)
        assertTrue(player.state.value.speechFailed)
        assertFalse(player.state.value.playing)
        assertTrue(completed.isEmpty())
        player.play()
        assertEquals(2, output.recordings.size)
        assertTrue(completed.isEmpty())
    }

    @Test
    fun aPlainChapterAfterRecordedAudioPreparesAndUsesTts() {
        val output = FakeOutput(deferPreparation = true)
        val engine = object : BookEngine by FakeEngine(emptyList()) {
            override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?) = SpeechChunk(recordedSection(), false)
            override suspend fun nextSpeechChunk() = SpeechChunk(listOf(SpeechSentence("1:0", "Plain.")), true)
        }
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
        player.start(1f, 1f, "")
        RecordingCursor(recordingWindows(output.recordings.single()).single()).advance(1_500, true, output.listener!!)
        assertTrue(output.spoken.isEmpty())
        output.completePreparation(0)
        assertEquals(listOf("Plain."), output.spoken.toList())
    }

    @Test
    fun unresolvedNarrationDoesNotStartSpeechOrAdvanceToAnotherChapter() {
        val output = FakeOutput()
        val completed = mutableListOf<String>()
        val base = FakeEngine(listOf(listOf("First."), listOf("Next.")))
        val engine = object : BookEngine by base {
            override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?) =
                SpeechChunk(emptyList(), endOfBook = true, resumeFailed = true)
        }
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged,
            onSentenceCompleted = { completed += it.resumeCfi.orEmpty() })
        player.start(1f, 1f, "", fromCfi = "invalid")
        assertTrue(player.state.value.resumeFailed)
        assertFalse(player.state.value.active)
        assertTrue(output.queued.isEmpty())
        assertTrue(completed.isEmpty())
        assertEquals(0, base.nextCalls)
    }

    @Test
    fun chapterProgressTracksSpeechPauseSkipAndChapterChanges() {
        val output = FakeOutput()
        val base = FakeEngine(listOf(listOf("unused"), listOf("New chapter.")))
        val engine = object : BookEngine by base {
            override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?) = SpeechChunk(
                listOf(SpeechSentence("0:0", "Alpha beta."), SpeechSentence("0:1", "Gamma delta.")),
                endOfBook = false, chapterStartProgress = 0.5f,
            )
        }
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
        player.start(rate = 1f, pitch = 1f, voiceName = "")
        assertEquals(0.5f, player.chapterProgress.value)
        output.listener!!.onStart("0:0")
        val controlsBeforeWord = player.state.value
        output.listener!!.onRangeStart("0:0", 0, 5)
        assertEquals(controlsBeforeWord, player.state.value)
        assertEquals(0.5f + 0.5f * 5 / 23, player.chapterProgress.value, 0.0001f)
        player.pause()
        val paused = player.chapterProgress.value
        output.listener!!.onRangeStart("0:0", 6, 10)
        assertEquals(paused, player.chapterProgress.value)
        player.skip(1)
        assertEquals(0.5f + 0.5f * 11 / 23, player.chapterProgress.value, 0.0001f)
        player.skip(100)
        assertEquals(0f, player.chapterProgress.value)
        player.stop()
        assertEquals(0f, player.chapterProgress.value)
    }

    @Test
    fun delayedCompletionDoesNotMoveChapterProgressBackwards() {
        val output = FakeOutput()
        val engine = FakeEngine(listOf(listOf("First sentence.", "Second sentence.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
        player.start(rate = 1f, pitch = 1f, voiceName = "")
        output.listener!!.onStart("0:1")
        output.listener!!.onRangeStart("0:1", 0, 6)
        val progress = player.chapterProgress.value
        output.listener!!.onDone("0:0")
        assertEquals(progress, player.chapterProgress.value)
    }

    @Test
    fun completedSentencesAreReportedButTtsErrorsAreNot() {
        val output = FakeOutput()
        val completed = mutableListOf<String>()
        val base = FakeEngine(listOf(listOf("First sentence.", "Second sentence.")))
        val engine = object : BookEngine by base {
            override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?) = SpeechChunk(
                listOf(
                    SpeechSentence("0:0", "First sentence.", resumeCfi = "cfi:1", progressOrder = 1),
                    SpeechSentence("0:1", "Second sentence.", resumeCfi = "cfi:2", progressOrder = 2),
                ),
                endOfBook = true,
            )
        }
        val player = ReadAloudPlayer(
            output, scope, { engine }, {}, PlaybackFocus.Unmanaged,
            onSentenceCompleted = { completed += it.resumeCfi.orEmpty() },
        )
        player.start(rate = 1f, pitch = 1f, voiceName = "")
        output.listener!!.onDone("0:0")
        output.listener!!.onError("0:1")

        assertEquals(listOf("cfi:1"), completed)
    }

    @Test
    fun cancelledAndFailedCallbacksCannotCompleteAQueuedSentence() {
        val output = FakeOutput()
        val completed = mutableListOf<String>()
        val base = FakeEngine(listOf(listOf("First sentence.", "Second sentence.")))
        val engine = object : BookEngine by base {
            override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?) = SpeechChunk(
                listOf(
                    SpeechSentence("0:0", "First sentence.", resumeCfi = "cfi:1", progressOrder = 1),
                    SpeechSentence("0:1", "Second sentence.", resumeCfi = "cfi:2", progressOrder = 2),
                ),
                endOfBook = true,
            )
        }
        val player = ReadAloudPlayer(
            output, scope, { engine }, {}, PlaybackFocus.Unmanaged,
            onSentenceCompleted = { completed += it.resumeCfi.orEmpty() },
        )
        player.start(rate = 1f, pitch = 1f, voiceName = "")
        val cancelledId = output.rawQueued[0]
        val failedId = output.rawQueued[1]
        val generation = speechPlaybackGeneration(cancelledId)

        output.listener!!.onCancelled(cancelledId, generation)
        output.listener!!.onFailed(failedId, generation, errorCode = 7)
        output.listener!!.onCompleted(cancelledId, generation)
        output.listener!!.onCompleted(failedId, generation)

        assertTrue(completed.isEmpty())
    }

    @Test
    fun lateCompletionFromAStoppedGenerationIsIgnored() {
        val output = FakeOutput()
        val completed = mutableListOf<String>()
        val base = FakeEngine(listOf(listOf("First sentence.")))
        val engine = object : BookEngine by base {
            override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?) = SpeechChunk(
                listOf(SpeechSentence("0:0", "First sentence.", resumeCfi = "cfi:1", progressOrder = 1)),
                endOfBook = true,
            )
        }
        val player = ReadAloudPlayer(
            output, scope, { engine }, {}, PlaybackFocus.Unmanaged,
            onSentenceCompleted = { completed += it.resumeCfi.orEmpty() },
        )
        player.start(rate = 1f, pitch = 1f, voiceName = "")
        val oldId = output.rawQueued.single()
        val oldGeneration = speechPlaybackGeneration(oldId)
        player.stop()

        output.listener!!.onCompleted(oldId, oldGeneration)

        assertTrue(completed.isEmpty())
    }

    @Test
    fun groupedCompletionReportsEachSentenceOnce() {
        val output = FakeOutput()
        val completed = mutableListOf<String>()
        val base = FakeEngine(listOf(listOf("One.", "Two.", "Three.")))
        val engine = object : BookEngine by base {
            override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?) = SpeechChunk(
                listOf(
                    SpeechSentence("0:0", "One.", resumeCfi = "cfi:1", progressOrder = 1),
                    SpeechSentence("0:1", "Two.", resumeCfi = "cfi:2", progressOrder = 2),
                    SpeechSentence("0:2", "Three.", resumeCfi = "cfi:3", progressOrder = 3),
                ),
                endOfBook = true,
            )
        }
        val player = ReadAloudPlayer(
            output, scope, { engine }, {}, PlaybackFocus.Unmanaged,
            onSentenceCompleted = { completed += it.resumeCfi.orEmpty() },
        )
        player.start(rate = 1f, pitch = 1f, voiceName = "")
        val firstId = output.rawQueued.first()
        val generation = speechPlaybackGeneration(firstId)
        output.listener!!.onRangeStart(firstId, generation, 0, 4)
        player.setRate(1f)
        val groupedId = output.rawQueued.last()
        output.listener!!.onCompleted(groupedId, generation)
        output.listener!!.onCompleted(groupedId, generation)

        assertEquals(listOf("cfi:1", "cfi:2", "cfi:3"), completed)
    }

    @Test
    fun repeatedPronunciationRangesDoNotRedrawTheSameOriginalWord() {
        val output = FakeOutput()
        val engine = FakeEngine(listOf(listOf("Hermione smiled.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
        player.setPronunciations(listOf(SpeechPronunciation("Hermione", "her MY oh nee")))
        player.start(rate = 1f, pitch = 1f, voiceName = "")
        output.listener!!.onRangeStart("0:0", 0, 3)
        output.listener!!.onRangeStart("0:0", 4, 6)
        output.listener!!.onRangeStart("0:0", 7, 9)
        output.listener!!.onRangeStart("0:0", 10, 13)
        assertEquals(listOf(MarkedSpeech("0:0", 0, 8)), engine.marked)
        player.pause()
        player.play()
        output.listener!!.onRangeStart("0:0", 0, 3)
        assertEquals(2, engine.marked.size)
        output.listener!!.onRangeStart("0:0", 14, 20)
        assertEquals(MarkedSpeech("0:0", 9, 15), engine.marked.last())
    }

    @Test
    fun finishedSpeechBatchesAreReleasedAndLateCallbacksAreIgnored() {
        val output = FakeOutput()
        val engine = longChapter(500)
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
        player.start(rate = 1f, pitch = 1f, voiceName = "")
        val completedId = output.rawQueued.first()
        (0..200).forEach {
            output.listener!!.onStart("0:$it")
            output.listener!!.onDone("0:$it")
        }
        engine.marked.clear()
        output.sendRawStart(completedId)
        output.listener!!.onRangeStart("0:0", 0, 8)
        assertTrue(engine.marked.isEmpty())
        player.pause()
        player.play()
        assertEquals("0:200", output.queued.first())
    }

    @Test
    fun steadyPlaybackStartsGroupingOnceTheVoiceProvidesTimings() {
        val output = FakeOutput()
        val engine = longChapter(500)
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
        player.start(rate = 1f, pitch = 1f, voiceName = "")
        output.listener!!.onStart("0:0")
        output.listener!!.onRangeStart("0:0", 0, 8)
        output.listener!!.onStart("0:1")
        assertEquals("Sentence 9. Sentence 10. Sentence 11.", output.spoken.last())
        assertEquals((0..8).map { "0:$it" }, output.queued)
        output.listener!!.onStart("0:8")
        val start = output.spoken.first { it.contains("Sentence 11.") }.indexOf("Sentence 11.")
        output.listener!!.onRangeStart("0:8", start, start + 8)
        assertEquals(MarkedSpeech("0:10", 0, 8), engine.marked.last())
        player.pause()
        player.play()
        assertEquals("Sentence 11. Sentence 12. Sentence 13.", output.spoken[output.spoken.size - 3])
    }

    @Test
    fun timedGroupsFollowOriginalSentencesAndResumeFromTheCurrentOne() {
        val output = FakeOutput()
        val engine = FakeEngine(listOf(listOf("One.", "Hermione smiled.", "Three.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
        player.setPronunciations(listOf(SpeechPronunciation("Hermione", "her MY oh nee")))
        player.start(rate = 1f, pitch = 1f, voiceName = "")
        output.listener!!.onRangeStart("0:0", 0, 3)
        player.setRate(1f) // Refill with groups after this voice proves it provides timings.
        assertEquals(listOf("0:0"), output.queued)
        assertEquals("One. her MY oh nee smiled. Three.", output.spoken.last())
        output.listener!!.onStart("0:0")
        output.listener!!.onRangeStart("0:0", 19, 25)
        assertEquals(MarkedSpeech("0:1", 9, 15), engine.marked.last())
        player.pause()
        player.play()
        assertEquals("her MY oh nee smiled. Three.", output.spoken.last())
        assertEquals(listOf("0:1"), output.queued)
        player.skip(1)
        assertEquals("Three.", output.spoken.last())
    }

    @Test
    fun einkGroupsTrackSentencesWithoutUpdatingTheHighlightForEachWord() {
        val output = FakeOutput()
        val engine = FakeEngine(listOf(listOf("One.", "Two words.", "Three.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
        player.start(rate = 1f, pitch = 1f, voiceName = "", wordHighlight = false)
        output.listener!!.onRangeStart("0:0", 0, 3)
        player.setRate(1f)
        engine.marked.clear()
        output.listener!!.onStart("0:0")
        output.listener!!.onRangeStart("0:0", 5, 8)
        output.listener!!.onRangeStart("0:0", 9, 14)
        assertEquals(listOf(MarkedSpeech("0:0", 0, 4), MarkedSpeech("0:1", 0, 10)), engine.marked)
        player.pause()
        player.play()
        assertEquals("Two words. Three.", output.spoken.last())
    }

    @Test
    fun finishingAGroupAdvancesChapterAndAChangedVoiceRelearnsTimings() {
        val output = FakeOutput()
        val engine = FakeEngine(listOf(listOf("One.", "Two."), listOf("Three.", "Four.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
        player.start(rate = 1f, pitch = 1f, voiceName = "")
        output.listener!!.onRangeStart("0:0", 0, 3)
        val oldId = output.rawQueued.first()
        player.setRate(1f)
        output.sendRawDone(oldId)
        assertEquals(0, engine.nextCalls)
        output.listener!!.onDone("0:0")
        assertEquals(1, engine.nextCalls)
        assertEquals("Three. Four.", output.spoken.last())
        player.setVoice("different")
        assertEquals(listOf("1:0", "1:1"), output.queued)
    }

    @Test
    fun paragraphSilenceDoesNotHighlightOrAdvanceAndIsNotRepeatedOnResume() {
        val output = FakeOutput()
        val engine = FakeEngine(listOf(listOf("One.", "Two.")))
        engine.pauses = mapOf("0:1" to 250L)
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
        player.start(rate = 1f, pitch = 1f, voiceName = "")
        assertEquals(listOf(100L), output.silences.map { it.second })
        val silenceId = output.silences.single().first
        output.sendRawStart(silenceId)
        output.sendRawDone(silenceId)
        assertTrue(engine.marked.isEmpty())
        assertEquals(0, engine.nextCalls)
        player.pause()
        output.sendRawDone(silenceId)
        assertEquals(0, engine.nextCalls)
        player.play()
        assertEquals(1, output.silences.size)
        assertEquals(listOf("0:1"), output.queued)
    }

    @Test
    fun pronunciationUpdatesRestartCurrentSentenceAndMapWordHighlight() {
        val output = FakeOutput()
        val engine = FakeEngine(listOf(listOf("Hermione smiled.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
        player.start(rate = 1f, pitch = 1f, voiceName = "")
        player.setPronunciations(listOf(SpeechPronunciation("Hermione", "her MY oh nee")))
        assertEquals("her MY oh nee smiled.", output.spoken.last())
        output.listener!!.onRangeStart("0:0", 14, 20)
        assertEquals(MarkedSpeech("0:0", 9, 15), engine.marked.last())
    }

    @Test
    fun readsChapterThenMovesToTheNextAndStopsAtTheEnd() {
        val output = FakeOutput()
        val engine = FakeEngine(listOf(listOf("One.", "Two."), listOf("Three.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)

        player.start(rate = 1f, pitch = 1f, voiceName = "")
        assertEquals(listOf("0:0", "0:1"), output.queued)
        assertTrue(player.state.value.playing)

        output.listener!!.onStart("0:1")
        assertEquals(listOf(MarkedSpeech("0:1", 0, 4)), engine.marked)

        output.listener!!.onDone("0:1")
        assertEquals(listOf("1:0"), output.queued)

        output.listener!!.onDone("1:0")
        assertFalse(player.state.value.active)
        assertTrue(engine.stopped)
    }

    @Test
    fun resumesFromTheSentenceThatWasBeingSpoken() {
        val output = FakeOutput()
        val engine = FakeEngine(listOf(listOf("One.", "Two.", "Three.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)

        player.start(rate = 1f, pitch = 1f, voiceName = "")
        output.listener!!.onStart("0:1")
        player.togglePlayback()
        assertFalse(player.state.value.playing)

        player.togglePlayback()
        assertTrue(player.state.value.playing)
        assertEquals(listOf("0:1", "0:2"), output.queued)
    }

    @Test
    fun missingVoiceAsksForOneInsteadOfReading() {
        val output = FakeOutput(available = false)
        val engine = FakeEngine(listOf(listOf("One.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)

        player.start(rate = 1f, pitch = 1f, voiceName = "")

        assertTrue(player.state.value.voiceMissing)
        assertFalse(player.state.value.active)
        assertTrue(output.queued.isEmpty())
    }

    @Test
    fun skipsChaptersWithNothingToRead() {
        val output = FakeOutput()
        // One engine for the whole test, as in the reader: the player asks it for each next chapter in turn.
        val engine = FakeEngine(listOf(listOf("A."), emptyList(), listOf("B.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)

        player.start(rate = 1f, pitch = 1f, voiceName = "")
        output.listener!!.onDone("0:0")

        assertEquals(listOf("2:0"), output.queued)
    }

    @Test
    fun highlightsTheTimedWordRangeReportedByTts() {
        val output = FakeOutput()
        val engine = FakeEngine(listOf(listOf("Hello world.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)

        player.start(rate = 1f, pitch = 1f, voiceName = "")
        output.listener!!.onRangeStart("0:0", 6, 11)

        assertEquals(MarkedSpeech("0:0", 6, 11), engine.marked.last())
    }

    @Test
    fun highlightsTheWholeSentenceWhileTheEngineSendsNoWordRanges() {
        val output = FakeOutput()
        val engine = FakeEngine(listOf(listOf("Hello world.", "Second one.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)

        player.start(rate = 1f, pitch = 1f, voiceName = "")
        output.listener!!.onStart("0:0")
        output.listener!!.onStart("0:1")

        assertEquals(listOf(MarkedSpeech("0:0", 0, 12), MarkedSpeech("0:1", 0, 11)), engine.marked)
    }

    @Test
    fun narrowsToTheFirstWordOnceTheEngineHasSentWordRanges() {
        val output = FakeOutput()
        val engine = FakeEngine(listOf(listOf("Hello world.", "Second one.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)

        player.start(rate = 1f, pitch = 1f, voiceName = "")
        output.listener!!.onStart("0:0")
        output.listener!!.onRangeStart("0:0", 0, 5)
        output.listener!!.onStart("0:1")

        assertEquals(
            listOf(MarkedSpeech("0:0", 0, 12), MarkedSpeech("0:0", 0, 5), MarkedSpeech("0:1", 0, 6)),
            engine.marked,
        )
    }

    @Test
    fun timedRangeInSplitUtteranceMapsBackToTheSentence() {
        val output = FakeOutput()
        val engine = FakeEngine(listOf(listOf("a".repeat(3_001))))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)

        player.start(rate = 1f, pitch = 1f, voiceName = "")
        output.listener!!.onRangeStart("0:0#1", 0, 1)

        assertEquals(MarkedSpeech("0:0", 3_000, 3_001), engine.marked.last())
    }

    @Test
    fun appliesPitchAndRestartsTheCurrentSentenceWhenItChanges() {
        val output = FakeOutput()
        val engine = FakeEngine(listOf(listOf("One.", "Two.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)

        player.start(rate = 1f, pitch = 0.8f, voiceName = "")
        output.listener!!.onStart("0:1")
        player.setPitch(1.2f)

        assertEquals(listOf(0.8f, 1.2f), output.pitches)
        assertEquals(listOf("0:1"), output.queued)
        assertEquals(1.2f, player.state.value.pitch)
    }

    @Test
    fun appliesRateAndRestartsTheCurrentSentenceWhenItChanges() {
        val output = FakeOutput()
        val engine = FakeEngine(listOf(listOf("One.", "Two.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)

        player.start(rate = 1f, pitch = 1f, voiceName = "")
        output.listener!!.onStart("0:1")
        player.setRate(1.5f)

        assertEquals(listOf(1f, 1.5f), output.rates)
        assertEquals(listOf("0:1"), output.queued)
        assertEquals(1.5f, player.state.value.rate)
    }

    @Test
    fun appliesSelectedVoiceAndRestartsTheCurrentSentenceWhenItChanges() {
        val output = FakeOutput()
        val engine = FakeEngine(listOf(listOf("One.", "Two.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)

        player.start(rate = 1f, pitch = 1f, voiceName = "voice-a")
        output.listener!!.onStart("0:1")
        player.setVoice("voice-b")

        assertEquals(listOf<String?>("voice-a", "voice-b"), output.voiceNames)
        assertEquals(listOf("0:1"), output.queued)
    }

    @Test
    fun startsAtTheGivenPositionWhenReadingFromASelection() {
        val output = FakeOutput()
        val engine = FakeEngine(listOf(listOf("One.", "Two.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)

        player.start(rate = 1f, pitch = 1f, voiceName = "", fromCfi = "epubcfi(/6/4!/4/2)")

        assertEquals("epubcfi(/6/4!/4/2)", engine.startedFrom)
    }

    @Test
    fun skipsToTheNextAndPreviousSentence() {
        val output = FakeOutput()
        val engine = FakeEngine(listOf(listOf("One.", "Two.", "Three.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)

        player.start(rate = 1f, pitch = 1f, voiceName = "")
        output.listener!!.onStart("0:0")
        player.skip(1)
        assertEquals(listOf("0:1", "0:2"), output.queued)

        output.listener!!.onStart("0:1")
        player.skip(-1)
        assertEquals(listOf("0:0", "0:1", "0:2"), output.queued)
    }

    @Test
    fun skippingBackFromTheFirstSentenceRestartsIt() {
        val output = FakeOutput()
        val engine = FakeEngine(listOf(listOf("One.", "Two.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)

        player.start(rate = 1f, pitch = 1f, voiceName = "")
        output.listener!!.onStart("0:0")
        player.skip(-1)

        assertEquals(listOf("0:0", "0:1"), output.queued)
    }

    @Test
    fun skippingPastTheLastSentenceMovesToTheNextChapter() {
        val output = FakeOutput()
        val engine = FakeEngine(listOf(listOf("One.", "Two."), listOf("Three.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)

        player.start(rate = 1f, pitch = 1f, voiceName = "")
        output.listener!!.onStart("0:1")
        player.skip(1)

        assertEquals(listOf("1:0"), output.queued)
    }

    @Test
    fun pausesForAnotherAppAndResumesWhenItIsDone() {
        val output = FakeOutput()
        val focus = FakeFocus()
        val engine = FakeEngine(listOf(listOf("One.", "Two.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, focus)

        player.start(rate = 1f, pitch = 1f, voiceName = "")
        output.listener!!.onStart("0:1")
        focus.send(PlaybackFocusEvent.LOST_TEMPORARILY)
        assertFalse(player.state.value.playing)

        focus.send(PlaybackFocusEvent.REGAINED)
        assertTrue(player.state.value.playing)
        assertEquals(listOf("0:1"), output.queued)
    }

    @Test
    fun staysPausedAfterAnotherAppTakesFocusForGood() {
        val output = FakeOutput()
        val focus = FakeFocus()
        val engine = FakeEngine(listOf(listOf("One.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, focus)

        player.start(rate = 1f, pitch = 1f, voiceName = "")
        focus.send(PlaybackFocusEvent.LOST)
        focus.send(PlaybackFocusEvent.REGAINED)

        assertFalse(player.state.value.playing)
        assertEquals(1, focus.abandoned)
    }

    @Test
    fun unplugOrPermanentLossDuringAnInterruptionCancelsAutomaticResume() {
        for (event in listOf(PlaybackFocusEvent.BECOMING_NOISY, PlaybackFocusEvent.LOST)) {
            val output = FakeOutput()
            val focus = FakeFocus()
            val engine = FakeEngine(listOf(listOf("One.")))
            val player = ReadAloudPlayer(output, scope, { engine }, {}, focus)
            player.start(rate = 1f, pitch = 1f, voiceName = "")
            focus.send(PlaybackFocusEvent.LOST_TEMPORARILY)
            focus.send(event)
            focus.send(PlaybackFocusEvent.REGAINED)
            assertFalse(player.state.value.playing, event.name)
            assertFalse(player.state.value.playWhenReady)
            assertEquals(1, focus.abandoned)
            player.play()
            assertTrue(player.state.value.playing)
            player.stop()
        }
    }

    @Test
    fun pausesWhenTheHeadphonesAreUnplugged() {
        val output = FakeOutput()
        val focus = FakeFocus()
        val engine = FakeEngine(listOf(listOf("One.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, focus)

        player.start(rate = 1f, pitch = 1f, voiceName = "")
        focus.send(PlaybackFocusEvent.BECOMING_NOISY)

        assertFalse(player.state.value.playing)
    }

    @Test
    fun aPauseDuringATemporaryLossIsNotUndoneWhenFocusReturns() {
        val output = FakeOutput()
        val focus = FakeFocus()
        val engine = FakeEngine(listOf(listOf("One.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, focus)

        player.start(rate = 1f, pitch = 1f, voiceName = "")
        focus.send(PlaybackFocusEvent.LOST_TEMPORARILY)
        player.togglePlayback()
        player.togglePlayback()
        player.pause()
        focus.send(PlaybackFocusEvent.REGAINED)

        assertFalse(player.state.value.playing)
    }

    @Test
    fun doesNotStartWhileAnotherAppRefusesToShareAudio() {
        val output = FakeOutput()
        val focus = FakeFocus(granted = false)
        val engine = FakeEngine(listOf(listOf("One.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, focus)

        player.start(rate = 1f, pitch = 1f, voiceName = "")

        assertFalse(player.state.value.playing)
        assertTrue(output.queued.isEmpty())
    }

    @Test
    fun letsGoOfAudioFocusWhenPausedOrStopped() {
        val output = FakeOutput()
        val focus = FakeFocus()
        val engine = FakeEngine(listOf(listOf("One.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, focus)

        player.start(rate = 1f, pitch = 1f, voiceName = "")
        player.pause()
        assertEquals(1, focus.abandoned)

        player.stop()
        assertEquals(2, focus.abandoned)
    }

    private fun longChapter(sentences: Int) = FakeEngine(listOf((1..sentences).map { "Sentence $it." }))

    @Test
    fun handsTheEngineOnlyTheNextFewSentencesOfALongChapter() {
        val output = FakeOutput()
        val player = ReadAloudPlayer(output, scope, { longChapter(500) }, {}, PlaybackFocus.Unmanaged)

        player.start(rate = 1f, pitch = 1f, voiceName = "")

        assertEquals((0 until 8).map { "0:$it" }, output.queued)
    }

    @Test
    fun keepsTheEngineAFewSentencesAheadAsReadingMovesOn() {
        val output = FakeOutput()
        val player = ReadAloudPlayer(output, scope, { longChapter(500) }, {}, PlaybackFocus.Unmanaged)

        player.start(rate = 1f, pitch = 1f, voiceName = "")
        output.listener!!.onStart("0:0")
        output.listener!!.onStart("0:1")
        output.listener!!.onStart("0:2")

        assertEquals((0 until 10).map { "0:$it" }, output.queued)
    }

    @Test
    fun skippingInALongChapterFlushesAndRefillsOnlyTheWindow() {
        val output = FakeOutput()
        val player = ReadAloudPlayer(output, scope, { longChapter(500) }, {}, PlaybackFocus.Unmanaged)

        player.start(rate = 1f, pitch = 1f, voiceName = "")
        output.listener!!.onStart("0:5")
        player.skip(1)

        assertEquals((6 until 14).map { "0:$it" }, output.queued)
    }

    @Test
    fun aRateChangeMidChapterRestartsTheCurrentSentenceWithoutResendingTheChapter() {
        val output = FakeOutput()
        val player = ReadAloudPlayer(output, scope, { longChapter(500) }, {}, PlaybackFocus.Unmanaged)

        player.start(rate = 1f, pitch = 1f, voiceName = "")
        (0..40).forEach { output.listener!!.onStart("0:$it") }
        player.setRate(1.5f)

        assertEquals((40 until 48).map { "0:$it" }, output.queued)
    }

    @Test
    fun theChapterOnlyEndsAfterItsLastSentenceHasBeenSpoken() {
        val output = FakeOutput()
        val engine = FakeEngine(listOf((1..20).map { "Sentence $it." }, listOf("Next chapter.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)

        player.start(rate = 1f, pitch = 1f, voiceName = "")
        output.listener!!.onDone("0:7")
        assertEquals((0 until 8).map { "0:$it" }, output.queued)

        (0..19).forEach { output.listener!!.onStart("0:$it") }
        output.listener!!.onDone("0:19")

        assertEquals(listOf("1:0"), output.queued)
    }

    @Test
    fun startsWithTheChosenSpeechEngine() {
        val output = FakeOutput()
        val player = ReadAloudPlayer(output, scope, { longChapter(3) }, {}, PlaybackFocus.Unmanaged)

        player.start(rate = 1f, pitch = 1f, voiceName = "", speechEngine = "org.example.tts")

        assertEquals("org.example.tts", output.engineName)
    }

    @Test
    fun changingTheEngineEndsTheReadingInProgressAndRelearnsWordRanges() {
        val output = FakeOutput()
        val engine = FakeEngine(listOf(listOf("Hello world.", "Second one.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
        player.start(rate = 1f, pitch = 1f, voiceName = "")
        output.listener!!.onRangeStart("0:0", 0, 5)

        player.useEngine("org.example.tts")

        assertFalse(player.state.value.active)
        assertEquals("org.example.tts", output.engineName)

        // A new engine has to prove it reports word ranges again: the first sentence is marked whole.
        engine.marked.clear()
        player.start(rate = 1f, pitch = 1f, voiceName = "", speechEngine = "org.example.tts")
        output.listener!!.onStart("0:0")
        assertEquals(MarkedSpeech("0:0", 0, 12), engine.marked.last())
    }

    @Test
    fun selectingTheEngineAlreadyInUseChangesNothing() {
        val output = FakeOutput()
        val player = ReadAloudPlayer(output, scope, { longChapter(3) }, {}, PlaybackFocus.Unmanaged)
        player.start(rate = 1f, pitch = 1f, voiceName = "")

        player.useEngine("")

        assertTrue(player.state.value.active)
    }

    @Test
    fun withoutWordHighlightEachSentenceIsMarkedWholeAndWordRangesAreIgnored() {
        val output = FakeOutput()
        val engine = FakeEngine(listOf(listOf("Hello world.", "Second one.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
        player.start(rate = 1f, pitch = 1f, voiceName = "", wordHighlight = false)

        output.listener!!.onStart("0:0")
        output.listener!!.onRangeStart("0:0", 6, 11)
        output.listener!!.onStart("0:1")
        output.listener!!.onRangeStart("0:1", 0, 6)

        assertEquals(listOf(MarkedSpeech("0:0", 0, 12), MarkedSpeech("0:1", 0, 11)), engine.marked)
    }

    @Test
    fun obsoletePreparationAndSpeechCallbacksCannotChangeANewSession() {
        val output = FakeOutput(deferPreparation = true)
        val engine = FakeEngine(listOf(listOf("First sentence.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)

        player.start(rate = 1f, pitch = 1f, voiceName = "")
        player.stop()
        player.start(rate = 1f, pitch = 1f, voiceName = "")
        output.completePreparation(0)
        assertTrue(output.queued.isEmpty())
        output.completePreparation(0)
        val currentId = output.rawQueued.single()
        output.sendRawStart(currentId)
        assertEquals(1, engine.marked.size)

        player.stop()
        player.start(rate = 1f, pitch = 1f, voiceName = "")
        output.completePreparation(0)
        engine.marked.clear()
        output.sendRawStart(currentId)
        assertTrue(engine.marked.isEmpty())
        output.sendRawStart(output.rawQueued.single())
        assertEquals(1, engine.marked.size)
    }

    @Test
    fun repeatedChapterBoundaryCallbacksStartOnlyOneLoad() {
        val output = FakeOutput()
        val engine = FakeEngine(listOf(listOf("Last sentence.", "More.")))
        engine.nextDeferred = CompletableDeferred()
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)

        player.start(rate = 1f, pitch = 1f, voiceName = "")
        val lastId = output.rawQueued.last()
        output.listener!!.onStart("0:1")
        player.skip(1)
        output.sendRawDone(lastId)
        assertEquals(1, engine.nextCalls)
        engine.nextDeferred!!.complete(SpeechChunk(listOf(SpeechSentence("1:0", "Next.")), endOfBook = false))
        assertEquals(listOf("1:0"), output.queued)
    }

    @Test
    fun pauseDuringPreparationWaitsForExplicitPlay() {
        val output = FakeOutput(deferPreparation = true)
        val player = ReadAloudPlayer(output, scope, { FakeEngine(listOf(listOf("First."))) }, {}, PlaybackFocus.Unmanaged)

        player.start(1f, 1f, "")
        player.pause()
        output.completePreparation(0)

        assertFalse(player.state.value.playing)
        assertTrue(output.queued.isEmpty())
        player.play()
        assertTrue(player.state.value.playing)
        assertEquals(listOf("0:0"), output.queued)
    }

    @Test
    fun pauseDuringChapterLoadDoesNotResumeWhenItCompletes() {
        val output = FakeOutput()
        val engine = FakeEngine(listOf(listOf("Last.")))
        engine.nextDeferred = CompletableDeferred()
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)

        player.start(1f, 1f, "")
        output.sendRawDone(output.rawQueued.single())
        player.pause()
        engine.nextDeferred!!.complete(SpeechChunk(listOf(SpeechSentence("1:0", "Next.")), endOfBook = false))

        assertFalse(player.state.value.playing)
        assertEquals(listOf("0:0"), output.queued)
        player.play()
        assertEquals(listOf("1:0"), output.queued)
    }

    @Test
    fun focusRegainDuringChapterLoadDoesNotReplayThePreviousChapter() {
        val output = FakeOutput()
        val focus = FakeFocus()
        val engine = FakeEngine(listOf(listOf("Last.")))
        engine.nextDeferred = CompletableDeferred()
        val player = ReadAloudPlayer(output, scope, { engine }, {}, focus)

        player.start(1f, 1f, "")
        output.sendRawDone(output.rawQueued.single())
        focus.send(PlaybackFocusEvent.LOST_TEMPORARILY)
        focus.send(PlaybackFocusEvent.REGAINED)

        assertFalse(player.state.value.playing)
        assertEquals(1, output.spoken.size)
        engine.nextDeferred!!.complete(SpeechChunk(listOf(SpeechSentence("1:0", "Next.")), endOfBook = false))
        assertTrue(player.state.value.playing)
        assertEquals(listOf("1:0"), output.queued)
    }

    @Test
    fun controlsDuringChapterLoadDoNotReplayThePreviousChapter() {
        val output = FakeOutput()
        val engine = FakeEngine(listOf(listOf("Last.")))
        engine.nextDeferred = CompletableDeferred()
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)

        player.start(1f, 1f, "")
        output.sendRawDone(output.rawQueued.single())
        player.skip(-1)
        player.setRate(1.2f)
        player.setPitch(1.1f)
        player.setVoice("voice")
        player.setPronunciations(emptyList(), frenchHonorific = true)

        assertEquals(1, output.spoken.size)
        engine.nextDeferred!!.complete(SpeechChunk(listOf(SpeechSentence("1:0", "Next.")), endOfBook = false))
        assertEquals(listOf("1:0"), output.queued)
    }

    @Test
    fun sessionOwnerRejectsStaleCommandsAndOldReaderCleanup() {
        val outputs = mutableListOf<FakeOutput>()
        val manager = NarrationSessionManager(
            scope = scope,
            createOutput = { FakeOutput().also(outputs::add) },
            createFocus = { PlaybackFocus.Unmanaged },
            showService = {},
            stopService = {},
        )
        val engine = FakeEngine(listOf(listOf("First.")))
        val first = manager.attach({ engine }, {}, { _, _ -> })
        first.start(1f, 1f, "")
        val oldId = first.id
        val oldUtterance = outputs.first().rawQueued.single()
        val second = manager.attach({ engine }, {}, { _, _ -> })
        second.start(1f, 1f, "")

        manager.command(oldId, ReadAloudCommand.PAUSE)
        first.stop()
        first.release()
        manager.serviceDestroyed(oldId)
        outputs.first().sendRawDone(oldUtterance)
        assertTrue(second.state.value.playing)
        assertEquals(second.id, manager.serviceState.value?.sessionId)

        manager.command(second.id, ReadAloudCommand.PAUSE)
        assertFalse(second.state.value.playing)
        manager.command(second.id, ReadAloudCommand.PLAY)
        assertTrue(second.state.value.playing)
        manager.command(second.id, ReadAloudCommand.STOP)
        assertFalse(second.state.value.active)
        manager.command(second.id, ReadAloudCommand.PLAY)
        assertFalse(second.state.value.active)
        second.release()
    }

    @Test
    fun newProcessCoordinatorDoesNotResumeFromOldMediaCommand() {
        val output = FakeOutput()
        val manager = NarrationSessionManager(scope, { output }, { PlaybackFocus.Unmanaged }, {}, {})
        manager.command("old-process-session", ReadAloudCommand.PLAY)
        assertTrue(output.queued.isEmpty())
        assertEquals(null, manager.serviceState.value)
    }

    @Test
    fun externalDictionaryHoldsTransportAndLeavesBookPausedOnDismiss() = runTest {
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("One.", "Two.")))
        val manager = NarrationSessionManager(backgroundScope, { output }, { PlaybackFocus.Unmanaged }, {}, {})
        val session = manager.attach({ engine }, {}, { _, _ -> })
        session.start(1f, 1f, "")
        runCurrent()
        val token = Any()
        manager.openDefinition(token)
        output.sendRawDone(output.rawQueued.single())
        manager.command(session.id, ReadAloudCommand.NEXT)
        manager.command(session.id, ReadAloudCommand.PLAY)
        runCurrent()
        assertFalse(session.state.value.playWhenReady)
        assertEquals(0, output.cues)
        manager.closeDefinition(token)
        runCurrent()
        assertEquals(listOf("One."), output.spoken)
        manager.command(session.id, ReadAloudCommand.PLAY)
        runCurrent()
        assertEquals(listOf("One.", "One."), output.spoken)
    }

    @Test
    fun dismissedRecoveryStillBlocksStartsAndExternalPlayback() {
        val output = FakeOutput()
        val manager = NarrationSessionManager(scope, { output }, { PlaybackFocus.Unmanaged }, {}, {})
        val recovery = OcrCheckpointRecoveryGate().apply { current = "stale-current" }
        val session = manager.attach({ FakeEngine(listOf(listOf("First.", "Second."))) }, {}, { _, _ -> },
            canPlay = recovery::allowPlayback)
        session.start(1f, 1f, "", fromCfi = "selection")
        assertTrue(recovery.prompt.value)
        recovery.dismiss()
        assertFalse(recovery.prompt.value)
        assertEquals("stale-current", recovery.current)
        session.start(1f, 1f, "", fromCfi = "highlight")
        assertFalse(session.state.value.active)
        assertTrue(recovery.prompt.value)
        recovery.current = null
        session.start(1f, 1f, "")
        session.pause()
        recovery.furthest = "stale-furthest"
        recovery.dismiss()
        manager.command(session.id, ReadAloudCommand.PLAY)
        manager.command(session.id, ReadAloudCommand.NEXT)
        session.togglePlayback()
        assertFalse(session.state.value.playing)
        assertEquals(listOf("First."), output.spoken)
        assertEquals("stale-furthest", recovery.furthest)
        recovery.furthest = null
        manager.command(session.id, ReadAloudCommand.PLAY)
        assertTrue(session.state.value.playing)
        session.release()
    }

    @Test
    fun restartedPlaybackRejectsPreviousNotificationAndServiceDestruction() {
        val output = FakeOutput()
        val manager = NarrationSessionManager(scope, { output }, { PlaybackFocus.Unmanaged }, {}, {})
        val session = manager.attach({ FakeEngine(listOf(listOf("First."))) }, {}, { _, _ -> })
        session.start(1f, 1f, "")
        val oldId = session.id
        session.stop()
        session.start(1f, 1f, "")

        assertTrue(oldId != session.id)
        manager.command(oldId, ReadAloudCommand.PAUSE)
        manager.serviceDestroyed(oldId)
        assertTrue(session.state.value.playing)
        assertEquals(session.id, manager.serviceState.value?.sessionId)
        session.release()
    }

    @Test
    fun serviceStartsOncePerPlaybackRatherThanOncePerStateUpdate() {
        val shown = mutableListOf<String>()
        var stopped = 0
        val output = FakeOutput()
        val manager = NarrationSessionManager(scope, { output }, { PlaybackFocus.Unmanaged },
            { shown += it }, { stopped++ })
        val session = manager.attach({ FakeEngine(listOf(listOf("First."))) }, {}, { _, _ -> })
        session.start(1f, 1f, "")
        val firstId = session.id
        session.pause()
        session.play()
        session.updatePresentation("Book", 20)
        assertEquals(listOf(firstId), shown)
        session.stop()
        assertEquals(1, stopped)
        session.start(1f, 1f, "")
        assertEquals(listOf(firstId, session.id), shown)
        session.release()
    }

    @Test
    fun replacingReaderTransfersOneReadingSessionAndFencesTheOldOwner() {
        var now = 1_000L
        val saved = mutableListOf<ReadingTimeCheckpoint>()
        val manager = NarrationSessionManager(scope, { FakeOutput() }, { PlaybackFocus.Unmanaged }, {}, {},
            now = { now }, persistReadingTime = { _, checkpoint -> saved += checkpoint })
        val first = manager.attach({ null }, {}, { _, _ -> }, bookId = 42)
        first.readerResumed()
        first.readerInteraction()
        now = 11_000L
        val second = manager.attach({ null }, {}, { _, _ -> }, bookId = 42)
        assertEquals(10L, saved.last().durationSeconds)
        val id = saved.last().syncId

        now = 16_000L
        first.readerResumed()
        first.readerInteraction()
        first.readerPaused()
        first.release()
        second.readerResumed()
        second.readerInteraction()
        now = 26_000L
        second.readerPaused()

        assertEquals(id, saved.last().syncId)
        assertEquals(20L, saved.last().durationSeconds)
        assertEquals(setOf(id), saved.map { it.syncId }.toSet())
        second.release()
    }

    @Test
    fun replacingReaderFlushesItsPendingPositionBeforeRevokingOwnership() {
        val manager = NarrationSessionManager(scope, { FakeOutput() }, { PlaybackFocus.Unmanaged }, {}, {})
        var detachments = 0
        lateinit var first: NarrationSessionManager.Session
        first = manager.attach({ null }, {}, { _, _ -> }, bookId = 42, onDetach = {
            assertTrue(first.isOwner)
            detachments++
        })
        val second = manager.attach({ null }, {}, { _, _ -> }, bookId = 42)

        assertEquals(1, detachments)
        assertFalse(first.isOwner)
        assertTrue(second.isOwner)
        first.release()
        assertEquals(1, detachments)
        second.release()
    }

    @Test
    fun listeningTimeContinuesWithReaderPausedAndStopsWithPlayback() {
        var now = 1_000L
        val saved = mutableListOf<ReadingTimeCheckpoint>()
        val output = FakeOutput()
        val manager = NarrationSessionManager(scope, { output }, { PlaybackFocus.Unmanaged }, {}, {},
            now = { now }, persistReadingTime = { _, checkpoint -> saved += checkpoint })
        val session = manager.attach({ FakeEngine(listOf(listOf("First."))) }, {}, { _, _ -> }, bookId = 42)
        session.readerResumed()
        session.readerInteraction()
        session.start(1f, 1f, "")
        now = 6_000L
        session.readerPaused()
        now = 11_000L
        session.pause()
        assertEquals(10L, saved.last().durationSeconds)
        assertEquals(10L, saved.last().listenedSeconds)
        now = 21_000L
        session.readerPaused()
        assertEquals(10L, saved.last().durationSeconds)
        session.release()
    }

    @Test
    fun readingTimeWriteOutlivesReaderReplacementAndReportsFailure() {
        var now = 1_000L
        val gate = CompletableDeferred<Unit>()
        val saved = mutableListOf<ReadingTimeCheckpoint>()
        val manager = NarrationSessionManager(scope, { FakeOutput() }, { PlaybackFocus.Unmanaged }, {}, {},
            now = { now }, persistReadingTime = { _, checkpoint -> gate.await(); saved += checkpoint })
        val first = manager.attach({ null }, {}, { _, _ -> }, bookId = 42)
        first.readerResumed()
        first.readerInteraction()
        now = 11_000L
        val second = manager.attach({ null }, {}, { _, _ -> }, bookId = 42)
        assertTrue(saved.isEmpty())
        gate.complete(Unit)
        assertEquals(10L, saved.single().durationSeconds)
        second.release()

        var failure: Throwable? = null
        val failing = NarrationSessionManager(scope, { FakeOutput() }, { PlaybackFocus.Unmanaged }, {}, {},
            now = { now }, persistReadingTime = { _, _ -> error("storage unavailable") },
            reportReadingTimeFailure = { failure = it })
        val reader = failing.attach({ null }, {}, { _, _ -> }, bookId = 42)
        reader.readerResumed()
        reader.readerInteraction()
        now += 10_000L
        reader.readerPaused()
        assertTrue(failing.readingTimeSaveFailed.value)
        assertEquals("storage unavailable", failure?.message)
        failing.dismissReadingTimeSaveFailed()
        assertFalse(failing.readingTimeSaveFailed.value)
        reader.release()
    }

    @Test
    fun failedReadingTimeCheckpointIsRetriedOnNextActivity() {
        var now = 1_000L
        var fail = true
        val saved = mutableListOf<ReadingTimeCheckpoint>()
        val manager = NarrationSessionManager(scope, { FakeOutput() }, { PlaybackFocus.Unmanaged }, {}, {},
            now = { now }, persistReadingTime = { _, checkpoint ->
                if (fail) error("storage unavailable")
                saved += checkpoint
            })
        val reader = manager.attach({ null }, {}, { _, _ -> }, bookId = 42)
        reader.readerResumed()
        reader.readerInteraction()
        now = 11_000L
        reader.readerPaused()
        assertTrue(manager.readingTimeSaveFailed.value)
        assertTrue(saved.isEmpty())

        fail = false
        reader.readerResumed()
        assertEquals(10L, saved.last().durationSeconds)
        reader.release()
    }

    @Test
    fun releasingAnIdleReaderPersistsTheCompletedSession() {
        var now = 1_000L
        val saved = mutableListOf<ReadingTimeCheckpoint>()
        val manager = NarrationSessionManager(scope, { FakeOutput() }, { PlaybackFocus.Unmanaged }, {}, {},
            now = { now }, persistReadingTime = { _, checkpoint -> saved += checkpoint })
        val reader = manager.attach({ null }, {}, { _, _ -> }, bookId = 42)
        reader.readerResumed()
        reader.readerInteraction()
        now = 401_000L
        reader.release()
        assertEquals(300L, saved.last().durationSeconds)
    }

    @Test
    fun checkpointAcknowledgementsAreOrderedAndStoppedCallbacksStayStale() {
        val output = FakeOutput()
        val base = FakeEngine(listOf(listOf("One.", "Two.")))
        val engine = object : BookEngine by base {
            override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?) = SpeechChunk(
                listOf(
                    SpeechSentence("0:0", "One.", resumeCfi = "one", progressOrder = 1),
                    SpeechSentence("0:1", "Two.", resumeCfi = "two", progressOrder = 2),
                ), endOfBook = true,
            )
        }
        val gate = CompletableDeferred<Unit>()
        val committed = mutableListOf<String>()
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged,
            onSentenceCompleted = {
                if (it.resumeCfi == "one") gate.await()
                committed += it.resumeCfi.orEmpty()
            })
        player.start(1f, 1f, "")
        val ids = output.rawQueued.toList()
        output.sendRawDone(ids[0])
        output.sendRawDone(ids[1])
        assertTrue(committed.isEmpty())

        player.stop()
        gate.complete(Unit)
        assertEquals(listOf("one"), committed)
        assertFalse(player.state.value.active)
    }

    @Test
    fun failedCheckpointStopsPlaybackAndSurfacesFailure() {
        val output = FakeOutput()
        val base = FakeEngine(listOf(listOf("One.")))
        val engine = object : BookEngine by base {
            override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?) =
                SpeechChunk(listOf(SpeechSentence("0:0", "One.", resumeCfi = "one")), endOfBook = true)
        }
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged,
            onSentenceCompleted = { error("database unavailable") })
        player.start(1f, 1f, "")
        output.sendRawDone(output.rawQueued.single())
        assertFalse(player.state.value.active)
        assertTrue(player.state.value.checkpointFailed)
    }

    @Test
    fun lateCheckpointFailureDoesNotStopANewPlaybackGeneration() {
        val output = FakeOutput()
        val base = FakeEngine(listOf(listOf("One.")))
        val engine = object : BookEngine by base {
            override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?) =
                SpeechChunk(listOf(SpeechSentence("0:0", "One.", resumeCfi = "one")), endOfBook = true)
        }
        val gate = CompletableDeferred<Unit>()
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged,
            onSentenceCompleted = { gate.await() })
        player.start(1f, 1f, "")
        output.sendRawDone(output.rawQueued.single())
        player.stop()
        player.start(1f, 1f, "")
        gate.completeExceptionally(IllegalStateException("database unavailable"))

        assertTrue(player.state.value.playing)
        assertTrue(player.state.value.checkpointFailed)
    }

    @Test
    fun sentenceSegmentsWaitAndRejectDuplicateAdvancement() {
        var now = 0L
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("One.", "Two.", "Three.")))
        val completed = mutableListOf<String>()
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged,
            onSentenceCompleted = { completed += it.resumeCfi.orEmpty() }, nowMillis = { now })
        player.start(1f, 1f, "", segment = NarrationSegmentConfig())
        assertEquals(listOf("One."), output.spoken)
        val first = output.rawQueued.last()
        output.sendRawDone(first)
        output.sendRawDone(first)
        assertEquals(listOf("end:0:0"), completed)
        assertTrue(player.state.value.awaitingContinuation)
        assertEquals(1, output.cues)
        player.nextSegment()
        player.nextSegment()
        assertEquals(listOf("One.", "Two."), output.spoken)
        assertFalse(player.state.value.awaitingContinuation)
        output.sendRawDone(output.rawQueued.last())
        now = 100
        player.nextSegment()
        assertTrue(player.state.value.awaitingContinuation)
        assertEquals(2, output.spoken.size)
        now = 501
        player.nextSegment()
        assertEquals("Three.", output.spoken.last())
    }

    @Test
    fun waitingTimeoutEndsOnlyAnUnansweredWaitingSessionAndLateAdvancementIsRejected() = runTest {
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("One.", "Two.", "Three.")))
        val completed = mutableListOf<String>()
        val player = ReadAloudPlayer(output, backgroundScope, { engine }, {}, PlaybackFocus.Unmanaged,
            onSentenceCompleted = { completed += it.resumeCfi.orEmpty() },
            nowMillis = { testScheduler.currentTime })
        player.start(1f, 1f, "", segment = NarrationSegmentConfig(reactionTimeoutSeconds = 60))
        runCurrent()
        output.sendRawDone(output.rawQueued.last())
        runCurrent()
        assertTrue(player.state.value.awaitingContinuation)
        advanceTimeBy(59_999)
        runCurrent()
        assertTrue(player.state.value.awaitingContinuation)
        advanceTimeBy(1)
        runCurrent()
        assertFalse(player.state.value.active)
        assertTrue(player.state.value.expired)
        player.nextSegment()
        player.play()
        runCurrent()
        assertFalse(player.state.value.active)
        assertEquals(listOf("One."), output.spoken)
        assertEquals(listOf("end:0:0"), completed)
    }

    @Test
    fun bedtimeReplaysThreeParagraphsAfterTimeoutAndThenAppliesCurrentSettings() = runTest {
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("One.", "Still one.", "Two.", "Three.", "Four.", "Five.")),
            paragraphStarts = setOf("0:2", "0:3", "0:4", "0:5"))
        var saved: BedtimeSegment? = null
        val player = ReadAloudPlayer(output, backgroundScope, { engine }, {}, PlaybackFocus.Unmanaged,
            nowMillis = { testScheduler.currentTime }, onBedtimeSegment = { saved = it })
        val settings = SettingsSnapshot(narrationSegmentMode = NarrationSegmentMode.PARAGRAPHS,
            narrationParagraphCount = 3)
        player.start(1f, 1f, "", segment = settings.narrationSegmentConfig(bedtime = true))
        runCurrent()
        fun completeSentence() {
            output.sendRawStart(output.rawQueued.last())
            runCurrent()
            output.sendRawDone(output.rawQueued.last())
            runCurrent()
        }
        repeat(4) { completeSentence() }
        val first = listOf("One.", "Still one.", "Two.", "Three.")
        assertEquals(first, output.spoken)
        assertEquals(1, output.cues)
        assertTrue(player.state.value.awaitingContinuation)
        advanceTimeBy(15_000)
        runCurrent()
        assertTrue(player.state.value.expired)
        assertEquals(BedtimeSegment("start:0:0", NarrationSegmentMode.PARAGRAPHS, 3), saved)
        val changed = SettingsSnapshot(narrationSegmentMode = NarrationSegmentMode.PARAGRAPH)
        player.start(1f, 1f, "", fromCfi = saved!!.startCfi, furthestCfi = "end:0:5",
            segment = changed.narrationSegmentConfig(true, saved))
        runCurrent()
        player.nextSegment() // Duplicate tap on the initial Next.
        repeat(4) { completeSentence() }
        assertEquals(first + first, output.spoken)
        assertEquals(2, output.cues)
        assertTrue(player.state.value.awaitingContinuation)
        advanceTimeBy(1000)
        player.nextSegment()
        runCurrent()
        assertEquals("Four.", output.spoken.last())
        assertEquals("start:0:0", saved?.startCfi) // Queuing alone must not replace the reminder.
        completeSentence()
        assertEquals("start:0:4", saved?.startCfi)
        assertTrue(player.state.value.awaitingContinuation)
    }

    @Test
    fun bedtimeEndDuringSecondChunkReplaysLastCompletedGroupNotItsPartialSuccessor() {
        var saved: BedtimeSegment? = null
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("One.", "Two.", "Three.", "Four.", "More four.", "Five.", "Six.")),
            paragraphStarts = setOf("0:1", "0:2", "0:3", "0:5", "0:6"))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged,
            onBedtimeSegment = { saved = it })
        val settings = SettingsSnapshot(narrationSegmentMode = NarrationSegmentMode.PARAGRAPHS, narrationParagraphCount = 3)
        player.start(1f, 1f, "", segment = settings.narrationSegmentConfig(true))
        repeat(3) { output.sendRawDone(output.rawQueued.last()) }
        assertTrue(player.state.value.awaitingContinuation)
        player.nextSegment()
        output.sendRawStart(output.rawQueued.last())
        output.sendRawDone(output.rawQueued.last())
        val interrupted = output.rawQueued.last()
        output.sendRawStart(interrupted)
        player.stop()
        output.sendRawDone(interrupted)
        assertEquals("start:0:0", saved?.startCfi)
        player.start(1f, 1f, "", fromCfi = saved!!.startCfi, segment = settings.narrationSegmentConfig(true, saved))
        repeat(3) { output.sendRawDone(output.rawQueued.last()) }
        assertEquals(listOf("One.", "Two.", "Three."), output.spoken.takeLast(3))
        assertTrue(player.state.value.awaitingContinuation)
    }

    @Test
    fun bedtimePreviousDuringActiveTtsCanImmediatelyCorrectNextAndIgnoresLateCompletion() {
        var saved: BedtimeSegment? = null
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("One.", "Two.", "Three.")), paragraphStarts = setOf("0:1", "0:2"))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged,
            nowMillis = { 0L }, onBedtimeSegment = { saved = it })
        player.start(1f, 1f, "", segment = NarrationSegmentConfig(NarrationSegmentMode.PARAGRAPH, bedtime = true))
        output.sendRawDone(output.rawQueued.last())
        player.nextSegment()
        val interrupted = output.rawQueued.last()
        output.sendRawStart(interrupted)
        assertTrue(player.state.value.playing)
        assertTrue(player.state.value.canPlayPreviousSegment)
        player.previousSegment()
        output.sendRawDone(interrupted)
        assertEquals(listOf("One.", "Two.", "One."), output.spoken)
        assertEquals("start:0:0", saved?.startCfi)
        assertFalse(player.state.value.awaitingContinuation)
        assertEquals(1, output.cues)
    }

    @Test
    fun bedtimeInterruptingOpusAfterOneOfThreeParagraphsKeepsPriorCompletedGroup() {
        var saved: BedtimeSegment? = null
        val output = FakeOutput()
        val section = recordedSection(8)
        val engine = object : BookEngine by FakeEngine(emptyList()) {
            override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?) =
                SpeechChunk(section.dropWhile { fromCfi != null && it.startCfi != fromCfi }, true)
        }
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged,
            onBedtimeSegment = { saved = it })
        val settings = SettingsSnapshot(narrationSegmentMode = NarrationSegmentMode.PARAGRAPHS, narrationParagraphCount = 3)
        player.start(1f, 1f, "", segment = settings.narrationSegmentConfig(true))
        val first = output.recordings.single()
        first.forEach { output.sendRawDone(it.id) }
        player.nextSegment()
        val second = output.recordings.last()
        output.sendRawDone(second.first().id)
        output.sendRawStart(second[1].id)
        player.stop()
        assertEquals("start0", saved?.startCfi)
        player.start(1f, 1f, "", fromCfi = saved!!.startCfi, segment = settings.narrationSegmentConfig(true, saved))
        assertEquals(first.map { it.speech }, output.recordings.last().map { it.speech })
    }

    @Test
    fun previousWhileReplayingBedtimeReminderUsesSavedSizeAndOnlyMovesReminderAfterCompletion() {
        val first = BedtimeSegment("start:0:0", NarrationSegmentMode.PARAGRAPHS, 2)
        val second = BedtimeSegment("start:1:0", NarrationSegmentMode.PARAGRAPH, 1)
        var saved = second
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("One.", "Two."), listOf("Three.", "Four.")),
            paragraphStarts = setOf("0:1", "1:0", "1:1"))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged,
            nowMillis = { 0L }, onBedtimeSegment = { saved = it })
        val config = SettingsSnapshot().narrationSegmentConfig(true, second, first)
        player.start(1f, 1f, "", fromCfi = second.startCfi, segment = config)
        output.sendRawStart(output.rawQueued.last())
        assertTrue(player.state.value.playing)
        assertTrue(player.state.value.canPlayPreviousSegment)
        player.previousSegment()
        output.sendRawStart(output.rawQueued.last())
        output.sendRawDone(output.rawQueued.last())
        assertEquals(second, saved)
        assertFalse(player.state.value.canPlayPreviousSegment)
        assertEquals(listOf("Three.", "One.", "Two."), output.spoken)
        output.sendRawDone(output.rawQueued.last())
        assertEquals(first, saved)
        assertTrue(player.state.value.awaitingContinuation)
    }

    @Test
    fun bedtimeNextDuringPreviousOpusReturnsAcrossSectionsBeforeCue() {
        val section = recordedSection(4)
        val engine = object : BookEngine by FakeEngine(emptyList()) {
            override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?) =
                if (fromCfi == "start0") SpeechChunk(section.take(2), false)
                else SpeechChunk(section.drop(2), true)
            override suspend fun inspectSpeechSection(cfi: String, beforeSection: Int?) =
                if (cfi == "start0" || beforeSection == 1) SpeechChunk(section.take(2), false, sectionIndex = 0)
                else SpeechChunk(section.drop(2), true, sectionIndex = 1)
        }
        val output = FakeOutput()
        val reminder = BedtimeSegment("start2", NarrationSegmentMode.PARAGRAPH, 1)
        var saved = reminder
        var now = 0L
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged,
            nowMillis = { now }, onBedtimeSegment = { saved = it })
        player.start(1f, 1f, "", fromCfi = reminder.startCfi,
            segment = NarrationSegmentConfig(NarrationSegmentMode.PARAGRAPH, bedtime = true, reminder = reminder))
        val original = output.recordings.single().single()
        output.sendRawStart(original.id)
        player.previousSegment()
        val earlier = output.recordings.last()
        assertEquals(listOf("t0", "t1"), earlier.map { it.speech.clips.single().targetId })
        output.sendRawStart(earlier.first().id)
        assertTrue(player.state.value.canPlayNextSegment)
        now += 800
        player.nextSegment()
        player.nextSegment()
        earlier.forEach { output.sendRawDone(it.id) }
        output.sendRawDone(original.id)
        assertEquals(3, output.recordings.size)
        assertEquals(original.speech, output.recordings.last().single().speech)
        assertEquals(reminder, saved)
        assertEquals(0, output.cues)
        assertTrue(player.state.value.playing)
    }

    @Test
    fun bedtimeNextDuringPreviousTtsReturnsToKnownGroupOutsideLoadedSection() {
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("One.", "More one."), emptyList(),
            listOf("Two.", "Three.", "Four.")), paragraphStarts = setOf("2:0", "2:1", "2:2"))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
        player.start(1f, 1f, "", fromCfi = "start:2:1",
            segment = NarrationSegmentConfig(NarrationSegmentMode.PARAGRAPHS, paragraphCount = 2, bedtime = true))
        player.previousSegment()
        output.sendRawStart(output.rawQueued.last())
        assertTrue(player.state.value.canPlayNextSegment)
        player.nextSegment()
        assertEquals(listOf("Three.", "One.", "Three."), output.spoken)
        assertEquals(0, output.cues)
    }

    @Test
    fun bedtimeNextAfterSilentPreviousRestoresTheSavedGroup() {
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("One."), listOf("Two.", "Three.", "Four.")),
            paragraphStarts = setOf("1:0", "1:1", "1:2"))
        val earlier = BedtimeSegment("start:0:0", NarrationSegmentMode.SENTENCES, 1)
        val saved = BedtimeSegment("start:1:0", NarrationSegmentMode.PARAGRAPHS, 2)
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged, nowMillis = { 0L })
        val config = SettingsSnapshot(narrationSegmentMode = NarrationSegmentMode.PARAGRAPH)
            .narrationSegmentConfig(true, reminder = earlier, returnReminder = saved)
        player.start(1f, 1f, "", fromCfi = earlier.startCfi, segment = config)
        assertTrue(player.state.value.canPlayNextSegment)
        player.nextSegment()
        repeat(2) { output.sendRawDone(output.rawQueued.last()) }
        assertEquals(listOf("One.", "Two.", "Three."), output.spoken)
        assertTrue(player.state.value.awaitingContinuation)
        assertEquals(1, output.cues)
    }

    @Test
    fun bedtimeNextImmediatelyCorrectsPreviousButStillRejectsDuplicateNext() {
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("One.", "Two.", "Three.")), paragraphStarts = setOf("0:1", "0:2"))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged, nowMillis = { 0L })
        player.start(1f, 1f, "", fromCfi = "start:0:1",
            segment = NarrationSegmentConfig(NarrationSegmentMode.PARAGRAPH, bedtime = true))
        player.previousSegment()
        assertTrue(player.state.value.canPlayNextSegment)
        player.nextSegment()
        player.nextSegment()
        assertEquals(listOf("Two.", "One.", "Two."), output.spoken)
        assertEquals(0, output.cues)
    }

    @Test
    fun previousDuringOpusReminderCancelsInterruptedGroupAndRejectsDuplicatePrevious() {
        val section = recordedSection(7)
        val engine = object : BookEngine by FakeEngine(emptyList()) {
            override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?) =
                SpeechChunk(section.dropWhile { it.startCfi != fromCfi }, true)
            override suspend fun inspectSpeechSection(cfi: String, beforeSection: Int?) =
                SpeechChunk(section, true, sectionIndex = 0)
        }
        val second = BedtimeSegment("start2", NarrationSegmentMode.SENTENCES, 2)
        val third = BedtimeSegment("start4", NarrationSegmentMode.PARAGRAPH, 1)
        var saved = third
        val output = FakeOutput()
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged,
            nowMillis = { 0L }, onBedtimeSegment = { saved = it })
        player.start(1f, 1f, "", fromCfi = third.startCfi,
            segment = SettingsSnapshot(narrationSegmentMode = NarrationSegmentMode.PARAGRAPHS,
                narrationParagraphCount = 2).narrationSegmentConfig(true, third))
        val interrupted = output.recordings.single().single().id
        output.sendRawStart(interrupted)
        assertTrue(player.state.value.canPlayPreviousSegment)
        player.previousSegment()
        player.previousSegment()
        output.sendRawDone(interrupted)
        assertEquals(2, output.recordings.size)
        assertEquals(listOf("t2", "t3"), output.recordings.last().map { it.speech.clips.single().targetId })
        assertEquals(third, saved)
        output.recordings.last().forEach { output.sendRawDone(it.id) }
        assertEquals(second, saved)
        assertEquals(1, output.cues)
    }

    @Test
    fun previousWalksUnreadParagraphsAcrossEmptySectionsAndStopsAtTheBeginning() {
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("One.", "Two.", "More two."), emptyList(),
            listOf("Three.", "Four.", "Five.")), paragraphStarts = setOf("0:1", "2:0", "2:1", "2:2"))
        var now = 0L
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged, nowMillis = { now })
        val settings = SettingsSnapshot(narrationSegmentMode = NarrationSegmentMode.PARAGRAPHS, narrationParagraphCount = 2)
        player.start(1f, 1f, "", fromCfi = "start:2:1", segment = settings.narrationSegmentConfig(true))
        assertTrue(player.state.value.canPlayPreviousSegment)
        player.previousSegment()
        repeat(3) { output.sendRawDone(output.rawQueued.last()) }
        assertEquals(listOf("Four.", "Two.", "More two.", "Three."), output.spoken)
        assertTrue(player.state.value.awaitingContinuation)
        assertTrue(player.state.value.canPlayPreviousSegment)
        now += 600
        player.previousSegment()
        output.sendRawDone(output.rawQueued.last())
        assertEquals("One.", output.spoken.last())
        assertFalse(player.state.value.canPlayPreviousSegment)
        assertTrue(player.state.value.awaitingContinuation)
        now += 600
        player.nextSegment()
        assertEquals("Two.", output.spoken.last())
    }

    @Test
    fun earlyNextSkipsTheRemainingParagraphsInTheBedtimeGroup() {
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("One.", "Two.", "More two.", "Three.", "Four.", "Five.")),
            paragraphStarts = setOf("0:1", "0:3", "0:4", "0:5"))
        var saved: BedtimeSegment? = null
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged,
            onBedtimeSegment = { saved = it })
        val settings = SettingsSnapshot(narrationSegmentMode = NarrationSegmentMode.PARAGRAPHS,
            narrationParagraphCount = 3)
        player.start(1f, 1f, "", segment = settings.narrationSegmentConfig(true))
        output.sendRawDone(output.rawQueued.last())
        val old = output.rawQueued.last()
        output.sendRawStart(old)
        assertTrue(player.state.value.canPlayNextSegment)
        player.nextSegment()
        output.sendRawStart(output.rawQueued.last())
        output.sendRawDone(old)
        assertEquals(listOf("One.", "Two.", "Four."), output.spoken)
        // Neither group finished. Keep the first starting point as an uncompleted fallback.
        assertEquals("start:0:0", saved?.startCfi)
        assertEquals(0, output.cues)
    }

    @Test
    fun interruptedOpusSegmentReplaysAllClipsFromTheFirstParagraph() {
        val output = FakeOutput()
        val section = recordedSection(5)
        val engine = object : BookEngine by FakeEngine(emptyList()) {
            override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?) =
                SpeechChunk(section.dropWhile { fromCfi != null && it.startCfi != fromCfi }, true)
        }
        var saved: BedtimeSegment? = null
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged,
            onBedtimeSegment = { saved = it })
        val settings = SettingsSnapshot(narrationSegmentMode = NarrationSegmentMode.PARAGRAPHS,
            narrationParagraphCount = 3)
        player.start(1f, 1f, "", segment = settings.narrationSegmentConfig(bedtime = true))
        val first = output.recordings.single()
        assertEquals(4, first.size)
        first.take(2).forEach { output.sendRawDone(it.id) }
        output.sendRawStart(first[2].id)
        player.stop()
        assertEquals(BedtimeSegment("start0", NarrationSegmentMode.PARAGRAPHS, 3), saved)
        player.start(1f, 1f, "", fromCfi = saved!!.startCfi, segment = settings.narrationSegmentConfig(true, saved))
        val replay = output.recordings.last()
        assertEquals(first.map { it.speech }, replay.map { it.speech })
        replay.forEach { output.sendRawDone(it.id) }
        assertTrue(player.state.value.awaitingContinuation)
        assertEquals(1, output.cues)
    }

    @Test
    fun bedtimeSavesTimedPassageByItsActualCompletedSentenceCount() {
        var now = 0L
        var saved: BedtimeSegment? = null
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("One.", "Two.", "Three.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged,
            nowMillis = { now }, onBedtimeSegment = { saved = it })
        val settings = SettingsSnapshot(narrationSegmentMode = NarrationSegmentMode.DURATION,
            narrationDurationSeconds = 10)
        player.start(1f, 1f, "", segment = settings.narrationSegmentConfig(true))
        repeat(2) {
            output.sendRawStart(output.rawQueued.last())
            now += 5500
            output.sendRawDone(output.rawQueued.last())
        }
        assertEquals(BedtimeSegment("start:0:0", NarrationSegmentMode.SENTENCES, 2), saved)
        player.stop()
        player.start(1f, 1f, "", fromCfi = saved!!.startCfi, segment = settings.narrationSegmentConfig(true, saved))
        repeat(2) { output.sendRawDone(output.rawQueued.last()) }
        assertTrue(player.state.value.awaitingContinuation)
        assertEquals(listOf("One.", "Two.", "One.", "Two."), output.spoken)
    }

    @Test
    fun bedtimeUsesOneParagraphGuardsDoubleTapAndClearsOnExpiry() = runTest {
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("One.", "Two.", "Three.", "Four.")),
            paragraphStarts = setOf("0:2", "0:3"))
        val player = ReadAloudPlayer(output, backgroundScope, { engine }, {}, PlaybackFocus.Unmanaged,
            nowMillis = { testScheduler.currentTime })
        val settings = SettingsSnapshot(narrationSegmentMode = NarrationSegmentMode.CONTINUOUS)
        player.start(1f, 1f, "", segment = settings.narrationSegmentConfig(bedtime = true))
        runCurrent()
        assertTrue(player.state.value.bedtime)
        repeat(2) {
            output.sendRawDone(output.rawQueued.last())
            runCurrent()
        }
        assertEquals(listOf("One.", "Two."), output.spoken)
        assertTrue(player.state.value.awaitingContinuation)
        player.nextSegment()
        player.nextSegment()
        runCurrent()
        assertEquals(listOf("One.", "Two.", "Three."), output.spoken)
        output.sendRawDone(output.rawQueued.last())
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()
        assertTrue(player.state.value.expired)
        assertFalse(player.state.value.bedtime)
        player.nextSegment()
        runCurrent()
        assertFalse(player.state.value.active)
        player.start(1f, 1f, "", segment = settings.narrationSegmentConfig())
        runCurrent()
        assertTrue(player.state.value.active)
        assertFalse(player.state.value.bedtime)
    }

    @Test
    fun furthestRestartBeforeReactionDeadlineIsAccepted() = checkFurthestRestart(14_999, accepted = true)

    @Test
    fun furthestRestartAtReactionDeadlineIsRejected() = checkFurthestRestart(15_000, accepted = false)

    private fun checkFurthestRestart(atMillis: Long, accepted: Boolean) = runTest {
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("One.", "Two.")), paragraphStarts = setOf("0:1"))
        var now = 0L
        val player = ReadAloudPlayer(output, backgroundScope, { engine }, {}, PlaybackFocus.Unmanaged,
            nowMillis = { now })
        val config = NarrationSegmentConfig(mode = NarrationSegmentMode.PARAGRAPH)
        player.start(1f, 1f, "", segment = config)
        runCurrent()
        output.sendRawDone(output.rawQueued.last())
        runCurrent()
        assertTrue(player.state.value.awaitingContinuation)

        // Simulate an input arriving before the delayed timer has a chance to run.
        now = atMillis
        fun restart() = player.start(1f, 1f, "", fromCfi = "end:0:1", furthestCfi = "end:0:1",
            restartActiveSession = true, segment = config)
        restart()
        runCurrent()
        assertEquals(accepted, player.state.value.active)
        assertEquals(!accepted, player.state.value.expired)
        if (!accepted) {
            restart() // An already dispatched request must not reopen the expired session.
            runCurrent()
            assertTrue(player.state.value.expired)
        }
        assertEquals(if (accepted) listOf("One.", "Two.") else listOf("One."), output.spoken)
    }

    @Test
    fun readerWakeExpiresWaitingSessionBeforeCoroutineCanRun() = checkSuspendedTimeout(resumeReader = true)

    @Test
    fun mediaKeyAfterDeepSleepExpiresSessionWhileScreenIsOff() = checkSuspendedTimeout(resumeReader = false)

    private fun checkSuspendedTimeout(resumeReader: Boolean) = runTest {
        var elapsed = 1_000L
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("One.", "Two.")))
        val manager = NarrationSessionManager(backgroundScope, { output }, { PlaybackFocus.Unmanaged },
            {}, {}, reactionClock = { elapsed })
        val session = manager.attach({ engine }, {}, { _, _ -> })
        session.readerResumed()
        session.start(1f, 1f, "")
        runCurrent()
        output.sendRawDone(output.rawQueued.last())
        runCurrent()
        assertTrue(session.state.value.awaitingContinuation)
        val id = session.id
        session.readerPaused()
        // Elapsed time moves forward while the coroutine scheduler remains suspended.
        elapsed += 45_000
        if (resumeReader) session.readerResumed() else manager.command(id, ReadAloudCommand.PLAY)
        assertTrue(session.state.value.expired)
        manager.command(id, ReadAloudCommand.NEXT)
        runCurrent()
        assertEquals(null, manager.serviceState.value)
        assertEquals(listOf("One."), output.spoken)
    }

    @Test
    fun reactionDeadlineRejectsInputEvenBeforeTheTimerCoroutineRuns() = runTest {
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("One.", "Two.", "Three.")))
        var now = 0L
        val player = ReadAloudPlayer(output, backgroundScope, { engine }, {}, PlaybackFocus.Unmanaged,
            nowMillis = { now })
        player.start(1f, 1f, "", segment = NarrationSegmentConfig(reactionTimeoutSeconds = 15))
        runCurrent()
        output.sendRawDone(output.rawQueued.last())
        runCurrent()
        assertTrue(player.state.value.awaitingContinuation)
        now = 14_999
        player.nextSegment()
        runCurrent()
        assertEquals(listOf("One.", "Two."), output.spoken)
        assertFalse(player.state.value.expired)
        output.sendRawDone(output.rawQueued.last())
        runCurrent()
        // The timer was restarted at the new stop, so a command exactly at its deadline is rejected.
        now += 15_000
        player.nextSegment()
        player.togglePlayback()
        player.repeatSegment()
        player.previousSegment()
        runCurrent()
        assertEquals(listOf("One.", "Two."), output.spoken)
        assertFalse(player.state.value.active)
        assertTrue(player.state.value.expired)
    }

    @Test
    fun expiredSessionIgnoresLateCallbacksAndANewSessionStartsClean() = runTest {
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("One.", "Two.", "Three.")))
        val player = ReadAloudPlayer(output, backgroundScope, { engine }, {}, PlaybackFocus.Unmanaged,
            nowMillis = { testScheduler.currentTime })
        player.start(1f, 1f, "", segment = NarrationSegmentConfig(reactionTimeoutSeconds = 15))
        runCurrent()
        val lateRaw = output.rawQueued.last()
        output.sendRawDone(lateRaw)
        runCurrent()
        advanceTimeBy(15_000)
        runCurrent()
        assertTrue(player.state.value.expired)
        output.sendRawDone(lateRaw)
        runCurrent()
        assertFalse(player.state.value.active)

        player.start(1f, 1f, "", segment = NarrationSegmentConfig(reactionTimeoutSeconds = 15))
        runCurrent()
        assertTrue(player.state.value.active)
        assertFalse(player.state.value.expired)
        advanceTimeBy(600_000)
        runCurrent()
        assertTrue(player.state.value.active)
    }

    @Test
    fun zeroReactionTimeoutNeverExpires() = runTest {
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("One.", "Two.")))
        val player = ReadAloudPlayer(output, backgroundScope, { engine }, {}, PlaybackFocus.Unmanaged,
            nowMillis = { testScheduler.currentTime })
        player.start(1f, 1f, "", segment = NarrationSegmentConfig(reactionTimeoutSeconds = 0))
        runCurrent()
        output.sendRawDone(output.rawQueued.last())
        runCurrent()
        advanceTimeBy(3_600_000)
        runCurrent()
        assertTrue(player.state.value.awaitingContinuation)
        assertFalse(player.state.value.expired)
        player.nextSegment()
        runCurrent()
        assertEquals(listOf("One.", "Two."), output.spoken)
    }

    @Test
    fun waitingTimeoutRestartsAtEachStopAndDoesNotRunDuringNarration() = runTest {
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("One.", "Two.", "Three.")))
        val player = ReadAloudPlayer(output, backgroundScope, { engine }, {}, PlaybackFocus.Unmanaged,
            nowMillis = { testScheduler.currentTime })
        player.start(1f, 1f, "", segment = NarrationSegmentConfig(reactionTimeoutSeconds = 60))
        runCurrent()
        output.sendRawDone(output.rawQueued.last())
        runCurrent()
        advanceTimeBy(50_000)
        runCurrent()
        player.nextSegment()
        runCurrent()
        advanceTimeBy(600_000)
        runCurrent()
        assertTrue(player.state.value.active)
        assertTrue(player.state.value.playWhenReady)
        output.sendRawDone(output.rawQueued.last())
        runCurrent()
        assertTrue(player.state.value.awaitingContinuation)
        advanceTimeBy(59_999)
        runCurrent()
        assertTrue(player.state.value.awaitingContinuation)
        advanceTimeBy(1)
        runCurrent()
        assertFalse(player.state.value.active)
    }

    @Test
    fun multiSentenceAndParagraphSegmentsStopAtExactBoundaries() {
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("One.", "Two.", "Three.", "Four.")),
            paragraphStarts = setOf("0:2"))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
        player.start(1f, 1f, "", segment = NarrationSegmentConfig(NarrationSegmentMode.PARAGRAPH))
        output.sendRawDone(output.rawQueued.last())
        assertEquals(listOf("One.", "Two."), output.spoken)
        output.sendRawDone(output.rawQueued.last())
        assertTrue(player.state.value.awaitingContinuation)
        assertEquals(listOf("One.", "Two."), output.spoken)
        player.stop()

        output.spoken.clear()
        player.start(1f, 1f, "", segment = NarrationSegmentConfig(NarrationSegmentMode.SENTENCES, sentenceCount = 3))
        repeat(3) { output.sendRawDone(output.rawQueued.last()) }
        assertEquals(listOf("One.", "Two.", "Three."), output.spoken)
        assertTrue(player.state.value.awaitingContinuation)
    }

    @Test
    fun paragraphCountsCanSpanChaptersWithoutSkipping() {
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("One.", "Two."), listOf("Three.", "Four.")),
            paragraphStarts = setOf("1:0", "1:1"))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
        player.start(1f, 1f, "", segment = NarrationSegmentConfig(NarrationSegmentMode.PARAGRAPHS, paragraphCount = 2))
        repeat(3) { output.sendRawDone(output.rawQueued.last()) }
        assertEquals(listOf("One.", "Two.", "Three."), output.spoken)
        assertTrue(player.state.value.awaitingContinuation)
        player.nextSegment()
        assertEquals("Four.", output.spoken.last())
    }

    @Test
    fun paragraphContinuesAcrossPageUntilExplicitBoundary() {
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("First page."), listOf("Continued.", "Next paragraph.")),
            paragraphStarts = setOf("1:1"))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
        player.start(1f, 1f, "", segment = NarrationSegmentConfig(NarrationSegmentMode.PARAGRAPH))
        output.sendRawDone(output.rawQueued.last())
        assertEquals(listOf("First page.", "Continued."), output.spoken)
        assertFalse(player.state.value.awaitingContinuation)
        output.sendRawDone(output.rawQueued.last())
        assertTrue(player.state.value.awaitingContinuation)
        player.nextSegment()
        assertEquals("Next paragraph.", output.spoken.last())
    }

    @Test
    fun logicalCrossPageSentencesCountOnceAndReplayTheirOriginalCheckpoint() {
        val output = FakeOutput()
        val saved = mutableListOf<String>()
        val base = FakeEngine(emptyList())
        val chunks = listOf(
            SpeechChunk(listOf(
                SpeechSentence("0:0", "One.", startCfi = "start:0", resumeCfi = "end:0"),
                SpeechSentence("0:1", "Cross page sentence.", startCfi = "start:cross", resumeCfi = "end:page1"),
            ), endOfBook = false),
            SpeechChunk(listOf(
                SpeechSentence("1:1", "Third.", startCfi = "start:third", resumeCfi = "end:third"),
            ), endOfBook = false),
        )
        val engine = object : BookEngine by base {
            var index = 0
            override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?): SpeechChunk {
                index = 0
                return chunks[0]
            }
            override suspend fun nextSpeechChunk(): SpeechChunk =
                chunks.getOrNull(++index) ?: SpeechChunk(emptyList(), endOfBook = true)
        }
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged,
            onSentenceCompleted = { saved += it.resumeCfi.orEmpty() })
        player.start(1f, 1f, "", segment = NarrationSegmentConfig(NarrationSegmentMode.SENTENCES, sentenceCount = 2))
        repeat(2) { output.sendRawDone(output.rawQueued.last()) }
        assertEquals(listOf("One.", "Cross page sentence."), output.spoken)
        assertEquals(listOf("end:0", "end:page1"), saved)
        assertTrue(player.state.value.awaitingContinuation)

        player.repeatSegment()
        repeat(2) { output.sendRawDone(output.rawQueued.last()) }
        assertEquals(listOf("One.", "Cross page sentence."), output.spoken.takeLast(2))
        assertEquals("end:page1", saved.last())
        assertTrue(player.state.value.awaitingContinuation)
    }

    @Test
    fun failedInitialNavigationRetriesTheSameCheckpointInsteadOfAdvancing() {
        val output = FakeOutput()
        val requests = mutableListOf<Pair<String?, String?>>()
        var nextCalls = 0
        val base = FakeEngine(emptyList())
        val engine = object : BookEngine by base {
            override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?): SpeechChunk {
                requests += fromCfi to furthestCfi
                return if (requests.size == 1) SpeechChunk(emptyList(), endOfBook = false, navigationFailed = true)
                else SpeechChunk(listOf(SpeechSentence("0:0", "Restored sentence.", resumeCfi = "end")), endOfBook = false)
            }
            override suspend fun nextSpeechChunk(): SpeechChunk {
                nextCalls++
                return SpeechChunk(emptyList(), endOfBook = true)
            }
        }
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
        player.start(1f, 1f, "", fromCfi = "saved", furthestCfi = "furthest")
        assertTrue(player.state.value.navigationFailed)
        assertEquals(0, output.cues)
        player.play()
        assertEquals(listOf<Pair<String?, String?>>("saved" to "furthest", "saved" to "furthest"), requests)
        assertEquals(0, nextCalls)
        assertEquals(listOf("Restored sentence."), output.spoken)
    }

    @Test
    fun furthestRestartReplacesAnActivePausedSessionAndSelectsItsLocator() {
        val output = FakeOutput()
        val requests = mutableListOf<Pair<String?, String?>>()
        val base = FakeEngine(emptyList())
        val engine = object : BookEngine by base {
            override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?): SpeechChunk {
                requests += fromCfi to furthestCfi
                return SpeechChunk(
                    listOf(SpeechSentence("0:0", "Restored sentence.")),
                    endOfBook = false,
                )
            }
        }
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
        val current = "epubcfi(/6/2!/4/2:8)"
        val furthest = "epubcfi(/6/4!/4/2:12)"
        player.start(1f, 1f, "", fromCfi = current, furthestCfi = furthest)
        player.pause()

        player.start(
            1f, 1f, "",
            fromCfi = furthest,
            furthestCfi = furthest,
            restartActiveSession = true,
        )

        assertEquals(listOf<Pair<String?, String?>>(current to furthest, furthest to furthest), requests)
        assertTrue(player.state.value.active)
    }

    @Test
    fun furthestRestartReplacesAnActiveWaitingSessionAndSelectsItsLocator() {
        val output = FakeOutput()
        val requests = mutableListOf<Pair<String?, String?>>()
        val base = FakeEngine(emptyList())
        val engine = object : BookEngine by base {
            override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?): SpeechChunk {
                requests += fromCfi to furthestCfi
                return SpeechChunk(
                    listOf(SpeechSentence("0:0", "Restored sentence.")),
                    endOfBook = false,
                )
            }
        }
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
        val current = "epubcfi(/6/2!/4/2:8)"
        val furthest = "epubcfi(/6/4!/4/2:12)"
        val sentenceSegment = NarrationSegmentConfig(NarrationSegmentMode.SENTENCES, sentenceCount = 1)
        player.start(1f, 1f, "", fromCfi = current, furthestCfi = furthest, segment = sentenceSegment)
        output.sendRawDone(output.rawQueued.single())
        assertTrue(player.state.value.awaitingContinuation)

        player.start(
            1f, 1f, "",
            fromCfi = furthest,
            furthestCfi = furthest,
            restartActiveSession = true,
            segment = sentenceSegment,
        )

        assertEquals(listOf<Pair<String?, String?>>(current to furthest, furthest to furthest), requests)
        assertFalse(player.state.value.awaitingContinuation)
        assertTrue(player.state.value.active)
    }

    @Test
    fun sessionManagerAllowsAnExplicitFurthestRestartWhilePaused() {
        val output = FakeOutput()
        val requests = mutableListOf<Pair<String?, String?>>()
        val base = FakeEngine(emptyList())
        val engine = object : BookEngine by base {
            override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?): SpeechChunk {
                requests += fromCfi to furthestCfi
                return SpeechChunk(listOf(SpeechSentence("0:0", "Restored sentence.")), endOfBook = false)
            }
        }
        val manager = NarrationSessionManager(scope, { output }, { PlaybackFocus.Unmanaged }, {}, {})
        val session = manager.attach({ engine }, {}, { _, _ -> }, bookId = 99L)
        val current = "epubcfi(/6/2!/4/2:8)"
        val furthest = "epubcfi(/6/4!/4/2:12)"
        session.start(1f, 1f, "", fromCfi = current, furthestCfi = furthest)
        session.pause()

        session.start(
            1f, 1f, "",
            fromCfi = furthest,
            furthestCfi = furthest,
            restartActiveSession = true,
        )

        assertEquals(listOf<Pair<String?, String?>>(current to furthest, furthest to furthest), requests)
        session.release()
    }

    @Test
    fun furthestRestartPreservesTheSleepTimerDeadline() = runTest {
        val output = FakeOutput()
        val base = FakeEngine(emptyList())
        val engine = object : BookEngine by base {
            override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?) =
                SpeechChunk(listOf(SpeechSentence("0:0", "Restored sentence.")), endOfBook = false)
        }
        val player = ReadAloudPlayer(
            output, backgroundScope, { engine }, {}, PlaybackFocus.Unmanaged,
            nowMillis = { testScheduler.currentTime },
        )
        val furthest = "epubcfi(/6/4!/4/2:12)"
        player.start(1f, 1f, "", fromCfi = "epubcfi(/6/2!/4/2:8)", furthestCfi = furthest)
        runCurrent()
        player.cycleSleepTimer()
        runCurrent()
        advanceTimeBy(5 * 60_000L)

        player.start(
            1f, 1f, "",
            fromCfi = furthest,
            furthestCfi = furthest,
            restartActiveSession = true,
        )
        runCurrent()
        assertEquals(15, player.state.value.sleepTimerMinutes)

        advanceTimeBy(10 * 60_000L - 1)
        runCurrent()
        assertTrue(player.state.value.playWhenReady)
        advanceTimeBy(1)
        runCurrent()
        assertFalse(player.state.value.playWhenReady)
        assertEquals(0, player.state.value.sleepTimerMinutes)
    }

    @Test
    fun ordinaryStopCancelsSleepTimerBeforeNextSession() = runTest {
        val output = FakeOutput()
        val base = FakeEngine(emptyList())
        val engine = object : BookEngine by base {
            override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?) =
                SpeechChunk(listOf(SpeechSentence("0:0", "Sentence.")), endOfBook = false)
        }
        val player = ReadAloudPlayer(output, backgroundScope, { engine }, {}, PlaybackFocus.Unmanaged)
        player.start(1f, 1f, "")
        runCurrent()
        player.cycleSleepTimer()
        runCurrent()
        player.stop()
        player.start(1f, 1f, "")
        runCurrent()

        advanceTimeBy(15 * 60_000L)
        runCurrent()

        assertTrue(player.state.value.active)
        assertTrue(player.state.value.playWhenReady)
        assertEquals(0, player.state.value.sleepTimerMinutes)
    }

    @Test
    fun failedReplayNavigationRetriesTheSameSegmentStart() {
        val output = FakeOutput()
        val requests = mutableListOf<String?>()
        val base = FakeEngine(emptyList())
        val engine = object : BookEngine by base {
            override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?): SpeechChunk {
                requests += fromCfi
                return if (requests.size == 2) SpeechChunk(emptyList(), endOfBook = false, navigationFailed = true)
                else SpeechChunk(listOf(SpeechSentence(
                    "0:0", "Cross page sentence.", startCfi = "start", resumeCfi = "end",
                )), endOfBook = false)
            }
        }
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
        player.start(1f, 1f, "", segment = NarrationSegmentConfig())
        output.sendRawDone(output.rawQueued.last())
        player.repeatSegment()
        assertTrue(player.state.value.navigationFailed)
        player.play()
        assertEquals(listOf(null, "start", "start"), requests)
        assertEquals(listOf("Cross page sentence.", "Cross page sentence."), output.spoken)
    }

    @Test
    fun multipleParagraphCountsCrossPageChunksWithoutTreatingPagesAsBoundaries() {
        val output = FakeOutput()
        val engine = SegmentEngine(
            listOf(
                listOf("One.", "Cross page sentence."),
                listOf("Third.", "New paragraph without punctuation"),
                listOf("Continued paragraph.", "Another paragraph."),
            ),
            paragraphStarts = setOf("1:1", "2:1"),
        )
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
        player.start(1f, 1f, "", segment = NarrationSegmentConfig(NarrationSegmentMode.PARAGRAPHS, paragraphCount = 2))
        repeat(5) { output.sendRawDone(output.rawQueued.last()) }
        assertEquals(listOf("One.", "Cross page sentence.", "Third.", "New paragraph without punctuation",
            "Continued paragraph."), output.spoken)
        assertTrue(player.state.value.awaitingContinuation)
        player.nextSegment()
        assertEquals("Another paragraph.", output.spoken.last())
    }

    @Test
    fun paragraphStopsBeforeExplicitPageTopBoundary() {
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("First."), listOf("New paragraph.")), paragraphStarts = setOf("1:0"))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
        player.start(1f, 1f, "", segment = NarrationSegmentConfig(NarrationSegmentMode.PARAGRAPH))
        output.sendRawDone(output.rawQueued.last())
        assertTrue(player.state.value.awaitingContinuation)
        assertEquals(listOf("First."), output.spoken)
        player.nextSegment()
        assertEquals("New paragraph.", output.spoken.last())
    }

    @Test
    fun paragraphContinuesIntoNonemptyFinalChunkBeforeStopping() {
        val output = FakeOutput()
        val base = SegmentEngine(listOf(listOf("First.")))
        val engine = object : BookEngine by base {
            override suspend fun nextSpeechChunk() = SpeechChunk(
                listOf(SpeechSentence("1:0", "Continuation.")), endOfBook = true,
            )
        }
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
        player.start(1f, 1f, "", segment = NarrationSegmentConfig(NarrationSegmentMode.PARAGRAPH))

        output.sendRawDone(output.rawQueued.last())
        assertEquals(listOf("First.", "Continuation."), output.spoken)
        assertFalse(player.state.value.awaitingContinuation)
        output.sendRawDone(output.rawQueued.last())
        assertTrue(player.state.value.awaitingContinuation)
    }

    @Test
    fun chapterSegmentWaitsBeforeSpeakingTheFollowingChapter() {
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("One.", "Two."), listOf("Three.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
        player.start(1f, 1f, "", segment = NarrationSegmentConfig(NarrationSegmentMode.CHAPTER))
        repeat(2) { output.sendRawDone(output.rawQueued.last()) }
        assertTrue(player.state.value.awaitingContinuation)
        assertEquals(listOf("One.", "Two."), output.spoken)
        player.nextSegment()
        assertEquals("Three.", output.spoken.last())
    }

    @Test
    fun chapterSegmentContinuesAcrossSectionsInTheSameChapter() {
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("Page one."), listOf("Page two."), listOf("Next chapter.")),
            chapterKeys = mapOf("0:0" to "a", "1:0" to "a", "2:0" to "b"))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
        player.start(1f, 1f, "", segment = NarrationSegmentConfig(NarrationSegmentMode.CHAPTER))

        output.sendRawDone(output.rawQueued.last())
        assertEquals(listOf("Page one.", "Page two."), output.spoken)
        output.sendRawDone(output.rawQueued.last())
        assertTrue(player.state.value.awaitingContinuation)
        assertEquals(listOf("Page one.", "Page two."), output.spoken)
        player.nextSegment()
        assertEquals("Next chapter.", output.spoken.last())
    }

    @Test
    fun chapterSegmentStopsAtAChapterChangeInsideASection() {
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("First chapter.", "Second chapter.")),
            chapterKeys = mapOf("0:0" to "a", "0:1" to "b"))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
        player.start(1f, 1f, "", segment = NarrationSegmentConfig(NarrationSegmentMode.CHAPTER))

        output.sendRawDone(output.rawQueued.last())
        assertTrue(player.state.value.awaitingContinuation)
        assertEquals(listOf("First chapter."), output.spoken)
        player.nextSegment()
        assertEquals("Second chapter.", output.spoken.last())
    }

    @Test
    fun shortFinalGroupFinishesOnceEvenWhenTheBookEndsBeforeTheTarget() {
        for (mode in listOf(NarrationSegmentMode.SENTENCES, NarrationSegmentMode.DURATION, NarrationSegmentMode.PARAGRAPHS)) {
            val output = FakeOutput()
            val engine = SegmentEngine(listOf(listOf("Last sentence.")))
            val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
            player.start(1f, 1f, "", segment = NarrationSegmentConfig(mode, sentenceCount = 3,
                paragraphCount = 3, durationSeconds = 120))
            output.sendRawDone(output.rawQueued.last())
            assertTrue(player.state.value.awaitingContinuation, mode.name)
            assertEquals(1, output.cues)
            player.nextSegment()
            assertFalse(player.state.value.active)
            assertEquals(1, output.cues)
        }
    }

    @Test
    fun finalChapterWaitsAtEndOfBook() {
        val output = FakeOutput()
        val player = ReadAloudPlayer(output, scope,
            { SegmentEngine(listOf(listOf("Last sentence."))) }, {}, PlaybackFocus.Unmanaged)
        player.start(1f, 1f, "", segment = NarrationSegmentConfig(NarrationSegmentMode.CHAPTER))

        output.sendRawDone(output.rawQueued.last())
        assertTrue(player.state.value.awaitingContinuation)
        assertEquals(1, output.cues)
        player.nextSegment()
        assertFalse(player.state.value.active)
    }

    @Test
    fun pausingDuringChapterLoadDoesNotPlayTheCompletionCue() {
        val output = FakeOutput()
        val base = SegmentEngine(listOf(listOf("First.")))
        val next = CompletableDeferred<SpeechChunk>()
        val engine = object : BookEngine by base {
            override suspend fun nextSpeechChunk(): SpeechChunk = next.await()
        }
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
        player.start(1f, 1f, "", segment = NarrationSegmentConfig(NarrationSegmentMode.CHAPTER))

        output.sendRawDone(output.rawQueued.last())
        player.pause()
        next.complete(SpeechChunk(listOf(SpeechSentence("1:0", "Next.", chapterKey = "chapter:1")), endOfBook = false))
        assertFalse(player.state.value.awaitingContinuation)
        assertEquals(0, output.cues)
        assertEquals(listOf("First."), output.spoken)
        player.play()
        assertTrue(player.state.value.awaitingContinuation)
        assertEquals(1, output.cues)
        player.nextSegment()
        assertEquals("Next.", output.spoken.last())
    }

    @Test
    fun splitLongSentenceWaitsOnlyAfterItsFinalPart() {
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("word ".repeat(700) + "end.", "Next.")))
        val checkpoints = mutableListOf<String>()
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged,
            onSentenceCompleted = { checkpoints += it.resumeCfi.orEmpty() })
        player.start(1f, 1f, "", segment = NarrationSegmentConfig())
        output.sendRawDone(output.rawQueued.last())
        assertTrue(checkpoints.isEmpty())
        assertEquals(0, output.cues)
        assertFalse(player.state.value.awaitingContinuation)
        output.sendRawDone(output.rawQueued.last())
        assertEquals(listOf("end:0:0"), checkpoints)
        assertEquals(1, output.cues)
        assertTrue(player.state.value.awaitingContinuation)
        assertFalse(output.spoken.contains("Next."))
    }

    @Test
    fun completionCueCanBeDisabledAndContinuousModeNeverWaits() {
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("One.", "Two.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
        player.start(1f, 1f, "", segment = NarrationSegmentConfig(completionSound = false))
        output.sendRawDone(output.rawQueued.first())
        assertTrue(player.state.value.awaitingContinuation)
        assertEquals(0, output.cues)
        player.stop()
        player.start(1f, 1f, "", segment = NarrationSegmentConfig(NarrationSegmentMode.CONTINUOUS))
        assertEquals(2, output.rawQueued.size)
        output.sendRawDone(output.rawQueued.first())
        assertFalse(player.state.value.awaitingContinuation)
        assertEquals(0, output.cues)
    }

    @Test
    fun durationExcludesManualPauseAndStopsAtASentenceBoundary() {
        var now = 0L
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("One.", "Two.", "Three.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged, nowMillis = { now })
        player.start(1f, 1f, "", segment = NarrationSegmentConfig(NarrationSegmentMode.DURATION, durationSeconds = 10))
        output.sendRawStart(output.rawQueued.last())
        now = 4_000
        output.sendRawDone(output.rawQueued.last())
        player.pause()
        now = 24_000
        player.play()
        output.sendRawStart(output.rawQueued.last())
        now = 29_000
        output.sendRawDone(output.rawQueued.last())
        assertFalse(player.state.value.awaitingContinuation)
        now = 31_000
        output.sendRawDone(output.rawQueued.last())
        assertTrue(player.state.value.awaitingContinuation)
    }

    @Test
    fun replayUsesOriginalDurationBoundaryAfterSpeedChangeAcrossSections() {
        var now = 0L
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("First."), listOf("Second."), listOf("Third.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged, nowMillis = { now })
        player.start(1f, 1f, "", segment = NarrationSegmentConfig(NarrationSegmentMode.DURATION, durationSeconds = 3))

        output.sendRawStart(output.rawQueued.last())
        now = 2_000
        output.sendRawDone(output.rawQueued.last())
        output.sendRawStart(output.rawQueued.last())
        now = 4_000
        output.sendRawDone(output.rawQueued.last())

        assertTrue(player.state.value.awaitingContinuation)
        assertEquals("Second.", output.spoken.last())
        player.setRate(2f)
        player.repeatSegment()
        output.sendRawStart(output.rawQueued.last())
        now = 5_000
        output.sendRawDone(output.rawQueued.last())
        assertFalse(player.state.value.awaitingContinuation)
        assertEquals("Second.", output.spoken.last())

        output.sendRawStart(output.rawQueued.last())
        now = 6_000
        output.sendRawDone(output.rawQueued.last())

        assertTrue(player.state.value.awaitingContinuation)
        assertFalse(output.spoken.contains("Third."))
        assertEquals(2, output.cues)

        player.nextSegment()
        output.sendRawStart(output.rawQueued.last())
        now = 10_000
        output.sendRawDone(output.rawQueued.last())
        assertTrue(player.state.value.awaitingContinuation)
        player.setRate(0.5f)
        player.previousSegment()
        output.sendRawStart(output.rawQueued.last())
        now = 11_000
        output.sendRawDone(output.rawQueued.last())
        output.sendRawStart(output.rawQueued.last())
        now = 12_000
        output.sendRawDone(output.rawQueued.last())

        assertTrue(player.state.value.awaitingContinuation)
        assertEquals(listOf("First.", "Second."), output.spoken.takeLast(2))
        assertEquals(4, output.cues)
    }

    @Test
    fun navigationFailurePreservesProgressAndPlayRetriesWithoutFalseCompletionCue() {
        val output = FakeOutput()
        val completed = mutableListOf<String>()
        var nextCalls = 0
        val base = FakeEngine(emptyList())
        val engine = object : BookEngine by base {
            override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?) = SpeechChunk(
                listOf(SpeechSentence("0:0", "First.", resumeCfi = "cfi:1")),
                endOfBook = false,
            )

            override suspend fun nextSpeechChunk(): SpeechChunk {
                nextCalls++
                return if (nextCalls == 1) {
                    SpeechChunk(emptyList(), endOfBook = false, navigationFailed = true)
                } else {
                    SpeechChunk(listOf(SpeechSentence("1:0", "Next.", resumeCfi = "cfi:2")), endOfBook = false)
                }
            }
        }
        val player = ReadAloudPlayer(
            output, scope, { engine }, {}, PlaybackFocus.Unmanaged,
            onSentenceCompleted = { completed += it.resumeCfi.orEmpty() },
        )
        player.start(1f, 1f, "", segment = NarrationSegmentConfig(NarrationSegmentMode.CONTINUOUS))
        output.sendRawDone(output.rawQueued.last())

        assertTrue(player.state.value.navigationFailed)
        assertTrue(player.state.value.active)
        assertFalse(player.state.value.playing)
        assertEquals(listOf("cfi:1"), completed)
        assertEquals(0, output.cues)

        player.play()

        assertFalse(player.state.value.navigationFailed)
        assertTrue(player.state.value.playing)
        assertEquals(2, nextCalls)
        assertEquals("Next.", output.spoken.last())
        assertEquals(0, output.cues)
    }

    @Test
    fun repeatingAfterNavigationFailureClearsRetryBeforeFollowingTheNextSegment() {
        var now = 0L
        val output = FakeOutput()
        var nextCalls = 0
        val base = SegmentEngine(
            listOf(listOf("First."), listOf("Next chapter.")),
            chapterKeys = mapOf("0:0" to "first", "1:0" to "next"),
        )
        val engine = object : BookEngine by base {
            override suspend fun nextSpeechChunk(): SpeechChunk {
                nextCalls++
                return when (nextCalls) {
                    1 -> SpeechChunk(emptyList(), endOfBook = false, navigationFailed = true)
                    else -> SpeechChunk(
                        listOf(SpeechSentence(
                            "1:0", "Next chapter.", startCfi = "start:1:0",
                            resumeCfi = "end:1:0", chapterKey = "next",
                        )),
                        endOfBook = false,
                    )
                }
            }
        }
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged, nowMillis = { now })
        player.start(1f, 1f, "", segment = NarrationSegmentConfig(NarrationSegmentMode.CHAPTER))
        output.sendRawDone(output.rawQueued.last())
        assertTrue(player.state.value.navigationFailed)

        player.repeatSegment()

        assertFalse(player.state.value.navigationFailed)
        output.sendRawDone(output.rawQueued.last())
        assertTrue(player.state.value.awaitingContinuation)
        assertEquals(1, output.cues)
        now = 600
        player.play()

        assertTrue(player.state.value.playing)
        assertFalse(player.state.value.awaitingContinuation)
        assertEquals("Next chapter.", output.spoken.last())
        assertEquals(1, output.cues)
        assertEquals(2, nextCalls)
    }

    @Test
    fun previousAndRepeatRestoreSegmentStartsAcrossChapters() {
        var now = 0L
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("One."), listOf("Two.", "Three.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged, nowMillis = { now })
        player.start(1f, 1f, "", segment = NarrationSegmentConfig())
        output.sendRawDone(output.rawQueued.last())
        player.nextSegment()
        assertEquals("Two.", output.spoken.last())
        output.sendRawDone(output.rawQueued.last())
        now = 600
        player.previousSegment()
        assertEquals("One.", output.spoken.last())
        output.sendRawDone(output.rawQueued.last())
        now = 1_200
        player.repeatSegment()
        assertEquals("One.", output.spoken.last())
        output.sendRawDone(output.rawQueued.last())
        now = 1_800
        player.nextSegment()
        assertEquals("Two.", output.spoken.last())
    }

    @Test
    fun cancelledOrFailedSpeechNeverProducesCompletionCue() {
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("One.", "Two.")))
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged)
        player.start(1f, 1f, "", segment = NarrationSegmentConfig())
        val id = output.rawQueued.last()
        player.pause()
        output.sendRawDone(id)
        assertEquals(0, output.cues)
        player.play()
        val current = output.rawQueued.last()
        output.listener!!.onFailed(current, speechPlaybackGeneration(current), 1)
        output.sendRawDone(current)
        assertTrue(player.state.value.speechFailed)
        assertEquals(0, output.cues)
        assertFalse(player.state.value.awaitingContinuation)
    }

    @Test
    fun continuationCannotOvertakePendingCheckpoint() {
        val output = FakeOutput()
        val engine = SegmentEngine(listOf(listOf("One.", "Two.")))
        val saved = CompletableDeferred<Unit>()
        val player = ReadAloudPlayer(output, scope, { engine }, {}, PlaybackFocus.Unmanaged,
            onSentenceCompleted = { saved.await() })
        player.start(1f, 1f, "", segment = NarrationSegmentConfig())
        output.sendRawDone(output.rawQueued.last())
        player.nextSegment()
        assertEquals(listOf("One."), output.spoken)
        assertEquals(0, output.cues)
        saved.complete(Unit)
        assertTrue(player.state.value.awaitingContinuation)
        assertEquals(1, output.cues)
        player.nextSegment()
        assertEquals(listOf("One.", "Two."), output.spoken)
    }

    private class SegmentEngine(
        private val chapters: List<List<String>>,
        private val paragraphStarts: Set<String> = emptySet(),
        private val chapterKeys: Map<String, String> = emptyMap(),
    ) : BookEngine by FakeEngine(emptyList()) {
        private var chapter = 0
        override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?): SpeechChunk {
            val parts = fromCfi?.split(':')
            chapter = parts?.getOrNull(1)?.toInt() ?: 0
            return chunk(chapter, parts?.getOrNull(2)?.toInt() ?: 0)
        }
        override suspend fun nextSpeechChunk(): SpeechChunk = chunk(++chapter, 0)
        override suspend fun inspectSpeechSection(cfi: String, beforeSection: Int?): SpeechChunk? {
            val index = beforeSection?.minus(1) ?: cfi.split(':').getOrNull(1)?.toIntOrNull() ?: return null
            if (index !in chapters.indices) return null
            return chunk(index, 0).copy(sectionIndex = index)
        }
        private fun chunk(chapter: Int, start: Int): SpeechChunk {
            val sentences = chapters.getOrNull(chapter) ?: return SpeechChunk(emptyList(), endOfBook = true)
            return SpeechChunk(sentences.mapIndexedNotNull { index, text ->
                if (index < start) null else SpeechSentence(
                    id = "$chapter:$index", text = text,
                    pauseBeforeMs = if ("$chapter:$index" in paragraphStarts) 250 else 0,
                    startCfi = "start:$chapter:$index", resumeCfi = "end:$chapter:$index",
                    progressOrder = chapter * 100L + index,
                    chapterKey = chapterKeys["$chapter:$index"] ?: "chapter:$chapter",
                )
            }, endOfBook = false)
        }
    }

    private class FakeFocus(private val granted: Boolean = true) : PlaybackFocus {
        private var onEvent: ((PlaybackFocusEvent) -> Unit)? = null
        var abandoned = 0

        override fun request(onEvent: (PlaybackFocusEvent) -> Unit): Boolean {
            this.onEvent = onEvent
            return granted
        }

        override fun abandon() {
            abandoned++
        }

        fun send(event: PlaybackFocusEvent) = onEvent!!.invoke(event)
    }

    internal class FakeOutput(private val available: Boolean = true, private val deferPreparation: Boolean = false) : SpeechOutput {
        private var actualListener: SpeechOutput.Listener? = null
        override var listener: SpeechOutput.Listener?
            get() = actualListener?.let { target ->
                object : SpeechOutput.Listener {
                    override fun onStarted(utteranceId: String, playbackGeneration: Long) =
                        target.onStarted(utteranceId, playbackGeneration)
                    override fun onCompleted(utteranceId: String, playbackGeneration: Long) =
                        target.onCompleted(utteranceId, playbackGeneration)
                    override fun onFailed(utteranceId: String, playbackGeneration: Long, errorCode: Int?) =
                        target.onFailed(utteranceId, playbackGeneration, errorCode)
                    override fun onCancelled(utteranceId: String, playbackGeneration: Long) =
                        target.onCancelled(utteranceId, playbackGeneration)
                    override fun onRangeStart(utteranceId: String, playbackGeneration: Long, start: Int, end: Int) =
                        target.onRangeStart(utteranceId, playbackGeneration, start, end)
                    override fun onStart(utteranceId: String) = target.onStart(runtimeId(utteranceId))
                    override fun onDone(utteranceId: String) = target.onDone(runtimeId(utteranceId))
                    override fun onError(utteranceId: String) = target.onError(runtimeId(utteranceId))
                    override fun onRangeStart(utteranceId: String, start: Int, end: Int) =
                        target.onRangeStart(runtimeId(utteranceId), start, end)
                }
            }
            set(value) { actualListener = value }
        override val voices: StateFlow<List<SpeechVoiceOption>> = MutableStateFlow(emptyList())
        override val engines: StateFlow<List<SpeechEngineOption>> = MutableStateFlow(emptyList())
        var engineName: String? = null

        /** What the engine has queued since the last flush. */
        val rawQueued = mutableListOf<String>()
        val queued: List<String> get() = rawQueued.map { it.substringAfter('|') }
        val rates = mutableListOf<Float>()
        val pitches = mutableListOf<Float>()
        val voiceNames = mutableListOf<String?>()
        private val preparations = mutableListOf<(Boolean) -> Unit>()

        override fun prepare(onReady: (Boolean) -> Unit) {
            if (deferPreparation) preparations += onReady else onReady(available)
        }

        fun completePreparation(index: Int) { preparations.removeAt(index)(available) }

        fun sendRawStart(id: String) { actualListener!!.onStart(id) }

        fun sendRawDone(id: String) { actualListener!!.onDone(id) }

        override fun speak(utteranceId: String, text: String, flush: Boolean) {
            if (flush) rawQueued.clear()
            rawQueued += utteranceId
            spoken += text
        }

        override fun silence(utteranceId: String, durationMs: Long, flush: Boolean) {
            silences += utteranceId to durationMs
        }

        val silences = mutableListOf<Pair<String, Long>>()
        val spoken = mutableListOf<String>()
        var cues = 0
        override fun playCompletionCue() { cues++ }

        private fun runtimeId(sourceId: String): String =
            rawQueued.lastOrNull { it.substringAfter('|') == sourceId } ?: sourceId

        override fun setRate(rate: Float) {
            rates += rate
        }

        override fun setPitch(pitch: Float) {
            pitches += pitch
        }

        override fun setVoice(name: String?) {
            voiceNames += name
        }

        override fun setEngine(name: String?): Boolean {
            val next = name?.takeIf { it.isNotBlank() }
            if (next == engineName) return false
            engineName = next
            return true
        }

        val recordings = mutableListOf<List<RecordedItem>>()
        override fun playRecording(items: List<RecordedItem>) { recordings += items }

        override fun stop() = Unit

        override fun shutdown() = Unit
    }

    internal companion object {
        fun notificationTestEngine(): BookEngine = FakeEngine(listOf(listOf("First.", "Second.")))
    }

    private class FakeEngine(private val chapters: List<List<String>>) : BookEngine {
        var pauses: Map<String, Long> = emptyMap()
        private var chapter = 0
        val marked = mutableListOf<MarkedSpeech>()
        var startedFrom: String? = null
        var stopped = false
        var nextDeferred: CompletableDeferred<SpeechChunk>? = null
        var nextCalls = 0

        override suspend fun startSpeech(fromCfi: String?, furthestCfi: String?): SpeechChunk {
            startedFrom = fromCfi
            return chunk(0)
        }

        override suspend fun nextSpeechChunk(): SpeechChunk {
            nextCalls++
            return nextDeferred?.await() ?: chunk(++chapter)
        }

        override suspend fun markSpeech(id: String, start: Int, end: Int) {
            marked += MarkedSpeech(id, start, end)
        }

        override suspend fun stopSpeech() {
            stopped = true
        }

        private fun chunk(index: Int): SpeechChunk =
            chapters.getOrNull(index)
                ?.let { sentences -> SpeechChunk(sentences.mapIndexed { n, text ->
                    val id = "$index:$n"
                    SpeechSentence(id, text, pauses[id] ?: 0)
                }, endOfBook = false) }
                ?: SpeechChunk(emptyList(), endOfBook = true)

        override suspend fun open(source: BookSource, resumeLocator: Locator?): Result<OpenBook> =
            Result.failure(UnsupportedOperationException())

        override val location: StateFlow<Locator?> = MutableStateFlow(null)

        override suspend fun goTo(target: NavTarget) = Unit

        override suspend fun applyStyle(style: BookStyle, theme: ReadTheme) = Unit

        override suspend fun renderAnnotations(annotations: List<ReaderAnnotation>) = Unit

        override suspend fun clearSelection() = Unit

        override suspend fun search(query: String) = Unit

        override suspend fun clearSearch() = Unit

        override suspend fun chapterWordCounts(minLength: Int): Map<String, Int> = emptyMap()

        override suspend fun mergeRanges(cfi: String, others: List<String>): MergedRange? = null

        override fun events(): Flow<EngineEvent> = emptyFlow()

        override fun close() = Unit
    }

    private data class MarkedSpeech(val id: String, val start: Int, val end: Int)
}
