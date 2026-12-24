package io.github.blackwellcode.streamvault.desktop.live

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import io.github.blackwellcode.streamvault.TwitchFavorites
import io.github.blackwellcode.streamvault.data.AccountAlerts
import io.github.blackwellcode.streamvault.data.Channel as StreamChannel
import io.github.blackwellcode.streamvault.data.TwitchError
import io.github.blackwellcode.streamvault.data.TwitchParsing
import io.github.blackwellcode.streamvault.data.TwitchResult
import io.github.blackwellcode.streamvault.platform.Log
import io.github.blackwellcode.streamvault.platform.Prefs
import io.github.blackwellcode.streamvault.ui.streamChannel

/** The alert switch of each channel in the account, so that PC and phone share the same ones. */
interface AlertAccount {
    /** Explicitly set switches only; [TwitchError.NotFound]: the server does not support this yet. */
    suspend fun load(): TwitchResult<AccountAlerts>
    suspend fun save(login: String, on: Boolean): TwitchResult<Unit>
}

/**
 * Keeps the alert switches of this PC in step with the account: the server wins, except for switches changed here
 * that have not been transferred yet. The very first time, existing switches that are missing there are uploaded too.
 * On the PC, own channels live in [alerts] (default on) and all others in [favorites] (default off); on the
 * server only the Twitch login counts. Use on the UI thread only.
 */
