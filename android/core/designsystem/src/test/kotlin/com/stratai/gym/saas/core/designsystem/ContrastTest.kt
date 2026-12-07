package com.stratai.gym.saas.core.designsystem

import androidx.compose.ui.graphics.Color
import kotlin.math.pow
import org.junit.Assert.assertTrue
import org.junit.Test

/** WCAG 2.x contrast ratios for the text pairs the theme relies on; normal text needs at least 4.5:1. */
class ContrastTest {
    private fun channel(value: Float): Double {
        val v = value.toDouble()
        return if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    }

    private fun luminance(c: Color) = 0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)

    private fun ratio(a: Color, b: Color): Double {
        val (hi, lo) = luminance(a).let { x -> luminance(b).let { y -> maxOf(x, y) to minOf(x, y) } }
        return (hi + 0.05) / (lo + 0.05)
    }

    private fun assertReadable(name: String, background: Color, foreground: Color) {
        val value = ratio(background, foreground)
        assertTrue("$name contrast is $value, expected at least 4.5", value >= 4.5)
    }

    @Test
    fun `light scheme text pairs are readable`() = with(LightColors) {
        assertReadable("primary", primary, onPrimary)
        assertReadable("primaryContainer", primaryContainer, onPrimaryContainer)
        assertReadable("secondary", secondary, onSecondary)
        assertReadable("secondaryContainer", secondaryContainer, onSecondaryContainer)
        assertReadable("tertiary", tertiary, onTertiary)
        assertReadable("error", error, onError)
        assertReadable("errorContainer", errorContainer, onErrorContainer)
        assertReadable("background", background, onBackground)
        assertReadable("surface", surface, onSurface)
        assertReadable("surfaceVariant", surfaceVariant, onSurfaceVariant)
    }

    @Test
    fun `dark scheme text pairs are readable`() = with(DarkColors) {
        assertReadable("primary", primary, onPrimary)
        assertReadable("primaryContainer", primaryContainer, onPrimaryContainer)
        assertReadable("secondary", secondary, onSecondary)
        assertReadable("secondaryContainer", secondaryContainer, onSecondaryContainer)
        assertReadable("tertiary", tertiary, onTertiary)
        assertReadable("error", error, onError)
        assertReadable("errorContainer", errorContainer, onErrorContainer)
        assertReadable("background", background, onBackground)
        assertReadable("surface", surface, onSurface)
        assertReadable("surfaceVariant", surfaceVariant, onSurfaceVariant)
    }

    @Test
    fun `status colors carry readable text`() {
        assertReadable("success", BrandColors.success, BrandColors.onSuccess)
        assertReadable("warning", BrandColors.warning, BrandColors.onWarning)
    }
}
