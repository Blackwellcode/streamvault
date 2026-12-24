package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import io.github.blackwellcode.streamvault.data.ChatBadges
import io.github.blackwellcode.streamvault.data.ChatMessage
import io.github.blackwellcode.streamvault.desktop.chat.ChatIndex
import io.github.blackwellcode.streamvault.desktop.chat.ChatLine

/** After clicks in the chat, the player keys must still reach the player. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class ChatFocusTest {
    private var keys = 0
    private var time = 0L
    private val tasks = SceneDispatcher()

    /** Player area as in PlayerScreen: keys only arrive while focus is within it. */
    private fun player(content: @Composable () -> Unit, keep: Boolean = false, block: ImageComposeScene.() -> Unit) {
        val scene = ImageComposeScene(width = 340, height = 400, density = Density(1f), coroutineContext = tasks) {
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { focus.requestFocus() }
            StreamVaultTheme {
                Box(
                    Modifier.fillMaxSize().onPreviewKeyEvent {
                        if (it.type == KeyEventType.KeyDown && it.key == Key.K) keys++
                        false
                    }.then(if (keep) Modifier.keepPlayerFocus(focus) else Modifier.focusRequester(focus)).focusable(),
                ) { content() }
            }
        }
        try {
            scene.settle()
            scene.assertKeyArrives("before the click")
            scene.block()
        } finally {
            scene.close()
        }
    }

    private fun ImageComposeScene.settle() = repeat(25) {
        tasks.runPending()
        render(time)
        time += 16_000_000L
        Thread.sleep(10)
    }

    private fun ImageComposeScene.click(x: Float, y: Float) {
        sendPointerEvent(PointerEventType.Move, Offset(x, y))
        sendPointerEvent(PointerEventType.Press, Offset(x, y), buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
        sendPointerEvent(PointerEventType.Release, Offset(x, y), buttons = PointerButtons(), button = PointerButton.Primary)
        settle()
    }

    private fun ImageComposeScene.assertKeyArrives(step: String) {
        val before = keys
        sendKeyEvent(KeyEvent(Key.K, KeyEventType.KeyDown))
        sendKeyEvent(KeyEvent(Key.K, KeyEventType.KeyUp))
        assertEquals(step, before + 1, keys)
    }

    @Test fun `jump to newest button`() {
        var shown by mutableStateOf(true)
        player({ Box(Modifier.fillMaxSize()) { if (shown) NewestButton { shown = false } } }) {
            click(170f, 375f)
            assertFalse(shown)
            assertKeyArrives("after the click")
        }
    }

    @Test fun `click a search hit and clear the search`() {
        var query by mutableStateOf("hello")
        val index = ChatIndex(1).put(0, List(5) { ChatMessage(it * 60.0, "Alice", "hello $it", null) })
        var jumps = 0
        player({
            Column {
                Box(Modifier.fillMaxWidth().height(30.dp))
                if (query.isNotEmpty()) ChatSearchResults(index, query, { jumps++ })
            }
        }) {
            click(60f, 80f)
            assertEquals(1, jumps)
            assertKeyArrives("after the jump")
            query = ""
            settle()
            assertKeyArrives("after clearing")
        }
    }

    @Test fun `cross in the search field`() {
        var query by mutableStateOf("hello")
        player({ ChatSearchField(query, { query = it }, {}, {}, Modifier.fillMaxWidth()) }) {
            click(322f, 15f)
            assertEquals("", query)
            assertKeyArrives("after clearing")
        }
    }

    @Test fun `chat search opens via the magnifier and closes again`() {
        var open by mutableStateOf(false)
        var query by mutableStateOf("hello")
        var typing = false
        player({
            SearchableChat(
                available = true,
                open = open,
                query = query,
                onOpen = { open = true },
                onClose = { open = false },
                onQuery = { query = it },
                onFocusChange = { typing = it },
            ) { Box(Modifier.fillMaxSize()) }
        }, keep = true) {
            click(316f, 24f)
            assertEquals(true, open)
            assertEquals("The magnifier brings focus into the field", true, typing)
            click(313f, 24f)
            assertEquals(false, open)
            assertEquals("", query)
            assertFalse(typing)
            assertKeyArrives("after closing")
        }
    }

    @Test fun `open and close the user card`() {
        var user by mutableStateOf<String?>(null)
        val message = ChatMessage(75.0, "Alice", "hello", null)
        player({
            CompositionLocalProvider(LocalChatActions provides ChatActions({ user = it })) {
                val open = user
                if (open == null) {
                    ChatMessageRow(message, ChatBadges.Empty, overlay = false, timeLabel = "00:01:15")
                } else {
                    ChatUserPanel(open, listOf(ChatLine(75.0, "Alice", "hello")), message, ChatBadges.Empty, { "1:15" }, { user = null })
                }
            }
        }) {
            click(75f, 11f)
            assertEquals("Alice", user)
            assertKeyArrives("card open")
            click(315f, 25f)
            assertEquals(null, user)
            assertKeyArrives("card closed")
        }
    }

    @Test fun `the player takes focus back when a focused button disappears`() {
        var shown by mutableStateOf(true)
        player({ if (shown) Button({ shown = false }) { Text("gone") } }, keep = true) {
            click(30f, 25f)
            assertFalse(shown)
            assertKeyArrives("after the click")
        }
    }
}
