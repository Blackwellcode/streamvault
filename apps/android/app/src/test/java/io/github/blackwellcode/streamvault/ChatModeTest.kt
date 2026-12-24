package io.github.blackwellcode.streamvault

import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.blackwellcode.streamvault.ui.ChatMode
import io.github.blackwellcode.streamvault.ui.ChatModeSlot
import io.github.blackwellcode.streamvault.ui.chatModeOf
import io.github.blackwellcode.streamvault.ui.toggled

class ChatModeTest {

    @Test
    fun missingValueUsesOverlay() {
        assertEquals(ChatMode.Overlay, chatModeOf(null, ChatModeSlot.LowLandscape))
        assertEquals(ChatMode.Overlay, chatModeOf(null, ChatModeSlot.Wide))
    }

    @Test
    fun unknownValueUsesSlotDefault() {
        assertEquals(ChatMode.Overlay, chatModeOf("fullscreen", ChatModeSlot.LowLandscape))
        assertEquals(ChatMode.Overlay, chatModeOf("", ChatModeSlot.Wide))
    }

    @Test
    fun formerSideColumnBecomesOverlay() {
        assertEquals(ChatMode.Overlay, chatModeOf("Page", ChatModeSlot.Wide))
        assertEquals(ChatMode.Overlay, chatModeOf("Page", ChatModeSlot.LowLandscape))
    }

    @Test
    fun storedValueWins() {
        assertEquals(ChatMode.Off, chatModeOf("Off", ChatModeSlot.LowLandscape))
        assertEquals(ChatMode.Off, chatModeOf("Off", ChatModeSlot.Wide))
    }

    @Test
    fun toggleSwitchesBetweenOverlayAndOff() {
        assertEquals(ChatMode.Off, ChatMode.Overlay.toggled())
        assertEquals(ChatMode.Overlay, ChatMode.Off.toggled())
    }
}
