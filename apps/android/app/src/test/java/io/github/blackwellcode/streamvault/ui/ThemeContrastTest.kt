package io.github.blackwellcode.streamvault.ui

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class ThemeContrastTest {

    @Test
    fun paletteColorsMeetWcagContrastRequirements() {
        AppTheme.entries.forEach { theme ->
            val palette = theme.palette
            assertContrast(theme, "white on accent", Color.White, palette.accent)
            listOf(
                "text" to palette.text,
                "text2" to palette.text2,
                "textMuted" to palette.textMuted,
                "accentBright" to palette.accentBright,
                "noticeText" to palette.noticeText,
            ).forEach { (name, color) ->
                assertContrast(theme, "$name on surface", color, palette.surface)
                assertContrast(theme, "$name on background", color, palette.background)
            }
            assertContrast(theme, "accentBright on surfaceElevated", palette.accentBright, palette.surfaceElevated)
        }
    }

    @Test
    fun themeKeysAreUniqueAndResolve() {
        assertEquals(AppTheme.Vault, AppTheme.fromKey(null))
        assertEquals(AppTheme.Vault, AppTheme.fromKey("unknown"))
        AppTheme.entries.forEach { theme ->
            assertEquals(theme, AppTheme.fromKey(theme.key))
        }
        assertEquals(AppTheme.entries.size, AppTheme.entries.map { it.key }.toSet().size)
    }

    private fun assertContrast(theme: AppTheme, pair: String, foreground: Color, background: Color) {
        val ratio = contrastRatio(foreground, background)
        assertTrue("${theme.name}: $pair = ${"%.2f".format(java.util.Locale.ROOT, ratio)}", ratio >= 4.5)
    }

    // Computes the relative luminance according to WCAG 2.1.
    private fun relativeLuminance(color: Color): Double {
        fun linearize(channel: Float): Double {
            val value = channel.toDouble()
            return if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
        }

        return 0.2126 * linearize(color.red) + 0.7152 * linearize(color.green) + 0.0722 * linearize(color.blue)
    }

    // Compares the lighter and darker luminance.
    private fun contrastRatio(first: Color, second: Color): Double {
        val firstLuminance = relativeLuminance(first)
        val secondLuminance = relativeLuminance(second)
        val lighter = maxOf(firstLuminance, secondLuminance)
        val darker = minOf(firstLuminance, secondLuminance)
        return (lighter + 0.05) / (darker + 0.05)
    }
}
