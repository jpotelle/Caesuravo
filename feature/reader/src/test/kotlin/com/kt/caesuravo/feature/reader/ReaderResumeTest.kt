package com.kt.caesuravo.feature.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import com.kt.caesuravo.reader.api.Locator

class ReaderResumeTest {
    @Test
    fun narrationAndInitialRelocationsDoNotOverwriteVisualProgress() {
        val locator = Locator(cfi = "position", href = null, progression = 0.4f, chapterTitle = null)
        assertFalse(shouldPersistVisualPosition(locator.copy(preserveVisualPosition = true)))
        assertTrue(shouldPersistVisualPosition(locator))
    }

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
