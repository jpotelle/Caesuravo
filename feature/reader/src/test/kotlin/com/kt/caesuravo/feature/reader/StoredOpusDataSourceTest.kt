package com.kt.caesuravo.feature.reader

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import java.io.File
import java.io.IOException
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class StoredOpusDataSourceTest {
    @Test
    fun seeksStayWithinTheRecordingAndCacheCleanupNeverDeletesTheBook() = runTest {
        val dir = createTempDirectory("stored-audio").toFile()
        val book = File(dir, "book.epub")
        val source = StoredOpusDataSource(book, "audio.ogg")
        try {
            val data = ByteArray(325_123) { (it * 13).toByte() }
            ZipOutputStream(book.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("before"))
                zip.write(byteArrayOf(1, 2))
                zip.putNextEntry(ZipEntry("audio.ogg").apply {
                    method = ZipEntry.STORED
                    size = data.size.toLong()
                    crc = CRC32().apply { update(data) }.value
                })
                zip.write(data)
                zip.putNextEntry(ZipEntry("other.ogg"))
                zip.write(byteArrayOf(7, 8, 9))
            }
            val cache = RecordingCache(dir)
            assertEquals(RecordingSource(book, "audio.ogg"), cache.open(book, "audio.ogg"))
            assertEquals(listOf(book), dir.listFiles()!!.toList())
            val request = DataSpec(Uri.parse("epub:///narration.ogg"))
            val buffer = ByteArray(128)
            for (pos in listOf(data.size - 9, 0, 200_000, 43, data.size)) {
                assertEquals((data.size - pos).toLong(), source.open(request.subrange(pos.toLong())))
                val count = source.read(buffer, 0, buffer.size)
                val length = minOf(data.size - pos, buffer.size)
                assertEquals(if (length == 0) C.RESULT_END_OF_INPUT else length, count)
                assertContentEquals(data.copyOfRange(pos, pos + length), buffer.copyOf(length))
                if (pos + length == data.size) assertEquals(C.RESULT_END_OF_INPUT, source.read(buffer, 0, 1))
                source.close()
            }
            assertFailsWith<DataSourceException> { source.open(request.subrange(data.size + 1L)) }
            assertEquals(6L, source.open(request.subrange(5, 6)))
            assertEquals(6, source.read(buffer, 0, buffer.size))
            assertEquals(C.RESULT_END_OF_INPUT, source.read(buffer, 0, 1))
            source.close()
            assertFailsWith<IOException> { StoredOpusDataSource(book, "other.ogg").open(request) }
            val temp = cache.open(book, "other.ogg")
            assertContentEquals(byteArrayOf(7, 8, 9), temp.file.readBytes())
            cache.open(book, "audio.ogg")
            cache.clear()
            assertTrue(book.isFile)
            assertEquals(listOf(book), dir.listFiles()!!.toList())
        } finally {
            source.close()
            dir.deleteRecursively()
        }
    }
}
