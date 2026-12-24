package io.github.blackwellcode.streamvault.desktop.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SeekGuardTest {
    private var now = 0L
    private val guard = SeekGuard { now }

    @Test fun withoutSeekEveryPositionCounts() {
        assertTrue(guard.accepts(0))
        assertTrue(guard.accepts(90_000))
    }

    @Test fun oldPositionIsIgnoredUntilTargetIsReached() {
        guard.begin(60_000)
        assertFalse(guard.accepts(10_000))
        assertTrue(guard.accepts(58_500)) // Keyframe just before the target
        assertTrue(guard.accepts(10_000)) // Target was reached; from here on everything counts
    }

    @Test fun guardExpiresWhenSeekNeverArrives() {
        guard.begin(60_000)
        now = SeekGuard.SEEK_TIMEOUT_MS - 1
        assertFalse(guard.accepts(10_000))
        now = SeekGuard.SEEK_TIMEOUT_MS
        assertTrue(guard.accepts(10_000))
    }

    @Test fun clearEndsTheWait() {
        guard.begin(60_000, SeekGuard.START_TIMEOUT_MS)
        guard.clear()
        assertTrue(guard.accepts(0))
    }
}
