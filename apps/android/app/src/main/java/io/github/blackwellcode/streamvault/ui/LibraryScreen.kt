package io.github.blackwellcode.streamvault.ui

import android.animation.ValueAnimator
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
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
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import io.github.blackwellcode.streamvault.LibraryUiState
import io.github.blackwellcode.streamvault.TwitchBrowserModel
import io.github.blackwellcode.streamvault.VodListState
import io.github.blackwellcode.streamvault.admin.AdminViewModel
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.TwitchChannel
import io.github.blackwellcode.streamvault.data.Vod
import io.github.blackwellcode.streamvault.search.SearchViewModel

/**
 * Home screen without a boxed grid: logo header on a drifting theme glow, streamers as a
 * round strip with color rings, "Continue watching" as a carousel, and the latest VODs as
 * large image cards with the title in the image. Channels open their own page.
 * The floating bottom bar carries Home, Live, Twitch (admins), VODs, Clips and Settings.
 */
@OptIn(ExperimentalMaterial3Api::class)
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
    onSort: (Boolean) -> Unit = {},
    onOpenLive: (Channel) -> Unit,
    /** List: where the VOD was opened from, if not the home screen or a channel (for forward and back in the player). */
    onPlayVod: (Vod, List<Vod>?) -> Unit,
    onThemeChange: (AppTheme) -> Unit,
    progressOf: (Vod) -> Float? = { null },
    watchedOf: (Vod) -> Boolean = { false },
    onMarkWatched: (Vod) -> Unit = {},
    onMarkUnwatched: (Vod) -> Unit = {},
    /** Started VODs for "Continue watching", most recently watched first. */
    continueVods: List<Vod> = emptyList(),
    onSessionExpired: () -> Unit = {},
    /** Twitch browser; null while the server does not offer it to this account. */
    twitch: TwitchBrowserModel? = null,
    onOpenTwitch: (TwitchChannel) -> Unit = {},
    /** Channels and alerts; null hides the page. */
    controls: ChannelControls? = null,
    /** Directory of all recordings; null hides the “VODs” tab. */
    search: SearchViewModel? = null,
    /** Administration; admins only. */
    admin: AdminViewModel? = null,
    playback: PlaybackSettings = PlaybackSettings(),
    modifier: Modifier = Modifier,
) {
    val selectedChannel = library.selectedChannel
    var tab by rememberSaveable { mutableStateOf(LibraryTab.Home) }
    var pickingTheme by rememberSaveable { mutableStateOf(false) }
    val twitchState = twitch?.state?.collectAsState()?.value
    val pins = twitchState?.pins?.items.orEmpty()
    var managing by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = selectedChannel != null || tab != LibraryTab.Home) {
        when {
            selectedChannel != null -> onCloseChannel()
            tab == LibraryTab.Twitch && twitchState != null && (twitchState.category != null || twitchState.searchOpen) -> twitch.back()
            managing && (tab == LibraryTab.Live || tab == LibraryTab.Settings) -> managing = false
            else -> tab = LibraryTab.Home
        }
    }
    val open: (LibraryTab) -> Unit = {
        tab = it
        // A tap on the bar always leads to the main page of the tab.
        managing = false
        if (selectedChannel != null) onCloseChannel()
    }
    LaunchedEffect(twitch, tab) { if (tab == LibraryTab.Twitch) twitch?.open() else twitch?.close() }
    // Favorites appear on Home and Live: their live status is refreshed every minute while the page is visible.
    val visible = LocalAmbientMotion.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(twitch, tab, visible, lifecycle) {
        if (twitch == null || !visible || (tab != LibraryTab.Home && tab != LibraryTab.Live)) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                twitch.reloadPins()
                delay(PINS_REFRESH_MS)
            }
        }
    }

    val layout = rememberWindowLayout()
    Box(modifier = modifier.fillMaxSize().background(Vault.Background)) {
        AmbientGlow()
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = Color.Transparent,
            // Pages set system insets themselves (headers, banners below the status bar).
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                FloatingNav(
                    active = tab.takeUnless { it == LibraryTab.Home && selectedChannel != null },
                    tabs = LibraryTab.entries.filter {
                        when (it) {
                            LibraryTab.Twitch -> twitch != null
                            LibraryTab.Vods -> search != null
                            LibraryTab.Admin -> false
                            else -> true
                        }
                    },
                    onOpen = open,
                )
            },
        ) { innerPadding ->
            // Content continues under the floating bar; lists keep clearance at the bottom for it.
            val navInset = innerPadding.calculateBottomPadding()
            val page = when {
                tab == LibraryTab.Twitch && twitch != null -> HomePage.Twitch
                (tab == LibraryTab.Live || tab == LibraryTab.Settings) && managing && controls != null -> HomePage.Manage
                tab == LibraryTab.Settings -> HomePage.Settings
                tab == LibraryTab.Live -> HomePage.Live
                tab == LibraryTab.Clips -> HomePage.Clips
                tab == LibraryTab.Vods && search != null -> HomePage.Vods
                tab == LibraryTab.Admin && admin != null -> HomePage.Admin
                selectedChannel != null -> HomePage.Channel
                else -> HomePage.Home
            }
            val favoriteLive = remember(library.channels, pins) { favoriteLiveChannels(library.channels, pins) }
            // Above the fade transition, so the home screen stays in place after a channel or tab.
            val homeList = rememberLazyListState()
            val homeGrid = rememberLazyGridState()
            // Soft fade between home screen, channel and Live instead of a hard cut.
            AnimatedContent(
                targetState = page,
                transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) },
                label = "libraryPage",
                modifier = Modifier.fillMaxSize(),
            ) { shown ->
                CompositionLocalProvider(LocalNavInset provides navInset) {
                when (shown) {
                    HomePage.Live -> LiveTab(
                        channels = library.channels,
                        refreshing = library.channelsLoading,
                        error = library.channelsError,
                        onOpen = onOpenLive,
                        onRefresh = {
                            onRefresh()
                            twitch?.reloadPins()
                        },
                        favorites = favoriteLive,
                        onBrowse = twitch?.let { { tab = LibraryTab.Twitch } },
                        onManage = controls?.let { { managing = true } },
                    )
                    HomePage.Manage -> controls?.let {
                        ChannelManageScreen(
                            library = library.channels,
                            controls = it,
                            onBack = { managing = false },
                            onOpen = { entry ->
                                when {
                                    entry.live -> onOpenTwitch(entry.toTwitch())
                                    entry.own != null -> {
                                        tab = LibraryTab.Home
                                        onOpenChannel(entry.own)
                                    }
                                }
                            },
                        )
                    }
                    HomePage.Twitch -> twitch?.let { TwitchBrowserScreen(model = it, onOpen = onOpenTwitch) }
                    HomePage.Settings -> SettingsScreen(
                        playback = playback,
                        alerts = controls?.alerts,
                        onTheme = { pickingTheme = true },
                        onManage = controls?.let { { managing = true } },
                        onAdmin = admin?.let { { tab = LibraryTab.Admin } },
                        onLogout = onLogout,
                    )
                    HomePage.Clips -> ClipsTab(onLoggedOut = onSessionExpired)
                    HomePage.Vods -> search?.let { index ->
                        AllVodsScreen(
                            index = index,
                            channels = library.channels.orEmpty(),
                            recent = library.recent.vods,
                            onOpenChannel = {
                                tab = LibraryTab.Home
                                onOpenChannel(it)
                            },
                            onPlay = { vod, list -> onPlayVod(vod, list) },
                            progressOf = progressOf,
                            watchedOf = watchedOf,
                            onMarkWatched = onMarkWatched,
                            onMarkUnwatched = onMarkUnwatched,
                            layout = layout,
                        )
                    }
                    HomePage.Admin -> admin?.let { AdminScreen(model = it, onBack = { tab = LibraryTab.Home }) }
                    HomePage.Channel -> library.selectedChannel?.let { channel ->
                        ChannelPage(
                            channel = channel,
                            state = library.channelVods,
                            newestFirst = library.channelNewestFirst,
                            refreshing = library.channelVods.reloading,
                            onClose = onCloseChannel,
                            onRefresh = onReloadChannel,
                            onSort = onSort,
                            onLoadMore = onLoadMoreChannelVods,
                            onRetry = {
                                if (library.channelVods.page == 0) onReloadChannel() else onLoadMoreChannelVods()
                            },
                            onWatchLive = onOpenLive,
                            onVodClick = { onPlayVod(it, null) },
                            progressOf = progressOf,
                            watchedOf = watchedOf,
                            onMarkWatched = onMarkWatched,
                            onMarkUnwatched = onMarkUnwatched,
                            layout = layout,
                        )
                    }
                    HomePage.Home -> LibraryList(
                        library = library,
                        favorites = pins,
                        refreshing = library.recent.reloading,
                        onRefresh = onRefresh,
                        onLoadMore = onLoadMoreRecent,
                        onRetry = {
                            if (library.recent.page == 0) onRefresh() else onLoadMoreRecent()
                        },
                        onOpenChannel = { if (it.foreign) onOpenLive(it) else onOpenChannel(it) },
                        onVodClick = { onPlayVod(it, null) },
                        onTheme = { pickingTheme = true },
                        onAdmin = admin?.let { { tab = LibraryTab.Admin } },
                        progressOf = progressOf,
                        watchedOf = watchedOf,
                        onMarkWatched = onMarkWatched,
                        onMarkUnwatched = onMarkUnwatched,
                        continueVods = continueVods,
                        layout = layout,
                        listState = homeList,
                        gridState = homeGrid,
                    )
                }
                }
            }
            // An open player on top shows the notices itself.
            if (controls != null && visible) {
                Box(Modifier.fillMaxSize().padding(bottom = navInset), contentAlignment = Alignment.BottomCenter) {
                    FavoriteNotices(controls, showServer = page != HomePage.Manage, showTwitch = page != HomePage.Twitch)
                }
            }
        }
        // Soft veil below the status bar: scrolled content blurs there instead of hitting a hard edge.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsTopHeight(WindowInsets.statusBars)
                .background(Brush.verticalGradient(listOf(Vault.Background.copy(alpha = 0.85f), Color.Transparent))),
        )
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

