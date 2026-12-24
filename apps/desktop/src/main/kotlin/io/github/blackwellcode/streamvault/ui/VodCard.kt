package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import io.github.blackwellcode.streamvault.data.Vod

/** Compact desktop card; [menu] supplies the right-click menu entries (null = none). */
@Composable
internal fun VodCard(
    vod: Vod,
    progress: Float?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** false on the channel page: the name is already shown in the header there. */
    showChannel: Boolean = true,
    /** Short mark on the image, e.g. where the recording is stored. */
    badge: String? = null,
    menu: (() -> List<ContextMenuItem>)? = null,
) = ContextMenuArea(items = menu ?: { emptyList() }, enabled = menu != null) {
    Column(
        modifier = modifier.fillMaxWidth().springClick(shape = RoundedCornerShape(12.dp), onClick = onClick)
            .padding(bottom = 8.dp).semantics(mergeDescendants = true) { },
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(12.dp))
                .background(Vault.ThumbBackground),
        ) {
            // Stays visible while the thumbnail is missing or still being generated.
            Icon(VaultIcons.Play, contentDescription = null, tint = Vault.Border, modifier = Modifier.align(Alignment.Center).size(36.dp))
            AsyncImage(vod.thumbUrl, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            val watched = watchedLiveOf(vod)
            if (badge != null) ImageBadge(badge, Modifier.align(Alignment.TopStart).padding(8.dp))
            // Leaves room for the duration at the bottom right.
            if (watched != null) ImageBadge(watchedLiveLabel(watched.watchedSec), Modifier.align(Alignment.BottomStart).padding(start = 8.dp, end = 72.dp, bottom = 12.dp))
            if (vod.durationSec > 0) DurationChip(vod.durationSec, Modifier.align(Alignment.BottomEnd).padding(8.dp))
            Column(Modifier.align(Alignment.BottomStart)) {
                if (watched != null) WatchedLiveStrip(watched.ranges)
                if (progress != null) ProgressStrip(progress)
            }
        }
        Text(vod.title, color = Vault.Heading, fontSize = 14.sp, lineHeight = 18.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 4.dp))
        Text(
            metaLine(vodMetaParts(vod.channel.takeIf { showChannel }, formatRecordedTs(vod.recordedTs), vod.category.takeIf { it.isNotBlank() })),
            color = Vault.Text2, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}
