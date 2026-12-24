@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package io.github.blackwellcode.streamvault.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import coil3.compose.AsyncImage
import io.github.blackwellcode.streamvault.LibraryUiState
import io.github.blackwellcode.streamvault.VodListState
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.TwitchChannel
import io.github.blackwellcode.streamvault.data.Vod
import io.github.blackwellcode.streamvault.favoriteLiveChannels
import io.github.blackwellcode.streamvault.favoriteStreamers
import io.github.blackwellcode.streamvault.platform.Log

/**
 * Home screen without a box grid: logo header on a drifting theme glow, streamers in
 * a round row with color rings, "Continue watching" as a carousel, and the latest VODs as
 * large image cards with titles on the image. Channels open their own page.
 * The floating bottom bar holds Home, Live, and Theme; Sign out is at the bottom of the theme picker.
 */
@Composable
fun LibraryScreen(
    library: LibraryUiState,
    onLogout: () -> Unit,
    onRefresh: () -> Unit,
    onLoadMoreRecent: () -> Unit,
    onOpenChannel: (Channel) -> Unit,
    onCloseChannel: () -> Unit,
    onLoadMoreChannelVods: () -> Unit,
    onReloadChannel: () -> Unit,
    onOpenLive: (Channel) -> Unit,
    onPlayVod: (Vod) -> Unit,
    onThemeChange: (AppTheme) -> Unit,
    progressOf: (Vod) -> Float? = { null },
    /** Admin area; only set when the account is an admin. */
    adminContent: (@Composable () -> Unit)? = null,
    /** Twitch channel browser; only set when the server offers it to this account. */
    twitchContent: (@Composable () -> Unit)? = null,
    /** All recordings from the server and from the drive, with search. */
    vodsContent: (@Composable () -> Unit)? = null,
    /** Locally saved clips. */
    clipsContent: (@Composable () -> Unit)? = null,
    /** Favorites for "My streamers" and the Live page; null = account without the Twitch page. */
    favorites: FavoriteControls? = null,
    /** Refreshing on the Live page also asks for the favorites again. */
    onRefreshFavorites: () -> Unit = {},
    /** Settings; [openTheme] opens the theme picker. */
    settingsContent: (@Composable (openTheme: () -> Unit) -> Unit)? = null,
    modifier: Modifier = Modifier,
    requestedTab: LibraryTab? = null,
    onTabRequestHandled: () -> Unit = {},
    /** Reports the visible tab, e.g. for the keyboard shortcuts. */
    onTabChange: (LibraryTab) -> Unit = {},
) {
    val selectedChannel = library.selectedChannel
    var tab by rememberSaveable { mutableStateOf(LibraryTab.Home) }
    var pickingTheme by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(tab) { onTabChange(tab) }
    LaunchedEffect(requestedTab) {
        val requested = requestedTab ?: return@LaunchedEffect
        if (requested != LibraryTab.Vods || vodsContent != null) {
            tab = requested
            // Same as clicking in the bar: an open channel page closes, otherwise it would stay in front of the VODs.
            if (selectedChannel != null) onCloseChannel()
        }
        onTabRequestHandled()
    }

    val layout = rememberWindowLayout()
    val phone = rememberPhoneLayout()
    Box(modifier = modifier.fillMaxSize().background(Vault.Background)) {
        AmbientGlow()
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = Color.Transparent,
            // Pages set system insets themselves (headers, banners below the status bar).
            bottomBar = {
                if (phone) FloatingNav(
                    activeHome = tab == LibraryTab.Home && selectedChannel == null,
                    activeTab = tab,
                    onAdmin = if (adminContent == null) {
                        null
                    } else {
                        {
                            tab = LibraryTab.Admin
                            if (selectedChannel != null) onCloseChannel()
                        }
                    },
                    onVods = vodsContent?.let {
                        {
                            tab = LibraryTab.Vods
                            if (selectedChannel != null) onCloseChannel()
                        }
                    },
                    onClips = clipsContent?.let {
                        {
                            tab = LibraryTab.Clips
                            if (selectedChannel != null) onCloseChannel()
                        }
                    },
                    onSettings = settingsContent?.let {
                        {
                            tab = LibraryTab.Settings
                            if (selectedChannel != null) onCloseChannel()
                        }
                    },
                    onHome = {
                        tab = LibraryTab.Home
                        if (selectedChannel != null) onCloseChannel()
                    },
                    onLive = {
                        tab = LibraryTab.Live
                        if (selectedChannel != null) onCloseChannel()
                    },
                    onTwitch = twitchContent?.let {
                        {
                            tab = LibraryTab.Twitch
                            if (selectedChannel != null) onCloseChannel()
                        }
                    },
                    onTheme = { pickingTheme = true },
                )
            },
        ) { innerPadding ->
            // Content continues under the floating bar; lists keep clearance at the bottom for it.
            val page = when {
                tab == LibraryTab.Admin && adminContent != null -> HomePage.Admin
                tab == LibraryTab.Live -> HomePage.Live
                tab == LibraryTab.Twitch && twitchContent != null -> HomePage.Twitch
                // Channel opened from the VODs page: show the channel page.
                tab == LibraryTab.Vods && vodsContent != null && selectedChannel == null -> HomePage.Vods
                tab == LibraryTab.Clips && clipsContent != null -> HomePage.Clips
                tab == LibraryTab.Settings && settingsContent != null -> HomePage.Settings
                selectedChannel != null -> HomePage.Channel
                else -> HomePage.Home
            }
            // Keeps each page's scroll position and filters while another page is visible.
            val pageStates = rememberSaveableStateHolder()
            // When closing, keep the channel page populated until the crossfade finishes.
            val lastChannel = remember { arrayOf(library) }
            if (library.selectedChannel != null) lastChannel[0] = library
            // Soft fade between home screen, channel and Live instead of a hard cut.
            Row(Modifier.fillMaxSize()) {
                if (!phone) SideNav(
                    activeHome = tab == LibraryTab.Home && selectedChannel == null,
                    activeTab = tab,
                    showLabels = rememberWindowWidthDp() >= 1100,
                    onHome = { tab = LibraryTab.Home; if (selectedChannel != null) onCloseChannel() },
                    onLive = { tab = LibraryTab.Live; if (selectedChannel != null) onCloseChannel() },
                    onTwitch = twitchContent?.let { { tab = LibraryTab.Twitch; if (selectedChannel != null) onCloseChannel() } },
                    onVods = vodsContent?.let { { tab = LibraryTab.Vods; if (selectedChannel != null) onCloseChannel() } },
                    onClips = clipsContent?.let { { tab = LibraryTab.Clips; if (selectedChannel != null) onCloseChannel() } },
                    onAdmin = adminContent?.let { { tab = LibraryTab.Admin; if (selectedChannel != null) onCloseChannel() } },
                    onSettings = settingsContent?.let { { tab = LibraryTab.Settings; if (selectedChannel != null) onCloseChannel() } },
                    onTheme = { pickingTheme = true },
                )
            AnimatedContent(
                targetState = page,
                transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) },
                label = "libraryPage",
                modifier = if (phone) Modifier.fillMaxSize() else Modifier.weight(1f).fillMaxSize(),
            ) { shown ->
                val shownLibrary = if (library.selectedChannel != null) library else lastChannel[0]
                val stateKey = if (shown == HomePage.Channel) "Channel/${shownLibrary.selectedChannel?.name}" else shown.name
                pageStates.SaveableStateProvider(stateKey) { when (shown) {
                    HomePage.Admin -> adminContent?.invoke()
                    HomePage.Twitch -> twitchContent?.invoke()
                    HomePage.Vods -> vodsContent?.invoke()
                    HomePage.Clips -> clipsContent?.invoke()
                    HomePage.Settings -> settingsContent?.invoke { pickingTheme = true }
                    HomePage.Live -> {
                        val extra = favorites?.let { favoriteLiveChannels(library.channels, rememberLiveFavorites(it.model)) }.orEmpty()
                        LiveTab(
                            // Server channels first: LiveTab keeps the first entry for the same name.
                            channels = library.channels?.let { it.filter { c -> c.live } + extra },
                            refreshing = library.channelsLoading,
                            error = library.channelsError,
                            onOpen = onOpenLive,
                            onRefresh = {
                                onRefresh()
                                onRefreshFavorites()
                            },
                        )
                    }
                    HomePage.Channel -> shownLibrary.selectedChannel?.let { channel ->
                        ChannelPage(
                            channel = channel,
                            state = shownLibrary.channelVods,
                            refreshing = shownLibrary.channelVods.reloading,
                            onClose = onCloseChannel,
                            onRefresh = onReloadChannel,
                            onLoadMore = onLoadMoreChannelVods,
                            onRetry = {
                                if (library.channelVods.page == 0) onReloadChannel() else onLoadMoreChannelVods()
                            },
                            onWatchLive = onOpenLive,
                            onVodClick = onPlayVod,
                            progressOf = progressOf,
                            layout = layout,
                        )
                    }
                    HomePage.Home -> LibraryList(
                        library = library,
                        refreshing = library.recent.reloading,
                        onRefresh = onRefresh,
                        onLoadMore = onLoadMoreRecent,
                        onRetry = {
                            if (library.recent.page == 0) onRefresh() else onLoadMoreRecent()
                        },
                        onOpenChannel = onOpenChannel,
                        onOpenLive = onOpenLive,
                        onVodClick = onPlayVod,
                        onTheme = { pickingTheme = true },
                        favorites = favorites,
                        progressOf = progressOf,
                        layout = layout,
                    )
                } }
            }
            }
        }
    }
    if (pickingTheme) {
        ThemePickerSheet(
            current = Vault.theme,
            onSelect = onThemeChange,
            onDismiss = { pickingTheme = false },
            onLogout = {
                pickingTheme = false
                onLogout()
            },
        )
    }
}

