package com.kt.caesuravo.feature.reader

import android.content.Context
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import org.robolectric.RuntimeEnvironment
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NarrationProgressStoreTest {
    private lateinit var context: Context
    private lateinit var preferences: android.content.SharedPreferences

    @BeforeTest
    fun clear() {
        context = RuntimeEnvironment.getApplication() as Context
        preferences = context.getSharedPreferences("reader_narration_progress", Context.MODE_PRIVATE)
        preferences.edit().clear().commit()
    }

    @AfterTest
    fun cleanup() {
        preferences.edit().clear().commit()
    }

    @Test
    fun currentPositionPersistsAndFurthestPositionDoesNotRewind() {
        val store = NarrationProgressStore(context)
        store.record("book", "cfi:sentence-5", 5)
        store.record("book", "cfi:sentence-2", 2)

        val reloaded = NarrationProgressStore(context).load("book")
        assertEquals("cfi:sentence-2", reloaded.currentLocator)
        assertEquals(2, reloaded.currentOrder)
        assertEquals("cfi:sentence-5", reloaded.furthestLocator)
        assertEquals(5, reloaded.furthestOrder)
        check(reloaded.lastActivityAt > 0)

        store.record("book", "cfi:sentence-7", 7)
        val advanced = NarrationProgressStore(context).load("book")
        assertEquals("cfi:sentence-7", advanced.currentLocator)
        assertEquals(7, advanced.currentOrder)
        assertEquals("cfi:sentence-7", advanced.furthestLocator)
        assertEquals(7, advanced.furthestOrder)
    }
}
