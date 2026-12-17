package com.kt.caesuravo.feature.library

import com.kt.caesuravo.core.database.model.Book
import com.kt.caesuravo.core.database.model.BookFileAvailability
import com.kt.caesuravo.core.database.model.BookFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class LibrarySelectionTest {
    @Test
    fun presentationChangesReuseSelectionButQuerySortAndProgressRemainLive() {
        val selector = LibrarySelection()
        val books = listOf(book(1, "Zebra"), book(2, "Apple"), book(3, "Physical", BookFormat.PHYSICAL))
        val controls = LibraryControls(sort = LibrarySort.TITLE, sortDirection = LibrarySortDirection.ASCENDING)
        val first = selector.select(books, controls, .95f)
        assertEquals(listOf(2L, 1L), first.map { it.id })
        assertSame(first, selector.select(books, controls.copy(viewMode = LibraryViewMode.LIST, groupBy = LibraryGroupBy.AUTHOR), .95f))
        assertEquals(listOf(1L), selector.select(books, controls.copy(query = "zebra"), .95f).map { it.id })
        assertEquals(listOf(1L, 2L), selector.select(books, controls.copy(sortDirection = LibrarySortDirection.DESCENDING), .95f).map { it.id })
        val updated = books.map { if (it.id == 1L) it.copy(readingPercent = .96f, totalReadingSeconds = 600) else it }
        assertEquals(listOf(1L), selector.select(updated, controls.copy(filter = LibraryFilter.FINISHED), .95f).map { it.id })
        assertEquals(emptyList(), selector.select(updated, controls.copy(filter = LibraryFilter.FINISHED), .99f))
    }

    @Test
    fun listeningHistoryIsSearchableAndAlwaysPutsUnplayedBooksLast() {
        val selector = LibrarySelection()
        val books = listOf(book(1, "Oak"), book(2, "Ash"), book(3, "Beech"), book(4, "Disc", BookFormat.AUDIOBOOK))
        val recent = LibraryControls(sort = LibrarySort.LAST_LISTENED)
        val listened = recent.copy(filter = LibraryFilter.LISTENED)
        fun ids(controls: LibraryControls, history: List<Long> = listOf(4L, 2L, 1L)) =
            selector.select(books, controls, .98f, history).map { it.id }
        assertEquals(listOf(2L, 1L, 3L), ids(recent))
        assertEquals(listOf(1L, 2L, 3L), ids(recent.copy(sortDirection = LibrarySortDirection.ASCENDING)))
        assertEquals(listOf(2L, 1L), ids(listened))
        assertEquals(listOf(1L), ids(listened.copy(query = "oak")))
        assertEquals(listOf(1L, 2L), ids(listened, listOf(1L, 2L)))
        assertEquals(emptyList(), ids(listened, emptyList()))
    }

    private fun book(id: Long, title: String, format: BookFormat = BookFormat.EPUB) = Book(
        id = id, syncId = "$id", title = title, author = null, series = null, seriesNumber = null,
        description = null, coverPath = null, filePath = "", fileAvailability = BookFileAvailability.LOCAL,
        format = format, fileHash = "$id", readingPercent = 0f, rating = 0f, createdAt = id, updatedAt = id,
        lastReadAt = null, lastLocator = null,
    )
}
