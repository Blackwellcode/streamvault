package io.github.blackwellcode.streamvault.player

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Volumes above 1 (boost) are not capped at 1 when fading out. */
class SleepTimerLoudVolumeTest {

    private class FakeTarget(initialVolume: Float) : SleepTimerTarget {
        override var volume: Float = initialVolume
        override fun pause() = Unit
    }

    private fun TestScope.newTimer(target: SleepTimerTarget): SleepTimer =
        SleepTimer(scope = backgroundScope, target = target, clockMs = { testScheduler.currentTime })

    private fun TestScope.advance(ms: Long) {
        testScheduler.advanceTimeBy(ms)
        testScheduler.runCurrent()
    }

    @Test fun fadeStartsAtRealVolumeAndCancelRestoresIt() = runTest {
        val target = FakeTarget(initialVolume = 1.5f)
        val timer = newTimer(target)

        timer.select(SleepTimerOption.Min15)
        advance(15 * 60_000L)

        assertTrue(timer.state.value.fadingOut)
        assertEquals(1.5f, target.volume, 0.0001f)

        advance(5_000L)
        assertEquals(0.75f, target.volume, 0.001f)

        timer.cancel()
        assertEquals(1.5f, target.volume, 0.0001f)
    }
}
