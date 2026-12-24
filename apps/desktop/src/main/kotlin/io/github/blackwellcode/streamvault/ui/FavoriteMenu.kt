package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import io.github.blackwellcode.streamvault.TwitchBrowserModel
import io.github.blackwellcode.streamvault.TwitchFavorites
import io.github.blackwellcode.streamvault.TwitchFavoritesState
import io.github.blackwellcode.streamvault.admin.ActionMessage
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.TwitchChannel
import io.github.blackwellcode.streamvault.twitchErrorText

/** How long feedback stays before it disappears by itself. */
internal const val NOTICE_MS = 5_000L

/** One entry of the favorite menu (star and right-click). */
internal class FavoriteAction(val label: String, val icon: ImageVector, val enabled: Boolean = true, val onClick: () -> Unit)

/** [askRecord] asks before the recording on the server is toggled. */
internal fun favoriteActions(
    channel: TwitchChannel,
    pinned: Boolean,
    state: TwitchFavoritesState,
    favorites: TwitchFavorites,
    askRecord: (Boolean) -> Unit,
): List<FavoriteAction> = buildList {
    if (!pinned) add(FavoriteAction("Favorite only", VaultIcons.Star) { favorites.addOnly(channel) })
    val notify = pinned && channel.login in state.notify
    add(
        FavoriteAction(if (notify) "Stop notifying" else "Notify when live", VaultIcons.Bell) {
            favorites.setNotify(channel, !notify)
        },
    )
    val recorded = state.recorded?.contains(channel.login) == true
    add(
        if (channel.login in state.busy) FavoriteAction("Switching recording …", VaultIcons.Record, enabled = false) {}
        else FavoriteAction(if (recorded) "Stop recording" else "Record", VaultIcons.Record) { askRecord(!recorded) },
    )
    if (pinned) add(FavoriteAction("Remove from favorites", VaultIcons.CloseLine) { favorites.remove(channel) })
}

