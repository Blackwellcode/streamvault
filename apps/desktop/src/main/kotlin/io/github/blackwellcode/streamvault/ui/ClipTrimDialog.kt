package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import io.github.blackwellcode.streamvault.desktop.player.SeekGuard
import io.github.blackwellcode.streamvault.desktop.player.VlcSupport
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter
import uk.co.caprica.vlcj.player.component.EmbeddedMediaPlayerComponent
import kotlin.math.roundToLong

internal const val TRIM_MIN_SEC = 0.5

@Composable
fun ClipTrimDialog(
    mediaUrl: String,
    initialDurationSec: Double?,
    onSave: (startSec: Double, endSec: Double) -> Unit,
    onDismiss: () -> Unit,
) {
    if (!remember { VlcSupport.discover() }) {
        AppDialog(onDismiss) { Text("libVLC not found", Modifier.padding(24.dp), color = Vault.Text) }
        return
    }
    var durationSec by remember(mediaUrl) { mutableDoubleStateOf(initialDurationSec?.takeIf { it > 0 } ?: 0.0) }
    var start by remember(mediaUrl) { mutableDoubleStateOf(0.0) }
    var end by remember(mediaUrl) { mutableDoubleStateOf(durationSec) }
    var playing by remember(mediaUrl) { mutableStateOf(false) }
    var positionSec by remember(mediaUrl) { mutableDoubleStateOf(0.0) }
    val component = remember(mediaUrl) { EmbeddedMediaPlayerComponent() }
    val player = remember(component) { component.mediaPlayer() }
    val seekGuard = remember(component) { SeekGuard() }

    DisposableEffect(player, mediaUrl) {
        val listener = object : MediaPlayerEventAdapter() {
            override fun playing(mediaPlayer: MediaPlayer) { playing = true }
            override fun paused(mediaPlayer: MediaPlayer) { playing = false }
            override fun stopped(mediaPlayer: MediaPlayer) { playing = false }
            // libVLC does not emit “stopped” at end of media.
            override fun finished(mediaPlayer: MediaPlayer) { playing = false }
            override fun timeChanged(mediaPlayer: MediaPlayer, newTime: Long) {
                if (seekGuard.accepts(newTime)) positionSec = newTime / 1000.0
            }
            override fun lengthChanged(mediaPlayer: MediaPlayer, newLength: Long) {
                if (newLength > 0) {
                    val real = newLength / 1000.0
                    if (durationSec <= 0.0 || end > real || end <= 0.0) end = real
                    durationSec = real
                    if (start > real) start = 0.0
                }
            }
        }
        player.events().addMediaPlayerEventListener(listener)
        onDispose {
            player.events().removeMediaPlayerEventListener(listener)
            component.release()
        }
    }

    LaunchedEffect(component, mediaUrl) {
        while (isActive && !component.videoSurfaceComponent().isDisplayable) delay(50)
        player.media().play(mediaUrl)
    }
    LaunchedEffect(playing, end) {
        while (playing) {
            if (positionSec >= end) {
                player.controls().setPause(true)
                break
            }
            delay(100)
        }
    }

    AppVideoDialog("Trim clip", width = 560.dp, onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Trim clip", color = Vault.Heading)
            SwingPanel(
                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black),
                factory = { component },
            )
            val ready = durationSec > TRIM_MIN_SEC
            RangeSlider(
                value = start.toFloat()..end.toFloat().coerceAtLeast(start.toFloat()),
                onValueChange = { range ->
                    val moved = if (range.start != start.toFloat()) TrimHandle.START else TrimHandle.END
                    val (newStart, newEnd) = clampTrimRange(range.start.toDouble(), range.endInclusive.toDouble(), durationSec, TRIM_MIN_SEC, moved)
                    start = newStart
                    end = newEnd
                    player.controls().setPause(true)
                    player.controls().setTime(((if (moved == TrimHandle.START) newStart else newEnd) * 1000).roundToLong())
                },
                valueRange = 0f..durationSec.toFloat().coerceAtLeast(0.1f),
                enabled = ready,
                colors = SliderDefaults.colors(thumbColor = Vault.Accent, activeTrackColor = Vault.Accent,
                    inactiveTrackColor = Vault.ProgressTrack),
                modifier = Modifier.semantics {
                    contentDescription = "Clip range"
                    stateDescription = "Start ${formatTrimTime(start)}, end ${formatTrimTime(end)}"
                },
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(formatTrimTime(start), color = Vault.Text2)
                Text("Length ${formatTrimTime(end - start)}", color = Vault.Text)
                Text(formatTrimTime(end), color = Vault.Text2)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = ready, onClick = {
                    if (playing) player.controls().setPause(true) else {
                        // Play first, then seek: after end of media (stopped), setTime otherwise has no effect.
                        val startMs = (start * 1000).roundToLong()
                        // An old position at the end of the clip would stop the preview immediately.
                        positionSec = start
                        seekGuard.begin(startMs)
                        player.controls().play()
                        player.controls().setTime(startMs)
                    }
                }) { Text(if (playing) "Stop" else "Preview", color = Vault.AccentBright) }
                TextButton(onClick = onDismiss) { Text("Cancel", color = Vault.Text2) }
                TextButton(enabled = ready && end - start >= TRIM_MIN_SEC, onClick = {
                    player.controls().setPause(true)
                    onSave(start, end)
                }) { Text("Save", color = Vault.AccentBright) }
            }
        }
    }
}

internal enum class TrimHandle { START, END }

internal fun clampTrimRange(
    start: Double,
    end: Double,
    durationSec: Double,
    minLenSec: Double = 0.5,
    moved: TrimHandle,
): Pair<Double, Double> {
    if (durationSec <= minLenSec) return Pair(0.0, durationSec.coerceAtLeast(0.0))
    var s = start.coerceIn(0.0, durationSec)
    var e = end.coerceIn(0.0, durationSec)
    when (moved) {
        TrimHandle.START -> {
            s = s.coerceAtMost(e - minLenSec).coerceAtLeast(0.0)
            if (e - s < minLenSec) e = (s + minLenSec).coerceAtMost(durationSec)
        }
        TrimHandle.END -> {
            e = e.coerceAtLeast(s + minLenSec).coerceAtMost(durationSec)
            if (e - s < minLenSec) s = (e - minLenSec).coerceAtLeast(0.0)
        }
    }
    return Pair(roundToMs(s), roundToMs(e))
}

private fun roundToMs(sec: Double): Double = (sec * 1000).roundToLong() / 1000.0

internal fun formatTrimTime(sec: Double): String {
    val tenths = (sec.coerceAtLeast(0.0) * 10).roundToLong()
    return "${tenths / 600}:${((tenths % 600) / 10).toString().padStart(2, '0')}.${tenths % 10}"
}
