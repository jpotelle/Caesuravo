package com.kt.caesuravo.feature.reader

import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import androidx.core.view.descendants
import androidx.compose.ui.node.RootForTest
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.kt.caesuravo.core.resources.R
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.kt.caesuravo.core.datastore.settings.NarrationSegmentMode
import com.kt.caesuravo.core.datastore.settings.SettingsSnapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h892dp")
class BedtimeListeningTest {
    @Test
    fun bedtimeOverridesOnlyTheSessionMode() {
        val settings = SettingsSnapshot(narrationSegmentMode = NarrationSegmentMode.CONTINUOUS,
            narrationReactionTimeoutSeconds = 25, narrationCompletionSound = false)
        val config = settings.narrationSegmentConfig(bedtime = true)
        assertTrue(config.bedtime)
        assertEquals(NarrationSegmentMode.PARAGRAPH, config.mode)
        assertEquals(25, config.reactionTimeoutSeconds)
        assertFalse(config.completionSound)
        assertEquals(NarrationSegmentMode.CONTINUOUS, settings.narrationSegmentConfig().mode)
        assertFalse(settings.narrationSegmentConfig().bedtime)
    }

    @Test
    fun waitingWindowAcceptsATapButRejectsHeldAndDraggedTouches() = checkTouchControls()

    @Test
    @Config(qualifiers = "w892dp-h412dp-land")
    fun landscapeWindowRetainsTouchControls() = checkTouchControls()

    @Test
    fun reopenedBookWaitsSilentlyAndHasSeparateExitAndEndButtons() = checkTouchControls(idle = true)

    @Test
    fun bedtimeSurvivesReopeningPerBookUntilExplicitExit() {
        val context = RuntimeEnvironment.getApplication()
        val mode = BedtimeBookMode(context)
        mode.open("first")
        assertFalse(mode.enabled.value)
        mode.enable()
        val reopened = BedtimeBookMode(context)
        reopened.open("first")
        assertTrue(reopened.enabled.value)
        assertEquals(null, reopened.reminder)
        val saved = BedtimeSegment("start", NarrationSegmentMode.PARAGRAPHS, 3)
        reopened.save(saved)
        reopened.open("second")
        assertFalse(reopened.enabled.value)
        assertEquals(null, reopened.reminder)
        reopened.enable()
        mode.open("first")
        assertEquals(saved, mode.reminder)
        mode.exit()
        reopened.open("first")
        assertFalse(reopened.enabled.value)
        assertEquals(null, reopened.reminder)
        reopened.open("second")
        assertTrue(reopened.enabled.value)
    }

    @Test
    fun reopenedBookCanPlayPreviousBeforeNext() = checkTouchControls(idle = true, hasPrevious = true)

    @Test
    fun optedInHardwareShortcutsTriggerOnceOnReleaseAndRejectHeldKeys() =
        checkTouchControls(hasPrevious = true, volumeKeys = true)

    @Test
    @Config(qualifiers = "w320dp-h568dp")
    fun narrowPhoneFitsAllControlsAtDoubleTextSize() = checkLayout(2f)

    @Test
    fun nextFillsTheLowerScreenAndNeverMovesDuringPlayback() = checkLayout(1f)

    @Test
    @Config(qualifiers = "w640dp-h320dp-land")
    fun shortLandscapeWindowFitsAllControlsAtDoubleTextSize() = checkLayout(2f)

    private fun checkLayout(fontScale: Float) {
        val initial = measureControls(fontScale, ReadAloudState(), R.string.bedtime_status_ready)
        val preparing = ReadAloudState(active = true, bedtime = true, playWhenReady = true,
            canSkipCurrentSegment = true, recordedSectionMinutes = 125, recordedBookMinutes = 452)
        val paused = preparing.copy(playWhenReady = false)
        val phases = listOf(
            preparing to R.string.reader_bedtime_loading,
            preparing.copy(playing = true) to R.string.reader_bedtime_playing,
            paused to R.string.reader_bedtime_paused,
            paused.copy(awaitingContinuation = true) to R.string.bedtime_status_waiting,
        )
        for ((state, status) in phases) {
            assertEquals(initial, measureControls(fontScale, state, status))
        }
    }