class AlertSync(
    private val alerts: LiveAlertPrefs,
    private val favorites: TwitchFavorites,
    private val own: () -> List<StreamChannel>?,
    private val account: AlertAccount,
    /** Address of the current server: the same user name on another server is another account. */
    private val server: () -> String,
    /** Own file: each [Prefs] writes its whole file and would otherwise overwrite the settings of [LiveAlertPrefs]. */
    private val prefs: Prefs = Prefs.named("alert_sync"),
) {
    /** Server and user that [pending] and the switches of this PC belong to; null = never synced. */
    private var owner: String? = prefs.getString(KEY_OWNER, null)

    /** Changed here but not transferred yet. */
    private var pending = parse(prefs.getString(KEY_PENDING, null))

    /**
     * Changed since signing in, before it was known which account this is. Stored because the sign-in survives a
     * restart; it expires on sign-out, otherwise the next account would get it.
     */
    private var early = parse(prefs.getString(KEY_EARLY, null))
    private var signedIn = false
    private var confirmed = false

    /** Wakes [run] after a change; several at once count as one. */
    private val wake = Channel<Unit>(Channel.CONFLATED)

    init {
        alerts.onMuted = { name, muted -> ownNames().entries.firstOrNull { name in it.value }?.let { switched(it.key, !muted) } }
        favorites.onNotify = ::switched
        // Taking the star away does not mute an own channel: it alerts without a star too.
        favorites.onNotifyDropped = { login -> if (own() != null && login !in ownNames()) switched(login, false) }
    }

    /** From now on, changes belong to the signed-in account. */
    fun signedIn() {
        signedIn = true
    }

    /** Signed out or session expired. Do not call while it is still open at startup whether someone is signed in. */
    fun signedOut() {
        signedIn = false
        confirmed = false
        saveEarly(emptyMap())
    }

    /**
     * Syncs until the caller cancels. That must happen on sign-out: it also ends a running write call,
     * which would otherwise be repeated with the session of the next account.
     */
    suspend fun run() {
        try {
            while (true) {
                val wait = if (sync()) POLL_MS else UNSUPPORTED_MS
                withTimeoutOrNull(wait) { wake.receive() }
            }
        } finally {
            confirmed = false
        }
    }

    private fun switched(login: String, on: Boolean) {
        if (!TwitchParsing.isLogin(login)) return
        apply(login, on, ownNames())
        // Without a sign-in the change belongs to no account.
        if (!signedIn) return
        if (confirmed) savePending(pending + (login to on)) else saveEarly(early + (login to on))
        wake.trySend(Unit)
    }

    /** false = this server or account cannot do it; ask less often, the switches then only apply here. */
    private suspend fun sync(): Boolean {
        val address = server()
        when (val r = account.load()) {
            is TwitchResult.Ok -> {
                merge(address, r.value)
                push()
            }
            is TwitchResult.Failed -> {
                if (r.error == TwitchError.NotFound || r.error == TwitchError.Forbidden) return false
                Log.w(TAG, "Alert switches could not be loaded: ${r.error}")
            }
        }
        return true
    }

    private fun merge(address: String, remote: AccountAlerts) {
        val names = ownNames()
        val known = owner
        val current = "$address|${remote.user}"
        // Signing in accepts the name in any letter case.
        val same = known.equals(current, ignoreCase = true)
        val upload = when {
            known == null -> explicit(names) - remote.values.keys + early
            same -> pending + early
            else -> early
        }
        if (known != null && !same) {
            // Another account on this PC: the previous one's switches are none of its business. YouTube sources belong to the PC.
            names.values.flatten().forEach { alerts.applyMuted(it, false) }
            favorites.clearNotify()
        }
        owner = current
        prefs.edit().putString(KEY_OWNER, current).putString(KEY_PENDING, format(upload)).remove(KEY_EARLY).apply()
        pending = upload
        early = emptyMap()
        confirmed = true
        (remote.values + upload).forEach { (login, on) -> apply(login, on, names) }
    }

    private suspend fun push() {
        var failures = 0
        for ((login, on) in pending) {
            val r = account.save(login, on)
            // Switched again in the meantime: the new value still has to go up.
            val current = pending[login] == on
            when (r) {
                is TwitchResult.Ok -> if (current) savePending(pending - login)
                is TwitchResult.Failed -> {
                    Log.w(TAG, "Alert switch for $login not transferred: ${r.error}")
                    // To the back of the queue: refused channels do not hold up the others, an outage not for long.
                    if (current) savePending(pending - login + (login to on))
                    if (++failures == MAX_FAILURES) return
                }
            }
        }
    }

    /** Sets the switch in the place where the app reads it. */
    private fun apply(login: String, on: Boolean, names: Map<String, List<String>>) {
        val archives = names[login]
        if (archives == null) return favorites.applyNotify(login, on)
        archives.forEach { alerts.applyMuted(it, !on) }
        if (!on) favorites.applyNotify(login, false)
    }

    /** Switches of this PC that differ from the default or were asked for. */
    private fun explicit(names: Map<String, List<String>>): Map<String, Boolean> {
        val muted = alerts.state.value.muted
        return names.filterValues { archives -> archives.any { it in muted } }.mapValues { false } +
            favorites.state.value.notify.filter(TwitchParsing::isLogin).associateWith { true }
    }

    /** Twitch login to names of the own channels; YouTube sources have none and stay a matter of this PC. */
    private fun ownNames(): Map<String, List<String>> = own().orEmpty().filterNot { it.foreign }
        .mapNotNull { c -> streamChannel(c)?.let { it.login to c.name } }
        .groupBy({ it.first }, { it.second })

    private fun savePending(next: Map<String, Boolean>) {
        pending = next
        prefs.edit().putString(KEY_PENDING, format(next)).apply()
    }

    private fun saveEarly(next: Map<String, Boolean>) {
        if (next == early) return
        early = next
        prefs.edit().putString(KEY_EARLY, format(next)).apply()
    }

    private companion object {
        const val TAG = "AlertSync"
        const val KEY_OWNER = "alert_sync_owner"
        const val KEY_PENDING = "alert_sync_pending"
        const val KEY_EARLY = "alert_sync_early"
        const val POLL_MS = 60_000L
        const val UNSUPPORTED_MS = 10 * 60_000L
        const val MAX_FAILURES = 3

        fun format(values: Map<String, Boolean>) = values.entries.joinToString(",") { "${it.key}:${if (it.value) 1 else 0}" }

        fun parse(raw: String?): Map<String, Boolean> = raw.orEmpty().split(',').mapNotNull { part ->
            val login = part.substringBefore(':')
            if (TwitchParsing.isLogin(login)) login to part.endsWith(":1") else null
        }.toMap()
    }
}
