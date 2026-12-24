package io.github.blackwellcode.streamvault

import io.github.blackwellcode.streamvault.admin.ActionMessage
import io.github.blackwellcode.streamvault.admin.ActionOutcome
import io.github.blackwellcode.streamvault.admin.AdminClient
import io.github.blackwellcode.streamvault.admin.AdminResult
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.TwitchApi
import io.github.blackwellcode.streamvault.data.TwitchChannel
import io.github.blackwellcode.streamvault.data.TwitchResult
import io.github.blackwellcode.streamvault.data.twitchPlayerChannel
import io.github.blackwellcode.streamvault.platform.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch

/** Recording of Twitch channels on the server; the real way is [AdminTwitchRecorder]. */
interface TwitchRecorder {
    /** Logins of all Twitch channels registered on the server; the value says whether they are recorded. */
    suspend fun sources(): AdminResult<Map<String, Boolean>>

    /** Registers a new channel with recording. */
    suspend fun add(login: String): AdminResult<ActionOutcome>

    /** Toggles the recording of a channel that is already registered. */
    suspend fun setRecord(login: String, on: Boolean): AdminResult<ActionOutcome>
}

class AdminTwitchRecorder(private val client: AdminClient) : TwitchRecorder {
    override suspend fun sources(): AdminResult<Map<String, Boolean>> = when (val r = client.overview()) {
        is AdminResult.Ok ->
            // Without the list every channel would look new, and registering it would overwrite existing ones.
            // A new server has no channels yet; its empty list is fine.
            if (r.value.channelsMissing) AdminResult.Failed("Channel list unavailable")
            else AdminResult.Ok(
                r.value.archives.flatMap { it.sources }
                    .filterNot { it.platform.equals("youtube", ignoreCase = true) }
                    .associate { it.name.lowercase() to it.record },
            )
        is AdminResult.Failed -> r
        AdminResult.LoggedOut -> AdminResult.LoggedOut
        AdminResult.Forbidden -> AdminResult.Forbidden
        AdminResult.NotSupported -> AdminResult.NotSupported
    }

    override suspend fun add(login: String): AdminResult<ActionOutcome> =
        // YouTube sources are named like this on the server; a Twitch channel of the same name would overwrite one.
        if (login.endsWith("_youtube")) AdminResult.Failed("This name is reserved for YouTube sources.")
        else client.post(listOf("channels", "add"), mapOf("channel" to login, "archive_name" to "", "mode" to "record"))

    override suspend fun setRecord(login: String, on: Boolean) =
        client.post(listOf("channels", "source_record", login), mapOf("enabled" to if (on) "1" else "0"))
}

data class TwitchFavoritesState(
    /** Logins for which a Windows notification is wanted. */
    val notify: Set<String> = emptySet(),
    /** Logins the server records; null = not known (yet). */
    val recorded: Set<String>? = null,
    /** All logins registered on the server; null = not known (yet). */
    val server: Set<String>? = null,
    /** Logins whose recording is currently being toggled. */
    val busy: Set<String> = emptySet(),
    val message: ActionMessage? = null,
)

/**
 * What a favorite can do: just be remembered, trigger a Windows notification or be recorded by the server.
 * The favorites themselves are the watchlist on the server ([TwitchBrowserModel]), the same one the phone
 * uses; the wish for notifications is stored on this PC ([prefs]) and carried to the account via [onNotify].
 */
