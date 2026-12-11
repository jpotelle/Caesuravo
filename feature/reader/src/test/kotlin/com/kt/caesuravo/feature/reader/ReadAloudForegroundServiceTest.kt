package com.kt.caesuravo.feature.reader

import android.content.Intent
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
