package io.github.blackwellcode.streamvault

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import coil3.SingletonImageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import io.github.blackwellcode.streamvault.data.ApiResult
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.LiveWatchHistory
import io.github.blackwellcode.streamvault.data.LoginResult
import io.github.blackwellcode.streamvault.data.ServerAddress
import io.github.blackwellcode.streamvault.data.StreamVaultClient
import io.github.blackwellcode.streamvault.data.displayAddress
import io.github.blackwellcode.streamvault.data.ProgressResult
import io.github.blackwellcode.streamvault.data.Vod
import io.github.blackwellcode.streamvault.data.WatchProgress
import io.github.blackwellcode.streamvault.data.VodPage
import io.github.blackwellcode.streamvault.player.LiveWatchLog
import io.github.blackwellcode.streamvault.player.PositionStore
import io.github.blackwellcode.streamvault.player.ResumeMeta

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
    /** The server offers the Twitch browser to this account. */
    val twitchBrowser: Boolean = false,
    val selectedChannel: Channel? = null,
    val channelVods: VodListState = VodListState(),
    val channelNewestFirst: Boolean = true,
    /** Time watched live according to the server; keeps the last value on errors. */
    val liveWatch: LiveWatchHistory = LiveWatchHistory(),
    /** Notice shown above the library (e.g. consent required). */
    val notice: String? = null,
    /** Incremented when playback positions changed (reload progress bars). */
    val progressVersion: Int = 0,
)

data class AppUiState(
    val loggedIn: Boolean,
    /** Saved session is still being read on startup (Keystore, off the main thread). */
    val starting: Boolean = false,
    val login: LoginUiState = LoginUiState(),
    val library: LibraryUiState = LibraryUiState(),
)

class AppViewModel(app: Application) : AndroidViewModel(app) {

    private val client: StreamVaultClient = (app as StreamVaultApp).client
    private val serverStore: ServerStore = (app as StreamVaultApp).serverStore
    private val positions = PositionStore(app)
    private val resumeMeta = ResumeMeta(app)
    private val lastAccount = LastAccount(app)
    private val liveWatchLog = LiveWatchLog(app)

    private val account = AccountSession(
        scope = viewModelScope,
        lastAccount = lastAccount,
        useServer = ::useServer,
        signIn = client::login,
        signOut = client::logout,
        clearImages = ::clearImages,
        forgetWatchData = {
            positions.clearAll()
            resumeMeta.clear()
            liveWatchLog.clear()
        },
    )

    private val _state = MutableStateFlow(AppUiState(loggedIn = false, starting = true))
    val state: StateFlow<AppUiState> = _state.asStateFlow()

    /** At most one running request per list; new requests cancel the previous one. */
    private var recentJob: Job? = null
    private var channelsJob: Job? = null
    private var channelVodsJob: Job? = null
    private var progressJob: Job? = null
    private var retryJob: Job? = null
    private var liveWatchJob: Job? = null
    private var autoRetries = 0

    /** Account positions are synced; only after that may live watch progress set a position. */
    private var progressSynced = false

    /** Recording settings per channel; usable only by admins. */
    val channelManager = ChannelManager(client, viewModelScope)

    init {
        viewModelScope.launch {
            val hasSession = withContext(Dispatchers.IO) { client.hasStoredSession() }
            _state.update { if (it.starting) it.copy(loggedIn = hasSession, starting = false) else it }
            if (_state.value.loggedIn) {
                refresh()
                rememberAccount()
            }
        }
    }

    /** A session from before the app remembered accounts: ask the server once whose it is. */
    private suspend fun rememberAccount() {
        if (lastAccount.known) return
        val server = client.baseUrl
        lastAccount.rememberIfUnknown(server)
        when (val r = client.alertsKeepingSession()) {
            is ApiResult.Ok -> if (client.baseUrl == server) lastAccount.rememberIfUnknown(server, r.value.user)
            else -> Log.w(TAG, "Could not determine the signed-in account: $r")
        }
    }

