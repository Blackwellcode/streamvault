package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import io.github.blackwellcode.streamvault.TWITCH_LANGUAGES
import io.github.blackwellcode.streamvault.TwitchBrowserModel
import io.github.blackwellcode.streamvault.TwitchList
import io.github.blackwellcode.streamvault.TwitchTab
import io.github.blackwellcode.streamvault.TwitchUiState
import io.github.blackwellcode.streamvault.data.TwitchApi
import io.github.blackwellcode.streamvault.data.TwitchCategory
import io.github.blackwellcode.streamvault.data.TwitchChannel
import io.github.blackwellcode.streamvault.data.TwitchError
import io.github.blackwellcode.streamvault.data.TwitchPage
import io.github.blackwellcode.streamvault.data.TwitchResult
import io.github.blackwellcode.streamvault.data.TwitchSearch
import io.github.blackwellcode.streamvault.data.TwitchStream
import io.github.blackwellcode.streamvault.twitchErrorText

/**
 * UI of the Twitch channel browser: Live/Categories/Favorites tabs, category view and search.
 * Opens a channel via [onOpen]; navigation itself is handled by the caller.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TwitchBrowserScreen(
    model: TwitchBrowserModel,
    onOpen: (TwitchChannel) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by model.state.collectAsState()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    // Close when tapping a result, otherwise the keyboard lies over the player.
    val closeKeyboard = {
        keyboardController?.hide()
        focusManager.clearFocus()
    }

    // One grid state per view so each list keeps its own position.
    val liveGrid = rememberLazyGridState()
    val categoriesGrid = rememberLazyGridState()
    val pinnedGrid = rememberLazyGridState()
    val searchGrid = rememberLazyGridState()
    // Fresh for each opened category so it starts at the top and the live list keeps its place.
    val categoryGrid = key(state.category?.id) { rememberLazyGridState() }

    val inCategory = state.category != null
    val searchView = state.searchOpen && !inCategory
    val grid: LazyGridState = when {
        inCategory -> categoryGrid
        searchView -> searchGrid
        state.tab == TwitchTab.Categories -> categoriesGrid
        state.tab == TwitchTab.Pinned -> pinnedGrid
        else -> liveGrid
    }

    // Key figures of the currently visible list for loading more and pull-to-refresh.
    val hasEntries: Boolean
    val activeLoading: Boolean
    val activeCursor: String?
    val activeError: TwitchError?
    val activeSize: Int
    when {
        inCategory -> {
            val list = state.categoryStreams
            hasEntries = list.items.isNotEmpty()
            activeLoading = list.loading
            activeCursor = list.cursor
            activeError = list.error
            activeSize = list.items.size
        }
        searchView -> {
            val search = state.search
            hasEntries = search != null && (search.channels.isNotEmpty() || search.categories.isNotEmpty())
            activeLoading = state.searching
            activeCursor = null
            activeError = state.searchError
            activeSize = (search?.channels?.size ?: 0) + (search?.categories?.size ?: 0)
        }
        state.tab == TwitchTab.Categories -> {
            val list = state.categories
            hasEntries = list.items.isNotEmpty()
            activeLoading = list.loading
            activeCursor = list.cursor
            activeError = list.error
            activeSize = list.items.size
        }
        state.tab == TwitchTab.Pinned -> {
            val list = state.pins
            hasEntries = list.items.isNotEmpty()
            activeLoading = list.loading
            activeCursor = null
            activeError = list.error
            activeSize = list.items.size
        }
        else -> {
            val list = state.streams
            hasEntries = list.items.isNotEmpty()
            activeLoading = list.loading
            activeCursor = list.cursor
            activeError = list.error
            activeSize = list.items.size
        }
    }

    // Loading more is marked locally so the pull circle at the top does not also appear when appending.
    var loadingMore by remember { mutableStateOf(false) }
    LaunchedEffect(activeLoading) {
        if (!activeLoading) loadingMore = false
    }

    val pagesLoadable = !searchView && !(state.tab == TwitchTab.Pinned && !inCategory)
    LaunchedEffect(grid, activeCursor, activeSize, activeError, activeLoading) {
        if (activeCursor == null || activeError != null || !pagesLoadable) return@LaunchedEffect
        snapshotFlow {
            val info = grid.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            info.totalItemsCount > 0 && last >= info.totalItemsCount - 6
        }
            .distinctUntilChanged()
            .collect { nearEnd ->
                if (nearEnd && !activeLoading) {
                    loadingMore = true
                    model.loadMore()
                }
            }
    }

    // Start again from the top after a language change.
    LaunchedEffect(state.language) {
        liveGrid.scrollToItem(0)
        categoryGrid.scrollToItem(0)
    }

    // The keyboard is fetched only once per opening of search.
    var keyboardRequested by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.searchOpen) {
        if (!state.searchOpen) keyboardRequested = false
    }

    if (state.notice != null) {
        LaunchedEffect(state.notice) {
            delay(5_000)
            model.noticeShown()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        TwitchHeader(
            title = state.category?.name ?: "Twitch",
            searchOpen = searchView,
            query = state.query,
            focusSearch = !keyboardRequested,
            onSearchFocused = { keyboardRequested = true },
            // The main page of the tab has nothing to go back to.
            onBack = if (state.searchOpen || state.category != null) model::back else null,
            onOpenSearch = model::openSearch,
            onQueryChange = model::setQuery,
            onCloseSearch = model::closeSearch,
        )

        state.notice?.let { notice ->
            NoticeCard(
                text = twitchErrorText(notice),
                onClose = model::noticeShown,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 6.dp),
            )
        }

        when {
            searchView -> Unit
            inCategory -> LanguageChipRow(language = state.language, onLanguage = model::setLanguage)
            else -> TabChipsRow(
                tab = state.tab,
                language = state.language,
                onTab = model::selectTab,
                onLanguage = model::setLanguage,
            )
        }

        InsetPullToRefreshBox(
            isRefreshing = activeLoading && hasEntries && !loadingMore,
            onRefresh = model::refresh,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            LazyVerticalGrid(
                columns = if (!inCategory && !searchView && state.tab == TwitchTab.Categories) {
                    GridCells.Adaptive(110.dp)
                } else {
                    GridCells.Adaptive(300.dp)
                },
                state = grid,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 8.dp,
                    bottom = 32.dp + LocalNavInset.current,
                ),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                when {
                    searchView -> searchItems(
                        state = state,
                        onOpen = { channel ->
                            closeKeyboard()
                            onOpen(channel)
                        },
                        onCategory = { category ->
                            closeKeyboard()
                            model.openCategory(category)
                        },
                        onRetry = model::retry,
                    )
                    inCategory -> streamItems(
                        list = state.categoryStreams,
                        pinned = state.pinned,
                        onOpen = onOpen,
                        onRetry = model::retry,
                        appendLoading = loadingMore && state.categoryStreams.loading,
                    )
                    state.tab == TwitchTab.Categories -> categoryItems(
                        list = state.categories,
                        onOpen = model::openCategory,
                        onRetry = model::retry,
                        appendLoading = loadingMore && state.categories.loading,
                    )
                    state.tab == TwitchTab.Pinned -> pinnedItems(
                        list = state.pins,
                        pinned = state.pinned,
                        onOpen = onOpen,
                        onRetry = model::retry,
                    )
                    else -> streamItems(
                        list = state.streams,
                        pinned = state.pinned,
                        onOpen = onOpen,
                        onRetry = model::retry,
                        appendLoading = loadingMore && state.streams.loading,
                    )
                }
            }
        }
    }
}

// ---- Header and tabs -----------------------------------------------------------------------

@Composable
private fun TwitchHeader(
    title: String,
    searchOpen: Boolean,
    query: String,
    focusSearch: Boolean,
    onSearchFocused: () -> Unit,
    onBack: (() -> Unit)?,
    onOpenSearch: () -> Unit,
    onQueryChange: (String) -> Unit,
    onCloseSearch: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = if (onBack != null) 8.dp else 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = VaultIcons.ArrowLeft,
                contentDescription = "Back",
                tint = Vault.Text,
                modifier = Modifier.size(22.dp),
            )
        }
        if (searchOpen) {
            TwitchSearchField(
                query = query,
                focusSearch = focusSearch,
                onSearchFocused = onSearchFocused,
                onQueryChange = onQueryChange,
                onClose = onCloseSearch,
                modifier = Modifier.weight(1f).padding(end = 8.dp),
            )
        } else {
            Text(
                text = title,
                color = Vault.Heading,
                fontSize = 24.sp,
                fontWeight = FontWeight.Black,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 4.dp)
                    .semantics { heading() },
            )
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onOpenSearch),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = VaultIcons.Search,
                    contentDescription = "Search on Twitch",
                    tint = Vault.Text2,
                    modifier = Modifier.size(21.dp),
                )
            }
        }
    }
}

/** Search field in the header; same design as in ChannelFilterBar. */
@Composable
private fun TwitchSearchField(
    query: String,
    focusSearch: Boolean,
    onSearchFocused: () -> Unit,
    onQueryChange: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pillShape = RoundedCornerShape(24.dp)
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(focusSearch) {
        if (focusSearch) {
            focusRequester.requestFocus()
            onSearchFocused()
        }
    }

    Row(
        modifier = modifier
            .height(48.dp)
            .clip(pillShape)
            .background(Vault.SurfaceElevated)
            .border(1.dp, Vault.Border, pillShape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            textStyle = TextStyle(color = Vault.Text, fontSize = 14.sp),
            cursorBrush = SolidColor(Vault.AccentBright),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(
                onSearch = {
                    keyboardController?.hide()
                    focusManager.clearFocus()
                },
            ),
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .focusRequester(focusRequester),
            decorationBox = { field ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 14.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = VaultIcons.Search,
                        contentDescription = null,
                        tint = Vault.Text2,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (query.isEmpty()) {
                            Text(
                                text = "Search channel or category",
                                color = Vault.TextMuted,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        field()
                    }
                }
            },
        )
        Box(
            modifier = Modifier
                .size(48.dp)
                .clickable(role = Role.Button) {
                    keyboardController?.hide()
                    focusManager.clearFocus()
                    onClose()
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = VaultIcons.CloseLine,
                contentDescription = "Close search",
                tint = Vault.Text2,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun TabChipsRow(
    tab: TwitchTab,
    language: String,
    onTab: (TwitchTab) -> Unit,
    onLanguage: (String) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .selectableGroup()
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TwitchTab.entries.forEach { option ->
            TwitchStatusChip(
                label = when (option) {
                    TwitchTab.Live -> "Live"
                    TwitchTab.Categories -> "Categories"
                    TwitchTab.Pinned -> "Favorites"
                },
                selected = option == tab,
                role = Role.Tab,
                onClick = { onTab(option) },
            )
        }
        if (tab == TwitchTab.Live) {
            LanguageMenuChip(language = language, onLanguage = onLanguage)
        }
    }
}

@Composable
private fun LanguageChipRow(language: String, onLanguage: (String) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        LanguageMenuChip(language = language, onLanguage = onLanguage)
    }
}

@Composable
private fun TwitchStatusChip(
    label: String,
    selected: Boolean,
    role: Role,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(24.dp)
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp)
            .height(48.dp)
            .clip(shape)
            .background(if (selected) Vault.Accent else Vault.SurfaceElevated)
            .border(1.dp, if (selected) Vault.Accent else Vault.Border, shape)
            .selectable(selected = selected, role = role, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) Vault.Heading else Vault.Text2,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}

@Composable
private fun LanguageMenuChip(language: String, onLanguage: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val name = TWITCH_LANGUAGES.firstOrNull { it.first == language }?.second ?: "All"
    Box {
        Box(
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp)
                .height(48.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Vault.SurfaceElevated)
                .border(1.dp, Vault.Border, RoundedCornerShape(24.dp))
                .clickable(role = Role.Button) { expanded = true }
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "Language: $name",
                color = Vault.Text2,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = Vault.SurfaceElevated,
        ) {
            TWITCH_LANGUAGES.forEach { (code, label) ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = label,
                            color = if (code == language) Vault.AccentBright else Vault.Text,
                            fontSize = 14.sp,
                            fontWeight = if (code == language) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    },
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
private fun NoticeCard(text: String, onClose: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Vault.Live.copy(alpha = 0.14f))
            .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = Vault.Error, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Box(
            modifier = Modifier
                .size(48.dp)
                .clickable(role = Role.Button, onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = VaultIcons.CloseLine,
                contentDescription = "Dismiss notice",
                tint = Vault.Error,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

// ---- Grid contents ----------------------------------------------------------------------------

private fun LazyGridScope.streamItems(
    list: TwitchList<TwitchStream>,
    pinned: Set<String>,
    onOpen: (TwitchChannel) -> Unit,
    onRetry: () -> Unit,
    appendLoading: Boolean,
) {
    val error = list.error
    if (list.items.isEmpty()) {
        when {
            error != null -> fullLine { EmptyError(error, onRetry) }
            list.loading || !list.loaded -> fullLine { EmptySpinner() }
            else -> fullLine { EmptyMessage("Nothing is live here right now.") }
        }
        return
    }
    list.items.forEach { stream ->
        val channel = stream.asChannel()
        item(key = "s-${channel.login}") {
            StreamCard(
                channel = channel,
                pinned = channel.login in pinned,
                onClick = { onOpen(channel) },
            )
        }
    }
    gridFooter(loading = appendLoading, error = list.error, onRetry = onRetry)
}

private fun LazyGridScope.categoryItems(
    list: TwitchList<TwitchCategory>,
    onOpen: (TwitchCategory) -> Unit,
    onRetry: () -> Unit,
    appendLoading: Boolean,
) {
    val error = list.error
    if (list.items.isEmpty()) {
        when {
            error != null -> fullLine { EmptyError(error, onRetry) }
            list.loading || !list.loaded -> fullLine { EmptySpinner() }
            else -> fullLine { EmptyMessage("No categories found.") }
        }
        return
    }
    items(list.items, key = { "c-${it.id}" }) { category ->
        CategoryCard(category = category, onClick = { onOpen(category) })
    }
    gridFooter(loading = appendLoading, error = list.error, onRetry = onRetry)
}

private fun LazyGridScope.pinnedItems(
    list: TwitchList<TwitchChannel>,
    pinned: Set<String>,
    onOpen: (TwitchChannel) -> Unit,
    onRetry: () -> Unit,
) {
    val error = list.error
    if (list.items.isEmpty()) {
        when {
            error != null -> fullLine { EmptyError(error, onRetry) }
            list.loading || !list.loaded -> fullLine { EmptySpinner() }
            else -> fullLine { EmptyMessage("No favorites yet. Tap the star on a channel.") }
        }
        return
    }
    list.items.forEach { channel ->
        if (channel.live) {
            item(key = "s-${channel.login}") {
                StreamCard(
                    channel = channel,
                    pinned = channel.login in pinned,
                    onClick = { onOpen(channel) },
                )
            }
        } else {
            item(key = "s-${channel.login}", span = { GridItemSpan(maxLineSpan) }) {
                OfflineRow(
                    channel = channel,
                    pinned = channel.login in pinned,
                )
            }
        }
    }
    gridFooter(loading = false, error = list.error, onRetry = onRetry)
}

private fun LazyGridScope.searchItems(
    state: TwitchUiState,
    onOpen: (TwitchChannel) -> Unit,
    onCategory: (TwitchCategory) -> Unit,
    onRetry: () -> Unit,
) {
    val search = state.search
    val error = state.searchError
    val query = state.query.trim()
    val hasResults = search != null && (search.channels.isNotEmpty() || search.categories.isNotEmpty())

    if (query.length < 2) {
        fullLine { EmptyMessage("Enter at least two characters.") }
        return
    }
    if (!hasResults) {
        when {
            error != null -> fullLine { EmptyError(error, onRetry) }
            state.searching -> fullLine { EmptySpinner() }
            else -> fullLine { EmptyMessage("Nothing found.") }
        }
        return
    }
    val result = search ?: return
    if (result.channels.isNotEmpty()) {
        fullLine { SectionHeading("Channels") }
        result.channels.forEach { channel ->
            if (channel.live) {
                item(key = "s-${channel.login}") {
                    StreamCard(
                        channel = channel,
                        pinned = channel.login in state.pinned,
                        onClick = { onOpen(channel) },
                    )
                }
            } else {
                item(key = "s-${channel.login}", span = { GridItemSpan(maxLineSpan) }) {
                    OfflineRow(
                        channel = channel,
                        pinned = channel.login in state.pinned,
                    )
                }
            }
        }
    }
    if (result.categories.isNotEmpty()) {
        fullLine { SectionHeading("Categories") }
        result.categories.forEach { category ->
            item(key = "c-${category.id}", span = { GridItemSpan(maxLineSpan) }) {
                SearchCategoryRow(category = category, onClick = { onCategory(category) })
            }
        }
    }
    if (error != null) {
        fullLine { ReloadErrorCard(twitchErrorText(error), onRetry) }
    }
}

private fun LazyGridScope.gridFooter(loading: Boolean, error: TwitchError?, onRetry: () -> Unit) {
    if (loading) {
        fullLine {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(color = Vault.AccentBright)
            }
        }
    }
    if (error != null) {
        fullLine { ReloadErrorCard(twitchErrorText(error), onRetry, Modifier.padding(top = 4.dp)) }
    }
}

// ---- Cards ----------------------------------------------------------------------------------

/**
 * Stream card styled after the live stage, but simpler: preview with gradient, LIVE and
 * viewers at top left, favorite menu at top right, name, game, and title at the bottom.
 */
@Composable
private fun StreamCard(
    channel: TwitchChannel,
    pinned: Boolean,
    onClick: () -> Unit,
) {
    val bucket by rememberPreviewBucket()
    val url = remember(channel.thumbnailUrl, channel.login, bucket) { previewUrl(channel, bucket) }
    var imageFailed by remember(url) { mutableStateOf(false) }
    val shape = RoundedCornerShape(20.dp)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(shape)
            .background(Brush.linearGradient(listOf(Vault.BannerFallbackStart, Vault.BannerFallbackEnd)))
            .springClick(onClickLabel = "Watch live", onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                // No separate node: the text belongs to the clickable card.
                .clearAndSetSemantics {
                    contentDescription = buildString {
                        append(channel.displayName).append(", live")
                        channel.gameName.takeIf { it.isNotBlank() }?.let { append(", ").append(it) }
                        channel.viewers?.let { append(", ").append(formatCount(it)).append(" viewers") }
                        channel.title.takeIf { it.isNotBlank() }?.let { append(", ").append(it) }
                    }
                },
        ) {
            if (!imageFailed) {
                AsyncImage(
                    model = url,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                    onError = { imageFailed = true },
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.45f),
                            0.35f to Color.Transparent,
                            0.55f to Color.Transparent,
                            1f to Color.Black.copy(alpha = 0.92f),
                        ),
                    ),
            )
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LiveChip()
                channel.viewers?.let { viewers ->
                    Spacer(Modifier.width(8.dp))
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.Black.copy(alpha = 0.55f))
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(VaultIcons.Eye, contentDescription = null, tint = Color.White, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(formatCount(viewers), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(12.dp),
            ) {
                Text(
                    channel.displayName,
                    color = Color.White,
                    fontSize = 16.sp, lineHeight = 20.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                channel.gameName.takeIf { it.isNotBlank() }?.let { game ->
                    Text(
                        game,
                        color = Vault.AccentBright,
                        fontSize = 12.sp, lineHeight = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                channel.title.takeIf { it.isNotBlank() }?.let { title ->
                    Spacer(Modifier.height(2.dp))
                    Text(
                        title,
                        color = Color.White.copy(alpha = 0.92f),
                        fontSize = 12.sp,
                        lineHeight = 15.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        FavoriteButton(
            channel,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(4.dp),
        )
    }
}

/** Category tile: 3:4 image with the name on two lines below. */
@Composable
private fun CategoryCard(category: TwitchCategory, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .springClick(onClickLabel = "Open category", onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = category.name },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(3f / 4f)
                .clip(RoundedCornerShape(16.dp))
                .background(Vault.ThumbBackground),
        ) {
            categoryImageUrl(category.boxArtUrl)?.let { url ->
                var failed by remember(url) { mutableStateOf(false) }
                if (!failed) {
                    AsyncImage(
                        model = url,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                        onError = { failed = true },
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            category.name,
            color = Vault.Text,
            fontSize = 14.sp, lineHeight = 18.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Favorite that is offline: dimmed, not clickable; only the star is interactive. */
@Composable
private fun OfflineRow(
    channel: TwitchChannel,
    pinned: Boolean,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Vault.SurfaceElevated)
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(Vault.ThumbBackground),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                initialOf(channel.displayName),
                color = Vault.Text2,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
            channel.avatarUrl?.takeIf { it.isNotBlank() }?.let { avatar ->
                AsyncImage(
                    model = avatar,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                channel.displayName,
                color = Vault.Text2,
                fontSize = 15.sp, lineHeight = 19.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(if (channel.statusKnown) "offline" else "Status unknown", color = Vault.TextMuted, fontSize = 12.sp, lineHeight = 16.sp)
        }
        FavoriteButton(channel)
    }
}

/** Search category row with a small image. */
@Composable
private fun SearchCategoryRow(category: TwitchCategory, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Vault.SurfaceElevated)
            .springClick(onClickLabel = "Open category", onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = category.name }
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(36.dp)
                .height(48.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Vault.ThumbBackground),
        ) {
            categoryImageUrl(category.boxArtUrl)?.let { url ->
                var failed by remember(url) { mutableStateOf(false) }
                if (!failed) {
                    AsyncImage(
                        model = url,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                        onError = { failed = true },
                    )
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Text(
            category.name,
            color = Vault.Text,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// ---- Empty and error states -----------------------------------------------------------------

@Composable
private fun SectionHeading(title: String) {
    Text(
        text = title,
        color = Vault.Heading,
        fontSize = 19.sp,
        fontWeight = FontWeight.ExtraBold,
        modifier = Modifier
            .padding(top = 4.dp)
            .semantics { heading() },
    )
}

@Composable
private fun EmptySpinner() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(color = Vault.AccentBright)
    }
}

@Composable
private fun EmptyMessage(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 56.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = Vault.Text2,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

@Composable
private fun EmptyError(error: TwitchError, onRetry: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(twitchErrorText(error), color = Vault.Error, fontSize = 14.sp)
        if (error != TwitchError.NotConfigured && error != TwitchError.Forbidden) {
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onRetry) {
                Text("Try again", color = Vault.AccentBright, fontSize = 13.sp)
            }
        }
    }
}

// ---- Helpers --------------------------------------------------------------------------------

private fun TwitchStream.asChannel(): TwitchChannel = TwitchChannel(
    login = login,
    displayName = displayName,
    live = true,
    title = title,
    gameName = gameName,
    viewers = viewers,
    thumbnailUrl = thumbnailUrl,
)

/** Preview image bypassing cache; if no URL is given, uses the public Twitch preview. */
private fun previewUrl(channel: TwitchChannel, bucket: Long): String {
    val raw = channel.thumbnailUrl?.takeIf { it.isNotBlank() }
        ?: "https://static-cdn.jtvnw.net/previews-ttv/live_user_${channel.login}-640x360.jpg"
    val sized = raw.replace("{width}", "640").replace("{height}", "360")
    return if ('?' in sized) "$sized&b=$bucket" else "$sized?b=$bucket"
}

/** Twitch returns category images as a template with width and height placeholders. */
private fun categoryImageUrl(url: String?): String? =
    url?.takeIf { it.isNotBlank() }
        ?.replace("{width}", "330")
        ?.replace("{height}", "440")

// ---- Preview --------------------------------------------------------------------------------

private class FakeTwitchApi : TwitchApi {
    override suspend fun twitchStreams(
        gameId: String?,
        language: String?,
        after: String?,
    ): TwitchResult<TwitchPage<TwitchStream>> = TwitchResult.Ok(TwitchPage<TwitchStream>(emptyList(), null))

    override suspend fun twitchCategories(
        query: String?,
        after: String?,
    ): TwitchResult<TwitchPage<TwitchCategory>> = TwitchResult.Ok(TwitchPage<TwitchCategory>(emptyList(), null))

    override suspend fun twitchSearch(query: String): TwitchResult<TwitchSearch> =
        TwitchResult.Ok(TwitchSearch(emptyList(), emptyList()))

    override suspend fun twitchPins(): TwitchResult<List<TwitchChannel>> = TwitchResult.Ok(emptyList())

    override suspend fun setTwitchPin(login: String, pinned: Boolean): TwitchResult<Unit> = TwitchResult.Ok(Unit)
}

@Composable
private fun TwitchBrowserPreview() {
    StreamVaultTheme {
        val scope = rememberCoroutineScope()
        val model = remember { TwitchBrowserModel(api = FakeTwitchApi(), scope = scope) }
        LaunchedEffect(Unit) { model.open() }
        TwitchBrowserScreen(model = model, onOpen = {})
    }
}

@Preview(showBackground = true, widthDp = 380, heightDp = 820)
@Composable
private fun TwitchBrowserNarrowPreview() {
    TwitchBrowserPreview()
}

@Preview(showBackground = true, widthDp = 840, heightDp = 820)
@Composable
private fun TwitchBrowserWidePreview() {
    TwitchBrowserPreview()
}
