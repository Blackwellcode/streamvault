package io.github.blackwellcode.streamvault.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeLevelerTest {

    private val active = mutableListOf<Int>()
    private val errors = mutableListOf<Throwable>()

    private fun leveler(enabled: Boolean) = VolumeLeveler(
        enabled,
        create = { id ->
            active += id
            LevelingEffect { active -= id }
        },
        logError = { _, e -> errors += e },
    )

    @Test
    fun storeIsOffByDefaultAndKeepsChoice() {
        val prefs = FakeSharedPreferences()
        assertFalse(VolumeLevelingStore(prefs).isEnabled())
        VolumeLevelingStore(prefs).setEnabled(true)
        assertTrue(VolumeLevelingStore(prefs).isEnabled())
    }

    @Test
    fun makeupGainKeepsReferenceLevel() {
        val p = LevelingParams()
        val referenceOut = p.thresholdDb + (p.referenceDb - p.thresholdDb) / p.ratio + p.makeupGainDb
        assertEquals(p.referenceDb, referenceOut, 0.001f)
        assertEquals(8f, p.makeupGainDb, 0.001f)
    }

    @Test
    fun loudGetsQuieterAndLimiterStaysBelowFullScale() {
        val p = LevelingParams()
        assertTrue(p.thresholdDb + (0f - p.thresholdDb) / p.ratio + p.makeupGainDb < 0f)
        assertTrue(p.limiterThresholdDb < 0f)
    }

    @Test
    fun noGainWhenReferenceIsBelowThreshold() {
        assertEquals(0f, LevelingParams(thresholdDb = -10f, referenceDb = -20f).makeupGainDb, 0f)
    }

    @Test
    fun attachesOnlyWhenEnabledAndSessionKnown() {
        val l = leveler(enabled = false)
        l.onSession(7)
        assertEquals(emptyList<Int>(), active)
        l.setEnabled(true)
        assertEquals(listOf(7), active)
        l.setEnabled(false)
        assertEquals(emptyList<Int>(), active)
    }

    @Test
    fun neverAttachesToGlobalSession() {
        val l = leveler(enabled = true)
        l.onSession(0)
        assertEquals(emptyList<Int>(), active)
    }

    @Test
    fun sessionChangeMovesEffect() {
        val l = leveler(enabled = true)
        l.onSession(7)
        l.onSession(7)
        assertEquals(listOf(7), active)
        l.onSession(8)
        assertEquals(listOf(8), active)
    }

    @Test
    fun releaseDetachesAndNextPlayerStartsFresh() {
        val l = leveler(enabled = true)
        l.onSession(7)
        l.release()
        assertEquals(emptyList<Int>(), active)
        l.setEnabled(false)
        l.setEnabled(true)
        assertEquals(emptyList<Int>(), active)
        l.onSession(7)
        assertEquals(listOf(7), active)
    }

    @Test
    fun failingEffectIsLoggedAndDoesNotThrow() {
        val l = VolumeLeveler(true, create = { throw UnsupportedOperationException("missing") }, logError = { _, e -> errors += e })
        l.onSession(7)
        l.release()
        assertEquals(1, errors.size)
    }
}
