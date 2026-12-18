package com.kt.caesuravo.feature.reader

import android.app.Dialog as AndroidDialog
import android.view.KeyEvent
import android.view.WindowManager
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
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
        val name = stringResource(R.string.bedtime_pane)
        BoxWithConstraints(
            Modifier.fillMaxSize().background(Color.Black).semantics { paneTitle = name }
                .safeDrawingPadding().padding(8.dp),
        ) {
            // Only the available window determines the targets. Changing labels, audio source or
            // playback state must never move the edge of Next under a listener's finger.
            val rowHeight = (maxHeight * 0.09f).coerceIn(48.dp, 64.dp)
            val gap = Arrangement.spacedBy(8.dp)
            Column(Modifier.fillMaxSize().guardBedtimeTouches(), verticalArrangement = gap) {
                Row(Modifier.fillMaxWidth().height(rowHeight), horizontalArrangement = gap) {
                    BedtimeControl(R.string.reader_bedtime_exit, onExitBedtime, Modifier.weight(1f),
                        actionLabel = stringResource(R.string.bedtime_exit_action))
                    BedtimeControl(R.string.reader_bedtime_end, onEnd, Modifier.weight(1f),
                        actionLabel = stringResource(R.string.bedtime_end_action))
                }
                Row(Modifier.fillMaxWidth().height(rowHeight), horizontalArrangement = gap) {
                    BedtimeControl(R.string.reader_bedtime_previous, onPrevious, Modifier.weight(1f),
                        enabled = state.canPlayPreviousSegment)
                    BedtimeControl(R.string.reader_bedtime_repeat, onRepeat, Modifier.weight(1f),
                        enabled = state.canRepeatSegment)
                    BedtimeControl(
                        if (state.playWhenReady) R.string.reader_read_aloud_pause else R.string.reader_read_aloud_play,
                        onTogglePlayback, Modifier.weight(1f),
                    )
                }
                Column(
                    modifier = Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(20.dp))
                        .background(Color(0xFF231A13))
                        .clickable(
                            enabled = canAdvance, role = Role.Button,
                            onClickLabel = stringResource(if (ready) R.string.reader_bedtime_ready else R.string.reader_narration_next),
                            onClick = onNext,
                        ).padding(horizontal = 8.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        stringResource(R.string.reader_bedtime_next),
                        modifier = Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.displayLarge, fontWeight = FontWeight.Bold,
                        autoSize = TextAutoSize.StepBased(minFontSize = 16.sp, maxFontSize = 64.sp),
                        maxLines = 1, lineHeight = 1.15.em,
                        color = if (canAdvance) Amber else ControlText.copy(alpha = 0.5f),
                    )
                    Text(
                        stringResource(when {
                            ready -> R.string.bedtime_status_ready
                            state.awaitingContinuation -> R.string.bedtime_status_waiting
                            state.playing -> R.string.reader_bedtime_playing
                            state.playWhenReady -> R.string.reader_bedtime_loading
                            else -> R.string.reader_bedtime_paused
                        }),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = ControlText, style = MaterialTheme.typography.bodyLarge,
                        autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 16.sp),
                        maxLines = 1, lineHeight = 1.2.em,
                    )
                }
            }
        }
    }
}

@Composable
private fun BedtimeControl(
    @StringRes label: Int,
    action: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    actionLabel: String? = null,
) {
    Box(
        modifier = modifier.fillMaxHeight().clip(RoundedCornerShape(16.dp))
            .background(ControlSurface).clickable(enabled = enabled, role = Role.Button, onClickLabel = actionLabel, onClick = action)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(label), color = if (enabled) ControlText else ControlText.copy(alpha = 0.5f),
            textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium,
            autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 18.sp),
            maxLines = 1, lineHeight = 1.2.em,
        )
    }
}

// Cancel the entire touch sequence before child buttons see an accidental release.
// Keyboard and accessibility activations still use the buttons' normal click actions.
private fun Modifier.guardBedtimeTouches() = pointerInput(Unit) {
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
            if (rejected) event.changes.forEach { it.consume() }
        } while (event.changes.any { it.pressed })
    }
}
