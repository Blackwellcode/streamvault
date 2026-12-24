package io.github.blackwellcode.streamvault.ui

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import io.github.blackwellcode.streamvault.chat.ChatIndex
import io.github.blackwellcode.streamvault.chat.LocalChatFilter

/** Bar height with timeline (VOD) and without (live); this is how much space the chat reserves above the video. */
internal val VOD_BAR_HEIGHT = 100.dp
internal val LIVE_BAR_HEIGHT = 56.dp

/** How long the VOD player controls remain visible without touch input. */
internal const val CONTROLS_TIMEOUT_MS = 5_000L

/** Whether controls auto-hide: only during playback, never while scrubbing or in settings. */
internal fun controlsAutoHide(playing: Boolean, held: Boolean, settingsOpen: Boolean): Boolean =
    playing && !held && !settingsOpen

/** Elapsed time without leading zero hours: 4:05 or 1:04:05. */
internal fun formatPlayerTime(ms: Long): String {
    val sec = ms.coerceAtLeast(0L) / 1_000
    val h = sec / 3_600
    val m = sec / 60 % 60
    return if (h > 0) "%d:%02d:%02d".format(Locale.ROOT, h, m, sec % 60) else "%d:%02d".format(Locale.ROOT, m, sec % 60)
}

/** Margins to keep clear in fullscreen; excludes the keyboard so the bar does not jump up while searching. */
@Composable
internal fun playerBarInsets(): WindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)

/**
 * Shared control bar for VOD and live players at the bottom edge: [timeline] on top, below it on the left
 * playback, [skip], audio ([muted] null: no button), and [status], and on the right [trailing].
 * [onTouch] reports taps outside the buttons.
 */
@Composable
internal fun PlayerControlBar(
    playing: Boolean,
    muted: Boolean?,
    fullscreen: Boolean,
    onTogglePlay: () -> Unit,
    onToggleMute: () -> Unit,
    onTouch: () -> Unit,
    modifier: Modifier = Modifier,
    timeline: (@Composable () -> Unit)? = null,
    skip: @Composable RowScope.() -> Unit = {},
    trailing: @Composable RowScope.() -> Unit = {},
    status: @Composable RowScope.() -> Unit,
) {
    val currentOnTouch by rememberUpdatedState(onTouch)
    Column(
        modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f), Color.Black.copy(alpha = 0.85f))))
            // Tapping empty space must not dismiss the bar.
            .pointerInput(Unit) { detectTapGestures { currentOnTouch() } }
            .then(
                if (fullscreen) {
                    Modifier.windowInsetsPadding(playerBarInsets().only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                } else {
                    Modifier
                },
            ),
    ) {
        if (timeline != null) timeline() else Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth().height(BUTTON_SIZE).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BarButton(if (playing) "Pause" else "Play", onTogglePlay) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(Vault.Accent))
                BarIcon(if (playing) VaultIcons.Pause else VaultIcons.Play, size = 20.dp)
            }
            skip()
            if (muted != null) {
                BarButton("Audio", onToggleMute, stateDescription = if (muted) "muted" else "on") {
                    BarIcon(if (muted) VaultIcons.VolumeOff else VaultIcons.Volume)
                }
            }
            Row(
                Modifier.weight(1f).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) { status() }
            trailing()
        }
        Spacer(Modifier.height(4.dp))
    }
}

/**
 * VOD player control bar. Polls position only while visible.
 * [onHold] reports whether the timeline is currently held.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun VodControlBar(
    player: Player?,
    playing: Boolean,
    muted: Boolean?,
    fullscreen: Boolean,
    seekStepMs: Long,
    chatIndex: ChatIndex?,
    /** Segments already watched live (0..1). */
    marks: List<ClosedFloatingPointRange<Float>>,
    onToggleMute: () -> Unit,
    onTouch: () -> Unit,
    onHold: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var positionMs by remember { mutableLongStateOf(player?.currentPosition ?: 0L) }
    var bufferedMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(player?.duration?.coerceAtLeast(0L) ?: 0L) }
    var dragged by remember { mutableStateOf<Float?>(null) }
    fun read() {
        positionMs = player?.currentPosition?.coerceAtLeast(0L) ?: 0L
        bufferedMs = player?.bufferedPosition?.coerceAtLeast(0L) ?: 0L
        durationMs = player?.duration?.coerceAtLeast(0L) ?: 0L
    }
    LaunchedEffect(player) {
        while (true) {
            read()
            delay(POSITION_POLL_MS)
        }
    }
    val duration = durationMs
    fun fractionOf(ms: Long) = if (duration > 0) (ms.toFloat() / duration).coerceIn(0f, 1f) else 0f
    fun seek(target: Long) {
        player?.seekTo(target)
        // Read immediately, otherwise the thumb jumps back to the old position until the next poll.
        read()
        onTouch()
    }
    val fraction = dragged ?: fractionOf(positionMs)
    val shownMs = dragged?.let { (it * duration).toLong() } ?: positionMs
    val filter = LocalChatFilter.current
    // Chat activity above the timeline once the full chat is loaded (search, user card).
    val activity by produceState<FloatArray?>(null, chatIndex, filter, duration) {
        val index = chatIndex?.takeIf { it.loadedChunks > 0 && duration > 0 }
        if (index == null) {
            value = null
            return@produceState
        }
        delay(ACTIVITY_DEBOUNCE_MS)
        value = withContext(Dispatchers.Default) {
            index.density(duration / 1000.0, ACTIVITY_BUCKETS) { !it.isNotice && !filter.hidesLine(it.user, it.text, it.isNotice) }
        }
    }
    PlayerControlBar(
        playing = playing,
        muted = muted,
        fullscreen = fullscreen,
        onTogglePlay = {
            Util.handlePlayPauseButtonAction(player)
            onTouch()
        },
        onToggleMute = {
            onToggleMute()
            onTouch()
        },
        onTouch = onTouch,
        modifier = modifier,
        timeline = {
            PlayerTimeline(
                fraction = fraction,
                buffered = fractionOf(bufferedMs),
                state = "${formatPlayerTime(shownMs)} of ${formatPlayerTime(duration)}",
                enabled = duration > 0,
                activity = activity,
                marks = marks,
                onDrag = {
                    dragged = it
                    onHold(it != null)
                },
                onSeek = { seek((it * duration).toLong()) },
            )
        },
        skip = {
            SkipButton(forward = false, seconds = seekStepMs / 1_000) {
                seek(GestureMath.seekTarget(player?.currentPosition ?: 0L, duration, -seekStepMs))
            }
            SkipButton(forward = true, seconds = seekStepMs / 1_000) {
                seek(GestureMath.seekTarget(player?.currentPosition ?: 0L, duration, seekStepMs))
            }
        },
    ) { PlayerTime(shownMs, duration) }
}

