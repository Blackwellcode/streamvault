package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** Window without Windows title bar: custom buttons, dragging at free spots, top edge. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class WindowControlsTest {
    private val events = mutableListOf<String>()
    private val tasks = SceneDispatcher()
    private var time = 0L
    private var clock = 10_000L

    private val actions = WindowActions(
        minimize = { events += "min" },
        toggleMaximize = { events += "max" },
        close = { events += "close" },
        startMove = { events += "drag" },
        startResizeTop = { events += "top-edge" },
    )

    /** 400×200 px: a 40 px button at the top left, the window buttons at the top right (262..400). */
    private fun window(height: Dp = WindowDragHeight, doubleClick: Boolean = true, block: ImageComposeScene.() -> Unit) {
        val scene = ImageComposeScene(400, 200, Density(1f), coroutineContext = tasks) {
            Box(Modifier.fillMaxSize().windowDragArea(height, actions.startMove, actions.toggleMaximize.takeIf { doubleClick })) {
                Box(Modifier.size(40.dp).clickable { events += "button" })
                WindowResizeEdge(actions)
                WindowControls(actions, maximized = false, Modifier.align(Alignment.TopEnd))
            }
        }
        try {
            scene.settle()
            scene.block()
        } finally {
            scene.close()
        }
    }

    private fun ImageComposeScene.settle() = repeat(4) {
        tasks.runPending()
        render(time)
        time += 16_000_000L
    }

    private fun ImageComposeScene.send(type: PointerEventType, x: Float, y: Float, left: Boolean = false, right: Boolean = false, button: PointerButton? = null) {
        clock += 20
        sendPointerEvent(type, Offset(x, y), timeMillis = clock,
            buttons = PointerButtons(isPrimaryPressed = left, isSecondaryPressed = right), button = button)
        settle()
    }

    private fun ImageComposeScene.press(x: Float, y: Float) {
        send(PointerEventType.Move, x, y)
        send(PointerEventType.Press, x, y, left = true, button = PointerButton.Primary)
    }

    private fun ImageComposeScene.release(x: Float, y: Float) = send(PointerEventType.Release, x, y, button = PointerButton.Primary)

    private fun ImageComposeScene.click(x: Float, y: Float) { press(x, y); release(x, y) }

    private fun ImageComposeScene.drag(x: Float, y: Float, dx: Float) {
        press(x, y)
        send(PointerEventType.Move, x + dx, y, left = true)
        release(x + dx, y)
    }

    @Test fun `the three buttons sit flush at the top right`() = window {
        click(285f, 18f)
        click(331f, 18f)
        click(399f, 10f)
        assertEquals(listOf("min", "max", "close"), events)
    }

    @Test fun `the window can be dragged at an empty spot`() = window {
        drag(150f, 30f, 20f)
        assertEquals(listOf("drag"), events)
    }

    @Test fun `a drag reports once, the next one again`() = window {
        press(150f, 30f)
        send(PointerEventType.Move, 170f, 30f, left = true)
        send(PointerEventType.Move, 190f, 30f, left = true)
        // Windows has taken over the mouse: the release never arrives, only a movement without a button.
        send(PointerEventType.Move, 190f, 40f)
        drag(150f, 30f, 20f)
        assertEquals(listOf("drag", "drag"), events)
    }

    @Test fun `no dragging on a button`() = window {
        drag(10f, 20f, 60f)
        click(10f, 20f)
        assertEquals(listOf("button"), events)
    }

    @Test fun `nothing moves below the strip or with the right button`() = window {
        drag(150f, 64f, 40f)
        send(PointerEventType.Move, 150f, 30f)
        send(PointerEventType.Press, 150f, 30f, right = true, button = PointerButton.Secondary)
        send(PointerEventType.Move, 190f, 30f, right = true)
        send(PointerEventType.Release, 190f, 30f, button = PointerButton.Secondary)
        assertEquals(emptyList<String>(), events)
    }

    @Test fun `the whole mini player drags, without double click`() = window(Dp.Infinity, doubleClick = false) {
        click(150f, 180f)
        click(150f, 180f)
        drag(150f, 180f, 20f)
        assertEquals(listOf("drag"), events)
    }

    @Test fun `a double click maximizes, two slow clicks do not`() = window {
        click(150f, 30f)
        clock += 1000
        click(150f, 30f)
        assertEquals(emptyList<String>(), events)
        click(150f, 30f)
        assertEquals(listOf("max"), events)
    }

    @Test fun `the top edge resizes`() = window {
        press(150f, 2f)
        assertEquals(listOf("top-edge"), events)
    }

    /** See [AppDialog]: Compose dialogs crash the app with `compose.layers.type=WINDOW`. */
    @Test fun `the app uses no Compose dialogs`() {
        val forbidden = Regex("""(?<![A-Za-z])(Dialog|AlertDialog|BasicAlertDialog|ModalBottomSheet|DatePickerDialog|TimePickerDialog)\(""")
        val hits = File("src/main/kotlin").walk().filter { it.extension == "kt" }.flatMap { file ->
            file.readLines().filter { forbidden.containsMatchIn(it) }.map { "${file.name}: ${it.trim()}" }
        }.toList()
        assertEquals(emptyList<String>(), hits)
    }
}
