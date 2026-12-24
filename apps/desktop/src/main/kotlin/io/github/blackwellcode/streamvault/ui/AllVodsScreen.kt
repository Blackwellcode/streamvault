package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.Vod
import io.github.blackwellcode.streamvault.desktop.local.LocalCatalogState
import io.github.blackwellcode.streamvault.desktop.local.LocalEntry
import io.github.blackwellcode.streamvault.desktop.search.SearchIndex

/** A recording on the VODs page: from the server ([local] = copy on the drive, if any) or from the drive only. */
internal data class VodItem(val vod: Vod, val onServer: Boolean, val local: LocalEntry?) {
    val key: String get() = if (onServer) "server/${vod.channel}/${vod.name}" else "drive/${vod.name}"
    val streamer: String get() = streamerKey(vod.channel)

    /** Prepared once instead of on every keystroke; a copy on the drive is also found by its folders and game. */
    val searchText: String by lazy {
        val copy = local?.local?.let { "${it.title} ${it.relKey} ${it.game} ${it.category} ${it.channel}" }.orEmpty()
        SearchIndex.normalize("${vod.title} ${vod.name} ${vod.category} ${vod.channel} $copy")
    }
}

/** Streamer filter above the list. */
internal data class VodStreamer(val key: String, val label: String, val count: Int)

/** Same streamer despite different spellings: drive folders without underscores at the edges, YouTube sources as `<name>_youtube`. */
internal fun streamerKey(name: String): String =
    name.lowercase(Locale.ROOT).removeSuffix("_youtube").trim('_').ifEmpty { name.lowercase(Locale.ROOT) }

/** A file name alone is not enough: two channels can have recordings of the same name. */
private fun recordingKey(channel: String, file: String) = streamerKey(channel) to file.lowercase(Locale.ROOT)

private fun LocalEntry.recordingKey() = recordingKey(local.channel, local.file.name)

/** All recordings, newest first; one that is on the server and on the drive appears only once. */
internal fun mergeVods(server: List<Vod>, local: List<LocalEntry>): List<VodItem> {
    val copies = local.groupBy { it.recordingKey() }
    val onServer = server.distinctBy { it.channel to it.name }
        .map { vod -> VodItem(vod, onServer = true, local = copies[recordingKey(vod.channel, vod.name)]?.first()) }
    val onlyLocal = localOnly(local, server).map { VodItem(it.vod, onServer = false, local = it) }
    return (onServer + onlyLocal).sortedByDescending { it.vod.recordedTs }
}

/** Drive recordings without those the server already provides for the same channel under the same file name. */
internal fun localOnly(hits: List<LocalEntry>, serverVods: List<Vod>): List<LocalEntry> {
    val onServer = serverVods.mapTo(HashSet()) { recordingKey(it.channel, it.name) }
    return hits.filter { it.recordingKey() !in onServer }
}

/** Streamers with recordings: own channels in the usual order first, then the rest by count. */
internal fun vodStreamers(items: List<VodItem>, channels: List<Channel>): List<VodStreamer> {
    val own = LinkedHashMap<String, String>()
    // When a streamer has both a Twitch and a YouTube source, the name of the Twitch source counts.
    channels.forEach { c ->
        val key = streamerKey(c.name)
        if (key !in own || !c.name.endsWith("_youtube", ignoreCase = true)) own[key] = c.displayName
    }
    val order = own.keys.withIndex().associate { (i, key) -> key to i }
    return items.groupBy { it.streamer }
        .map { (key, list) -> VodStreamer(key, own[key] ?: list.first().vod.channel.trim('_').ifEmpty { key }, list.size) }
        .sortedWith(compareBy<VodStreamer> { order[it.key] ?: Int.MAX_VALUE }.thenByDescending { it.count }.thenBy { it.label })
}

internal fun filterVods(items: List<VodItem>, streamer: String?, query: String): List<VodItem> {
    val tokens = SearchIndex.tokens(query)
    return items.filter { item ->
        (streamer == null || item.streamer == streamer) &&
            (query.isBlank() || SearchIndex.containsAll(item.searchText, tokens))
    }
}

/** Line below the heading: number of recordings and how many of them are on the drive. */
internal fun vodsStatus(total: Int, onDrive: Int): String =
    formatVodCount(total) + if (onDrive > 0) ", $onDrive on the drive" else ""

internal fun indexStatus(indexing: Boolean, count: Int, partial: Boolean): String = when {
    indexing -> "Reading VODs … ${formatVodCount(count)}"
    partial -> "${formatVodCount(count)} searchable (not complete for all channels)"
    else -> "${formatVodCount(count)} searchable"
}

/**
 * VODs page: all recordings of all streamers, from the server and from the chosen folder on this PC, newest first.
 * [server] grows while the index is being built ([indexing]).
 */
