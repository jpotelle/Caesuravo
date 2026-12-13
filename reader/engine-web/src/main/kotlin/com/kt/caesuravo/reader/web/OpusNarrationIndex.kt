package com.kt.caesuravo.reader.web

import com.kt.caesuravo.reader.api.OpusClip
import com.kt.caesuravo.reader.api.OpusNarration
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile
import org.json.JSONException
import org.json.JSONObject

/** Validate the entire section before exposing any clips. No file extraction or media decoding. */
internal fun readOpusNarration(file: File, overlay: JSONObject): OpusNarration? {
    try {
        val index = overlay.getInt("sectionIndex")
        val items = overlay.getJSONArray("clips")
        if (index < 0 || items.length() == 0) return null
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
                if (previousEnd == null && !zip.hasOpusHeader(clip.audioEntry)) return null
                if (clip.startMs < (previousEnd ?: 0L) || clip.endMs <= clip.startMs ||
                    clip.targetId.isBlank() || clip.startCfi.isBlank() || clip.endCfi.isBlank()) return null
                ends[clip.audioEntry] = clip.endMs
                clips.add(clip)
            }
        }
        return OpusNarration(index, clips)
    } catch (_: IOException) {
        return null
    } catch (_: JSONException) {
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