/** Height of the floating bottom bar including margin; lists leave this much bottom padding. */
internal val FloatingNavInset = 80.dp

/** Shadow under text on preview images, so it stays readable even on bright images. */
private val ImageTextShadow = Shadow(color = Color.Black.copy(alpha = 0.85f), offset = Offset(0f, 2f), blurRadius = 8f)

/** Bottom bar tabs: library or live overview. */
enum class LibraryTab { Home, Live, Twitch, Vods, Clips, Admin, Settings }

/** What is currently in the content area (for the fade transition). */
private enum class HomePage { Home, Channel, Live, Twitch, Vods, Clips, Admin, Settings }

/** Home screen header: theme logo and wordmark; tapping opens the Look selector. */
@Composable
private fun HomeHeader(onTheme: () -> Unit) {
    Row(
        modifier = Modifier
            .padding(start = 4.dp, top = 8.dp, bottom = 4.dp)
            .clip(RoundedCornerShape(20.dp))
            .springClick(onClickLabel = "Choose look", pressedScale = 0.97f, onClick = onTheme)
            .padding(start = 8.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = rememberLogoPainter(Vault.theme),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(64.dp),
        )
        Spacer(Modifier.width(8.dp))
        Column {
            Text(
                "StreamVault",
                color = Vault.Heading,
                fontSize = 26.sp,
                fontWeight = FontWeight.Black,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                "STREAM ARCHIVE",
                color = Vault.AccentBright,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 2.sp,
            )
        }
    }
}
@Composable
private fun NoticeCard(notice: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(
                Brush.horizontalGradient(
                    listOf(Vault.Accent.copy(alpha = 0.35f), Vault.Accent.copy(alpha = 0.08f)),
                ),
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(notice, color = Vault.NoticeText, fontSize = 13.sp)
    }
}

