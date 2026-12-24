package io.github.blackwellcode.streamvault.player

import org.junit.Assert.assertEquals
import org.junit.Test

/** Steps, fallback rule and storing the playback speed (pure logic). */
class PlaybackSpeedTest {

    /** Expected steps in display order, checked independently of the enum definition. */
    private val expected = listOf(
        0.5f to "0.5×",
        0.75f to "0.75×",
        1.0f to "1.0×",
        1.25f to "1.25×",
        1.5f to "1.5×",
        1.75f to "1.75×",
        2.0f to "2.0×",
    )

    @Test
    fun everyStepHasExpectedFactorAndLabel() {
        assertEquals(expected.size, PlaybackSpeed.entries.size)
        PlaybackSpeed.entries.forEachIndexed { index, speed ->
            assertEquals(expected[index].first, speed.factor, 0f)
            assertEquals(expected[index].second, speed.label)
        }
    }

    @Test
    fun factorsAndLabelsAreUnique() {
        assertEquals(PlaybackSpeed.entries.size, PlaybackSpeed.entries.map { it.factor }.toSet().size)
        assertEquals(PlaybackSpeed.entries.size, PlaybackSpeed.entries.map { it.label }.toSet().size)
    }

    @Test
    fun fromFactorMapsEveryStep() {
        PlaybackSpeed.entries.forEach { speed ->
            assertEquals(speed, PlaybackSpeed.fromFactor(speed.factor))
        }
    }

    @Test
    fun fromFactorFallsBackToNormal() {
        assertEquals(PlaybackSpeed.Normal, PlaybackSpeed.fromFactor(null))
        assertEquals(PlaybackSpeed.Normal, PlaybackSpeed.fromFactor(Float.NaN))
        assertEquals(PlaybackSpeed.Normal, PlaybackSpeed.fromFactor(Float.POSITIVE_INFINITY))
        assertEquals(PlaybackSpeed.Normal, PlaybackSpeed.fromFactor(Float.NEGATIVE_INFINITY))
        assertEquals(PlaybackSpeed.Normal, PlaybackSpeed.fromFactor(1.3f))
        assertEquals(PlaybackSpeed.Normal, PlaybackSpeed.fromFactor(0f))
        assertEquals(PlaybackSpeed.Normal, PlaybackSpeed.fromFactor(3f))
        assertEquals(1.0f, PlaybackSpeed.Normal.factor, 0f)
    }

    @Test
    fun storeRoundTripsEveryStep() {
        PlaybackSpeed.entries.forEach { speed ->
            val prefs = FakeSharedPreferences()
            val store = PlaybackSpeedStore(prefs)

            store.set(speed)

            assertEquals(speed, store.get())
            assertEquals(speed.factor, prefs.values[PlaybackSpeedStore.KEY_PLAYBACK_SPEED] as Float, 0f)
        }
    }

    @Test
    fun storeDefaultsToNormalWithoutValue() {
        assertEquals(PlaybackSpeed.Normal, PlaybackSpeedStore(FakeSharedPreferences()).get())
    }

    @Test
    fun storeReadsStoredNumbersAndStrings() {
        val prefs = FakeSharedPreferences()
        val store = PlaybackSpeedStore(prefs)
        val key = PlaybackSpeedStore.KEY_PLAYBACK_SPEED

        prefs.values[key] = 1.25
        assertEquals(PlaybackSpeed.Speed1_25, store.get())

        prefs.values[key] = 2
        assertEquals(PlaybackSpeed.Speed2_0, store.get())

        prefs.values[key] = "1.5"
        assertEquals(PlaybackSpeed.Speed1_5, store.get())

        prefs.values[key] = "broken"
        assertEquals(PlaybackSpeed.Normal, store.get())

        prefs.values[key] = 4.5f
        assertEquals(PlaybackSpeed.Normal, store.get())
    }

    @Test
    fun storeUsesPlayerUiPreferences() {
        assertEquals("player_ui", PlaybackSpeedStore.PREFS_NAME)
        assertEquals("playback_speed", PlaybackSpeedStore.KEY_PLAYBACK_SPEED)
    }
}
