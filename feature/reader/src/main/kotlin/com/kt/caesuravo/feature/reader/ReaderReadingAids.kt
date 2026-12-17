package com.kt.caesuravo.feature.reader

import com.kt.caesuravo.core.designsystem.component.NumericSlider
import com.kt.caesuravo.core.designsystem.theme.isMonochromeEink
import com.kt.caesuravo.core.designsystem.tokens.Strokes
import com.kt.caesuravo.core.designsystem.theme.DisplayProfile
import com.kt.caesuravo.core.designsystem.theme.LocalDisplayProfile
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Style
import androidx.compose.runtime.LaunchedEffect
import com.kt.caesuravo.core.designsystem.theme.CaesuravoCircularProgressIndicator
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.kt.caesuravo.core.datastore.settings.FloatSetting
import com.kt.caesuravo.core.datastore.settings.SettingsRegistry
import com.kt.caesuravo.core.designsystem.dialog.ConfirmActionDialog
import com.kt.caesuravo.core.designsystem.dialog.ExpressiveDialogHeader
import com.kt.caesuravo.core.designsystem.dialog.ExpressiveDialogSurface
import com.kt.caesuravo.core.designsystem.tokens.Paddings
import com.kt.caesuravo.core.designsystem.tokens.Radii
import com.kt.caesuravo.core.designsystem.tokens.Sizes
import com.kt.caesuravo.core.designsystem.tokens.Spacing
import com.kt.caesuravo.core.resources.R
import com.kt.caesuravo.reader.api.Footnote
import java.text.DecimalFormat
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** Which page edge a vertical light swipe started on: brightness on the left, warm light on the right. */
internal enum class ReaderEdge { LEFT, RIGHT }

@Composable
internal fun remainingAudioLabel(section: Int, book: Int?): String = when {
    book == null -> stringResource(R.string.recorded_section_remaining, section)
    book < 60 -> stringResource(R.string.recorded_remaining_minutes, section, book)
    else -> stringResource(R.string.recorded_remaining_hours, section, book / 60, book % 60)
}

