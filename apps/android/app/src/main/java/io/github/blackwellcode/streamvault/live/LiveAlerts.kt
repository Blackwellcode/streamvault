package io.github.blackwellcode.streamvault.live

import android.content.SharedPreferences
import android.util.Log
import org.json.JSONArray
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import org.json.JSONException
import org.json.JSONObject
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.TwitchChannel
import io.github.blackwellcode.streamvault.data.TwitchParsing
import io.github.blackwellcode.streamvault.data.twitchPlayerChannel
import java.util.Locale

/** Quiet time in minutes since midnight; may run past midnight. */
data class QuietHours(val enabled: Boolean = false, val from: Int = 22 * 60, val to: Int = 8 * 60) {
    fun covers(minute: Int): Boolean = enabled && when {
        from == to -> false
        from < to -> minute in from until to
        else -> minute >= from || minute < to
    }
}

/**
 * Settings of the live alerts. [LiveAlertCenter.sync] syncs the toggles per channel with the account, everything
 * else applies only on this device. Your own channels alert unless they are in [muted];
 * saved Twitch channels only if they are in [wanted]. Both are Twitch logins in lowercase.
 */
data class LiveAlertSettings(
    val enabled: Boolean = true,
    val muted: Set<String> = emptySet(),
    val wanted: Set<String> = emptySet(),
    val quiet: QuietHours = QuietHours(),
    /** No alert until this time (ms); 0 = no pause. */
    val pausedUntil: Long = 0,
) {
    fun isPaused(now: Long): Boolean = enabled && now < pausedUntil

    /** Channel's toggle position, independent of the master toggle. */
    fun isOn(login: String, own: Boolean): Boolean = if (own) login !in muted else login in wanted

    /** Explicitly set toggles; everything else is at the default. */
    val explicit: Map<String, Boolean> get() = wanted.associateWith { true } + muted.associateWith { false }

    /** Set a toggle explicitly: applies the same whether the channel is your own or a saved one. */
    fun with(login: String, on: Boolean): LiveAlertSettings =
        if (on) copy(muted = muted - login, wanted = wanted + login) else copy(muted = muted + login, wanted = wanted - login)
}

/** Entry under “Recently went live”; [silent]: fell into a pause or quiet period, no alert came. */
data class LiveAlertEntry(val login: String, val name: String, val at: Long, val silent: Boolean) {
    companion object {
        const val MAX = 5

        /** Only the newest entry per channel, newest first. */
        fun add(history: List<LiveAlertEntry>, new: List<LiveAlertEntry>): List<LiveAlertEntry> =
            (new + history).distinctBy { it.login }.take(MAX)

        fun toJson(history: List<LiveAlertEntry>): String = JSONArray(
            history.map { JSONObject().put("login", it.login).put("name", it.name).put("at", it.at).put("silent", it.silent) },
        ).toString()

        fun parse(text: String?): List<LiveAlertEntry> = try {
            val a = JSONArray(text ?: "[]")
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                LiveAlertEntry(o.getString("login"), o.getString("name"), o.getLong("at"), o.optBoolean("silent"))
            }
        } catch (e: JSONException) {
            Log.e(TAG, "Live alert history is corrupted", e)
            emptyList()
        }
    }
}

/** A channel whose live status is being checked. */
data class LiveCandidate(
    val login: String,
    val channel: Channel,
    val own: Boolean,
    val live: Boolean,
    /** False: “not live” is not proven because Twitch was unreachable. */
    val known: Boolean = true,
)

/** Twitch login of your own channel; null if its name cannot be one. */
fun alertLogin(channel: Channel): String? = channel.liveKey.lowercase(Locale.ROOT).takeIf(TwitchParsing::isLogin)

