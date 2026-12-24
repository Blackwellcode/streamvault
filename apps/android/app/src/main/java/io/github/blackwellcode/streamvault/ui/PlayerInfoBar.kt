package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.blackwellcode.streamvault.data.Channel

/**
 * Portrait below the video (VOD and live): 56 dp header with back, name (live with LIVE chip)
 * and icons, below that [avatar], title, meta line and [status]. No pause button: that is in the video.
 */
@Composable
internal fun PlayerInfoBar(
    name: String,
    title: String,
    meta: List<MetaPart>,
    muted: Boolean,
    sleepActive: Boolean,
    onBack: () -> Unit,
    onToggleMute: () -> Unit,
    onEnterPip: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    live: Boolean = false,
    onPrev: (() -> Unit)? = null,
    onNext: (() -> Unit)? = null,
    onClip: (() -> Unit)? = null,
    clipBusy: Boolean = false,
    avatar: Channel? = null,
    status: PlayerStatus = PlayerStatus(),
    /** Favorite menu of the live channel; next to the title for lack of space. */
    favorite: (@Composable () -> Unit)? = null,
) {
    Column(modifier = modifier.fillMaxWidth().background(Vault.Surface)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconAction(VaultIcons.ArrowLeft, "Back", onBack)
            Spacer(Modifier.width(4.dp))
            Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    name,
                    color = Vault.Heading,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (live) {
                    Spacer(Modifier.width(8.dp))
                    LiveChip()
                }
            }
            if (onPrev != null) IconAction(VaultIcons.SkipBack, "Previous", onPrev)
            if (onNext != null) IconAction(VaultIcons.SkipForward, "Next", onNext)
            IconAction(
                icon = if (muted) VaultIcons.VolumeOff else VaultIcons.Volume,
                contentDescription = "Audio",
                onClick = onToggleMute,
                stateDescription = if (muted) "muted" else "on",
            )
            if (onClip != null) {
                IconAction(
                    VaultIcons.Scissors,
                    "Create clip",
                    onClip,
                    active = clipBusy,
                    stateDescription = if (clipBusy) "Clip in progress" else null,
                )
            }
            IconAction(VaultIcons.Pip, "Picture-in-picture", onEnterPip)
            IconAction(
                VaultIcons.Settings,
                "Settings",
                onOpenSettings,
                badge = sleepActive,
                stateDescription = if (sleepActive) "Sleep timer running" else null,
            )
        }
        // The avatar is here and not in the header: at 360 dp the icons there leave hardly any space for the name.
        Row(modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
            if (avatar != null) {
                AvatarCircle(avatar, 44.dp, 18)
                Spacer(Modifier.width(12.dp))
            }
            InfoTexts(title, meta, status, Modifier.weight(1f))
            favorite?.invoke()
        }
    }
}

@Composable
private fun InfoTexts(title: String, meta: List<MetaPart>, status: PlayerStatus, modifier: Modifier) {
    Column(modifier) {
        if (title.isNotBlank()) {
            Text(
                title,
                color = Vault.Text,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val metaText = remember(meta) { metaLine(meta) }
        if (metaText.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                metaText,
                color = Vault.Text2,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val statusText = rememberStatusLine(status)
        if (statusText.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                statusText,
                color = Vault.TextMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Parts joined with " · "; highlighted parts (channel, game) in the channel colour. */
internal fun metaLine(parts: List<MetaPart>): AnnotatedString = buildAnnotatedString {
    parts.forEachIndexed { index, part ->
        if (index > 0) append(" · ")
        if (part.highlight) {
            withStyle(SpanStyle(color = Vault.ChannelName)) { append(part.text) }
        } else {
            append(part.text)
        }
    }
}
