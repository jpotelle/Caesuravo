package com.kt.caesuravo.feature.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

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
}