/** Shared home screen content for column and grid, as a list of sections. */
private data class HomeSections(
    val streamers: List<Channel>,
    val continueWatching: List<Pair<Vod, Float>>,
)

private fun homeSections(library: LibraryUiState, progressOf: (Vod) -> Float?, pins: List<TwitchChannel>): HomeSections = HomeSections(
    // Live channels first, otherwise own channels in the server's order, then the other favorites.
    streamers = favoriteStreamers(library.channels, pins).distinctBy { it.name }.sortedByDescending { it.live },
    continueWatching = library.recent.vods
        .mapNotNull { vod -> progressOf(vod)?.takeIf { it in 0.02f..0.97f }?.let { vod to it } }
        .distinctBy { it.first.channel to it.first.name }
        .take(12),
)

@Composable
private fun LibraryList(
    library: LibraryUiState,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onOpenChannel: (Channel) -> Unit,
    onOpenLive: (Channel) -> Unit,
    onVodClick: (Vod) -> Unit,
    onTheme: () -> Unit,
    progressOf: (Vod) -> Float?,
    layout: WindowLayout,
    favorites: FavoriteControls? = null,
) {
    val pins = favorites?.let { rememberLiveFavorites(it.model) }.orEmpty()
    val sections = remember(library.channels, library.recent.vods, progressOf, pins) { homeSections(library, progressOf, pins) }
    val gridState = rememberLazyGridState()
    val listState = rememberLazyListState()
    LibraryRefreshBox(
        isRefreshing = refreshing,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize(),
    ) {
        if (layout == WindowLayout.Wide) {
            Box(Modifier.fillMaxSize()) {
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(220.dp),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = if (rememberPhoneLayout()) FloatingNavInset else 12.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                fullLine { HomeHeader(onTheme) }
                homeTop(library, sections, onRefresh, onOpenChannel, onOpenLive, onVodClick, favorites)
                fullLine { SectionHeader("Latest VODs") }
                // No keys for VODs: names can repeat.
                gridItems(library.recent.vods) { vod ->
                    val progress = remember(vod, progressOf) { progressOf(vod) }
                    VodCard(vod = vod, progress = progress, onClick = { onVodClick(vod) })
                }
                fullLine {
                    ListFooter(state = library.recent, emptyText = "No VODs", onLoadMore = onLoadMore, onRetry = onRetry)
                }
            }
            VerticalScrollbarFor(gridState, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            }
        } else {
            Box(Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = if (rememberPhoneLayout()) FloatingNavInset else 12.dp),
            ) {
                item { HomeHeader(onTheme) }
                homeTop(library, sections, onRefresh, onOpenChannel, onOpenLive, onVodClick, favorites)
                item { SectionHeader("Latest VODs", Modifier.padding(horizontal = 16.dp)) }
                items(library.recent.vods) { vod ->
                    val progress = remember(vod, progressOf) { progressOf(vod) }
                    VodHeroCard(
                        vod = vod,
                        progress = progress,
                        showChannel = true,
                        onClick = { onVodClick(vod) },
                        modifier = Modifier
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                item {
                    ListFooter(state = library.recent, emptyText = "No VODs", onLoadMore = onLoadMore, onRetry = onRetry)
                }
            }
            VerticalScrollbarFor(listState, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            }
        }
    }
}

private fun LazyGridScope.fullLine(content: @Composable () -> Unit) {
    item(span = { GridItemSpan(maxLineSpan) }) { content() }
}

/** Alert, error, streamer strip and Continue watching – each as a full row in the grid. */
private fun LazyGridScope.homeTop(
    library: LibraryUiState,
    sections: HomeSections,
    onRefresh: () -> Unit,
    onOpenChannel: (Channel) -> Unit,
    onOpenLive: (Channel) -> Unit,
    onVodClick: (Vod) -> Unit,
    favorites: FavoriteControls?,
) {
    library.notice?.let { text -> fullLine { NoticeCard(text) } }
    reloadError(library.recent)?.let { text -> fullLine { ReloadErrorCard(text, onRetry = onRefresh) } }
    if (sections.streamers.isNotEmpty()) {
        fullLine {
            Column {
                SectionHeader("My streamers")
                // The strip runs to the edge of the screen but starts aligned with the grid.
                Box(Modifier.bleed(20.dp)) {
                    StreamerRail(sections.streamers, onOpenChannel, onOpenLive, PaddingValues(horizontal = 20.dp), favorites)
                }
            }
        }
    }
    if (sections.continueWatching.isNotEmpty()) {
        fullLine {
            Column {
                SectionHeader("Continue watching")
                Box(Modifier.bleed(20.dp)) {
                    ContinueRail(sections.continueWatching, onVodClick, PaddingValues(horizontal = 20.dp))
                }
            }
        }
    }
}

private fun LazyListScope.homeTop(
    library: LibraryUiState,
    sections: HomeSections,
    onRefresh: () -> Unit,
    onOpenChannel: (Channel) -> Unit,
    onOpenLive: (Channel) -> Unit,
    onVodClick: (Vod) -> Unit,
    favorites: FavoriteControls?,
) {
    library.notice?.let { text ->
        item { NoticeCard(text, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
    }
    reloadError(library.recent)?.let { text ->
        item { ReloadErrorCard(text, onRetry = onRefresh, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
    }
    if (sections.streamers.isNotEmpty()) {
        item { SectionHeader("My streamers", Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) }
        item { StreamerRail(sections.streamers, onOpenChannel, onOpenLive, PaddingValues(horizontal = 16.dp), favorites) }
    }
    if (sections.continueWatching.isNotEmpty()) {
        item { SectionHeader("Continue watching", Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp)) }
        item { ContinueRail(sections.continueWatching, onVodClick, PaddingValues(horizontal = 16.dp)) }
    }
    item { Spacer(Modifier.height(16.dp)) }
}

@Composable
private fun SectionHeader(title: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(width = 4.dp, height = 18.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Brush.verticalGradient(listOf(Vault.AccentBright, Vault.Accent))),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            title,
            color = Vault.Heading,
            fontSize = 19.sp,
            fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.semantics { heading() },
        )
    }
}

/** Error while reloading although entries already exist: shown at the top instead of only at the end of the list. */
private fun reloadError(state: VodListState): String? =
    state.error?.takeIf { state.errorOnReload && state.vods.isNotEmpty() }

@Composable
internal fun ReloadErrorCard(text: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Vault.Live.copy(alpha = 0.14f))
            .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = Vault.Error, fontSize = 13.sp, modifier = Modifier.weight(1f))
        TextButton(onClick = onRetry) {
            Text("Try again", color = Vault.AccentBright, fontSize = 13.sp)
        }
    }
}