/** Your own channels and watchlist, each login exactly once; your own take precedence. */
fun liveCandidates(own: List<Channel>, pins: List<TwitchChannel>): List<LiveCandidate> {
    val pinned = pins.associateBy { it.login }
    val mine = own.mapNotNull { c ->
        val login = alertLogin(c) ?: return@mapNotNull null
        LiveCandidate(login, c, own = true, live = c.live || pinned[login]?.live == true)
    }.distinctBy { it.login }
    val taken = mine.mapTo(HashSet()) { it.login }
    return mine + pins.filter { it.login !in taken }.distinctBy { it.login }.map { p ->
        LiveCandidate(
            login = p.login,
            channel = twitchPlayerChannel(p.login, p.displayName, p.title, p.gameName, p.viewers, null).copy(avatarUrl = p.avatarUrl),
            own = false,
            live = p.live,
            known = p.statusKnown || p.live,
        )
    }
}

/**
 * Last known live status and time of the last alert or stream end per login; survives
 * the app being closed.
 */
data class LiveAlertMemory(val live: Map<String, Boolean> = emptyMap(), val lastSeen: Map<String, Long> = emptyMap()) {
    fun toJson(): String = JSONObject().put("live", JSONObject(live)).put("seen", JSONObject(lastSeen)).toString()

    companion object {
        fun parse(raw: String?): LiveAlertMemory {
            if (raw == null) return LiveAlertMemory()
            return try {
                val o = JSONObject(raw)
                val live = o.getJSONObject("live")
                val seen = o.getJSONObject("seen")
                LiveAlertMemory(
                    live.keys().asSequence().associateWith(live::getBoolean),
                    seen.keys().asSequence().associateWith(seen::getLong),
                )
            } catch (e: JSONException) {
                Log.e(TAG, "Stored live status unreadable, starting over", e)
                LiveAlertMemory()
            }
        }
    }
}

/** Result of a sync: new saved state, streams that went live and streams that ended. */
data class LiveChange(val memory: LiveAlertMemory, val started: List<LiveCandidate>, val ended: Set<String>)

/**
 * Compares the server state with the saved state. Only someone proven offline before counts as having gone live: on the
 * first fetch and for new channels there is no alert. After an alert or an end,
 * the channel stays quiet for [cooldownMs] so that a brief connection drop by the streamer is not reported twice. [complete] = false: the watchlist is missing from
 * [candidates]; its old state remains.
 */
fun detectLive(
    before: LiveAlertMemory,
    candidates: List<LiveCandidate>,
    complete: Boolean,
    now: Long,
    cooldownMs: Long = 10 * 60_000L,
): LiveChange {
    val seen = candidates.mapTo(HashSet()) { it.login }
    val live = HashMap<String, Boolean>()
    if (!complete) before.live.filterKeysTo(live) { it !in seen }
    candidates.forEach { c -> (if (c.known) c.live else before.live[c.login])?.let { live[c.login] = it } }
    // A clock set back must not block alerts until the old time.
    val recent = before.lastSeen.filterValues { now - it in 0 until cooldownMs }
    val started = candidates.filter { it.live && before.live[it.login] == false && it.login !in recent }
    val ended = live.filter { (login, on) -> !on && before.live[login] == true }.keys
    return LiveChange(LiveAlertMemory(live, recent + (started.map { it.login } + ended).associateWith { now }), started, ended)
}

private fun <V> Map<String, V>.filterKeysTo(target: MutableMap<String, V>, keep: (String) -> Boolean) =
    forEach { (k, v) -> if (keep(k)) target[k] = v }

/** Title and text of the alert. */
data class LiveAlertText(val title: String, val message: String)

fun liveAlertText(channel: Channel): LiveAlertText = LiveAlertText(
    title = "${channel.displayName} is live",
    message = listOfNotNull(channel.twitchGame, channel.twitchTitle).filter { it.isNotBlank() }
        .joinToString(" – ").ifEmpty { "Tap to watch" },
)

