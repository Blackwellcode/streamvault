@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import io.github.blackwellcode.streamvault.TWITCH_LANGUAGES
import io.github.blackwellcode.streamvault.TwitchBrowserModel
import io.github.blackwellcode.streamvault.TwitchFavorites
import io.github.blackwellcode.streamvault.TwitchFavoritesState
import io.github.blackwellcode.streamvault.TwitchList
import io.github.blackwellcode.streamvault.TwitchTab
import io.github.blackwellcode.streamvault.TwitchUiState
import io.github.blackwellcode.streamvault.data.TwitchCategory
import io.github.blackwellcode.streamvault.data.TwitchChannel
import io.github.blackwellcode.streamvault.data.TwitchError
import io.github.blackwellcode.streamvault.data.TwitchStream
import io.github.blackwellcode.streamvault.platform.Log
import io.github.blackwellcode.streamvault.twitchErrorText

/**
 * Twitch channel browser: tabs Live/Categories/Favorites, category view and search.
 * The star of a card opens the menu "favorite only, notify, record".
 * Running channels open the live player via [onOpen]; offline channels are only displayed.
 */
@Composable
fun TwitchBrowseScreen(
    model: TwitchBrowserModel,
    favorites: TwitchFavorites,
    onOpen: (TwitchChannel) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by model.state.collectAsState()
    val favoriteState by favorites.state.collectAsState()
    // Channel whose recording is to be confirmed, and the wanted state.
    var confirmRecord by remember { mutableStateOf<Pair<TwitchChannel, Boolean>?>(null) }
    // Also on every return to the tab: loads what is missing or too old.
    LaunchedEffect(model) {
        model.open()
        favorites.refresh()
    }

    // One grid state per view so that every list keeps its own position.
    val liveGrid = rememberLazyGridState()
    val categoriesGrid = rememberLazyGridState()
    val pinnedGrid = rememberLazyGridState()
    val searchGrid = rememberLazyGridState()
    val categoryGrid = key(state.category?.id) { rememberLazyGridState() }

    val inCategory = state.category != null
    val searchView = state.searchOpen && !inCategory
    val categoriesView = !inCategory && !searchView && state.tab == TwitchTab.Categories
    val grid = when {
        inCategory -> categoryGrid
        searchView -> searchGrid
        else -> when (state.tab) {
            TwitchTab.Live -> liveGrid
            TwitchTab.Categories -> categoriesGrid
            TwitchTab.Pinned -> pinnedGrid
        }
    }
    val pagedList: TwitchList<*>? = when {
        inCategory -> state.categoryStreams
        searchView -> null
        else -> when (state.tab) {
            TwitchTab.Live -> state.streams
            TwitchTab.Categories -> state.categories
            TwitchTab.Pinned -> null
        }
    }
    val appending = rememberLoadMore(grid, pagedList, model::loadMore)
    val refreshing = !appending && when {
        searchView -> state.searching
        pagedList != null -> pagedList.loading && pagedList.items.isNotEmpty()
        else -> state.pins.loading && state.pins.items.isNotEmpty()
    }

    // Start from the top after a language change, but not when returning to the tab.
    var shownLanguage by rememberSaveable { mutableStateOf(state.language) }
    LaunchedEffect(state.language) {
        if (shownLanguage == state.language) return@LaunchedEffect
        shownLanguage = state.language
        liveGrid.scrollToItem(0)
        categoryGrid.scrollToItem(0)
    }
    LaunchedEffect(state.notice) {
        if (state.notice == null) return@LaunchedEffect
        delay(NOTICE_MS)
        model.noticeShown()
    }
    LaunchedEffect(favoriteState.message) {
        if (favoriteState.message == null) return@LaunchedEffect
        delay(NOTICE_MS)
        favorites.messageShown()
    }
    val bucket = rememberPreviewBucket()
    val focus = LocalFocusManager.current
    val pageFocus = remember { FocusRequester() }
    var pageFocused by remember { mutableStateOf(false) }
    var pageHasFocus by remember { mutableStateOf(false) }
    val windowFocused = LocalWindowFocused.current
    // The selected element disappears with the view; without focus, Esc, F5 and arrow keys would no longer arrive.
    LaunchedEffect(inCategory, searchView, windowFocused) {
        if (windowFocused && !searchView && !pageHasFocus) pageFocus.requestFocus()
    }

    Column(
        modifier.fillMaxSize()
            .focusRequester(pageFocus)
            .onFocusChanged { pageFocused = it.isFocused; pageHasFocus = it.hasFocus }
            .onKeyEvent { event ->
                val direction = arrowDirection(event) ?: return@onKeyEvent false
                focus.moveFocus(if (pageFocused) FocusDirection.Enter else direction)
            }
            .focusable(),
    ) {
        Column(Modifier.padding(horizontal = PagePadding), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TwitchHeader(
                title = state.category?.name ?: if (searchView) "Twitch search" else "Twitch",
                refreshing = refreshing,
                onBack = if (inCategory || searchView) model::back else null,
                onSearch = if (inCategory || searchView) null else ({ model.openSearch() }),
                onRefresh = model::refresh,
            )
            state.notice?.let { NoticeCard(twitchErrorText(it)) { model.noticeShown() } }
            favoriteState.message?.let { NoticeCard(it.text, ok = it.ok) { favorites.messageShown() } }
            when {
                searchView -> TwitchSearchField(state.query, model::setQuery)
                inCategory -> LanguageChip(state.language, model::setLanguage)
                else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TwitchTab.entries.forEach { tab ->
                        Chip(tabLabel(tab), selected = tab == state.tab, role = Role.Tab) { model.selectTab(tab) }
                    }
                    if (state.tab == TwitchTab.Live) LanguageChip(state.language, model::setLanguage)
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val pinned = state.pinned
            val cards = ChannelCards(pinned, favoriteState, bucket, onOpen, favoriteActions = { channel ->
                favoriteActions(channel, channel.login in pinned, favoriteState, favorites) { on -> confirmRecord = channel to on }
            })
            LazyVerticalGrid(
                columns = GridCells.Adaptive(if (categoriesView) 140.dp else 280.dp),
                state = grid,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = PagePadding, end = PagePadding, top = 14.dp,
                    bottom = if (rememberPhoneLayout()) FloatingNavInset else 16.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                when {
                    searchView -> searchItems(state, cards, model::openCategory, model::retry)
                    inCategory -> streamItems(state.categoryStreams, cards, model::retry, appending)
                    else -> when (state.tab) {
                        TwitchTab.Live -> streamItems(state.streams, cards, model::retry, appending)
                        TwitchTab.Categories -> categoryItems(state.categories, model::openCategory, model::retry, appending)
                        TwitchTab.Pinned -> pinnedItems(state.pins, cards, model::retry)
                    }
                }
            }
            VerticalScrollbarFor(grid, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }
    confirmRecord?.let { (channel, on) ->
        RecordConfirmation(channel, on, onClose = { confirmRecord = null }) { favorites.setRecord(channel, on) }
    }
}

/** Loads the next page as soon as the end comes into view; true while it is on its way. */
@Composable
private fun rememberLoadMore(grid: LazyGridState, list: TwitchList<*>?, onLoadMore: () -> Unit): Boolean {
    var appending by remember(grid) { mutableStateOf(false) }
    val loading = list?.loading == true
    LaunchedEffect(grid, loading) { if (!loading) appending = false }
    LaunchedEffect(grid, list?.cursor, list?.items?.size, list?.error, loading) {
        if (list?.cursor == null || list.error != null || loading) return@LaunchedEffect
        snapshotFlow {
            val info = grid.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            info.totalItemsCount > 0 && last >= info.totalItemsCount - LOAD_AHEAD
        }.distinctUntilChanged().collect { nearEnd ->
            if (nearEnd) {
                appending = true
                onLoadMore()
            }
        }
    }
    return appending && loading
}

/** Counter that jumps every 5 minutes and so reloads the preview images. */
@Composable
private fun rememberPreviewBucket(): Long {
    var bucket by remember { mutableLongStateOf(System.currentTimeMillis() / PREVIEW_MS) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(PREVIEW_MS - System.currentTimeMillis() % PREVIEW_MS)
            bucket = System.currentTimeMillis() / PREVIEW_MS
        }
    }
    return bucket
}

/** Arrow key without a modifier as direction for the keyboard focus. */
private fun arrowDirection(event: KeyEvent): FocusDirection? {
    if (event.type != KeyEventType.KeyDown || event.isAltPressed || event.isCtrlPressed || event.isShiftPressed) return null
    return when (event.key) {
        Key.DirectionUp -> FocusDirection.Up
        Key.DirectionDown -> FocusDirection.Down
        Key.DirectionLeft -> FocusDirection.Left
        Key.DirectionRight -> FocusDirection.Right
        else -> null
    }
}

// ---- Header ---------------------------------------------------------------------------------

@Composable
private fun TwitchHeader(
    title: String,
    refreshing: Boolean,
    onBack: (() -> Unit)?,
    onSearch: (() -> Unit)?,
    onRefresh: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        onBack?.let { back ->
            HoverHint("Back", Modifier.padding(top = 12.dp)) { IconAction(VaultIcons.ArrowLeft, "Back", back, tint = Vault.Text) }
            Spacer(Modifier.width(4.dp))
        }
        Box(Modifier.weight(1f)) {
            PageHeader(title = title, onRefresh = onRefresh, actions = {
                if (refreshing) CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Vault.AccentBright)
                onSearch?.let { search ->
                    HoverHint("Search (Ctrl+F)") { IconAction(VaultIcons.Search, "Search on Twitch", search, tint = Vault.AccentBright) }
                }
            })
        }
    }
}

