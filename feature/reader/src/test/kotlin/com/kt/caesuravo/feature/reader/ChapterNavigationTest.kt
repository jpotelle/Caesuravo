package com.kt.caesuravo.feature.reader

import com.kt.caesuravo.reader.api.TocEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class ChapterNavigationTest {
    private val toc = listOf(
        TocEntry("Part", "one", listOf(
            TocEntry("Start", "one"),
            TocEntry("Middle", "one#middle"),
            TocEntry("Heading", ""),
        )),
        TocEntry("Start", "one"),
        TocEntry("End", "two"),
    ).flattenToc()

    @Test
    fun nestedAnchorsAndDuplicateLinksFollowReadingOrder() {
        assertEquals(ChapterJumps(0, null, "one#middle"), toc.chapterJumps("one"))
        assertEquals(ChapterJumps(2, "one", "two"), toc.chapterJumps("one#middle"))
        assertEquals(ChapterJumps(5, "one#middle", null), toc.chapterJumps("two"))
    }

    @Test
    fun unknownPositionDoesNotGuessBasedOnPageNumbers() {
        for (link in listOf(null, "", "one#other")) assertEquals(ChapterJumps(-1), toc.chapterJumps(link))
    }

    @Test
    fun returnPositionsAreBoundedAndScopedToAnOpenBook() {
        val book = ReaderUiState.Loaded("Book", toc = emptyList(), currentLocator = null)
        val jumped = (1..25).fold(book) { state, i -> state.rememberJump(i.toString()) }
        assertSame(jumped, jumped.rememberJump("25"))
        assertSame(jumped, jumped.rememberJump(""))
        assertSame(jumped, jumped.rememberJump(null))
        assertEquals((6..25).map { it.toString() }, jumped.returnPositions)
        assertEquals(emptyList(), book.returnPositions)
    }
}
