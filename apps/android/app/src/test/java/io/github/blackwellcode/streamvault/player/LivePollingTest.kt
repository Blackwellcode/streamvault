package io.github.blackwellcode.streamvault.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks all combinations of playback and app visibility for keep-alive and chat. */
class LivePollingTest {
    @Test
    fun onlyPausedInBackgroundStopsThePolls() {
        assertTrue(LivePolling.pollsAllowed(playbackRunning = true, foreground = true))
        assertTrue(LivePolling.pollsAllowed(playbackRunning = true, foreground = false))
        assertTrue(LivePolling.pollsAllowed(playbackRunning = false, foreground = true))
        assertFalse(LivePolling.pollsAllowed(playbackRunning = false, foreground = false))
    }

    @Test
    fun chatRunsOnlyWhileVisible() {
        assertTrue(LivePolling.chatAllowed(foreground = true))
        assertFalse(LivePolling.chatAllowed(foreground = false))
    }
}
