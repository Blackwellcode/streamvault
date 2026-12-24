package io.github.blackwellcode.streamvault.live

import android.graphics.Bitmap
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import io.github.blackwellcode.streamvault.data.AccountAlerts
import io.github.blackwellcode.streamvault.data.ApiResult
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.ChannelList
import io.github.blackwellcode.streamvault.data.TwitchChannel

/** Shows and dismisses alerts; the real implementation is [LiveAlertNotifier]. */
interface LiveAlertSink {
    /** [own]: self-recorded channel, otherwise one from the watchlist (determines what “Stop alerting” toggles).
     *  [picture]: streamer picture, null = unavailable. */
    fun show(login: String, channel: Channel, own: Boolean, picture: Bitmap?)
    fun remove(login: String)
    fun removeAll()

    /** Session expired: without signing in again there are no more alerts. */
    fun showSignInNeeded()
    fun removeSignInNeeded()
}

/** Per-channel “Alert” toggle in the account so PC and phone share the same settings. */
interface LiveAlertServer {
    /** Only explicitly set toggles. NotFound: the server does not support this yet. */
    suspend fun load(): ApiResult<AccountAlerts>
    suspend fun save(login: String, on: Boolean): Boolean
}

/**
 * Asks the server for live channels and reports newly started ones. The background job and the open app use
 * the same place and the same saved state, so each stream is reported only once.
 */