/** Star with a menu; to its left the marks for notification (bell) and recording (dot). */
@Composable
internal fun FavoriteButton(
    channel: TwitchChannel,
    pinned: Boolean,
    state: TwitchFavoritesState,
    actions: () -> List<FavoriteAction>,
    modifier: Modifier = Modifier,
    background: Color = Color.Black.copy(alpha = 0.45f),
    size: Dp = 40.dp,
    onExpanded: (Boolean) -> Unit = {},
) {
    var expanded by remember { mutableStateOf(false) }
    fun expand(on: Boolean) {
        expanded = on
        onExpanded(on)
    }
    val notify = pinned && channel.login in state.notify
    val recorded = state.recorded?.contains(channel.login) == true
    val label = listOfNotNull(
        if (pinned) "Favorite" else "Add to favorites",
        if (notify) "notification on" else null,
        if (recorded) "being recorded" else null,
    ).joinToString(" · ")
    Box(modifier) {
        HoverHint(label) {
            Row(
                Modifier.height(size).widthIn(min = size).clip(CircleShape).background(background)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(role = Role.Button) { expand(true) }
                    .semantics { contentDescription = "${channel.displayName}: $label" }
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            ) {
                if (recorded) Icon(VaultIcons.Record, contentDescription = null, tint = Vault.Live, modifier = Modifier.size(14.dp))
                if (notify) Icon(VaultIcons.Bell, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                Icon(
                    if (pinned) VaultIcons.StarFilled else VaultIcons.Star, contentDescription = null,
                    tint = if (pinned) Vault.AccentBright else Color.White.copy(alpha = 0.85f), modifier = Modifier.size(size / 2),
                )
            }
        }
        DropdownMenu(expanded, onDismissRequest = { expand(false) }, containerColor = Vault.SurfaceElevated) {
            actions().forEach { action ->
                DropdownMenuItem(
                    text = { Text(action.label, color = Vault.Text, fontSize = 14.sp) },
                    leadingIcon = { Icon(action.icon, contentDescription = null, tint = Vault.AccentBright, modifier = Modifier.size(18.dp)) },
                    enabled = action.enabled,
                    onClick = {
                        expand(false)
                        action.onClick()
                    },
                )
            }
        }
    }
}

/** Question before toggling: the recording runs on the server and affects all users. */
@Composable
internal fun RecordConfirmation(channel: TwitchChannel, on: Boolean, onClose: () -> Unit, onConfirm: () -> Unit) = AppAlertDialog(
    onDismissRequest = onClose,
    title = { Text(if (on) "Record ${channel.displayName}?" else "Stop recording?") },
    text = {
        Text(
            if (on) {
                "From now on the server records every stream of ${channel.displayName}. " +
                    "The channel appears in StreamVault and needs storage space there."
            } else {
                "${channel.displayName} is no longer recorded, and a running recording ends. Existing videos stay."
            },
        )
    },
    confirmButton = {
        Button(
            onClick = {
                onClose()
                onConfirm()
            },
        ) { Text(if (on) "Record" else "Stop recording") }
    },
    dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
)

/** Favorite controls of the open stream; [model] and [favorites] are shared with the Twitch page. */
internal class StreamFavorite(val channel: TwitchChannel, val model: TwitchBrowserModel, val favorites: TwitchFavorites)

internal val FavoriteLogin = Regex("[a-z0-9_]{3,25}")

/** The open channel as a Twitch channel; null if it is none (YouTube sources are named "…_youtube" on the server). */
internal fun streamChannel(channel: Channel): TwitchChannel? {
    val login = channel.liveKey.trim().lowercase()
    if (!FavoriteLogin.matches(login) || login.endsWith("_youtube")) return null
    return TwitchChannel(
        login = login,
        displayName = channel.displayName,
        live = true,
        title = channel.twitchTitle.orEmpty(),
        gameName = channel.twitchGame.orEmpty(),
        viewers = channel.viewers,
        avatarUrl = channel.avatarUrl,
    )
}

/**
 * Star in the open stream with the same menu as on the Twitch page.
 * [onHold] reports whether the menu or the question is open: until then the header must not fade out.
 */
@Composable
internal fun StreamFavoriteButton(favorite: StreamFavorite, modifier: Modifier = Modifier, onHold: (Boolean) -> Unit = {}) {
    val channel = favorite.channel
    val favorites = favorite.favorites
    val browser by favorite.model.state.collectAsState()
    val state by favorites.state.collectAsState()
    var expanded by remember(channel.login) { mutableStateOf(false) }
    var confirmRecord by remember(channel.login) { mutableStateOf<Boolean?>(null) }
    val hold by rememberUpdatedState(onHold)
    LaunchedEffect(favorite.model, channel.login) {
        favorite.model.ensurePins()
        favorites.refresh()
    }
    val open = expanded || confirmRecord != null
    LaunchedEffect(open) { hold(open) }
    DisposableEffect(Unit) { onDispose { hold(false) } }

    val pinned = channel.login in browser.pinned
    FavoriteButton(
        channel, pinned, state,
        actions = {
            when {
                browser.pins.loaded -> favoriteActions(channel, pinned, state, favorites) { confirmRecord = it }
                // Without the list it would be unclear whether the click adds or removes the channel.
                browser.pins.loading -> listOf(FavoriteAction("Loading favorites …", VaultIcons.Star, enabled = false) {})
                else -> listOf(FavoriteAction("Reload favorites", VaultIcons.Star) { favorite.model.ensurePins() })
            }
        },
        modifier = modifier,
        // Like the icon buttons next to it.
        background = Color.Transparent,
        size = 48.dp,
        onExpanded = { expanded = it },
    )
    confirmRecord?.let { on ->
        RecordConfirmation(channel, on, onClose = { confirmRecord = null }) { favorites.setRecord(channel, on) }
    }
}

/** Feedback of the favorite controls in the open stream; disappears after [NOTICE_MS]. */
@Composable
internal fun streamFavoriteNotice(favorite: StreamFavorite): ActionMessage? {
    val browser by favorite.model.state.collectAsState()
    val state by favorite.favorites.state.collectAsState()
    val error = browser.notice
    val message = state.message
    // Take it along when the stream closes, otherwise the feedback would still be shown in the next one.
    DisposableEffect(favorite) {
        onDispose {
            favorite.model.noticeShown()
            favorite.favorites.messageShown()
        }
    }
    LaunchedEffect(error) {
        if (error == null) return@LaunchedEffect
        delay(NOTICE_MS)
        favorite.model.noticeShown()
    }
    LaunchedEffect(message) {
        if (message == null) return@LaunchedEffect
        delay(NOTICE_MS)
        favorite.favorites.messageShown()
    }
    return error?.let { ActionMessage(false, twitchErrorText(it)) } ?: message
}
