package io.github.blackwellcode.streamvault.player

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sleep timer with virtual time: expiry, linear fade-out, cancellation,
 * video end and remaining-time label.
 */
class SleepTimerTest {

    /** Fake player: records volume and pause calls. */
    private class FakeTarget(initialVolume: Float = 0.8f) : SleepTimerTarget {
        override var volume: Float = initialVolume
        var pauseCount: Int = 0
            private set

        override fun pause() {
            pauseCount++
        }
    }

    private fun TestScope.newTimer(target: SleepTimerTarget): SleepTimer =
        SleepTimer(
            scope = backgroundScope,
            target = target,
            clockMs = { testScheduler.currentTime },
        )

    /** Advances virtual time and then runs due tasks exactly at the target time. */
    private fun TestScope.advance(ms: Long) {
        testScheduler.advanceTimeBy(ms)
        testScheduler.runCurrent()
    }

    @Test
    fun expiresAfterFifteenMinutesThenFadesAndPauses() = runTest {
        val target = FakeTarget(initialVolume = 0.8f)
        val timer = newTimer(target)

        timer.select(SleepTimerOption.Min15)
        testScheduler.runCurrent()

        assertEquals(SleepTimerOption.Min15, timer.state.value.option)
        assertEquals(900_000L, timer.state.value.remainingMs ?: -1L)
        assertEquals("15 min", timer.state.value.buttonLabel())
        assertFalse(timer.state.value.fadingOut)

        advance(14 * 60_000L)
        assertEquals(60_000L, timer.state.value.remainingMs ?: -1L)
        assertEquals("1 min", timer.state.value.buttonLabel())
        assertEquals(0, target.pauseCount)
        assertFalse(timer.state.value.fadingOut)

        advance(60_000L)
        assertTrue(timer.state.value.fadingOut)
        assertEquals(0L, timer.state.value.remainingMs ?: -1L)
        assertEquals(0, target.pauseCount)

        advance(10_000L)
        assertEquals(1, target.pauseCount)
        assertEquals(SleepTimerState.Off, timer.state.value)
        // After pausing, the old volume applies again.
        assertEquals(0.8f, target.volume, 0.0001f)
    }

    @Test
    fun fadeIsLinearOverTenSeconds() = runTest {
        val target = FakeTarget(initialVolume = 1f)
        val timer = newTimer(target)

        timer.select(SleepTimerOption.Min15)
        advance(15 * 60_000L)
        assertTrue(timer.state.value.fadingOut)
        assertEquals(1f, target.volume, 0.0001f)
        assertEquals(0, target.pauseCount)

        advance(2_500L)
        assertEquals(0.75f, target.volume, 0.001f)
        assertEquals(0, target.pauseCount)

        advance(5_000L)
        assertEquals(0.25f, target.volume, 0.001f)
        assertEquals(0, target.pauseCount)

        advance(2_400L)
        assertEquals(0.01f, target.volume, 0.001f)
        assertEquals(0, target.pauseCount)

        advance(100L)
        assertEquals(1, target.pauseCount)
        assertEquals(1f, target.volume, 0.0001f)
    }

    @Test
    fun cancelBeforeExpiryStopsTimerWithoutFading() = runTest {
        val target = FakeTarget(initialVolume = 0.6f)
        val timer = newTimer(target)

        timer.select(SleepTimerOption.Min30)
        advance(60_000L)
        assertEquals(SleepTimerOption.Min30, timer.state.value.option)

        timer.cancel()
        assertFalse(timer.state.value.isActive)
        assertEquals(SleepTimerState.Off, timer.state.value)

        advance(29 * 60_000L)
        advance(20_000L)

        assertEquals(0, target.pauseCount)
        assertEquals(0.6f, target.volume, 0.0001f)
        assertEquals(SleepTimerState.Off, timer.state.value)
    }

    @Test
    fun cancelDuringFadeRestoresVolumeImmediately() = runTest {
        val target = FakeTarget(initialVolume = 0.8f)
        val timer = newTimer(target)

        timer.select(SleepTimerOption.Min15)
        advance(15 * 60_000L + 5_000L)
        assertTrue(timer.state.value.fadingOut)
        assertEquals(0.4f, target.volume, 0.001f)

        timer.cancel()

        assertEquals(SleepTimerState.Off, timer.state.value)
        assertEquals(0.8f, target.volume, 0.0001f)

        advance(10_000L)
        assertEquals(0, target.pauseCount)
        assertEquals(0.8f, target.volume, 0.0001f)
    }

