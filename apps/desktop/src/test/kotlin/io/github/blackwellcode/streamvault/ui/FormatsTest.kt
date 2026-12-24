package io.github.blackwellcode.streamvault.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FormatsTest {

    @Test
    fun recordingCountSingularAndPlural() {
        assertEquals("1 recording", formatRecordingCount(1))
        assertEquals("0 recordings", formatRecordingCount(0))
        assertEquals("4 recordings", formatRecordingCount(4))
    }

    @Test
    fun countUsesThousandsGrouping() {
        assertEquals("1,234", formatCount(1234))
        assertEquals("12", formatCount(12))
    }

    @Test
    fun vodMetaPartsSkipBlankParts() {
        assertEquals(
            listOf(MetaPart("samplechannel", true), MetaPart("1 Dec 2026"), MetaPart("Game", true)),
            vodMetaParts("samplechannel", "1 Dec 2026", "Game"),
        )
        assertEquals(listOf(MetaPart("1 Dec 2026")), vodMetaParts(null, "1 Dec 2026", " "))
        assertEquals(emptyList<MetaPart>(), vodMetaParts("", "", null))
    }

    @Test
    fun playerMetaPartsSkipBlankParts() {
        assertEquals(listOf(MetaPart("Game", true), MetaPart("1,234 viewers")), playerMetaParts("Game", "1,234 viewers"))
        assertEquals(listOf(MetaPart("Detail")), playerMetaParts(null, "Detail"))
        assertEquals(emptyList<MetaPart>(), playerMetaParts("", null))
    }
}