/** Play/pause, speed, sleep timer and stop for read-aloud, laid out below the reading viewport. */
@Composable
internal fun ReadAloudBar(
    state: ReadAloudState,
    chapterProgress: StateFlow<Float>,
    onTogglePlayback: () -> Unit,
    hasFurthestCheckpoint: Boolean,
    onResumeFromFurthest: () -> Unit,
    onNextSegment: () -> Unit,
    onPreviousSegment: () -> Unit,
    onRepeatSegment: () -> Unit,
    onRateChange: (Float) -> Unit,
    onPitchChange: (Float) -> Unit,
    onCycleSleepTimer: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val adjustment = remember { mutableStateOf<ReadAloudAdjustment?>(null) }
    val toggleAdjustment = { target: ReadAloudAdjustment ->
        adjustment.value = if (adjustment.value == target) null else target
    }
    val sliderModifier = Modifier.padding(horizontal = Paddings.screenHorizontal).padding(top = Spacing.sm)
    Column(modifier = modifier.fillMaxWidth()) {
        ReadAloudChapterProgress(chapterProgress)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(topStart = Radii.extraLarge, topEnd = Radii.extraLarge),
            // Over the page by surface tier, not shadow (design spec); outlined on E-Ink, where tiers don't show.
            color = readingAidSurfaceColor(),
            border = readingAidBorder(),
        ) {
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                state.recordedSectionMinutes?.let { minutes ->
                    Text(
                        text = remainingAudioLabel(minutes, state.recordedBookMinutes),
                        modifier = Modifier.padding(horizontal = Paddings.screenHorizontal, vertical = Spacing.xs),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                if (state.awaitingContinuation) {
                    Text(
                        text = stringResource(R.string.reader_narration_waiting),
                        modifier = Modifier
                            .semantics { liveRegion = LiveRegionMode.Polite }
                            .padding(horizontal = Paddings.screenHorizontal, vertical = Spacing.xs),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                when (adjustment.value) {
                    ReadAloudAdjustment.SPEED -> ReadAloudAdjustmentSlider(
                        label = stringResource(R.string.reader_read_aloud_speed_control),
                        value = state.rate,
                        setting = SettingsRegistry.ReadAloudRate,
                        onValueChangeFinished = onRateChange,
                        modifier = sliderModifier,
                    )
                    ReadAloudAdjustment.PITCH -> ReadAloudAdjustmentSlider(
                        label = stringResource(R.string.reader_read_aloud_pitch_control),
                        value = state.pitch,
                        setting = SettingsRegistry.ReadAloudPitch,
                        onValueChangeFinished = onPitchChange,
                        modifier = sliderModifier,
                    )
                    null -> Unit
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    IconButton(onClick = onPreviousSegment, enabled = state.canPlayPreviousSegment) {
                        Icon(Icons.Outlined.SkipPrevious, contentDescription = stringResource(R.string.reader_narration_previous))
                    }
                    IconButton(onClick = onRepeatSegment, enabled = state.canRepeatSegment) {
                        Icon(Icons.Outlined.Repeat, contentDescription = stringResource(R.string.reader_narration_repeat))
                    }
                    IconButton(onClick = onTogglePlayback) {
                        Icon(
                            imageVector = if (state.playWhenReady) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                            contentDescription = stringResource(
                                if (state.playWhenReady) R.string.reader_read_aloud_pause else R.string.reader_read_aloud_play,
                            ),
                        )
                    }
                    IconButton(onClick = onNextSegment, enabled = state.canPlayNextSegment) {
                        Icon(Icons.Outlined.SkipNext, contentDescription = stringResource(R.string.reader_narration_next))
                    }
                    IconButton(onClick = onStop) {
                        Icon(imageVector = Icons.Outlined.Close, contentDescription = stringResource(R.string.reader_read_aloud_stop))
                    }
                }
                TextButton(
                    onClick = onResumeFromFurthest,
                    enabled = hasFurthestCheckpoint,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) {
                    Text(stringResource(R.string.reader_read_aloud_resume_from_furthest))
                }
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = Paddings.screenHorizontal, vertical = Spacing.sm),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                ) {
                    ReadAloudSettingButton(
                        label = stringResource(R.string.reader_read_aloud_speed_control),
                        value = state.rate.asMultiplier(),
                        selected = adjustment.value == ReadAloudAdjustment.SPEED,
                        onClick = { toggleAdjustment(ReadAloudAdjustment.SPEED) },
                    )
                    ReadAloudSettingButton(
                        label = stringResource(R.string.reader_read_aloud_pitch_control),
                        value = state.pitch.asMultiplier(),
                        selected = adjustment.value == ReadAloudAdjustment.PITCH,
                        onClick = { toggleAdjustment(ReadAloudAdjustment.PITCH) },
                    )
                    val timerState = if (state.sleepTimerMinutes > 0)
                        stringResource(R.string.listen_sleep_on, state.sleepTimerMinutes)
                    else stringResource(R.string.listen_sleep_off)
                    TextButton(onClick = onCycleSleepTimer, modifier = Modifier.semantics {
                        stateDescription = timerState
                    }) {
                        Icon(imageVector = Icons.Outlined.Bedtime, contentDescription = null, modifier = Modifier.size(Sizes.iconSmall))
                        Spacer(modifier = Modifier.width(Spacing.xs))
                        Text(
                            text = if (state.sleepTimerMinutes > 0) {
                                stringResource(R.string.reader_read_aloud_sleep_minutes, state.sleepTimerMinutes)
                            } else {
                                stringResource(R.string.reader_read_aloud_sleep_off)
                            },
                        )
                    }
                }
            }
        }
    }
}

