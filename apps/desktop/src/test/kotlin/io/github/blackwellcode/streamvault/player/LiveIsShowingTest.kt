package io.github.blackwellcode.streamvault.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveIsShowingTest {
    private fun state(phase: LivePhase) = LiveUiState(key = "a", phase = phase)

    @Test fun runningOrStartingChannelIsNotReopened() {
        for (phase in listOf(LivePhase.Playing("u"), LivePhase.Waiting(3), LivePhase.Reconnecting(1, 2))) {
            assertTrue("$phase", state(phase).isShowing("a"))
            assertFalse("$phase", state(phase).isShowing("b"))
        }
    }

    @Test fun endedChannelIsReopened() {
        for (phase in listOf(LivePhase.Idle, LivePhase.Offline, LivePhase.GaveUp, LivePhase.Refused(true), LivePhase.LoggedOut)) {
            assertFalse("$phase", state(phase).isShowing("a"))
        }
    }
}