@Composable
private fun TwitchSearchField(query: String, onQuery: (String) -> Unit) {
    val requester = remember { FocusRequester() }
    val focus = LocalFocusManager.current
    LaunchedEffect(Unit) { requester.requestFocus() }
    SearchField(
        query, onQuery, "Search channel or category",
        Modifier.focusRequester(requester).onPreviewKeyEvent { event ->
            // From the field straight into the results.
            arrowDirection(event) == FocusDirection.Down && focus.moveFocus(FocusDirection.Down)
        },
    )
}

private fun tabLabel(tab: TwitchTab): String = when (tab) {
    TwitchTab.Live -> "Live"
    TwitchTab.Categories -> "Categories"
    TwitchTab.Pinned -> "Favorites"
}

@Composable
private fun Chip(text: String, selected: Boolean, role: Role = Role.Button, onClick: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Box(
        Modifier.height(40.dp).clip(shape)
            .background(if (selected) Vault.Accent else Vault.SurfaceElevated)
            .border(1.dp, if (selected) Color.Transparent else Vault.Border, shape)
            .springClick(role = role, shape = shape, onClick = onClick)
            .semantics { if (role == Role.Tab) this.selected = selected }
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (selected) Color.White else Vault.Text2, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun LanguageChip(language: String, onLanguage: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Chip("Language: ${TWITCH_LANGUAGES.firstOrNull { it.first == language }?.second ?: "All"}", selected = false) { expanded = true }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }, containerColor = Vault.SurfaceElevated) {
            TWITCH_LANGUAGES.forEach { (code, label) ->
                DropdownMenuItem(
                    text = { Text(label, color = if (code == language) Vault.AccentBright else Vault.Text, fontSize = 14.sp) },
                    onClick = {
                        expanded = false
                        if (code != language) onLanguage(code)
                    },
                )
            }
        }
    }
}

