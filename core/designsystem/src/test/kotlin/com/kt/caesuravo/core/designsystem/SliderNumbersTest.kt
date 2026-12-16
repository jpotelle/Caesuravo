package com.kt.caesuravo.core.designsystem

import com.kt.caesuravo.core.designsystem.component.SliderNumbers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SliderNumbersTest {
    @Test fun decimalStepsAndCommaInput() {
        val speed = SliderNumbers(0.5f..2f, 5, 1)
        assertEquals(1.25f, speed.parse("1,25"))
        assertEquals(0.5f, speed.parse(".5"))
        assertEquals(2f, speed.parse("2"))
        listOf("", "-1", "1.23", "3", "NaN", "1e0", "2.00001", "1,2,5").forEach { assertNull(speed.parse(it)) }
    }

    @Test fun zeroDisablesTheTimerAndTickStartsAtMinimum() {
        val timer = SliderNumbers(0f..120f, 23, 1)
        assertEquals(0f, timer.parse("0"))
        assertNull(timer.parse("17"))
        val offset = SliderNumbers(1f..10f, 2, 1)
        assertEquals(7f, offset.parse("7"))
        assertNull(offset.parse("6"))
    }

    @Test fun displayUnitsRoundTrip() {
        val percent = SliderNumbers(0f..1f, 0, 100)
        assertEquals(0.125f, percent.parse("12.5"))
        val height = SliderNumbers(1.2f..4f, 27, 1)
        assertEquals("1.3", height.format(1.3000001f))
        assertEquals(1.3f, height.parse("1.3"))
    }
}
