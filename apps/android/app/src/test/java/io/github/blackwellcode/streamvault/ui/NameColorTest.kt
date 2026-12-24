package io.github.blackwellcode.streamvault.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NameColorTest {

    @Test
    fun `a bright custom color stays unchanged`() {
        assertEquals(Color(0xFFFF69B4), nameColor("#FF69B4", "Alice"))
    }

    @Test
    fun `dark custom colors are lightened`() {
        assertTrue(nameColor("#000000", "Alice").luminance() >= 0.24f)
        assertTrue(nameColor("#0000FF", "Alice").luminance() >= 0.24f)
    }

    @Test
    fun `without a valid color the user gets a fixed bright color`() {
        val fallback = nameColor(null, "Alice")
        assertEquals(fallback, nameColor("", "Alice"))
        assertEquals(fallback, nameColor("#GGGGGG", "Alice"))
        assertEquals(fallback, nameColor("#FFF", "Alice"))
        assertEquals(fallback, nameColor(null, "ALICE"))
        assertTrue(fallback.luminance() >= 0.24f)
    }

    @Test
    fun `different users get different colors`() {
        val colors = (0 until 20).map { nameColor(null, "user$it") }.toSet()
        assertTrue(colors.size > 1)
    }
}
