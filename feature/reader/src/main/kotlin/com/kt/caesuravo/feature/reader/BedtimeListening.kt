package com.kt.caesuravo.feature.reader

import android.app.Dialog as AndroidDialog
import android.view.KeyEvent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.kt.caesuravo.core.resources.R

private val Amber = Color(0xFFFFCB91)
private val ControlText = Color(0xFFE1DAD1)
private val ControlSurface = Color(0xFF242220)

/** Keep the reader and its playback engine alive. Only the listening window is dimmed. */
@Composable
internal fun BedtimeListeningDialog(
    state: ReadAloudState,
    title: String,
    chapter: String?,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onRepeat: () -> Unit,
    onTogglePlayback: () -> Unit,
    onExitBedtime: () -> Unit,
    onEnd: () -> Unit,
    volumeKeys: Boolean = false,
) {
    Dialog(
        onDismissRequest = onEnd,
        properties = DialogProperties(
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        val dialog = LocalView.current.parent as? DialogWindowProvider
        val window = dialog?.window
        var locked by rememberSaveable { mutableStateOf(false) }
        var confirmUnlock by remember { mutableStateOf(false) }
        val ready = !state.active && !state.expired
        val canAdvance = ready || state.canPlayNextSegment
        val nextKey by rememberUpdatedState(onNext.takeIf { canAdvance })
        val previousKey by rememberUpdatedState(onPrevious.takeIf { state.canPlayPreviousSegment })
        // Install only on this visible dialog. Suppress long presses and key repeats.
        DisposableEffect(dialog, volumeKeys) {
            val host = window?.callback as? AndroidDialog
            if (volumeKeys) {
                host?.setOnKeyListener { _, key, event ->
                    if (key != KeyEvent.KEYCODE_VOLUME_UP && key != KeyEvent.KEYCODE_VOLUME_DOWN) {
                        false
                    } else {
                        if (event.action == KeyEvent.ACTION_UP && !event.isCanceled &&
                            event.eventTime - event.downTime < android.view.ViewConfiguration.getLongPressTimeout()
                        ) {
                            if (key == KeyEvent.KEYCODE_VOLUME_DOWN) nextKey?.invoke() else previousKey?.invoke()
                        }
                        true
                    }
                }
            }
            onDispose { if (volumeKeys) host?.setOnKeyListener(null) }
        }
        val keepAwake = state.playWhenReady || state.awaitingContinuation
        DisposableEffect(window, keepAwake) {
            val brightness = window?.attributes?.screenBrightness
            window?.apply {
                attributes = attributes.apply { screenBrightness = 0.06f }
                if (keepAwake) addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            onDispose {
                window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                if (window != null && brightness != null) {
                    window.attributes = window.attributes.apply { screenBrightness = brightness }
                }
            }
        }
        if (confirmUnlock) {
            AlertDialog(
                onDismissRequest = { confirmUnlock = false },
                title = { Text(stringResource(R.string.bedtime_unlock_question)) },
                confirmButton = {
                    TextButton(onClick = { confirmUnlock = false; locked = false }) {
                        Text(stringResource(R.string.bedtime_unlock))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { confirmUnlock = false }) { Text(stringResource(android.R.string.cancel)) }
                },
            )
        }
        val name = stringResource(R.string.bedtime_pane)
        BoxWithConstraints(
            Modifier.fillMaxSize().background(Color.Black).semantics { paneTitle = name }
                .safeDrawingPadding().padding(12.dp),
        ) {
            val scale = LocalDensity.current.fontScale
            val compact = maxWidth < 340.dp * scale || maxHeight < 330.dp * scale
            val nextHeight = maxOf(140.dp, maxHeight * 0.44f)
            Column(Modifier.fillMaxSize().guardBedtimeTouches(compact), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!compact) Column(Modifier.weight(1f)) {
                        Text(title, color = ControlText, style = MaterialTheme.typography.titleMedium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (!chapter.isNullOrBlank()) {
                            Text(chapter, color = ControlText, style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    BedtimeControl(
                        label = stringResource(if (locked) R.string.bedtime_unlock else R.string.reader_bedtime_exit),
                        action = if (locked) ({ confirmUnlock = true }) else onExitBedtime,
                        modifier = Modifier.weight(if (locked) 2f else 1f),
                        actionLabel = if (locked) null else stringResource(R.string.bedtime_exit_action),
                    )
                    if (!locked) {
                        BedtimeControl(stringResource(R.string.reader_bedtime_end), onEnd, Modifier.weight(1f),
                            actionLabel = stringResource(R.string.bedtime_end_action))
                    }
                }
                // Keep the exit and unlock controls reachable regardless of scroll position.
                Column(
                    modifier = Modifier.weight(1f).fillMaxWidth()
                        .then(if (compact) Modifier.verticalScroll(rememberScrollState()) else Modifier),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(
                        modifier = (if (compact) Modifier.heightIn(min = nextHeight) else Modifier.weight(1f))
                            .fillMaxWidth().clip(RoundedCornerShape(28.dp))
                            .background(Color(0xFF231A13))
                            .then(if (locked) Modifier else Modifier.clickable(
                                enabled = canAdvance, role = Role.Button,
                                onClickLabel = stringResource(if (ready) R.string.reader_bedtime_ready else R.string.reader_narration_next),
                            ) { if (!locked) onNext() }),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(stringResource(if (locked) R.string.bedtime_locked else R.string.reader_bedtime_next),
                            style = if (compact) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.displayLarge,
                            fontWeight = FontWeight.Bold,
                            color = if (canAdvance) Amber else ControlText.copy(alpha = 0.5f))
                        Text(
                            stringResource(when {
                                ready -> R.string.reader_bedtime_ready
                                state.awaitingContinuation -> R.string.reader_narration_waiting
                                state.playing -> R.string.reader_bedtime_playing
                                state.playWhenReady -> R.string.reader_bedtime_loading
                                else -> R.string.reader_bedtime_paused
                            }),
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.padding(horizontal = 8.dp),
                            color = ControlText, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge,
                        )
                        state.recordedSectionMinutes?.let { minutes ->
                            Text(remainingAudioLabel(minutes, state.recordedBookMinutes),
                                color = ControlText, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    if (compact) {
                        Text(title, color = ControlText, style = MaterialTheme.typography.titleMedium)
                        if (!chapter.isNullOrBlank()) Text(chapter, color = ControlText, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (!locked) {
                        val playLabel = stringResource(if (state.playWhenReady) R.string.reader_read_aloud_pause
                            else R.string.reader_read_aloud_play)
                        if (compact) {
                            BedtimeControl(playLabel, onTogglePlayback, Modifier.fillMaxWidth())
                            BedtimeControl(stringResource(R.string.reader_bedtime_previous), onPrevious,
                                Modifier.fillMaxWidth(), state.canPlayPreviousSegment)
                            BedtimeControl(stringResource(R.string.reader_bedtime_repeat), onRepeat,
                                Modifier.fillMaxWidth(), state.canRepeatSegment)
                            BedtimeControl(stringResource(R.string.bedtime_lock), { locked = true }, Modifier.fillMaxWidth())
                        } else Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            BedtimeControl(stringResource(R.string.reader_bedtime_previous), onPrevious,
                                Modifier.weight(1f), state.canPlayPreviousSegment)
                            IconButton(onClick = { locked = true }) {
                                Icon(Icons.Outlined.Lock, stringResource(R.string.bedtime_lock), tint = ControlText)
                            }
                            BedtimeControl(stringResource(R.string.reader_bedtime_repeat), onRepeat,
                                Modifier.weight(1f), state.canRepeatSegment)
                            BedtimeControl(playLabel, onTogglePlayback, Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BedtimeControl(label: String, action: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, actionLabel: String? = null,
) {
    Box(
        modifier = modifier.heightIn(min = 64.dp).clip(RoundedCornerShape(16.dp))
            .background(ControlSurface).clickable(enabled = enabled, role = Role.Button, onClickLabel = actionLabel, onClick = action)
            .padding(horizontal = 8.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (enabled) ControlText else ControlText.copy(alpha = 0.5f),
            textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
    }
}


// Cancel the entire touch sequence before child buttons see an accidental release.
// Keyboard and accessibility activations still use the buttons' normal click actions.
private fun Modifier.guardBedtimeTouches(scrollable: Boolean) = pointerInput(scrollable) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val start = down.position
        val startTime = down.uptimeMillis
        var rejected = false
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val point = event.changes.singleOrNull()
            if (point == null || point.id != down.id ||
                point.uptimeMillis - startTime >= viewConfiguration.longPressTimeoutMillis ||
                (point.position - start).getDistance() > viewConfiguration.touchSlop
            ) rejected = true
            // Leave movement to the scroll container, but never let a drag end in a button click.
            if (rejected) event.changes.forEach { if (!scrollable || !it.pressed) it.consume() }
        } while (event.changes.any { it.pressed })
    }
}
