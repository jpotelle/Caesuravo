package com.kt.caesuravo.feature.reader

import android.content.Intent
import android.media.AudioManager
import org.robolectric.RuntimeEnvironment
import kotlin.test.Test
import kotlin.test.assertEquals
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
