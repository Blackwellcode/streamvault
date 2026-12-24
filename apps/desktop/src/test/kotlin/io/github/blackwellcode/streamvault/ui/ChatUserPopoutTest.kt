package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.Bitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import io.github.blackwellcode.streamvault.data.ChatBadges
import io.github.blackwellcode.streamvault.data.LiveChatLine
import io.github.blackwellcode.streamvault.desktop.chat.toLine

/** Floating user card: 800 × 600, green “Video” on the left, 300 px chat on the right. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class ChatUserPopoutTest {
    private var time = 0L
    private var keys = 0
    private val tasks = SceneDispatcher()
    private var user by mutableStateOf<String?>(null)

    @Before fun keepBrowserClosed() {
        browse = { }
    }

    private fun scene(block: ImageComposeScene.() -> Unit) {
        val chat = List(60) { LiveChatLine(it + 1.0, if (it % 2 == 0) "Alice" else "Bernd", "#FF69B4", "hello $it") }
        val scene = ImageComposeScene(width = 800, height = 600, density = Density(1f), coroutineContext = tasks) {
            val focus = remember { FocusRequester() }
            StreamVaultTheme {
                Row(
                    Modifier.fillMaxSize().onPreviewKeyEvent {
                        if (it.type == KeyEventType.KeyDown && it.key == Key.K) keys++
                        false
                    }.keepPlayerFocus(focus).focusable(),
                ) {
                    Box(Modifier.weight(1f).fillMaxHeight().background(Color.Green))
                    CompositionLocalProvider(LocalChatActions provides ChatActions({ user = it }, { })) {
                        ChatWithUserCard(
                            Modifier.width(300.dp).fillMaxHeight(),
                            card = user?.let { name ->
                                { handle ->
                                    val own = chat.filter { it.user == name }
                                    ChatUserPanel(
                                        name, own.map { it.toChatMessage().toLine() }, own.last().toChatMessage(), ChatBadges.Empty,
                                        timeLabel = ::formatChatTime, onClose = { user = null }, dragHandle = handle, note = " in loaded chat",
                                    )
                                }
                            },
                        ) { LiveChatOverlay(chat, overlay = false) }
                    }
                }
            }
        }
        try {
            scene.settle()
            scene.block()
        } finally {
            scene.close()
        }
    }

    private fun ImageComposeScene.settle() = repeat(20) {
        tasks.runPending()
        render(time)
        time += 16_000_000L
        Thread.sleep(4)
    }

    private fun ImageComposeScene.move(x: Float, y: Float, pressed: Boolean = false) =
        sendPointerEvent(PointerEventType.Move, Offset(x, y), buttons = PointerButtons(isPrimaryPressed = pressed))

    private fun ImageComposeScene.press(x: Float, y: Float) = sendPointerEvent(
        PointerEventType.Press, Offset(x, y), buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary,
    )

    private fun ImageComposeScene.release(x: Float, y: Float) {
        sendPointerEvent(PointerEventType.Release, Offset(x, y), buttons = PointerButtons(), button = PointerButton.Primary)
        settle()
    }

    private fun ImageComposeScene.click(x: Float, y: Float) {
        move(x, y)
        press(x, y)
        release(x, y)
    }

    /** Opens the card via the first name from height [y] onward; names are only above the bubbles, not in every row. */
    private fun ImageComposeScene.openCard(y: Float = 300f) {
        for (down in 0..80 step 8) if (user == null) click(520f, y + down)
        assertTrue("no name hit", user != null)
        settle()
    }

    /** Card outline: everything in the “Video” that is clearly no longer green. */
    private fun ImageComposeScene.card(): IntRect? {
        val bitmap = Bitmap.makeFromImage(render(time))
        fun covered(x: Int, y: Int) = Color(bitmap.getColor(x, y)).let { it.green - it.red < 0.35f }
        val xs = (0 until 500).filter { x -> (0 until 600 step 5).any { covered(x, it) } }
        val ys = (0 until 600).filter { y -> (0 until 500 step 5).any { covered(it, y) } }
        return if (xs.isEmpty()) null else IntRect(xs.first(), ys.first(), xs.last() + 1, ys.last() + 1)
    }

    private fun ImageComposeScene.assertKeyArrives(step: String) {
        val before = keys
        sendKeyEvent(KeyEvent(Key.K, KeyEventType.KeyDown))
        sendKeyEvent(KeyEvent(Key.K, KeyEventType.KeyUp))
        assertEquals(step, before + 1, keys)
    }

    @Test fun `the card floats left of the chat and leaves it uncovered`() = scene {
        fun chat() = Bitmap.makeFromImage(render(time)).let { b -> (510 until 800 step 7).flatMap { x -> (0 until 200 step 7).map { b.getColor(x, it) } } }
        assertEquals(null, card())
        val before = chat()
        openCard()
        move(50f, 590f)
        settle()
        val card = card()!!
        assertTrue("$card", card.right in 485..495 && card.width in 335..350 && card.height in 475..490)
        assertEquals(before, chat())
    }

    @Test fun `the card can be moved by its header`() = scene {
        openCard()
        val before = card()!!
        val x = before.left + 200f
        val y = before.top + 12f
        move(x, y)
        press(x, y)
        for (step in 1..10) {
            move(x - 8 * step, y + 4 * step, pressed = true)
            settle()
        }
        release(x - 80, y + 40)
        val after = card()!!
        assertEquals(IntOffset(-80, 40), after.topLeft - before.topLeft)
        move(x, y)
        settle()
        assertEquals("after releasing, it stays in place", after, card())
    }

    @Test fun `player keys keep working and the cross closes`() = scene {
        openCard()
        assertKeyArrives("card open")
        val card = card()!!
        click(card.left + 100f, card.top + 300f)
        assertKeyArrives("after clicking into the card")
        click(card.right - 24f, card.top + 26f)
        assertEquals(null, user)
        assertEquals(null, card())
        assertKeyArrives("card closed")
    }

    @Test fun `the initial position stays inside the chat area`() {
        val chat = IntRect(500, 40, 800, 640)
        val card = IntSize(340, 480)
        assertEquals(IntOffset(-348, 0), userCardPosition(chat, card, pressY = 10, gap = 8))
        assertEquals(IntOffset(-348, 120), userCardPosition(chat, card, pressY = 590, gap = 8))
        assertEquals("narrow window: at the left edge", IntOffset(-500, 60), userCardPosition(chat, IntSize(600, 480), 180, 8))
        assertEquals("low window: at the top", 0, userCardPosition(IntRect(500, 40, 800, 300), card, 200, 8).y)
    }
}