@Composable
internal fun AllVodsScreen(
    server: List<Vod>,
    channels: List<Channel>,
    disk: LocalCatalogState,
    diskRefreshing: Boolean,
    indexing: Boolean,
    indexedVods: Int,
    partial: Boolean,
    error: String?,
    query: String,
    onQuery: (String) -> Unit,
    /** Channels matching [query]. */
    channelHits: List<Channel>,
    onOpenChannel: (Channel) -> Unit,
    progressOf: (Vod) -> Float?,
    localProgressOf: (LocalEntry) -> Float?,
    /** Second value: the server recordings shown right now, for previous/next in the player. */
    onPlay: (Vod, List<Vod>) -> Unit,
    onOpenLocal: (LocalEntry) -> Unit,
    onChooseFolder: () -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    /** Ctrl+F: go to the search field and confirm with [onSearchFocused]. */
    focusSearch: Boolean = false,
    onSearchFocused: () -> Unit = {},
) {
    var streamer by rememberSaveable { mutableStateOf<String?>(null) }
    val entries = (disk as? LocalCatalogState.Ready)?.entries.orEmpty()
    val items = remember(server, entries) { mergeVods(server, entries) }
    val streamers = remember(items, channels) { vodStreamers(items, channels) }
    // Chosen streamer without recordings (e.g. drive unplugged): show all instead of an empty list with no filter marked.
    val active = streamer?.takeIf { key -> streamers.any { it.key == key } }
    val shown = remember(items, active, query) { filterVods(items, active, query) }
    val reading = indexing || disk == LocalCatalogState.Loading
    val playFromServer: (VodItem) -> Unit = { item -> onPlay(item.vod, shown.filter { it.onServer }.map { it.vod }) }

    val gridState = rememberLazyGridState()
    val searchFocus = remember { FocusRequester() }
    LaunchedEffect(focusSearch) {
        if (!focusSearch) return@LaunchedEffect
        // The search field only exists while the head of the list is visible.
        gridState.scrollToItem(0)
        withFrameNanos {}
        searchFocus.requestFocus()
        onSearchFocused()
    }
    Box(modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(220.dp),
            state = gridState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = PagePadding,
                end = PagePadding,
                bottom = if (rememberPhoneLayout()) FloatingNavInset else 32.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    PageHeader(
                        title = "VODs",
                        subtitle = vodsStatus(items.size, items.count { it.local != null }),
                        onRefresh = onRefresh,
                    )
                    if (indexing || partial) Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (indexing) CircularProgressIndicator(color = Vault.AccentBright, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                        Text(indexStatus(indexing, indexedVods, partial), color = Vault.TextMuted, style = MaterialTheme.typography.bodySmall)
                    }
                    error?.let { Text(it, color = Vault.Live) }
                    DriveLine(disk, diskRefreshing, onChooseFolder)
                    SearchField(query, onQuery, "Title, game or channel", Modifier.focusRequester(searchFocus))
                    if (streamers.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = active == null, onClick = { streamer = null }, label = { Text("All") })
                        for (s in streamers) {
                            FilterChip(
                                selected = active == s.key,
                                onClick = { streamer = s.key },
                                label = { Text("${s.label} · ${s.count}") },
                            )
                        }
                    }
                }
            }
            if (channelHits.isNotEmpty()) item(key = "channels", span = { GridItemSpan(maxLineSpan) }) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    items(channelHits, key = { it.name }) { c -> ChannelHit(c) { onOpenChannel(c) } }
                }
            }
            if (shown.isEmpty()) item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    when {
                        items.isEmpty() && reading -> "Loading VODs …"
                        reading -> "Nothing found yet, VODs are still being read."
                        items.isEmpty() -> "No VODs yet."
                        else -> "No matching VODs."
                    },
                    color = Vault.Text2,
                )
            }
            items(shown, key = { it.key }) { item ->
                val serverProgress = remember(item, progressOf) { if (item.onServer) progressOf(item.vod) else null }
                val driveProgress = remember(item, localProgressOf) { item.local?.let(localProgressOf) }
                // Each source has its own position: play the one whose progress the card shows, otherwise playback would start at 0.
                val driveCopy = item.local?.takeIf { !item.onServer || (serverProgress == null && driveProgress != null) }
                val play = { if (driveCopy != null) onOpenLocal(driveCopy) else playFromServer(item) }
                VodCard(
                    vod = item.vod,
                    progress = serverProgress ?: driveProgress,
                    onClick = play,
                    badge = if (item.local != null) "On drive" else null,
                    menu = {
                        buildList {
                            add(ContextMenuItem("Play", play))
                            item.local?.let { entry ->
                                // "Play" takes one of the two sources, this entry the other one.
                                if (item.onServer) add(
                                    if (driveCopy != null) ContextMenuItem("Play from server") { playFromServer(item) }
                                    else ContextMenuItem("Play from drive") { onOpenLocal(entry) },
                                )
                                add(ContextMenuItem("Show in folder") { revealFile(entry.local.file) })
                            }
                        }
                    },
                )
            }
        }
        VerticalScrollbarFor(gridState, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

/** State of the folder with recordings on this PC, and the way to choose another one. */
@Composable
private fun DriveLine(disk: LocalCatalogState, refreshing: Boolean, onChooseFolder: () -> Unit) {
    val ready = disk is LocalCatalogState.Ready
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            when (disk) {
                is LocalCatalogState.Ready -> "${formatVodCount(disk.entries.size)} on ${disk.root.path}" +
                    if (refreshing) " · refreshing …" else ""
                LocalCatalogState.Loading -> "Reading drive …"
                LocalCatalogState.NoLibrary ->
                    "Play recordings from a drive on this PC. Choose the folder that contains one folder per channel."
                is LocalCatalogState.Failed ->
                    "The archive drive could not be read (${disk.reason}). Press Refresh to try again."
            },
            color = if (ready) Vault.TextMuted else Vault.Text2,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f, fill = false),
        )
        when (disk) {
            LocalCatalogState.NoLibrary -> Button(onClick = onChooseFolder) { Text("Choose folder") }
            // Also after an error: otherwise there would be no way out of an unreadable folder.
            is LocalCatalogState.Ready, is LocalCatalogState.Failed -> TextButton(onClick = onChooseFolder) { Text("Change folder", color = Vault.AccentBright) }
            LocalCatalogState.Loading -> Unit
        }
    }
}

@Composable
private fun ChannelHit(channel: Channel, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.width(96.dp).springClick(onClickLabel = channel.displayName, onClick = onClick),
    ) {
        AvatarCircle(channel, 72.dp, 26)
        Text(channel.displayName, color = Vault.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (channel.live) LiveChip()
    }
}
