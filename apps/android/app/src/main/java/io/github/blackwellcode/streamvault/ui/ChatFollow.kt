package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * Whether chat follows new messages. Only user gestures (scrolling) change this; programmatic
 * jumps to the bottom do not count. The list counts as at the bottom only when it cannot scroll
 * further: a partially visible last row is not enough, otherwise a small scroll up and back
 * would go unnoticed and chat would stop following.
 */
@Composable
internal fun rememberChatFollow(listState: LazyListState, stickToEnd: Boolean = true): MutableState<Boolean> {
    val follow = remember { mutableStateOf(true) }
    LaunchedEffect(listState) {
        var userDragged = false
        launch {
            listState.interactionSource.interactions.collect {
                if (it is DragInteraction.Start) {
                    userDragged = true
                    follow.value = false // do not auto-scroll against the user's finger
                }
            }
        }
        launch {
            // Folding, rotating, keyboard: otherwise changing the list height would leave the bottom out of view.
            snapshotFlow { listState.layoutInfo.viewportSize }.drop(1).collect {
                val last = listState.layoutInfo.totalItemsCount - 1
                if (stickToEnd && follow.value && last >= 0) listState.scrollToEnd(last)
            }
        }
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (!scrolling && userDragged) {
                userDragged = false
                follow.value = !listState.canScrollForward
            }
        }
    }
    return follow
}

/** Scroll to the bottom edge of row [last], even if it is taller than the list. */
internal suspend fun LazyListState.scrollToEnd(last: Int) = scrollToItem(last, END_OFFSET_PX)

/** Larger than any row; the list clamps the value to its own end. */
private const val END_OFFSET_PX = 100_000

/** Count of open row menus in the enclosing chat list; while any is open, auto-scroll is paused. */
internal val LocalOpenChatMenus = compositionLocalOf<MutableIntState?> { null }

/** Jumps to the bottom and resumes following chat. */
@Composable
internal fun BoxScope.NewestButton(label: String = "Latest", onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Text(label, fontSize = 12.sp)
    }
}
