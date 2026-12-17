package com.kt.caesuravo.reader.web

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class OpusNarrationIndexTest {
    @TempDir lateinit var dir: File

    private val recording = "Audio/narration.ogg"
    // Only the identification page is probed. The remaining audio need not be decoded.
    private val opus = ByteArray(128).apply {
        "OggS".toByteArray().copyInto(this)
        this[5] = 2
        this[26] = 1
        this[27] = 19
        "OpusHead".toByteArray().copyInto(this, 28)
        this[36] = 1
        this[37] = 1
    }

    private fun book(bytes: ByteArray = opus, name: String = recording): File {
        val file = File(dir, "book.epub")
        ZipOutputStream(file.outputStream()).use {
            it.putNextEntry(ZipEntry(name))
            it.write(bytes)
        }
        return file
    }

    private fun clip(start: Long, end: Long, entry: String = recording) = JSONObject()
        .put("audioEntry", entry).put("startMs", start).put("endMs", end)
        .put("targetId", "s$start").put("startCfi", "epubcfi(/6/2!/4/2/1:0)")
        .put("endCfi", "epubcfi(/6/2!/4/2/1:7)").put("paragraphBefore", false).put("decorative", false)

    private fun section(vararg clips: JSONObject) = JSONObject()
        .put("sectionIndex", 2).put("clips", JSONArray(clips.toList()))

    @Test
    fun resumedWebOverlayPlaysFromTheAnchorAndKeepsTheEarlierContext() {
        // opus-overlay.test.mjs also checks this fixture against a live XHTML/SMIL document.
        val reply = requireNotNull(javaClass.getResourceAsStream("/resumed-overlay.json"))
            .bufferedReader().use { JSONObject(it.readText()) }
        val indexed = requireNotNull(recordedChunk(book(name = "OPS/audio/voice 1.ogg"), reply))
        val sentences = indexed.playback.sentences
        assertEquals(listOf("Second.", "Next paragraph."), sentences.map { it.text })
        assertEquals(listOf(2, 1), sentences.map { it.recording!!.clips.size })
        assertEquals(listOf(false, true), sentences.map { it.mayAdvanceFurthest })
        assertEquals(3_963_500L, indexed.playback.laterAudioMs)
        val context = requireNotNull(indexed.inspectionAt(requireNotNull(sentences.first().startCfi)))
        assertEquals("First. Still first.", context.sentences.first().text)
    }

    @Test
    fun playbackKeepsSeparatorAudioWithoutAddingAStopOrCheckpoint() {
        val file = book()
        val overlay = section(
            clip(0, 100).put("id", "opus:2:0").put("text", "One."),
            clip(100, 200).put("decorative", true),
            clip(200, 350).put("id", "opus:2:2").put("text", "Two.").put("mayAdvanceFurthest", true),
        ).put("first", 0)
        val reply = JSONObject().put("sectionIndex", 2).put("overlay", overlay)
        val sentences = recordedChunk(file, reply)!!.playback.sentences
        assertEquals(listOf("One.", "Two."), sentences.map { it.text })
        assertEquals(listOf(2, 1), sentences.map { it.recording!!.clips.size })
        assertEquals(listOf(false, true), sentences.map { it.mayAdvanceFurthest })
        overlay.put("first", 2).put("laterAudioMs", 3_963_500L)
        assertEquals(3_963_500L, recordedChunk(file, reply)!!.playback.laterAudioMs)
        overlay.put("laterAudioMs", -1)
        assertNull(recordedChunk(file, reply)!!.playback.laterAudioMs)
        val resumed = recordedChunk(file, reply)!!.playback.sentences.single()
        assertEquals(2_000_002L, resumed.progressOrder)
        assertEquals(200L, resumed.recording!!.clips.first().startMs)
        reply.put("sentences", JSONArray().put(JSONObject().put("progressOrder", 2_000_015L)))
        assertEquals(2_000_018L, recordedChunk(file, reply)!!.playback.sentences.single().progressOrder)
        assertNull(recordedChunk(file, reply.put("sectionIndex", 1)))
        assertNull(recordedChunk(book(ByteArray(128)), reply.put("sectionIndex", 2)))
    }

    @Test
    fun previousCanUseTheSameIndexWithoutChangingThePlaybackStart() {
        val file = book()
        val overlay = section(
            clip(0, 100).put("id", "opus:2:0").put("text", "First.").put("startCfi", "one"),
            clip(100, 120).put("decorative", true),
            clip(120, 150).put("id", "opus:2:2").put("text", "Second.").put("startCfi", "two"),
        ).put("first", 1)
        val reply = JSONObject().put("sectionIndex", 2).put("overlay", overlay)
        val recording = recordedChunk(file, reply)!!
        val head = recording.playback.sentences.single()
        assertEquals("Second.", head.text)
        assertTrue(head.paragraphBefore)
        assertEquals(listOf(100L, 120L), head.recording!!.clips.map { it.startMs })
        val all = recording.inspectionAt("two")!!.sentences
        assertEquals(listOf("First.", "Second."), all.map { it.text })
        assertEquals(false, all.last().paragraphBefore)
        assertEquals(listOf(0L, 100L), all.first().recording!!.clips.map { it.startMs })
        assertNull(recording.inspectionAt("unrelated"))
    }

    @Test
    fun timestampsStayAbsoluteForSharedRecordings() {
        val result = readOpusNarration(book(), section(clip(8275, 9200), clip(9200, 10000)))
        assertNotNull(result)
        assertEquals(2, result!!.sectionIndex)
        assertEquals(listOf(8275L, 9200L), result.clips.map { it.startMs })
        assertEquals("s9200", result.clips.last().targetId)
    }

    @Test
    fun fileExtensionAndOggMagicAloneNeverQualifyARecording() {
        for (bytes in listOf(
            "ID3".repeat(40).toByteArray(), opus.copyOf(38),
            opus.clone().apply { "vorbis".toByteArray().copyInto(this, 29) },
            opus.clone().apply { this[5] = 0 }, opus.clone().apply { this[37] = 0 },
            opus.clone().apply { this[27] = 8 },
        )) assertNull(readOpusNarration(book(bytes), section(clip(0, 100))))
    }

    @Test
    fun missingRecordingsAndUnsafeEntryPathsInvalidateTheWholeSection() {
        assertNull(readOpusNarration(book(), section(clip(0, 100), clip(100, 200, "absent.ogg"))))
        for (path in listOf("../other.ogg", "/root.ogg", "file:other.ogg", "a\\b.ogg")) {
            assertNull(readOpusNarration(book(name = path), section(clip(0, 100, path))))
        }
    }

    @Test
    fun everyRejectionNamesItsReasonAndAcceptedSectionsStaySilent() {
        val reasons = mutableListOf<String>()
        assertNull(readOpusNarration(book(), section(clip(0, 100), clip(100, 200, "absent.ogg")), reasons::add))
        assertNull(readOpusNarration(book(ByteArray(128)), section(clip(0, 100)), reasons::add))
        assertNull(readOpusNarration(book(), JSONObject(), reasons::add))
        assertEquals(3, reasons.size)
        assertTrue(reasons.all { it.isNotBlank() })
        reasons.clear()
        assertNotNull(readOpusNarration(book(), section(clip(0, 100)), reasons::add))
        assertTrue(reasons.isEmpty())
    }

    @Test
    fun inconsistentRepliesCannotCreatePartialIndexes() {
        val file = book()
        for (reply in listOf(
            JSONObject(), section(), section(clip(0, 30), JSONObject()),
            section(clip(-1, 30)), section(clip(20, 20)), section(clip(0, 30), clip(25, 40)),
        )) assertNull(readOpusNarration(file, reply))
    }
}
