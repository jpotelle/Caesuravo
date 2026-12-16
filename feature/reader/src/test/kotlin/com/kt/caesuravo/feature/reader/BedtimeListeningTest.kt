package com.kt.caesuravo.feature.reader

import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import androidx.core.view.descendants
import androidx.compose.ui.node.RootForTest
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
                    title = "Test book", chapter = "Chapter 1", onNext = { advances++ },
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
            val top = 58f * host.resources.displayMetrics.density
            touch(80, px = x * 0.35f, py = 2 * y - top)
            assertEquals(if (hasPrevious) 1 else 0, previous)
            touch(80, py = top)
            assertEquals(1, exits)
            assertEquals(0, ends)
            touch(80, px = x * 1.65f, py = top)
            assertEquals(1, ends)
            val label = host.getString(R.string.bedtime_lock)
            fun lockNode(node: SemanticsNode): SemanticsNode? {
                if (node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true) return node
                return node.children.firstNotNullOfOrNull(::lockNode)
            }
            val root = (window.decorView as android.view.ViewGroup).descendants.filterIsInstance<RootForTest>().first()
            val lock = assertNotNull(lockNode(root.semanticsOwner.rootSemanticsNode)).boundsInWindow.center
            touch(80, px = lock.x, py = lock.y)
            assertEquals(1, advances, "Lock must not advance the book")
            main.idleFor(200, TimeUnit.MILLISECONDS)
            touch(80)
            assertEquals(1, advances)
        } finally {
            activity.pause().stop().destroy()
        }
    }
}
