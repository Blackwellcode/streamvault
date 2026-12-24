package io.github.blackwellcode.streamvault.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import io.github.blackwellcode.streamvault.data.Vod

class VodNeighborsTest {
    private fun vod(name: String, time: Long, channel: String = "k") = Vod(channel, name, name, "", 60, time, null, "", "", "")

    @Test fun neighborsAtStartMiddleAndEnd() {
        val list = listOf(vod("a", 1), vod("b", 2), vod("c", 3))
        assertEquals(VodNeighbors(null, list[1]), vodNeighborsOf(list, list[0]))
        assertEquals(VodNeighbors(list[0], list[2]), vodNeighborsOf(list, list[1]))
        assertEquals(VodNeighbors(list[1], null), vodNeighborsOf(list, list[2]))
    }

    @Test fun missingVodHasNoNeighbors() {
        assertEquals(VodNeighbors(null, null), vodNeighborsOf(listOf(vod("a", 1)), vod("x", 2)))
    }

    @Test fun emptyListHasNoNeighborsAndNoNextPart() {
        val current = vod("a", 1)
        assertEquals(VodNeighbors(null, null), vodNeighborsOf(emptyList(), current))
        assertNull(nextPartOf(emptyList(), current))
    }

    @Test fun nextPartIsTheNextInTimeOfTheSameChannel() {
        val current = vod("a", 10)
        val later = vod("c", 30)
        val earlier = vod("b", 20)
        assertEquals(earlier, nextPartOf(listOf(later, current, earlier), current))
        assertNull(nextPartOf(listOf(vod("x", 11, "another")), current))
    }
}
