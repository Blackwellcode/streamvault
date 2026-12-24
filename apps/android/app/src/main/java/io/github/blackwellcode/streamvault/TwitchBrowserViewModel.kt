package io.github.blackwellcode.streamvault

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import io.github.blackwellcode.streamvault.data.TwitchApi
import io.github.blackwellcode.streamvault.data.TwitchCategory
import io.github.blackwellcode.streamvault.data.TwitchChannel
import io.github.blackwellcode.streamvault.data.TwitchError
import io.github.blackwellcode.streamvault.data.TwitchPage
import io.github.blackwellcode.streamvault.data.TwitchResult
import io.github.blackwellcode.streamvault.data.TwitchSearch
import io.github.blackwellcode.streamvault.data.TwitchStream

/** Tabs of the Twitch browser. */
enum class TwitchTab { Live, Categories, Pinned }

/** A list with a cursor for the next page and its own loading state. */
data class TwitchList<T>(
    val items: List<T> = emptyList(),
    val cursor: String? = null,
    val loaded: Boolean = false,
    val loading: Boolean = false,
    val error: TwitchError? = null,
)

/** The entire state of the Twitch browser. */
data class TwitchUiState(
    val open: Boolean = false,
    val tab: TwitchTab = TwitchTab.Live,
    val language: String = "",
    val streams: TwitchList<TwitchStream> = TwitchList(),
    val categories: TwitchList<TwitchCategory> = TwitchList(),
    val pins: TwitchList<TwitchChannel> = TwitchList(),
    val category: TwitchCategory? = null,
    val categoryStreams: TwitchList<TwitchStream> = TwitchList(),
    val searchOpen: Boolean = false,
    val query: String = "",
    val search: TwitchSearch? = null,
    val searching: Boolean = false,
    val searchError: TwitchError? = null,
    val notice: TwitchError? = null,
    val loggedOut: Boolean = false,
) {
    /** Logins of watchlisted channels; the UI uses them to quickly check the pin state. */
    val pinned: Set<String> get() = pins.items.mapTo(HashSet()) { it.login }
}

/**
 * Logic of the Twitch browser: tabs, language, category, search, loading more, and watchlist.
 * Each list has its own job; reloading from page 1 cancels the previous loading process.
 */
