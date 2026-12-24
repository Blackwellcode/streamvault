package io.github.blackwellcode.streamvault.ui

import android.util.Log
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlinx.coroutines.delay
import kotlin.math.roundToLong

/** Shortest trim length; the server rejects shorter ranges (CLIP_TRIM_MIN_SEC). */
internal const val TRIM_MIN_SEC = 0.5

/** Tolerance above which a trim counts as the "whole clip" (server: CLIP_TRIM_NOOP_SEC). */
internal const val TRIM_NOOP_SEC = 0.5

/**
 * Trimming a finished clip: preview, range via dual slider; saving creates a new clip on the
 * server (original stays). The preview loads the clip via [dataSourceFactory]
 * (session cookie) and plays only the selected range.
 */
@OptIn(UnstableApi::class)
@Composable
fun ClipTrimDialog(
    mediaUrl: String,
    dataSourceFactory: DataSource.Factory,
    initialDurationSec: Double?,
    onSave: (startSec: Double, endSec: Double) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val player = remember(mediaUrl) {
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            // Own audio focus: the background player pauses as soon as the preview plays.
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                true,
            )
            .build()
            .apply {
                setMediaItem(MediaItem.fromUri(mediaUrl))
                prepare()
            }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    // App in the background: the preview has no notification to stop it, so pause here.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { player.pause() }

    var durationSec by remember { mutableDoubleStateOf(initialDurationSec?.takeIf { it > 0 } ?: 0.0) }
    var start by remember { mutableDoubleStateOf(0.0) }
    var end by remember { mutableDoubleStateOf(durationSec) }
    var failed by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    // Read during composition so PlayerView reliably updates when toggling pause/play.
    val keepScreenOn = playing

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) failed = false
                val d = player.duration
                if (playbackState == Player.STATE_READY && d != C.TIME_UNSET && d > 0) {
                    val real = d / 1000.0
                    if (durationSec <= 0.0 || end > real || end <= 0.0) end = real
                    durationSec = real
                    if (start > real) start = 0.0
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                Log.e(TAG, "Could not load clip preview", error)
                failed = true
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    // Preview stops at the right handle.
    LaunchedEffect(playing, end) {
        while (playing) {
            if (player.currentPosition / 1000.0 >= end) {
                player.pause()
                break
            }
            delay(100)
        }
    }

    // Landscape: smaller video so the slider stays visible without scrolling.
    val screenHeightDp = LocalConfiguration.current.screenHeightDp
    val videoMaxWidth = if (screenHeightDp < 500) (screenHeightDp * 0.3f * 16f / 9f).dp else Dp.Unspecified

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier = Modifier
                .padding(16.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .background(Vault.SurfaceElevated, RoundedCornerShape(16.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val ready = durationSec > TRIM_MIN_SEC
            val wholeClip = ready && isWholeClip(start, end, durationSec)
            // Only the content scrolls: in landscape the buttons below always remain visible.
            Column(
                modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Trim clip", color = Vault.Heading)
                AndroidView(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .widthIn(max = videoMaxWidth)
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .background(Color.Black, RoundedCornerShape(8.dp)),
                    factory = { ctx ->
                        inflatePlayerView(ctx).apply {
                            useController = false
                            setPlayer(player)
                        }
                    },
                    update = { view -> view.syncKeepScreenOn(keepScreenOn) },
                    onRelease = { it.player = null },
                )
                if (failed) Text("Preview could not be loaded. “Preview” tries again.", color = Vault.Error)
                RangeSlider(
                    value = start.toFloat()..end.toFloat().coerceAtLeast(start.toFloat()),
                    onValueChange = { r ->
                        // Compare as Float: start is Double, the slider emits Float.
                        val moved = if (r.start != start.toFloat()) TrimHandle.START else TrimHandle.END
                        val (s, e) = clampTrimRange(r.start.toDouble(), r.endInclusive.toDouble(), durationSec, TRIM_MIN_SEC, moved)
                        start = s
                        end = e
                        player.pause()
                        player.seekTo(((if (moved == TrimHandle.START) s else e) * 1000).roundToLong())
                    },
                    valueRange = 0f..durationSec.toFloat().coerceAtLeast(0.1f),
                    enabled = ready,
                    colors = SliderDefaults.colors(
                        thumbColor = Vault.Accent,
                        activeTrackColor = Vault.Accent,
                        inactiveTrackColor = Vault.ProgressTrack,
                    ),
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
                if (wholeClip) {
                    Text("Adjust start or end, then save.", color = Vault.Text2)
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    // After a load error even without a known duration: allow retry.
                    enabled = ready || failed,
                    colors = trimButtonColors(),
                    onClick = {
                        if (playing) {
                            player.pause()
                        } else {
                            if (player.playbackState == Player.STATE_IDLE) player.prepare()
                            player.seekTo((start * 1000).roundToLong())
                            player.play()
                        }
                    },
                ) { Text(if (playing) "Stop" else "Preview") }
                TextButton(onClick = onDismiss) { Text("Cancel", color = Vault.Text2) }
                TextButton(
                    colors = trimButtonColors(),
                    enabled = ready && end - start >= TRIM_MIN_SEC && !wholeClip,
                    onClick = {
                        player.pause()
                        onSave(start, end)
                    },
                ) { Text("Save") }
            }
        }
    }
}

private const val TAG = "StreamVaultTrim"

@Composable
private fun trimButtonColors() = ButtonDefaults.textButtonColors(contentColor = Vault.AccentBright, disabledContentColor = Vault.TextMuted)

/** true if the range covers practically the whole clip; the server rejects that as a copy (CLIP_TRIM_NOOP_SEC). */
internal fun isWholeClip(start: Double, end: Double, durationSec: Double, toleranceSec: Double = TRIM_NOOP_SEC): Boolean =
    durationSec > 0.0 && start <= toleranceSec && end >= durationSec - toleranceSec

internal enum class TrimHandle { START, END }

internal fun clampTrimRange(
    start: Double,
    end: Double,
    durationSec: Double,
    minLenSec: Double = 0.5,
    moved: TrimHandle
): Pair<Double, Double> {
    if (durationSec <= minLenSec) {
        return Pair(0.0, durationSec.coerceAtLeast(0.0))
    }

    var s = start.coerceIn(0.0, durationSec)
    var e = end.coerceIn(0.0, durationSec)

    when (moved) {
        TrimHandle.START -> {
            s = s.coerceAtMost(e - minLenSec).coerceAtLeast(0.0)
            if (e - s < minLenSec) {
                e = (s + minLenSec).coerceAtMost(durationSec)
            }
        }
        TrimHandle.END -> {
            e = e.coerceAtLeast(s + minLenSec).coerceAtMost(durationSec)
            if (e - s < minLenSec) {
                s = (e - minLenSec).coerceAtLeast(0.0)
            }
        }
    }

    // Round to milliseconds: avoid floating-point artifacts like 1.7000000000000002 in display and requests.
    return Pair(roundToMs(s), roundToMs(e))
}

private fun roundToMs(sec: Double): Double = (sec * 1000).roundToLong() / 1000.0

internal fun formatTrimTime(sec: Double): String {
    val t = (sec.coerceAtLeast(0.0) * 10).roundToLong()
    return "${t / 600}:${((t % 600) / 10).toString().padStart(2, '0')}.${t % 10}"
}