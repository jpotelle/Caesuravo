package com.kt.caesuravo.feature.opds

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class OpdsBookTransferTest {
    private val epub = OpdsAcquisition("https://books.example.org/get/EPUB/42", OpdsFormat.EPUB, 42)
    private val novelBytes = 352_592_642L

    @Test
    fun narratedEpubStreamsPastTheOldLimitWithStaleCatalogueLength() = runBlocking {
        var remaining = novelBytes
        val input = object : InputStream() {
            override fun read() = error("Expected buffered reads")
            override fun read(bytes: ByteArray, off: Int, len: Int): Int {
                if (remaining == 0L) return -1
                val count = minOf(len.toLong(), remaining).toInt()
                remaining -= count
                return count
            }
        }
        var written = 0L
        val output = object : OutputStream() {
            override fun write(value: Int) = error("Expected buffered writes")
            override fun write(bytes: ByteArray, off: Int, len: Int) { written += len }
        }
        val progress = mutableListOf<Float>()
        epub.copyBook(input, output, novelBytes, 2 * novelBytes, progress::add)
        assertEquals(novelBytes, written)
        assertEquals((0..99).map { it / 100f }, progress) // Publication reports 100% after rename.
    }

    @Test
    fun respectsFormatAndSpaceLimitsBeforeReading() = runBlocking {
        val input = byteArrayOf(1).inputStream()
        suspend fun reject(book: OpdsAcquisition, size: Long, space: Long) {
            assertFailsWith<IOException> { book.copyBook(input, ByteArrayOutputStream(), size, space) {} }
            assertEquals(1, input.available())
        }
        reject(epub.copy(format = OpdsFormat.PDF), novelBytes, Long.MAX_VALUE)
        reject(epub, 2_147_483_649L, Long.MAX_VALUE)
        reject(epub, novelBytes, novelBytes * 2 - 1)
    }

    @Test
    fun checksActualBytesEvenWithoutLengthAndRejectsTruncatedResponses() = runBlocking {
        val bytes = byteArrayOf(1, 2, 3)
        for (length in listOf(2L, 4L, null)) {
            val output = ByteArrayOutputStream()
            assertFailsWith<IOException> {
                epub.copyBook(bytes.inputStream(), output, length, if (length == null) 4 else 100) {
                    assertTrue(it < 1f)
                }
            }
            if (length != 4L) assertEquals(0, output.size())
        }
        val output = ByteArrayOutputStream()
        epub.copyBook(bytes.inputStream(), output, null, 6) {}
        assertEquals(bytes.toList(), output.toByteArray().toList())
    }
}
