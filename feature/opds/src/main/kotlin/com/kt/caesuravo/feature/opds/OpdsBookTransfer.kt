package com.kt.caesuravo.feature.opds

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val MiB = 1024L * 1024

/** Narrated EPUBs can contain a whole novel's audio. The importer needs a second copy while hashing it. */
internal suspend fun OpdsAcquisition.copyBook(
    input: InputStream,
    output: OutputStream,
    contentLength: Long?,
    usableSpace: Long,
    onProgress: (Float) -> Unit,
) {
    val limit = if (format == OpdsFormat.EPUB) 2048 * MiB else 300 * MiB
    val budget = minOf(limit, usableSpace / 2)
    // A catalogue can still list the length of an older edition. Only the response defines an exact length.
    if (contentLength != null && contentLength !in 1..budget) throw IOException("Invalid book size or insufficient space")
    val estimate = contentLength ?: sizeBytes?.takeIf { it in 1..limit }
    val buffer = ByteArray(64 * 1024)
    var done = 0L
    var reported = -1
    while (true) {
        currentCoroutineContext().ensureActive()
        val read = input.read(buffer)
        if (read < 0) break
        done += read
        if (done > (contentLength ?: budget)) throw IOException("Book exceeds download limit")
        output.write(buffer, 0, read)
        if (estimate != null) {
            val percent = minOf(99L, done * 100 / estimate).toInt()
            if (percent > reported) {
                reported = percent
                onProgress(percent / 100f)
            }
        }
    }
    if (done == 0L || (contentLength != null && done != contentLength)) throw IOException("Incomplete download")
}