    private fun measureControls(fontScale: Float, state: ReadAloudState, status: Int): List<Rect> {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            val host = activity.get()
            host.setContent {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    BedtimeListeningDialog(
                        state = state,
                        onNext = {}, onPrevious = {}, onRepeat = {}, onTogglePlayback = {},
                        onExitBedtime = {}, onEnd = {},
                    )
                }
            }
            val main = shadowOf(Looper.getMainLooper())
            main.idleFor(200, TimeUnit.MILLISECONDS)
            val view = assertNotNull(ShadowDialog.getLatestDialog()?.window).decorView as android.view.ViewGroup
            val root = view.descendants.filterIsInstance<RootForTest>().first()
            fun nodes(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::nodes)
            return nodes(root.semanticsOwner.rootSemanticsNode).let { tree ->
                assertFalse(tree.any { it.config.contains(SemanticsProperties.VerticalScrollAxisRange) })
                val buttons = tree.filter { it.config.contains(SemanticsActions.OnClick) }
                assertEquals(6, buttons.size)
                fun button(id: Int) = buttons.single { node ->
                    node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == host.getString(id) } == true
                }
                val exit = button(R.string.reader_bedtime_exit)
                val end = button(R.string.reader_bedtime_end)
                assertEquals(host.getString(R.string.bedtime_exit_action), exit.config[SemanticsActions.OnClick].label)
                assertEquals(host.getString(R.string.bedtime_end_action), end.config[SemanticsActions.OnClick].label)
                val previous = button(R.string.reader_bedtime_previous).boundsInWindow
                val repeat = button(R.string.reader_bedtime_repeat).boundsInWindow
                val labels = buttons.flatMap { it.config[SemanticsProperties.Text] }.map { it.text }
                assertTrue(host.getString(status) in labels, "Expected ${host.getString(status)} in $labels")
                val play = button(if (state.playWhenReady) R.string.reader_read_aloud_pause
                    else R.string.reader_read_aloud_play).boundsInWindow
                val next = button(R.string.reader_bedtime_next).boundsInWindow
                assertTrue(exit.boundsInWindow.right < end.boundsInWindow.left)
                assertTrue(exit.boundsInWindow.bottom < previous.top)
                assertTrue(previous.right < repeat.left && repeat.right < play.left)
                assertTrue(play.bottom < next.top)
                assertTrue(next.width > view.width * 0.9f)
                assertTrue(next.top < view.height / 2f && next.bottom > view.height * 0.85f)
                if (view.height > view.width) assertTrue(next.height >= view.height * 0.7f, "Next: $next, screen: ${view.height}")
                val layouts = mutableListOf<TextLayoutResult>()
                nodes(root.semanticsOwner.unmergedRootSemanticsNode).forEach {
                    it.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                }
                assertEquals(7, layouts.size, "Six button labels and one status")
                layouts.forEach { assertFalse(it.hasVisualOverflow, it.layoutInput.text.text) }
                listOf(exit.boundsInWindow, end.boundsInWindow, previous, repeat, play, next)
            }
        } finally {
            activity.pause().stop().destroy()
        }
    }

    private fun checkTouchControls(idle: Boolean = false, hasPrevious: Boolean = false, volumeKeys: Boolean = false) {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            var advances = 0
            var previous = 0
            var exits = 0
            var ends = 0
            val host = activity.get()
            val originalBrightness = host.window.attributes.screenBrightness
            host.setContent {
                BedtimeListeningDialog(
                    state = if (idle) ReadAloudState(canPlayPreviousSegment = hasPrevious) else ReadAloudState(active = true, bedtime = true, awaitingContinuation = true, canPlayPreviousSegment = hasPrevious),
                    volumeKeys = volumeKeys,
                    onNext = { advances++ },
                    onPrevious = { previous++ }, onRepeat = {}, onTogglePlayback = {},
                    onExitBedtime = { exits++ }, onEnd = { ends++ },
                )
            }
            val main = shadowOf(Looper.getMainLooper())
            main.idleFor(200, TimeUnit.MILLISECONDS)
            val dialog = assertNotNull(ShadowDialog.getLatestDialog())
            val window = assertNotNull(dialog.window)
            assertTrue(window.attributes.screenBrightness in 0.01f..0.1f)
            assertEquals(originalBrightness, host.window.attributes.screenBrightness)
            assertEquals(!idle, window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0)
            val x = window.decorView.width / 2f
            val y = window.decorView.height / 2f
            assertTrue(x > 0 && y > 0)
            fun touch(duration: Long, drag: Boolean = false, px: Float = x, py: Float = y) {
                val start = SystemClock.uptimeMillis()
                fun send(action: Int, offset: Float = 0f) {
                    val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, px + offset, py, 0)
                    dialog.dispatchTouchEvent(event)
                    event.recycle()
                }
                send(MotionEvent.ACTION_DOWN)
                if (drag) send(MotionEvent.ACTION_MOVE, x / 2f)
                main.idleFor(duration, TimeUnit.MILLISECONDS)
                send(MotionEvent.ACTION_UP)
                main.idleFor(50, TimeUnit.MILLISECONDS)
            }
            touch(1_000)
            touch(100, drag = true)
            assertEquals(0, advances)
            touch(80)
            assertEquals(1, advances)
            val time = SystemClock.uptimeMillis()
            fun button(key: Int, duration: Long) {
                dialog.dispatchKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_DOWN, key, 0))
                dialog.dispatchKeyEvent(KeyEvent(time, time + duration, KeyEvent.ACTION_UP, key, 0))
            }
            if (volumeKeys) {
                button(KeyEvent.KEYCODE_VOLUME_DOWN, 1000L)
                assertEquals(1, advances)
                button(KeyEvent.KEYCODE_VOLUME_DOWN, 80L)
                button(KeyEvent.KEYCODE_VOLUME_UP, 80L)
                assertEquals(2, advances)
                assertEquals(1, previous)
                return
            }
            val root = (window.decorView as android.view.ViewGroup).descendants.filterIsInstance<RootForTest>().first()
            fun tapButton(label: Int) {
                fun find(node: SemanticsNode): SemanticsNode? {
                    if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == host.getString(label) } == true) return node
                    return node.children.firstNotNullOfOrNull(::find)
                }
                val center = assertNotNull(find(root.semanticsOwner.rootSemanticsNode)).boundsInWindow.center
                touch(80, px = center.x, py = center.y)
            }
            tapButton(R.string.reader_bedtime_previous)
            assertEquals(if (hasPrevious) 1 else 0, previous)
            tapButton(R.string.reader_bedtime_exit)
            assertEquals(1, exits)
            assertEquals(0, ends)
            tapButton(R.string.reader_bedtime_end)
            assertEquals(1, ends)
            assertEquals(1, advances)
            touch(80, px = x * 0.2f, py = y * 1.65f)
            touch(80, px = x * 1.8f, py = y * 1.65f)
            assertEquals(3, advances, "Both lower corners belong to Next")
        } finally {
            activity.pause().stop().destroy()
        }
    }
}
