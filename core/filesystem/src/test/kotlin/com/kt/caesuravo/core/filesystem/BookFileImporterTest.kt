package com.kt.caesuravo.core.filesystem

import com.kt.caesuravo.core.common.Hashing
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BookFileImporterTest {
    @Test
    fun streamsTheSameHashAndReleasesOnlyThePrivateCatalogueCopy() {
        val dir = createTempDirectory().toFile()
        try {
            val data = ByteArray(256_003) { (it * 17).toByte() }
            val download = File(dir, "opds/temporary.epub").apply { parentFile.mkdirs(); writeBytes(data) }
            val imported = copyAndHashBook(download.inputStream(), File(dir, "novel.epub"))
            assertEquals(Hashing.sha256(data), imported.sha256)
            releaseCatalogueCopy(dir, download)
            releaseCatalogueCopy(dir, imported.file)
            assertFalse(download.exists())
            assertContentEquals(data, imported.file.readBytes())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun incompleteCopiesAreClosedAndRemoved() {
        val dir = createTempDirectory().toFile()
        try {
            val destination = File(dir, "partial.epub")
            val input = object : InputStream() {
                var closed = false
                var remaining = 80_000
                override fun read(): Int = if (remaining-- > 0) 1 else throw IOException("Interrupted")
                override fun close() { closed = true }
            }
            assertFailsWith<IOException> { copyAndHashBook(input, destination) }
            assertTrue(input.closed)
            assertFalse(destination.exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
