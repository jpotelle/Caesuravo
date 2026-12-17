package com.kt.caesuravo.reader.web

import com.kt.caesuravo.reader.api.OpusClip
import com.kt.caesuravo.reader.api.OpusNarration
import com.kt.caesuravo.reader.api.RecordedSpeech
import com.kt.caesuravo.reader.api.SpeechChunk
import com.kt.caesuravo.reader.api.SpeechSentence
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile
import org.json.JSONException
import org.json.JSONObject

/** Validate the entire section before exposing any clips. No file extraction or media decoding. */
internal fun readOpusNarration(file: File, overlay: JSONObject, reject: (String) -> Unit = {}): OpusNarration? {
    fun fail(reason: String): OpusNarration? {
        reject(reason)
        return null
    }
    try {
        val index = overlay.getInt("sectionIndex")
        val items = overlay.getJSONArray("clips")
        if (index < 0 || items.length() == 0) return fail("section $index has no clips")
        val ends = mutableMapOf<String, Long>()
        val clips = ArrayList<OpusClip>(items.length())
        ZipFile(file).use { zip ->
            for (i in 0 until items.length()) {
                val item = items.getJSONObject(i)
                val clip = OpusClip(
                    audioEntry = item.getString("audioEntry"),
                    startMs = item.getLong("startMs"),
                    endMs = item.getLong("endMs"),
                    targetId = item.getString("targetId"),
                    startCfi = item.getString("startCfi"),
                    endCfi = item.getString("endCfi"),
                    paragraphBefore = item.getBoolean("paragraphBefore"),
                    decorative = item.getBoolean("decorative"),
                )
                val previousEnd = ends[clip.audioEntry]
                if (previousEnd == null && !zip.hasOpusHeader(clip.audioEntry)) {
                    return fail("section $index: ${clip.audioEntry} is not a valid Ogg Opus recording")
                }
                if (clip.startMs < (previousEnd ?: 0L) || clip.endMs <= clip.startMs ||
                    clip.targetId.isBlank() || clip.startCfi.isBlank() || clip.endCfi.isBlank()) {
                    return fail("section $index: clip $i has invalid times or locators")
                }
                ends[clip.audioEntry] = clip.endMs
                clips.add(clip)
            }
        }
        return OpusNarration(index, clips)
    } catch (error: IOException) {
        reject("unreadable archive: $error")
        return null
    } catch (error: JSONException) {
        reject("malformed overlay reply: $error")
        return null
    }
}

// RFC 7845. The first page contains only the Opus identification packet. Read just its
// fixed fields, once per recording. An Ogg container or filename alone is insufficient.
private fun ZipFile.hasOpusHeader(path: String): Boolean {
    if (path.any { it in "\\:?#\u0000" } || path.split('/').any { it.isEmpty() || it == "." || it == ".." })
        return false
    val entry = getEntry(path) ?: return false
    val header = ByteArray(47)
    if (entry.isDirectory || entry.size <= header.size) return false
    DataInputStream(getInputStream(entry)).use { it.readFully(header) }
    if (String(header, 0, 4, Charsets.US_ASCII) != "OggS" ||
        header[4].toInt() != 0 || header[5].toInt() != 2 || header[26].toInt() != 1 ||
        String(header, 28, 8, Charsets.US_ASCII) != "OpusHead") return false
    val size = header[27].toInt() and 255
    val channels = header[37].toInt() and 255
    if (header[36].toInt() !in 1..15 || channels == 0 || size == 255 || entry.size <= 28 + size) return false
    return if (header[46].toInt() == 0) channels <= 2 && size >= 19 else size >= 21 + channels
}

/** Previous needs the original paragraph boundaries, including the part before a mid-page start. */
internal data class IndexedRecording(val playback: SpeechChunk, val wholeSection: SpeechChunk) {
    fun inspectionAt(cfi: String): SpeechChunk? = wholeSection.takeIf { section ->
        section.sentences.any { it.startCfi == cfi || it.resumeCfi == cfi }
    }
}

/** Reuse the regular speech queue, with exactly one checkpoint per timed prose target. */
internal fun recordedChunk(file: File, reply: JSONObject, reject: (String) -> Unit = {}): IndexedRecording? {
    val overlay = reply.optJSONObject("overlay") ?: return null
    val section = readOpusNarration(file, overlay, reject) ?: return null
    if (section.sectionIndex != reply.optInt("sectionIndex", -1)) {
        reject("overlay section ${section.sectionIndex} does not match the requested section")
        return null
    }
    val clips = section.clips
    val first = overlay.optInt("first", -1)
    if (first !in clips.indices) {
        reject("start clip $first is outside the section")
        return null
    }
    val items = overlay.getJSONArray("clips")
    // An existing TTS checkpoint may have a larger sentence ordinal than its corresponding
    // clip. Keep recorded orders above the section's TTS orders. The live CFI comparison
    // still prevents replay from advancing the furthest position.
    val sectionBase = section.sectionIndex * 1_000_000L
    val lastTtsOrder = reply.optJSONArray("sentences")?.let { sentences ->
        sentences.optJSONObject(sentences.length() - 1)?.optLong("progressOrder")
    }
    val firstOrder = if (lastTtsOrder != null && lastTtsOrder >= sectionBase) lastTtsOrder + 1 else sectionBase
    if (firstOrder !in sectionBase..(sectionBase + 1_000_000L - clips.size)) {
        reject("section ${section.sectionIndex} has too many clips for checkpoint ordering")
        return null
    }
    val sentences = mutableListOf<SpeechSentence>()
    var start = 0
    var playbackStart = -1
    var headEnd = -1
    for (i in clips.indices) {
        val clip = clips[i]
        if (clip.decorative) continue
        var end = i + 1
        while (end < clips.size && clips[end].decorative) end++
        val item = items.getJSONObject(i)
        val id = "opus:${section.sectionIndex}:$i"
        val text = item.optString("text").trim()
        if (text.isEmpty() || item.optString("id") != id) {
            reject("clip $i has no text or a mismatched id")
            return null
        }
        if (i >= first && playbackStart < 0) {
            playbackStart = sentences.size
            headEnd = end
        }
        sentences += SpeechSentence(
            id = id, text = text, startCfi = clip.startCfi, resumeCfi = clip.endCfi,
            progressOrder = firstOrder + i,
            mayAdvanceFurthest = item.optBoolean("mayAdvanceFurthest"),
            paragraphBefore = sentences.isEmpty() || clip.paragraphBefore,
            chapterKey = item.optString("chapterKey"),
            recording = RecordedSpeech(file, clips.subList(start, end)),
        )
        start = end
    }
    if (playbackStart < 0) {
        reject("section ${section.sectionIndex} has no spoken clips after the start position")
        return null
    }
    val later = (overlay.opt("laterAudioMs") as? Number)?.toLong()?.takeIf { it in 1..9_007_199_254_740_991L }
    val sectionChunk = SpeechChunk(sentences, endOfBook = false, sectionIndex = section.sectionIndex, laterAudioMs = later)
    if (first == 0) return IndexedRecording(sectionChunk, sectionChunk)
    val queue = sentences.subList(playbackStart, sentences.size).toMutableList()
    // Starting on a separator retains audio from that clip, without replaying preceding prose.
    queue[0] = queue.first().copy(paragraphBefore = true, recording = RecordedSpeech(file, clips.subList(first, headEnd)))
    return IndexedRecording(sectionChunk.copy(sentences = queue, chapterStartProgress = first.toFloat() / clips.size),
        sectionChunk)
}
