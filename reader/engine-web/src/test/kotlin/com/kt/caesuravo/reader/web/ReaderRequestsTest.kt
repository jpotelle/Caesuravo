package com.kt.caesuravo.reader.web

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ReaderRequestsTest {
    @Test
    fun rendererLossReleasesReentrantWaitersAndRejectsNewCalls() = runBlocking {
        val requests = ReaderRequests<String>()
        val replies = mutableListOf<String?>()
        repeat(3) {
            val (id, result) = requireNotNull(requests.begin())
            launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                replies += result.await()
                requests.remove(id)
                assertNull(requests.begin())
            }
        }
        requests.disconnect()
        requests.reply(1, "late")
        requests.disconnect()
        assertFalse(requests.connected)
        assertEquals(listOf(null, null, null), replies)
    }

    @Test
    fun cancelledNavigationCannotConsumeNewReply() = runBlocking {
        val requests = ReaderRequests<String>()
        val (old, expired) = requireNotNull(requests.begin())
        requests.remove(old)
        val (id, active) = requireNotNull(requests.begin())
        requests.reply(old, "late")
        assertFalse(expired.isCompleted)
        assertFalse(active.isCompleted)
        requests.reply(id, "current")
        requests.disconnect()
        assertEquals("current", active.await())
    }
}
