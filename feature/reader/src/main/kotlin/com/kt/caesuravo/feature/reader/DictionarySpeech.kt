package com.kt.caesuravo.feature.reader

import com.kt.caesuravo.core.datastore.settings.SettingsSnapshot
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

internal fun dictionaryVoice(
    voices: List<SpeechVoiceOption>,
    preferred: String,
    language: String?,
): SpeechVoiceOption? {
    val tag = language.orEmpty().trim().replace('_', '-')
    val requested = Locale.forLanguageTag(tag).language
    return voices.asSequence().filter { it.installed && !it.requiresNetwork }.filter {
        val locale = Locale.forLanguageTag(it.localeTag)
        requested.isBlank() || requested == locale.language ||
            runCatching { locale.isO3Language == requested }.getOrDefault(false)
    }.maxByOrNull {
        when {
            it.name == preferred -> 4
            it.localeTag.equals(tag, ignoreCase = true) -> 3
            it.isSystemDefault -> 2
            else -> 1
        }
    }
}

/** Short offline speech for dictionary entries and voice samples, isolated from book position. */
internal class DictionarySpeech(
    private val output: SpeechOutput,
    private val focus: PlaybackFocus,
    private val scope: CoroutineScope,
    private val selectLocalVoice: (String) -> Boolean,
) : SpeechOutput.Listener {
    enum class State { IDLE, ACTIVE, UNAVAILABLE }
    val state = MutableStateFlow(State.IDLE)
    private var generation = 0L
    private var closed = false
    private var chunks = emptyList<String>()
    private var index = 0
    private val id get() = "$generation-dictionary-$index"

    init { output.listener = this }

    fun speak(text: String, language: String?, settings: SettingsSnapshot, exactVoice: String? = null) {
        if (closed || text.isBlank()) return
        stop()
        val request = generation
        state.value = State.ACTIVE
        chunks = dictionaryChunks(text.trim())
        output.setEngine(settings.readAloudEngine)
        output.setRate(settings.readAloudRate)
        output.setPitch(settings.readAloudPitch)
        output.prepare { ready ->
            if (generation != request) return@prepare
            val voices = output.voices.value
            // Never substitute a different voice for the one being auditioned.
            val voice = if (exactVoice != null) {
                voices.firstOrNull { it.name == exactVoice && it.installed && !it.requiresNetwork }
            } else dictionaryVoice(voices, settings.readAloudVoiceName, language)
            if (!ready || voice == null || !selectLocalVoice(voice.name) || !focus.request { event ->
                    if (request == generation && event != PlaybackFocusEvent.REGAINED) stop()
                }) {
                stop(State.UNAVAILABLE)
            } else if (generation == request) {
                output.speak(id, chunks.first(), flush = true)
            }
        }
    }

    override fun onCompleted(utteranceId: String, playbackGeneration: Long) {
        scope.launch {
            if (utteranceId != id || generation != playbackGeneration) return@launch
            if (++index < chunks.size) output.speak(id, chunks[index], flush = true) else stop()
        }
    }

    override fun onFailed(utteranceId: String, playbackGeneration: Long, errorCode: Int?) {
        scope.launch { if (utteranceId == id && generation == playbackGeneration) stop(State.UNAVAILABLE) }
    }

    override fun onCancelled(utteranceId: String, playbackGeneration: Long) {
        scope.launch { if (utteranceId == id && generation == playbackGeneration) stop() }
    }

    fun stop(result: State = State.IDLE) {
        if (closed) return
        generation++
        chunks = emptyList()
        index = 0
        if (state.value == State.ACTIVE) {
            output.stop()
            focus.abandon()
        }
        state.value = result
    }

    fun close() {
        if (closed) return
        stop()
        closed = true
        output.listener = null
        output.shutdown()
    }
}

// Keep long definitions within TTS input limits without breaking a UTF-16 pair.
internal fun dictionaryChunks(text: String): List<String> = buildList {
    var start = 0
    while (start < text.length) {
        var end = minOf(start + 3000, text.length)
        if (end < text.length) {
            if (text[end].isLowSurrogate()) end--
            val space = text.lastIndexOf(' ', end - 1)
            if (space > start + 1500) end = space + 1
        }
        add(text.substring(start, end))
        start = end
    }
}