class TwitchFavorites(
    private val model: TwitchBrowserModel,
    private val api: TwitchApi,
    private val recorder: TwitchRecorder,
    private val scope: CoroutineScope,
    private val prefs: Prefs,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow(TwitchFavoritesState(notify = parse(prefs.getString(KEY_NOTIFY, null))))
    val state: StateFlow<TwitchFavoritesState> = _state.asStateFlow()

    /** After a change by the user, see [setNotify]. */
    var onNotify: (login: String, on: Boolean) -> Unit = { _, _ -> }

    /** The wish ended because the star was removed. */
    var onNotifyDropped: (login: String) -> Unit = {}

    private var recordedJob: Job? = null
    private var recordedAt: Long? = null
    private val recordJobs = mutableMapOf<String, Job>()

    /** When the Twitch page opens: fetch the recording state if it is missing or old; [force] always asks again. */
    fun refresh(force: Boolean = false) {
        val age = recordedAt?.takeUnless { force }?.let { now() - it }
        if (age != null && age < RECORDED_MAX_AGE_MS || recordedJob?.isActive == true) return
        recordedJob = scope.launch {
            when (val r = recorder.sources()) {
                // If a toggle is running meanwhile, its own answer takes precedence.
                is AdminResult.Ok -> if (recordJobs.isEmpty()) showSources(r.value)
                else -> Unit // The display stays "unknown"; a toggle asks itself and reports the error.
            }
        }
    }

    fun addOnly(channel: TwitchChannel) = pin(channel)

    fun remove(channel: TwitchChannel) {
        if (channel.login in model.state.value.pinned) {
            model.togglePin(channel)
            // If a change for this channel is still running, the click had no effect: do not remove by halves.
            if (channel.login in model.state.value.pinned) return
        }
        dropNotify(channel.login)
        if (_state.value.recorded?.contains(channel.login) == true) {
            show(true, "${channel.displayName} is no longer a favorite, but is still being recorded.")
        }
    }

    fun setNotify(channel: TwitchChannel, on: Boolean) {
        if (on) togglePinOn(channel)
        applyNotify(channel.login, on)
        onNotify(channel.login, on)
    }

    /** Like [setNotify], but without a star and without telling [onNotify]: the value comes from the account. */
    fun applyNotify(login: String, on: Boolean) {
        if (login in _state.value.notify != on) saveNotify { if (on) it + login else it - login }
    }

    /** Another account signed in: the wishes of the previous one no longer apply. */
    fun clearNotify() = saveNotify { emptySet() }

    /** The star is gone, and with it the wish. */
    fun dropNotify(login: String) {
        if (login !in _state.value.notify) return
        applyNotify(login, false)
        onNotifyDropped(login)
    }

    /** Turns recording on the server on or off; first asks whether the channel is already registered there. */
    fun setRecord(channel: TwitchChannel, on: Boolean) {
        val login = channel.login
        if (recordJobs.containsKey(login)) return
        if (on) pin(channel)
        recordedJob?.cancel()
        _state.update { it.copy(busy = it.busy + login, message = null) }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                switchRecord(channel, on)
            } finally {
                // After signing out there may already be a new job for the same channel here.
                if (recordJobs[login] === coroutineContext[Job]) {
                    recordJobs.remove(login)
                    _state.update { it.copy(busy = it.busy - login) }
                }
            }
        }
        // Register first, then start: the call can finish immediately and remove itself again.
        recordJobs[login] = job
        job.start()
    }

    private suspend fun switchRecord(channel: TwitchChannel, on: Boolean) {
        val login = channel.login
        val sources = when (val r = recorder.sources()) {
            is AdminResult.Ok -> r.value
            else -> return show(false, errorText(r))
        }
        val known = sources[login]
        val result = when {
            known == on || known == null && !on -> null // Already as wanted.
            known == null -> recorder.add(login)
            else -> recorder.setRecord(login, on)
        }
        when {
            result != null && result !is AdminResult.Ok -> {
                applySource(sources, login, known)
                show(false, errorText(result))
            }
            result is AdminResult.Ok && !result.value.ok -> {
                applySource(sources, login, known)
                show(false, result.value.message ?: "The recording could not be toggled.")
            }
            else -> {
                applySource(sources, login, if (known == null && !on) null else on)
                show(true, "${channel.displayName} is ${if (on) "now" else "no longer"} being recorded.")
            }
        }
    }

    fun messageShown() = _state.update { it.copy(message = null) }

    /** On sign-out: end running calls, forget the server state; the wish for notifications stays. */
    fun reset() {
        recordedJob?.cancel()
        recordJobs.values.toList().forEach { it.cancel() }
        recordJobs.clear()
        recordedAt = null
        _state.update { TwitchFavoritesState(notify = it.notify) }
    }

    /**
     * As long as notifications are wanted, regularly asks for the favorites and reports those that went live.
     * Runs until the caller cancels.
     */
    suspend fun watch(onLive: (List<TwitchChannel>) -> Unit) {
        state.map { it.notify.isNotEmpty() }.distinctUntilChanged().collectLatest { wanted ->
            if (!wanted) return@collectLatest
            val tracker = FavoriteLiveTracker(now)
            while (true) {
                val result = api.twitchPins()
                if (result is TwitchResult.Ok) {
                    val fresh = tracker.update(result.value).filter { it.login in _state.value.notify }
                    if (fresh.isNotEmpty()) onLive(fresh)
                }
                delay(WATCH_MS)
            }
        }
    }

    private fun pin(channel: TwitchChannel) {
        if (channel.login in model.state.value.pinned) return
        // An old wish (e.g. the favorite was removed on another device) must not return unnoticed.
        applyNotify(channel.login, false)
        togglePinOn(channel)
    }

    private fun togglePinOn(channel: TwitchChannel) {
        if (channel.login !in model.state.value.pinned) model.togglePin(channel)
    }

    private fun saveNotify(change: (Set<String>) -> Set<String>) {
        val next = _state.updateAndGet { it.copy(notify = change(it.notify)) }.notify
        prefs.edit().putString(KEY_NOTIFY, next.sorted().joinToString(",")).apply()
    }

    private fun showSources(sources: Map<String, Boolean>) {
        recordedAt = now()
        _state.update { it.copy(recorded = sources.filterValues { on -> on }.keys, server = sources.keys) }
    }

    /**
     * Applies only the state of one login to the display so that simultaneous toggles of other channels
     * are not overwritten. If nothing is known yet, the whole server state [all] applies.
     */
    private fun applySource(all: Map<String, Boolean>, login: String, record: Boolean?) {
        val server = _state.value.server
        val recorded = _state.value.recorded
        if (server == null || recorded == null) return showSources(if (record == null) all - login else all + (login to record))
        recordedAt = now()
        _state.update {
            it.copy(
                recorded = if (record == true) recorded + login else recorded - login,
                server = if (record != null) server + login else server - login,
            )
        }
    }

    private fun show(ok: Boolean, text: String) = _state.update { it.copy(message = ActionMessage(ok, text)) }

    private fun errorText(r: AdminResult<*>): String = "Recording not toggled: " + when (r) {
        is AdminResult.Failed -> r.message
        AdminResult.LoggedOut -> "Please sign in again."
        AdminResult.Forbidden -> "Only admins can do that."
        else -> "The server does not support this."
    }

    private companion object {
        const val KEY_NOTIFY = "favorite_notify"
        const val WATCH_MS = 60_000L
        const val RECORDED_MAX_AGE_MS = 10 * 60_000L

        fun parse(raw: String?): Set<String> =
            raw?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()
    }
}

