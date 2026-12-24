package io.github.blackwellcode.streamvault.desktop

import org.junit.Assert.assertEquals
import org.junit.Test

class FramelessWindowTest {
    @Test fun `unmaximized content reaches the window edge`() = assertEquals(100, framelessTop(100, maximized = false, frame = 8))

    @Test fun `maximized content starts at the screen edge, even above the primary screen`() =
        assertEquals(-1080, framelessTop(-1088, maximized = true, frame = 8))
}
