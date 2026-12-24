package io.github.blackwellcode.streamvault.ui

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.blackwellcode.streamvault.desktop.player.PlaybackState

/** Shared bar: buttons, volume, and holding it against fading out. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class PlayerControlBarTest {
    private val events = mutableListOf<String>()
    private val tasks = SceneDispatcher()
    private var time = 0L

    private fun bar(mini: Boolean = false, block: ImageComposeScene.() -> Unit) {
        val scene = ImageComposeScene(480, 60, Density(1f), coroutineContext = tasks) {
            PlayerControlBar(
                playback = PlaybackState(isPlaying = true, volume = 50),
                muted = false,
                chatVisible = false,
                chatAvailable = true,
                mini = mini,
                onToggleMini = { events += "Mini" },
                onTogglePause = { events += "Pause" },
                onToggleMute = { events += "Audio" },
                onVolume = { events += "Volume $it" },
                onToggleChat = { events += "Chat" },
                onHold = { events += if (it) "held" else "released" },
            ) { LivePill() }
        }
        try {
            scene.settle()
            scene.block()
        } finally {
            scene.close()
        }
    }

    private fun ImageComposeScene.settle() = repeat(6) {
        tasks.runPending()
        render(time)
        time += 16_000_000L
    }

    private fun ImageComposeScene.send(type: PointerEventType, x: Float, left: Boolean = false, button: PointerButton? = null) {
        sendPointerEvent(type, Offset(x, 26f), buttons = PointerButtons(isPrimaryPressed = left), button = button)
        settle()
    }

    private fun ImageComposeScene.click(x: Float) {
        send(PointerEventType.Move, x)
        send(PointerEventType.Press, x, left = true, button = PointerButton.Primary)
        send(PointerEventType.Release, x, button = PointerButton.Primary)
    }

    @Test fun `the buttons call their action`() = bar {
        click(30f)
        click(78f)
        click(408f)
        click(450f)
        assertEquals(listOf("Pause", "Audio", "Chat", "Mini"), events)
    }

    @Test fun `volume follows the drag and keeps the bar visible`() = bar {
        // Slider: 100 + 96 wide, track 108 to 188.
        send(PointerEventType.Move, 148f)
        send(PointerEventType.Press, 148f, left = true, button = PointerButton.Primary)
        assertEquals(listOf("held", "Volume 50"), events)
        send(PointerEventType.Move, 300f, left = true)
        assertEquals("Volume 100", events.last())
        assertTrue("released" !in events)
        send(PointerEventType.Release, 300f, button = PointerButton.Primary)
        assertEquals("released", events.last())
    }

    @Test fun `the bar is not kept held when it disappears during a hold`() {
        bar {
            send(PointerEventType.Move, 148f)
            send(PointerEventType.Press, 148f, left = true, button = PointerButton.Primary)
        }
        tasks.runPending()
        assertEquals("released", events.last())
    }

    @Test fun `the mini player has no chat button`() = bar(mini = true) {
        click(408f)
        assertEquals(emptyList<String>(), events)
    }
}
