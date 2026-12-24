package io.github.blackwellcode.streamvault.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.blackwellcode.streamvault.data.ChatEmote
import io.github.blackwellcode.streamvault.data.ChatMessage
import io.github.blackwellcode.streamvault.data.NoticeKind

/** Speech bubbles next to the video: blocks per sender, emote-only messages. */
class ChatBubbleTest {
    private fun message(at: Double, user: String, text: String = "hello") = ChatMessage(at, user, text, "#FF69B4")

    private fun places(vararg messages: ChatMessage) = bubblePlaces(messages.toList()).map { it.first to it.last }

    @Test fun `consecutive messages of one person form a block`() = assertEquals(
        listOf(true to false, false to false, false to true, true to true),
        places(message(1.0, "Alice"), message(2.0, "ALICE"), message(60.0, "Alice"), message(61.0, "Bernd")),
    )

    @Test fun `a long pause starts a new block`() = assertEquals(
        listOf(true to false, false to true, true to true),
        places(message(0.0, "Alice"), message(120.0, "Alice"), message(240.1, "Alice")),
    )

    @Test fun `a block ends before its time gets stale even without a pause`() = assertEquals(
        listOf(true to false, false to true, true to false, false to true),
        places(message(0.0, "Alice"), message(100.0, "Alice"), message(200.0, "Alice"), message(300.0, "Alice")),
    )

    @Test fun `messages without a name are not grouped`() = assertEquals(
        listOf(true to true, true to true),
        places(message(1.0, ""), message(2.0, "")),
    )

    @Test fun `a system line separates blocks`() {
        val raid = ChatMessage(2.0, "Alice", "Alice brings 3 people", null, isNotice = true, noticeKind = NoticeKind.Raid)
        assertEquals(
            listOf(true to true, true to true, true to true),
            places(message(1.0, "Alice"), raid, message(3.0, "Alice")),
        )
    }

    @Test fun `no messages means no blocks`() = assertEquals(emptyList<BubblePlace>(), bubblePlaces(emptyList()))

    @Test fun `only pure emote messages count as emote-only`() {
        fun emotes(text: String, vararg at: IntRange) =
            ChatMessage(1.0, "Alice", text, null, emotes = at.map { ChatEmote("25", it.first, it.last) })
        assertTrue(isEmoteOnly(emotes("Kappa", 0..4)))
        assertTrue(isEmoteOnly(emotes("Kappa Kappa", 0..4, 6..10)))
        assertFalse(isEmoteOnly(emotes("ha Kappa", 3..7)))
        assertFalse(isEmoteOnly(emotes("")))
        val seven = List(7) { "Kappa" }.joinToString(" ")
        assertFalse("many emotes would otherwise stay huge", isEmoteOnly(emotes(seven, *Array(7) { it * 6..it * 6 + 4 })))
    }
}
