package io.github.blackwellcode.streamvault

import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.blackwellcode.streamvault.ui.WindowLayout
import io.github.blackwellcode.streamvault.ui.windowLayoutOf

class WindowLayoutTest {

    @Test
    fun coverDisplayPortraitIsNarrow() {
        assertEquals(WindowLayout.Narrow, windowLayoutOf(443, 701))
    }

    @Test
    fun coverDisplayLandscapeIsLowLandscape() {
        assertEquals(WindowLayout.LowLandscape, windowLayoutOf(701, 443))
    }

    @Test
    fun innerDisplayLandscapeIsWide() {
        assertEquals(WindowLayout.Wide, windowLayoutOf(870, 657))
    }

    @Test
    fun innerDisplayPortraitIsWide() {
        assertEquals(WindowLayout.Wide, windowLayoutOf(657, 870))
    }

    @Test
    fun justBelowWidthIsNarrow() {
        assertEquals(WindowLayout.Narrow, windowLayoutOf(599, 800))
    }

    @Test
    fun lowHeightWinsOverWidth() {
        assertEquals(WindowLayout.LowLandscape, windowLayoutOf(600, 479))
    }

    @Test
    fun wideWithEnoughHeightIsWide() {
        assertEquals(WindowLayout.Wide, windowLayoutOf(840, 600))
    }
}
