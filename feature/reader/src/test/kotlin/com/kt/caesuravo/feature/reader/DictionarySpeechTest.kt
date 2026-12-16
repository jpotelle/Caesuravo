package com.kt.caesuravo.feature.reader

import com.kt.caesuravo.core.datastore.settings.SettingsSnapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class DictionarySpeechTest {
    private val local = SpeechVoiceOption("local", "en-US", "English", false, true)
    private val german = local.copy(name = "de", localeTag = "de-DE", isSystemDefault = false)
    private val remote = local.copy(name = "remote", requiresNetwork = true)

    @Test fun offlineVoiceMatchesDictionaryLanguageAndExplicitChoice() {
        val voices = listOf(local, german, remote, local.copy(name = "uk", localeTag = "en-GB"))
        assertEquals(german, dictionaryVoice(voices, "local", "deu"))
        assertEquals("uk", dictionaryVoice(voices, "uk", "eng")?.name)
        assertEquals(local, dictionaryVoice(voices, "remote", "en"))
        assertNull(dictionaryVoice(voices, "local", "fr"))
        assertNull(dictionaryVoice(listOf(remote, local.copy(installed = false)), "remote", null))
    }

    private fun output(defer: Boolean = false) = ReadAloudPlayerTest.FakeOutput(deferPreparation = defer).apply {
        (voices as MutableStateFlow<List<SpeechVoiceOption>>).value = listOf(local)
    }

    @Test fun voicePreviewRequiresExactOfflineVoiceAndDoesNotFallBack() = runTest {
        val output = output()
        val selected = mutableListOf<String>()
        val speech = DictionarySpeech(output, PlaybackFocus.Unmanaged, this) { selected.add(it) }
        for (name in listOf("missing", "remote", "uninstalled")) {
            (output.voices as MutableStateFlow<List<SpeechVoiceOption>>).value =
                listOf(local, remote, local.copy(name = "uninstalled", installed = false))
            speech.speak("Sample", "en", SettingsSnapshot(), exactVoice = name)
            assertEquals(DictionarySpeech.State.UNAVAILABLE, speech.state.value)
        }
        assertEquals(emptyList<String>(), output.spoken)
        speech.speak("Sample", "en", SettingsSnapshot(), exactVoice = "local")
        assertEquals(listOf("local"), selected)
        assertEquals(listOf("Sample"), output.spoken)
        speech.close()
    }

    @Test fun dismissedOrReplacedLookupCannotSpeakAfterAsyncPreparation() = runTest {
        val output = output(true)
        val speech = DictionarySpeech(output, PlaybackFocus.Unmanaged, this) { true }
        speech.speak("one", "en", SettingsSnapshot())
        speech.speak("two", "en", SettingsSnapshot())
        output.completePreparation(0)
        assertEquals(emptyList<String>(), output.spoken)
        output.completePreparation(0)
        assertEquals(listOf("two"), output.spoken)
        speech.speak("three", "en", SettingsSnapshot())
        speech.close()
        output.completePreparation(0)
        assertEquals(listOf("two"), output.spoken)
    }

    @Test fun longTextIsLosslessAndStaleCompletionCannotAdvanceNewLookup() = runTest {
        val output = output()
        val speech = DictionarySpeech(output, PlaybackFocus.Unmanaged, this) { true }
        val text = "a".repeat(2999) + "🌙night"
        speech.speak("old", "en", SettingsSnapshot())
        val old = output.rawQueued.single()
        speech.speak(text, "en", SettingsSnapshot())
        output.sendRawDone(old)
        runCurrent()
        assertEquals("a".repeat(2999), output.spoken.last())
        output.sendRawDone(output.rawQueued.single())
        runCurrent()
        assertEquals("🌙night", output.spoken.last())
        output.sendRawDone(output.rawQueued.single())
        runCurrent()
        assertEquals(DictionarySpeech.State.IDLE, speech.state.value)
        assertEquals(text, output.spoken.drop(1).joinToString(""))
        assertEquals(0, output.cues)
    }

    @Test fun unavailableVoiceDoesNotSpeakWithAnotherVoice() = runTest {
        val output = output()
        val speech = DictionarySpeech(output, PlaybackFocus.Unmanaged, this) { false }
        speech.speak("word", "en", SettingsSnapshot())
        assertEquals(DictionarySpeech.State.UNAVAILABLE, speech.state.value)
        assertEquals(emptyList<String>(), output.spoken)
    }
}
