package com.kt.caesuravo.feature.reader

import android.content.Context
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class SpeechVoiceOption(
    val name: String,
    val localeTag: String,
    val localeLabel: String,
    val requiresNetwork: Boolean,
    val isSystemDefault: Boolean,
    /** Male or female where the voice is on a published list; null when unknown. */
    val gender: VoiceGender? = null,
    /** False when the engine lists the voice but its data is not downloaded on this phone. */
    val installed: Boolean = true,
)

internal data class SpeechLanguageOption(val tag: String, val label: String)

/** A text-to-speech engine installed on the phone (Google, Samsung, RHVoice, SherpaTTS, ...). */
internal data class SpeechEngineOption(val name: String, val label: String, val isSystemDefault: Boolean)

internal fun speechLanguageOptions(voices: List<SpeechVoiceOption>): List<SpeechLanguageOption> =
    voices
        .distinctBy(SpeechVoiceOption::localeTag)
        .map { SpeechLanguageOption(tag = it.localeTag, label = it.localeLabel) }
        .sortedBy(SpeechLanguageOption::label)

internal fun resolveSpeechLanguageTag(
    voices: List<SpeechVoiceOption>,
    selectedVoiceName: String,
    previousTag: String,
): String = voices.firstOrNull { it.name == selectedVoiceName }?.localeTag
    ?: previousTag.takeIf { tag -> voices.any { it.localeTag == tag } }
    ?: voices.firstOrNull(SpeechVoiceOption::isSystemDefault)?.localeTag
    ?: speechLanguageOptions(voices).firstOrNull()?.tag.orEmpty()

/** Speaks text for read-aloud; [Listener] callbacks may arrive on any thread. */
internal interface SpeechOutput {
    var listener: Listener?

    val voices: StateFlow<List<SpeechVoiceOption>>

    /** Every engine installed on the phone; filled once an engine has started. */
    val engines: StateFlow<List<SpeechEngineOption>>

    /** Starts the speech engine if needed, then reports whether a voice can speak. */
    fun prepare(onReady: (Boolean) -> Unit)

    fun speak(utteranceId: String, text: String, flush: Boolean)

    fun silence(utteranceId: String, durationMs: Long, flush: Boolean)

    fun playRecording(items: List<RecordedItem>)

    fun playCompletionCue() {}

    fun setRate(rate: Float)

    fun setPitch(pitch: Float)

    fun setVoice(name: String?)

    /**
     * Speaks with the engine of package [name] (blank: the phone's default). Returns whether that changed the choice, in
     * which case the running engine and its voices are dropped and the next [prepare] starts the new one.
     */
    fun setEngine(name: String?): Boolean

    fun stop()

    fun shutdown()

    interface Listener {
        fun onStarted(utteranceId: String, playbackGeneration: Long) {}

        fun onRangeStart(utteranceId: String, playbackGeneration: Long, start: Int, end: Int) {}

        fun onCompleted(utteranceId: String, playbackGeneration: Long) {}

        fun onFailed(utteranceId: String, playbackGeneration: Long, errorCode: Int?) {}

        fun onCancelled(utteranceId: String, playbackGeneration: Long) {}

        @Deprecated("Use onStarted with an explicit playback generation.")
        fun onStart(utteranceId: String) {
            onStarted(utteranceId, speechPlaybackGeneration(utteranceId))
        }

        @Deprecated("Use onRangeStart with an explicit playback generation.")
        fun onRangeStart(utteranceId: String, start: Int, end: Int) {
            onRangeStart(utteranceId, speechPlaybackGeneration(utteranceId), start, end)
        }

        @Deprecated("Use onCompleted with an explicit playback generation.")
        fun onDone(utteranceId: String) {
            onCompleted(utteranceId, speechPlaybackGeneration(utteranceId))
        }

        @Deprecated("Use onFailed with an explicit playback generation.")
        fun onError(utteranceId: String) {
            onFailed(utteranceId, speechPlaybackGeneration(utteranceId), null)
        }
    }
}

internal fun speechPlaybackGeneration(utteranceId: String): Long =
    utteranceId.substringBefore('-').toLongOrNull() ?: -1L

private const val CompletionEarcon = "[caesuravo-segment-complete]"

/** [SpeechOutput] over Android's text-to-speech, with whatever engine and voice the device has set up (offline). */
internal class AndroidSpeechOutput(context: Context) : SpeechOutput {
    private val appContext = context.applicationContext
    private var opus: AndroidOpusOutput? = null
    private var cue: MediaPlayer? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ready = false
    private var rate = 1f
    private var pitch = 1f
    private var selectedVoiceName: String? = null
    private var enginePackage: String? = null
    private var systemDefaultVoice: Voice? = null
    private var speechLocale = Locale.getDefault()
    private var engineVoices: Set<Voice> = emptySet()
    private var preparing = false
    private val pendingLock = Any()
    private val pendingUtterances = mutableSetOf<String>()
    private val readinessCallbacks = mutableListOf<(Boolean) -> Unit>()
    private val _voices = MutableStateFlow<List<SpeechVoiceOption>>(emptyList())
    override val voices: StateFlow<List<SpeechVoiceOption>> = _voices.asStateFlow()
    private val _engines = MutableStateFlow<List<SpeechEngineOption>>(emptyList())
    override val engines: StateFlow<List<SpeechEngineOption>> = _engines.asStateFlow()

