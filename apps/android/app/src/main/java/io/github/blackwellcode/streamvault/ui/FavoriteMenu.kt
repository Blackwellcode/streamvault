package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.blackwellcode.streamvault.ChannelManagerState
import io.github.blackwellcode.streamvault.TwitchBrowserModel
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.TwitchChannel
import io.github.blackwellcode.streamvault.live.alertLogin
import io.github.blackwellcode.streamvault.twitchErrorText

/** What the favorite menu works with; [own] are the logins of the own channels, they need no star for alerts. */
@Immutable
internal class FavoriteScope(val controls: ChannelControls, val own: Set<String>)

internal fun favoriteScope(controls: ChannelControls, library: List<Channel>?) =
    FavoriteScope(controls, library.orEmpty().filterNot { it.foreign }.mapNotNullTo(HashSet(), ::alertLogin))

/** null where there is no favorite menu, always so for non-admins. */
internal val LocalFavorites = staticCompositionLocalOf<FavoriteScope?> { null }

private fun TwitchBrowserModel.isPinned(login: String) = login in state.value.pinned

/** Saves [channel]; false (with a notice) while another change for this channel is still running. */
internal fun ChannelControls.addFavorite(channel: TwitchChannel): Boolean {
    val twitch = twitch ?: return false
    if (!twitch.isPinned(channel.login)) twitch.togglePin(channel)
    val added = twitch.isPinned(channel.login)
    if (!added) message.value = "${channel.displayName} cannot be added right now; please try again."
    return added
}

/** Toggles the alert; external channels become a favorite for this, otherwise the server provides no live status. */
internal fun ChannelControls.setNotify(channel: TwitchChannel, own: Boolean, on: Boolean) {
    if (on && !own && !addFavorite(channel)) return
    alerts.setChannel(channel.login, own, on)
}

/** Removes the star and, for external channels, the alert; the recording stays as it is. */
internal fun ChannelControls.removeFavorite(channel: TwitchChannel, own: Boolean) {
    val twitch = twitch ?: return
    // Only once the server has removed it: after an error the star comes back, and the alert should still be on then.
    val muteForeign = { if (!own) alerts.setChannel(channel.login, own = false, on = false) }
    if (twitch.isPinned(channel.login)) twitch.togglePin(channel) { muteForeign() } else muteForeign()
    if (twitch.isPinned(channel.login)) {
        message.value = "${channel.displayName} cannot be removed right now; please try again."
        return
    }
    if (manager?.state?.value?.sources?.get(channel.login)?.record == true) {
        message.value = "${channel.displayName} is no longer a favorite, but is still being recorded."
    }
}

@Composable
private fun favoriteState(scope: FavoriteScope, login: String): FavoriteState {
    val alerts by scope.controls.alerts.settings.collectAsState()
    val twitch = scope.controls.twitch?.state?.collectAsState()?.value
    val server = scope.controls.manager?.state?.collectAsState()?.value ?: ChannelManagerState()
    val own = login in scope.own
    val pinned = twitch != null && login in twitch.pinned
    return FavoriteState(
        pinned = pinned,
        notify = (own || pinned) && alerts.isOn(login, own),
        recorded = server.sources?.get(login)?.record == true,
        admin = twitch != null && scope.controls.manager != null,
        own = own,
        alertsEnabled = alerts.enabled,
        pinsLoaded = twitch?.pins?.loaded == true,
        pinsLoading = twitch?.pins?.loading == true,
        sourcesLoaded = server.sources != null,
        sourcesLoading = server.loading,
        busy = login in server.busy,
    )
}

/** Favorite menu of a channel; anchored to the surrounding element. */
@Composable
internal fun FavoriteMenu(scope: FavoriteScope, channel: TwitchChannel, expanded: Boolean, onActive: (Boolean) -> Unit = {}, onDismiss: () -> Unit) {
    val controls = scope.controls
    // Desired recording state while the confirmation is open.
    var confirmRecord by rememberSaveable(channel.login) { mutableStateOf<Boolean?>(null) }
    if (!expanded && confirmRecord == null) return
    val active by rememberUpdatedState(onActive)
    DisposableEffect(Unit) {
        active(true)
        onDispose { active(false) }
    }
    val state = favoriteState(scope, channel.login)
    // Recordings may have been changed on another device.
    LaunchedEffect(expanded) { if (expanded) controls.manager?.load() }
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss, containerColor = Vault.SurfaceElevated) {
        favoriteActions(state).forEach { action ->
            val tint = if (action.enabled) Vault.Text else Vault.TextMuted
            DropdownMenuItem(
                text = { Text(action.label, color = tint, fontSize = 14.sp) },
                leadingIcon = { Icon(action.kind.icon(), contentDescription = null, tint = tint, modifier = Modifier.size(20.dp)) },
                enabled = action.enabled,
                onClick = {
                    when (action.kind) {
                        FavoriteKind.Add -> {
                            // Otherwise an old alert choice would apply again together with the star.
                            if (!state.own) controls.alerts.setChannel(channel.login, own = false, on = false)
                            controls.addFavorite(channel)
                        }
                        FavoriteKind.Notify -> controls.setNotify(channel, state.own, !state.notify)
                        FavoriteKind.Record -> confirmRecord = !state.recorded
                        FavoriteKind.Remove -> controls.removeFavorite(channel, state.own)
                        FavoriteKind.ReloadPins -> controls.twitch?.reloadPins()
                        FavoriteKind.ReloadSources -> controls.manager?.load()
                    }
                    if (action.kind != FavoriteKind.ReloadPins && action.kind != FavoriteKind.ReloadSources) onDismiss()
                },
            )
        }
    }
    confirmRecord?.let { on ->
        RecordDialog(channel.displayName, recording = !on, onDismiss = { confirmRecord = null }) {
            confirmRecord = null
            controls.manager?.setRecord(channel.login, channel.displayName, on)
        }
    }
}

