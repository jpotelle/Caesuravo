package com.kt.caesuravo.feature.reader

import androidx.compose.runtime.Immutable

/** What the Read Aloud panel needs to choose an engine and a voice: the options and the ways to change them. */
@Immutable
internal class ReadAloudVoiceControls(
    val customListening: Boolean,
    val onCustomListening: (Boolean) -> Unit,
    val onSegmentMode: (com.kt.caesuravo.core.datastore.settings.NarrationSegmentMode) -> Unit,
    val onSegmentSize: (Int) -> Unit,
    val voices: List<SpeechVoiceOption>,
    val engines: List<SpeechEngineOption>,
    val onLoad: () -> Unit,
    val onPreview: () -> Unit,
    val onVoiceChange: (String) -> Unit,
    val onEngineChange: (String) -> Unit,
    val pronunciations: List<SpeechPronunciation>,
    val onSavePronunciation: (String, String) -> Unit,
    val onRemovePronunciation: (String) -> Unit,
    val onNextSegment: () -> Unit,
    val onPreviousSegment: () -> Unit,
    val onRepeatSegment: () -> Unit,
)
