package io.github.blackwellcode.streamvault.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Throttling of playback position uploads (pure function). */
class ProgressThrottleTest {

    @Test
    fun firstUploadIsAlwaysSent() {
        assertTrue(ProgressThrottle.shouldSend(lastSentAtMs = 0L, nowMs = 1_000L, force = false))
    }

    @Test
    fun uploadWithin15SecondsIsBlocked() {
        assertFalse(ProgressThrottle.shouldSend(lastSentAtMs = 10_000L, nowMs = 24_999L, force = false))
    }

    @Test
    fun uploadAfter15SecondsIsSent() {
        assertTrue(ProgressThrottle.shouldSend(lastSentAtMs = 10_000L, nowMs = 25_000L, force = false))
        assertTrue(ProgressThrottle.shouldSend(lastSentAtMs = 10_000L, nowMs = 25_001L, force = false))
    }

    @Test
    fun forceIgnoresInterval() {
        assertTrue(ProgressThrottle.shouldSend(lastSentAtMs = 10_000L, nowMs = 10_001L, force = true))
    }
}