/**
 * Favorites that are live according to Twitch, as cards for the Live page. Whoever is already live there is
 * missing here; an own channel that is not being recorded right now comes with its data (clips, archive), but as live.
 */
fun favoriteLiveChannels(server: List<Channel>?, favorites: List<TwitchChannel>): List<Channel> {
    val own = server.orEmpty()
    return favorites.filter { it.live }.distinctBy { it.login }.mapNotNull { f ->
        val mine = own.filter { it.liveKey.equals(f.login, ignoreCase = true) || it.name.equals(f.login, ignoreCase = true) }
        if (mine.any { it.live }) return@mapNotNull null
        val base = twitchPlayerChannel(f.login, f.displayName, f.title, f.gameName, f.viewers, null)
            .copy(avatarUrl = f.avatarUrl)
        mine.firstOrNull()?.copy(
            live = true,
            twitchLive = true,
            viewers = f.viewers,
            twitchTitle = base.twitchTitle,
            twitchGame = base.twitchGame,
        ) ?: base
    }
}

/**
 * "My streamers": all own channels and all favorites. A favorite that went live shows an own channel as live;
 * favorites without an own channel follow as foreign channels.
 */
fun favoriteStreamers(server: List<Channel>?, favorites: List<TwitchChannel>): List<Channel> {
    val own = server.orEmpty()
    val live = favoriteLiveChannels(own, favorites)
    val ownNames = own.mapTo(HashSet()) { it.name }
    val liveOwn = live.filter { it.name in ownNames }.associateBy { it.name }
    val known = own.flatMapTo(HashSet()) { listOf(it.name.lowercase(), it.liveKey.lowercase()) }
    val offline = favorites
        .filter { !it.live && it.login.lowercase() !in known }
        .distinctBy { it.login }
        .map { f ->
            Channel(
                name = f.login, displayName = f.displayName, avatarUrl = f.avatarUrl, live = false,
                vodCount = 0, latestTs = 0L, twitchLogin = f.login, foreign = true,
            )
        }
    return (own.map { liveOwn[it.name] ?: it } + live.filter { it.name !in ownNames } + offline).distinctBy { it.name }
}

/**
 * Detects favorites that went live between two queries. Only those that were confirmed offline before count:
 * a channel that is made a favorite while watching does not report itself right away.
 */
class FavoriteLiveTracker(
    private val clock: () -> Long = System::currentTimeMillis,
    private val cooldownMs: Long = 10 * 60_000L,
) {
    private var live = emptyMap<String, Boolean>()
    private val lastAlert = HashMap<String, Long>()

    fun update(favorites: List<TwitchChannel>): List<TwitchChannel> {
        val before = live
        // If Twitch is unreachable, the last known state remains.
        live = favorites.mapNotNull { c ->
            (if (c.statusKnown || c.live) c.live else before[c.login])?.let { c.login to it }
        }.toMap()
        val now = clock()
        return favorites.distinctBy { it.login }
            .filter { it.live && before[it.login] == false }
            .filter { c -> lastAlert[c.login]?.let { now - it >= cooldownMs } ?: true }
            .onEach { lastAlert[it.login] = now }
    }
}
