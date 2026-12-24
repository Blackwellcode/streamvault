package io.github.blackwellcode.streamvault.ui

import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.TwitchChannel
import io.github.blackwellcode.streamvault.data.twitchPlayerChannel
import java.util.Locale

/** Twitch name that can be saved as a favorite. */
private val FavoriteLogin = Regex("[a-z0-9_]{3,25}")

/** Pages of twitch.tv that look like a channel name. */
private val TwitchPaths = setOf(
    "videos", "directory", "downloads", "settings", "search", "subscriptions", "inventory", "wallet", "drops",
    "friends", "messages", "following", "p", "jobs", "store", "turbo", "prime", "login", "signup",
)

/** Login from name, @name or Twitch URL; null = not a valid channel. */
internal fun parseTwitchLogin(input: String): String? {
    val login = input.trim().lowercase(Locale.ROOT)
        .removePrefix("https://").removePrefix("http://").removePrefix("www.").removePrefix("m.")
        .removePrefix("twitch.tv/").removePrefix("@")
        .substringBefore('/').substringBefore('?')
    return login.takeIf { it.matches(FavoriteLogin) && !it.endsWith("_youtube") && it !in TwitchPaths }
}

/** Library channel as a Twitch channel for favorites and switches; null = not on Twitch. */
internal fun streamChannel(channel: Channel): TwitchChannel? {
    val login = channel.liveKey.lowercase(Locale.ROOT)
    if (!login.matches(FavoriteLogin) || login.endsWith("_youtube")) return null
    return TwitchChannel(
        login, channel.displayName, channel.live, channel.twitchTitle.orEmpty(), channel.twitchGame.orEmpty(), channel.viewers,
        avatarUrl = channel.avatarUrl,
    )
}

/** Favorites that are live and not already listed as live in the server's channel list. */
internal fun favoriteLiveChannels(server: List<Channel>?, favorites: List<TwitchChannel>): List<Channel> {
    val own = server.orEmpty()
    return favorites.filter { it.live }.distinctBy { it.login }.mapNotNull { favorite ->
        val mine = own.filter { it.isLogin(favorite.login) }
        if (mine.any { it.live }) return@mapNotNull null
        val base = twitchPlayerChannel(favorite.login, favorite.displayName, favorite.title, favorite.gameName, favorite.viewers, null)
            .copy(avatarUrl = favorite.avatarUrl)
        mine.firstOrNull()?.copy(
            live = true, twitchLive = true, viewers = favorite.viewers, twitchTitle = base.twitchTitle, twitchGame = base.twitchGame,
        ) ?: base
    }
}

/** “My streamers”: own channels and favorites, live first. */
internal fun favoriteStreamers(server: List<Channel>?, favorites: List<TwitchChannel>): List<Channel> {
    val live = favoriteLiveChannels(server, favorites)
    val liveByName = live.associateBy { it.name }
    val own = server.orEmpty().map { liveByName[it.name] ?: it }
    val offline = favorites.filter { f -> !f.live && own.none { it.isLogin(f.login) } }.sortedBy { it.displayName.lowercase(Locale.ROOT) }.map {
        Channel(it.login, it.displayName, it.avatarUrl, live = false, vodCount = 0, latestTs = 0L, twitchLogin = it.login, foreign = true)
    }
    return (own + live + offline).distinctBy { it.name }.sortedByDescending { it.live }
}

private fun Channel.isLogin(login: String) = liveKey.equals(login, ignoreCase = true) || name.equals(login, ignoreCase = true)

/** State of a channel from which the favorite menu is built. */
internal data class FavoriteState(
    val pinned: Boolean,
    val notify: Boolean,
    val recorded: Boolean,
    /** The account may keep favorites and toggle recordings. */
    val admin: Boolean = true,
    val own: Boolean = false,
    val alertsEnabled: Boolean = true,
    val pinsLoaded: Boolean = true,
    val pinsLoading: Boolean = false,
    val sourcesLoaded: Boolean = true,
    val sourcesLoading: Boolean = false,
    /** The recording of this channel is being toggled right now. */
    val busy: Boolean = false,
)

internal enum class FavoriteKind { Add, Notify, Record, Remove, ReloadPins, ReloadSources }

internal data class FavoriteAction(val kind: FavoriteKind, val label: String, val enabled: Boolean = true)

/** Entries of the favorite menu, worded like the desktop app; empty for non-admins, who have no favorites. */
internal fun favoriteActions(state: FavoriteState): List<FavoriteAction> = buildList {
    if (!state.admin) return@buildList
    if (!state.pinsLoaded) {
        add(
            if (state.pinsLoading) FavoriteAction(FavoriteKind.ReloadPins, "Loading favorites …", enabled = false)
            else FavoriteAction(FavoriteKind.ReloadPins, "Reload favorites"),
        )
    }
    if (state.pinsLoaded && !state.pinned) add(FavoriteAction(FavoriteKind.Add, "Favorite only"))
    // External channels need to be a favorite, otherwise the server provides no live status for them.
    if (state.own || state.pinsLoaded) {
        add(
            when {
                !state.alertsEnabled -> FavoriteAction(FavoriteKind.Notify, "Live alerts are turned off", enabled = false)
                state.notify -> FavoriteAction(FavoriteKind.Notify, "Stop notifying")
                else -> FavoriteAction(FavoriteKind.Notify, "Notify when live")
            },
        )
    }
    add(
        when {
            state.busy -> FavoriteAction(FavoriteKind.Record, "Switching recording …", enabled = false)
            state.sourcesLoaded -> FavoriteAction(FavoriteKind.Record, if (state.recorded) "Stop recording" else "Record")
            state.sourcesLoading -> FavoriteAction(FavoriteKind.ReloadSources, "Loading recording status …", enabled = false)
            else -> FavoriteAction(FavoriteKind.ReloadSources, "Reload recording status")
        },
    )
    if (state.pinsLoaded && state.pinned) add(FavoriteAction(FavoriteKind.Remove, "Remove from favorites"))
}

/** Selected channel of the clips; a channel that has become empty falls back to “All”. */
internal fun effectiveClipFilter(filter: String?, channels: Collection<String>): String? = filter?.takeIf { it in channels }