class LiveAlertCenter(
    private val store: LiveAlertStore,
    private val sink: LiveAlertSink,
    private val channels: suspend () -> ApiResult<ChannelList>,
    private val pins: suspend () -> ApiResult<List<TwitchChannel>>,
    private val now: () -> Long,
    private val minuteOfDay: () -> Int,
    private val server: LiveAlertServer? = null,
    private val picture: suspend (Channel) -> Bitmap? = { null },
    /** Sends changed toggles immediately; without it, only at the next check. */
    private val scope: CoroutineScope? = null,
    private val logError: (String) -> Unit = { Log.e(TAG, it) },
) {
    val settings get() = store.settings
    val history get() = store.history

    private val checking = Mutex()
    private val syncing = Mutex()

    /** Increments on every reset; a response from before that is discarded. */
    private var epoch = 0

    /** Counts sign-outs: after that, a running sync must no longer adopt or upload anything. */
    private var signOuts = 0

    /** Login of the stream that is currently open: no alert for it. */
    private var watching: String? = null

    /**
     * Query once and report. Errors leave the saved state as it is; the next fetch catches up.
     * [background]: nobody is looking at the app; an expired session is then reported once.
     */
    suspend fun check(background: Boolean = false) = checking.withLock {
        if (!settings.value.enabled) return@withLock
        sync()
        val started = synchronized(this) { epoch }
        val answer = channels()
        if (answer == ApiResult.LoggedOut && background) signInNeeded(started)
        val list = answer.valueOrLog("Channels") ?: return@withLock
        signedIn()
        val wantsPins = list.twitchBrowser && settings.value.wanted.isNotEmpty()
        val pinned = if (wantsPins) pins().valueOrLog("Watchlist") else null
        val alerts = apply(started, liveCandidates(list.channels, pinned.orEmpty()), complete = pinned != null)
        coroutineScope { alerts.forEach { launch { announce(started, it) } } }
    }

    private fun signInNeeded(startedEpoch: Int) = synchronized(this) {
        if (startedEpoch != epoch || store.signInAsked) return@synchronized
        store.signInAsked = true
        sink.showSignInNeeded()
    }

    private fun signedIn() = synchronized(this) {
        if (!store.signInAsked) return@synchronized
        store.signInAsked = false
        sink.removeSignInNeeded()
    }

    /** Shows the alert with the streamer picture; if the picture takes too long or the job ends, the alert is shown without it. */
    private suspend fun announce(startedEpoch: Int, c: LiveCandidate) {
        var image: Bitmap? = null
        try {
            image = withTimeoutOrNull(StreamerPictures.TIMEOUT_MS) { picture(c.channel) }
        } finally {
            synchronized(this) {
                // While loading, the user may have signed out, switched it off, or opened the stream.
                if (startedEpoch == epoch && settings.value.isOn(c.login, c.own) && c.login != watching) {
                    sink.show(c.login, c.channel, c.own, image)
                }
            }
        }
    }

    /**
     * Syncs the toggles per channel with the account: the server state applies, except for those changed here and not yet
     * uploaded. The very first time, this device's previous toggles, which are still missing there, are also uploaded.
     */
    suspend fun sync() = syncing.withLock {
        val server = server ?: return@withLock
        val session = synchronized(this) { signOuts }
        when (val answer = server.load()) {
            is ApiResult.Ok -> push(server, session, merge(session, answer.value))
            // Old server or missing permission: the toggles apply only on this device, as before.
            ApiResult.NotFound, ApiResult.Forbidden -> synchronized(this) { if (session == signOuts) store.pending = emptyMap() }
            else -> logError("Live alerts: toggles not retrievable: $answer")
        }
    }

    /** Adopts the server's toggles and returns what still needs to be uploaded. */
    private fun merge(session: Int, remote: AccountAlerts): Map<String, Boolean> = synchronized(this) {
        if (session != signOuts) return@synchronized emptyMap()
        val before = settings.value.explicit
        val known = store.account
        val upload = when (known) {
            null -> before - remote.values.keys + store.pending
            remote.user -> store.pending
            else -> emptyMap()
        }
        if (known != null && known != remote.user) {
            // Another account on this device: the previous account's toggles are irrelevant here.
            store.update { it.copy(muted = emptySet(), wanted = emptySet()) }
        }
        store.pending = upload
        store.account = remote.user
        val changed = (remote.values - upload.keys).filter { (login, on) -> before[login] != on }
        // Channels not yet reported: a stream already running is not new. Your own channels were always monitored.
        val fresh = changed.filterValues { it }.keys - store.own
        if (fresh.isNotEmpty()) store.memory = store.memory.let { it.copy(live = it.live - fresh) }
        val current = settings.value.explicit
        val apply = (remote.values - upload.keys).filter { (login, on) -> current[login] != on }
        if (apply.isNotEmpty()) store.update { apply.entries.fold(it) { s, (login, on) -> s.with(login, on) } }
        changed.filterValues { !it }.keys.forEach(sink::remove)
        upload
    }

    private suspend fun push(server: LiveAlertServer, session: Int, upload: Map<String, Boolean>) {
        var failures = 0
        for ((login, on) in upload) {
            // Otherwise, after signing out, the toggle would go into the next account.
            if (synchronized(this) { session != signOuts }) return
            if (server.save(login, on)) {
                synchronized(this) {
                    // Switched again in the meantime: the new value still needs to go up.
                    if (store.pending[login] == on) store.pending -= login
                }
                continue
            }
            logError("Live alerts: toggles not transferred, next attempt at the next check")
            // A rejected channel does not hold up the others, an outage does not hold up the check for long.
            if (++failures == MAX_FAILURES) return
        }
    }

    private fun <T> ApiResult<T>.valueOrLog(what: String): T? {
        if (this is ApiResult.Ok) return value
        logError("Live check: $what not retrievable: $this")
        return null
    }

    private fun apply(startedEpoch: Int, candidates: List<LiveCandidate>, complete: Boolean): List<LiveCandidate> = synchronized(this) {
        if (startedEpoch != epoch) return@synchronized emptyList()
        store.own = candidates.filter { it.own }.map { it.login }.toSet()
        val change = detectLive(store.memory, candidates, complete, now())
        // Remember first, then report: if the process ends in between, an alert is more likely to be missing than duplicated.
        store.memory = change.memory
        change.ended.forEach(sink::remove)
        val s = settings.value
        val started = change.started.filter { s.isOn(it.login, it.own) && it.login != watching }
        if (started.isEmpty()) return@synchronized emptyList()
        val silent = s.quiet.covers(minuteOfDay()) || s.isPaused(now())
        store.setHistory(LiveAlertEntry.add(history.value, started.map { LiveAlertEntry(it.login, it.channel.displayName, now(), silent) }))
        if (silent) emptyList() else started
    }

    fun setEnabled(on: Boolean) = synchronized(this) {
        if (on == settings.value.enabled) return@synchronized
        store.update { it.copy(enabled = on) }
        // The state from before the pause is outdated: start anew instead of reporting streams already running afterwards.
        forget()
    }

    /** Toggles the channel; the result is the ongoing transfer to the account. */
    fun setChannel(login: String, own: Boolean, on: Boolean): Job? {
        change(login, own, on)
        return scope?.launch { sync() }
    }

    /** Like [setChannel] for many channels (login → own channel), but with a single sync. */
    fun setChannels(channels: Map<String, Boolean>, on: Boolean): Job? {
        if (channels.isEmpty()) return null
        channels.forEach { (login, own) -> change(login, own, on) }
        return scope?.launch { sync() }
    }

    private fun change(login: String, own: Boolean, on: Boolean) = synchronized(this) {
        if (!own && on) {
            // The watchlist was not queried because it was not wanted; an old state would report a running stream.
            val m = store.memory
            store.memory = m.copy(live = m.live - login)
        }
        store.update { it.with(login, on) }
        if (server != null) store.pending += login to on
        if (!on) sink.remove(login)
    }

    fun setQuiet(quiet: QuietHours) = store.update { it.copy(quiet = quiet) }

    /** No alerts until [until] (ms); 0 ends the pause. What goes live during the pause appears only in the history. */
    fun pause(until: Long) = store.update { it.copy(pausedUntil = until) }

    /** The live player shows [login] (null = none); a persistent alert for it disappears. */
    fun watching(login: String?) = synchronized(this) {
        watching = login
        if (login != null) sink.remove(login)
    }

    /** Signed out: remove alerts, forget the account's saved state and history; the settings remain. */
    fun signedOut() = synchronized(this) {
        forget()
        signedIn()
        store.setHistory(emptyList())
        // Pending changes remain for the same account; for a different account, the next sync discards them.
        signOuts++
    }

    private fun forget() {
        epoch++
        store.memory = LiveAlertMemory()
        sink.removeAll()
    }

    private companion object {
        const val TAG = "StreamVaultLiveAlerts"
        const val MAX_FAILURES = 3
    }
}