@Composable
private fun NoticeCard(text: String, ok: Boolean = false, onClose: () -> Unit) {
    val color = if (ok) Vault.Text else Vault.Error
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
            .background(if (ok) Vault.SurfaceElevated else Vault.Live.copy(alpha = 0.14f))
            .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = color, fontSize = 13.sp, modifier = Modifier.weight(1f))
        IconAction(VaultIcons.CloseLine, "Dismiss notice", onClose, tint = color)
    }
}

// ---- Grid content -------------------------------------------------------------------------

/** What every channel card needs. */
private class ChannelCards(
    val pinned: Set<String>,
    val favorites: TwitchFavoritesState,
    val bucket: Long,
    val onOpen: (TwitchChannel) -> Unit,
    val favoriteActions: (TwitchChannel) -> List<FavoriteAction>,
)

private fun LazyGridScope.fullLine(content: @Composable () -> Unit) {
    item(span = { GridItemSpan(maxLineSpan) }) { content() }
}

/** Display of an empty list: error, spinner or message. */
private fun LazyGridScope.emptyList(list: TwitchList<*>, onRetry: () -> Unit, message: @Composable () -> Unit) = fullLine {
    val error = list.error
    when {
        error != null -> ErrorState(error, onRetry)
        list.loading || !list.loaded -> Spinner()
        else -> message()
    }
}

