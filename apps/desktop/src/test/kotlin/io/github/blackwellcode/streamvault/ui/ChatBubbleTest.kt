package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import io.github.blackwellcode.streamvault.data.ChatBadges
import io.github.blackwellcode.streamvault.data.ChatEmote
import io.github.blackwellcode.streamvault.data.ChatMessage
import io.github.blackwellcode.streamvault.data.NoticeKind

/** Speech bubbles next to the video: blocks per sender, pure emotes, click targets. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class ChatBubbleTest {
    private val opened = java.util.concurrent.CopyOnWriteArrayList<String>()

    @Before fun keepBrowserClosed() {
        browse = { opened += it.toString() }
    }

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

    /** Clicks through the whole area and collects which targets there are. */
    private fun targets(actions: (MutableSet<String>) -> ChatActions): Set<String> {
        val hits = linkedSetOf<String>()
        val tasks = SceneDispatcher()
        val line = message(75.0, "Alice", "hello @Bob see twitch.tv/carol")
        val scene = ImageComposeScene(340, 120, Density(1f), coroutineContext = tasks) {
            CompositionLocalProvider(LocalChatActions provides actions(hits)) {
                Box(Modifier.fillMaxSize()) {
                    Column {
                        ChatBubbleRow(line, ChatBadges.Empty, BubblePlace(first = true, last = false), "0:01:15")
                        ChatBubbleRow(message(76.0, "Alice", "one more"), ChatBadges.Empty, BubblePlace(first = false, last = true), "0:01:16")
                    }
                }
            }
        }
        try {
            var time = 0L
            repeat(6) { tasks.runPending(); scene.render(time); time += 16_000_000L }
            for (y in 1 until 120 step 4) for (x in 1 until 340 step 4) {
                val at = Offset(x.toFloat(), y.toFloat())
                scene.sendPointerEvent(PointerEventType.Move, at)
                scene.sendPointerEvent(PointerEventType.Press, at, buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
                scene.sendPointerEvent(PointerEventType.Release, at, buttons = PointerButtons(), button = PointerButton.Primary)
            }
            tasks.runPending()
        } finally {
            scene.close()
        }
        return hits
    }

    @Test fun `name, time, mention and link are clickable`() {
        val hits = targets { found -> ChatActions({ found += it }, { found += it.toString() }) }
        assertEquals("the second bubble has no timestamp of its own", setOf("Alice", "75.0", "Bob"), hits)
        Thread.sleep(100) // the browser opens in its own thread
        assertEquals(setOf("https://twitch.tv/carol"), opened.toSet())
    }

    @Test fun `the time does not seek in live chat`() =
        assertEquals(setOf("Alice", "Bob"), targets { found -> ChatActions({ found += it }) })
}
