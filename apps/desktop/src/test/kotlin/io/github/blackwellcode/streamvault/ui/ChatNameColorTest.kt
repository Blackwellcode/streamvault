package io.github.blackwellcode.streamvault.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Name colors in chat: readable on the chat area and consistent per user. */
class ChatNameColorTest {
    private fun contrast(text: Color, background: Color) =
        (text.luminance() + 0.05f) / (background.luminance() + 0.05f)

    @Test fun `every name is readable in every look`() {
        val twitch = listOf("#000000", "#0000FF", "#8B0000", "#FF0000", "#008000", "#8A2BE2", "#1E90FF", "#FFFFFF")
        val names = twitch.map { it to nameColor(it, "alice") } + List(50) { "user$it" to nameColor(null, "user$it") }
        for (theme in AppTheme.entries) for ((what, color) in names) {
            val ratio = contrast(color, theme.palette.surface)
            assertTrue("$what in $theme: $ratio", ratio >= 4.5f)
        }
    }

    @Test fun `bright Twitch colors stay unchanged`() {
        assertEquals(Color(0xFF1E90FF), nameColor("#1E90FF", "alice"))
    }

    @Test fun `a user without a color keeps the same color regardless of letter case`() {
        assertEquals(nameColor(null, "Alice"), nameColor("", "alice"))
        assertTrue(List(50) { nameColor(null, "user$it") }.distinct().size > 4)
    }
}