/**
 * Horizontal strip of round streamer avatars; live channels with a spinning red ring. Whoever is live opens
 * the stream directly; the channel page is then in the right-click menu.
 */
@Composable
internal fun StreamerRail(
    channels: List<Channel>,
    onOpenChannel: (Channel) -> Unit,
    onOpenLive: (Channel) -> Unit,
    padding: PaddingValues,
    favorites: FavoriteControls? = null,
) {
    val state = rememberLazyListState()
    val rotation by rememberLoopingValue(end = 360f, periodMs = 2_400)
    val browser = favorites?.let { it.model.state.collectAsState().value }
    val favoriteState = favorites?.let { it.favorites.state.collectAsState().value }
    var menuFor by remember { mutableStateOf<String?>(null) }
    var confirmRecord by remember { mutableStateOf<Pair<TwitchChannel, Boolean>?>(null) }
    LaunchedEffect(favorites) { favorites?.favorites?.refresh() }
    Box {
    LazyRow(state = state, contentPadding = padding, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        // Duplicate names would cause duplicate list keys and thus a crash.
        items(channels, key = { "channel-${it.name}" }) { channel ->
            val twitch = if (favorites != null) streamChannel(channel)?.copy(live = channel.live) else null
            val pinned = twitch != null && browser != null && twitch.login in browser.pinned
            val marks = BubbleMarks(
                notify = twitch != null && pinned && favoriteState != null && twitch.login in favoriteState.notify,
                recorded = twitch != null && favoriteState?.recorded?.contains(twitch.login) == true,
            )
            val actions: () -> List<FavoriteAction> = {
                if (twitch == null || favorites == null || browser == null || favoriteState == null || !browser.pins.loaded) {
                    emptyList()
                } else {
                    favoriteActions(twitch, pinned, favoriteState, favorites.favorites) { confirmRecord = twitch to it }
                }
            }
            StreamerBubble(
                channel = channel,
                ringRotation = if (channel.live) ({ rotation }) else ({ 0f }),
                onClick = {
                    when {
                        channel.live -> onOpenLive(channel)
                        // Without an own channel there is no channel page: the favorite menu instead.
                        channel.foreign -> menuFor = channel.name
                        else -> onOpenChannel(channel)
                    }
                },
                onOpenChannel = if (channel.foreign) null else ({ onOpenChannel(channel) }),
                marks = marks,
                actions = actions,
                menuOpen = menuFor == channel.name,
                onMenuClose = { menuFor = null },
            )
        }
    }
    RailControls(state)
    }
    confirmRecord?.let { (channel, on) ->
        RecordConfirmation(channel, on, onClose = { confirmRecord = null }) { favorites?.favorites?.setRecord(channel, on) }
    }
}

/** Marks on the avatar: Windows notification on (bell), server is recording (dot). */
private data class BubbleMarks(val notify: Boolean = false, val recorded: Boolean = false)

