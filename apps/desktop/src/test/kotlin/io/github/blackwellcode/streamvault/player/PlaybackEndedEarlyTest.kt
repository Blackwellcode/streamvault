package io.github.blackwellcode.streamvault.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.blackwellcode.streamvault.desktop.player.PlaybackState

class PlaybackEndedEarlyTest {
    @Test fun detectsEarlyEnd() {
        assertTrue(PlaybackState(positionMs = 100_000, durationMs = 600_000, ended = true).endedEarly())
    }

    @Test fun ignoresRealEndAndThreshold() {
        assertFalse(PlaybackState(positionMs = 540_000, durationMs = 600_000, ended = true).endedEarly())
        // A remainder of exactly END_MARGIN_MS counts as the end; one millisecond more counts as early.
        assertTrue(PlaybackState(positionMs = 539_999, durationMs = 600_000, ended = true).endedEarly())
    }

    @Test fun ignoresZeroNotEndedAndUnknownDuration() {
        assertFalse(PlaybackState(positionMs = 0, durationMs = 600_000, ended = true).endedEarly())
        assertFalse(PlaybackState(positionMs = 100_000, durationMs = 600_000).endedEarly())
        assertFalse(PlaybackState(positionMs = 100_000, durationMs = 0, ended = true).endedEarly())
    }
}