    @Test
    fun selectingOffCancelsActiveTimer() = runTest {
        val target = FakeTarget(initialVolume = 0.7f)
        val timer = newTimer(target)

        timer.select(SleepTimerOption.Min15)
        advance(60_000L)

        timer.select(SleepTimerOption.Off)
        assertEquals(SleepTimerState.Off, timer.state.value)

        advance(16 * 60_000L)
        assertEquals(0, target.pauseCount)
        assertEquals(0.7f, target.volume, 0.0001f)
    }

    @Test
    fun endOfVideoOptionPausesWhenVideoEnds() = runTest {
        val target = FakeTarget()
        val timer = newTimer(target)

        timer.select(SleepTimerOption.EndOfVideo)
        testScheduler.runCurrent()

        assertTrue(timer.state.value.isActive)
        assertNull(timer.state.value.remainingMs)
        assertEquals("End", timer.state.value.buttonLabel())

        advance(2 * 60 * 60_000L)
        assertEquals(0, target.pauseCount)

        timer.onVideoEnded()

        assertEquals(1, target.pauseCount)
        assertEquals(SleepTimerState.Off, timer.state.value)
    }

    @Test
    fun videoEndKeepsMinuteTimerRunning() = runTest {
        val target = FakeTarget()
        val timer = newTimer(target)

        timer.select(SleepTimerOption.Min15)
        advance(60_000L)

        timer.onVideoEnded()

        assertEquals(0, target.pauseCount)
        assertEquals(SleepTimerOption.Min15, timer.state.value.option)

        advance(14 * 60_000L)
        assertTrue(timer.state.value.fadingOut)
        assertEquals(0, target.pauseCount)
    }

    @Test
    fun remainingMinutesRoundUpWithMinimumOne() {
        assertEquals("15 min", SleepTimerState.formatRemainingMinutes(900_000L))
        assertEquals("15 min", SleepTimerState.formatRemainingMinutes(899_999L))
        assertEquals("14 min", SleepTimerState.formatRemainingMinutes(840_000L))
        assertEquals("31 min", SleepTimerState.formatRemainingMinutes(1_800_001L))
        assertEquals("60 min", SleepTimerState.formatRemainingMinutes(3_600_000L))
        assertEquals("1 min", SleepTimerState.formatRemainingMinutes(59_999L))
        assertEquals("1 min", SleepTimerState.formatRemainingMinutes(0L))
        assertEquals("1 min", SleepTimerState.formatRemainingMinutes(-1_000L))
    }

    @Test
    fun buttonLabelFollowsRemainingTime() = runTest {
        val target = FakeTarget()
        val timer = newTimer(target)

        assertNull(timer.state.value.buttonLabel())
        assertEquals("60 min", SleepTimerState(option = SleepTimerOption.Min60).buttonLabel())
        assertEquals("Off", SleepTimerOption.Off.label)
        assertEquals("End of video", SleepTimerOption.EndOfVideo.label)
        assertNull(SleepTimerOption.Off.durationMs)
        assertEquals(900_000L, SleepTimerOption.Min15.durationMs ?: -1L)

        timer.select(SleepTimerOption.Min60)
        advance(59 * 60_000L)
        assertEquals("1 min", timer.state.value.buttonLabel())

        advance(60_000L)
        assertTrue(timer.state.value.fadingOut)
        assertEquals("1 min", timer.state.value.buttonLabel())
    }

    @Test
    fun resetEndOfVideoKeepsMinuteTimerRunning() = runTest {
        val target = FakeTarget()
        val timer = newTimer(target)

        timer.select(SleepTimerOption.Min30)
        testScheduler.runCurrent()
        timer.resetEndOfVideo()
        advance(60_000L)

        assertEquals(SleepTimerOption.Min30, timer.state.value.option)
        assertEquals(29 * 60_000L, timer.state.value.remainingMs ?: -1L)
    }

    @Test
    fun resetEndOfVideoClearsEndOfVideoOption() = runTest {
        val target = FakeTarget()
        val timer = newTimer(target)

        timer.select(SleepTimerOption.EndOfVideo)
        timer.resetEndOfVideo()
        timer.onVideoEnded()

        assertEquals(SleepTimerState.Off, timer.state.value)
        assertEquals(0, target.pauseCount)
    }

    @Test
    fun switchingOptionDuringFadeRestoresVolume() = runTest {
        val target = FakeTarget(initialVolume = 0.8f)
        val timer = newTimer(target)

        timer.select(SleepTimerOption.Min15)
        testScheduler.runCurrent()
        advance(15 * 60_000L + 5_000L)
        assertTrue(timer.state.value.fadingOut)

        timer.select(SleepTimerOption.Min30)
        testScheduler.runCurrent()

        assertEquals(0.8f, target.volume, 0.0001f)
        assertEquals(SleepTimerOption.Min30, timer.state.value.option)
        assertFalse(timer.state.value.fadingOut)
    }
}