/** Word timing invalidates this small composition, leaving reader chrome and playback controls unchanged. */
@Composable
private fun ReadAloudChapterProgress(chapterProgress: StateFlow<Float>) {
    val progress by chapterProgress.collectAsStateWithLifecycle()
    val progressColor = if (isMonochromeEink()) MaterialTheme.colorScheme.onSurface
        else MaterialTheme.colorScheme.primary
    val trackColor = MaterialTheme.colorScheme.outlineVariant
    Canvas(Modifier.fillMaxWidth().height(2.dp).semantics {
        progressBarRangeInfo = ProgressBarRangeInfo(progress, 0f..1f)
    }) {
        drawRect(trackColor)
        drawRect(progressColor, size = Size(size.width * progress, size.height))
    }
}

/** A labelled slider that snaps to [setting]'s step while dragging and reports the value once, when released. */
@Composable
internal fun ReadAloudAdjustmentSlider(
    label: String,
    value: Float,
    setting: FloatSetting,
    onValueChangeFinished: (Float) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
) {
    val pendingValue = remember(value, setting) { mutableFloatStateOf(value) }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(text = label, style = MaterialTheme.typography.labelLarge)
            Text(text = pendingValue.floatValue.asMultiplier(), style = MaterialTheme.typography.labelLarge)
        }
        subtitle?.let {
            Text(text = it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        NumericSlider(label = label,
            value = pendingValue.floatValue,
            onValueChange = { raw -> pendingValue.floatValue = raw.roundToStep(setting) },
            onValueChangeFinished = { onValueChangeFinished(pendingValue.floatValue) },
            valueRange = setting.range,
            steps = setting.sliderSteps(),
        )
    }
}

@Composable
private fun ReadAloudSettingButton(
    label: String,
    value: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.semantics { this.selected = selected },
        colors = ButtonDefaults.textButtonColors(
            containerColor = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(text = label, style = MaterialTheme.typography.labelSmall)
            Text(text = value, style = MaterialTheme.typography.labelMedium)
        }
    }
}

private enum class ReadAloudAdjustment { SPEED, PITCH }

@Composable
internal fun ReadAloudVoiceMissingDialog(onDismiss: () -> Unit, onOpenSettings: () -> Unit) {
    ConfirmActionDialog(
        onDismissRequest = onDismiss,
        icon = Icons.Outlined.RecordVoiceOver,
        title = stringResource(R.string.reader_read_aloud_voice_missing_title),
        body = stringResource(R.string.reader_read_aloud_voice_missing_body),
        confirmLabel = stringResource(R.string.reader_read_aloud_voice_missing_open),
        dismissLabel = stringResource(R.string.settings_reset_all_cancel),
        onConfirm = onOpenSettings,
    )
}

/** A footnote shown over the page, so reading it doesn't lose the place. */
@Composable
internal fun FootnoteDialog(footnote: Footnote, onDismiss: () -> Unit, onGoToNote: () -> Unit) {
    ExpressiveDialogSurface(onDismissRequest = onDismiss, scrollable = true) {
        ExpressiveDialogHeader(icon = Icons.Outlined.Description, title = stringResource(R.string.reader_footnote_title))
        Text(text = footnote.text, style = MaterialTheme.typography.bodyLarge)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (footnote.href.isNotBlank()) {
                TextButton(onClick = onGoToNote) {
                    Text(stringResource(R.string.reader_footnote_go_to))
                }
            }
            FilledTonalButton(onClick = onDismiss, shape = Radii.buttonShape) {
                Text(stringResource(R.string.reader_footnote_close))
            }
        }
    }
}

