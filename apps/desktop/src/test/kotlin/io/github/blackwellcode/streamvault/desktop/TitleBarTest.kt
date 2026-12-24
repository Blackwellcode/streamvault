package io.github.blackwellcode.streamvault.desktop

import androidx.compose.ui.graphics.Color
import org.junit.Test
import org.junit.Assert.assertEquals

class TitleBarTest {
    @Test
    fun colorRefSwapsRedAndBlueAndDropsAlpha() {
        assertEquals(0x00332211, colorRef(Color(0xFF112233)))
        assertEquals(0x000000FF, colorRef(Color(0xFFFF0000)))
    }
}