private fun LazyGridScope.streamItems(list: TwitchList<TwitchStream>, cards: ChannelCards, onRetry: () -> Unit, appending: Boolean) {
    if (list.items.isEmpty()) {
        emptyList(list, onRetry) { EmptyState(VaultIcons.Live, "Nothing is live here right now", "Choose another language or category.") }
        return
    }
    channelItems(list.items.map { it.asChannel() }, cards)
    footer(appending, list.error, onRetry)
}

private fun LazyGridScope.categoryItems(
    list: TwitchList<TwitchCategory>, onOpen: (TwitchCategory) -> Unit, onRetry: () -> Unit, appending: Boolean,
) {
    if (list.items.isEmpty()) {
        emptyList(list, onRetry) { EmptyState(VaultIcons.Live, "No categories found", "Try again later.") }
        return
    }
    items(list.items, key = { "c-${it.id}" }) { CategoryCard(it) { onOpen(it) } }
    footer(appending, list.error, onRetry)
}

private fun LazyGridScope.pinnedItems(list: TwitchList<TwitchChannel>, cards: ChannelCards, onRetry: () -> Unit) {
    if (list.items.isEmpty()) {
        emptyList(list, onRetry) { EmptyState(VaultIcons.Star, "No favorites yet", "Click the star on a channel.") }
        return
    }
    channelItems(list.items, cards)
    footer(false, list.error, onRetry)
}

private fun LazyGridScope.searchItems(
    state: TwitchUiState, cards: ChannelCards, onCategory: (TwitchCategory) -> Unit, onRetry: () -> Unit,
) {
    val channels = state.search?.channels.orEmpty()
    val categories = state.search?.categories.orEmpty()
    val error = state.searchError
    when {
        state.query.trim().length < 2 -> fullLine { EmptyState(VaultIcons.Search, "Search on Twitch", "Enter at least two characters.") }
        channels.isEmpty() && categories.isEmpty() -> fullLine {
            when {
                error != null -> ErrorState(error, onRetry)
                state.searching -> Spinner()
                else -> EmptyState(VaultIcons.Search, "Nothing found", "Check the spelling.")
            }
        }
        else -> {
            if (channels.isNotEmpty()) {
                fullLine { SectionHeading("Channels") }
                channelItems(channels, cards)
            }
            if (categories.isNotEmpty()) {
                fullLine { SectionHeading("Categories") }
                items(categories, key = { "c-${it.id}" }) { CategoryRow(it) { onCategory(it) } }
            }
            footer(false, error, onRetry)
        }
    }
}

/** Running channels as cards, below them the others as plain rows. */
private fun LazyGridScope.channelItems(channels: List<TwitchChannel>, cards: ChannelCards) {
    // Duplicate list keys would crash the UI.
    val (live, offline) = channels.distinctBy { it.login }.partition { it.live }
    items(live, key = { "s-${it.login}" }) { StreamCard(it, cards) }
    if (offline.isEmpty()) return
    // If Twitch did not answer, nobody is claimed to be offline.
    if (live.isNotEmpty()) fullLine { SectionHeading(if (offline.all { it.statusKnown }) "Not live" else "Status unknown") }
    items(offline, key = { "s-${it.login}" }) { OfflineRow(it, cards) }
}

private fun LazyGridScope.footer(loading: Boolean, error: TwitchError?, onRetry: () -> Unit) {
    if (loading) fullLine { Spinner(16.dp) }
    if (error != null) fullLine { ReloadErrorCard(twitchErrorText(error), onRetry) }
}

// ---- Cards ----------------------------------------------------------------------------------

private val CardShape = RoundedCornerShape(24.dp)
private val CardTextStyle = TextStyle(shadow = Shadow(color = Color.Black.copy(alpha = 0.9f), offset = Offset(0f, 2f), blurRadius = 10f))

