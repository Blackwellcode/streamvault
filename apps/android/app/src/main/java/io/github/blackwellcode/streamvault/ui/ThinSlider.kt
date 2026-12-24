package io.github.blackwellcode.streamvault.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp

/** Distance of the track from the edge so the thumb is fully visible even at the far ends. */
internal val THIN_SLIDER_INSET = 8.dp

/** Distance of the track from the bottom edge: the swipe area extends upward beyond the track. */
internal val THIN_SLIDER_TRACK_BOTTOM = 16.dp

/** Position of the track under [x]; the track starts and ends [inset] from the edge. */
internal fun sliderFraction(x: Float, width: Float, inset: Float): Float {
    val track = width - 2 * inset
    return if (track > 0f) ((x - inset) / track).coerceIn(0f, 1f) else 0f
}

/**
 * Slim slider of the player bar: thin track with a round thumb, both grow while dragging.
 * [onDrag] reports the position while dragging and null at the end, [onCommit] the position on release.
 */
@Composable
internal fun ThinSlider(
    value: Float,
    buffered: Float,
    label: String,
    state: String,
    fill: Brush,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    glow: Color = Color.White,
    /** Sections already seen live (0..1), as yellow marks on the track. */
    marks: List<ClosedFloatingPointRange<Float>> = emptyList(),
    onDrag: (Float?) -> Unit = {},
    onCommit: (Float) -> Unit = {},
) {
    var dragged by remember { mutableStateOf<Float?>(null) }
    val currentOnDrag by rememberUpdatedState(onDrag)
    val currentOnCommit by rememberUpdatedState(onCommit)
    val growth by animateFloatAsState(if (dragged != null) 1f else 0f, tween(120), label = "sliderGrowth")
    val shown = (dragged ?: value).coerceIn(0f, 1f)

    Canvas(
        modifier
            .systemGestureExclusion()
            .semantics {
                contentDescription = label
                stateDescription = state
                progressBarRangeInfo = ProgressBarRangeInfo(shown, 0f..1f)
                if (enabled) setProgress { target ->
                    val at = target.coerceIn(0f, 1f)
                    currentOnDrag(at)
                    currentOnCommit(at)
                    currentOnDrag(null)
                    true
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown()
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
        val y = size.height - THIN_SLIDER_TRACK_BOTTOM.toPx()
        val thickness = lerp(4.dp.toPx(), 7.dp.toPx(), growth)
        val at = inset + track * shown
        bar(inset, inset + track, y, thickness, SolidColor(Vault.ProgressTrack))
        if (!enabled) return@Canvas
        val loaded = inset + track * buffered.coerceIn(0f, 1f)
        if (loaded > at) bar(at, loaded, y, thickness, SolidColor(Vault.ProgressTrack))
        bar(inset, at, y, thickness, fill)
        for (mark in marks) {
            val (from, width) = markSpan(mark, track, 2.dp.toPx())
            // Thinner than the track: progress and buffer remain visible underneath.
            bar(inset + from, inset + from + width, y, thickness / 2, SolidColor(Vault.WatchedLive))
        }
        val knob = Offset(at, y)
        if (growth > 0f) drawCircle(glow.copy(alpha = 0.25f * growth), 16.dp.toPx() * growth, knob)
        drawCircle(Color.White, lerp(6.dp.toPx(), 9.dp.toPx(), growth), knob)
    }
}

private fun DrawScope.bar(from: Float, to: Float, y: Float, thickness: Float, brush: Brush) =
    drawRoundRect(brush, Offset(from, y - thickness / 2), Size(to - from, thickness), CornerRadius(thickness / 2))
