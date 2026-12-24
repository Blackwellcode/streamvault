package io.github.blackwellcode.streamvault.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SeekStepTest {
    @Test
    fun storedNamesAndFallback() {
        assertEquals(SeekStep.S10, seekStepOf("S10"))
        assertEquals(SeekStep.S15, seekStepOf("S15"))
        assertEquals(SeekStep.S30, seekStepOf("S30"))
        assertEquals(SeekStep.S10, seekStepOf(null))
        assertEquals(SeekStep.S10, seekStepOf("other"))
    }

    @Test
    fun labelsAndIncrementsMatchOptions() {
        assertEquals("10 s", SeekStep.S10.label)
        assertEquals(10_000L, SeekStep.S10.ms)
        assertEquals("15 s", SeekStep.S15.label)
        assertEquals(15_000L, SeekStep.S15.ms)
        assertEquals("30 s", SeekStep.S30.label)
        assertEquals(30_000L, SeekStep.S30.ms)
    }

    @Test
    fun configuredSeekTargetsClampAtBothEnds() {
        assertEquals(0L, GestureMath.seekTarget(5_000L, 100_000L, -SeekStep.S15.ms))
        assertEquals(100_000L, GestureMath.seekTarget(95_000L, 100_000L, SeekStep.S15.ms))
    }

    @Test
    fun thirtySecondStepClampsAtBothEnds() {
        val step = SeekStep.S30.ms
        assertEquals(0L, GestureMath.seekTarget(10_000L, 600_000L, -step))
        assertEquals(600_000L, GestureMath.seekTarget(590_000L, 600_000L, step))
        assertEquals(70_000L, GestureMath.seekTarget(40_000L, 0L, step))
    }
}
