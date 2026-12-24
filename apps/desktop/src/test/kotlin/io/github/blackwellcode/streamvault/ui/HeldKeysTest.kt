package io.github.blackwellcode.streamvault.ui

import androidx.compose.ui.input.key.Key
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HeldKeysTest {
    @Test fun detectsRepeatAndRelease() {
        var now = 0L
        val held = HeldKeys { now }
        assertFalse(held.down(Key.Spacebar))
        now += 10
        assertTrue(held.down(Key.Spacebar))
        held.up(Key.Spacebar)
        assertFalse(held.down(Key.Spacebar))
    }

    @Test fun letsStaleKeyExpire() {
        var now = 0L
        val held = HeldKeys { now }
        held.down(Key.Spacebar)
        now = 1_200
        assertFalse(held.down(Key.Spacebar))
    }

    @Test fun handlesKeysIndependently() {
        val held = HeldKeys { 10L }
        assertFalse(held.down(Key.Spacebar))
        assertFalse(held.down(Key.K))
        assertTrue(held.down(Key.Spacebar))
        assertTrue(held.down(Key.K))
    }

    @Test fun repeatabilityIsDefinedPerCommand() {
        val repeat = setOf(PlayerCommand.SeekBack, PlayerCommand.SeekForward, PlayerCommand.SeekBackLong,
            PlayerCommand.SeekForwardLong, PlayerCommand.VolumeUp, PlayerCommand.VolumeDown,
            PlayerCommand.SpeedUp, PlayerCommand.SpeedDown)
        PlayerCommand.entries.forEach { assertEquals(it in repeat, it.repeats) }
    }
}
