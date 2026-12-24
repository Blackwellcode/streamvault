package io.github.blackwellcode.streamvault.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveChatBufferTest {

    private fun line(t: Double, user: String = "u", msg: String = "m") =
        LiveChatLine(t = t, user = user, msg = msg)

    @Test
    fun duplicateLinesWithSameTUserAndMsgAreDropped() {
        val buffer = LiveChatBuffer()

        buffer.add(line(10.0, "alice", "hello"))
        buffer.add(line(10.0, "alice", "hello"))

        assertEquals(1, buffer.size)
        assertEquals(1, buffer.lines().size)
    }

    @Test
    fun sameValuesButDifferentColorOrBadgesCountAsDuplicate() {
        val buffer = LiveChatBuffer()

        buffer.add(LiveChatLine(t = 10.0, user = "alice", msg = "hello", color = "#FFFFFF"))
        buffer.add(
            LiveChatLine(
                t = 10.0,
                user = "alice",
                msg = "hello",
                color = "#000000",
                badges = listOf(ChatBadge("sub", "1")),
            ),
        )

        assertEquals(1, buffer.size)
    }

    @Test
    fun sameTimestampWithDifferentUserOrMessageIsKept() {
        val buffer = LiveChatBuffer()

        buffer.add(listOf(line(10.0, "alice", "hello"), line(10.0, "bob", "hello"), line(10.0, "alice", "good morning")))

        assertEquals(3, buffer.size)
    }

    @Test
    fun duplicateInsideOneBatchIsDropped() {
        val buffer = LiveChatBuffer()

        buffer.add(listOf(line(10.0, "alice", "hello"), line(10.0, "alice", "hello")))

        assertEquals(1, buffer.size)
    }

    @Test
    fun bufferKeepsAtMostTwoHundredLinesAndDropsOldest() {
        val buffer = LiveChatBuffer()

        buffer.add((1..205).map { line(it.toDouble(), "u$it", "m$it") })

        assertEquals(LiveChatBuffer.MAX_LINES, buffer.size)
        assertEquals(200, buffer.size)
        assertEquals(6.0, buffer.lines().first().t, 0.0)
        assertEquals(205.0, buffer.lines().last().t, 0.0)
    }

    @Test
    fun customLimitIsRespected() {
        val buffer = LiveChatBuffer(maxLines = 2)

        buffer.add((1..3).map { line(it.toDouble()) })

        assertEquals(2, buffer.size)
        assertEquals(listOf(2.0, 3.0), buffer.lines().map { it.t })
    }

    @Test
    fun linesAreSortedByTimestamp() {
        val buffer = LiveChatBuffer()

        buffer.add(listOf(line(9.0, msg = "nine"), line(3.0, msg = "three"), line(5.0, msg = "five")))

        assertEquals(listOf(3.0, 5.0, 9.0), buffer.lines().map { it.t })
    }

    @Test
    fun sinceIsLargestAcceptedTimestamp() {
        val buffer = LiveChatBuffer()

        buffer.add(listOf(line(5.0), line(9.0), line(3.0)))

        assertEquals(9.0, buffer.since(), 0.0)
    }

    @Test
    fun sinceIsZeroWhileEmpty() {
        assertEquals(0.0, LiveChatBuffer().since(), 0.0)
    }

    @Test
    fun sinceIgnoresInvalidTimestamps() {
        val buffer = LiveChatBuffer()

        buffer.add(listOf(line(Double.NaN), line(-4.0), line(7.0)))

        assertEquals(7.0, buffer.since(), 0.0)
        assertEquals(1, buffer.size)
    }

    @Test
    fun sinceKeepsLargestEvenAfterOldLineWasDropped() {
        val buffer = LiveChatBuffer(maxLines = 2)

        buffer.add((1..4).map { line(it.toDouble()) })

        assertEquals(4.0, buffer.since(), 0.0)
    }

    @Test
    fun clearResetsLinesAndSince() {
        val buffer = LiveChatBuffer()
        buffer.add(line(12.0))

        buffer.clear()

        assertEquals(0, buffer.size)
        assertTrue(buffer.lines().isEmpty())
        assertEquals(0.0, buffer.since(), 0.0)
    }

    @Test(expected = IllegalArgumentException::class)
    fun nonPositiveLimitIsRejected() {
        LiveChatBuffer(maxLines = 0)
    }
}
