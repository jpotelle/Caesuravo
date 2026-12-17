package com.kt.caesuravo.feature.settings.backup

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.kt.caesuravo.core.resources.LocalizedException
import com.kt.caesuravo.core.resources.R
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** One provider query for the entire listing. DocumentFile getters can each visit the NAS again. */
internal suspend fun listBackupDocuments(resolver: ContentResolver, tree: Uri): List<BackupFolderFile> {
    val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
    val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
        Document.COLUMN_LAST_MODIFIED, Document.COLUMN_SIZE)
    return resolver.query(children, columns, null, null, null)?.use { readBackupRows(tree, it) }
        ?: throw LocalizedException(R.string.settings_error_could_not_read_backup_folder)
}

internal suspend fun readBackupRows(tree: Uri, rows: Cursor): List<BackupFolderFile> {
    if (rows.extras.getBoolean(DocumentsContract.EXTRA_LOADING) || rows.extras.containsKey(DocumentsContract.EXTRA_ERROR)) {
        throw LocalizedException(R.string.settings_error_could_not_read_backup_folder)
    }
    val id = rows.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID)
    val name = rows.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME)
    val mime = rows.getColumnIndexOrThrow(Document.COLUMN_MIME_TYPE)
    val modified = rows.getColumnIndex(Document.COLUMN_LAST_MODIFIED)
    val size = rows.getColumnIndex(Document.COLUMN_SIZE)
    fun number(index: Int) = if (index < 0 || rows.isNull(index)) 0L else rows.getLong(index).coerceAtLeast(0L)
    val files = mutableListOf<BackupFolderFile>()
    val job = currentCoroutineContext()
    while (rows.moveToNext()) {
        job.ensureActive()
        val title = rows.getString(name) ?: continue
        if (!isBackupFolderDisplayFile(title) || rows.getString(mime) == Document.MIME_TYPE_DIR) continue
        val documentId = rows.getString(id)?.takeIf { it.isNotBlank() } ?: continue
        files += BackupFolderFile(
            DocumentsContract.buildDocumentUriUsingTree(tree, documentId),
            title, backupFileTimestamp(title, number(modified)), number(size),
        )
    }
    return files.sortedWith(compareByDescending<BackupFolderFile> { it.modifiedAt }.thenByDescending { it.name })
}
