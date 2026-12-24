package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import io.github.blackwellcode.streamvault.data.LiveWatchHistory
import io.github.blackwellcode.streamvault.data.Vod
import io.github.blackwellcode.streamvault.data.WatchedLive

/** Account live watch times for cards, the channel page, and the player. */
val LocalLiveWatch = compositionLocalOf { LiveWatchHistory() }

@Composable
internal fun watchedLiveOf(vod: Vod): WatchedLive? = LocalLiveWatch.current.recording(vod.channel, vod.name)

/** Watched duration without seconds: "under 1 min", "42 min", "1 h 5 min". */
internal fun formatWatched(sec: Long): String {
    val minutes = sec / 60
    return when {
        minutes < 1 -> "under 1 min"
        minutes < 60 -> "$minutes min"
        minutes % 60 == 0L -> "${minutes / 60} h"
        else -> "${minutes / 60} h ${minutes % 60} min"
    }
}

internal fun watchedLiveLabel(sec: Long): String = "Watched live: ${formatWatched(sec)}"

/** Yellow segments on the thumbnail edge: these parts were already watched live. */
@Composable
internal fun WatchedLiveStrip(ranges: List<ClosedFloatingPointRange<Float>>, modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxWidth().height(4.dp)) {
        drawRect(Vault.ProgressTrack)
        for (range in ranges) {
            val (from, width) = markSpan(range, size.width, 2.dp.toPx())
            drawRect(Vault.WatchedLive, Offset(from, 0f), Size(width, size.height))
        }
    }
}

/** Start and width of a marker on a track; short segments stay visible via [min]. */
internal fun markSpan(range: ClosedFloatingPointRange<Float>, track: Float, min: Float): Pair<Float, Float> {
    val width = ((range.endInclusive - range.start) * track).coerceIn(min.coerceAtMost(track), track)
    return (range.start * track).coerceAtMost(track - width) to width
}
