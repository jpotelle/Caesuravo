package com.kt.caesuravo.feature.reader

import kotlin.test.Test
import kotlin.test.assertEquals

class ReaderResumeTest {
    @Test
    fun narrationMostRecentActivityWinsBookReopen() {
        val result = readerResumeLocator(
            explicitTarget = null,
            fromStart = false,
            visualLocator = "visual:cfi",
            visualActivitySequence = 1L,
            narrationLocator = "narration:cfi",
            narrationActivitySequence = 2L,
        )

        assertEquals("narration:cfi", result)
    }

    @Test
    fun visualReadingWinsWhenItIsMostRecent() {
        val result = readerResumeLocator(
            explicitTarget = null,
            fromStart = false,
            visualLocator = "visual:cfi",
            visualActivitySequence = 3L,
            narrationLocator = "narration:cfi",
            narrationActivitySequence = 2L,
        )

        assertEquals("visual:cfi", result)
    }

    @Test
    fun explicitAndStartTargetsDoNotUseNarrationResume() {
        assertEquals(
            "explicit:cfi",
            readerResumeLocator(
                explicitTarget = "explicit:cfi",
                fromStart = false,
                visualLocator = "visual:cfi",
                visualActivitySequence = 1L,
                narrationLocator = "narration:cfi",
                narrationActivitySequence = 2L,
            ),
        )
        assertEquals(
            "visual:cfi",
            readerResumeLocator(
                explicitTarget = null,
                fromStart = true,
                visualLocator = "visual:cfi",
                visualActivitySequence = 1L,
                narrationLocator = "narration:cfi",
                narrationActivitySequence = 2L,
            ),
        )
    }
}
