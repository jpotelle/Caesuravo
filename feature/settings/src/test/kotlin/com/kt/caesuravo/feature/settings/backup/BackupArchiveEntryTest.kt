package com.kt.caesuravo.feature.settings.backup

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.Test
import kotlin.test.assertFailsWith

class BackupArchiveEntryTest {
    @Test
    fun backupAndRestoreShareLimitsEvenBeyondFourGiB() {
        val half = MaxRestoreTotalBytes / 2
        assertEquals(MaxRestoreTotalBytes, checkedBackupSize(half, half))
        assertFailsWith<IllegalStateException> { checkedBackupSize(half, half + 1) }
        assertFailsWith<IllegalStateException> { checkedBackupSize(half, Long.MAX_VALUE) }
        val preview = BackupInspection(BackupManifest("0.1.1", 3, 4, 0), 1, 0, 0, half,
            false, false, availableBytes = half - 1)
        assertFalse(preview.hasStagingSpace)
        assertTrue(preview.copy(availableBytes = half).hasStagingSpace)
    }

    @Test
    fun acceptsOrdinaryBackupPaths() {
        val seen = mutableSetOf<String>()
        validateEntryName("manifest.json", seen)
        validateEntryName("books/", seen)
        validateEntryName("books/example.epub", seen)
    }

    @Test
    fun rejectsPathsThatPreviewOrRestoreCannotSafelyUse() {
        listOf("", "/manifest.json", "books//book.epub", "books/../settings.json", "books/./book.epub", "books\\book.epub")
            .forEach { path ->
                assertFailsWith<IllegalStateException>(path) { validateEntryName(path, mutableSetOf()) }
            }
    }

    @Test
    fun rejectsDuplicateEntries() {
        val seen = mutableSetOf<String>()
        validateEntryName("manifest.json", seen)
        assertFailsWith<IllegalStateException> { validateEntryName("manifest.json", seen) }
        validateEntryName("books/", seen)
        assertFailsWith<IllegalStateException> { validateEntryName("books", seen) }
    }
}
