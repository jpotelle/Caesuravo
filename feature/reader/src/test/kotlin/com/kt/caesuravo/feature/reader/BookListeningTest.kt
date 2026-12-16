package com.kt.caesuravo.feature.reader

import com.kt.caesuravo.core.datastore.settings.NarrationSegmentMode
import com.kt.caesuravo.core.datastore.settings.SettingsSnapshot
import kotlin.test.Test
import kotlin.test.assertEquals

class BookListeningTest {
    @Test fun overridesOnlyListeningFieldsAndRetainsGlobalTimeout() {
        val saved = SettingsSnapshot(readAloudVoiceName = "local", readAloudRate = 1.2f,
            narrationSegmentMode = NarrationSegmentMode.PARAGRAPHS, narrationParagraphCount = 3)
        val global = SettingsSnapshot(narrationReactionTimeoutSeconds = 30, narrationCompletionSound = false)
        val actual = global.withListening(saved.forBook(18))
        assertEquals(saved.copy(narrationReactionTimeoutSeconds = 30, narrationCompletionSound = false), actual)
        assertEquals(3, actual.narrationSegmentConfig(true).paragraphCount)
        assertEquals(global, global.withListening(null))
    }

    @Test fun invalidSavedValuesCannotDisablePlayback() {
        val global = SettingsSnapshot()
        val local = global.forBook(1).copy(rate = 0f, pitch = Float.NaN, segment = "UNKNOWN", paragraphs = -1)
        assertEquals(global.copy(narrationParagraphCount = 1), global.withListening(local))
    }
}
