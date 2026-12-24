package io.github.blackwellcode.streamvault.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.Vod
import io.github.blackwellcode.streamvault.search.SearchViewModel

/** All recordings from all channels with search, streamer, and status filters. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AllVodsScreen(
    index: SearchViewModel,
    channels: List<Channel>,
    recent: List<Vod>,
    onOpenChannel: (Channel) -> Unit,
    onPlay: (Vod, List<Vod>) -> Unit,
    progressOf: (Vod) -> Float?,
    watchedOf: (Vod) -> Boolean,
    onMarkWatched: (Vod) -> Unit,
    onMarkUnwatched: (Vod) -> Unit,
    layout: WindowLayout,
) {
    val state by index.state.collectAsState()
    LaunchedEffect(Unit) { index.ensureIndex() }

    var streamer by rememberSaveable { mutableStateOf<String?>(null) }
    var status by rememberSaveable { mutableStateOf(VodStatus.All) }
    var newestFirst by rememberSaveable { mutableStateOf(true) }
    var searchOpen by rememberSaveable { mutableStateOf(state.query.isNotEmpty()) }
    // Only after tapping the search icon: if the field scrolls out of view and back in, the keyboard stays closed.
    var focusSearch by remember { mutableStateOf(false) }

    val all = remember(state.entries, recent) { allVods(state.entries, recent) }
    val streamers = remember(all, channels) { vodStreamers(all, channels) }
    // A streamer with no recordings (deleted, no longer shared) must not leave the list empty.
    val activeStreamer = streamer?.takeIf { key -> streamers.any { it.key == key } }
    val shown = remember(all, activeStreamer, state.query, status, newestFirst, progressOf, watchedOf) {
        filterVods(searchVods(all, activeStreamer, state.query), "", status, progressOf, watchedOf)
            .let { if (newestFirst) it else it.asReversed() }
    }
    val filtered = activeStreamer != null || isVodFilterActive(state.query, status)
    val closeSearch = {
        index.setQuery("")
        searchOpen = false
        focusSearch = false
    }
    BackHandler(enabled = searchOpen, onBack = closeSearch)

    // New filter: scroll back to the top, otherwise the user ends up in the middle of a different list.
    val grid = rememberLazyGridState()
    val filterKey = listOf(activeStreamer, state.query, status, newestFirst).toString()
    var scrolledFor by rememberSaveable { mutableStateOf(filterKey) }
    LaunchedEffect(filterKey) {
        if (scrolledFor != filterKey) {
            scrolledFor = filterKey
            grid.scrollToItem(0)
        }
    }

    InsetPullToRefreshBox(isRefreshing = state.indexing && all.isNotEmpty(), onRefresh = index::rebuild, modifier = Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = if (layout == WindowLayout.Narrow) GridCells.Fixed(1) else GridCells.Adaptive(300.dp),
            modifier = Modifier.fillMaxSize(),
            state = grid,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp + LocalNavInset.current),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            fullLine {
                Column(Modifier.fillMaxWidth().statusBarsPadding().padding(top = 16.dp)) {
                    Text(
                        "VODs",
                        color = Vault.Heading,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Black,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        directoryStatus(shown.size, all.size, filtered, state.indexing, state.partial),
                        color = Vault.TextMuted,
                        fontSize = 13.sp,
                    )
                }
            }
            fullLine {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ChannelFilterBar(
                        query = state.query,
                        onQueryChange = index::setQuery,
                        searchOpen = searchOpen,
                        onSearchOpen = {
                            searchOpen = true
                            focusSearch = true
                        },
                        onSearchClose = closeSearch,
                        focusSearch = focusSearch,
                        onSearchFocused = { focusSearch = false },
                        status = status,
                        onStatusChange = { status = it },
                        newestFirst = newestFirst,
                        onSort = { newestFirst = it },
                        searchLabel = "Search all VODs",
                    )
                    if (streamers.size > 1) {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            StatusChip("All streamers", activeStreamer == null) { streamer = null }
                            streamers.forEach { s ->
                                StatusChip("${s.label} ${s.count}", activeStreamer == s.key) { streamer = s.key }
                            }
                        }
                    }
                }
            }
            state.error?.let { text -> fullLine { ReloadErrorCard(text, onRetry = index::rebuild) } }
            if (state.results.channels.isNotEmpty()) {
                fullLine { StreamerRail(state.results.channels, onOpenChannel, PaddingValues(0.dp)) }
            }
            items(shown, key = { "${it.channel}/${it.name}" }) { vod ->
                val progress = remember(vod, progressOf) { progressOf(vod) }
                val watched = remember(vod, watchedOf) { watchedOf(vod) }
                VodHeroCard(
                    vod = vod,
                    progress = progress,
                    showChannel = true,
                    onClick = { onPlay(vod, shown) },
                    watched = watched,
                    onMarkWatched = { onMarkWatched(vod) },
                    onMarkUnwatched = { onMarkUnwatched(vod) },
                )
            }
            fullLine {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    when {
                        // With content, the pull-to-refresh spinner at the top turns instead.
                        state.indexing && all.isEmpty() -> CircularProgressIndicator(
                            modifier = Modifier.size(28.dp),
                            strokeWidth = 3.dp,
                            color = Vault.AccentBright,
                        )
                        shown.isEmpty() && filtered -> {
                            Text("No matching recordings", color = Vault.TextMuted, fontSize = 13.sp)
                            TextButton(
                                onClick = {
                                    closeSearch()
                                    streamer = null
                                    status = VodStatus.All
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            ) { Text("Reset filters", color = Vault.AccentBright, fontSize = 13.sp) }
                        }
                        shown.isEmpty() && state.error == null -> Text("No recordings", color = Vault.TextMuted, fontSize = 13.sp)
                        state.partial -> Text(
                            "Some recordings are missing. Pull down to refresh.",
                            color = Vault.TextMuted,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
        }
    }
}
