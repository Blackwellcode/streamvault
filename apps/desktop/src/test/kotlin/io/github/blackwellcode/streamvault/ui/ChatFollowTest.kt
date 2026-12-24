package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
class ChatFollowTest {
    private lateinit var follow: MutableState<Boolean>
    private lateinit var list: LazyListState
    private var time = 0L
    private val tasks = SceneDispatcher()

    /** List 200 px high with [rows] rows at [rowHeight] px, as when jumping to the end in the chat. */
    private fun chat(rows: Int, rowHeight: Int, block: ImageComposeScene.() -> Unit) {
        val scene = ImageComposeScene(width = 300, height = 200, density = Density(1f), coroutineContext = tasks) {
            list = rememberLazyListState()
            follow = rememberChatFollow(list)
            LaunchedEffect(follow.value) { if (follow.value) list.scrollToItem(rows - 1) }
            LazyColumn(Modifier.fillMaxSize().stopFollowOnWheelUp(list, follow), list) {
                items(rows) { Text("Row $it", Modifier.height(rowHeight.dp)) }
            }
        }
        try {
            scene.settle()
            scene.block()
        } finally {
            scene.close()
        }
    }

    private fun ImageComposeScene.settle() = repeat(60) {
        tasks.runPending()
        render(time)
        time += 16_000_000L
        Thread.sleep(4)
    }

    private fun ImageComposeScene.wheel(y: Float) {
        sendPointerEvent(PointerEventType.Scroll, Offset(100f, 100f), scrollDelta = Offset(0f, y))
        settle()
    }

    @Test fun `a small step up stops following and returning to the end resumes it`() = chat(10, 150) {
        assertTrue(follow.value)
        assertFalse(list.canScrollForward)
        wheel(-0.2f)
        assertTrue("last row must still be partially visible", list.layoutInfo.visibleItemsInfo.last().index == 9)
        assertTrue(list.canScrollForward)
        assertFalse(follow.value)
        wheel(1f)
        assertFalse(list.canScrollForward)
        assertTrue(follow.value)
    }

    @Test fun `a short chat without scroll range keeps following`() = chat(2, 50) {
        wheel(-1f)
        assertTrue(follow.value)
    }
}
