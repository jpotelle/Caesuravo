package com.kt.caesuravo.core.filesystem

import android.content.Context
import android.net.Uri
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.InputStream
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

        val start = System.nanoTime()
        val input = context.contentResolver.openInputStream(sourceUri) ?: error("Could not open $sourceUri")
        val opened = System.nanoTime()
        val timings = ImportTimings()
        val imported = copyAndHashBook(input, destination, timings)
        if (destination.length() >= 8L * 1024 * 1024) {
            Log.d("CaesuravoTiming", "Import bytes=${destination.length()} openMs=${(opened - start) / 1_000_000} " +
                "reads=${timings.reads} readMs=${timings.readNanos / 1_000_000} " +
                "hashMs=${timings.hashNanos / 1_000_000} writeMs=${timings.writeNanos / 1_000_000} " +
                "totalMs=${(System.nanoTime() - start) / 1_000_000}")
        }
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

internal class ImportTimings {
    var reads = 0L
    var readNanos = 0L
    var hashNanos = 0L
    var writeNanos = 0L
}

/** The destination is a new, app-owned UUID. A failed read or write must not leave a partial book. */
internal fun copyAndHashBook(
    input: InputStream,
    destination: File,
    timings: ImportTimings = ImportTimings(),
): ImportedFile {
    val digest = MessageDigest.getInstance("SHA-256")
    try {
        input.use { source ->
            // Ask for larger reads on remote providers. Pipes can still return short blocks,
            // so buffer the local writes independently. Never depend on available() or seek.
            val buffer = ByteArray(512 * 1024)
            destination.outputStream().buffered(128 * 1024).use { output ->
                while (true) {
                    val before = System.nanoTime()
                    val count = source.read(buffer)
                    val read = System.nanoTime()
                    timings.readNanos += read - before
                    if (count < 0) break
                    timings.reads++
                    digest.update(buffer, 0, count)
                    val hashed = System.nanoTime()
                    timings.hashNanos += hashed - read
                    output.write(buffer, 0, count)
                    timings.writeNanos += System.nanoTime() - hashed
                }
                val flush = System.nanoTime()
                output.flush()
                timings.writeNanos += System.nanoTime() - flush
            }
        }
        return ImportedFile(destination, digest.digest().toHexString())
    } catch (failure: Throwable) {
        destination.delete()
        throw failure
    }
}