/** Settings and saved state, stored permanently. */
class LiveAlertStore(private val prefs: SharedPreferences) {
    private val _settings = MutableStateFlow(
        LiveAlertSettings(
            enabled = prefs.getBoolean(ENABLED, true),
            muted = logins(MUTED),
            wanted = logins(WANTED),
            quiet = QuietHours(
                prefs.getBoolean(QUIET, false),
                prefs.getInt(QUIET_FROM, QuietHours().from),
                prefs.getInt(QUIET_TO, QuietHours().to),
            ),
            pausedUntil = prefs.getLong(PAUSED_UNTIL, 0),
        ),
    )
    val settings: StateFlow<LiveAlertSettings> = _settings.asStateFlow()

    fun update(change: (LiveAlertSettings) -> LiveAlertSettings) {
        val s = _settings.updateAndGet(change)
        prefs.edit()
            .putBoolean(ENABLED, s.enabled)
            .putString(MUTED, s.muted.sorted().joinToString(","))
            .putString(WANTED, s.wanted.sorted().joinToString(","))
            .putBoolean(QUIET, s.quiet.enabled)
            .putInt(QUIET_FROM, s.quiet.from)
            .putInt(QUIET_TO, s.quiet.to)
            .putLong(PAUSED_UNTIL, s.pausedUntil)
            .apply()
    }

    /** Account with which the toggles were last synced; null = never. */
    var account: String?
        get() = prefs.getString(ACCOUNT, null)
        set(value) = prefs.edit().putString(ACCOUNT, value).apply()

    /** Your own channels from the last check: they alert without an explicit toggle. */
    var own: Set<String>
        get() = prefs.getStringSet(OWN, null).orEmpty().toSet()
        set(value) { if (value != own) prefs.edit().putStringSet(OWN, value).apply() }

    /** Toggles changed here that the server does not have yet. */
    var pending: Map<String, Boolean>
        get() = prefs.getString(PENDING, null).orEmpty().split(',').mapNotNull { entry ->
            val login = entry.drop(1).takeIf(TwitchParsing::isLogin) ?: return@mapNotNull null
            login to entry.startsWith("+")
        }.toMap()
        set(value) = prefs.edit().putString(PENDING, value.entries.joinToString(",") { (if (it.value) "+" else "-") + it.key }).apply()

    /** The “Please sign in again” notification was shown; it stays away until a check has worked again. */
    var signInAsked: Boolean
        get() = prefs.getBoolean(SIGN_IN_ASKED, false)
        set(value) = prefs.edit().putBoolean(SIGN_IN_ASKED, value).apply()

    var memory: LiveAlertMemory
        get() = LiveAlertMemory.parse(prefs.getString(MEMORY, null))
        set(value) = prefs.edit().putString(MEMORY, value.toJson()).apply()

    private val _history = MutableStateFlow(LiveAlertEntry.parse(prefs.getString(HISTORY, null)))
    val history: StateFlow<List<LiveAlertEntry>> = _history.asStateFlow()

    fun setHistory(entries: List<LiveAlertEntry>) {
        _history.value = entries
        prefs.edit().putString(HISTORY, LiveAlertEntry.toJson(entries)).apply()
    }

    private fun logins(key: String): Set<String> =
        prefs.getString(key, null).orEmpty().split(',').filter(TwitchParsing::isLogin).toSet()

    private companion object {
        const val ENABLED = "enabled"
        const val MUTED = "muted"
        const val WANTED = "wanted"
        const val QUIET = "quiet"
        const val QUIET_FROM = "quiet_from"
        const val QUIET_TO = "quiet_to"
        const val PAUSED_UNTIL = "paused_until"
        const val HISTORY = "history"
        const val ACCOUNT = "account"
        const val OWN = "own"
        const val PENDING = "pending"
        const val MEMORY = "memory"
        const val SIGN_IN_ASKED = "sign_in_asked"
    }
}

private const val TAG = "StreamVaultLiveAlerts"
