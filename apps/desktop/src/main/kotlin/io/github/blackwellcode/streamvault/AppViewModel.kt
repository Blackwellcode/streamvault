package io.github.blackwellcode.streamvault

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.PlatformContext
import coil3.SingletonImageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import io.github.blackwellcode.streamvault.data.ApiResult
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.LoginResult
import io.github.blackwellcode.streamvault.data.ServerAddress
import io.github.blackwellcode.streamvault.data.StreamVaultClient
import io.github.blackwellcode.streamvault.data.displayAddress
import io.github.blackwellcode.streamvault.data.ProgressResult
import io.github.blackwellcode.streamvault.data.Vod
import io.github.blackwellcode.streamvault.data.VodPage
import io.github.blackwellcode.streamvault.platform.Log
import io.github.blackwellcode.streamvault.player.PositionStore

data class LoginUiState(val busy: Boolean = false, val error: String? = null)

data class VodListState(
    val vods: List<Vod> = emptyList(),
    val page: Int = 0,
    val totalPages: Int = 1,
    val loading: Boolean = false,
    val error: String? = null,
    /** Page 1 is reloaded (pull-to-refresh) even if entries are already loaded. */
    val reloading: Boolean = false,
    /** [error] came from reloading from page 1 (not from loading more pages). */
    val errorOnReload: Boolean = false,
) {
    val canLoadMore: Boolean get() = !loading && page < totalPages
}

data class LibraryUiState(
    val recent: VodListState = VodListState(),
    /** null = server does not support `/api/app/channels` yet; show only "Latest". */
    val channels: List<Channel>? = null,
    val channelsLoading: Boolean = false,
    /** Last error while loading the channel list; null on success. */
    val channelsError: String? = null,
    val selectedChannel: Channel? = null,
    val channelVods: VodListState = VodListState(),
    /** Notice shown above the library (e.g. consent required). */
    val notice: String? = null,
    /** Incremented when playback positions changed (reload progress bars). */
    val progressVersion: Int = 0,
    /** According to `/api/app/channels`, the account has the role `admin`; then there is the admin area. */
    val isAdmin: Boolean = false,
    /** The server offers the Twitch browser to this account; reserved for admins. */
    val twitchBrowser: Boolean = false,
)

data class AppUiState(
    val loggedIn: Boolean,
    /** Saved session is still being read at startup (DPAPI, not on the main thread). */
    val starting: Boolean = false,
    val login: LoginUiState = LoginUiState(),
    val library: LibraryUiState = LibraryUiState(),
)

