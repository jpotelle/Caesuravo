package com.kt.caesuravo.feature.reader

import android.content.Context
import com.kt.caesuravo.core.datastore.settings.NarrationSegmentMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A reminder has its own start and length, independent of sentence and furthest checkpoints. */
internal data class BedtimeSegment(val startCfi: String, val mode: NarrationSegmentMode, val size: Int) {
    fun replay(config: NarrationSegmentConfig) = config.copy(
        mode = mode,
        sentenceCount = if (mode == NarrationSegmentMode.SENTENCES) size else config.sentenceCount,
        paragraphCount = if (mode == NarrationSegmentMode.PARAGRAPHS) size else config.paragraphCount,
        durationSeconds = if (mode == NarrationSegmentMode.DURATION) size else config.durationSeconds,
    )
}

internal class BedtimeBookMode(context: Context) {
    private val preferences = context.getSharedPreferences("reader_bedtime_books", Context.MODE_PRIVATE)
    private var bookKey: String? = null
    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled
    var reminder: BedtimeSegment? = null
        private set

    fun open(syncId: String) {
        bookKey = syncId
        val start = preferences.getString(syncId, null)
        val savedMode = preferences.getString("$syncId.mode", null)
        val mode = NarrationSegmentMode.entries.firstOrNull {
            it.name == savedMode && it != NarrationSegmentMode.CONTINUOUS
        }
        val size = preferences.getInt("$syncId.size", 0)
        reminder = if (!start.isNullOrEmpty() && mode != null && size > 0) BedtimeSegment(start, mode, size) else null
        _enabled.value = start != null
    }

    fun enable() {
        val key = bookKey ?: return
        if (_enabled.value) return
        // The book can be closed while its first audio is still loading.
        preferences.edit().putString(key, "").apply()
        _enabled.value = true
    }

    fun save(segment: BedtimeSegment) {
        val key = bookKey ?: return
        if (reminder == segment) return
        preferences.edit().putString(key, segment.startCfi)
            .putString("$key.mode", segment.mode.name).putInt("$key.size", segment.size).apply()
        reminder = segment
        _enabled.value = true
    }

    fun exit() {
        val key = bookKey ?: return
        preferences.edit().remove(key).remove("$key.mode").remove("$key.size").apply()
        reminder = null
        _enabled.value = false
    }
}
