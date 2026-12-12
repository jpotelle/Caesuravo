package com.kt.caesuravo.feature.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class NarrationStartTest {
    @Test
    fun ordinaryReadAloudKeepsTheSavedCurrentSentence() {
        assertEquals(
            "chapter-one-current",
            narrationStartCfi(
                selectionCfi = null,
                fromVisiblePage = false,
                fromFurthest = false,
                savedNarrationCfi = "chapter-one-current",
                furthestCfi = "chapter-two-furthest",
            ),
        )
    }

    @Test
    fun resumeFromFurthestSelectsTheFurthestSentence() {
        assertEquals(
            "chapter-two-furthest",
            narrationStartCfi(
                selectionCfi = null,
                fromVisiblePage = false,
                fromFurthest = true,
                savedNarrationCfi = "chapter-one-current",
                furthestCfi = "chapter-two-furthest",
            ),
        )
    }

    @Test
    fun resumeFromFurthestWithoutCheckpointDoesNotSelectAStart() {
        assertNull(
            narrationStartCfi(
                selectionCfi = null,
                fromVisiblePage = false,
                fromFurthest = true,
                savedNarrationCfi = "chapter-one-current",
                furthestCfi = null,
            ),
        )
    }

    @Test
    fun furthestStartReadsTheLocatorAfterAPendingCheckpointWrite() = runTest {
        val manager = NarrationSessionManager(
            backgroundScope,
            { error("Output is not used by this test") },
            { PlaybackFocus.Unmanaged },
            {},
            {},
        )
        val writeStarted = CompletableDeferred<Unit>()
        val finishWrite = CompletableDeferred<Unit>()
        var savedFurthest = "chapter-two-before-write"
        val pendingWrite = async {
            manager.withCheckpoint {
                writeStarted.complete(Unit)
                finishWrite.await()
                savedFurthest = "chapter-three-after-write"
            }
        }
        writeStarted.await()

        val startRequest = async {
            manager.withCheckpoint {
                narrationStartCfi(
                    selectionCfi = null,
                    fromVisiblePage = false,
                    fromFurthest = true,
                    savedNarrationCfi = "chapter-one-current",
                    furthestCfi = savedFurthest,
                )
            }
        }
        runCurrent()
        assertFalse(startRequest.isCompleted)

        finishWrite.complete(Unit)
        assertEquals("chapter-three-after-write", startRequest.await())
        pendingWrite.await()
    }
}
