package com.kt.caesuravo.feature.reader

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/** A Media3 position is relative to the Ogg stream. ZipFile bounds reads to that entry.
 * Only STORED entries support skipping to a seek point without inflating preceding data. */
internal class StoredOpusDataSource(private val book: File, private val name: String) : BaseDataSource(false) {
    private var archive: ZipFile? = null
    private var input: InputStream? = null
    private var remaining = 0L
    private var current: Uri? = null

    override fun getUri(): Uri? = current

    override fun open(dataSpec: DataSpec): Long {
        check(archive == null)
        transferInitializing(dataSpec)
        val zip = ZipFile(book)
        try {
            val entry = zip.getEntry(name) ?: throw IOException("Missing narration entry")
            if (entry.method != ZipEntry.STORED || entry.size !in 1..MaxRecordingBytes) {
                throw IOException("Invalid stored recording")
            }
            if (dataSpec.position > entry.size) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
            val stream = zip.getInputStream(entry)
            var skip = dataSpec.position
            while (skip > 0) {
                val skipped = stream.skip(skip)
                if (skipped <= 0) throw EOFException("Incomplete narration entry")
                skip -= skipped
            }
            remaining = entry.size - dataSpec.position
            if (dataSpec.length != C.LENGTH_UNSET.toLong()) remaining = minOf(remaining, dataSpec.length)
            archive = zip
            input = stream
            current = dataSpec.uri
        } finally {
            if (archive == null) zip.close()
        }
        transferStarted(dataSpec)
        return if (dataSpec.length == C.LENGTH_UNSET.toLong()) remaining else dataSpec.length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val read = checkNotNull(input).read(buffer, offset, minOf(length.toLong(), remaining).toInt())
        if (read < 0) throw EOFException("Incomplete narration entry")
        remaining -= read
        bytesTransferred(read)
        return read
    }

    override fun close() {
        val zip = archive ?: return
        archive = null
        input = null
        current = null
        remaining = 0L
        try {
            zip.close()
        } finally {
            transferEnded()
        }
    }
}
