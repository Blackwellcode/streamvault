package io.github.blackwellcode.streamvault.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.blackwellcode.streamvault.player.SleepTimerOption

class PlayerChromeTest {

    @Test
    fun overlayChatWidthIsClampedTo240And380() {
        assertEquals(240f, overlayChatWidth(500.dp).value, 0.01f)
        assertEquals(288f, overlayChatWidth(800.dp).value, 0.01f)
        assertEquals(380f, overlayChatWidth(1200.dp).value, 0.01f)
    }

    @Test
    fun sleepChipLabelsAreShort() {
        assertEquals("Off", sleepChipLabel(SleepTimerOption.Off))
        assertEquals("15 min", sleepChipLabel(SleepTimerOption.Min15))
        assertEquals("30 min", sleepChipLabel(SleepTimerOption.Min30))
        assertEquals("60 min", sleepChipLabel(SleepTimerOption.Min60))
        assertEquals("End of video", sleepChipLabel(SleepTimerOption.EndOfVideo))
    }
}
