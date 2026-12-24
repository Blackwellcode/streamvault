package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.TooltipPlacement
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.blackwellcode.streamvault.admin.ActionMessage
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.desktop.live.StreamInfo
import io.github.blackwellcode.streamvault.desktop.live.StreamInfoFormat
import io.github.blackwellcode.streamvault.player.LiveUiState
import java.time.Instant
import java.time.ZoneId

/** Live header values; null or blank = part is omitted. */
internal data class LiveHeaderStats(
    val game: String,
    val viewers: String?,
    val uptime: String?,
    val startTime: String?,
    val recording: Boolean,
    /** Total time this account has watched the channel live; 0 = not known. */
    val watchedSec: Long = 0L,
)

/**
 * Game and viewers come preferentially from the more frequent readiness poll, otherwise from [info];
 * uptime and start time only while the stream is live and a start time is known.
 */
internal fun liveHeaderStats(
    state: LiveUiState, info: StreamInfo?, now: Instant, zone: ZoneId = ZoneId.systemDefault(),
): LiveHeaderStats {
    val start = info?.startedAt?.takeIf { info.live }
    return LiveHeaderStats(
        game = state.game.ifBlank { info?.game.orEmpty() },
        viewers = (state.viewers ?: info?.viewers)?.let(::formatCount),
        uptime = start?.let { StreamInfoFormat.uptime(it, now) },
        startTime = start?.let { StreamInfoFormat.startTime(it, now, zone) },
        recording = info?.recording == true,
    )
}

private val TabularNums = TextStyle(fontFeatureSettings = "tnum")

/** Header channel: the real channel or a fallback built purely from the VOD channel name. */
internal fun playerHeaderChannel(channel: Channel?, vodChannel: String): Channel = channel
    ?: Channel(name = vodChannel, displayName = vodChannel, avatarUrl = null, live = false, vodCount = 0, latestTs = 0L)

/**
 * Shared header for live and VOD players: avatar with live ring (only while [live]),
 * name, title, and third line beside it; controls on the right ([actions] first) and the [stats] slot below them.
 * Feedback in [notice] briefly replaces the third line so that the video below does not jump.
 * Red is the only accent; numbers use tabular digits so nothing shifts as they tick up.
 */
@Composable
internal fun PlayerHeader(
    channel: Channel,
    title: String,
    subtitle: String,
    live: Boolean,
    onBack: () -> Unit,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    stats: @Composable () -> Unit,
    onPrev: (() -> Unit)? = null,
    onNext: (() -> Unit)? = null,
    onClip: (() -> Unit)? = null,
    clipBusy: Boolean = false,
    onSettings: (() -> Unit)? = null,
    settingsBadge: Boolean = false,
    actions: @Composable () -> Unit = {},
    notice: ActionMessage? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth().background(Vault.Surface)
            .padding(start = 4.dp, end = 4.dp, top = 6.dp, bottom = 14.dp),
        verticalAlignment = Alignment.Top,
    ) {
        IconAction(VaultIcons.ArrowLeft, "Back", onBack, modifier = Modifier.padding(top = 4.dp))
        Spacer(Modifier.width(4.dp))
        PlayerAvatar(channel, live, Modifier.padding(top = 4.dp))
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f).padding(top = 6.dp)) {
            Text(channel.displayName, color = Vault.Heading, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (title.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(title, color = Vault.Text, fontSize = 14.sp, lineHeight = 19.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            val third = notice?.text ?: subtitle
            if (third.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                val color = if (notice == null) Vault.ChannelName else if (notice.ok) Vault.AccentBright else Vault.Error
                Text(third, color = color, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(horizontalAlignment = Alignment.End) {
            Row(Modifier.padding(end = LocalWindowControlsInset.current), verticalAlignment = Alignment.CenterVertically) {
                actions()
                if (onPrev != null) IconAction(VaultIcons.SkipBack, "Previous", onPrev)
                if (onNext != null) IconAction(VaultIcons.SkipForward, "Next", onNext)
                if (onClip != null) IconAction(VaultIcons.Scissors, "Create clip", onClip,
                    active = clipBusy, stateDescription = if (clipBusy) "Clip in progress" else null)
                IconAction(if (fullscreen) VaultIcons.Fit else VaultIcons.Fill,
                    if (fullscreen) "Exit fullscreen" else "Fullscreen", onToggleFullscreen)
                if (onSettings != null) IconAction(VaultIcons.Settings, "Settings", onSettings,
                    badge = settingsBadge, stateDescription = if (settingsBadge) "Sleep timer running" else null)
            }
            stats()
        }
    }
}

/** Recording timestamp of the VOD in the stats line, below it the time watched live; blank values are omitted. */
@Composable
internal fun RecordedStats(recordedTs: Long, watchedLiveSec: Long, modifier: Modifier = Modifier) {
    val text = formatRecordedTs(recordedTs)
    Column(modifier, horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (text.isNotBlank()) Text(
            text, color = Vault.Text2, fontSize = 13.sp, style = TabularNums,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (watchedLiveSec > 0) WatchedLiveText(watchedLiveSec)
    }
}

@Composable
private fun WatchedLiveText(sec: Long) = Text(watchedLiveLabel(sec), color = Vault.TextMuted, fontSize = 12.sp, maxLines = 1)

@Composable
private fun PlayerAvatar(channel: Channel, live: Boolean, modifier: Modifier = Modifier) {
    Box(modifier = modifier.size(width = 52.dp, height = 58.dp)) {
        Box(
            modifier = Modifier.size(52.dp).border(2.dp, if (live) Vault.Live else Vault.AvatarBorder, CircleShape).padding(4.dp),
            contentAlignment = Alignment.Center,
        ) {
            AvatarCircle(channel, 44.dp, 18)
        }
        if (live) Text(
            "LIVE",
            color = Vault.Heading,
            fontSize = 10.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 0.6.sp,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .offset(y = (-2).dp)
                .border(2.dp, Vault.Surface, RoundedCornerShape(4.dp))
                .clip(RoundedCornerShape(4.dp))
                .background(Vault.Live)
                .padding(horizontal = 6.dp, vertical = 1.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LiveStats(stats: LiveHeaderStats, description: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.clearAndSetSemantics { contentDescription = description },
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (stats.viewers != null || stats.uptime != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                if (stats.viewers != null) Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(VaultIcons.Users, contentDescription = null, tint = Vault.Live, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(stats.viewers, color = Vault.Live, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, style = TabularNums)
                }
                if (stats.uptime != null) TooltipArea(
                    tooltip = {
                        Text("Started ${stats.startTime}", color = Vault.Text, fontSize = 12.sp,
                            modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Vault.SurfaceElevated)
                                .padding(horizontal = 8.dp, vertical = 4.dp))
                    },
                    delayMillis = 300,
                    tooltipPlacement = TooltipPlacement.CursorPoint(offset = DpOffset(0.dp, 16.dp)),
                ) {
                    Text(stats.uptime, color = Vault.Text2, fontSize = 13.sp, style = TabularNums)
                }
            }
        }
        if (stats.recording || stats.watchedSec > 0) Row(verticalAlignment = Alignment.CenterVertically) {
            if (stats.watchedSec > 0) WatchedLiveText(stats.watchedSec)
            if (stats.recording) {
                if (stats.watchedSec > 0) Spacer(Modifier.width(14.dp))
                Box(Modifier.size(6.dp).clip(CircleShape).background(Vault.Live))
                Spacer(Modifier.width(6.dp))
                Text("Recording", color = Vault.TextMuted, fontSize = 12.sp)
            }
        }
    }
}
