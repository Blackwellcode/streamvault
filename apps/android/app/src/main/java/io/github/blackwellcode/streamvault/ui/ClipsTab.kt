package io.github.blackwellcode.streamvault.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.datasource.okhttp.OkHttpDataSource
import coil3.compose.AsyncImage
import io.github.blackwellcode.streamvault.ClipsViewModel
import io.github.blackwellcode.streamvault.StreamVaultApp
import io.github.blackwellcode.streamvault.data.ServerClip
import io.github.blackwellcode.streamvault.data.toJob
import io.github.blackwellcode.streamvault.player.ClipUiState

/**
 * Clips tab: all clips of visible channels from the server, newest first.
 * Tapping plays the clip (preview with trimming), “Share” saves it to the gallery and
 * then opens the share sheet, “Delete” (admins only) asks for confirmation first.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClipsTab(onLoggedOut: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as StreamVaultApp
    val vm: ClipsViewModel = viewModel()
    val state by vm.state.collectAsState()
    val clipState by app.clips.state.collectAsState()
    var channelFilter by rememberSaveable { mutableStateOf<String?>(null) }
    val channels = remember(state.clips) { state.clips.orEmpty().groupBy { it.channel } }
    val filter = effectiveClipFilter(channelFilter, channels.keys)
    var previewClip by remember { mutableStateOf<ServerClip?>(null) }
    var deleteClip by remember { mutableStateOf<ServerClip?>(null) }
    // File name of the clip to share after saving it to the gallery.
    var pendingShare by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { vm.refresh() }
    LaunchedEffect(state.notice) {
        state.notice?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            vm.noticeShown()
        }
    }
    LaunchedEffect(state.loggedOut) {
        if (state.loggedOut) {
            vm.loggedOutHandled()
            onLoggedOut()
        }
    }
    LaunchedEffect(clipState) {
        val s = clipState
        when {
            s is ClipUiState.Saved && pendingShare != null && s.job.clipFilename == pendingShare -> {
                pendingShare = null
                vm.rememberGalleryUri(s.job.streamer, s.job.clipFilename.orEmpty(), s.galleryUri)
                shareClip(context, s.galleryUri)
            }
            s is ClipUiState.Failed -> pendingShare = null
            // A trimmed clip is then also on the server: reload the list.
            s is ClipUiState.Saved && s.trimmed -> vm.refresh()
        }
    }

    Box(Modifier.fillMaxSize()) {
        InsetPullToRefreshBox(
            isRefreshing = state.refreshing && state.clips != null,
            onRefresh = vm::refresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(300.dp),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp + LocalNavInset.current),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                clipsLine { ClipsHeader(count = state.clips?.size) }
                val clips = state.clips
                if (channels.size > 1) {
                    clipsLine {
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()).selectableGroup(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            StatusChip("All (${clips.orEmpty().size})", selected = filter == null) { channelFilter = null }
                            channels.forEach { (channel, list) ->
                                StatusChip("${list.first().displayName} (${list.size})", selected = filter == channel) { channelFilter = channel }
                            }
                        }
                    }
                }
                val error = state.error
                if (clips != null && error != null) clipsLine { ReloadErrorCard(error, onRetry = vm::refresh) }
                when {
                    clips == null && error != null -> clipsLine {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(error, color = Vault.Error, fontSize = 14.sp)
                            Spacer(Modifier.height(8.dp))
                            TextButton(onClick = vm::refresh) {
                                Text("Try again", color = Vault.AccentBright, fontSize = 13.sp)
                            }
                        }
                    }
                    clips == null -> clipsLine {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                            contentAlignment = Alignment.Center,
                        ) { CircularProgressIndicator(color = Vault.AccentBright) }
                    }
                    clips.isEmpty() -> clipsLine { EmptyClips() }
                    else -> items(channels[filter] ?: clips, key = { "clip-${it.channel}/${it.name}" }) { clip ->
                        ClipCard(
                            clip = clip,
                            canDelete = state.canDelete,
                            busy = clipState is ClipUiState.Working,
                            onPlay = { previewClip = clip },
                            onShare = {
                                val known = vm.galleryUriOf(clip)
                                when {
                                    known != null -> shareClip(context, known)
                                    app.clips.fetch(clip.toJob()) -> pendingShare = clip.name
                                }
                            },
                            onDelete = { deleteClip = clip },
                        )
                    }
                }
            }
        }
        ClipFeedback(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = LocalNavInset.current),
        )
    }

    previewClip?.let { clip ->
        val url = app.client.clipMediaUrl(clip.mediaPath)
        if (url == null) {
            previewClip = null
        } else {
            val factory = remember(app) { OkHttpDataSource.Factory(app.client.media) }
            ClipTrimDialog(
                mediaUrl = url.toString(),
                dataSourceFactory = factory,
                initialDurationSec = clip.durationSec.takeIf { it > 0 },
                onSave = { start, end ->
                    previewClip = null
                    app.clips.trim(clip.toJob(), start, end)
                },
                onDismiss = { previewClip = null },
            )
        }
    }

    deleteClip?.let { clip ->
        AlertDialog(
            onDismissRequest = { deleteClip = null },
            title = { Text("Delete clip?") },
            text = { Text("“${clip.title}” will be deleted on the server. This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    deleteClip = null
                    vm.delete(clip)
                }) { Text("Delete", color = Vault.Error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteClip = null }) { Text("Cancel", color = Vault.Text) }
            },
            containerColor = Vault.SurfaceElevated,
            titleContentColor = Vault.Heading,
            textContentColor = Vault.Text,
        )
    }
}

private fun LazyGridScope.clipsLine(content: @Composable () -> Unit) {
    item(span = { GridItemSpan(maxLineSpan) }) { content() }
}

@Composable
private fun ClipsHeader(count: Int?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 4.dp, top = 16.dp, bottom = 2.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(
            "Clips",
            color = Vault.Heading,
            fontSize = 30.sp,
            fontWeight = FontWeight.Black,
            modifier = Modifier.semantics { heading() },
        )
        if (count != null && count > 0) {
            Spacer(Modifier.size(12.dp))
            Text(
                if (count == 1) "1 clip" else "$count clips",
                color = Vault.Text2,
                fontSize = 14.sp,
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }
    }
}

@Composable
private fun ClipCard(
    clip: ServerClip,
    canDelete: Boolean,
    busy: Boolean,
    onPlay: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Vault.SurfaceElevated),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(Vault.Background)
                .springClick(onClickLabel = "Play clip", pressedScale = 0.98f, onClick = onPlay),
            contentAlignment = Alignment.Center,
        ) {
            if (clip.thumbUrl != null) {
                AsyncImage(
                    model = clip.thumbUrl,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(Vault.Background.copy(alpha = 0.7f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(VaultIcons.Play, contentDescription = null, tint = Vault.Text, modifier = Modifier.size(24.dp))
            }
            if (clip.durationSec > 0) {
                Text(
                    formatDuration(clip.durationSec.toLong()),
                    color = Vault.Text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Vault.Background.copy(alpha = 0.75f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
        Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp)) {
            Text(
                clip.title,
                color = Vault.Text,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                listOfNotNull(
                    clip.displayName,
                    clip.recordedTs.toLong().takeIf { it > 0 }?.let(::formatRecordedTs),
                ).joinToString(" · "),
                color = Vault.Text2,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(onClick = onShare, enabled = !busy) {
                Text("Share", color = if (busy) Vault.Text2 else Vault.AccentBright, fontSize = 14.sp)
            }
            if (canDelete) {
                TextButton(onClick = onDelete) { Text("Delete", color = Vault.Error, fontSize = 14.sp) }
            }
        }
    }
}

@Composable
private fun EmptyClips() {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(CircleShape)
                .background(Vault.SurfaceElevated),
            contentAlignment = Alignment.Center,
        ) {
            Icon(VaultIcons.Scissors, contentDescription = null, tint = Vault.Text2, modifier = Modifier.size(32.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text("No clips yet.", color = Vault.Text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Text("Tap the scissors in the player and the clip will appear here.", color = Vault.Text2, fontSize = 13.sp)
    }
}