@Composable
private fun StreamerBubble(
    channel: Channel,
    ringRotation: () -> Float,
    onClick: () -> Unit,
    onOpenChannel: (() -> Unit)?,
    marks: BubbleMarks = BubbleMarks(),
    actions: () -> List<FavoriteAction> = { emptyList() },
    menuOpen: Boolean = false,
    onMenuClose: () -> Unit = {},
) {
    val ring = if (channel.live) {
        listOf(Vault.Live, Color(0xFFFFA24D), Vault.Live)
    } else {
        listOf(Vault.Accent, Vault.AccentBright, Vault.Accent)
    }
    ContextMenuArea(items = {
        buildList {
            if (channel.live) add(ContextMenuItem("Watch live", onClick))
            onOpenChannel?.let { add(ContextMenuItem("Open channel page", it)) }
            actions().filter { it.enabled }.forEach { add(ContextMenuItem(it.label, it.onClick)) }
        }
    }) {
    Column(
        modifier = Modifier
            .width(80.dp)
            .springClick(pressedScale = 0.9f, onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = channel.displayName +
                    (if (channel.live) ", live" else if (channel.foreign) ", favorite" else ", ${formatVodCount(channel.vodCount)}") +
                    (if (marks.notify) ", notification on" else "") + (if (marks.recorded) ", being recorded" else "")
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(contentAlignment = Alignment.BottomCenter) {
            Box(
                modifier = Modifier
                    .size(74.dp)
                    .glowRing(ring, ringRotation, width = 3.dp)
                    .padding(6.dp),
            ) {
                AvatarCircle(channel, size = 62.dp, fontSize = 22)
            }
            if (channel.live) LiveChip(modifier = Modifier.offset(y = 6.dp))
            if (marks.notify || marks.recorded) {
                Row(
                    Modifier.align(Alignment.TopEnd).clip(CircleShape).background(Vault.SurfaceElevated)
                        .padding(horizontal = 5.dp, vertical = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (marks.recorded) Icon(VaultIcons.Record, contentDescription = null, tint = Vault.Live, modifier = Modifier.size(10.dp))
                    if (marks.notify) Icon(VaultIcons.Bell, contentDescription = null, tint = Vault.Text, modifier = Modifier.size(12.dp))
                }
            }
            DropdownMenu(menuOpen, onDismissRequest = onMenuClose, containerColor = Vault.SurfaceElevated) {
                actions().forEach { action ->
                    DropdownMenuItem(
                        text = { Text(action.label, color = Vault.Text, fontSize = 14.sp) },
                        leadingIcon = { Icon(action.icon, contentDescription = null, tint = Vault.AccentBright, modifier = Modifier.size(18.dp)) },
                        enabled = action.enabled,
                        onClick = {
                            onMenuClose()
                            action.onClick()
                        },
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            channel.displayName,
            color = Vault.Text,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    }
}

/** First character capitalized; an emoji is made of two `Char` and would stay a placeholder box with `take(1)`. */
internal fun initialOf(name: String): String =
    if (name.isEmpty()) "" else String(Character.toChars(name.codePointAt(0))).uppercase()

/** Round avatar with initials as a fallback. */
@Composable
internal fun AvatarCircle(channel: Channel, size: Dp, fontSize: Int, onFailed: () -> Unit = {}) {
    var failed by remember(channel.avatarUrl) { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(Brush.linearGradient(listOf(Vault.SurfaceElevated, Vault.BannerFallbackStart))),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            initialOf(channel.displayName),
            color = Vault.Text,
            fontSize = fontSize.sp,
            fontWeight = FontWeight.Black,
            modifier = Modifier.clearAndSetSemantics { },
        )
        val url = channel.avatarUrl
        if (!url.isNullOrBlank() && !failed) {
            AsyncImage(
                model = url,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                onError = {
                    failed = true
                    Log.e(TAG, "Avatar failed to load: ${channel.name}", it.result.throwable)
                    onFailed()
                },
            )
        }
    }
}

/** Carousel of started VODs with remaining time. */
@Composable
private fun ContinueRail(entries: List<Pair<Vod, Float>>, onVodClick: (Vod) -> Unit, padding: PaddingValues) {
    val state = rememberLazyListState()
    Box {
    LazyRow(state = state, contentPadding = padding, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(entries, key = { (vod, _) -> "continue-${vod.channel}-${vod.name}" }) { (vod, progress) ->
            Column(
                modifier = Modifier
                    .width(232.dp)
                    .springClick(shape = RoundedCornerShape(16.dp), onClick = { onVodClick(vod) })
                    .padding(bottom = 8.dp),
            ) {
                Thumbnail(vod = vod, progress = progress, corner = 16.dp)
                Spacer(Modifier.height(8.dp))
                Text(
                    vod.title,
                    color = Vault.Heading,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                val remainingSec = (vod.durationSec * (1f - progress)).toLong()
                Text(
                    "${vod.channel} · ${formatDuration(remainingSec)} remaining",
                    color = Vault.Text2,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }
    }
    RailControls(state)
    }
}

@Composable
private fun BoxScope.RailControls(state: LazyListState) {
    if (rememberPhoneLayout()) return
    val scope = rememberCoroutineScope()
    if (state.canScrollBackward) RailArrow(Modifier.align(Alignment.CenterStart), VaultIcons.ChevronLeft, "Scroll left") {
        scope.launch { state.animateScrollBy(-railPage(state)) }
    }
    if (state.canScrollForward) RailArrow(Modifier.align(Alignment.CenterEnd), VaultIcons.ChevronRightStrong, "Scroll right") {
        scope.launch { state.animateScrollBy(railPage(state)) }
    }
}

/** About one visible width further, with a little overlap to keep orientation. */
private fun railPage(state: LazyListState): Float = state.layoutInfo.viewportSize.width * 0.85f

@Composable
private fun BoxScope.RailArrow(modifier: Modifier, icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(
        modifier = modifier.padding(horizontal = 8.dp).size(40.dp).clip(CircleShape)
            .background(Vault.SurfaceElevated.copy(alpha = 0.94f)).springClick(onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = null, tint = Vault.Text, modifier = Modifier.size(20.dp)) }
}

/** Preview image with duration and optional progress bar (4 dp at the bottom edge). */
@Composable
private fun Thumbnail(
    vod: Vod,
    progress: Float?,
    modifier: Modifier = Modifier,
    corner: Dp = 8.dp,
    durationInset: Dp = 8.dp,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(corner))
            .background(Vault.ThumbBackground),
    ) {
        Text(
            "VOD",
            color = Vault.Text2,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.Center),
        )
        // The title is next to or in the image; reading it out a second time would be duplicated.
        AsyncImage(
            model = vod.thumbUrl,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
        )
        val watched = watchedLiveOf(vod)
        val strips = (if (progress != null) 4.dp else 0.dp) + if (watched != null) 4.dp else 0.dp
        DurationChip(
            vod.durationSec,
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = durationInset, bottom = durationInset + strips),
        )
        Column(Modifier.align(Alignment.BottomStart)) {
            if (watched != null) WatchedLiveStrip(watched.ranges)
            if (progress != null) ProgressStrip(progress)
        }
    }
}

@Composable
internal fun DurationChip(durationSec: Long, modifier: Modifier = Modifier) = ImageBadge(formatDuration(durationSec), modifier)

/** Small label on a preview image. */
@Composable
internal fun ImageBadge(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        color = Color.White,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        style = TextStyle(fontFeatureSettings = "tnum"),
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color.Black.copy(alpha = 0.65f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
internal fun ProgressStrip(progress: Float, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(4.dp)
            .background(Vault.ProgressTrack),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(progress.coerceIn(0f, 1f))
                .height(4.dp)
                .background(Brush.horizontalGradient(listOf(Vault.Accent, Vault.ProgressFill))),
        )
    }
}

/**
 * Large image card: preview image edge-to-edge, title and channel in the bottom gradient, duration at the top right.
 * Springs when tapped.
 */
@Composable
internal fun VodHeroCard(
    vod: Vod,
    progress: Float?,
    showChannel: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .then(if (rememberPhoneLayout()) Modifier else Modifier.heightIn(max = 220.dp))
            .shadow(14.dp, RoundedCornerShape(22.dp), ambientColor = Vault.Accent, spotColor = Vault.Accent)
            .clip(RoundedCornerShape(22.dp))
            .background(Vault.ThumbBackground)
            .springClick(onClick = onClick)
            .semantics(mergeDescendants = true) { },
    ) {
        AsyncImage(
            model = vod.thumbUrl,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.3f to Color.Transparent,
                        0.62f to Color.Black.copy(alpha = 0.55f),
                        1f to Color.Black.copy(alpha = 0.92f),
                    ),
                ),
        )
        val watched = watchedLiveOf(vod)
        if (watched != null) ImageBadge(watchedLiveLabel(watched.watchedSec), Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 12.dp, end = 84.dp))
        if (vod.durationSec > 0) DurationChip(vod.durationSec, Modifier.align(Alignment.TopEnd).padding(12.dp))
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = if (progress != null) 16.dp else 14.dp),
        ) {
            if (showChannel) {
                Text(
                    vod.channel.uppercase(),
                    color = Vault.AccentBright,
                    style = TextStyle(shadow = ImageTextShadow),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
            }
            Text(
                vod.title,
                color = Color.White,
                fontSize = 16.sp,
                style = TextStyle(shadow = ImageTextShadow),
                lineHeight = 20.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                vodMeta(vod, showChannel = false),
                color = Color.White.copy(alpha = 0.78f),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Column(Modifier.align(Alignment.BottomStart)) {
            if (watched != null) WatchedLiveStrip(watched.ranges)
            if (progress != null) ProgressStrip(progress)
        }
    }
}

@Composable
private fun ChannelPage(
    channel: Channel,
    state: VodListState,
    refreshing: Boolean,
    onClose: () -> Unit,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onWatchLive: (Channel) -> Unit,
    onVodClick: (Vod) -> Unit,
    progressOf: (Vod) -> Float?,
    layout: WindowLayout,
) {
    val gridState = rememberLazyGridState()
    val listState = rememberLazyListState()
    LibraryRefreshBox(
        isRefreshing = refreshing,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize(),
    ) {
        if (layout == WindowLayout.Wide) {
            Box(Modifier.fillMaxSize()) {
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(220.dp),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = if (rememberPhoneLayout()) FloatingNavInset else 12.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                fullLine {
                    ChannelHeader(
                        channel = channel,
                        onClose = onClose,
                        onWatchLive = onWatchLive,
                        modifier = Modifier.bleed(20.dp),
                    )
                }
                reloadError(state)?.let { text -> fullLine { ReloadErrorCard(text, onRetry = onRefresh) } }
                // No keys for VODs: names can repeat.
                gridItems(state.vods) { vod ->
                    val progress = remember(vod, progressOf) { progressOf(vod) }
                    VodCard(vod = vod, progress = progress, showChannel = false, onClick = { onVodClick(vod) })
                }
                fullLine {
                    ListFooter(state = state, emptyText = "No recordings", onLoadMore = onLoadMore, onRetry = onRetry)
                }
            }
            VerticalScrollbarFor(gridState, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            }
        } else {
            Box(Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = if (rememberPhoneLayout()) FloatingNavInset else 12.dp),
            ) {
                item { ChannelHeader(channel = channel, onClose = onClose, onWatchLive = onWatchLive) }
                reloadError(state)?.let { text ->
                    item { ReloadErrorCard(text, onRetry = onRefresh, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
                }
                items(state.vods) { vod ->
                    val progress = remember(vod, progressOf) { progressOf(vod) }
                    VodHeroCard(
                        vod = vod,
                        progress = progress,
                        showChannel = false,
                        onClick = { onVodClick(vod) },
                        modifier = Modifier
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                item {
                    ListFooter(state = state, emptyText = "No recordings", onLoadMore = onLoadMore, onRetry = onRetry)
                }
            }
            VerticalScrollbarFor(listState, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            }
        }
    }
}

/** Channel header scrolls along: banner edge-to-edge, avatar with color ring extends into the banner. */
@Composable
private fun ChannelHeader(
    channel: Channel,
    onClose: () -> Unit,
    onWatchLive: (Channel) -> Unit,
    modifier: Modifier = Modifier,
) {
    var bannerFailed by remember(channel.bannerUrl) { mutableStateOf(false) }
    val phone = rememberPhoneLayout()
    val watchedSec = LocalLiveWatch.current.channelSec(channel.liveKey, channel.name)
    val counts = listOfNotNull(formatRecordingCount(channel.vodCount), watchedSec.takeIf { it > 0 }?.let(::watchedLiveLabel)).joinToString(" · ")
    // Banner extends under the status bar.
    val statusBar = 0.dp
    Column(modifier = modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(if (phone) 190.dp + statusBar else 200.dp)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                // Fade out transparently at the bottom: below it lies the drifting glow, no solid background.
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(
                        brush = Brush.verticalGradient(0.5f to Color.Black, 1f to Color.Transparent),
                        blendMode = BlendMode.DstIn,
                    )
                },
        ) {
            if (channel.bannerUrl != null && !bannerFailed) {
                AsyncImage(
                    model = channel.bannerUrl,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                    onError = {
                        bannerFailed = true
                        Log.e(TAG, "Banner failed to load: ${channel.name}", it.result.throwable)
                    },
                )
            } else {
                // Without an image or on a loading error: gradient in theme colors.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.linearGradient(listOf(Vault.BannerFallbackStart, Vault.BannerFallbackEnd)),
                        ),
                )
            }
            // Banner fades down into the background instead of ending abruptly.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(Vault.BannerScrimTop, Color.Transparent, Color.Transparent),
                        ),
                    ),
            )
            HoverHint("Back to library") {
            Box(
                modifier = Modifier
                    .padding(8.dp)
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(Vault.Background.copy(alpha = 0.6f))
                    .springClick(pressedScale = 0.88f, onClick = onClose)
                    .semantics { contentDescription = "Back to library" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = VaultIcons.ArrowLeft,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(22.dp),
                )
            }
            }
        }
            // Outside the fading layer, otherwise the text would fade out along with the banner.
            if (!phone) {
                Row(
                    modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 22.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ChannelHeaderAvatar(channel = channel)
                    Column(Modifier.weight(1f).padding(start = 16.dp)) {
                        Text(channel.displayName, color = Vault.Heading, fontSize = 25.sp, fontWeight = FontWeight.Black, style = TextStyle(shadow = ImageTextShadow), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(counts, color = Vault.AccentBright, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, style = TextStyle(shadow = ImageTextShadow))
                    }
                    if (channel.live) {
                        Row(Modifier.clip(CircleShape).background(Vault.Live).springClick(onClick = { onWatchLive(channel) }).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(VaultIcons.Play, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Live", color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
        if (phone) {
        // Avatar extends halfway (50 dp of 100 dp) into the banner.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
            contentAlignment = Alignment.TopCenter,
        ) {
            Box(modifier = Modifier.offset(y = (-50).dp), contentAlignment = Alignment.BottomCenter) {
                ChannelHeaderAvatar(channel = channel)
                if (channel.live) LiveChip(modifier = Modifier.offset(y = 6.dp))
            }
        }
        Text(
            channel.displayName,
            color = Vault.Heading,
            fontSize = 28.sp,
            fontWeight = FontWeight.Black,
            maxLines = 2,
            textAlign = TextAlign.Center,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
        )
        Spacer(Modifier.height(4.dp))
        Text(
            counts,
            color = Vault.AccentBright,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier.fillMaxWidth(),
        )
        if (channel.live) {
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .defaultMinSize(minHeight = 48.dp)
                    .clip(CircleShape)
                    .background(Brush.horizontalGradient(listOf(Vault.Live, Color(0xFFD62F6B))))
                    .springClick(onClick = { onWatchLive(channel) })
                    .semantics(mergeDescendants = true) { contentDescription = "Watch live" }
                    .padding(horizontal = 22.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(VaultIcons.Play, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Live", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun ChannelHeaderAvatar(channel: Channel, modifier: Modifier = Modifier) {
    val ring = if (channel.live) {
        listOf(Vault.Live, Color(0xFFFFA24D), Vault.Live)
    } else {
        listOf(Vault.AvatarRing, Vault.AccentBright, Vault.AvatarRing)
    }
    Box(
        modifier = modifier
            .requiredSize(100.dp)
            .glowRing(ring, rotation = { 0f }, width = 4.dp)
            .padding(6.dp),
    ) {
        AvatarCircle(channel, size = 88.dp, fontSize = 30)
    }
}

/** Home screen: channel · date. Channel page (channel is already at the top): date · game. */
private fun vodMeta(vod: Vod, showChannel: Boolean) = metaLine(
    vodMetaParts(
        channel = vod.channel.takeIf { showChannel },
        date = formatRecordedTs(vod.recordedTs),
        game = vod.category.takeUnless { showChannel },
    ),
)

@Composable
private fun ListFooter(
    state: VodListState,
    emptyText: String,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        when {
            state.error != null && reloadError(state) == null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(state.error, color = Vault.Live, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onRetry) {
                    Text("Try again", color = Vault.AccentBright, fontSize = 13.sp)
                }
            }
            state.loading -> CircularProgressIndicator(
                modifier = Modifier.size(28.dp),
                strokeWidth = 3.dp,
                color = Vault.AccentBright,
            )
            state.vods.isEmpty() && state.error == null -> Text(emptyText, color = Vault.TextMuted, fontSize = 13.sp)
            state.error == null -> LaunchedEffect(state.vods.size) {
                if (state.canLoadMore) onLoadMore()
            }
        }
    }
}

/** Floating pill bar above the content: Home, Live, Twitch, VODs, Clips, Admin, Settings. */
@Composable
private fun FloatingNav(
    activeHome: Boolean,
    activeTab: LibraryTab,
    onHome: () -> Unit,
    onLive: () -> Unit,
    onTwitch: (() -> Unit)?,
    /** null = not an admin account, so the entry is omitted. */
    onAdmin: (() -> Unit)?,
    onVods: (() -> Unit)?,
    onClips: (() -> Unit)?,
    /** null = no settings page; in that case the entry opens the theme picker directly. */
    onSettings: (() -> Unit)?,
    onTheme: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
                        .padding(bottom = 10.dp, top = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .shadow(18.dp, CircleShape, ambientColor = Vault.Accent, spotColor = Vault.Accent)
                .clip(CircleShape)
                .background(Vault.SurfaceElevated.copy(alpha = 0.94f))
                .border(1.dp, Color.White.copy(alpha = 0.06f), CircleShape)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NavItem(VaultIcons.Home, "Home", activeHome, onHome)
            NavItem(VaultIcons.Live, "Live", activeTab == LibraryTab.Live, onLive)
            if (onTwitch != null) NavItem(VaultIcons.Twitch, "Twitch", activeTab == LibraryTab.Twitch, onTwitch)
            if (onVods != null) NavItem(VaultIcons.HardDrive, "VODs", activeTab == LibraryTab.Vods, onVods)
            if (onClips != null) NavItem(VaultIcons.Scissors, "Clips", activeTab == LibraryTab.Clips, onClips)
            if (onAdmin != null) NavItem(VaultIcons.Shield, "Admin", activeTab == LibraryTab.Admin, onAdmin)
            if (onSettings != null) {
                NavItem(VaultIcons.Settings, "Settings", activeTab == LibraryTab.Settings, onSettings)
            } else {
                NavItem(VaultIcons.Palette, "Choose look", false, onTheme)
            }
        }
    }
}

@Composable
private fun NavItem(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val background by animateColorAsState(
        if (active) Vault.Accent else Color.Transparent,
        label = "navBackground",
    )
    val tint by animateColorAsState(
        if (active) Color.White else Vault.Text2,
        label = "navTint",
    )
    val iconScale by animateFloatAsState(if (active) 1.1f else 1f, label = "navScale")
    HoverHint(if (label == "Choose look") "Switch theme" else label) {
    Box(
        modifier = Modifier
            .size(width = 64.dp, height = 48.dp)
            .clip(CircleShape)
            .background(background)
            .springClick(role = Role.Tab, onClickLabel = label, pressedScale = 0.88f, onClick = onClick)
            .semantics {
                contentDescription = label
                selected = active
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier
                .size(24.dp)
                .graphicsLayer {
                    scaleX = iconScale
                    scaleY = iconScale
                },
        )
    }
    }
}

private const val TAG = "StreamVaultLibraryUi"

private fun Modifier.bleed(amount: Dp): Modifier = layout { measurable, constraints ->
    val extra = amount.roundToPx()
    val width = constraints.maxWidth + 2 * extra
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra, 0) }
}

@Composable
private fun LibraryRefreshBox(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier = modifier) {
        content()
        // Round at top right like the back button (top left); the center stays clear for content.
        HoverHint(
            "Refresh (F5)", Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 24.dp + LocalWindowControlsInset.current),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(Vault.Background.copy(alpha = 0.6f))
                    .springClick(pressedScale = 0.88f, onClick = { if (!isRefreshing) onRefresh() })
                    .semantics { contentDescription = "Refresh" },
                contentAlignment = Alignment.Center,
            ) {
                if (isRefreshing) {
                    CircularProgressIndicator(color = Vault.AccentBright, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                } else {
                    Icon(
                        imageVector = VaultIcons.Refresh,
                        contentDescription = null,
                        tint = Vault.AccentBright,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}