class TwitchBrowserModel(
    private val api: TwitchApi,
    private val scope: CoroutineScope,
    language: String = "",
    private val onLanguage: (String) -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow(TwitchUiState(language = language))
    val state: StateFlow<TwitchUiState> = _state.asStateFlow()

    private var streamsJob: Job? = null
    private var categoriesJob: Job? = null
    private var pinsJob: Job? = null
    private var categoryJob: Job? = null
    private var searchJob: Job? = null
    /** Running pin calls per login; while one is running, further taps are ignored. */
    private val pinJobs = mutableMapOf<String, Job>()

    /** Incremented on every watchlist change: a response from before that is then outdated. */
    private var pinVersion = 0
    private var streamsLoadedAt = 0L

    /** Load-more error per list: [retry] then reloads the same page. */
    private var streamsAppendFailed = false
    private var categoriesAppendFailed = false
    private var categoryAppendFailed = false

    fun open() {
        _state.update { it.copy(open = true) }
        val s = _state.value
        // After a longer pause, many of the shown streams are already over.
        val stale = now() - streamsLoadedAt > STREAMS_MAX_AGE_MS
        if (s.tab == TwitchTab.Live && (!s.streams.loaded || s.streams.error != null || stale)) loadStreams()
        if (s.tab == TwitchTab.Categories && (!s.categories.loaded || s.categories.error != null)) loadCategories()
        loadPins()
    }

    fun close() {
        searchJob?.cancel()
        _state.update {
            it.copy(
                open = false,
                category = null,
                searchOpen = false,
                query = "",
                search = null,
                searching = false,
                searchError = null,
            )
        }
    }

    /** Back: first category, then search, lastly the browser. */
    fun back() {
        val s = _state.value
        when {
            s.category != null -> _state.update { it.copy(category = null) }
            s.searchOpen -> closeSearch()
            else -> _state.update { it.copy(open = false) }
        }
    }

    fun selectTab(tab: TwitchTab) {
        _state.update { it.copy(tab = tab) }
        val s = _state.value
        when (tab) {
            TwitchTab.Live -> if (!s.streams.loaded || s.streams.error != null) loadStreams()
            TwitchTab.Categories -> if (!s.categories.loaded || s.categories.error != null) loadCategories()
            // The watchlist may have changed on another device: always reload.
            TwitchTab.Pinned -> loadPins()
        }
    }

    fun setLanguage(code: String) {
        onLanguage(code)
        _state.update { it.copy(language = code, streams = TwitchList()) }
        loadStreams()
        if (_state.value.category != null) {
            _state.update { it.copy(categoryStreams = TwitchList()) }
            loadCategoryStreams()
        }
    }

    fun openCategory(category: TwitchCategory) {
        _state.update { it.copy(category = category, categoryStreams = TwitchList()) }
        loadCategoryStreams()
    }

    fun openSearch() = _state.update { it.copy(searchOpen = true) }

    fun closeSearch() {
        searchJob?.cancel()
        _state.update {
            it.copy(searchOpen = false, query = "", search = null, searching = false, searchError = null)
        }
    }

    fun setQuery(text: String) {
        val query = text.take(60)
        searchJob?.cancel()
        _state.update { it.copy(query = query) }
        val trimmed = query.trim()
        if (trimmed.length < 2) {
            // Too short for a meaningful search: discard old results immediately.
            _state.update { it.copy(search = null, searching = false, searchError = null) }
            return
        }
        _state.update { it.copy(searching = true, searchError = null) }
        searchJob = scope.launch {
            delay(400) // Wait until typing stops.
            runSearch(trimmed)
        }
    }

    /** Reloads the visible list from page 1: category before search before tab. */
    fun refresh() {
        val s = _state.value
        when {
            s.category != null -> loadCategoryStreams()
            s.searchOpen -> {
                val query = s.query.trim()
                if (query.length >= 2) {
                    searchJob?.cancel()
                    _state.update { it.copy(searching = true, searchError = null) }
                    searchJob = scope.launch { runSearch(query) }
                }
            }
            else -> when (s.tab) {
                TwitchTab.Live -> loadStreams()
                TwitchTab.Categories -> loadCategories()
                TwitchTab.Pinned -> loadPins()
            }
        }
    }

    fun loadMore() {
        val s = _state.value
        if (s.category != null) {
            val list = s.categoryStreams
            if (list.cursor != null && !list.loading && list.error == null) loadCategoryStreams(after = list.cursor)
            return
        }
        if (s.searchOpen) return // Search has no pages.
        when (s.tab) {
            TwitchTab.Live -> {
                val list = s.streams
                if (list.cursor != null && !list.loading && list.error == null) loadStreams(after = list.cursor)
            }
            TwitchTab.Categories -> {
                val list = s.categories
                if (list.cursor != null && !list.loading && list.error == null) loadCategories(after = list.cursor)
            }
            TwitchTab.Pinned -> Unit
        }
    }

    /** After a load-more error, the same page again, otherwise page 1. */
    fun retry() {
        val s = _state.value
        if (s.category != null) {
            if (categoryAppendFailed && s.categoryStreams.cursor != null) loadCategoryStreams(after = s.categoryStreams.cursor)
            else loadCategoryStreams()
            return
        }
        if (s.searchOpen) {
            refresh()
            return
        }
        when (s.tab) {
            TwitchTab.Live -> if (streamsAppendFailed && s.streams.cursor != null) loadStreams(after = s.streams.cursor) else loadStreams()
            TwitchTab.Categories -> if (categoriesAppendFailed && s.categories.cursor != null) loadCategories(after = s.categories.cursor) else loadCategories()
            TwitchTab.Pinned -> loadPins()
        }
    }

    fun noticeShown() = _state.update { it.copy(notice = null) }

    /**
     * Save or remove; the list changes immediately (optimistically); on error exactly that is rolled back.
     * [onSaved] runs only after the server has accepted the change.
     */
    fun togglePin(channel: TwitchChannel, onSaved: () -> Unit = {}) {
        val login = channel.login
        if (pinJobs.containsKey(login)) return
        pinVersion++
        val items = _state.value.pins.items
        val index = items.indexOfFirst { it.login == login }
        val wasPinned = index >= 0
        _state.update { s ->
            val next = if (wasPinned) s.pins.items.filterNot { it.login == login }
            else listOf(channel) + s.pins.items.filterNot { it.login == login }
            s.copy(pins = s.pins.copy(items = next))
        }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val result = api.setTwitchPin(login, !wasPinned)
            if (result is TwitchResult.Failed) {
                _state.update { s ->
                    val current = s.pins.items
                    val reverted = if (wasPinned) {
                        // A reload may already contain the channel again by now.
                        current.filterNot { it.login == login }.toMutableList().apply { add(index.coerceIn(0, size), channel) }
                    } else {
                        current.filterNot { it.login == login }
                    }
                    s.copy(
                        pins = s.pins.copy(items = reverted),
                        notice = result.error,
                        loggedOut = s.loggedOut || result.error == TwitchError.LoggedOut,
                    )
                }
            } else {
                onSaved()
            }
            pinVersion++
            pinJobs.remove(login)
        }
        // Register first, then start: the call may finish immediately and unregister itself.
        pinJobs[login] = job
        job.start()
    }

    /** Cancel everything and return to the initial state; the selected language is kept. */
    fun reset() {
        streamsJob?.cancel()
        categoriesJob?.cancel()
        pinsJob?.cancel()
        categoryJob?.cancel()
        searchJob?.cancel()
        pinJobs.values.forEach { it.cancel() }
        pinJobs.clear()
        streamsAppendFailed = false
        categoriesAppendFailed = false
        categoryAppendFailed = false
        _state.value = TwitchUiState(language = _state.value.language)
    }

    // ---- Loading ---------------------------------------------------------------------------

    private fun loadStreams(after: String? = null) {
        val append = after != null
        streamsJob?.cancel()
        if (!append) streamsAppendFailed = false
        _state.update { it.copy(streams = it.streams.copy(loading = true, error = null)) }
        streamsJob = scope.launch {
            val language = _state.value.language.ifBlank { null }
            when (val result = api.twitchStreams(language = language, after = after)) {
                is TwitchResult.Ok -> _state.update {
                    if (!append) streamsLoadedAt = now()
                    it.copy(streams = if (append) it.streams.appended(result.value) { s -> s.login } else result.value.asList { s -> s.login })
                }
                is TwitchResult.Failed -> {
                    if (append) streamsAppendFailed = true
                    fail(result.error) { it.copy(streams = it.streams.copy(loading = false, error = result.error)) }
                }
            }
        }
    }

    private fun loadCategories(after: String? = null) {
        val append = after != null
        categoriesJob?.cancel()
        if (!append) categoriesAppendFailed = false
        _state.update { it.copy(categories = it.categories.copy(loading = true, error = null)) }
        categoriesJob = scope.launch {
            when (val result = api.twitchCategories(after = after)) {
                is TwitchResult.Ok -> _state.update {
                    it.copy(categories = if (append) it.categories.appended(result.value) { c -> c.id } else result.value.asList { c -> c.id })
                }
                is TwitchResult.Failed -> {
                    if (append) categoriesAppendFailed = true
                    fail(result.error) { it.copy(categories = it.categories.copy(loading = false, error = result.error)) }
                }
            }
        }
    }

    /** Reload the watchlist, also without an open browser (channel management). */
    fun reloadPins() = loadPins()

    private fun loadPins() {
        pinsJob?.cancel()
        _state.update { it.copy(pins = it.pins.copy(loading = true, error = null)) }
        pinsJob = scope.launch {
            // If the watchlist changed while loading, the response would be outdated: ask again.
            var version: Int
            var result: TwitchResult<List<TwitchChannel>>
            do {
                // If a save is still running, the server may not know it yet: wait first.
                pinJobs.values.toList().joinAll()
                version = pinVersion
                result = api.twitchPins()
            } while (result is TwitchResult.Ok && version != pinVersion)
            when (val done = result) {
                is TwitchResult.Ok -> _state.update {
                    it.copy(pins = it.pins.copy(items = done.value.distinctBy { c -> c.login }, loaded = true, loading = false, error = null))
                }
                is TwitchResult.Failed -> fail(done.error) {
                    it.copy(pins = it.pins.copy(loading = false, error = done.error))
                }
            }
        }
    }

    private fun loadCategoryStreams(after: String? = null) {
        val category = _state.value.category ?: return
        val append = after != null
        categoryJob?.cancel()
        if (!append) categoryAppendFailed = false
        _state.update { it.copy(categoryStreams = it.categoryStreams.copy(loading = true, error = null)) }
        categoryJob = scope.launch {
            val language = _state.value.language.ifBlank { null }
            when (val result = api.twitchStreams(gameId = category.id, language = language, after = after)) {
                is TwitchResult.Ok -> _state.update {
                    it.copy(categoryStreams = if (append) it.categoryStreams.appended(result.value) { s -> s.login } else result.value.asList { s -> s.login })
                }
                is TwitchResult.Failed -> {
                    if (append) categoryAppendFailed = true
                    fail(result.error) {
                        it.copy(categoryStreams = it.categoryStreams.copy(loading = false, error = result.error))
                    }
                }
            }
        }
    }

    /** Searches immediately; a response to input that has since changed is discarded. */
    private suspend fun runSearch(query: String) {
        when (val result = api.twitchSearch(query)) {
            is TwitchResult.Ok -> _state.update {
                if (it.query.trim() != query) it
                else it.copy(search = result.value.distinct(), searching = false, searchError = null)
            }
            is TwitchResult.Failed -> _state.update {
                if (it.query.trim() != query) it
                else failState(it, result.error) { s -> s.copy(searching = false, searchError = result.error) }
            }
        }
    }

    private fun fail(error: TwitchError, change: (TwitchUiState) -> TwitchUiState) = _state.update {
        failState(it, error, change)
    }

    private fun failState(
        current: TwitchUiState,
        error: TwitchError,
        change: (TwitchUiState) -> TwitchUiState,
    ): TwitchUiState = change(current).copy(loggedOut = current.loggedOut || error == TwitchError.LoggedOut)

    /** Remove duplicates: the list uses the key, two identical entries would crash the grid. */
    private fun <T> TwitchPage<T>.asList(key: (T) -> String): TwitchList<T> =
        TwitchList(items = items.distinctBy(key), cursor = cursor, loaded = true)

    private fun TwitchSearch.distinct() =
        TwitchSearch(channels.distinctBy { it.login }, categories.distinctBy { it.id })

    /** Appends a page, skips duplicates and ends the list when nothing new arrived. */
    private fun <T> TwitchList<T>.appended(page: TwitchPage<T>, key: (T) -> String): TwitchList<T> {
        val existing = items.mapTo(HashSet(), key)
        val fresh = page.items.filter { key(it) !in existing }.distinctBy(key)
        return copy(
            items = items + fresh,
            cursor = if (fresh.isEmpty() && page.cursor == cursor) null else page.cursor,
            loaded = true,
            loading = false,
            error = null,
        )
    }
}