/** Notices about favorites, alerts and recording; [showServer] and [showTwitch] = false where the page shows them itself. */
@Composable
internal fun FavoriteNotices(controls: ChannelControls, showServer: Boolean, showTwitch: Boolean, modifier: Modifier = Modifier) {
    val own by controls.message.collectAsState()
    val server = controls.manager?.state?.collectAsState()?.value?.message
    val twitch = controls.twitch?.state?.collectAsState()?.value?.notice
    Column(modifier.widthIn(max = 560.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        own?.let { MessageCard(it) { controls.message.value = null } }
        if (showServer && server != null) MessageCard(server) { controls.manager.messageShown() }
        if (showTwitch && twitch != null) MessageCard(twitchErrorText(twitch)) { controls.twitch.noticeShown() }
    }
}

private fun FavoriteKind.icon(): ImageVector = when (this) {
    FavoriteKind.Add, FavoriteKind.ReloadPins -> VaultIcons.Star
    FavoriteKind.Notify -> VaultIcons.Bell
    FavoriteKind.Record, FavoriteKind.ReloadSources -> VaultIcons.Record
    FavoriteKind.Remove -> VaultIcons.StarFilled
}

/** Star on a card or in the player; opens the menu. Left out for non-admins. */
@Composable
internal fun FavoriteButton(channel: TwitchChannel, modifier: Modifier = Modifier, onActive: (Boolean) -> Unit = {}) {
    val scope = LocalFavorites.current ?: return
    if (scope.controls.twitch == null) return
    var open by remember { mutableStateOf(false) }
    val state = favoriteState(scope, channel.login)
    Box(modifier) {
        Box(
            Modifier.size(48.dp).clip(CircleShape)
                .clickable(role = Role.Button, onClickLabel = "Open menu") { open = true }
                .semantics {
                    contentDescription = "Favorite and alerts for ${channel.displayName}"
                    stateDescription = favoriteDescription(state)
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(36.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
                Icon(
                    if (state.pinned) VaultIcons.StarFilled else VaultIcons.Star,
                    contentDescription = null,
                    tint = if (state.pinned) Vault.AccentBright else Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(20.dp),
                )
            }
            if (state.pinned) FavoriteSigns(state.notify, state.recorded, Modifier.align(Alignment.BottomCenter))
        }
        FavoriteMenu(scope, channel, open, onActive) { open = false }
    }
}

internal fun favoriteDescription(state: FavoriteState): String = listOfNotNull(
    if (state.pinned) "Favorite" else "Not a favorite",
    "Alert on".takeIf { state.notify },
    "Recording on".takeIf { state.recorded },
).joinToString(", ")

/** Small marks: bell = alert on, dot = being recorded. */
@Composable
internal fun FavoriteSigns(notify: Boolean, recorded: Boolean, modifier: Modifier = Modifier) {
    if (!notify && !recorded) return
    Row(modifier.offset(y = 2.dp).clip(CircleShape).background(Vault.SurfaceElevated).padding(horizontal = 4.dp, vertical = 2.dp)) {
        if (notify) Icon(VaultIcons.Bell, contentDescription = null, tint = Vault.Text, modifier = Modifier.size(11.dp))
        if (recorded) Icon(VaultIcons.Record, contentDescription = null, tint = Vault.Live, modifier = Modifier.size(11.dp))
    }
}

/** Marks on the avatar of the home screen; only favorites carry them. */
@Composable
internal fun FavoriteSigns(scope: FavoriteScope, login: String, modifier: Modifier = Modifier) {
    val state = favoriteState(scope, login)
    if (state.pinned) FavoriteSigns(state.notify, state.recorded, modifier)
}
