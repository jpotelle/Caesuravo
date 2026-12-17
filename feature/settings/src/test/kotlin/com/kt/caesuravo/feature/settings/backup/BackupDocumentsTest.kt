package com.kt.caesuravo.feature.settings.backup

import android.database.MatrixCursor
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupDocumentsTest {
    private val tree = DocumentsContract.buildTreeDocumentUri("test.provider", "share:books")
    private val columns = arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_DOCUMENT_ID, Document.COLUMN_MIME_TYPE)

    @Test
    fun listingUsesDocumentIdsAndSkipsDirectoriesAndIncompleteFiles() = runBlocking {
        MatrixCursor(columns + arrayOf(Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED)).use { rows ->
            rows.addRow(arrayOf<Any?>("folder.zip", "folder", Document.MIME_TYPE_DIR, null, null))
            rows.addRow(arrayOf<Any?>("old.zip.pending", "partial", "application/octet-stream", 3L, null))
            rows.addRow(arrayOf<Any?>("manual.ZIP", "share:books/A #1", "application/zip", 4000000000L, 2000000000000L))
            rows.addRow(arrayOf<Any?>("Caesuravo-auto-1790060400000.zip", "auto", "application/zip", null, null))
            val files = readBackupRows(tree, rows)
            assertEquals(listOf("manual.ZIP", "Caesuravo-auto-1790060400000.zip"), files.map { it.name })
            assertEquals("share:books/A #1", DocumentsContract.getDocumentId(files.first().uri))
            assertEquals(4000000000L, files.first().sizeBytes)
            assertEquals(1790060400000L, files.last().modifiedAt)
        }
    }

    @Test
    fun optionalMetadataCanBeMissing() = runBlocking {
        MatrixCursor(columns).use { rows ->
            rows.addRow(arrayOf<Any?>("manual.zip", "backup", "application/zip"))
            assertEquals(0L, readBackupRows(tree, rows).single().sizeBytes)
        }
    }

    @Test
    fun incompleteOrFailedListingsAreNotReportedAsEmpty() = runBlocking {
        MatrixCursor(columns).use { rows ->
            rows.extras = Bundle().apply { putBoolean(DocumentsContract.EXTRA_LOADING, true) }
            assertFails { readBackupRows(tree, rows) }
            rows.extras = Bundle().apply { putString(DocumentsContract.EXTRA_ERROR, "offline") }
            assertFails { readBackupRows(tree, rows) }
            Unit
        }
    }
}
