package io.github.blackwellcode.streamvault.desktop.local

import io.github.blackwellcode.streamvault.ui.filterVods
import io.github.blackwellcode.streamvault.ui.mergeVods
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class LocalSearchTest {
    private fun entry(title: String, game: String, channel: String = "samplechannel", category: String = "") : LocalEntry {
        val local = LocalVod("$channel/file.mp4", channel, category, File("X:/$channel/file.mp4"), title, game, 0, null, 1, null)
        return LocalEntry(local, localToVod(local, null, null))
    }

    private fun search(vod: LocalEntry, query: String) = filterVods(mergeVods(emptyList(), listOf(vod)), null, query).map { it.local }

    @Test
    fun matchesWordsAcrossFields() {
        val vod = entry("Elden Ring", "", channel = "Lunarlab")
        assertEquals(listOf(vod), search(vod, "lunarlab elden ring"))
    }

    @Test
    fun matchesUmlautTransliteration() {
        val vod = entry("Überraschung", "")
        assertEquals(listOf(vod), search(vod, "ueber"))
    }

    @Test
    fun returnsNoResultsForMissingTerm() {
        val vod = entry("Elden Ring", "")
        assertEquals(emptyList<LocalEntry>(), search(vod, "not there"))
    }
}