    @Volatile override var listener: SpeechOutput.Listener? = null

    private val progressListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String) {
            if (utteranceId == CompletionEarcon) Log.d("AndroidSpeechOutput", "Narration completion sound started")
            listener?.onStarted(utteranceId, speechPlaybackGeneration(utteranceId))
        }

        override fun onDone(utteranceId: String) {
            if (utteranceId == CompletionEarcon) Log.d("AndroidSpeechOutput", "Narration completion sound completed")
            if (synchronized(pendingLock) { pendingUtterances.remove(utteranceId) }) {
                listener?.onCompleted(utteranceId, speechPlaybackGeneration(utteranceId))
            }
        }

        override fun onRangeStart(utteranceId: String, start: Int, end: Int, frame: Int) {
            listener?.onRangeStart(utteranceId, speechPlaybackGeneration(utteranceId), start, end)
        }

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String) {
            if (utteranceId == CompletionEarcon) Log.e("AndroidSpeechOutput", "Narration completion sound failed")
            emitFailure(utteranceId, null)
        }

        override fun onError(utteranceId: String, errorCode: Int) {
            if (utteranceId == CompletionEarcon) Log.e("AndroidSpeechOutput", "Narration completion sound failed: $errorCode")
            emitFailure(utteranceId, errorCode)
        }
    }

    override fun prepare(onReady: (Boolean) -> Unit) {
        if (tts != null && ready) {
            onReady(true)
            return
        }
        readinessCallbacks += onReady
        if (preparing) return
        preparing = true
        tts?.shutdown()
        var engine: TextToSpeech? = null
        engine = TextToSpeech(appContext, { status ->
            // Posted so the callback never runs before `engine` is assigned, even if the engine initialises at once.
            mainHandler.post {
                val created = engine
                if (tts !== created) return@post
                if (status != TextToSpeech.SUCCESS && enginePackage != null) {
                    // The chosen engine is gone (an uninstalled app, a setting restored from another phone): use the default.
                    enginePackage = null
                    created?.shutdown()
                    tts = null
                    preparing = false
                    prepare { }
                    return@post
                }
                ready = status == TextToSpeech.SUCCESS && created != null &&
                    runCatching { created.defaultVoice != null }.getOrDefault(false)
                if (ready && created != null) {
                    created.setOnUtteranceProgressListener(progressListener)
                    created.setSpeechRate(rate)
                    created.setPitch(pitch)
                    created.setAudioAttributes(SpeechAudioAttributes)
                    if (created.addEarcon(CompletionEarcon, appContext.packageName, R.raw.narration_segment_ding) != TextToSpeech.SUCCESS) {
                        Log.e("AndroidSpeechOutput", "Unable to register narration completion sound")
                    }
                    systemDefaultVoice = created.defaultVoice
                    speechLocale = systemDefaultVoice?.locale ?: Locale.getDefault()
                    engineVoices = created.installedVoices()
                    val defaultVoiceName = systemDefaultVoice?.name
                    val displayLocale = Locale.getDefault()
                    _voices.value = engineVoices
                        .map { voice ->
                            voice to SpeechVoiceOption(
                                name = voice.name,
                                localeTag = voice.locale.toLanguageTag(),
                                localeLabel = voice.locale.getDisplayName(displayLocale),
                                requiresNetwork = voice.isNetworkConnectionRequired,
                                isSystemDefault = voice.name == defaultVoiceName,
                                gender = googleVoiceGender(voice.name),
                                installed = voice.isInstalled(),
                            )
                        }
                        .sortedWith(
                            compareBy<Pair<Voice, SpeechVoiceOption>> { it.second.localeLabel }
                                .thenBy { !it.second.installed }
                                .thenBy { it.second.requiresNetwork }
                                .thenByDescending { it.first.quality }
                                .thenBy { it.first.name },
                        )
                        .map { it.second }
                    _engines.value = created.installedEngines()
                    applySelectedVoice(created)
                }
                preparing = false
                val callbacks = readinessCallbacks.toList()
                readinessCallbacks.clear()
                callbacks.forEach { it(ready) }
            }
        }, enginePackage)
        tts = engine
    }

    override fun speak(utteranceId: String, text: String, flush: Boolean) {
        stopCue()
        if (!ready) return
        if (flush) cancelPendingUtterances()
        val spoken = speechWithNumberHints(text, speechLocale)
        synchronized(pendingLock) { pendingUtterances += utteranceId }
        if (tts?.speak(spoken, if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, utteranceId) != TextToSpeech.SUCCESS) {
            emitFailure(utteranceId, TextToSpeech.ERROR)
        }
    }

    override fun silence(utteranceId: String, durationMs: Long, flush: Boolean) {
        if (!ready) return
        if (flush) cancelPendingUtterances()
        synchronized(pendingLock) { pendingUtterances += utteranceId }
        if (tts?.playSilentUtterance(durationMs, if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, utteranceId) != TextToSpeech.SUCCESS) {
            emitFailure(utteranceId, TextToSpeech.ERROR)
        }
    }

    override fun playRecording(items: List<RecordedItem>) {
        stopCue()
        val output = opus ?: AndroidOpusOutput(appContext).also { opus = it }
        output.play(items, rate, pitch, requireNotNull(listener))
    }

    private fun stopCue() {
        cue?.release()
        cue = null
    }

    override fun playCompletionCue() {
        // Recorded narration does not initialise TTS. Play the same local cue independently.
        if (opus != null) {
            stopCue()
            try {
                cue = MediaPlayer.create(appContext, R.raw.narration_segment_ding)
                cue?.setOnCompletionListener { if (it === cue) stopCue() }
                cue?.setOnErrorListener { player, _, _ ->
                    if (player === cue) stopCue()
                    true
                }
                cue?.start()
            } catch (error: Exception) {
                stopCue()
                Log.e("AndroidSpeechOutput", "Unable to play narration completion sound", error)
            }
            return
        }
        val engine = tts
        if (!ready || engine == null || engine.playEarcon(CompletionEarcon, TextToSpeech.QUEUE_ADD, null, CompletionEarcon) != TextToSpeech.SUCCESS) {
            Log.e("AndroidSpeechOutput", "Unable to play narration completion sound")
        }
    }

    override fun setRate(rate: Float) {
        this.rate = rate
        tts?.setSpeechRate(rate)
    }

    override fun setPitch(pitch: Float) {
        this.pitch = pitch
        tts?.setPitch(pitch)
    }

    override fun setVoice(name: String?) {
        selectedVoiceName = name?.takeIf { it.isNotBlank() }
        tts?.takeIf { ready }?.let(::applySelectedVoice)
    }

    override fun setEngine(name: String?): Boolean {
        val next = name?.takeIf { it.isNotBlank() }
        if (next == enginePackage) return false
        enginePackage = next
        releaseEngine()
        return true
    }

    /** A dictionary lookup must never silently fall back to a network voice. */
    internal fun selectLocalVoice(name: String): Boolean {
        val engine = tts ?: return false
        val voice = engineVoices.firstOrNull { it.name == name && it.isInstalled() && !it.isNetworkConnectionRequired }
            ?: return false
        if (engine.setVoice(voice) != TextToSpeech.SUCCESS) return false
        speechLocale = voice.locale
        return true
    }

    private fun applySelectedVoice(engine: TextToSpeech) {
        val selected = selectedVoiceName?.let { name -> engineVoices.firstOrNull { it.name == name } }
        (selected ?: systemDefaultVoice)?.let { voice ->
            if (engine.setVoice(voice) == TextToSpeech.SUCCESS) speechLocale = voice.locale
        }
    }

    private fun TextToSpeech.installedEngines(): List<SpeechEngineOption> {
        val defaultEngine = runCatching { defaultEngine }.getOrNull()
        return runCatching { engines }.getOrNull().orEmpty()
            .map { SpeechEngineOption(name = it.name, label = it.label, isSystemDefault = it.name == defaultEngine) }
            .sortedBy { it.label.lowercase() }
    }

    private fun Voice.isInstalled(): Boolean =
        TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in features.orEmpty()

    /** Some engines throw or return null from `getVoices()`; treat that as "no voices" rather than crashing. */
    private fun TextToSpeech.installedVoices(): Set<Voice> = runCatching { voices }.getOrNull().orEmpty()

    override fun stop() {
        opus?.stop()
        stopCue()
        cancelPendingUtterances()
        tts?.stop()
    }

    override fun shutdown() {
        // Stopping to choose another page keeps the one seekable recording for this book.
        // Detaching the reader or switching books releases the file.
        opus?.clear()
        opus = null
        stopCue()
        releaseEngine()
    }

    /** Drops the running engine, its voices and anyone waiting for it; the engine list stays, it is about the phone. */
    private fun releaseEngine() {
        cancelPendingUtterances()
        tts?.shutdown()
        tts = null
        ready = false
        preparing = false
        readinessCallbacks.clear()
        systemDefaultVoice = null
        engineVoices = emptySet()
        _voices.value = emptyList()
    }

    private fun cancelPendingUtterances() {
        val cancelled = synchronized(pendingLock) {
            pendingUtterances.toList().also { pendingUtterances.clear() }
        }
        cancelled.forEach { utteranceId ->
            listener?.onCancelled(utteranceId, speechPlaybackGeneration(utteranceId))
        }
    }

    private fun emitFailure(utteranceId: String, errorCode: Int?) {
        if (synchronized(pendingLock) { pendingUtterances.remove(utteranceId) }) {
            listener?.onFailed(utteranceId, speechPlaybackGeneration(utteranceId), errorCode)
        }
    }
}
