package com.kt.caesuravo.feature.reader

import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.WindowManager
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

    private fun checkTouchControls() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            var advances = 0
            val host = activity.get()
            val originalBrightness = host.window.attributes.screenBrightness
            host.setContent {
                BedtimeListeningDialog(
                    state = ReadAloudState(active = true, bedtime = true, awaitingContinuation = true),
                    title = "Test book", chapter = "Chapter 1", onNext = { advances++ },
                    onPrevious = {}, onRepeat = {}, onTogglePlayback = {}, onEnd = {},
                )
            }
            val main = shadowOf(Looper.getMainLooper())
            main.idleFor(200, TimeUnit.MILLISECONDS)
            val dialog = assertNotNull(ShadowDialog.getLatestDialog())
            val window = assertNotNull(dialog.window)
            assertTrue(window.attributes.screenBrightness in 0.01f..0.1f)
            assertEquals(originalBrightness, host.window.attributes.screenBrightness)
            assertTrue(window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0)
            val x = window.decorView.width / 2f
            val y = window.decorView.height / 2f
            assertTrue(x > 0 && y > 0)
            fun touch(duration: Long, drag: Boolean = false) {
                val start = SystemClock.uptimeMillis()
                fun send(action: Int, offset: Float = 0f) {
                    val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x + offset, y, 0)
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
        } finally {
            activity.pause().stop().destroy()
        }
    }
}