/** "Welcome back" when a book is reopened after a while: how long it's been, where the reader was, their last highlight. */
@Composable
internal fun ReturnRecapCard(
    recap: ReaderRecap,
    chapterTitle: String?,
    onDismiss: () -> Unit,
    onReviewWords: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = Paddings.screenHorizontal)
            .clickable(onClick = onDismiss),
        shape = RoundedCornerShape(Radii.large),
        // Over the page by surface tier, not shadow (design spec); outlined on E-Ink, where tiers don't show.
        color = readingAidSurfaceColor(),
        border = readingAidBorder(),
    ) {
        Column(modifier = Modifier.padding(Paddings.card), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(text = stringResource(R.string.reader_return_recap_title), style = MaterialTheme.typography.titleSmall)
            val days = TimeUnit.MILLISECONDS.toDays(recap.awayMillis).toInt()
            Text(
                text = if (days >= 1) {
                    stringResource(R.string.reader_return_recap_days, days)
                } else {
                    stringResource(R.string.reader_return_recap_hours, TimeUnit.MILLISECONDS.toHours(recap.awayMillis).toInt())
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            chapterTitle?.takeIf { it.isNotBlank() }?.let { chapter ->
                Text(text = stringResource(R.string.reader_return_recap_chapter, chapter), style = MaterialTheme.typography.bodyMedium)
            }
            recap.journalText?.let { journal ->
                Text(stringResource(R.string.tools_journal), style = MaterialTheme.typography.labelMedium)
                Text(
                    text = journal,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            recap.highlight?.let { highlight ->
                Text(
                    text = stringResource(R.string.reader_return_recap_highlight, highlight),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (recap.dueWords > 0) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.reader_return_recap_due_words, recap.dueWords),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onReviewWords) {
                        Text(stringResource(R.string.reader_return_recap_review))
                    }
                }
            }
        }
    }
}

/** Unusual words in the chapter on screen, to learn before reading it. Loads when the panel opens. */
@Composable
internal fun WordsPanel(
    state: ChapterWordsState,
    onLoad: () -> Unit,
    onWordClick: (String) -> Unit,
    onSaveWord: (ChapterWord) -> Unit,
) {
    LaunchedEffect(Unit) { onLoad() }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.lg, vertical = Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Text(text = stringResource(R.string.reader_words_title), style = MaterialTheme.typography.titleSmall)
        Text(
            text = stringResource(R.string.reader_words_support),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        when (state) {
            ChapterWordsState.Idle, ChapterWordsState.Loading ->
                CaesuravoCircularProgressIndicator(modifier = Modifier.size(Sizes.iconSmall))
            ChapterWordsState.DictionaryRequired -> Text(
                text = stringResource(R.string.reader_words_dictionary_required),
                style = MaterialTheme.typography.bodyMedium,
            )
            is ChapterWordsState.Ready -> if (state.words.isEmpty()) {
                Text(text = stringResource(R.string.reader_words_empty), style = MaterialTheme.typography.bodyMedium)
            } else {
                LazyColumn(modifier = Modifier.heightIn(max = Sizes.contentMaxWidth)) {
                    items(state.words, key = { it.word }) { word ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { onWordClick(word.word) }
                                    .padding(vertical = Spacing.xs),
                            ) {
                                Text(text = word.word, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = word.definition,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (word.saved) {
                                Icon(
                                    imageVector = Icons.Outlined.Check,
                                    contentDescription = stringResource(R.string.reader_dictionary_saved_to_vocabulary),
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(Spacing.md),
                                )
                            } else {
                                IconButton(onClick = { onSaveWord(word) }) {
                                    Icon(
                                        imageVector = Icons.Outlined.Style,
                                        contentDescription = stringResource(R.string.reader_dictionary_add_to_vocabulary),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The live level while swiping an edge for brightness or warm light. */
@Composable
internal fun LightLevelIndicator(text: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(Radii.full),
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm),
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

private val RateFormat = DecimalFormat("0.##")

/** "1×", "1.5×": how a speed or pitch multiplier reads. */
internal fun Float.asMultiplier(): String = "${RateFormat.format(this)}×"

@Composable
private fun readingAidSurfaceColor(): Color =
    if (isMonochromeEink()) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceContainerHighest

@Composable
private fun readingAidBorder(): BorderStroke? =
    if (LocalDisplayProfile.current == DisplayProfile.E_INK) BorderStroke(Strokes.hairlineEink, MaterialTheme.colorScheme.outline)
    else null
