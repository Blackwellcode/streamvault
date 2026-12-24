package io.github.blackwellcode.streamvault.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import kotlinx.coroutines.delay
import io.github.blackwellcode.streamvault.TwitchBrowserModel
import io.github.blackwellcode.streamvault.TwitchFavorites
import io.github.blackwellcode.streamvault.data.TwitchChannel

/** Watchlist and notification wishes, shared by the Twitch page, the open stream, the Live page, "My streamers" and the settings. */
class FavoriteControls(val model: TwitchBrowserModel, val favorites: TwitchFavorites)

/** Live first, then by name: whoever is streaming right now is on top. */
internal fun sortedFavorites(pins: List<TwitchChannel>): List<TwitchChannel> =
    pins.sortedWith(compareByDescending<TwitchChannel> { it.live }.thenBy { it.displayName.lowercase() })

/** How often the open Live page asks which favorites are live. */
private const val FAVORITE_LIVE_POLL_MS = 60_000L

/** Favorites with live state; asks again every [FAVORITE_LIVE_POLL_MS] as long as the caller is shown. */
@Composable
internal fun rememberLiveFavorites(model: TwitchBrowserModel): List<TwitchChannel> {
    val browser by model.state.collectAsState()
    LaunchedEffect(model) {
        while (true) {
            model.reloadPins()
            delay(FAVORITE_LIVE_POLL_MS)
        }
    }
    return browser.pins.items
}
