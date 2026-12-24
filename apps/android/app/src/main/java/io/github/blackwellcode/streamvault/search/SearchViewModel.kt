package io.github.blackwellcode.streamvault.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import io.github.blackwellcode.streamvault.data.ApiResult
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.ChannelList
import io.github.blackwellcode.streamvault.data.Vod
import io.github.blackwellcode.streamvault.data.VodPage

data class SearchUiState(
    val query: String = "",
    val results: SearchIndex.SearchResults = SearchIndex.SearchResults(emptyList(), emptyList()),
    /** Index is currently being built. */
    val indexing: Boolean = false,
    /** VODs captured so far (progress during the build). */
    val indexedVods: Int = 0,
    /** All VODs captured so far, regardless of the search text. */
    val vods: List<Vod> = emptyList(),
    /** The same VODs with prepared search text. */
    val entries: List<SearchIndex.Entry> = emptyList(),
    /** Index is incomplete (page limit or errors for individual channels). */
    val partial: Boolean = false,
    val error: String? = null,
)

/**
 * Search across channels and all VODs. The server searches only the first 10 results and provides no
 * playable VOD data; therefore the app builds an index from `/api/app/channels/<k>/vods`.
 * Pages are loaded sequentially with a pause (server limit 120/min) and reused for [maxAgeMs].
 */
class SearchViewModel(
    private val loadChannels: suspend () -> ApiResult<ChannelList>,
    private val loadVods: suspend (channel: String, page: Int) -> ApiResult<VodPage>,
    private val onLoggedOut: () -> Unit,
    private val pauseMs: Long = 600,
    private val maxPagesPerChannel: Int = 60,
    private val maxAgeMs: Long = 10 * 60_000L,
    private val clock: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    private val _state = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = _state.asStateFlow()

    private var channels: List<Channel> = emptyList()
    private var entries: List<SearchIndex.Entry> = emptyList()
    private var builtAt: Long? = null
    private var buildJob: Job? = null
    /** Counts invalidate() calls; a build superseded by one is not considered current. */
    private var generation = 0
    /** VODs removed during the ongoing build; already-read pages must not bring them back. */
    private val forgotten = HashSet<Pair<String, String>>()

    /** When opening the page: build the index if there is none or it is too old. */
    fun ensureIndex() {
        if (buildJob?.isActive == true) return
        builtAt?.let { if (clock() - it < maxAgeMs) return }
        rebuild()
    }

    fun rebuild() {
        buildJob?.cancel()
        _state.update { it.copy(indexing = true, indexedVods = 0, partial = false, error = null) }
        val startGeneration = generation
        forgotten.clear()
        buildJob = viewModelScope.launch {
            val list = when (val r = loadChannels()) {
                is ApiResult.Ok -> r.value
                ApiResult.LoggedOut -> return@launch loggedOut()
                else -> {
                    _state.update { it.copy(indexing = false, error = "Channels could not be loaded.") }
                    return@launch
                }
            }
            channels = list.channels
            update()
            // Previous index remains searchable until the respective channel has been fully re-read.
            val knownChannels = list.channels.mapTo(HashSet()) { it.name }
            val previous = entries.filter { list.vodsAllowed && it.vod.channel in knownChannels }
            val collected = LinkedHashMap<Pair<String, String>, SearchIndex.Entry>()
            val complete = HashSet<String>()
            fun publish() {
                val kept = previous.filter { it.vod.channel !in complete && it.vod.key() !in collected }
                entries = (collected.values + kept).filter { it.vod.key() !in forgotten }
                _state.update { s -> s.copy(vods = entries.map { it.vod }, entries = entries) }
                update()
            }
            var partial = false
            if (list.vodsAllowed) {
                var firstRequest = true
                for (c in list.channels) {
                    var page = 1
                    var failed = false
                    while (page <= maxPagesPerChannel) {
                        // Pause before every request except the first, also after a channel change or error (server limit 120/min).
                        if (!firstRequest) delay(pauseMs)
                        firstRequest = false
                        when (val r = loadVods(c.name, page)) {
                            is ApiResult.Ok -> {
                                r.value.vods.forEach { v -> collected.getOrPut(v.key()) { SearchIndex.Entry(v) } }
                                _state.update { it.copy(indexedVods = collected.size) }
                                if (page >= r.value.totalPages || r.value.vods.isEmpty()) break
                            }
                            ApiResult.LoggedOut -> return@launch loggedOut()
                            else -> {
                                partial = true
                                failed = true
                                break
                            }
                        }
                        page++
                        if (page > maxPagesPerChannel) partial = true
                    }
                    if (!failed) complete += c.name
                    publish()
                }
            }
            publish()
            // An incomplete index is retried the next time the page is opened.
            // Likewise if invalidate() arrived during the build (state may already be superseded).
            builtAt = if (partial || generation != startGeneration) null else clock()
            _state.update { it.copy(indexing = false, indexedVods = entries.size, partial = partial) }
        }
    }

    fun setQuery(q: String) {
        _state.update { it.copy(query = q) }
        update()
    }

    /** Index is considered outdated (e.g. after renaming/deleting a VOD); search text is kept. */
    fun invalidate() {
        generation++
        builtAt = null
    }

    /** Immediately removes a deleted or renamed VOD; the rest is re-read the next time the page is opened. */
    fun forget(channel: String, name: String) {
        forgotten += channel to name
        entries = entries.filterNot { it.vod.channel == channel && it.vod.name == name }
        _state.update { it.copy(vods = entries.map { e -> e.vod }, entries = entries) }
        update()
        invalidate()
    }

    /** Forgets index and search text (sign out, account switch). */
    fun clear() {
        buildJob?.cancel()
        channels = emptyList()
        entries = emptyList()
        builtAt = null
        _state.value = SearchUiState()
    }

    private fun update() {
        val q = _state.value.query
        _state.update { it.copy(results = SearchIndex.searchEntries(q, channels, entries)) }
    }

    private fun Vod.key() = channel to name

    private fun loggedOut() {
        clear()
        onLoggedOut()
    }
}
