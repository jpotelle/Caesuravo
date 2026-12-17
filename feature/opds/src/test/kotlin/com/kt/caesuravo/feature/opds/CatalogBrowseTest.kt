package com.kt.caesuravo.feature.opds

import com.kt.caesuravo.core.common.LibraryBook
import com.kt.caesuravo.core.common.LibraryIndex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CatalogBrowseTest {
    private fun entry(title: String, vararg formats: OpdsFormat) = OpdsEntry(
        title, title, "Mary Shelley", null, null, null, null,
        if (formats.isEmpty()) "folder" else null,
        formats.map { OpdsAcquisition("book", it, null) },
    )

    @Test
    fun filtersKeepNavigationAndMultiFormatBooks() {
        val folder = entry("Browse")
        val owned = entry("Frankenstein", OpdsFormat.EPUB)
        val pdf = entry("Mathilda", OpdsFormat.PDF)
        val both = entry("The Last Man", OpdsFormat.PDF, OpdsFormat.EPUB)
        val entries = listOf(folder, owned, pdf, both)
        val index = LibraryIndex(listOf(LibraryBook(1, "Frankenstein", "Shelley, Mary")))
        assertEquals(entries, entries.filterCatalog(index, false, false))
        assertEquals(listOf(folder, owned, both), entries.filterCatalog(index, true, false))
        assertEquals(listOf(folder, pdf, both), entries.filterCatalog(index, false, true))
        assertEquals(listOf(folder, both), entries.filterCatalog(index, true, true))
    }

    @Test
    fun retryAppendsWithoutDuplicatesAndStopsAtACyclicNextLink() {
        val a = entry("A")
        val b = entry("B")
        val failed = OpdsLevel("first", "Books", listOf(a), "second", moreFailed = true)
        val retried = failed.append("second", OpdsFeed("", listOf(a, b, b), "third", null))
        assertEquals(listOf(a, b), retried.entries)
        assertEquals(false, retried.moreFailed)
        assertEquals("third", retried.nextUrl)
        for (url in listOf("first", "second", "third")) {
            assertNull(retried.append("third", OpdsFeed("", emptyList(), url, null)).nextUrl)
        }
    }
}
