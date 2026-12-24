package io.github.blackwellcode.streamvault.ui

import androidx.compose.ui.input.key.Key
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerKeysTest {
    @Test fun spaceAndKTogglePause() {
        assertEquals(PlayerCommand.TogglePause, playerCommandOf(Key.Spacebar))
        assertEquals(PlayerCommand.TogglePause, playerCommandOf(Key.K))
    }

    @Test fun arrowsSeekShortOrLongWithShift() {
        assertEquals(PlayerCommand.SeekBack, playerCommandOf(Key.DirectionLeft))
        assertEquals(PlayerCommand.SeekForward, playerCommandOf(Key.DirectionRight))
        assertEquals(PlayerCommand.SeekBackLong, playerCommandOf(Key.DirectionLeft, shift = true))
        assertEquals(PlayerCommand.SeekForwardLong, playerCommandOf(Key.DirectionRight, shift = true))
    }

    @Test fun nextAndPreviousNeedShift() {
        assertNull(playerCommandOf(Key.N))
        assertNull(playerCommandOf(Key.P))
        assertEquals(PlayerCommand.Next, playerCommandOf(Key.N, shift = true))
        assertEquals(PlayerCommand.Previous, playerCommandOf(Key.P, shift = true))
    }

    @Test fun ctrlOrAltCombinationsAreNotPlayerKeys() {
        assertNull(playerCommandOf(Key.F, ctrl = true))
        assertNull(playerCommandOf(Key.Spacebar, alt = true))
    }

    @Test fun unknownKeyIsNull() {
        assertNull(playerCommandOf(Key.Q))
    }

    @Test fun formatsTime() {
        assertEquals("0:00", formatPlayerTime(-5))
        assertEquals("1:05", formatPlayerTime(65_000))
        assertEquals("1:00:00", formatPlayerTime(3_600_000))
        assertEquals("2:03:04", formatPlayerTime(7_384_999))
    }

    @Test fun digitsSeekToTenthsOfDuration() {
        assertEquals(0, seekPercentOf(Key.Zero))
        assertEquals(50, seekPercentOf(Key.Five))
        assertEquals(90, seekPercentOf(Key.NumPad9))
        assertNull(seekPercentOf(Key.Five, shift = true))
        assertNull(seekPercentOf(Key.Five, ctrl = true))
        assertNull(seekPercentOf(Key.K))
    }

    @Test fun percentPositionNeedsKnownDuration() {
        assertNull(percentPositionMs(0, 50))
        assertEquals(3_600_000L, percentPositionMs(7_200_000, 50))
        assertEquals(0L, percentPositionMs(7_200_000, 0))
    }

    @Test fun keyITogglesMiniPlayer() {
        assertEquals(PlayerCommand.ToggleMini, playerCommandOf(Key.I))
        assertEquals(null, playerCommandOf(Key.I, ctrl = true))
    }
}
