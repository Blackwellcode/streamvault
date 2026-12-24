package io.github.blackwellcode.streamvault.ui

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class ClipTrimMathTest {
    @Test
    fun clampTrimRange() {
        assertEquals(Pair(0.0, 10.0), clampTrimRange(-1.0, 12.0, 10.0, moved = TrimHandle.START))
        assertEquals(Pair(0.0, 10.0), clampTrimRange(-1.0, 12.0, 10.0, moved = TrimHandle.END))
        assertEquals(Pair(0.0, 0.3), clampTrimRange(0.0, 1.0, 0.3, moved = TrimHandle.END))
        assertEquals(Pair(1.7, 2.2), clampTrimRange(2.0, 2.2, 10.0, moved = TrimHandle.START))
        assertEquals(Pair(2.0, 2.5), clampTrimRange(2.0, 2.2, 10.0, moved = TrimHandle.END))
        assertEquals(Pair(0.0, 0.5), clampTrimRange(-5.0, -2.0, 10.0, moved = TrimHandle.END))
        assertEquals(Pair(0.0, 10.0), clampTrimRange(0.0 - 1.0, 10.0, 10.0, moved = TrimHandle.START))
        assertEquals(Pair(0.0, 10.0), clampTrimRange(0.0, 10.0 + 1.0, 10.0, moved = TrimHandle.END))
    }

    @Test
    fun isWholeClip() {
        assertTrue(isWholeClip(0.0, 30.0, 30.0))
        assertTrue(isWholeClip(0.4, 29.6, 30.0))
        assertFalse(isWholeClip(0.0, 20.0, 30.0))
        assertFalse(isWholeClip(5.0, 30.0, 30.0))
        assertFalse(isWholeClip(0.0, 0.0, 0.0))
    }

    @Test
    fun formatTrimTime() {
        assertEquals("0:00.0", formatTrimTime(0.0))
        assertEquals("0:09.9", formatTrimTime(9.94))
        assertEquals("1:01.3", formatTrimTime(61.25))
        assertEquals("60:00.0", formatTrimTime(3600.0))
    }
}