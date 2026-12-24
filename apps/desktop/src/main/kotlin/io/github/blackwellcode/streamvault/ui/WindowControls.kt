package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.awt.Cursor

/** What the UI can do with its window without the Windows title bar. */
internal class WindowActions(
    val minimize: () -> Unit,
    val toggleMaximize: () -> Unit,
    val close: () -> Unit,
    /** Drag the window while holding down the mouse button. */
    val startMove: () -> Unit,
    /** Drag the top edge with the pressed mouse button. */
    val startResizeTop: () -> Unit,
)

/** null while the window still has its Windows title bar. */
internal val LocalWindowActions = compositionLocalOf<WindowActions?> { null }

/** Width kept free at the top right for the window buttons; 0 in fullscreen and in the mini-player. */
internal val LocalWindowControlsInset = compositionLocalOf { 0.dp }

private val CONTROL_WIDTH = 46.dp
private val CONTROL_HEIGHT = 36.dp
internal val WindowControlsWidth = CONTROL_WIDTH * 3

/** Free areas in this strip along the top edge can be used to drag the window. */
internal val WindowDragHeight = 64.dp

private val DRAG_SLOP = 4.dp
private val RESIZE_EDGE = 5.dp
private val CloseHover = Color(0xFFC42B1C)

/** Minimize, maximize, close: flush in the corner so the mouse can still hit them at the screen edge. */
@Composable
internal fun WindowControls(actions: WindowActions, maximized: Boolean, modifier: Modifier = Modifier) {
    Row(modifier.clip(RoundedCornerShape(bottomStart = 12.dp)).background(Vault.Background.copy(alpha = 0.6f))) {
        ControlButton(VaultIcons.WindowMinimize, "Minimize", onClick = actions.minimize)
        ControlButton(
            if (maximized) VaultIcons.WindowRestore else VaultIcons.WindowMaximize,
            if (maximized) "Restore" else "Maximize",
            onClick = actions.toggleMaximize,
        )
        ControlButton(VaultIcons.CloseLine, "Close", hover = CloseHover, iconSize = 18.dp, onClick = actions.close)
    }
}

@Composable
private fun ControlButton(
    icon: ImageVector,
    label: String,
    hover: Color = Color.White.copy(alpha = 0.12f),
    iconSize: Dp = 16.dp,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(
        Modifier
            .size(CONTROL_WIDTH, CONTROL_HEIGHT)
            .background(if (hovered) hover else Color.Transparent)
            .hoverable(interaction)
            // As on Windows: never reachable via Tab; use Alt+F4 and Win+Arrow instead.
            .focusProperties { canFocus = false }
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = if (hovered) Color.White else Vault.Text2, modifier = Modifier.size(iconSize))
    }
}

/** Invisible strip along the top edge: without a title bar, the window has no edge of its own to drag there. */
@Composable
internal fun WindowResizeEdge(actions: WindowActions, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(RESIZE_EDGE)
            .pointerHoverIcon(PointerIcon(Cursor(Cursor.N_RESIZE_CURSOR)))
            .pointerInput(actions) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (!currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                    down.consume()
                    actions.startResizeTop()
                }
            },
    )
}

/**
 * Free areas in the top [height] drag the window; double-click calls [onDoubleClick]. Buttons, cards and
 * sliders consume the press first and remain unaffected.
 */
internal fun Modifier.windowDragArea(height: Dp, onMove: () -> Unit, onDoubleClick: (() -> Unit)?): Modifier =
    pointerInput(height, onMove, onDoubleClick) {
        var lastClick = Long.MIN_VALUE / 2
        awaitEachGesture {
            val down = awaitFirstDown()
            if (down.position.y >= height.toPx() || !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
            if (onDoubleClick != null && down.uptimeMillis - lastClick < viewConfiguration.doubleTapTimeoutMillis) {
                lastClick = Long.MIN_VALUE / 2
                down.consume()
                onDoubleClick()
                return@awaitEachGesture
            }
            while (true) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                if (change.isConsumed) return@awaitEachGesture
                if (!change.pressed) {
                    lastClick = down.uptimeMillis
                    return@awaitEachGesture
                }
                if ((change.position - down.position).getDistance() > DRAG_SLOP.toPx()) {
                    change.consume()
                    onMove()
                    return@awaitEachGesture
                }
            }
        }
    }
