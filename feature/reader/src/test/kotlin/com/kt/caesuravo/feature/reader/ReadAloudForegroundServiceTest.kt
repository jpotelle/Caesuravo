package com.kt.caesuravo.feature.reader

import android.content.Intent
import android.media.AudioManager
import org.robolectric.RuntimeEnvironment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ReadAloudForegroundServiceTest {
    @Test
    @Config(sdk = [34])
    fun abandonedAudioFocusCannotInterruptNewPlayback() {
        val app = RuntimeEnvironment.getApplication()
        val audio = shadowOf(app.getSystemService(AudioManager::class.java))
        val focus = AndroidPlaybackFocus(app)
        val events = mutableListOf<PlaybackFocusEvent>()
        assertTrue(focus.request { events += it })
        val old = audio.lastAudioFocusRequest
        assertTrue(old.audioFocusRequest.willPauseWhenDucked())
        focus.abandon()
        assertTrue(focus.request { events += it })
        val current = audio.lastAudioFocusRequest
        requireNotNull(old.listener).onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertTrue(events.isEmpty())
        requireNotNull(current.listener).onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        requireNotNull(current.listener).onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(listOf(PlaybackFocusEvent.LOST_TEMPORARILY, PlaybackFocusEvent.REGAINED), events)
        focus.abandon()
    }

    @Test
    @Config(sdk = [34])
    fun disconnectDuringAnInterruptionRequiresExplicitPlayback() {
        val app = RuntimeEnvironment.getApplication()
        val audio = shadowOf(app.getSystemService(AudioManager::class.java))
        val manager = NarrationSessionManager(
            CoroutineScope(Dispatchers.Unconfined), { ReadAloudPlayerTest.FakeOutput() },
            { AndroidPlaybackFocus(app) }, {}, {},
        )
        val session = manager.attach({ ReadAloudPlayerTest.notificationTestEngine() }, {}, { _, _ -> })
        try {
            session.start(1f, 1f, "")
            assertTrue(session.state.value.playing)
            val listener = requireNotNull(audio.lastAudioFocusRequest.listener)
            listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
            assertFalse(session.state.value.playing)

            // A call is still in progress when the headphones disconnect.
            app.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
            shadowOf(android.os.Looper.getMainLooper()).idle()
            listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
            assertFalse(session.state.value.playing)
            session.play()
            assertTrue(session.state.value.playing)
        } finally {
            session.release()
        }
    }

    @Test
    fun oldPlayNotificationCannotResumeANewSession() {
        val service = Robolectric.buildService(ReadAloudForegroundService::class.java).get()
        service.narration = NarrationSessionManager(
            CoroutineScope(Dispatchers.Unconfined), { ReadAloudPlayerTest.FakeOutput() },
            { PlaybackFocus.Unmanaged }, {}, {},
        )
        val session = service.narration.attach({ ReadAloudPlayerTest.notificationTestEngine() }, {}, { _, _ -> })
        fun startAndPause(startId: Int): android.app.PendingIntent {
            session.start(1f, 1f, "")
            assertTrue(session.state.value.playing)
            val pause = ReadAloudForegroundService.commandIntent(service, session.id, ReadAloudCommand.PAUSE)
            service.onStartCommand(pause, 0, startId)
            assertFalse(session.state.value.playing)
            return shadowOf(service).lastForegroundNotification.actions[1].actionIntent
        }
        try {
            val oldPlay = startAndPause(1)
            session.stop()
            val currentPlay = startAndPause(2)
            // Read both pending intents after the new notification has been posted.
            // FLAG_UPDATE_CURRENT must not replace an old action with the new session ID.
            service.onStartCommand(shadowOf(oldPlay).savedIntent, 0, 3)
            assertFalse(session.state.value.playing)
            service.onStartCommand(shadowOf(currentPlay).savedIntent, 0, 4)
            assertTrue(session.state.value.playing)
        } finally {
            session.release()
        }
    }

    @Test
    fun unownedForegroundStartIsPromotedBeforeItStops() {
        val service = Robolectric.buildService(ReadAloudForegroundService::class.java).get()
        service.narration = NarrationSessionManager(
            CoroutineScope(Dispatchers.Unconfined), { ReadAloudPlayerTest.FakeOutput() },
            { PlaybackFocus.Unmanaged }, {}, {},
        )

        assertEquals(android.app.Service.START_NOT_STICKY, service.onStartCommand(Intent(), 0, 1))
        val shadow = shadowOf(service)
        assertNotNull(shadow.lastForegroundNotification)
        assertTrue(shadow.isStoppedBySelf)
        assertEquals(null, service.narration.serviceState.value)
    }
}
