package io.github.blackwellcode.streamvault.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ChatSearchTest {
    @Test fun jumpLandsThreeSecondsBeforeMessage() {
        assertEquals(97_000L, jumpPositionMs(100.0))
        assertEquals(7_500L, jumpPositionMs(10.5))
    }

    @Test fun jumpNeverBeforeStart() {
        assertEquals(0L, jumpPositionMs(1.0))
    }
}
