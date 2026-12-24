package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import java.util.concurrent.CopyOnWriteArrayList
import org.jetbrains.skia.Bitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import io.github.blackwellcode.streamvault.data.ChatBadges
import io.github.blackwellcode.streamvault.data.ChatMessage
import io.github.blackwellcode.streamvault.data.LiveChatLine
import io.github.blackwellcode.streamvault.data.NoticeKind
import io.github.blackwellcode.streamvault.desktop.chat.ChatIndex
import io.github.blackwellcode.streamvault.desktop.chat.ChatLine

/** Clicks on real, drawn chat rows. */
@OptIn(ExperimentalComposeUiApi::class)
class ChatInteractionTest {
    private val users = mutableListOf<String>()
    private val jumps = mutableListOf<Double>()
    private var time = 0L
    private val tasks = SceneDispatcher()
    private val opened = CopyOnWriteArrayList<String>()

    /** Clicks on links and “Twitch profile” must not open a browser in the test. */
    @Before fun keepBrowserClosed() {
        browse = { opened += it.toString() }
    }

    private val message = ChatMessage(75.0, "Alice", "hello @Bob how are you", "#FF69B4")

    private fun scene(actions: ChatActions?, content: @Composable () -> Unit, block: ImageComposeScene.() -> Unit) {
        val scene = ImageComposeScene(width = 340, height = 400, density = Density(1f), coroutineContext = tasks) {
            CompositionLocalProvider(LocalChatActions provides actions) { Box(Modifier.fillMaxSize()) { content() } }
        }
        try {
            scene.settle()
            scene.block()
        } finally {
            scene.close()
        }
    }

    private fun ImageComposeScene.settle() = repeat(10) {
        tasks.runPending()
        render(time)
        time += 16_000_000L
        Thread.sleep(2)
    }

    private fun ImageComposeScene.click(x: Float, y: Float, button: PointerButton = PointerButton.Primary) {
        val down = PointerButtons(
            isPrimaryPressed = button == PointerButton.Primary,
            isSecondaryPressed = button == PointerButton.Secondary,
        )
        sendPointerEvent(PointerEventType.Move, Offset(x, y))
        sendPointerEvent(PointerEventType.Press, Offset(x, y), buttons = down, button = button)
        sendPointerEvent(PointerEventType.Release, Offset(x, y), buttons = PointerButtons(), button = button)
        settle()
    }

    /** Clicks along the row from left to right; returns what was triggered in order (without duplicates). */
    private fun ImageComposeScene.sweep(y: Float): List<String> {
        val hits = mutableListOf<String>()
        for (x in 2..338 step 4) {
            users.clear()
            jumps.clear()
            click(x.toFloat(), y)
            val hit = users.singleOrNull() ?: jumps.singleOrNull()?.toString() ?: "-"
            if (hits.lastOrNull() != hit) hits += hit
        }
        return hits
    }

    private val replay = ChatActions({ users += it }, { jumps += it })
    private val live = ChatActions({ users += it })

    @Composable private fun Row() = ChatMessageRow(message, ChatBadges.Empty, overlay = false, timeLabel = "00:01:15")

    @Test fun `time seeks while name and mention show the user`() = scene(replay, { Row() }) {
        assertEquals(listOf("75.0", "Alice", "Bob"), sweep(11f).filter { it != "-" })
    }

    @Test fun `nothing happens between targets and right of the text`() = scene(replay, { Row() }) {
        assertEquals(listOf("75.0", "-", "Alice", "-", "Bob", "-"), sweep(11f).dropWhile { it == "-" })
    }

    @Test fun `the time is not clickable in live chat`() = scene(live, { Row() }) {
        assertEquals(listOf("Alice", "Bob"), sweep(11f).filter { it != "-" })
    }

    @Test fun `without click targets the chat is display only`() = scene(null, { Row() }) {
        assertEquals(listOf("-"), sweep(11f))
    }

