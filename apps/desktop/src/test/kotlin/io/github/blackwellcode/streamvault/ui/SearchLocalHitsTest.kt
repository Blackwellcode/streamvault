package io.github.blackwellcode.streamvault.ui

import io.github.blackwellcode.streamvault.desktop.local.LocalEntry
import io.github.blackwellcode.streamvault.desktop.local.LocalVod
import io.github.blackwellcode.streamvault.desktop.local.localToVod
import java.io.File
import org.junit.Test
import org.junit.Assert.assertEquals

class SearchLocalHitsTest {
    private fun entry(fileName: String): LocalEntry {
        val local = LocalVod("samplechannel/$fileName", "samplechannel", "", File("X:/samplechannel/$fileName"), fileName, "", 0, null, 1, null)
        return LocalEntry(local, localToVod(local, null, null))
    }

    @Test
    fun hitsAlreadyOnServerAreDropped() {
        val a = entry("a.mp4")
        val b = entry("b.mp4")
        val onServer = a.vod.copy(name = "A.mp4")
        assertEquals(listOf(b), localOnly(listOf(a, b), listOf(onServer)))
        assertEquals(listOf(a, b), localOnly(listOf(a, b), emptyList()))
    }

    @Test
    fun indexStatusNamesTheSearchableVods() {
        assertEquals("${formatVodCount(3)} searchable", indexStatus(indexing = false, count = 3, partial = false))
        assertEquals("${formatVodCount(3)} searchable (not complete for all channels)", indexStatus(indexing = false, count = 3, partial = true))
    }
}
