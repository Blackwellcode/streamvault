package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.blackwellcode.streamvault.desktop.clip.ClipLibrary
import io.github.blackwellcode.streamvault.desktop.clip.LocalClip
import io.github.blackwellcode.streamvault.platform.Log
import java.awt.Desktop
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Saved clips from the clip folder: play (default player), show in Explorer, move to Recycle Bin. */
@Composable
fun ClipsScreen(library: ClipLibrary, modifier: Modifier = Modifier) {
    var clips by remember { mutableStateOf<List<LocalClip>?>(null) }
    var filter by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var trashing by remember { mutableStateOf<LocalClip?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(reload) { clips = withContext(Dispatchers.IO) { library.list() } }

    val all = clips
    val listState = rememberLazyListState()
    Box(modifier.fillMaxSize()) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().padding(horizontal = PagePadding),
        contentPadding = PaddingValues(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            PageHeader(
                title = "My clips",
                subtitle = all?.size?.takeIf { it > 0 }?.let { if (it == 1) "1 clip" else "$it clips" },
                onRefresh = { message = null; reload++ },
                actions = { OutlinedButton(onClick = { openFolder(library.root) }) { Text("Open folder") } },
            )
        }
        message?.let { item { Text(it, color = Vault.Live) } }
        when {
            all == null -> item { CircularProgressIndicator(color = Vault.Accent) }
            all.isEmpty() -> item {
                EmptyState(
                    VaultIcons.Scissors, "No clips yet",
                    "Click the scissors in the player. Clips from VODs and live streams go into ${library.root.path}.",
                )
            }
            else -> {
                val channels = library.channels(all)
                // A filter for a channel that no longer exists (e.g. after moving to Recycle Bin) is treated as "All".
                val activeFilter = effectiveClipFilter(filter, channels)
                if (channels.size > 1) {
                    item {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = activeFilter == null, onClick = { filter = null; message = null }, label = { Text("All (${all.size})") })
                            channels.forEach { c ->
                                FilterChip(selected = activeFilter == c, onClick = { filter = c; message = null }, label = { Text(c) })
                            }
                        }
                    }
                }
                val shown = if (activeFilter == null) all else all.filter { it.channel == activeFilter }
                items(shown, key = { it.file.path }) { clip ->
                    ClipRow(
                        clip,
                        onPlay = { message = openFile(clip.file) },
                        onReveal = { message = revealFile(clip.file) },
                        onTrash = { trashing = clip },
                    )
                }
            }
        }
    }
    VerticalScrollbarFor(listState, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }

    trashing?.let { clip ->
        AppAlertDialog(
            onDismissRequest = { trashing = null },
            title = { Text("Move clip to Recycle Bin?") },
            text = { Text("${clip.file.name} will be moved to the Windows Recycle Bin.") },
            confirmButton = {
                Button(
                    onClick = {
                        trashing = null
                        message = moveToTrash(library, clip.file)
                        reload++
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Vault.Live),
                ) { Text("Move") }
            },
            dismissButton = { TextButton(onClick = { trashing = null }) { Text("Cancel") } },
        )
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun ClipRow(clip: LocalClip, onPlay: () -> Unit, onReveal: () -> Unit, onTrash: () -> Unit) {
    val currentOnPlay by rememberUpdatedState(onPlay)
    ContextMenuArea(items = {
        listOf(
            ContextMenuItem("Play", onPlay),
            ContextMenuItem("Show in folder", onReveal),
            ContextMenuItem("Move to Recycle Bin", onTrash),
        )
    }) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .widthIn(max = 1100.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Vault.SurfaceElevated)
                .pointerInput(clip.file) { detectTapGestures(onDoubleTap = { currentOnPlay() }) }
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(clip.file.nameWithoutExtension, color = Vault.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOf(clip.channel, formatClipTime(clip.modifiedMs), formatBytes(clip.sizeBytes)).joinToString(" · "),
                    color = Vault.Text2,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Button(onClick = onPlay) { Text("Play") }
            OutlinedButton(onClick = onReveal) { Text("Show in folder") }
            OutlinedButton(onClick = onTrash, colors = ButtonDefaults.outlinedButtonColors(contentColor = Vault.Live)) {
                Text("Recycle Bin")
            }
        }
    }
}
private val clipTimeFormat = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.US)

internal fun formatClipTime(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    clipTimeFormat.format(Instant.ofEpochMilli(ms).atZone(zone))

/** Effective channel filter: a saved filter applies only while its channel still exists. */
internal fun effectiveClipFilter(filter: String?, channels: List<String>): String? =
    filter?.takeIf { it in channels }

/** Opens the file with the default app; returns an error message or null. */
private fun openFile(file: File): String? = try {
    Desktop.getDesktop().open(file)
    null
} catch (e: IOException) {
    Log.e(TAG, "Cannot play clip: ${file.path}", e)
    "Could not open clip."
} catch (e: IllegalArgumentException) {
    Log.e(TAG, "Clip missing: ${file.path}", e)
    "Clip no longer exists."
}

/** Moves only files inside the clip folder to the Recycle Bin. */
private fun moveToTrash(library: ClipLibrary, file: File): String? {
    if (!file.exists()) return "Clip no longer exists."
    if (!library.contains(file)) {
        Log.e(TAG, "Recycle Bin refused, file is outside the clip folder: ${file.path}")
        return "Only clips in the clip folder can be removed."
    }
    return try {
        if (Desktop.getDesktop().moveToTrash(file)) null else "Recycle Bin not available; clip kept."
    } catch (e: UnsupportedOperationException) {
        Log.e(TAG, "Recycle Bin not supported", e)
        "Recycle Bin not available; clip kept."
    } catch (e: SecurityException) {
        Log.e(TAG, "Recycle Bin refused: ${file.path}", e)
        "No permission."
    } catch (e: IllegalArgumentException) {
        Log.e(TAG, "Clip missing: ${file.path}", e)
        "Clip no longer exists."
    }
}

private const val TAG = "ClipsScreen"