    @Test fun `right-clicking the name does not open the card`() = scene(replay, { Row() }) {
        for (x in 2..200 step 6) click(x.toFloat(), 11f, PointerButton.Secondary)
        assertEquals(emptyList<String>(), users)
    }

    @Test fun `the name in a system line is clickable`() {
        val raid = ChatMessage(10.0, "Carol", "Carol brings 12 people", null, isNotice = true, noticeKind = NoticeKind.Raid)
        scene(live, { ChatMessageRow(raid, ChatBadges.Empty, overlay = false, timeLabel = "00:00:10") }) {
            val hits = (20..60 step 4).flatMap { sweep(it.toFloat()) }.toSet()
            assertTrue("$hits", "Carol" in hits)
        }
    }

    @Test fun `the user card closes and seeks`() {
        var open by mutableStateOf(true)
        val lines = List(30) { ChatLine(60.0 * it, "Alice", "Message $it with https://example.org/page") }
        scene(replay, {
            StreamVaultTheme {
                if (open) {
                    ChatUserPanel(
                        "Alice", lines, message, ChatBadges.Empty,
                        timeLabel = { formatPlayerTime((it * 1000).toLong()) }, onClose = { open = false }, note = " in this VOD",
                    )
                }
            }
        }) {
            val jumped = (90..180 step 6).flatMap { y -> click(20f, y.toFloat()); jumps.toList() }
            assertTrue("$jumped", 60.0 in jumped)
            click(315f, 25f)
            assertEquals(false, open)
        }
    }

    @Test fun `in a search hit the name shows the user and the rest seeks`() {
        val hit = ChatMessage(75.0, "Alice", "hello everyone", null)
        val jumped = mutableListOf<Long>()
        scene(replay, { ChatSearchResults(ChatIndex(1).put(0, listOf(hit)), "hello", { jumped += it }) }) {
            repeat(3) { Thread.sleep(80); settle() } // Search runs with a delay and in the background
            click(300f, 36f)
            assertEquals(listOf(72_000L), jumped)
            assertEquals(emptyList<String>(), users)
            for (x in 20..110 step 3) if (users.isEmpty()) {
                jumped.clear()
                click(x.toFloat(), 36f)
            }
            assertEquals(listOf("Alice"), users)
            assertEquals("clicking the name does not jump", emptyList<Long>(), jumped)
        }
    }

    @Test fun `an open context menu pauses the chat`() {
        fun lines(count: Int) = List(count) { LiveChatLine(it + 1.0, "Alice", null, "hello $it") }
        var chat by mutableStateOf(lines(60))
        scene(live, { StreamVaultTheme { LiveChatOverlay(chat, overlay = false) } }) {
            // Without the lower edge: new rows move up there without the list running.
            fun look() = Bitmap.makeFromImage(render(time)).readPixels()!!.take(340 * 4 * 340)
            click(150f, 100f, PointerButton.Secondary)
            val before = look()
            chat = lines(90)
            settle()
            assertEquals("Menu open: the chat is paused", before, look())
            click(330f, 390f)
            settle()
            assertTrue("Menu closed: the chat keeps running", before != look())
            val end = look()
            chat = lines(120)
            settle()
            assertTrue("and follows new messages", end != look())
        }
    }

    @Test fun `clicking an empty spot of the card does not hit the chat below`() = scene(replay, {
        StreamVaultTheme {
            Row()
            ChatUserPanel("Zoe", emptyList(), null, ChatBadges.Empty, { "" }, {})
        }
    }) {
        for (x in 2..260 step 4) click(x.toFloat(), 11f)
        assertEquals(emptyList<String>(), users)
        assertEquals(emptyList<Double>(), jumps)
    }

    @Test fun `clicking a link opens exactly that address`() {
        val line = ChatMessage(75.0, "Alice", "twitch.tv/bob", null)
        scene(replay, { ChatMessageRow(line, ChatBadges.Empty, overlay = false, timeLabel = "00:01:15") }) {
            click(125f, 11f)
            assertEquals(listOf("https://twitch.tv/bob"), opened.toList())
        }
    }
}
