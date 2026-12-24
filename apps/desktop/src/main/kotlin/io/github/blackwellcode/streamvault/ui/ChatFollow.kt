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
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/**
 * Whether the chat follows new messages. Only the user decides this (swipe, mouse wheel); own
 * jumps to the end do not count. The list is only at the end when it cannot be scrolled
 * any further: a merely cut-off last line is not enough, otherwise a small step up
 * and back would go unnoticed and the chat would stop following.
 */
@Composable
internal fun rememberChatFollow(listState: LazyListState): MutableState<Boolean> {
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
        // Mouse wheel does not produce a DragInteraction: whoever scrolls back to the end with the wheel gets following back.
        launch {
            snapshotFlow { !listState.canScrollForward }.collect { end ->
                if (end && !follow.value && !userDragged) follow.value = true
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

/** Count of open row menus in the enclosing chat list; while any is open, auto-scroll is paused. */
internal val LocalOpenChatMenus = compositionLocalOf<MutableIntState?> { null }

/** Mouse wheel up stops following, unless the list has nothing left at the top. */
internal fun Modifier.stopFollowOnWheelUp(listState: LazyListState, follow: MutableState<Boolean>): Modifier =
    onWheelUp { if (listState.canScrollBackward) follow.value = false }

/** Jumps to the bottom and resumes following chat. */
@Composable
internal fun BoxScope.NewestButton(label: String = "Latest", onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp).focusProperties { canFocus = false },
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Text(label, fontSize = 12.sp)
    }
}
