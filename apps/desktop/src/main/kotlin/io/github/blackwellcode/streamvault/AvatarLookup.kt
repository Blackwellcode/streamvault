package io.github.blackwellcode.streamvault

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import io.github.blackwellcode.streamvault.data.TwitchApi
import io.github.blackwellcode.streamvault.data.TwitchChannel
import io.github.blackwellcode.streamvault.data.TwitchResult
import io.github.blackwellcode.streamvault.data.TwitchSearch
import io.github.blackwellcode.streamvault.platform.Prefs

/**
 * Fills in missing profile pictures. The server's watchlist has no pictures, but its search does; so every
 * login is searched once and the result is remembered (picture for a week, "no picture" for a day).
 * Use only on the [scope] thread.
 */
class AvatarLookup(
    private val search: suspend (String) -> TwitchResult<TwitchSearch>,
    private val scope: CoroutineScope,
    private val prefs: Prefs,
    private val now: () -> Long = System::currentTimeMillis,
    /** Address of the current server: picture addresses lead to its image proxy and are remembered per server. */
    private val server: () -> String = { "" },
    /** Pause between two searches so that the server's request limit stays free. */
    private val pauseMs: Long = 1_000L,
    /** After a run with new pictures: fetch the list again. */
    private val onFound: () -> Unit,
) {
    private var job: Job? = null
    private val finding = Mutex()
    private var foundAt = 0L

    /** Counts [stop]: searches from before no longer report anything. */
    private var round = 0
    private val replacedAt = mutableMapOf<String, Long>()

    /** Inserts known pictures and searches for the others in the background. */
    fun fill(channels: List<TwitchChannel>): List<TwitchChannel> {
        val missing = channels.filter { it.avatarUrl.isNullOrBlank() }.map { it.login }.distinct().filter(::isDue)
        if (missing.isNotEmpty() && job?.isActive != true) job = scope.launch { lookUp(missing) }
        return channels.map { c -> if (c.avatarUrl.isNullOrBlank()) c.copy(avatarUrl = known(c.login)) else c }
    }

    /**
     * Picture for [login], searched right away if needed; null if there is none. [broken] is an address that
     * could not be loaded: then a new search runs and only a different address is returned.
     */
    suspend fun find(login: String, broken: String? = null): String? {
        val started = round
        return finding.withLock { findLocked(login, broken, started) }
    }

    private suspend fun findLocked(login: String, broken: String?, started: Int): String? {
        known(login)?.takeIf { it != broken }?.let { return it }
        // This also asks when "no picture" is remembered, but not in circles.
        if (replacedAt[login]?.let { now() - it < REPLACE_MS } == true) return null
        delay((foundAt + pauseMs - now()).coerceIn(0L, pauseMs))
        // Signed out while waiting: search nothing more.
        if (round != started) return null
        if (lookUp(listOf(login))) replacedAt[login] = now()
        foundAt = now()
        return known(login)?.takeIf { it != broken }
    }

    /** On sign-out: discard running searches, [onFound] is no longer called for them. */
    fun stop() {
        round++
        job?.cancel()
        job = null
    }

    /** false = aborted because the search does not answer or [stop] came. */
    private suspend fun lookUp(logins: List<String>): Boolean {
        val started = round
        var found = false
        var complete = true
        for ((i, login) in logins.withIndex()) {
            if (i > 0) delay(pauseMs)
            // Stop on an error; the next query of the watchlist tries again.
            val result = search(login) as? TwitchResult.Ok
            if (round != started) return false
            if (result == null) {
                complete = false
                break
            }
            // If the search no longer finds the channel, the known picture stays.
            val url = result.value.channels.firstOrNull { it.login.equals(login, ignoreCase = true) }?.avatarUrl?.ifBlank { null } ?: known(login).orEmpty()
            if (url.isNotBlank() && url != known(login)) found = true
            prefs.edit().putString(key(login), "${now()} $url").apply()
        }
        if (found) onFound()
        return complete
    }

    private fun key(login: String): String = server().let { if (it.isEmpty()) login else "$login@$it" }

    private fun known(login: String): String? =
        prefs.getString(key(login), null)?.substringAfter(' ', "")?.takeIf { it.isNotBlank() }

    private fun isDue(login: String): Boolean {
        val at = prefs.getString(key(login), null)?.substringBefore(' ')?.toLongOrNull() ?: return true
        return now() - at >= if (known(login) != null) FOUND_MS else MISSING_MS
    }

    private companion object {
        const val REPLACE_MS = 60 * 60_000L
        const val MISSING_MS = 24 * 60 * 60_000L
        const val FOUND_MS = 7 * MISSING_MS
    }
}

/** [api] whose watchlist is completed with profile pictures by [avatars]. */
class AvatarFillingApi(private val api: TwitchApi, private val avatars: AvatarLookup) : TwitchApi by api {
    override suspend fun twitchPins(): TwitchResult<List<TwitchChannel>> = when (val r = api.twitchPins()) {
        is TwitchResult.Ok -> TwitchResult.Ok(avatars.fill(r.value))
        is TwitchResult.Failed -> r
    }
}
