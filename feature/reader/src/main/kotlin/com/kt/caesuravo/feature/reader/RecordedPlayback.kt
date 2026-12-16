package com.kt.caesuravo.feature.reader

import com.kt.caesuravo.reader.api.OpusClip
import com.kt.caesuravo.reader.api.RecordedSpeech
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal data class RecordedItem(val id: String, val speech: RecordedSpeech)

internal data class TimedPart(val id: String, val clip: OpusClip, val first: Boolean, val last: Boolean)

/** Decode adjacent targets together. Never play unreferenced audio in a gap or across a file switch. */
internal fun recordingWindows(items: List<RecordedItem>): List<List<TimedPart>> {
    val windows = mutableListOf<MutableList<TimedPart>>()
    for ((id, speech) in items) {
        speech.clips.forEachIndexed { i, clip ->
            val previous = windows.lastOrNull()?.last()?.clip
            if (previous?.audioEntry != clip.audioEntry || previous.endMs != clip.startMs) {
                windows.add(mutableListOf())
            }
            windows.last().add(TimedPart(id, clip, i == 0, i == speech.clips.lastIndex))
        }
    }
    return windows
}

/** Compare SMIL times with the decoder's media clock, independent of speed, buffering and wall time. */
internal class RecordingCursor(private val parts: List<TimedPart>) {
    private var index = 0
    private var started = false
    val currentId get() = parts[index.coerceAtMost(parts.lastIndex)].id
    val startMs = parts.first().clip.startMs
    val endMs = parts.last().clip.endMs

    fun advance(positionMs: Long, ended: Boolean, listener: SpeechOutput.Listener) {
        val position = startMs + positionMs
        while (index < parts.size) {
            val part = parts[index]
            if (position < part.clip.startMs && !ended) return
            val generation = speechPlaybackGeneration(part.id)
            if (!started && part.first) listener.onStarted(part.id, generation)
            started = true
            // The final checkpoint must wait for the decoder to drain, including at high speed.
            if (!ended && (position < part.clip.endMs || index == parts.lastIndex)) return
            if (part.last) listener.onCompleted(part.id, generation)
            index++
            started = false
        }
    }
}

/** Stored entries play directly from [file]. Only an extracted recording belongs to the cache. */
internal data class RecordingSource(val file: File, val storedEntry: String? = null)

/** At most one extracted recording per active book. Never use an EPUB path as a local filename. */
internal class RecordingCache(private val directory: File, staleBefore: Long = Long.MIN_VALUE) {
    private var cached: RecordingSource? = null
    private var key: Pair<File, String>? = null

    init {
        // A killed process cannot clean up. Its recording may be hundreds of megabytes.
        directory.listFiles { file -> file.name.startsWith(TempPrefix) && file.name.endsWith(TempSuffix) }
            ?.filter { it.lastModified() < staleBefore }
            ?.forEach { it.delete() }
    }

    suspend fun open(archive: File, entry: String): RecordingSource {
        val requested = archive to entry
        cached?.takeIf { key == requested && it.file.isFile }?.let { return it }
        clear()
        var partial: File? = null
        try {
            val file = withContext(Dispatchers.IO) {
                ZipFile(archive).use { zip ->
                    val source = requireNotNull(zip.getEntry(entry))
                    require(source.size in 1..MaxRecordingBytes)
                    if (source.method == ZipEntry.STORED) return@use RecordingSource(archive, entry)
                    val temp = File.createTempFile(TempPrefix, TempSuffix, directory)
                    partial = temp
                    zip.getInputStream(source).use { input ->
                        temp.outputStream().buffered(256 * 1024).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var copied = 0L
                            while (true) {
                                ensureActive()
                                val count = input.read(buffer)
                                if (count < 0) break
                                copied += count
                                require(copied <= source.size)
                                output.write(buffer, 0, count)
                            }
                            require(copied == source.size)
                        }
                    }
                    RecordingSource(temp)
                }
            }
            cached = file
            key = requested
            partial = null
            return file
        } finally {
            partial?.delete()
        }
    }

    fun clear() {
        cached?.takeIf { it.storedEntry == null }?.file?.delete()
        cached = null
        key = null
    }
}

internal const val MaxRecordingBytes = 2L * 1024 * 1024 * 1024
private const val TempPrefix = "narration-"
private const val TempSuffix = ".ogg"
