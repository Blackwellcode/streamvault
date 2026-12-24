package io.github.blackwellcode.streamvault.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp

/** Distance of the track from the edge so the thumb is fully visible even at the far ends. */
internal val THIN_SLIDER_INSET = 8.dp

/** Position of the track under [x]; the track starts and ends [inset] from the edge. */
internal fun sliderFraction(x: Float, width: Float, inset: Float): Float {
    val track = width - 2 * inset
    return if (track > 0f) ((x - inset) / track).coerceIn(0f, 1f) else 0f
}

/**
 * Slim player slider: thin track, round thumb, both grow under the mouse.
 * [onDrag] reports the position while dragging and null at the end, [onCommit] the position on release.
 * Intentionally does not take keyboard focus: arrow keys and space belong to the player.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun ThinSlider(
    value: Float,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    fill: Brush = SolidColor(Color.White),
    glow: Color = Color.White,
    /** Marked sections (0..1) below the track, e.g. parts already watched live. */
    marks: List<ClosedFloatingPointRange<Float>> = emptyList(),
    onDrag: (Float?) -> Unit = {},
    onCommit: (Float) -> Unit = {},
) {
    var dragged by remember { mutableStateOf<Float?>(null) }
    var hovered by remember { mutableStateOf(false) }
    var hoverX by remember { mutableFloatStateOf(0f) }
    val currentOnDrag by rememberUpdatedState(onDrag)
    val currentOnCommit by rememberUpdatedState(onCommit)
    val active = enabled && (hovered || dragged != null)
    val growth by animateFloatAsState(if (active) 1f else 0f, tween(120))
    val shown = (dragged ?: value).coerceIn(0f, 1f)

    Canvas(
        modifier
            .semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(shown, 0f..1f)
                if (enabled) setProgress { target ->
                    val at = target.coerceIn(0f, 1f)
                    currentOnDrag(at)
                    currentOnCommit(at)
                    currentOnDrag(null)
                    true
                }
            }
            .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .onPointerEvent(PointerEventType.Enter) {
                hovered = true
                hoverX = it.changes.first().position.x
            }
            .onPointerEvent(PointerEventType.Exit) { hovered = false }
            .onPointerEvent(PointerEventType.Move) { hoverX = it.changes.first().position.x }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (!currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                    fun moveTo(x: Float) = sliderFraction(x, size.width.toFloat(), THIN_SLIDER_INSET.toPx()).also {
                        dragged = it
                        currentOnDrag(it)
                    }
                    try {
                        down.consume()
                        var at = moveTo(down.position.x)
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            // If the bar disappears while dragging, Compose reports an already-consumed release.
                            if (change.isConsumed) break
                            change.consume()
                            if (!change.pressed) {
                                currentOnCommit(at)
                                break
                            }
                            at = moveTo(change.position.x)
                        }
                    } finally {
                        dragged = null
                        currentOnDrag(null)
                    }
                }
            },
    ) {
        val inset = THIN_SLIDER_INSET.toPx()
        val track = size.width - 2 * inset
        if (track <= 0f) return@Canvas
        val thickness = lerp(4.dp.toPx(), 6.dp.toPx(), growth)
        val at = inset + track * shown
        bar(inset, inset + track, thickness, SolidColor(Vault.ProgressTrack))
        val markHeight = 2.dp.toPx()
        for (mark in marks) {
            val (from, width) = markSpan(mark, track, markHeight)
            drawRect(Vault.WatchedLive, Offset(inset + from, center.y + 5.dp.toPx()), Size(width, markHeight))
        }
        if (!enabled) return@Canvas
        // Lighter strip up to the mouse: a click would jump there.
        val hoverAt = hoverX.coerceIn(inset, inset + track)
        if (hovered && dragged == null && hoverAt > at) bar(inset, hoverAt, thickness, SolidColor(Vault.ProgressTrack))
        bar(inset, at, thickness, fill)
        val knob = Offset(at, center.y)
        if (growth > 0f) drawCircle(glow.copy(alpha = 0.22f * growth), 12.dp.toPx() * growth, knob)
        drawCircle(Color.White, lerp(5.dp.toPx(), 7.5.dp.toPx(), growth), knob)
    }
}

private fun DrawScope.bar(from: Float, to: Float, thickness: Float, brush: Brush) =
    drawRoundRect(brush, Offset(from, center.y - thickness / 2), Size(to - from, thickness), CornerRadius(thickness / 2))