/** Height of the floating bottom bar including the system bar; lists keep that much clearance at the bottom. */
internal val LocalNavInset = compositionLocalOf { 0.dp }

/** Shadow under text on preview images, so it stays readable even on bright images. */
private val ImageTextShadow = Shadow(color = Color.Black.copy(alpha = 0.85f), offset = Offset(0f, 2f), blurRadius = 8f)

/** How often the visible home screen fetches the live status of the favorites. */
private const val PINS_REFRESH_MS = 60_000L

/** Pages in the order of the desktop app; administration is not in the bar, it opens via the shield or Settings. */
private enum class LibraryTab(val label: String, val icon: ImageVector) {
    Home("Home", VaultIcons.Home),
    Live("Live", VaultIcons.Live),
    Twitch("Twitch", VaultIcons.Twitch),
    Vods("VODs", VaultIcons.Film),
    Clips("Clips", VaultIcons.Scissors),
    Admin("Administration", VaultIcons.Shield),
    Settings("Settings", VaultIcons.Settings),
}

/** What is currently in the content area (for the fade transition). */
private enum class HomePage { Home, Channel, Vods, Live, Twitch, Manage, Clips, Admin, Settings }

/** Home screen header: theme logo and wordmark; tapping opens the Look selector. */
@Composable
private fun HomeHeader(onTheme: () -> Unit, onAdmin: (() -> Unit)? = null) {
    Row(
        modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(start = 4.dp, top = 8.dp, bottom = 4.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        ThemeMark(onTheme)
        if (onAdmin != null) {
            IconButton(onClick = onAdmin, modifier = Modifier.size(48.dp)) {
                Icon(VaultIcons.Shield, contentDescription = "Admin", tint = Vault.Text2, modifier = Modifier.size(24.dp))
            }
        }
    }
}

@Composable
private fun ThemeMark(onTheme: () -> Unit) {
    Row(
        modifier = Modifier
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

private fun homeSections(
    library: LibraryUiState,
    favorites: List<TwitchChannel>,
    continueVods: List<Vod>,
    progressOf: (Vod) -> Float?,
): HomeSections = HomeSections(
    streamers = favoriteStreamers(library.channels, favorites),
    continueWatching = continueVods.mapNotNull { vod -> progressOf(vod)?.let { vod to it } },
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LibraryList(
    library: LibraryUiState,
    favorites: List<TwitchChannel>,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onOpenChannel: (Channel) -> Unit,
    onVodClick: (Vod) -> Unit,
    onTheme: () -> Unit,
    onAdmin: (() -> Unit)?,
    progressOf: (Vod) -> Float?,
    watchedOf: (Vod) -> Boolean,
    onMarkWatched: (Vod) -> Unit,
    onMarkUnwatched: (Vod) -> Unit,
    continueVods: List<Vod>,
    layout: WindowLayout,
    listState: LazyListState,
    gridState: LazyGridState,
) {
    val sections = remember(library.channels, favorites, continueVods, progressOf) {
        homeSections(library, favorites, continueVods, progressOf)
    }
    InsetPullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize(),
    ) {
        // Also in low landscape: a single column would make a card taller than the screen.
        if (layout != WindowLayout.Narrow) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(300.dp),
                modifier = Modifier.fillMaxSize(),
                state = gridState,
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp + LocalNavInset.current),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                fullLine { HomeHeader(onTheme, onAdmin) }
                homeTop(library, sections, onRefresh, onOpenChannel, onVodClick, watchedOf, onMarkWatched, onMarkUnwatched)
                fullLine { SectionHeader("Latest VODs") }
                // No keys for VODs: names can repeat.
                gridItems(library.recent.vods) { vod ->
                    val progress = remember(vod, progressOf) { progressOf(vod) }
                    val watched = remember(vod, watchedOf) { watchedOf(vod) }
                    VodHeroCard(
                        vod = vod,
                        progress = progress,
                        showChannel = true,
                        onClick = { onVodClick(vod) },
                        watched = watched,
                        onMarkWatched = { onMarkWatched(vod) },
                        onMarkUnwatched = { onMarkUnwatched(vod) },
                    )
                }
                fullLine {
                    ListFooter(state = library.recent, emptyText = "No VODs", onLoadMore = onLoadMore, onRetry = onRetry)
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = listState,
                contentPadding = PaddingValues(bottom = 32.dp + LocalNavInset.current),
            ) {
                item { HomeHeader(onTheme, onAdmin) }
                homeTop(library, sections, onRefresh, onOpenChannel, onVodClick, watchedOf, onMarkWatched, onMarkUnwatched)
                item { SectionHeader("Latest VODs", Modifier.padding(horizontal = 16.dp)) }
                items(library.recent.vods) { vod ->
                    val progress = remember(vod, progressOf) { progressOf(vod) }
                    val watched = remember(vod, watchedOf) { watchedOf(vod) }
                    VodHeroCard(
                        vod = vod,
                        progress = progress,
                        showChannel = true,
                        onClick = { onVodClick(vod) },
                        modifier = Modifier
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        watched = watched,
                        onMarkWatched = { onMarkWatched(vod) },
                        onMarkUnwatched = { onMarkUnwatched(vod) },
                    )
                }
                item {
                    ListFooter(state = library.recent, emptyText = "No VODs", onLoadMore = onLoadMore, onRetry = onRetry)
                }
            }
        }
    }
}

internal fun LazyGridScope.fullLine(content: @Composable () -> Unit) {
    item(span = { GridItemSpan(maxLineSpan) }) { content() }
}

/** Alert, error, streamer strip and Continue watching – each as a full row in the grid. */
private fun LazyGridScope.homeTop(
    library: LibraryUiState,
    sections: HomeSections,
    onRefresh: () -> Unit,
    onOpenChannel: (Channel) -> Unit,
    onVodClick: (Vod) -> Unit,
    watchedOf: (Vod) -> Boolean,
    onMarkWatched: (Vod) -> Unit,
    onMarkUnwatched: (Vod) -> Unit,
) {
    library.notice?.let { text -> fullLine { NoticeCard(text) } }
    reloadError(library.recent)?.let { text -> fullLine { ReloadErrorCard(text, onRetry = onRefresh) } }
    if (sections.streamers.isNotEmpty()) {
        fullLine {
            Column {
                SectionHeader("My streamers")
                // The strip runs to the edge of the screen but starts aligned with the grid.
                Box(Modifier.bleed(20.dp)) {
                    StreamerRail(sections.streamers, onOpenChannel, PaddingValues(horizontal = 20.dp))
                }
            }
        }
    }
    if (sections.continueWatching.isNotEmpty()) {
        fullLine {
            Column {
                SectionHeader("Continue watching")
                Box(Modifier.bleed(20.dp)) {
                    ContinueRail(sections.continueWatching, onVodClick, PaddingValues(horizontal = 20.dp), watchedOf, onMarkWatched, onMarkUnwatched)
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
    onVodClick: (Vod) -> Unit,
    watchedOf: (Vod) -> Boolean,
    onMarkWatched: (Vod) -> Unit,
    onMarkUnwatched: (Vod) -> Unit,
) {
    library.notice?.let { text ->
        item { NoticeCard(text, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
    }
    reloadError(library.recent)?.let { text ->
        item { ReloadErrorCard(text, onRetry = onRefresh, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
    }
    if (sections.streamers.isNotEmpty()) {
        item { SectionHeader("My streamers", Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) }
        item { StreamerRail(sections.streamers, onOpenChannel, PaddingValues(horizontal = 16.dp)) }
    }
    if (sections.continueWatching.isNotEmpty()) {
        item { SectionHeader("Continue watching", Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp)) }
        item { ContinueRail(sections.continueWatching, onVodClick, PaddingValues(horizontal = 16.dp), watchedOf, onMarkWatched, onMarkUnwatched) }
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

/** Horizontal strip of round streamer avatars; live channels with a spinning red ring. */
@Composable
internal fun StreamerRail(channels: List<Channel>, onOpenChannel: (Channel) -> Unit, padding: PaddingValues) {
    val animationsEnabled = remember { ValueAnimator.areAnimatorsEnabled() }
    val rotationState = if (channels.any { it.live } && animationsEnabled && LocalAmbientMotion.current) {
        rememberInfiniteTransition(label = "liveRing").animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(2_400, easing = LinearEasing), RepeatMode.Restart),
            label = "liveRingRotation",
        )
    } else {
        null
    }
    LazyRow(
        contentPadding = padding,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Duplicate names would cause duplicate list keys and thus a crash.
        items(channels, key = { "channel-${it.name}" }) { channel ->
            StreamerBubble(
                channel = channel,
                ringRotation = if (channel.live) ({ rotationState?.value ?: 0f }) else ({ 0f }),
                onClick = { onOpenChannel(channel) },
            )
        }
    }
}

@Composable
private fun StreamerBubble(channel: Channel, ringRotation: () -> Float, onClick: () -> Unit) {
    val favorites = LocalFavorites.current
    val streamed = remember(channel) { streamChannel(channel) }
    var menu by remember { mutableStateOf(false) }
    val openMenu: (() -> Unit)? = if (favorites != null && streamed != null) ({ menu = true }) else null
    // While offline, a favorite without its own page only has its menu.
    val click = if (channel.foreign && !channel.live) openMenu ?: {} else onClick
    val ring = if (channel.live) {
        listOf(Vault.Live, Color(0xFFFFA24D), Vault.Live)
    } else {
        listOf(Vault.Accent, Vault.AccentBright, Vault.Accent)
    }
    Column(
        modifier = Modifier
            .width(80.dp)
            .springClick(pressedScale = 0.9f, onLongClick = openMenu, onLongClickLabel = "Favorite and recording", onClick = click)
            .semantics(mergeDescendants = true) {
                contentDescription = channel.displayName + when {
                    channel.live -> ", live"
                    channel.foreign -> ", favorite"
                    else -> ", ${formatVodCount(channel.vodCount)}"
                }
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
            if (favorites != null && streamed != null) {
                FavoriteSigns(favorites, streamed.login, Modifier.align(Alignment.TopEnd))
                FavoriteMenu(favorites, streamed, menu) { menu = false }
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

/** Round avatar with initials as a fallback. */
@Composable
internal fun AvatarCircle(channel: Channel, size: Dp, fontSize: Int) {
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
                },
            )
        }
    }
}

/** Carousel of started VODs with remaining time. */
@Composable
private fun ContinueRail(
    entries: List<Pair<Vod, Float>>,
    onVodClick: (Vod) -> Unit,
    padding: PaddingValues,
    watchedOf: (Vod) -> Boolean = { false },
    onMarkWatched: (Vod) -> Unit = {},
    onMarkUnwatched: (Vod) -> Unit = {},
) {
    val listState = rememberLazyListState()
    // If another VOD moves to the front, the list would otherwise keep holding the old card and the new one would lie outside to the left.
    val first = entries.firstOrNull()?.first?.let { "${it.channel}/${it.name}" }
    var shownFirst by rememberSaveable { mutableStateOf(first) }
    LaunchedEffect(first) {
        if (first != shownFirst) {
            shownFirst = first
            listState.scrollToItem(0)
        }
    }
    LazyRow(
        state = listState,
        contentPadding = padding,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(entries, key = { (vod, _) -> "continue-${vod.channel}-${vod.name}" }) { (vod, progress) ->
            var menuExpanded by remember { mutableStateOf(false) }
            val watched = remember(vod, watchedOf) { watchedOf(vod) }
            val actions = remember(watched, progress) {
                vodMenuActions(watched = watched, progress = progress, inContinueRail = true)
            }
            Box {
                Column(
                    modifier = Modifier
                        .width(232.dp)
                        .springClick(
                            onLongClick = { menuExpanded = true },
                            onLongClickLabel = "Open menu",
                            onClick = { onVodClick(vod) },
                        ),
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
                    )
                    val remainingSec = (vod.durationSec * (1f - progress)).toLong()
                    Text(
                        "${vod.channel} · ${formatDuration(remainingSec)} remaining",
                        color = Vault.Text2,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                VodMenu(
                    expanded = menuExpanded,
                    actions = actions,
                    onAction = { action ->
                        menuExpanded = false
                        when (action) {
                            VodMenuAction.MarkWatched -> onMarkWatched(vod)
                            VodMenuAction.MarkUnwatched,
                            VodMenuAction.RemoveFromContinue -> onMarkUnwatched(vod)
                        }
                    },
                    onDismiss = { menuExpanded = false },
                )
            }
        }
    }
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
        DurationChip(
            vod.durationSec,
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = durationInset, bottom = durationInset + if (progress != null) 4.dp else 0.dp),
        )
        val live = watchedLiveOf(vod)
        Column(Modifier.align(Alignment.BottomStart)) {
            if (live != null) WatchedLiveStrip(live.ranges)
            if (progress != null) ProgressStrip(progress)
        }
    }
}

@Composable
private fun DurationChip(durationSec: Long, modifier: Modifier = Modifier) {
    Text(
        formatDuration(durationSec),
        color = Color.White,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        style = TextStyle(fontFeatureSettings = "tnum"),
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color.Black.copy(alpha = 0.65f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
private fun ProgressStrip(progress: Float, modifier: Modifier = Modifier) {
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
    watched: Boolean = false,
    onMarkWatched: () -> Unit = {},
    onMarkUnwatched: () -> Unit = {},
) {
    var menuExpanded by remember(vod.channel, vod.name) { mutableStateOf(false) }
    val showProgress = !watched && progress != null
    val live = watchedLiveOf(vod)
    val actions = remember(watched, progress) {
        vodMenuActions(watched = watched, progress = progress, inContinueRail = false)
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .shadow(14.dp, RoundedCornerShape(22.dp), ambientColor = Vault.Accent, spotColor = Vault.Accent)
            .clip(RoundedCornerShape(22.dp))
            .background(Vault.ThumbBackground)
            .springClick(onLongClick = { menuExpanded = true }, onLongClickLabel = "Open menu", onClick = onClick)
            .semantics(mergeDescendants = true) { },
    ) {
        AsyncImage(
            model = vod.thumbUrl,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
        )
        if (watched) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)))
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
        if (watched) WatchedChip(Modifier.align(Alignment.TopStart).padding(12.dp))
        DurationChip(vod.durationSec, Modifier.align(Alignment.TopEnd).padding(12.dp))
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = 14.dp + (if (showProgress) 2.dp else 0.dp) + (if (live != null) 4.dp else 0.dp)),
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
            if (live != null) {
                Text(watchedLiveLabel(live.watchedSec), color = Vault.WatchedLive, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
        Column(Modifier.align(Alignment.BottomStart)) {
            if (live != null) WatchedLiveStrip(live.ranges)
            if (showProgress) ProgressStrip(progress)
        }
        VodMenu(
            expanded = menuExpanded,
            actions = actions,
            onAction = { action ->
                menuExpanded = false
                when (action) {
                    VodMenuAction.MarkWatched -> onMarkWatched()
                    VodMenuAction.MarkUnwatched,
                    VodMenuAction.RemoveFromContinue -> onMarkUnwatched()
                }
            },
            onDismiss = { menuExpanded = false },
        )
    }
}

/** Watched badge in the style of [DurationChip] with a check mark and readable text for TalkBack. */
@Composable
private fun WatchedChip(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color.Black.copy(alpha = 0.65f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(VaultIcons.Check, contentDescription = null, tint = Vault.Heading, modifier = Modifier.size(12.dp))
        Spacer(Modifier.width(4.dp))
        Text("Watched", color = Vault.Heading, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChannelPage(
    channel: Channel,
    state: VodListState,
    newestFirst: Boolean,
    refreshing: Boolean,
    onClose: () -> Unit,
    onRefresh: () -> Unit,
    onSort: (Boolean) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onWatchLive: (Channel) -> Unit,
    onVodClick: (Vod) -> Unit,
    progressOf: (Vod) -> Float?,
    watchedOf: (Vod) -> Boolean,
    onMarkWatched: (Vod) -> Unit,
    onMarkUnwatched: (Vod) -> Unit,
    layout: WindowLayout,
) {
    var query by rememberSaveable(channel.name) { mutableStateOf("") }
    var searchOpen by rememberSaveable(channel.name) { mutableStateOf(false) }
    // Only after tapping the search icon: if the field scrolls out of view and back in, the keyboard stays closed.
    var focusSearch by remember(channel.name) { mutableStateOf(false) }
    var status by rememberSaveable(channel.name) { mutableStateOf(VodStatus.All) }
    val shown = remember(state.vods, query, status, progressOf, watchedOf) {
        filterVods(state.vods, query, status, progressOf, watchedOf)
    }
    val filterActive = isVodFilterActive(query, status)
    val filteredEmpty = shown.isEmpty() && state.vods.isNotEmpty()
    val openSearch = {
        searchOpen = true
        focusSearch = true
    }
    val closeSearch = {
        query = ""
        searchOpen = false
        focusSearch = false
    }
    val resetFilter = {
        closeSearch()
        status = VodStatus.All
    }
    // “Back” closes search first, then the channel.
    BackHandler(enabled = searchOpen, onBack = closeSearch)

    InsetPullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize(),
    ) {
        // Also in low landscape: a single column would make a card taller than the screen.
        if (layout != WindowLayout.Narrow) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(300.dp),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp + LocalNavInset.current),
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
                fullLine {
                    ChannelFilterBar(
                        query = query,
                        onQueryChange = { query = it },
                        searchOpen = searchOpen,
                        onSearchOpen = openSearch,
                        onSearchClose = closeSearch,
                        focusSearch = focusSearch,
                        onSearchFocused = { focusSearch = false },
                        status = status,
                        onStatusChange = { status = it },
                        newestFirst = newestFirst,
                        onSort = onSort,
                    )
                }
                reloadError(state)?.let { text -> fullLine { ReloadErrorCard(text, onRetry = onRefresh) } }
                // No keys for VODs: names can repeat.
                gridItems(shown) { vod ->
                    val progress = remember(vod, progressOf) { progressOf(vod) }
                    val watched = remember(vod, watchedOf) { watchedOf(vod) }
                    VodHeroCard(
                        vod = vod,
                        progress = progress,
                        showChannel = false,
                        onClick = { onVodClick(vod) },
                        watched = watched,
                        onMarkWatched = { onMarkWatched(vod) },
                        onMarkUnwatched = { onMarkUnwatched(vod) },
                    )
                }
                fullLine {
                    ListFooter(
                        state = state,
                        emptyText = "No recordings",
                        onLoadMore = onLoadMore,
                        onRetry = onRetry,
                        filterActive = filterActive,
                        filteredEmpty = filteredEmpty,
                        onResetFilter = resetFilter,
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 32.dp + LocalNavInset.current),
            ) {
                item { ChannelHeader(channel = channel, onClose = onClose, onWatchLive = onWatchLive) }
                item {
                    ChannelFilterBar(
                        query = query,
                        onQueryChange = { query = it },
                        searchOpen = searchOpen,
                        onSearchOpen = openSearch,
                        onSearchClose = closeSearch,
                        focusSearch = focusSearch,
                        onSearchFocused = { focusSearch = false },
                        status = status,
                        onStatusChange = { status = it },
                        newestFirst = newestFirst,
                        onSort = onSort,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                    )
                }
                reloadError(state)?.let { text ->
                    item { ReloadErrorCard(text, onRetry = onRefresh, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
                }
                items(shown) { vod ->
                    val progress = remember(vod, progressOf) { progressOf(vod) }
                    val watched = remember(vod, watchedOf) { watchedOf(vod) }
                    VodHeroCard(
                        vod = vod,
                        progress = progress,
                        showChannel = false,
                        onClick = { onVodClick(vod) },
                        modifier = Modifier
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        watched = watched,
                        onMarkWatched = { onMarkWatched(vod) },
                        onMarkUnwatched = { onMarkUnwatched(vod) },
                    )
                }
                item {
                    ListFooter(
                        state = state,
                        emptyText = "No recordings",
                        onLoadMore = onLoadMore,
                        onRetry = onRetry,
                        filterActive = filterActive,
                        filteredEmpty = filteredEmpty,
                        onResetFilter = resetFilter,
                    )
                }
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
    // Banner extends under the status bar.
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(190.dp + statusBar)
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
            Box(
                modifier = Modifier
                    .statusBarsPadding()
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
        // Avatar extends halfway (50 dp of 100 dp) into the banner.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
            contentAlignment = Alignment.TopCenter,
        ) {
            // Full avatar size despite only 50 dp of space, otherwise the LIVE badge would slide into the middle of the image.
            Box(
                modifier = Modifier.offset(y = (-50).dp).requiredSize(100.dp),
                contentAlignment = Alignment.BottomCenter,
            ) {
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
            formatRecordingCount(channel.vodCount),
            color = Vault.AccentBright,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier.fillMaxWidth(),
        )
        val liveSec = LocalLiveWatch.current.channelSec(channel.name, channel.twitchLogin)
        if (liveSec > 0) {
            Text(
                watchedLiveLabel(liveSec),
                color = Vault.WatchedLive,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier.fillMaxWidth(),
            )
        }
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
    filterActive: Boolean = false,
    filteredEmpty: Boolean = false,
    onResetFilter: () -> Unit = {},
) {
    val showSearchProgress = filterActive && state.page in 1 until state.totalPages
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when {
            state.error != null && reloadError(state) == null -> {
                Text(state.error, color = Vault.Live, fontSize = 13.sp)
                TextButton(
                    onClick = onRetry,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text("Try again", color = Vault.AccentBright, fontSize = 13.sp)
                }
            }
            state.loading -> CircularProgressIndicator(
                modifier = Modifier.size(28.dp),
                strokeWidth = 3.dp,
                color = Vault.AccentBright,
            )
            state.vods.isEmpty() && state.error == null -> Text(emptyText, color = Vault.TextMuted, fontSize = 13.sp)
            filteredEmpty && !state.canLoadMore -> {
                Text("No matching recordings", color = Vault.TextMuted, fontSize = 13.sp)
                TextButton(
                    onClick = onResetFilter,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text("Reset filters", color = Vault.AccentBright, fontSize = 13.sp)
                }
            }
            state.error == null -> LaunchedEffect(state.page, state.vods.size) {
                if (state.canLoadMore) onLoadMore()
            }
        }
        if (showSearchProgress) {
            Text(
                "Browsing page ${state.page} of ${state.totalPages}",
                color = Vault.TextMuted,
                fontSize = 12.sp,
            )
        }
    }
}

/** Floating bar as a capsule over the content; [active] = null while a channel page is open. */
@Composable
private fun FloatingNav(
    active: LibraryTab?,
    tabs: List<LibraryTab>,
    onOpen: (LibraryTab) -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 12.dp, end = 12.dp, bottom = 10.dp, top = 4.dp),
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
            tabs.forEach { tab -> NavItem(tab.icon, tab.label, tab == active) { onOpen(tab) } }
        }
    }
}

@Composable
private fun RowScope.NavItem(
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
    Box(
        modifier = Modifier
            // At large display settings, the fields become narrower instead of running off-screen.
            .weight(1f, fill = false)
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

private const val TAG = "StreamVaultLibraryUi"

private val previewVod = Vod(
    channel = "testchannel",
    name = "2026-12-04-test-recording",
    title = "A long title that is cut off after two lines so the card stays calm",
    category = "Just Chatting",
    durationSec = 7_265L,
    recordedTs = 1_765_000_000L,
    sizeBytes = 1_200_000_000L,
    thumbUrl = "https://example.invalid/thumb.jpg",
    mediaUrl = "https://example.invalid/vod.mp4",
    chatUrl = "https://example.invalid/vod.chat",
)

private val previewChannel = Channel(
    name = "testchannel",
    displayName = "testchannel",
    avatarUrl = null,
    bannerUrl = "https://example.invalid/banner.jpg",
    live = true,
    vodCount = 12,
    latestTs = 1_765_000_000L,
)

@Preview(showBackground = true, widthDp = 360, heightDp = 800)
@Composable
private fun LibraryScreenPreview() {
    StreamVaultTheme {
        LibraryScreen(
            library = LibraryUiState(
                recent = VodListState(
                    vods = listOf(previewVod, previewVod.copy(name = "2026-12-03-test-recording")),
                    page = 1,
                    totalPages = 1,
                ),
                channels = listOf(previewChannel, previewChannel.copy(name = "example", displayName = "example", live = false)),
            ),
            onLogout = {},
            onRefresh = {},
            onLoadMoreRecent = {},
            onOpenChannel = {},
            onCloseChannel = {},
            onLoadMoreChannelVods = {},
            onReloadChannel = {},
            onOpenLive = {},
            onPlayVod = { _, _ -> },
            onThemeChange = {},
            progressOf = { 0.42f },
        )
    }
}

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun VodHeroCardPreview() {
    StreamVaultTheme {
        VodHeroCard(
            vod = previewVod,
            progress = 0.42f,
            showChannel = true,
            onClick = {},
            modifier = Modifier.padding(12.dp),
        )
    }
}

/** Lets an element extend by [amount] per side beyond the grid edge (edge-to-edge banners in the grid). */
private fun Modifier.bleed(amount: Dp): Modifier = layout { measurable, constraints ->
    val extra = amount.roundToPx()
    val width = constraints.maxWidth + 2 * extra
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra, 0) }
}

/**
 * Pull-to-refresh over the whole area; the circle appears below the
 * status bar instead of behind it (the content runs to the top edge).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InsetPullToRefreshBox(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val state = rememberPullToRefreshState()
    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = modifier,
        state = state,
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = state,
                isRefreshing = isRefreshing,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding(),
            )
        },
        content = content,
    )
}

/** First character capitalized; an emoji is made of two `Char` and would stay a placeholder box with `take(1)`. */
internal fun initialOf(name: String): String =
    if (name.isEmpty()) "" else String(Character.toChars(name.codePointAt(0))).uppercase()
