package io.github.blackwellcode.streamvault.ui

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

class LogoTest {
    @Test
    fun markIsSquareAndHasWheelRingAndPlay() {
        val mark = vaultMark(Color.White)
        assertEquals(mark.viewportWidth, mark.viewportHeight)
        assertEquals(3, mark.root.size)
    }
}