@Composable
private fun ChannelMenu(channel: TwitchChannel, cards: ChannelCards, content: @Composable () -> Unit) {
    ContextMenuArea(
        items = {
            buildList {
                if (channel.live) add(ContextMenuItem("Watch") { cards.onOpen(channel) })
                cards.favoriteActions(channel).filter { it.enabled }.forEach { add(ContextMenuItem(it.label, it.onClick)) }
            }
        },
        content = content,
    )
}

/** Stream card like the stage card on the Live tab, plus the favorite star at the top right. */
@Composable
private fun StreamCard(channel: TwitchChannel, cards: ChannelCards) = ChannelMenu(channel, cards) {
    val hoverSource = remember { MutableInteractionSource() }
    val hovered by hoverSource.collectIsHoveredAsState()
    var focused by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().aspectRatio(16f / 10f).hoverable(hoverSource)) {
        Box(
            Modifier.fillMaxSize()
                .clip(CardShape)
                .background(Brush.linearGradient(listOf(Vault.BannerFallbackStart, Vault.BannerFallbackEnd)))
                .onFocusChanged { focused = it.isFocused }
                .springClick(onClickLabel = "Watch live", onClick = { cards.onOpen(channel) })
                .semantics(mergeDescendants = true) {
                    contentDescription = buildString {
                        append(channel.displayName).append(", live")
                        if (channel.gameName.isNotBlank()) append(", ").append(channel.gameName)
                        channel.viewers?.let { append(", ").append(formatViewers(it)) }
                        if (channel.title.isNotBlank()) append(", ").append(channel.title)
                    }
                },
        ) {
            NetImage(previewUrl(channel, cards.bucket), Modifier.fillMaxSize())
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.45f),
                        0.25f to Color.Transparent,
                        0.45f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.92f),
                    ),
                ),
            )
            Row(Modifier.align(Alignment.TopStart).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                LiveChip()
                channel.viewers?.let { viewers ->
                    Spacer(Modifier.width(8.dp))
                    Row(
                        Modifier.clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.55f))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(VaultIcons.Eye, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(formatCount(viewers), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (hovered) Box(
                Modifier.align(Alignment.Center).offset(y = (-18).dp).size(54.dp).clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.35f)).border(1.5.dp, Color.White.copy(alpha = 0.55f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(VaultIcons.Play, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
            }
            Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(14.dp)) {
                CardText(channel.displayName, Color.White, 17, FontWeight.ExtraBold)
                if (channel.gameName.isNotBlank()) CardText(channel.gameName, Vault.AccentBright, 12, FontWeight.Bold)
                if (channel.title.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    CardText(channel.title, Color.White.copy(alpha = 0.92f), 13, FontWeight.Normal, maxLines = 2)
                }
            }
            // Visible keyboard focus: the shimmer alone gets lost on bright images.
            if (focused) Box(Modifier.fillMaxSize().border(3.dp, Vault.AccentBright, CardShape))
        }
        CardFavorite(channel, cards, Modifier.align(Alignment.TopEnd).padding(6.dp))
    }
}

@Composable
private fun CardText(text: String, color: Color, size: Int, weight: FontWeight, maxLines: Int = 1) = Text(
    text, color = color, fontSize = size.sp, lineHeight = (size + 4).sp, fontWeight = weight,
    maxLines = maxLines, overflow = TextOverflow.Ellipsis, style = CardTextStyle,
)

@Composable
private fun CardFavorite(channel: TwitchChannel, cards: ChannelCards, modifier: Modifier = Modifier) =
    FavoriteButton(channel, channel.login in cards.pinned, cards.favorites, { cards.favoriteActions(channel) }, modifier)

/** Channel that is not running: display only, just the star can be used. */
@Composable
private fun OfflineRow(channel: TwitchChannel, cards: ChannelCards) = ChannelMenu(channel, cards) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Vault.SurfaceElevated)
            .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(Vault.ThumbBackground), contentAlignment = Alignment.Center) {
            Text(initialOf(channel.displayName), color = Vault.Text2, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            channel.avatarUrl?.takeIf { it.isNotBlank() }?.let { NetImage(it, Modifier.fillMaxSize()) }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(channel.displayName, color = Vault.Text2, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (channel.statusKnown) "offline" else "Status unknown", color = Vault.TextMuted, fontSize = 12.sp)
        }
        CardFavorite(channel, cards)
    }
}