class AppViewModel(
    private val client: StreamVaultClient,
    private val positions: PositionStore,
    private val serverStore: ServerStore,
    /** Interval at which the channel list (live status) is silently refreshed; ≤ 0 disables this. */
    private val channelPollMs: Long = CHANNEL_POLL_MS,
) : ViewModel() {

    private val _state = MutableStateFlow(AppUiState(loggedIn = false, starting = true))
    val state: StateFlow<AppUiState> = _state.asStateFlow()

    /** At most one running request per list; new requests cancel the previous one. */
    private var loginJob: Job? = null
    private var logoutJob: Job? = null
    private var recentJob: Job? = null
    private var channelsJob: Job? = null
    private var channelVodsJob: Job? = null
    private var progressJob: Job? = null
    private var channelPollJob: Job? = null

    init {
        viewModelScope.launch {
            val hasSession = withContext(Dispatchers.IO) { client.hasStoredSession() }
            _state.update { if (it.starting) it.copy(loggedIn = hasSession, starting = false) else it }
            if (_state.value.loggedIn) refresh()
        }
    }

    private fun cancelLoads() {
        recentJob?.cancel()
        channelsJob?.cancel()
        channelVodsJob?.cancel()
        progressJob?.cancel()
        channelPollJob?.cancel()
        channelPollJob = null
    }

    /** Address shown on the sign-in screen; empty before the first sign-in. */
    val serverAddress: String get() = serverStore.load()?.displayAddress().orEmpty()

    private fun useServer(url: HttpUrl) {
        serverStore.save(url)
        client.useServer(url)
    }

    private fun loginError(message: String) {
        _state.update { it.copy(login = LoginUiState(error = message)) }
    }

    fun login(server: String, username: String, password: String) {
        if (_state.value.login.busy) return
        val address = when (val a = ServerAddress.parse(server)) {
            is ServerAddress.Valid -> a.url
            ServerAddress.Invalid -> return loginError("Enter the address of your StreamVault server.")
            ServerAddress.NeedsHttps -> return loginError("Use https:// for this server. Plain http only works in your home network.")
        }
        if (username.isBlank() || password.isEmpty()) {
            _state.update { it.copy(login = LoginUiState(error = "Enter your username and password.")) }
            return
        }
        cancelLoads()
        _state.update { it.copy(login = LoginUiState(busy = true)) }
        loginJob = viewModelScope.launch {
            // A sign-out still in progress belongs to the old server and clears the old account's data.
            logoutJob?.join()
            useServer(address)
            val message = when (val r = client.login(username.trim(), password)) {
                LoginResult.Success -> null
                LoginResult.TermsRequired -> null
                LoginResult.WrongCredentials -> "Incorrect username or password."
                LoginResult.RateLimited -> "Too many requests. Please wait a moment."
                is LoginResult.Failed -> "Sign-in failed: ${r.reason}"
            }
            if (message != null) {
                _state.update { it.copy(login = LoginUiState(error = message)) }
            } else {
                withContext(Dispatchers.IO) { positions.switchOwner(address.toString(), username) }
                _state.value = AppUiState(loggedIn = true)
                refresh()
            }
        }
    }

    fun logout() {
        loginJob?.cancel()
        cancelLoads()
        _state.value = AppUiState(loggedIn = false)
        logoutJob = viewModelScope.launch {
            client.logout()
            withContext(Dispatchers.IO) { positions.clear() }
            val loader = SingletonImageLoader.get(PlatformContext.INSTANCE)
            loader.memoryCache?.clear()
            withContext(Dispatchers.IO) { loader.diskCache?.clear() }
        }
    }

    /** Reloads "Latest" and the channel list; existing entries stay visible until the response arrives. */
    fun refresh() {
        if (!_state.value.loggedIn) return
        _state.update { it.copy(library = it.library.copy(notice = null)) }
        loadRecent(1)
        syncProgress()
        channelsJob?.cancel()
        _state.update { it.copy(library = it.library.copy(channelsLoading = true)) }
        channelsJob = viewModelScope.launch {
            val r = client.channels()
            _state.update {
                val channels = when (r) {
                    is ApiResult.Ok -> r.value.channels
                    ApiResult.NotFound -> null
                    else -> it.library.channels
                }
                val error = if (r is ApiResult.Ok || r is ApiResult.NotFound) null else describe(r)
                val isAdmin = if (r is ApiResult.Ok) r.value.role == "admin" else it.library.isAdmin
                val twitch = when (r) {
                    is ApiResult.Ok -> r.value.offersTwitchBrowser
                    ApiResult.NotFound -> false
                    else -> it.library.twitchBrowser
                }
                it.copy(
                    library = it.library.copy(
                        channels = channels,
                        channelsLoading = false,
                        channelsError = error,
                        isAdmin = isAdmin,
                        twitchBrowser = twitch,
                    ),
                )
            }
            if (r !is ApiResult.NotFound) handleCommon(r)
        }
        ensureChannelPolling()
    }

    /**
     * Silently reloads the channel list at a fixed interval so that the live status stays current
     * (the server does not report the start and end of a stream on its own).
     */
    private fun ensureChannelPolling() {
        if (channelPollMs <= 0 || channelPollJob?.isActive == true) return
        channelPollJob = viewModelScope.launch {
            while (true) {
                delay(channelPollMs)
                if (!_state.value.loggedIn) break
                refreshChannelsQuietly()
            }
        }
    }

    /**
     * Fetches the channel list without a loading indicator. If a request is already running, this pass is skipped;
     * errors keep the last state (only sign-out is handled).
     */
    private fun refreshChannelsQuietly() {
        if (channelsJob?.isActive == true) return
        channelsJob = viewModelScope.launch {
            when (val r = client.channels()) {
                is ApiResult.Ok -> _state.update {
                    it.copy(
                        library = it.library.copy(
                            channels = r.value.channels,
                            channelsError = null,
                            isAdmin = r.value.role == "admin",
                            twitchBrowser = r.value.offersTwitchBrowser,
                        ),
                    )
                }
                ApiResult.LoggedOut -> handleCommon(r)
                else -> Log.w(TAG, "Live status cannot be refreshed: $r")
            }
        }
    }

    /**
     * Fetches all account playback positions once and merges them locally. If the server does not
     * have this endpoint yet (404), the library stays local-only with no notice.
     */
    private fun syncProgress() {
        progressJob?.cancel()
        progressJob = viewModelScope.launch {
            when (val r = client.progress()) {
                is ProgressResult.Ok -> {
                    positions.merge(r.items)
                    _state.update {
                        it.copy(library = it.library.copy(progressVersion = it.library.progressVersion + 1))
                    }
                }
                ProgressResult.NotSupported -> Unit
                ProgressResult.LoggedOut -> handleCommon(ApiResult.LoggedOut)
                is ProgressResult.Failed -> Log.e(TAG, "Could not fetch playback position: ${r.reason}")
            }
        }
    }

    fun loadMoreRecent() {
        val s = _state.value.library.recent
        if (s.canLoadMore) loadRecent(s.page + 1)
    }

    private fun loadRecent(page: Int) {
        recentJob?.cancel()
        _state.update {
            it.copy(
                library = it.library.copy(
                    recent = it.library.recent.copy(loading = true, reloading = page == 1, error = null),
                ),
            )
        }
        recentJob = viewModelScope.launch {
            val r = client.recentVods(page)
            _state.update { it.copy(library = it.library.copy(recent = merge(it.library.recent, r, page))) }
            handleCommon(r)
        }
    }

    fun openChannel(channel: Channel) {
        _state.update { it.copy(library = it.library.copy(selectedChannel = channel, channelVods = VodListState())) }
        loadChannelVods(channel, 1)
    }

    fun closeChannel() {
        channelVodsJob?.cancel()
        _state.update { it.copy(library = it.library.copy(selectedChannel = null, channelVods = VodListState())) }
    }

    /** Reloads the selected channel's VODs starting from page 1. */
    fun reloadChannel() {
        _state.value.library.selectedChannel?.let { loadChannelVods(it, 1) }
    }

    fun loadMoreChannelVods() {
        val lib = _state.value.library
        val ch = lib.selectedChannel ?: return
        if (lib.channelVods.canLoadMore) loadChannelVods(ch, lib.channelVods.page + 1)
    }

    private fun loadChannelVods(channel: Channel, page: Int) {
        channelVodsJob?.cancel()
        _state.update {
            it.copy(
                library = it.library.copy(
                    channelVods = it.library.channelVods.copy(loading = true, reloading = page == 1, error = null),
                ),
            )
        }
        channelVodsJob = viewModelScope.launch {
            val r = client.channelVods(channel.name, page)
            _state.update {
                if (it.library.selectedChannel?.name != channel.name) it
                else it.copy(library = it.library.copy(channelVods = merge(it.library.channelVods, r, page)))
            }
            handleCommon(r)
        }
    }

    private fun merge(old: VodListState, r: ApiResult<VodPage>, page: Int): VodListState = when (r) {
        is ApiResult.Ok -> VodListState(
            // If a VOD is added while paging, the pages shift: skip duplicates.
            vods = if (page == 1) r.value.vods else (old.vods + r.value.vods).distinctBy { it.channel to it.name },
            page = r.value.page,
            totalPages = r.value.totalPages,
        )
        else -> old.copy(loading = false, reloading = false, error = describe(r), errorOnReload = page == 1)
    }

    /** The player detected that the session has expired. */
    fun sessionExpired() = handleCommon(ApiResult.LoggedOut)

    /** State that applies to the whole app. */
    private fun handleCommon(r: ApiResult<*>) {
        when (r) {
            ApiResult.LoggedOut -> if (_state.value.loggedIn) {
                cancelLoads()
                _state.value = AppUiState(
                    loggedIn = false,
                    login = LoginUiState(error = "Session expired. Please sign in again."),
                )
            }
            ApiResult.TermsRequired -> _state.update {
                it.copy(library = it.library.copy(notice = describe(r)))
            }
            else -> Unit
        }
    }

    private fun describe(r: ApiResult<*>): String? = when (r) {
        is ApiResult.Ok -> null
        ApiResult.LoggedOut -> "Not signed in."
        ApiResult.TermsRequired ->
            "Please accept the terms of service once in your browser on the /terms page of your server."
        ApiResult.Forbidden -> "Your account is not allowed to watch VODs."
        ApiResult.NotFound -> "Not found."
        ApiResult.RateLimited -> "Too many requests. Please wait a moment."
        is ApiResult.ServerError -> "Server error (${r.code})."
        is ApiResult.NetworkError -> r.message
    }

    private companion object {
        const val TAG = "StreamVaultApp"
        const val CHANNEL_POLL_MS = 30_000L
    }
}