    private fun cancelLoads() {
        recentJob?.cancel()
        channelsJob?.cancel()
        channelVodsJob?.cancel()
        progressJob?.cancel()
        retryJob?.cancel()
        liveWatchJob?.cancel()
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
        account.login(address, username, password) { result ->
            val message = when (result) {
                LoginResult.Success, LoginResult.TermsRequired -> null
                LoginResult.WrongCredentials -> "Incorrect username or password."
                LoginResult.RateLimited -> "Too many requests. Please wait a moment."
                is LoginResult.Failed -> "Sign-in failed: ${result.reason}"
            }
            if (message != null) {
                _state.update { it.copy(login = LoginUiState(error = message)) }
            } else {
                progressSynced = false
                _state.value = AppUiState(loggedIn = true)
                refresh()
            }
        }
    }

    fun logout() {
        cancelLoads()
        _state.value = AppUiState(loggedIn = false)
        account.logout()
    }

    private suspend fun clearImages() {
        val loader = SingletonImageLoader.get(getApplication())
        loader.memoryCache?.clear()
        withContext(Dispatchers.IO) { loader.diskCache?.clear() }
    }

    /** Reloads "Latest" and the channel list; existing entries stay visible until the response arrives. */
    fun refresh() {
        autoRetries = 0
        reload()
    }

