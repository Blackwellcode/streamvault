package io.github.blackwellcode.streamvault.desktop

import org.junit.Assert.assertEquals
import org.junit.Test

class BorderlessFullscreenTest {
    private val wsVisible = 0x10000000
    private val wsClipChildren = 0x02000000
    private val wsCaption = 0x00C00000
    private val wsThickFrame = 0x00040000
    private val wsSysMenu = 0x00080000
    private val wsMinMaxBox = 0x00030000

    @Test
    fun removesFrameAndTitleBar() {
        val decorated = wsVisible or wsClipChildren or wsCaption or wsThickFrame or wsSysMenu or wsMinMaxBox
        assertEquals(wsVisible or wsClipChildren, borderlessStyle(decorated))
    }

    @Test
    fun keepsStyleWithoutFrame() {
        assertEquals(wsVisible, borderlessStyle(wsVisible))
    }
}
