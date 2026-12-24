package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipRect

/**
 * Chat activity as a soft wave over the timeline; [activity] per section 0..1.
 * Up to [played] (0..1) in the track color, gray after that.
 */
@Composable
internal fun ActivityCurve(activity: FloatArray, played: Float, modifier: Modifier = Modifier) {
    val wave = remember(activity) { smoothActivity(activity) }
    Canvas(modifier) {
        if (wave.isEmpty()) return@Canvas
        val step = size.width / wave.size
        fun x(i: Int) = (i + 0.5f) * step
        fun y(i: Int) = size.height * (1f - wave[i])
        val path = Path().apply {
            moveTo(0f, size.height)
            lineTo(0f, y(0))
            for (i in 0 until wave.lastIndex) quadraticTo(x(i), y(i), (x(i) + x(i + 1)) / 2, (y(i) + y(i + 1)) / 2)
            lineTo(size.width, y(wave.lastIndex))
            lineTo(size.width, size.height)
            close()
        }
        val split = size.width * played.coerceIn(0f, 1f)
        clipRect(right = split) { drawPath(path, Brush.verticalGradient(listOf(Vault.ProgressFill.copy(alpha = 0.75f), Vault.ProgressFill.copy(alpha = 0.25f)))) }
        clipRect(left = split) { drawPath(path, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.28f), Color.White.copy(alpha = 0.10f)))) }
    }
}

/** Smooths the sections via their neighbors; the strongest point stays at 1 so peaks remain visible. */
internal fun smoothActivity(activity: FloatArray): FloatArray {
    var wave = activity
    repeat(SMOOTHING) {
        val from = wave
        wave = FloatArray(from.size) { i ->
            (from[(i - 1).coerceAtLeast(0)] + 2 * from[i] + from[(i + 1).coerceAtMost(from.lastIndex)]) / 4
        }
    }
    val max = wave.maxOrNull() ?: return wave
    return if (max > 0f) FloatArray(wave.size) { (wave[it] / max).coerceIn(0f, 1f) } else wave
}

private const val SMOOTHING = 2
