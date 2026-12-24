package io.github.blackwellcode.streamvault.ui

import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.SourceFlags
import io.github.blackwellcode.streamvault.data.TwitchChannel
import io.github.blackwellcode.streamvault.live.LiveAlertSettings
import io.github.blackwellcode.streamvault.live.alertLogin
import java.util.Locale

/** A managed channel, appearing exactly once per Twitch login. */
internal data class ChannelEntry(
    val login: String,
    val displayName: String,
    val avatarUrl: String?,
    val live: Boolean,
    /** Channel from the library; null = only on the watchlist or only configured on the server. */
    val own: Channel?,
    val pinned: Boolean,
    /** Recording can only be toggled for Twitch sources. */
    val twitchSource: Boolean,
    val game: String,
    val viewers: Int?,
    /** False: nobody could tell whether the channel is live. */
    val statusKnown: Boolean = true,
)

/** Merges library, watchlist, and server sources into one list; YouTube sources are omitted since nothing can be toggled there. */
internal fun channelEntries(
    library: List<Channel>?,
    pins: List<TwitchChannel>,
    sources: Map<String, SourceFlags>?,
): List<ChannelEntry> {
    val pinOf = pins.associateBy { it.login }
    val byLogin = LinkedHashMap<String, ChannelEntry>()
    library.orEmpty().filterNot { it.foreign }.forEach { c ->
        val login = alertLogin(c)?.takeUnless(::isYoutube) ?: return@forEach
        val pin = pinOf[login]
        if (login !in byLogin) {
            byLogin[login] = ChannelEntry(
                login, c.displayName, c.avatarUrl ?: pin?.avatarUrl, c.live || pin?.live == true, own = c, pinned = pin != null,
                twitchSource = c.twitchLogin != null || pin != null || sources?.containsKey(login) == true,
                game = c.twitchGame ?: pin?.gameName.orEmpty(), viewers = c.viewers ?: pin?.viewers,
            )
        }
    }
    (pinOf.keys + sources.orEmpty().keys).filterNot(::isYoutube).forEach { login ->
        val pin = pinOf[login]
        if (login !in byLogin) {
            byLogin[login] = ChannelEntry(
                login, pin?.displayName ?: login, pin?.avatarUrl, pin?.live == true, own = null, pinned = pin != null,
                twitchSource = true, game = pin?.gameName.orEmpty(), viewers = pin?.viewers,
                statusKnown = pin?.statusKnown == true,
            )
        }
    }
    return byLogin.values.toList()
}

private fun isYoutube(login: String) = login.endsWith("_youtube")

/** Toggle states as shown in the list. */
internal data class ChannelSwitches(val alert: Boolean, val record: Boolean)

internal fun switchesOf(entry: ChannelEntry, alerts: LiveAlertSettings, sources: Map<String, SourceFlags>?): ChannelSwitches {
    val flags = sources?.get(entry.login)
    return ChannelSwitches(
        // Without the watchlist, external channels have no live status and therefore no alert.
        alert = (entry.own != null || entry.pinned) && alerts.isOn(entry.login, own = entry.own != null),
        record = flags?.record == true,
    )
}

internal enum class ChannelFilter(val label: String, val admin: Boolean = false) {
    All("All"), Live("Live"), Alert("Alert"), Record("Recording", admin = true), Starred("Starred only", admin = true);

    fun matches(entry: ChannelEntry, switches: ChannelSwitches): Boolean = when (this) {
        All -> true
        Live -> entry.live
        Alert -> switches.alert
        Record -> switches.record
        Starred -> entry.pinned
    }
}

/** Case-insensitive search by display name or login. */
internal fun matchesQuery(entry: ChannelEntry, query: String): Boolean {
    val q = query.trim().lowercase(Locale.ROOT)
    return q.isEmpty() || q in entry.login || q in entry.displayName.lowercase(Locale.ROOT)
}

internal enum class ChannelSort(val label: String, val admin: Boolean = false) {
    Status("Live first"), Name("Name"), Alert("Alerts first"), Record("Recording first", admin = true)
}

/** Sorts by the selected option; ties break by live status first, then by name. */
internal fun sortChannels(entries: List<ChannelEntry>, by: ChannelSort, switches: (ChannelEntry) -> ChannelSwitches): List<ChannelEntry> {
    val name = compareBy<ChannelEntry> { it.displayName.lowercase(Locale.ROOT) }
    val first: Comparator<ChannelEntry> = when (by) {
        ChannelSort.Name -> return entries.sortedWith(name)
        ChannelSort.Status -> compareByDescending { it.live }
        ChannelSort.Alert -> compareByDescending { switches(it).alert }
        ChannelSort.Record -> compareByDescending { switches(it).record }
    }
    return entries.sortedWith(first.thenByDescending { it.live }.then(name))
}

/** Time of day from minutes since midnight. */
internal fun formatMinute(minute: Int): String = "%02d:%02d".format(Locale.ROOT, minute / 60, minute % 60)
