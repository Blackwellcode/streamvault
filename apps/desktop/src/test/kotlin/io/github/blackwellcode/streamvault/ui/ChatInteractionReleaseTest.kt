package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
class ChatInteractionReleaseTest {
    @Test fun `releasing outside triggers nothing`() {
        val users = mutableListOf<String>()
        val tasks = SceneDispatcher()
        val scene = ImageComposeScene(width = 240, height = 80, density = Density(1f), coroutineContext = tasks) {
            val text = remember { buildAnnotatedString { userTarget("Alice") { append("Alice") } } }
            CompositionLocalProvider(LocalChatActions provides ChatActions({ users += it })) {
                Box(Modifier.fillMaxSize()) { ChatText(text) }
            }
        }
        try {
            repeat(5) { tasks.runPending(); scene.render(it * 16_000_000L) }
            scene.sendPointerEvent(PointerEventType.Move, Offset(15f, 10f))
            scene.sendPointerEvent(
                PointerEventType.Press,
                Offset(15f, 10f),
                buttons = PointerButtons(isPrimaryPressed = true),
            )
            scene.sendPointerEvent(PointerEventType.Release, Offset(220f, 70f), buttons = PointerButtons())
            repeat(5) { tasks.runPending(); scene.render((it + 5) * 16_000_000L) }
            assertEquals(emptyList<String>(), users)
        } finally {
            scene.close()
        }
    }
}
