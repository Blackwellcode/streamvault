package io.github.blackwellcode.streamvault.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LiveLagWatchTest {

    /** Starts the measurement: one value first, then movement; the base is (nowMs, positionMs) of the second value. */
    private fun LiveLagWatch.startAt(nowMs: Long, positionMs: Long) {
        assertNull(sample(nowMs - 1_000, positionMs - 1_000, true))
        assertNull(sample(nowMs, positionMs, true))
    }

    @Test
    fun smoothPlaybackNeverReportsLag() {
        val watch = LiveLagWatch(limitMs = 10_000)
        for (s in 0..600) assertNull(watch.sample(nowMs = 1_000L * s, positionMs = 1_000L * s, playing = true))
    }

    @Test
    fun stalledPlaybackReportsLagOnceOverLimit() {
        val watch = LiveLagWatch(limitMs = 10_000)
        watch.startAt(0, 5_000)
        // Position stands still (buffering): silent up to 10 s of lag, then reported.
        for (s in 1..10) assertNull(watch.sample(1_000L * s, 5_000, true))
        assertEquals(11_000L, watch.sample(11_000, 5_000, true)!!)
        // Then a new measurement: no immediate second report.
        assertNull(watch.sample(12_000, 5_000, true))
    }

    @Test
    fun lagExactlyAtLimitIsNotReported() {
        val watch = LiveLagWatch(limitMs = 10_000)
        watch.startAt(0, 0)
        assertNull(watch.sample(10_000, 0, true))
        assertNotNull(watch.sample(10_001, 0, true))
    }

    @Test
    fun slowPlaybackAccumulatesLag() {
        val watch = LiveLagWatch(limitMs = 10_000)
        // Playback at 0.6 times the normal speed.
        var reported: Long? = null
        var s = 0
        while (reported == null && s < 100) {
            reported = watch.sample(1_000L * s, 600L * s, true)
            s++
        }
        assertNotNull(reported)
        // Base at s=1 (first movement), 0.4 s of lag per second: more than 10 s from s=27 on.
        assertEquals(27, s - 1)
    }

    @Test
    fun startDelayBeforeFirstPositionIsNotLag() {
        val watch = LiveLagWatch(limitMs = 10_000)
        // libVLC reports "playing", but the position stays at 0 for another 8 s.
        for (s in 0..8) assertNull(watch.sample(1_000L * s, 0, true))
        // Then the picture runs normally: no apparent lag from the start phase.
        for (s in 9..60) assertNull(watch.sample(1_000L * s, (s - 8) * 1_000L, true))
    }

    @Test
    fun userPauseDoesNotCountAsLag() {
        val watch = LiveLagWatch(limitMs = 10_000)
        watch.startAt(0, 0)
        assertNull(watch.sample(5_000, 5_000, true))
        // 60 s pause, then it continues at the same position.
        for (s in 6..65) assertNull(watch.sample(1_000L * s, 5_000, false))
        for (s in 66..90) assertNull(watch.sample(1_000L * s, 5_000L + (s - 66) * 1_000L, true))
    }

    @Test
    fun pauseDiscardsLagCollectedBefore() {
        val watch = LiveLagWatch(limitMs = 10_000)
        watch.startAt(0, 0)
        // 8 s of lag collected, then pause and resume: the old lag does not count.
        assertNull(watch.sample(8_000, 0, true))
        assertNull(watch.sample(9_000, 0, false))
        assertNull(watch.sample(10_000, 0, true))
        assertNull(watch.sample(11_000, 1_000, true))
        for (s in 12..20) assertNull(watch.sample(1_000L * s, 1_000, true))
        assertNotNull(watch.sample(22_000, 1_000, true))
    }

    @Test
    fun backwardTimestampJumpRebases() {
        val watch = LiveLagWatch(limitMs = 10_000)
        watch.startAt(0, 100_000)
        assertNull(watch.sample(5_000, 105_000, true))
        // Timestamp starts over at 0: no apparent lag.
        for (s in 6..30) assertNull(watch.sample(1_000L * s, (s - 6) * 1_000L, true))
    }

    @Test
    fun forwardJumpRebasesAndStillDetectsLaterStall() {
        val watch = LiveLagWatch(limitMs = 10_000)
        watch.startAt(0, 0)
        assertNull(watch.sample(1_000, 20_000, true))
        for (s in 2..11) assertNull(watch.sample(1_000L * s, 20_000, true))
        assertNotNull(watch.sample(12_000, 20_000, true))
    }

    @Test
    fun resetStartsMeasurementAgain() {
        val watch = LiveLagWatch(limitMs = 10_000)
        watch.startAt(0, 0)
        for (s in 1..9) assertNull(watch.sample(1_000L * s, 0, true))
        watch.reset()
        assertNull(watch.sample(10_000, 0, true))
        assertNull(watch.sample(11_000, 500, true))
        assertNull(watch.sample(21_000, 500, true))
        assertNotNull(watch.sample(21_501, 500, true))
    }
}
