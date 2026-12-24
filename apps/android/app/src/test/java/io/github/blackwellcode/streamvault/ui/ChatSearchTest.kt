package io.github.blackwellcode.streamvault.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.blackwellcode.streamvault.chat.ChatIndex

class ChatSearchTest {
    @Test fun jumpLandsThreeSecondsBeforeMessage() {
        assertEquals(97_000L, jumpPositionMs(100.0))
        assertEquals(7_500L, jumpPositionMs(10.5))
    }

    @Test fun noHitCountBeforeTheFirstSearchHasFinished() {
        assertEquals("Searching …", searchCountText(null))
        assertEquals("0 hits", searchCountText(0))
        assertEquals("First ${ChatIndex.SEARCH_LIMIT} hits", searchCountText(ChatIndex.SEARCH_LIMIT))
    }

    @Test fun jumpNeverBeforeStart() {
        assertEquals(0L, jumpPositionMs(1.0))
    }
}