/** Full-width timeline with chat activity rendered as a wave above it. */
@Composable
private fun PlayerTimeline(
    fraction: Float,
    buffered: Float,
    state: String,
    enabled: Boolean,
    activity: FloatArray?,
    marks: List<ClosedFloatingPointRange<Float>>,
    onDrag: (Float?) -> Unit,
    onSeek: (Float) -> Unit,
) {
    val from = Vault.ProgressFill
    val to = Vault.AccentBright
    val fill = remember(from, to) { Brush.horizontalGradient(listOf(from, lerp(from, to, 0.6f))) }
    Box(Modifier.fillMaxWidth().height(BUTTON_SIZE).padding(horizontal = 8.dp)) {
        if (activity != null) {
            ActivityCurve(
                activity,
                fraction,
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = THIN_SLIDER_INSET)
                    .padding(bottom = THIN_SLIDER_TRACK_BOTTOM)
                    .fillMaxWidth()
                    .height(16.dp),
            )
        }
        ThinSlider(
            value = fraction,
            buffered = buffered,
            label = "Timeline",
            state = state,
            fill = fill,
            modifier = Modifier.fillMaxWidth().height(BUTTON_SIZE),
            enabled = enabled,
            glow = to,
            marks = marks,
            onDrag = onDrag,
            onCommit = onSeek,
        )
    }
}

/** Jump by [seconds]: circular arrow with the seconds inside. */
@Composable
private fun SkipButton(forward: Boolean, seconds: Long, onClick: () -> Unit) {
    BarButton("$seconds seconds ${if (forward) "forward" else "back"}", onClick) {
        BarIcon(if (forward) VaultIcons.RotateForward else VaultIcons.RotateBack, size = 28.dp)
        Text(seconds.toString(), color = Color.White, fontSize = 9.sp, lineHeight = 10.sp, fontWeight = FontWeight.Bold)
    }
}

/** Runtime: current position bright, total duration muted; tabular digits so nothing jitters. */
@Composable
private fun PlayerTime(positionMs: Long, durationMs: Long) {
    val text = buildAnnotatedString {
        withStyle(SpanStyle(color = Color.White, fontWeight = FontWeight.SemiBold)) { append(formatPlayerTime(positionMs)) }
        withStyle(SpanStyle(color = Color.White.copy(alpha = 0.75f))) { append(" / ${formatPlayerTime(durationMs)}") }
    }
    Text(text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(fontFeatureSettings = "tnum"))
}

/** LIVE badge in place of the runtime. */
@Composable
internal fun LivePill() {
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(Vault.Live.copy(alpha = 0.16f)).padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(Vault.Live))
        Text("LIVE", color = Vault.Live, fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun BarIcon(icon: ImageVector, size: Dp = 22.dp) =
    Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(size))

@Composable
private fun BarButton(
    label: String,
    onClick: () -> Unit,
    stateDescription: String? = null,
    content: @Composable () -> Unit,
) {
    Box(
        Modifier
            .size(BUTTON_SIZE)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = label
                if (stateDescription != null) this.stateDescription = stateDescription
            },
        contentAlignment = Alignment.Center,
    ) { content() }
}

private val BUTTON_SIZE = 48.dp
private const val POSITION_POLL_MS = 250L
private const val ACTIVITY_DEBOUNCE_MS = 300L
private const val ACTIVITY_BUCKETS = 160
