package io.github.blackwellcode.streamvault.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import io.github.blackwellcode.streamvault.live.StreamInfo
import io.github.blackwellcode.streamvault.live.StreamInfoFormat
import java.time.Instant
import java.time.ZoneId

/** Status line in the player header; unknown parts (null, false, 0) are left out. */
internal data class PlayerStatus(
    val startedAt: Instant? = null,
    val recording: Boolean = false,
    val watchedSec: Long = 0L,
)

/** Uptime only while the server reports the stream as live and a start time is known. */
internal fun livePlayerStatus(info: StreamInfo?, watchedSec: Long): PlayerStatus = PlayerStatus(
    startedAt = info?.startedAt?.takeIf { info.live },
    recording = info?.recording == true,
    watchedSec = watchedSec,
)

/** Uptime · Recording · Watched live, worded like the desktop app; empty when nothing is known. */
internal fun statusLine(status: PlayerStatus, now: Instant, zone: ZoneId = ZoneId.systemDefault()): AnnotatedString = buildAnnotatedString {
    fun separate() {
        if (length > 0) append(" · ")
    }
    StreamInfoFormat.liveSince(StreamInfo(startedAt = status.startedAt, live = true), now, zone)?.let { append(it) }
    if (status.recording) {
        separate()
        withStyle(SpanStyle(color = Vault.Live)) { append("Recording") }
    }
    if (status.watchedSec > 0) {
        separate()
        append(watchedLiveLabel(status.watchedSec))
    }
}

/** [statusLine] with running time; ticks every second, but only while the app is visible. */
@Composable
internal fun rememberStatusLine(status: PlayerStatus): AnnotatedString {
    val context = LocalContext.current
    val lifecycle = remember(context) { context.findActivity()?.lifecycle }
    val start = status.startedAt
    val now by produceState(Instant.now(), start, lifecycle) {
        if (start == null || lifecycle == null) return@produceState
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = Instant.now()
                delay(1_000L - System.currentTimeMillis() % 1_000L)
            }
        }
    }
    return remember(status, now) { statusLine(status, now) }
}
