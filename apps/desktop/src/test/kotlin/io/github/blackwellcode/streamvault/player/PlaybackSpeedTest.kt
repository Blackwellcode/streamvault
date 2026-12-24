package io.github.blackwellcode.streamvault.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackSpeedTest {
    @Test fun mapsKnownFactors() {
        PlaybackSpeed.entries.forEach { assertEquals(it, PlaybackSpeed.fromFactor(it.factor)) }
    }

    @Test fun unknownOrInvalidFactorsAreNormal() {
        assertEquals(PlaybackSpeed.Normal, PlaybackSpeed.fromFactor(null))
        assertEquals(PlaybackSpeed.Normal, PlaybackSpeed.fromFactor(1.1f))
        assertEquals(PlaybackSpeed.Normal, PlaybackSpeed.fromFactor(Float.NaN))
        assertEquals(PlaybackSpeed.Normal, PlaybackSpeed.fromFactor(Float.POSITIVE_INFINITY))
    }

    @Test fun autoNextCoversAllCombinations() {
        val cases = listOf(
            listOf(false, false, false, false), listOf(false, false, true, false),
            listOf(false, true, false, false), listOf(false, true, true, false),
            listOf(true, false, false, false), listOf(true, false, true, true),
            listOf(true, true, false, false), listOf(true, true, true, false),
        )
        cases.forEach { (enabled, stopHere, hasNext, expected) ->
            assertEquals(expected, shouldStartAutoNext(enabled, stopHere, hasNext))
        }
    }
}
