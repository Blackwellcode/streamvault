package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.blackwellcode.streamvault.desktop.player.PlaybackState
import kotlin.math.roundToInt

/** The UI's volume upper limit (libVLC 100 = original level). */
internal const val MAX_UI_VOLUME = 100

/**
 * Shared control bar of the live and VOD player: at the top across the full width the [timeline],
 * below it on the left playback, [skip], sound and [status], on the right buffering indicator, chat and mini-player.
 * [onHold] reports whether a slider is currently held: the bar must not hide for as long as that is the case.
 */
@Composable
internal fun PlayerControlBar(
    playback: PlaybackState,
    muted: Boolean,
    chatVisible: Boolean,
    chatAvailable: Boolean,
    mini: Boolean,
    onToggleMini: (() -> Unit)?,
    onTogglePause: () -> Unit,
    onToggleMute: () -> Unit,
    onVolume: (Int) -> Unit,
    onToggleChat: () -> Unit,
    onHold: (Boolean) -> Unit = {},
    timeline: (@Composable () -> Unit)? = null,
    skip: @Composable RowScope.() -> Unit = {},
    status: @Composable RowScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(Vault.Surface)) {
        if (timeline != null) timeline() else Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth().height(46.dp).padding(start = 10.dp, end = 10.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BarButton(
                if (playback.isPlaying) "Pause" else "Play",
                onTogglePause,
                background = Vault.Accent,
                shape = CircleShape,
            ) { BarIcon(if (playback.isPlaying) VaultIcons.Pause else VaultIcons.Play, size = 20.dp) }
            Spacer(Modifier.width(4.dp))
            skip()
            val silent = muted || playback.volume == 0
            BarButton("Audio", onToggleMute, stateDescription = if (muted) "muted" else "on") {
                BarIcon(if (silent) VaultIcons.VolumeOff else VaultIcons.Volume)
            }
            ThinSlider(
                value = if (muted) 0f else playback.volume.toFloat() / MAX_UI_VOLUME,
                label = "Volume",
                onDrag = { at ->
                    onHold(at != null)
                    if (at != null) onVolume((at * MAX_UI_VOLUME).roundToInt())
                },
                // Narrower in the mini-player, so the time next to it stays fully visible even while buffering.
                modifier = Modifier.width(if (mini) 60.dp else 96.dp).height(BUTTON_SIZE),
            )
            Row(
                Modifier.weight(1f).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) { status() }
            if (playback.buffering) {
                CircularProgressIndicator(Modifier.size(18.dp), color = Vault.Accent, strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            if (chatAvailable && !mini) ToggleButton(VaultIcons.ChatBubble, "Chat", chatVisible, onToggleChat)
            if (onToggleMini != null) {
                ToggleButton(VaultIcons.Pip, if (mini) "Exit mini-player (I)" else "Mini-player (I)", mini, onToggleMini)
            }
            // The mini-player has no window buttons at the top; Close stays reachable.
            val windowActions = LocalWindowActions.current
            if (mini && windowActions != null) {
                BarButton("Close", windowActions.close) { BarIcon(VaultIcons.CloseLine) }
            }
        }
    }
}

/** Full-width timeline with chat activity rendered as a wave above it. */
@Composable
internal fun PlayerTimeline(
    fraction: Float,
    enabled: Boolean,
    activity: FloatArray?,
    /** Parts already watched live, as fractions of the length. */
    watchedLive: List<ClosedFloatingPointRange<Float>> = emptyList(),
    onDrag: (Float?) -> Unit,
    onSeek: (Float) -> Unit,
) {
    val fill = remember(Vault.ProgressFill, Vault.AccentBright) {
        Brush.horizontalGradient(listOf(Vault.ProgressFill, lerp(Vault.ProgressFill, Vault.AccentBright, 0.6f)))
    }
    Box(Modifier.fillMaxWidth().height(26.dp).padding(horizontal = 8.dp)) {
        if (activity != null) {
            // Ends exactly on the track (slider 22 dp high, track centred).
            ActivityCurve(
                activity,
                fraction,
                Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(horizontal = THIN_SLIDER_INSET).height(13.dp),
            )
        }
        ThinSlider(
            value = fraction,
            label = "Timeline",
            enabled = enabled,
            marks = watchedLive,
            fill = fill,
            glow = Vault.AccentBright,
            onDrag = onDrag,
            onCommit = onSeek,
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(22.dp),
        )
    }
}

/** Jump by [seconds]: circular arrow with the seconds inside. */
@Composable
internal fun SkipButton(forward: Boolean, seconds: Long, onClick: () -> Unit) {
    BarButton("$seconds s ${if (forward) "forward" else "back"}", onClick) {
        BarIcon(if (forward) VaultIcons.RotateForward else VaultIcons.RotateBack, size = 26.dp)
        Text(seconds.toString(), color = Color.White, fontSize = 8.5.sp, lineHeight = 10.sp, fontWeight = FontWeight.Bold)
    }
}

/** Runtime: current position bright, total duration muted; tabular digits so nothing jitters. */
@Composable
internal fun PlayerTime(positionMs: Long, durationMs: Long) {
    val text = buildAnnotatedString {
        withStyle(SpanStyle(color = Vault.Text, fontWeight = FontWeight.SemiBold)) { append(formatPlayerTime(positionMs)) }
        withStyle(SpanStyle(color = Vault.Text2)) { append("  /  ${formatPlayerTime(durationMs)}") }
    }
    Text(text, fontSize = 13.sp, maxLines = 1, softWrap = false, style = TextStyle(fontFeatureSettings = "tnum"))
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
private fun ToggleButton(icon: ImageVector, label: String, active: Boolean, onClick: () -> Unit) {
    BarButton(label, onClick, background = if (active) Vault.Accent.copy(alpha = 0.22f) else Color.Transparent) {
        BarIcon(icon, tint = if (active) Vault.AccentBright else Color.White)
    }
}

@Composable
private fun BarIcon(icon: ImageVector, size: Dp = 22.dp, tint: Color = Color.White) =
    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(size))

@Composable
private fun BarButton(
    label: String,
    onClick: () -> Unit,
    background: Color = Color.Transparent,
    shape: Shape = RoundedCornerShape(12.dp),
    stateDescription: String? = null,
    content: @Composable () -> Unit,
) {
    Box(
        Modifier
            .size(BUTTON_SIZE)
            .clip(shape)
            .background(background)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = label
                if (stateDescription != null) this.stateDescription = stateDescription
            },
        contentAlignment = Alignment.Center,
    ) { content() }
}

private val BUTTON_SIZE = 40.dp
