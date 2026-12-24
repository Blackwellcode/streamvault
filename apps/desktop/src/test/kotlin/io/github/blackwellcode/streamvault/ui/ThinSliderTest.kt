package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Timeline and volume: dragging, clicking, and the smoothed chat wave. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class ThinSliderTest {
    private val events = mutableListOf<String>()
    private var enabled by mutableStateOf(true)
    private val tasks = SceneDispatcher()
    private var time = 0L

    /** 216 px wide: 8 px inset per side, so 2 px per percent. */
    private fun slider(block: ImageComposeScene.() -> Unit) {
        val scene = ImageComposeScene(216, 22, Density(1f), coroutineContext = tasks) {
            ThinSlider(
                value = 0.5f,
                label = "Timeline",
                enabled = enabled,
                onDrag = { events += if (it == null) "End" else "%.2f".format(java.util.Locale.ROOT, it) },
                onCommit = { events += "Jump %.2f".format(java.util.Locale.ROOT, it) },
                modifier = Modifier.fillMaxSize(),
            )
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

    private fun ImageComposeScene.send(type: PointerEventType, x: Float, left: Boolean = false, right: Boolean = false, button: PointerButton? = null) {
        sendPointerEvent(type, Offset(x, 11f), buttons = PointerButtons(isPrimaryPressed = left, isSecondaryPressed = right), button = button)
        settle()
    }

    @Test fun `a click seeks to the position`() = slider {
        send(PointerEventType.Move, 58f)
        send(PointerEventType.Press, 58f, left = true, button = PointerButton.Primary)
        send(PointerEventType.Release, 58f, button = PointerButton.Primary)
        assertEquals(listOf("0.25", "Jump 0.25", "End"), events)
    }

    @Test fun `dragging seeks only at the end, even past the edge`() = slider {
        send(PointerEventType.Move, 108f)
        send(PointerEventType.Press, 108f, left = true, button = PointerButton.Primary)
        send(PointerEventType.Move, 158f, left = true)
        send(PointerEventType.Move, 400f, left = true)
        assertEquals(listOf("0.50", "0.75", "1.00"), events)
        send(PointerEventType.Release, 400f, button = PointerButton.Primary)
        assertEquals(listOf("0.50", "0.75", "1.00", "Jump 1.00", "End"), events)
    }

    @Test fun `the right mouse button does not seek`() = slider {
        send(PointerEventType.Move, 58f)
        send(PointerEventType.Press, 58f, right = true, button = PointerButton.Secondary)
        send(PointerEventType.Release, 58f, button = PointerButton.Secondary)
        assertEquals(emptyList<String>(), events)
    }

    @Test fun `it does not react without a duration`() {
        enabled = false
        slider {
            send(PointerEventType.Move, 58f)
            send(PointerEventType.Press, 58f, left = true, button = PointerButton.Primary)
            send(PointerEventType.Release, 58f, button = PointerButton.Primary)
            assertEquals(emptyList<String>(), events)
        }
    }

    @Test fun `a cancelled drag does not seek`() = slider {
        send(PointerEventType.Move, 108f)
        send(PointerEventType.Press, 108f, left = true, button = PointerButton.Primary)
        enabled = false
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        settle()
        assertEquals(listOf("0.50", "End"), events)
    }

    @Test fun `the position stays valid at tiny widths`() {
        assertEquals(0f, sliderFraction(5f, 10f, 8f))
        assertEquals(0f, sliderFraction(-20f, 216f, 8f))
        assertEquals(1f, sliderFraction(300f, 216f, 8f))
    }

    @Test fun `the chat wave is smooth and keeps its peak`() {
        val wave = smoothActivity(floatArrayOf(0f, 0f, 0f, 0.5f, 0f, 0f, 0f))
        assertEquals(1f, wave[3])
        assertTrue(wave[2] in 0.5f..0.9f && wave[1] in 0.1f..0.4f && wave[0] < 0.1f)
        assertEquals(wave[2], wave[4])
    }

    @Test fun `the wave stays flat without chat`() {
        assertArrayEquals(FloatArray(4), smoothActivity(FloatArray(4)), 0f)
        assertArrayEquals(FloatArray(0), smoothActivity(FloatArray(0)), 0f)
    }
}
