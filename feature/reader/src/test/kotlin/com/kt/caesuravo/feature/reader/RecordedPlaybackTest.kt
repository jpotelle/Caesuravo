package com.kt.caesuravo.feature.reader

import com.kt.caesuravo.reader.api.OpusClip
import com.kt.caesuravo.reader.api.RecordedSpeech
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class RecordedPlaybackTest {
    private fun clip(start: Long, entry: String = "first.ogg", decorative: Boolean = false) =
        OpusClip(entry, start, start + 500, "t$start", "start$start", "end$start", false, decorative)

    @Test
    fun absoluteOffsetsGapsAndASecondFileRetainExactlyOneCallbackPerTarget() {
        val book = File("book.epub")
        val windows = recordingWindows(listOf(
            RecordedItem("7-2|a", RecordedSpeech(book, listOf(clip(9000), clip(9600, decorative = true)))),
            RecordedItem("7-2|b", RecordedSpeech(book, listOf(clip(10100)))),
            RecordedItem("7-2|c", RecordedSpeech(book, listOf(clip(0, "other.ogg")))),
        ))
        assertEquals(listOf(1, 2, 1), windows.map { it.size })
        val calls = mutableListOf<String>()
        val listener = object : SpeechOutput.Listener {
            override fun onStarted(utteranceId: String, playbackGeneration: Long) {
                assertEquals(7L, playbackGeneration)
                calls += "+$utteranceId"
            }
            override fun onCompleted(utteranceId: String, playbackGeneration: Long) {
                calls += "-$utteranceId"
            }
        }
        RecordingCursor(windows[0]).advance(500, true, listener)
        assertEquals(listOf("+7-2|a"), calls.toList())
        val second = RecordingCursor(windows[1])
        second.advance(500, false, listener)
        second.advance(1000, false, listener)
        assertEquals(listOf("+7-2|a", "-7-2|a", "+7-2|b"), calls.toList())
        second.advance(1000, true, listener)
        second.advance(1000, true, listener)
        RecordingCursor(windows[2]).advance(500, true, listener)
        assertEquals(listOf("+7-2|a", "-7-2|a", "+7-2|b", "-7-2|b", "+7-2|c", "-7-2|c"), calls.toList())
    }

    @Test
    fun staleRecordingsFromAKilledProcessArePurgedButOtherFilesAreKept() {
        val dir = createTempDirectory("caesuravo-opus").toFile()
        try {
            val stale = File(dir, "narration-1.ogg").apply { writeText("x"); setLastModified(1_000) }
            val fresh = File(dir, "narration-2.ogg").apply { writeText("x"); setLastModified(9_000) }
            val other = File(dir, "other.ogg").apply { writeText("x"); setLastModified(1_000) }
            RecordingCache(dir, staleBefore = 5_000)
            assertFalse(stale.exists())
            assertTrue(fresh.exists())
            assertTrue(other.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun cacheReusesOneRecordingAndDeletesItOnReplacementOrEnd() = runTest {
        val dir = createTempDirectory("caesuravo-opus").toFile()
        try {
            val book = File(dir, "book.epub")
            ZipOutputStream(book.outputStream()).use { zip ->
                for (entry in listOf("audio/a.ogg", "audio/b.ogg")) {
                    zip.putNextEntry(ZipEntry(entry))
                    zip.write(entry.toByteArray())
                }
            }
            val cache = RecordingCache(dir)
            val first = cache.open(book, "audio/a.ogg")
            assertContentEquals("audio/a.ogg".toByteArray(), first.file.readBytes())
            assertEquals(first, cache.open(book, "audio/a.ogg"))
            val second = cache.open(book, "audio/b.ogg")
            assertFalse(first.file.exists())
            assertTrue(second.file.isFile)
            cache.clear()
            assertFalse(second.file.exists())
            assertFailsWith<IllegalArgumentException> { cache.open(book, "absent") }
            assertEquals(listOf(book), dir.listFiles()!!.toList())
        } finally {
            dir.deleteRecursively()
        }
    }
}
