package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.awtEventOrNull
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.toOffset
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import java.awt.Cursor

/**
 * Chat column with the floating user card [card] beside it (null = none open). The card appears to the left of the chat
 * at the click height; whatever carries the passed Modifier acts as the drag handle.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun ChatWithUserCard(
    modifier: Modifier = Modifier,
    card: (@Composable (dragHandle: Modifier) -> Unit)?,
    chat: @Composable () -> Unit,
) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    val pressY = remember { FloatArray(1) }
    Box(
        modifier
            .onSizeChanged { size = it }
            .onPointerEvent(PointerEventType.Press, PointerEventPass.Initial) { pressY[0] = it.changes.first().position.y },
    ) {
        chat()
        if (card != null) UserPopout(size, remember { pressY[0].toInt() }, card)
    }
}

/**
 * Separate window above the video (`compose.layers.type=WINDOW`): the video surface covered Compose content in the main window.
 * Non-focusable so player shortcuts keep working.
 */
@Composable
private fun UserPopout(column: IntSize, pressY: Int, card: @Composable (dragHandle: Modifier) -> Unit) {
    val density = LocalDensity.current
    val gap = with(density) { CARD_GAP.roundToPx() }
    val height = with(density) { column.height.toDp() }.coerceIn(CARD_MIN_HEIGHT, CARD_HEIGHT)
    val app = LocalAppWindow.current
    val others = remember(app) { app?.ownedWindows.orEmpty().toSet() }
    // Position dragged by the user, measured from the top-left corner of the chat column.
    var moved by remember { mutableStateOf<IntOffset?>(null) }
    val placed = remember { arrayOf(IntOffset.Zero) }
    val position = remember(moved, gap, pressY) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize,
            ): IntOffset {
                placed[0] = moved ?: userCardPosition(anchorBounds, popupContentSize, pressY, gap)
                return anchorBounds.topLeft + placed[0]
            }
        }
    }
    Popup(
        popupPositionProvider = position,
        properties = PopupProperties(
            focusable = false, dismissOnBackPress = false, dismissOnClickOutside = false, clippingEnabled = false,
        ),
    ) {
        Box(
            Modifier
                .size(CARD_WIDTH, height)
                .shadow(12.dp, CardShape)
                .clip(CardShape)
                .border(1.dp, Vault.Border, CardShape),
        ) {
            card(Modifier.dragBy(start = { placed[0] }, onMove = { moved = it }))
        }
    }
    // This popup has no focus and is therefore not covered by [keepClicksInPopups], but it has buttons.
    LaunchedEffect(app) {
        app?.ownedWindows.orEmpty().filterNot { it in others }.forEach { it.catchClicks() }
    }
}

/** Initial position from the top-left corner of [chat]: to its left at the click height, otherwise clamped to the window edge. */
internal fun userCardPosition(chat: IntRect, card: IntSize, pressY: Int, gap: Int): IntOffset = IntOffset(
    x = (chat.left - gap - card.width).coerceAtLeast(0) - chat.left,
    y = (pressY - card.height / 4).coerceIn(0, (chat.height - card.height).coerceAtLeast(0)),
)

/** Dragging with the left mouse button moves the card: starting position from [start], new positions sent to [onMove]. */
private fun Modifier.dragBy(start: () -> IntOffset, onMove: (IntOffset) -> Unit): Modifier =
    pointerHoverIcon(MoveCursor).pointerInput(Unit) {
        awaitPointerEventScope {
            var grab: Grab? = null
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull() ?: continue
                when (event.type) {
                    PointerEventType.Press ->
                        grab = if (event.buttons.isPrimaryPressed && !change.isConsumed) {
                            Grab(start(), event.screenPosition(), change.position + start().toOffset())
                        } else {
                            null
                        }
                    // Without a pressed button, the release event was lost (e.g. when switching windows).
                    PointerEventType.Move -> if (!event.buttons.isPrimaryPressed) grab = null else grab?.let { from ->
                        val delta = if (from.screen != null) {
                            // The window moves along during the drag; only the screen position is reliable.
                            (event.screenPosition() ?: return@let) - from.screen
                        } else {
                            change.position + start().toOffset() - from.local
                        }
                        onMove(from.card + delta.round())
                        change.consume()
                    }
                    PointerEventType.Release -> grab = null
                }
            }
        }
    }

private class Grab(val card: IntOffset, val screen: Offset?, val local: Offset)

/** Mouse position on screen in pixels; null without a real mouse event (tests). */
private fun PointerEvent.screenPosition(): Offset? {
    val mouse = awtEventOrNull ?: return null
    val scale = mouse.component?.graphicsConfiguration?.defaultTransform?.scaleX?.toFloat() ?: 1f
    return Offset(mouse.xOnScreen * scale, mouse.yOnScreen * scale)
}

private val CardShape = RoundedCornerShape(12.dp)
private val CARD_WIDTH = 340.dp
private val CARD_HEIGHT = 480.dp
private val CARD_MIN_HEIGHT = 240.dp
private val CARD_GAP = 8.dp
private val MoveCursor = PointerIcon(Cursor(Cursor.MOVE_CURSOR))
