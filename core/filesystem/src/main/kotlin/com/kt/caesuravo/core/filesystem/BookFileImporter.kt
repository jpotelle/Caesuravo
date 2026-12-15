package com.kt.caesuravo.core.filesystem

import android.content.Context
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.InputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.UUID
import javax.inject.Inject

data class ImportedFile(val file: File, val sha256: String)

/** Copies a SAF-picked book file into [StorageRoots.booksDir] and hashes it (import-time dedupe input). */
class BookFileImporter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val storageRoots: StorageRoots,
) {
    fun import(sourceUri: Uri, extension: String): ImportedFile {
        val destination = File(storageRoots.booksDir, "${UUID.randomUUID()}.$extension")

        val input = context.contentResolver.openInputStream(sourceUri) ?: error("Could not open $sourceUri")
        val imported = copyAndHashBook(input, destination)
        // Only internal catalogue downloads arrive via file:// in this private cache directory.
        // Never remove a document selected through SAF or a shared content provider.
        if (sourceUri.scheme == "file") {
            sourceUri.path?.let { releaseCatalogueCopy(context.cacheDir, File(it)) }
        }
        return imported
    }
}

internal fun releaseCatalogueCopy(cache: File, file: File) {
    if (file.parentFile == File(cache, "opds") && file.isFile) file.delete()
}

/** The destination is a new, app-owned UUID. A failed read or write must not leave a partial book. */
internal fun copyAndHashBook(input: InputStream, destination: File): ImportedFile {
    val digest = MessageDigest.getInstance("SHA-256")
    try {
        input.use { source ->
            DigestOutputStream(destination.outputStream(), digest).use { output ->
                source.copyTo(output, bufferSize = 64 * 1024)
            }
        }
        return ImportedFile(destination, digest.digest().toHexString())
    } catch (failure: Throwable) {
        destination.delete()
        throw failure
    }
}
