package com.kt.caesuravo.feature.library

import kotlin.test.Test
import kotlin.test.assertFalse

class OfflineBookDefaultsTest {
    @Test
    fun addingAnOfflineBookDoesNotOptIntoGoodreadsAutomatically() {
        assertFalse(DefaultFetchGoodreads)
    }
}
