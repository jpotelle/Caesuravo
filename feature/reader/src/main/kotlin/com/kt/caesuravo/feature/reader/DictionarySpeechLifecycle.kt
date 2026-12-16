package com.kt.caesuravo.feature.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

@Composable
internal fun rememberDictionarySpeech(word: String?, lookupKind: Any): DictionarySpeech {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val speech = remember(context, owner, scope) {
        val output = AndroidSpeechOutput(context)
        DictionarySpeech(output, AndroidPlaybackFocus(context), scope, output::selectLocalVoice)
    }
    DisposableEffect(speech) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) speech.stop()
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            speech.close()
        }
    }
    DisposableEffect(speech, word, lookupKind) {
        onDispose { speech.stop() }
    }
    return speech
}
