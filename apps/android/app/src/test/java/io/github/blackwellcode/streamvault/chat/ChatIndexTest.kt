package io.github.blackwellcode.streamvault.chat

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.blackwellcode.streamvault.data.ChatMessage

class ChatIndexTest {
    private fun msg(relSec: Double, user: String, text: String) = ChatMessage(relSec, user, text, null)

    @Test fun putIgnoresIndexOutsideRange() {
        val index = ChatIndex(2)
        assertEquals(0, index.put(-1, listOf(msg(1.0, "a", "x"))).loadedChunks)
        assertEquals(0, index.put(2, listOf(msg(1.0, "a", "x"))).loadedChunks)
        assertFalse(index.put(2, listOf(msg(1.0, "a", "x"))).has(2))
    }

    @Test fun loadedChunksAndComplete() {
        val index = ChatIndex(2)
        assertFalse(index.complete)
        val one = index.put(0, listOf(msg(1.0, "a", "x")))
        assertEquals(1, one.loadedChunks)
        assertFalse(one.complete)
        val two = one.put(1, listOf(msg(2.0, "b", "y")))
        assertEquals(2, two.loadedChunks)
        assertTrue(two.complete)
    }

    @Test fun searchIgnoresCaseAndMatchesTextAndName() {
        val index = ChatIndex(2)
            .put(0, listOf(msg(10.0, "alice", "Hello world")))
            .put(1, listOf(msg(100.0, "bob", "Hello again")))
        assertEquals(listOf(10.0, 100.0), index.search("hello").map { it.relSec })
        assertEquals(listOf(10.0, 100.0), index.search("HELLO").map { it.relSec })
        assertEquals(listOf(100.0), index.search("bob").map { it.relSec })
    }

    @Test fun searchSortsByBlockOrderNotInsertionOrder() {
        val index = ChatIndex(2)
            .put(1, listOf(msg(100.0, "bob", "hello later")))
            .put(0, listOf(msg(10.0, "alice", "hello first")))
        assertEquals(listOf(10.0, 100.0), index.search("hello").map { it.relSec })
    }

    @Test fun byUserIgnoresCaseAndSortsAcrossBlocks() {
        val index = ChatIndex(3)
            .put(2, listOf(msg(30.0, "ALICE", "last")))
            .put(0, listOf(msg(10.0, "Alice", "first"), msg(11.0, "bob", "other")))
            .put(1, listOf(msg(20.0, "aLiCe", "middle")))
        assertEquals(listOf(10.0, 30.0, 20.0).sorted(), index.byUser("alice").map { it.relSec })
    }

    @Test fun byUserReturnsEmptyForUnknownUser() {
        val index = ChatIndex(1).put(0, listOf(msg(1.0, "alice", "hello")))
        assertTrue(index.byUser("missing").isEmpty())
    }

    @Test fun searchShorterThanTwoCharactersIsEmpty() {
        val index = ChatIndex(1).put(0, listOf(msg(1.0, "alice", "hello")))
        assertTrue(index.search("h").isEmpty())
        assertTrue(index.search(" ").isEmpty())
    }

    @Test fun searchRespectsLimit() {
        val index = ChatIndex(1).put(
            0,
            listOf(msg(1.0, "a", "hello"), msg(2.0, "b", "hello"), msg(3.0, "c", "hello")),
        )
        assertEquals(3, index.search("hello").size)
        assertEquals(1, index.search("hello", limit = 1).size)
    }

    @Test fun rejectedLinesDoNotUseUpTheLimit() {
        val index = ChatIndex(1).put(
            0,
            listOf(msg(1.0, "bot", "hello"), msg(2.0, "bot", "hello"), msg(3.0, "carol", "hello")),
        )
        val hits = index.search("hello", limit = 2) { it.user != "bot" }
        assertEquals(listOf("carol"), hits.map { it.user })
    }

    @Test fun densityIsNormalizedToStrongestBucket() {
        val index = ChatIndex(1).put(
            0,
            listOf(
                msg(1.0, "a", "x"),
                msg(2.0, "b", "y"),
                msg(6.0, "c", "z"),
            ),
        )
        assertArrayEquals(floatArrayOf(1f, 0.5f), index.density(10.0, 2), 0.0001f)
    }

    @Test fun densityPutsRelSecAtOrBeyondDurationIntoLastBucket() {
        val index = ChatIndex(1).put(0, listOf(msg(100.0, "a", "x")))
        assertArrayEquals(floatArrayOf(0f, 0f, 1f), index.density(10.0, 3), 0.0001f)
    }

    @Test fun densityWithZeroDurationIsAllZero() {
        val index = ChatIndex(1).put(0, listOf(msg(1.0, "a", "x")))
        assertArrayEquals(floatArrayOf(0f, 0f, 0f, 0f), index.density(0.0, 4), 0.0001f)
    }

    @Test fun noticeLineContainsTheUsersOwnMessage() {
        val sub = ChatMessage(5.0, "Alice", "Alice subscribed", null, isNotice = true, noticeMessage = "hello all")
        val index = ChatIndex(1).put(0, listOf(sub))
        assertEquals(listOf("Alice subscribed – hello all"), index.byUser("alice").map { it.text })
        assertEquals(1, index.search("hello all").size)
    }

    @Test fun sampleIsARealMessageOfTheUserFromAnyChunk() {
        val colored = ChatMessage(1.0, "Alice", "a", "#FF69B4")
        val notice = ChatMessage(700.0, "Alice", "Alice is raiding", null, isNotice = true)
        val index = ChatIndex(2).put(0, listOf(colored)).put(1, listOf(notice))
        assertEquals(colored, index.sampleOf("ALICE"))
        assertEquals(null, index.sampleOf("bob"))
    }

    @Test fun densityAcceptFiltersLines() {
        val index = ChatIndex(1).put(0, listOf(msg(1.0, "a", "keep"), msg(6.0, "b", "drop")))
        assertArrayEquals(floatArrayOf(1f, 0f), index.density(10.0, 2) { it.text == "keep" }, 0.0001f)
    }

    @Test fun chatPeaksFindsOneSpikeAndSortsByTime() {
        val peaks = chatPeaks(floatArrayOf(0f, 0f, 0f, 1f, 0f, 0.8f, 0f), 700.0)
        assertEquals(listOf(300.0, 500.0), peaks.map { it.relSec })
    }

    @Test fun chatPeaksKeepsStrongerOfNearbySpikes() {
        val peaks = chatPeaks(floatArrayOf(0f, 1f, 0.8f, 0f, 0f, 0.7f), 600.0)
        assertEquals(listOf(100.0, 500.0), peaks.map { it.relSec })
        assertEquals(1f, peaks.first().strength, 0.0001f)
    }

    @Test fun chatPeaksRejectsFlatEmptyAndInvalidDuration() {
        assertTrue(chatPeaks(floatArrayOf(1f, 1f, 1f), 300.0).isEmpty())
        assertTrue(chatPeaks(floatArrayOf(), 300.0).isEmpty())
        assertTrue(chatPeaks(floatArrayOf(1f, 0f), 0.0).isEmpty())
    }

    @Test fun chatPeaksRespectsLimit() {
        val peaks = chatPeaks(floatArrayOf(1f, 0f, 1f, 0f, 1f), 1000.0, limit = 2, minGapSec = 0.0)
        assertEquals(2, peaks.size)
    }
}