    private fun reload() {
        if (!_state.value.loggedIn) return
        retryJob?.cancel()
        _state.update { it.copy(library = it.library.copy(notice = null)) }
        loadRecent(1)
        syncProgress()
        reloadLiveWatch()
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
                val twitch = when (r) {
                    is ApiResult.Ok -> r.value.twitchBrowser
                    ApiResult.NotFound -> false
                    else -> it.library.twitchBrowser
                }
                it.copy(library = it.library.copy(channels = channels, twitchBrowser = twitch, channelsLoading = false, channelsError = error))
            }
            if (r !is ApiResult.NotFound) handleCommon(r)
            if (r is ApiResult.NetworkError) retryLater()
        }
    }

    /** Fetches time watched live. Older servers do not support it (404): hide the display then. */
    fun reloadLiveWatch() {
        if (!_state.value.loggedIn) return
        liveWatchJob?.cancel()
        liveWatchJob = viewModelScope.launch {
            when (val r = client.liveWatch()) {
                is ApiResult.Ok -> _state.update { it.copy(library = it.library.copy(liveWatch = r.value)) }
                else -> Log.w(TAG, "Could not fetch time watched live: $r")
            }
        }
    }

    /** Briefly offline (phone just woke up): retry automatically a few times. */
    private fun retryLater() {
        if (autoRetries >= RETRY_DELAYS_MS.size) return
        val waitMs = RETRY_DELAYS_MS[autoRetries++]
        retryJob = viewModelScope.launch {
            delay(waitMs)
            // Do not cancel itself: reload() cancels a waiting retry.
            retryJob = null
            reload()
        }
    }

    /** Sets the position on loaded VODs from what was already watched live. */
    private fun applyLiveWatched() {
        if (!progressSynced) return
        val lib = _state.value.library
        var changed = false
        for (vod in (lib.recent.vods + lib.channelVods.vods).distinctBy { it.channel to it.name }) {
            val watched = liveWatchLog.watchedIn(vod) ?: continue
            liveWatchLog.markApplied(vod, watched)
            // Watched further or marked as a VOD since then (including on another device): that position is newer.
            if (watched.watchedUntilMs <= positions.savedAt(vod.channel, vod.name)) continue
            changed = true
            if (watched.done) {
                positions.markDone(vod.channel, vod.name)
            } else {
                positions.put(vod.channel, vod.name, watched.positionMs, vod.durationSec * 1_000L)
                resumeMeta.put(vod)
            }
            (getApplication<StreamVaultApp>()).appScope.launch {
                markMutex.withLock {
                    val durationSec = vod.durationSec.toDouble()
                    if (watched.done) {
                        uploadDone(vod.channel, vod.name, durationSec)
                    } else {
                        val saved = client.saveProgress(
                            vod.channel, vod.name,
                            positionSec = watched.positionMs / 1_000.0, durationSec = durationSec, done = false,
                        )
                        if (saved != null) positions.restamp(vod.channel, vod.name, saved * 1_000L)
                    }
                }
            }
        }
        if (changed) bumpProgress()
    }

    /**
     * Fetches all account playback positions once and merges them locally. If the server does not
     * have this endpoint yet (404), the library stays local-only with no notice.
     */
    private fun syncProgress() {
        progressJob?.cancel()
        progressSynced = false
        progressJob = viewModelScope.launch {
            var r = client.progress()
            for (waitMs in RETRY_DELAYS_MS) {
                if (r !is ProgressResult.Failed) break
                delay(waitMs)
                r = client.progress()
            }
            when (r) {
                is ProgressResult.Ok -> {
                    withContext(Dispatchers.IO) { positions.merge(r.items) }
                    bumpProgress()
                    progressSynced = true
                    applyLiveWatched()
                    pushLocalDone(r.items)
                }
                ProgressResult.NotSupported -> {
                    progressSynced = true
                    applyLiveWatched()
                }
                ProgressResult.LoggedOut -> handleCommon(ApiResult.LoggedOut)
                is ProgressResult.Failed -> Log.e(TAG, "Could not fetch playback position: ${r.reason}")
            }
        }
    }

    /** Sends "watched" status the server does not know about yet (e.g. finished watching offline). */
    private suspend fun pushLocalDone(items: List<WatchProgress>) {
        items
            .filter {
                !it.done && positions.isDone(it.channel, it.filename) &&
                    it.updatedTs * 1_000L < positions.savedAt(it.channel, it.filename)
            }
            .take(MAX_DONE_UPLOADS)
            .forEach { uploadDone(it.channel, it.filename, it.durationSec) }
    }

    private suspend fun uploadDone(channel: String, name: String, durationSec: Double) {
        val saved = client.saveProgress(channel, name, positionSec = durationSec, durationSec = durationSec, done = true)
        if (saved != null) positions.restamp(channel, name, saved * 1_000L)
    }

    private fun bumpProgress() = _state.update {
        it.copy(library = it.library.copy(progressVersion = it.library.progressVersion + 1))
    }

    /** Mutex is fair: reports go out in tap order. */
    private val markMutex = Mutex()

    /** Marks a VOD as watched, locally and in the account. */
    fun markWatched(vod: Vod) {
        positions.markDone(vod.channel, vod.name)
        bumpProgress()
        (getApplication<StreamVaultApp>()).appScope.launch {
            // Sequentially, otherwise rapid toggling could arrive at the server in the wrong order.
            markMutex.withLock { uploadDone(vod.channel, vod.name, vod.durationSec.toDouble()) }
        }
    }

    /** Clears position and "watched" status; also removes the VOD from "Continue watching". */
    fun markUnwatched(vod: Vod) {
        positions.clear(vod.channel, vod.name)
        bumpProgress()
        (getApplication<StreamVaultApp>()).appScope.launch {
            markMutex.withLock {
                client.saveProgress(vod.channel, vod.name, positionSec = 0.0, durationSec = vod.durationSec.toDouble(), done = false)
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
            applyLiveWatched()
        }
    }

    fun openChannel(channel: Channel) {
        _state.update {
            it.copy(
                library = it.library.copy(
                    selectedChannel = channel,
                    channelVods = VodListState(),
                    channelNewestFirst = true,
                ),
            )
        }
        loadChannelVods(channel, 1)
    }

    fun setChannelSort(newestFirst: Boolean) {
        val lib = _state.value.library
        val channel = lib.selectedChannel ?: return
        if (lib.channelNewestFirst == newestFirst) return
        _state.update {
            it.copy(
                library = it.library.copy(
                    channelNewestFirst = newestFirst,
                    channelVods = VodListState(),
                ),
            )
        }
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
        val newestFirst = _state.value.library.channelNewestFirst
        _state.update {
            it.copy(
                library = it.library.copy(
                    channelVods = it.library.channelVods.copy(loading = true, reloading = page == 1, error = null),
                ),
            )
        }
        channelVodsJob = viewModelScope.launch {
            val r = client.channelVods(channel.name, page, newestFirst = newestFirst)
            _state.update {
                if (it.library.selectedChannel?.name != channel.name) it
                else it.copy(library = it.library.copy(channelVods = merge(it.library.channelVods, r, page)))
            }
            handleCommon(r)
            applyLiveWatched()
        }
    }

    private fun merge(old: VodListState, r: ApiResult<VodPage>, page: Int): VodListState = when (r) {
        is ApiResult.Ok -> VodListState(
            vods = if (page == 1) r.value.vods else old.vods + r.value.vods,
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
        const val MAX_DONE_UPLOADS = 20
        val RETRY_DELAYS_MS = longArrayOf(3_000L, 8_000L, 20_000L)
    }
}
