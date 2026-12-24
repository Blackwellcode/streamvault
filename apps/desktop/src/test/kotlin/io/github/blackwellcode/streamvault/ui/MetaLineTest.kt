package io.github.blackwellcode.streamvault.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MetaLineTest {

    @Test
    fun emptyPartsGiveEmptyText() {
        assertEquals("", metaLine(emptyList()).text)
    }

    @Test
    fun partsAreJoinedWithDot() {
        val line = metaLine(listOf(MetaPart("sample_game", highlight = true), MetaPart("5 Dec 2026")))
        assertEquals("sample_game · 5 Dec 2026", line.text)
    }

    @Test
    fun onlyHighlightedPartsCarryChannelColor() {
        val line = metaLine(
            listOf(MetaPart("sample_channel", highlight = true), MetaPart("today"), MetaPart("sample_game", highlight = true)),
        )
        val spans = line.spanStyles
        assertEquals(2, spans.size)
        assertEquals(0, spans[0].start)
        assertEquals("sample_channel".length, spans[0].end)
        val gameStart = line.text.indexOf("sample_game")
        assertEquals(gameStart, spans[1].start)
        assertEquals(line.text.length, spans[1].end)
        assertTrue(spans.all { it.item.color == Vault.ChannelName })
    }
}
