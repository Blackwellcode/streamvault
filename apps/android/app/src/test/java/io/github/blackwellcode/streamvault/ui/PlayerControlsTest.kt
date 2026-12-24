package io.github.blackwellcode.streamvault.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerControlsTest {

    @Test
    fun `sliderFraction maps the position to 0 to 1`() {
        assertEquals(0f, sliderFraction(5f, 10f, 8f), 0.001f)
        assertEquals(0f, sliderFraction(-20f, 216f, 8f), 0.001f)
        assertEquals(1f, sliderFraction(300f, 216f, 8f), 0.001f)
        assertEquals(0.5f, sliderFraction(108f, 216f, 8f), 0.001f)
    }

    @Test
    fun `smoothActivity smooths over neighbors and keeps the peak at 1`() {
        val wave = smoothActivity(floatArrayOf(0f, 0f, 0f, 0.5f, 0f, 0f, 0f))
        assertEquals(1f, wave[3], 0.001f)
        assertTrue(wave[2] in 0.5f..0.9f)
        assertTrue(wave[1] in 0.1f..0.4f)
        assertTrue(wave[0] < 0.1f)
        assertEquals(wave[2], wave[4], 0.001f)
    }

    @Test
    fun `smoothActivity leaves zero and empty sequences unchanged`() {
        val silent = smoothActivity(floatArrayOf(0f, 0f, 0f, 0f))
        assertEquals(4, silent.size)
        assertArrayEquals(FloatArray(4), silent, 0f)
        assertTrue(smoothActivity(floatArrayOf()).isEmpty())
    }

    @Test
    fun `controlsAutoHide only while playing without holding or settings`() {
        assertTrue(controlsAutoHide(playing = true, held = false, settingsOpen = false))
        assertFalse(controlsAutoHide(true, true, false))
        assertFalse(controlsAutoHide(true, false, true))
        assertFalse(controlsAutoHide(true, true, true))
        assertFalse(controlsAutoHide(false, false, false))
        assertFalse(controlsAutoHide(false, true, false))
        assertFalse(controlsAutoHide(false, false, true))
        assertFalse(controlsAutoHide(false, true, true))
    }

    @Test
    fun `formatPlayerTime shows minutes and hours without leading zeros`() {
        assertEquals("0:00", formatPlayerTime(0L))
        assertEquals("4:05", formatPlayerTime(245_000L))
        assertEquals("59:59", formatPlayerTime(3_599_999L))
        assertEquals("1:00:00", formatPlayerTime(3_600_000L))
        assertEquals("1:04:05", formatPlayerTime(3_845_000L))
        assertEquals("0:00", formatPlayerTime(-5L))
        assertEquals("10:00:00", formatPlayerTime(36_000_000L))
    }
}
