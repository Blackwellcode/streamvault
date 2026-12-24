package io.github.blackwellcode.streamvault.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Backoff of the network-error retries in the VOD player (pure calculation logic). */
class NetworkRetryTest {

    @Test
    fun backoffIsTwoFourEightSeconds() {
        assertEquals(2_000L, NetworkRetry.delayMsFor(0))
        assertEquals(4_000L, NetworkRetry.delayMsFor(1))
        assertEquals(8_000L, NetworkRetry.delayMsFor(2))
    }

    @Test
    fun onlyThreeAttemptsAreAllowed() {
        assertEquals(3, NetworkRetry.MAX_ATTEMPTS)
        assertNull(NetworkRetry.delayMsFor(NetworkRetry.MAX_ATTEMPTS))
        assertNull(NetworkRetry.delayMsFor(NetworkRetry.MAX_ATTEMPTS + 1))
    }

    @Test
    fun negativeAttemptHasNoDelay() {
        assertNull(NetworkRetry.delayMsFor(-1))
    }

    @Test
    fun flappingStreamKeepsCountingDespiteReadyEvents() {
        val retry = NetworkRetry()
        retry.onReady(0)
        assertEquals(2_000L, retry.onError(1_000))
        retry.onReady(1_100)
        assertEquals(4_000L, retry.onError(2_000))
        retry.onReady(2_100)
        assertEquals(8_000L, retry.onError(3_000))
        retry.onReady(3_100)
        assertNull(retry.onError(4_000))
    }

    @Test
    fun tenSecondsOfStablePlaybackResetTheCounter() {
        val retry = NetworkRetry()
        retry.onReady(0)
        assertEquals(2_000L, retry.onError(1_000))
        retry.onReady(1_100)

        assertEquals(2_000L, retry.onError(1_100 + NetworkRetry.STABLE_PLAYBACK_MS))
    }

    @Test
    fun repeatedReadyEventsDoNotPostponeStability() {
        val retry = NetworkRetry()
        retry.onReady(0)
        retry.onReady(5_000)
        retry.onReady(9_000)

        assertTrue(retry.isStable(NetworkRetry.STABLE_PLAYBACK_MS))
    }

    @Test
    fun resetClearsAttemptsAndStabilityWindow() {
        val retry = NetworkRetry()
        retry.onReady(0)
        retry.onError(1_000)
        assertEquals(1, retry.attemptsUsed)

        retry.reset()

        assertEquals(0, retry.attemptsUsed)
        retry.onReady(2_000)
        assertEquals(2_000L, retry.onError(2_500))
    }
}