private const val STREAMS_MAX_AGE_MS = 2 * 60_000L

/** Languages for the Twitch browser; the empty code means "all languages". */
val TWITCH_LANGUAGES: List<Pair<String, String>> = listOf(
    "" to "All",
    "de" to "German",
    "en" to "English",
    "fr" to "French",
    "es" to "Spanish",
    "it" to "Italian",
    "pl" to "Polish",
    "pt" to "Portuguese",
    "ru" to "Russian",
    "ja" to "Japanese",
    "ko" to "Korean",
    "other" to "Other",
)

/** Text for a Twitch browser error. */
fun twitchErrorText(e: TwitchError): String = when (e) {
    TwitchError.LoggedOut -> "Your session has expired."
    TwitchError.TermsRequired -> "Please accept the terms of service once in your browser on the /terms page of your server."
    TwitchError.Forbidden -> "Your account is not allowed to use the Twitch browser."
    TwitchError.NotFound -> "The server does not know the Twitch browser yet (update missing)."
    TwitchError.RateLimited -> "Too many requests. Please wait a moment."
    TwitchError.TooManyPins -> "Your watchlist is full (100 channels)."
    TwitchError.NotConfigured -> "No Twitch access is configured on the server yet."
    TwitchError.Unavailable -> "Twitch is not responding right now."
    TwitchError.Network -> "No connection to the server."
}

/** Keeps the model for the lifetime of the UI and remembers the language. */
class TwitchBrowserViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("twitch_browser", Context.MODE_PRIVATE)

    val model = TwitchBrowserModel(
        api = (app as StreamVaultApp).client,
        scope = viewModelScope,
        language = (
            prefs.getString("language", "").orEmpty()
                .takeIf { code -> TWITCH_LANGUAGES.any { it.first == code } } ?: ""
            ),
        onLanguage = { code -> prefs.edit().putString("language", code).apply() },
    )
}
