package com.kt.caesuravo.core.designsystem

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.kt.caesuravo.core.designsystem.theme.ColorSchemes
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** WCAG AA (4.5:1) for text roles on every app colour scheme, so low-vision readability cannot regress silently. */
class ColorContrastTest {
    private val schemes: Map<String, ColorScheme> = mapOf(
        "light" to ColorSchemes.light,
        "dark" to ColorSchemes.dark,
        "softerDark" to ColorSchemes.softerDark,
        "trueBlack" to ColorSchemes.trueBlack,
        "eInk" to ColorSchemes.eInk,
    )

    @Test
    fun `text roles meet AA contrast on every surface tier`() {
        for ((name, scheme) in schemes) {
            val surfaces = listOf(scheme.background, scheme.surface, scheme.surfaceContainerLowest,
                scheme.surfaceContainerLow, scheme.surfaceContainer, scheme.surfaceContainerHigh,
                scheme.surfaceContainerHighest)
            for (surface in surfaces) {
                for (text in listOf(scheme.onSurface, scheme.onBackground, scheme.onSurfaceVariant)) {
                    assertAa(name, text, surface)
                }
            }
        }
    }

    @Test
    fun `filled and container roles meet AA contrast`() {
        for ((name, scheme) in schemes) {
            listOf(
                scheme.onPrimary to scheme.primary, scheme.onSecondary to scheme.secondary,
                scheme.onTertiary to scheme.tertiary, scheme.onError to scheme.error,
                scheme.onPrimaryContainer to scheme.primaryContainer,
                scheme.onSecondaryContainer to scheme.secondaryContainer,
                scheme.onTertiaryContainer to scheme.tertiaryContainer,
                scheme.onErrorContainer to scheme.errorContainer,
                scheme.onSurfaceVariant to scheme.surfaceVariant,
            ).forEach { (text, fill) -> assertAa(name, text, fill) }
        }
    }

    @Test
    fun `primary and error accents are readable as text on the page surface`() {
        for ((name, scheme) in schemes) {
            assertAa(name, scheme.primary, scheme.surface)
            assertAa(name, scheme.error, scheme.surface)
        }
    }

    private fun assertAa(scheme: String, text: Color, fill: Color) {
        val ratio = (maxOf(text.luminance(), fill.luminance()) + 0.05f) / (minOf(text.luminance(), fill.luminance()) + 0.05f)
        assertTrue(ratio >= 4.5f, "$scheme: $text on $fill is $ratio:1")
    }
}
