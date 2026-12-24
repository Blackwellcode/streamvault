package io.github.blackwellcode.streamvault.desktop.live

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.TwitchChannel
import io.github.blackwellcode.streamvault.data.twitchPlayerChannel
import io.github.blackwellcode.streamvault.platform.Prefs

/**
 * Detects channels that went live between two channel lists.
 * The first list (app start, new sign-in) reports nothing; a channel reports at most
 * once per [cooldownMs], so a briefly flickering live status does not trigger a series of alerts.
 */
class LiveAlertTracker(
    private val clock: () -> Long = System::currentTimeMillis,
    private val cooldownMs: Long = 10 * 60_000L,
) {
    private var known: Set<String>? = null
    private val lastAlert = HashMap<String, Long>()

    /** Adopt a new list; returns the channels that went live since the previous list. null = signed out/unknown. */
    fun update(channels: List<Channel>?): List<Channel> {
        if (channels == null) {
            known = null
            return emptyList()
        }
        val liveNow = channels.filter { it.live }.distinctBy { it.name }
        val before = known
        known = liveNow.mapTo(HashSet()) { it.name }
        if (before == null) return emptyList()
        val now = clock()
        return liveNow
            .filter { it.name !in before }
            .filter { channel -> lastAlert[channel.name]?.let { now - it >= cooldownMs } ?: true }
            // Also counts when the alert is then suppressed (disabled, channel is currently running).
            .onEach { lastAlert[it.name] = now }
    }
}

/** Title and text of the Windows alert for a channel that went live. */
data class LiveAlertText(val title: String, val message: String)

fun liveAlertText(channel: Channel): LiveAlertText {
    val details = listOfNotNull(
        channel.twitchGame?.takeIf { it.isNotBlank() },
        channel.twitchTitle?.takeIf { it.isNotBlank() },
    ).joinToString(" – ")
    return LiveAlertText(
        title = "${channel.displayName} is live",
        message = if (details.isEmpty()) "Click to watch" else "$details\nClick to watch",
    )
}

/** Combined alert when several channels go live at the same time (one click can only open the window). */
fun liveAlertSummary(channels: List<Channel>): LiveAlertText = LiveAlertText(
    title = "${channels.size} channels are live",
    message = channels.joinToString(", ") { it.displayName } + "\nClick to open",
)

/**
 * Remembers the channel of the most recently shown alert. Windows reports a click on the alert
 * like a double-click on the tray icon; only within [validMs] after the alert does it become
 * “open this channel”, after that the tray icon only opens the window again.
 */
class PendingLiveAlert(
    private val clock: () -> Long = System::currentTimeMillis,
    private val validMs: Long = 30_000L,
) {
    // shown() runs in the Compose thread, take() in the AWT tray callback.
    private val lock = Any()
    private var channel: Channel? = null
    private var shownAt = 0L

    fun shown(channel: Channel) = synchronized(lock) {
        this.channel = channel
        shownAt = clock()
    }

    /** Forgets the remembered channel (combined alert, “Open” in the tray menu). */
    fun clear() = synchronized(lock) { channel = null }

    /** Channel of the still-valid alert (one-time) or null. */
    fun take(): Channel? = synchronized(lock) {
        val c = channel ?: return null
        channel = null
        if (clock() - shownAt <= validMs) c else null
    }
}

/**
 * Channels for the alert about Twitch favorites that went live. Channels from the own list [own] already report
 * themselves; if they are muted there, the explicit wish on the favorite counts.
 */
fun favoriteAlerts(favorites: List<TwitchChannel>, own: List<Channel>, settings: LiveAlertSettings): List<Channel> {
    if (!settings.enabled) return emptyList()
    return favorites.mapNotNull { f ->
        val mine = own.firstOrNull { it.liveKey.equals(f.login, ignoreCase = true) }
        if (mine != null && settings.wants(mine)) null
        else twitchPlayerChannel(f.login, f.displayName, f.title, f.gameName, f.viewers, mine).let { c ->
            c.copy(
                avatarUrl = c.avatarUrl ?: f.avatarUrl,
                twitchTitle = f.title.ifBlank { null } ?: c.twitchTitle,
                twitchGame = f.gameName.ifBlank { null } ?: c.twitchGame,
            )
        }
    }
}

/** Saved alert settings: globally on/off and muted channels (channel name). */
data class LiveAlertSettings(val enabled: Boolean = true, val muted: Set<String> = emptySet()) {
    /** Should an alert appear for this channel? */
    fun wants(channel: Channel): Boolean = enabled && channel.name !in muted
}

/**
 * “Live alerts” toggle (tray menu, Settings) and muted channels, stored persistently;
 * on by default. [state] keeps tray and settings page in sync.
 */
class LiveAlertPrefs(private val prefs: Prefs = Prefs.named("notifications")) {
    private val _state = MutableStateFlow(
        LiveAlertSettings(
            enabled = prefs.getString(KEY, "1") != "0",
            muted = parseMuted(prefs.getString(KEY_MUTED, null)),
        ),
    )
    val state: StateFlow<LiveAlertSettings> = _state.asStateFlow()

    var enabled: Boolean
        get() = _state.value.enabled
        set(value) {
            prefs.edit().putString(KEY, if (value) "1" else "0").apply()
            _state.update { it.copy(enabled = value) }
        }

    /** After a change by the user; [AlertSync] carries it to the account. */
    var onMuted: (name: String, muted: Boolean) -> Unit = { _, _ -> }

    /** Mute channel [name] (true) or let it alert again (false). */
    fun setMuted(name: String, muted: Boolean) {
        applyMuted(name, muted)
        onMuted(name, muted)
    }

    /** Like [setMuted], but without telling [onMuted]: the value comes from the account. */
    fun applyMuted(name: String, muted: Boolean) {
        if (name in _state.value.muted == muted) return
        val next = _state.updateAndGet { s -> s.copy(muted = if (muted) s.muted + name else s.muted - name) }
        prefs.edit().putString(KEY_MUTED, next.muted.sorted().joinToString(",")).apply()
    }

    private companion object {
        const val KEY = "live_alerts"
        const val KEY_MUTED = "live_alerts_muted"

        fun parseMuted(raw: String?): Set<String> =
            raw?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()
    }
}