@Composable
private fun CategoryCard(category: TwitchCategory, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    var focused by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clip(shape).onFocusChanged { focused = it.isFocused }
            .springClick(onClickLabel = "Open category", onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = category.name },
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(3f / 4f).clip(shape).background(Vault.ThumbBackground)) {
            categoryImageUrl(category.boxArtUrl)?.let { NetImage(it, Modifier.fillMaxSize()) }
            if (focused) Box(Modifier.fillMaxSize().border(3.dp, Vault.AccentBright, shape))
        }
        Text(category.name, color = Vault.Text, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp))
    }
}

/** Category result of the search with a small image. */
@Composable
private fun CategoryRow(category: TwitchCategory, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Vault.SurfaceElevated)
            .springClick(onClickLabel = "Open category", onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = category.name }
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(width = 36.dp, height = 48.dp).clip(RoundedCornerShape(8.dp)).background(Vault.ThumbBackground)) {
            categoryImageUrl(category.boxArtUrl)?.let { NetImage(it, Modifier.fillMaxSize()) }
        }
        Spacer(Modifier.width(12.dp))
        Text(category.name, color = Vault.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** Image from the network; if it cannot be loaded, the background stays. */
@Composable
private fun NetImage(url: String, modifier: Modifier) {
    var failed by remember(url) { mutableStateOf(false) }
    if (failed) return
    AsyncImage(
        model = url, contentDescription = null, modifier = modifier, contentScale = ContentScale.Crop,
        onError = {
            failed = true
            Log.e(TAG, "Image could not be loaded: $url", it.result.throwable)
        },
    )
}

// ---- States ---------------------------------------------------------------------------------

@Composable
private fun SectionHeading(title: String) = Text(
    title, color = Vault.Heading, fontSize = 18.sp, fontWeight = FontWeight.Bold,
    modifier = Modifier.padding(top = 4.dp).semantics { heading() },
)

@Composable
private fun Spinner(vertical: Dp = 48.dp) = Box(Modifier.fillMaxWidth().padding(vertical = vertical), contentAlignment = Alignment.Center) {
    CircularProgressIndicator(color = Vault.AccentBright)
}

@Composable
private fun ErrorState(error: TwitchError, onRetry: () -> Unit) = Column(
    Modifier.fillMaxWidth().padding(vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally,
) {
    Text(twitchErrorText(error), color = Vault.Error, fontSize = 14.sp)
    // A new attempt does not change that.
    if (error != TwitchError.NotConfigured && error != TwitchError.Forbidden) {
        TextButton(onClick = onRetry) { Text("Try again", color = Vault.AccentBright) }
    }
}

// ---- Helpers --------------------------------------------------------------------------------

private fun TwitchStream.asChannel() = TwitchChannel(
    login = login, displayName = displayName, live = true, title = title,
    gameName = gameName, viewers = viewers, thumbnailUrl = thumbnailUrl,
)

/** Preview image with cache busting; if the address is missing, the public Twitch preview applies. */
internal fun previewUrl(channel: TwitchChannel, bucket: Long): String {
    val raw = channel.thumbnailUrl?.takeIf { it.isNotBlank() }
        ?: "https://static-cdn.jtvnw.net/previews-ttv/live_user_${channel.login}-640x360.jpg"
    val sized = raw.replace("{width}", "640").replace("{height}", "360")
    return if ('?' in sized) "$sized&b=$bucket" else "$sized?b=$bucket"
}

/** Twitch delivers category images as a template with placeholders for width and height. */
internal fun categoryImageUrl(url: String?): String? =
    url?.takeIf { it.isNotBlank() }?.replace("{width}", "330")?.replace("{height}", "440")

private const val TAG = "StreamVaultTwitchUi"
private const val PREVIEW_MS = 300_000L

/** The next page is fetched this many entries before the end. */
private const val LOAD_AHEAD = 8
