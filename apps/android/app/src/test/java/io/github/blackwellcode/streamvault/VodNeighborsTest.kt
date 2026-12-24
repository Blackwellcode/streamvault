package io.github.blackwellcode.streamvault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import io.github.blackwellcode.streamvault.data.Vod
import io.github.blackwellcode.streamvault.ui.vodNeighborsOf
import io.github.blackwellcode.streamvault.ui.nextPartOf

class VodNeighborsTest {

    private fun vod(
        name: String,
        channel: String = "samplechannel",
        title: String = "Title $name",
    ): Vod = Vod(
        channel = channel,
        name = name,
        title = title,
        category = "Category",
        durationSec = 3600L,
        recordedTs = 1_700_000_000L,
        sizeBytes = 1_000_000L,
        thumbUrl = "https://example.invalid/thumb.jpg",
        mediaUrl = "https://example.invalid/$name.mp4",
        chatUrl = "https://example.invalid/$name.chat",
    )

    private val first = vod("one")
    private val second = vod("two")
    private val third = vod("three")
    private val list = listOf(first, second, third)

    @Test
    fun firstItemHasOnlyNext() {
        val result = vodNeighborsOf(list, first)

        assertNull(result.previous)
        assertEquals(second, result.next)
    }

    @Test
    fun middleItemHasBothNeighbors() {
        val result = vodNeighborsOf(list, second)

        assertEquals(first, result.previous)
        assertEquals(third, result.next)
    }

    @Test
    fun lastItemHasOnlyPrevious() {
        val result = vodNeighborsOf(list, third)

        assertEquals(second, result.previous)
        assertNull(result.next)
    }

    @Test
    fun notFoundReturnsBothNull() {
        val result = vodNeighborsOf(list, vod("four"))

        assertNull(result.previous)
        assertNull(result.next)
    }

    @Test
    fun comparesByChannelAndNameNotIdentity() {
        val sameEntryOtherObject = second.copy(title = "Other title", mediaUrl = "https://example.invalid/x.mp4")

        val result = vodNeighborsOf(list, sameEntryOtherObject)

        assertEquals(first, result.previous)
        assertEquals(third, result.next)
    }

    @Test
    fun duplicatesFirstOccurrenceWins() {
        val duplicateList = listOf(first, second, first.copy(title = "Copy"))
        val query = first.copy(title = "Query")

        val result = vodNeighborsOf(duplicateList, query)

        assertNull(result.previous)
        assertEquals(second, result.next)
    }

    @Test fun nextPartIgnoresOtherChannelsAndTakesEarliestLaterTime() {
        val current = first.copy(recordedTs = 10)
        val later = second.copy(recordedTs = 30)
        val next = third.copy(recordedTs = 20)
        assertEquals(next, nextPartOf(listOf(later, next, next.copy(channel = "other")), current))
    }

    @Test fun nextPartWithoutNewerVodIsNull() {
        val current = first.copy(recordedTs = 10)
        assertNull(nextPartOf(emptyList(), current))
        assertNull(nextPartOf(listOf(second.copy(recordedTs = 10)), current))
        assertNull(nextPartOf(listOf(second.copy(recordedTs = 9, channel = "other")), current))
    }
}
