package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.TooltipPlacement
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import io.github.blackwellcode.streamvault.TwitchFavoritesState
import io.github.blackwellcode.streamvault.admin.ActionMessage
import io.github.blackwellcode.streamvault.twitchErrorText
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.TwitchChannel
import io.github.blackwellcode.streamvault.desktop.live.LiveAlertPrefs
import io.github.blackwellcode.streamvault.desktop.live.LiveAlertSettings
import io.github.blackwellcode.streamvault.platform.Log

/**
 * Additions when the list is in the admin area: [top] above the search (create a server channel),
 * [details] expandable per archive channel (visibility, sources …), [bottom] below the list.
 */
internal class ChannelAdminTools(
    val top: @Composable () -> Unit,
    val details: (ChannelEntry) -> (@Composable () -> Unit)?,
    val bottom: @Composable (List<ChannelEntry>) -> Unit,
)

/**
 * One channel of the settings list. [fixed] means: registered on the server or with its own archive;
 * then it cannot be removed here (that stays in the channel's management).
 */
internal data class ChannelEntry(
    val login: String,
    val displayName: String,
    val avatarUrl: String?,
    val live: Boolean,
    /** Channel name in the archive; the Windows notification of own channels is tied to it. null = no archive channel. */
    val archive: String?,
    val fixed: Boolean,
    val game: String = "",
    val title: String = "",
    val viewers: Int? = null,
    val vodCount: Int = 0,
    /** Start of the latest recording (Unix seconds); 0 = none known. */
    val latestTs: Long = 0L,
    /** false = nobody could say whether the channel is live; then it must not be shown as offline. */
    val statusKnown: Boolean = true,
) {
    fun twitch() = TwitchChannel(login, displayName, live = live, title = "", gameName = "", viewers = null, avatarUrl = avatarUrl)
}

/**
 * Archive channels, server sources and stars in one list, exactly once per Twitch login.
 * YouTube sources and invalid names are missing because nothing can be toggled for them.
 */
internal fun channelEntries(library: List<Channel>?, pins: List<TwitchChannel>, server: Set<String>?): List<ChannelEntry> {
    val byLogin = LinkedHashMap<String, ChannelEntry>()
    val pinByLogin = pins.associateBy { it.login.lowercase() }.filterKeys { it.matches(FavoriteLogin) && !it.endsWith("_youtube") }
    library.orEmpty().filterNot { it.foreign }.forEach { c ->
        val login = streamChannel(c)?.login ?: return@forEach
        if (login in byLogin) return@forEach
        val pin = pinByLogin[login]
        byLogin[login] = ChannelEntry(
            login, c.displayName, c.avatarUrl ?: pin?.avatarUrl, c.live || pin?.live == true, archive = c.name, fixed = true,
            game = c.twitchGame?.ifBlank { null } ?: pin?.gameName.orEmpty(),
            title = c.twitchTitle?.ifBlank { null } ?: pin?.title.orEmpty(),
            viewers = c.viewers ?: pin?.viewers, vodCount = c.vodCount, latestTs = c.latestTs,
        )
    }
    server.orEmpty().map { it.lowercase() }.filter { it.matches(FavoriteLogin) && !it.endsWith("_youtube") }.forEach { login ->
        if (login in byLogin) return@forEach
        val pin = pinByLogin[login]
        byLogin[login] = ChannelEntry(login, pin?.displayName ?: login, pin?.avatarUrl, pin?.live == true, archive = null, fixed = true,
            game = pin?.gameName.orEmpty(), title = pin?.title.orEmpty(), viewers = pin?.viewers, statusKnown = pin?.statusKnown == true)
    }
    pinByLogin.forEach { (login, pin) ->
        if (login in byLogin) return@forEach
        byLogin[login] = ChannelEntry(login, pin.displayName, pin.avatarUrl, pin.live, archive = null, fixed = false,
            game = pin.gameName, title = pin.title, viewers = pin.viewers, statusKnown = pin.statusKnown)
    }
    return byLogin.values.sortedWith(compareByDescending<ChannelEntry> { it.live }.thenBy { it.displayName.lowercase() })
}

/** Switch state of a channel as the list shows it. */
internal data class ChannelSwitches(val windows: Boolean, val record: Boolean)

internal fun switchesOf(entry: ChannelEntry, state: TwitchFavoritesState, alerts: LiveAlertSettings) = ChannelSwitches(
    // A wish on the star also counts for a muted own channel, see favoriteAlerts.
    windows = entry.archive != null && entry.archive !in alerts.muted || entry.login in state.notify,
    record = state.recorded?.contains(entry.login) == true,
)

internal enum class ChannelFilter(val label: String) {
    All("All"), Live("Live"), Windows("Windows"), Record("Recording"), Starred("Star only");

    fun matches(entry: ChannelEntry, switches: ChannelSwitches): Boolean = when (this) {
        All -> true
        Live -> entry.live
        Windows -> switches.windows
        Record -> switches.record
        Starred -> !entry.fixed
    }
}

/** Case-insensitive search by display name or login; plus the chosen filter. */
internal fun filterChannels(
    entries: List<ChannelEntry>,
    query: String,
    filter: ChannelFilter,
    switchesOf: (ChannelEntry) -> ChannelSwitches,
): List<ChannelEntry> {
    val q = query.trim().lowercase()
    return entries.filter { e ->
        (q.isEmpty() || q in e.login || q in e.displayName.lowercase()) && filter.matches(e, switchesOf(e))
    }
}

/**
 * Input from "Add channel" as a Twitch login: also takes links like `twitch.tv/name` or `@name`.
 * null if no valid name remains.
 */
internal fun parseTwitchLogin(input: String): String? {
    val login = input.trim().lowercase()
        .removePrefix("https://").removePrefix("http://").removePrefix("www.").removePrefix("m.")
        .removePrefix("twitch.tv/").removePrefix("@")
        .substringBefore('/').substringBefore('?')
    return login.takeIf { it.matches(FavoriteLogin) && !it.endsWith("_youtube") && it !in TwitchPaths }
}

/** Twitch pages that are not a channel (twitch.tv/videos/…, twitch.tv/directory …). */
private val TwitchPaths = setOf(
    "videos", "directory", "downloads", "settings", "search", "subscriptions", "inventory", "wallet",
    "drops", "friends", "messages", "following", "p", "jobs", "store", "turbo", "prime", "login", "signup",
)

/**
 * Channel settings: every channel once, with Windows notification (this PC) and recording (on the server,
 * admins only). Without [favorites] (no Twitch page) only the Windows notifications.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChannelSettingsList(
    library: List<Channel>?,
    favorites: FavoriteControls?,
    liveAlerts: LiveAlertPrefs,
    admin: Boolean,
    tools: ChannelAdminTools? = null,
    listPrefs: ChannelListPrefs = ChannelListPrefs(),
) {
    val alerts by liveAlerts.state.collectAsState()
    val browser = favorites?.let { it.model.state.collectAsState().value }
    val state = favorites?.let { it.favorites.state.collectAsState().value } ?: TwitchFavoritesState()
    var confirmRecord by remember { mutableStateOf<Pair<TwitchChannel, Boolean>?>(null) }
    var confirmRemove by remember { mutableStateOf<TwitchChannel?>(null) }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(ChannelFilter.All) }
    var addRaw by remember { mutableStateOf("") }
    var addError by remember { mutableStateOf<String?>(null) }
    var expanded by remember { mutableStateOf<String?>(null) }
    var order by remember { mutableStateOf(listPrefs.order) }
    LaunchedEffect(favorites) {
        favorites?.model?.reloadPins()
        favorites?.favorites?.refresh()
    }
    val entries = channelEntries(library, browser?.pins?.items.orEmpty(), if (admin) state.server else null)
    val serverControls = admin && favorites != null
    val switches = entries.associate { it.login to switchesOf(it, state, alerts) }
    // A toggled switch does not re-sort right away, otherwise the row would jump away from under the mouse pointer.
    val ranking = remember(order, entries.map { it.login to it.live }, state.recorded != null) {
        sortChannels(entries, order) { switches.getValue(it.login) }.withIndex().associate { it.value.login to it.index }
    }
    val shown = filterChannels(entries, query, filter) { switches.getValue(it.login) }.sortedBy { ranking.getValue(it.login) }
    val sortBy: (ChannelSort) -> Unit = { column ->
        order = order.clicked(column)
        listPrefs.order = order
    }

    fun setWindows(entry: ChannelEntry, on: Boolean) {
        if (entry.archive == null) {
            favorites?.favorites?.setNotify(entry.twitch(), on)
        } else {
            liveAlerts.setMuted(entry.archive, !on)
            // An own channel reports itself; the wish on the star would keep reporting after switching off.
            // Only here on this PC: setNotify would switch the channel off in the account.
            favorites?.favorites?.applyNotify(entry.login, false)
        }
    }

    // Only once the stars are loaded is "already in the list" reliable.
    val pinsLoaded = browser?.pins?.loaded == true

    fun add() {
        if (favorites == null || addRaw.isBlank() || !pinsLoaded) return
        val login = parseTwitchLogin(addRaw)
        if (login == null) {
            addError = "Not a valid Twitch name."
            return
        }
        // Reset search and filter so that the channel (or the one already there) is visible afterwards.
        query = ""
        filter = ChannelFilter.All
        if (entries.any { it.login == login }) {
            addError = "$login is already in the list."
            return
        }
        // addOnly only sets a star, it never takes one away.
        favorites.favorites.addOnly(TwitchChannel(login, login, false, "", "", null))
        if (login in favorites.model.state.value.pinned) {
            addRaw = ""
            addError = null
        } else {
            addError = "$login cannot be added right now; please try again in a moment."
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(
            "Switches take effect immediately. " +
                (if (favorites != null) "Notifications apply to your account, on this PC and on the phone" else "Notifications apply to this PC") +
                if (serverControls) "; recording applies to everyone." else ".",
            color = Vault.TextMuted, fontSize = 13.sp,
        )
        // Feedback in the same row as the numbers: the list below does not shift under the mouse pointer.
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 34.dp)) {
            ChannelCounts(entries, switches, serverControls, Modifier.weight(1f))
            Notice(favorites, browser?.notice?.let(::twitchErrorText), state.message)
        }
        tools?.top?.invoke()
        if (!alerts.enabled) {
            Banner("Live alerts are switched off entirely on this PC; the switches below only work once they are on.") {
                TextButton(onClick = { liveAlerts.enabled = true }) { Text("Turn on") }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search channel") },
                leadingIcon = { Icon(VaultIcons.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                trailingIcon = if (query.isEmpty()) null else {
                    { IconButton(onClick = { query = "" }) { Icon(VaultIcons.Close, contentDescription = "Clear search", modifier = Modifier.size(16.dp)) } }
                },
                singleLine = true,
                modifier = Modifier.weight(1f).semantics { contentDescription = "Search channels" },
            )
            if (favorites != null) {
                OutlinedTextField(
                    value = addRaw,
                    onValueChange = {
                        addRaw = it
                        addError = null
                    },
                    placeholder = { Text("Twitch name or link") },
                    leadingIcon = { Icon(VaultIcons.Star, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    isError = addError != null,
                    supportingText = addError?.let { { Text(it) } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { add() }),
                    modifier = Modifier.weight(1f)
                        .onPreviewKeyEvent { e ->
                            if (e.type == KeyEventType.KeyDown && e.key == Key.Enter) { add(); true } else false
                        }
                        .semantics { contentDescription = "Add channel to favorites" },
                )
                OutlinedButton(onClick = ::add, enabled = addRaw.isNotBlank() && pinsLoaded, modifier = Modifier.padding(top = 4.dp)) { Text("Add") }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                ChannelFilter.entries
                    .filter { serverControls || it != ChannelFilter.Record }
                    .forEach { f ->
                        val count = filterChannels(entries, "", f) { switches.getValue(it.login) }.size
                        FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text("${f.label} $count") })
                    }
            }
            if (shown.isNotEmpty()) {
                // Only the local Windows notification can be toggled for all at once; recording affects the server.
                Text(
                    if (shown.size == entries.size) "Windows notification for all" else "Windows notification for ${shown.size} shown",
                    color = Vault.Text2, fontSize = 13.sp, modifier = Modifier.padding(start = 16.dp, end = 8.dp),
                )
                OutlinedButton(onClick = { shown.forEach { setWindows(it, true) } }, enabled = favorites != null || shown.all { it.archive != null }) { Text("On") }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { shown.forEach { setWindows(it, false) } }) { Text("Off") }
            }
        }
        BoxWithConstraints {
        val wide = maxWidth >= StatusColumnFrom
        Column {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SortHead("Channel", ChannelSort.Name, order, sortBy)
                    if (!wide) SortHead("Status", ChannelSort.Status, order, sortBy)
                }
                if (wide) Row(Modifier.weight(StatusWeight)) { SortHead("Status", ChannelSort.Status, order, sortBy) }
                ColumnHead(VaultIcons.Bell, "Windows", "Notification when the channel goes live. Applies to this PC.", ChannelSort.Windows, order, sortBy)
                if (serverControls) {
                    ColumnHead(VaultIcons.Record, "Recording", "The server records every stream; this uses server storage space.", ChannelSort.Record, order, sortBy)
                }
                Box(Modifier.width(40.dp))
            }
            when {
                entries.isEmpty() -> EmptyText(
                    if (favorites != null) "No channels yet. Enter a Twitch name above and press Add."
                    else "No channels with a Twitch login yet.",
                )
                shown.isEmpty() -> EmptyText("No channel matches the search and filter.")
            }
            shown.forEach { entry ->
                val details = tools?.details?.invoke(entry)
                ChannelRow(
                    entry = entry,
                    wide = wide,
                    switches = switches.getValue(entry.login),
                    busy = entry.login in state.busy,
                    windowsEnabled = entry.archive != null || favorites != null,
                    serverControls = serverControls,
                    recordKnown = state.recorded != null,
                    onWindows = { setWindows(entry, it) },
                    onRecord = { confirmRecord = entry.twitch() to it },
                    onRemove = if (!entry.fixed && favorites != null) ({ confirmRemove = entry.twitch() }) else null,
                    expanded = if (details == null) null else expanded == entry.login,
                    onExpand = { expanded = if (expanded == entry.login) null else entry.login },
                )
                if (details != null && expanded == entry.login) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth().padding(start = 56.dp, end = 8.dp, top = 2.dp, bottom = 12.dp)
                            .clip(RoundedCornerShape(10.dp)).background(Vault.SurfaceElevated).padding(14.dp),
                    ) { details() }
                }
            }
        }
        }
        tools?.bottom?.invoke(entries)
    }
    confirmRecord?.let { (channel, on) ->
        RecordConfirmation(channel, on, onClose = { confirmRecord = null }) { favorites?.favorites?.setRecord(channel, on) }
    }
    confirmRemove?.let { channel ->
        AppAlertDialog(
            onDismissRequest = { confirmRemove = null },
            title = { Text("Remove from favorites?") },
            text = { Text("${channel.displayName} loses the star and disappears from \"My streamers\" and this list.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemove = null
                    favorites?.favorites?.remove(channel)
                }) { Text("Remove", color = Vault.Live) }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ChannelCounts(entries: List<ChannelEntry>, switches: Map<String, ChannelSwitches>, serverControls: Boolean, modifier: Modifier) {
    val parts = buildList {
        add(if (entries.size == 1) "1 channel" else "${entries.size} channels")
        add("${entries.count { it.live }} live")
        add("${switches.values.count { it.windows }} with Windows notification")
        if (serverControls) {
            add("${switches.values.count { it.record }} being recorded")
        }
    }
    Text(parts.joinToString(" · "), color = Vault.Text2, fontSize = 13.sp, modifier = modifier)
}

/** Feedback of the switches and of adding; disappears after [NOTICE_MS]. */
@Composable
private fun Notice(favorites: FavoriteControls?, pinError: String?, message: ActionMessage?) {
    LaunchedEffect(message) {
        if (message == null) return@LaunchedEffect
        delay(NOTICE_MS)
        favorites?.favorites?.messageShown()
    }
    LaunchedEffect(pinError) {
        if (pinError == null) return@LaunchedEffect
        delay(NOTICE_MS)
        favorites?.model?.noticeShown()
    }
    val shown = pinError?.let { ActionMessage(false, it) } ?: message ?: return
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.widthIn(max = 560.dp).clip(RoundedCornerShape(10.dp))
            .background((if (shown.ok) Vault.Accent else Vault.Live).copy(alpha = 0.16f))
            .padding(horizontal = 12.dp, vertical = 7.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Icon(if (shown.ok) VaultIcons.Check else VaultIcons.Info, contentDescription = null, tint = if (shown.ok) Vault.Text else Vault.Live, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(10.dp))
        Text(shown.text, color = Vault.Text, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Banner(text: String, action: @Composable () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Vault.Surface).padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
    ) {
        Icon(VaultIcons.Info, contentDescription = null, tint = Vault.Text2, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(10.dp))
        Text(text, color = Vault.Text2, fontSize = 13.sp, modifier = Modifier.weight(1f))
        action()
    }
}

@Composable
private fun EmptyText(text: String) =
    Text(text, color = Vault.TextMuted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 18.dp))

@Composable
private fun ChannelRow(
    entry: ChannelEntry,
    /** Wide enough for a status column of its own; otherwise the status is below the name. */
    wide: Boolean,
    switches: ChannelSwitches,
    busy: Boolean,
    windowsEnabled: Boolean,
    serverControls: Boolean,
    recordKnown: Boolean,
    onWindows: (Boolean) -> Unit,
    onRecord: (Boolean) -> Unit,
    onRemove: (() -> Unit)?,
    /** null = nothing to manage; otherwise whether the management of the row is open. */
    expanded: Boolean? = null,
    onExpand: () -> Unit = {},
) {
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val line = Vault.Border
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().heightIn(min = 58.dp)
            // Drawn instead of inserted: the divider costs no height.
            .drawBehind { drawLine(line, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx()) }
            .clip(RoundedCornerShape(10.dp))
            .background(if (hovered) Vault.Surface else Color.Transparent)
            .hoverable(hover)
            .padding(horizontal = 8.dp),
    ) {
        // Image and name share a column so that "Status" is exactly below its header.
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            ChannelAvatar(entry)
            val kind = when {
                entry.archive != null && entry.vodCount > 0 -> formatVodCount(entry.vodCount)
                entry.archive != null -> "Archive channel"
                entry.fixed -> "Server channel"
                else -> "Favorite"
            }
            val login = entry.login.takeIf { entry.displayName.lowercase() != it }
            Column(Modifier.weight(1f).padding(start = 12.dp, end = 12.dp)) {
                Text(entry.displayName, color = Vault.Text, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!wide && entry.live) StatusLine(entry, small = true)
                else SubText(listOfNotNull(login, kind).joinToString(" · "))
            }
        }
        if (wide) Column(Modifier.weight(StatusWeight).padding(end = 12.dp)) {
            StatusLine(entry, small = false)
            SubText(
                if (entry.live) entry.title
                else formatRecordedTs(entry.latestTs).let { if (it.isEmpty()) "" else "Last recording $it" },
            )
        }
        ColumnSwitch(switches.windows, windowsEnabled, busy = false, label = "Windows notification for ${entry.displayName}", onChange = onWindows)
        if (serverControls) {
            ColumnSwitch(switches.record, recordKnown && !busy, busy = busy, label = "Recording for ${entry.displayName}", onChange = onRecord)
        }
        Box(Modifier.width(40.dp), contentAlignment = Alignment.Center) {
            if (onRemove != null) {
                IconButton(onClick = onRemove, enabled = !busy) {
                    Icon(VaultIcons.Close, contentDescription = "Remove ${entry.displayName}", tint = Vault.TextMuted, modifier = Modifier.size(18.dp))
                }
            } else if (expanded != null) {
                IconButton(onClick = onExpand) {
                    Icon(
                        VaultIcons.Settings,
                        contentDescription = if (expanded) "Close management of ${entry.displayName}" else "Manage ${entry.displayName}",
                        tint = if (expanded) Vault.Accent else Vault.TextMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SubText(text: String) {
    if (text.isNotBlank()) Text(text, color = Vault.TextMuted, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** "Live · game · viewers" with a red "Live", otherwise "Offline" or, if nobody knows, "Status unknown". */
@Composable
private fun StatusLine(entry: ChannelEntry, small: Boolean) {
    val size = if (small) 12.sp else 13.sp
    if (!entry.live) {
        Text(if (entry.statusKnown) "Offline" else "Status unknown", color = Vault.TextMuted, fontSize = size)
        return
    }
    val facts = listOfNotNull(entry.game.ifBlank { null }, entry.viewers?.let { formatViewers(it) })
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Live", color = Vault.Live, fontSize = size, fontWeight = FontWeight.SemiBold)
        if (facts.isNotEmpty()) Text(
            facts.joinToString("") { " · $it" }, color = Vault.Text2, fontSize = size, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** From this table width on, the status gets a column of its own. */
private val StatusColumnFrom = 900.dp
private const val StatusWeight = 1.5f

/** Clickable column header with an arrow if the list is sorted by this column. */
@Composable
private fun SortHead(label: String, column: ChannelSort, order: ChannelOrder, onSort: (ChannelSort) -> Unit, icon: ImageVector? = null, help: String? = null) {
    val active = order.by == column
    val color = if (active) Vault.Text else Vault.Text2
    val state = if (!active) "" else if (order.reversed) ", sorted in reverse" else ", sorted by this"
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.clip(RoundedCornerShape(6.dp))
            .clickable(role = Role.Button, onClickLabel = "Sort by $label") { onSort(column) }
            .padding(vertical = 4.dp)
            .semantics(mergeDescendants = true) { contentDescription = listOfNotNull(label, help).joinToString(": ") + state },
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(5.dp))
        }
        Text(label, color = color, fontSize = 12.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
        if (active) {
            Spacer(Modifier.width(3.dp))
            Icon(if (order.reversed) VaultIcons.ArrowUp else VaultIcons.ArrowDown, contentDescription = null, tint = color, modifier = Modifier.size(11.dp))
        }
    }
}

private val SwitchColumn = 104.dp

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ColumnHead(icon: ImageVector, label: String, help: String, column: ChannelSort, order: ChannelOrder, onSort: (ChannelSort) -> Unit) {
    TooltipArea(
        tooltip = {
            Text(help, color = Vault.Text, fontSize = 12.sp,
                modifier = Modifier.widthIn(max = 260.dp).clip(RoundedCornerShape(6.dp)).background(Vault.SurfaceElevated)
                    .padding(horizontal = 8.dp, vertical = 6.dp))
        },
        delayMillis = 300,
        tooltipPlacement = TooltipPlacement.CursorPoint(offset = DpOffset(0.dp, 16.dp)),
        modifier = Modifier.width(SwitchColumn),
    ) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { SortHead(label, column, order, onSort, icon, help) }
    }
}

@Composable
private fun ColumnSwitch(checked: Boolean, enabled: Boolean, busy: Boolean, label: String, onChange: (Boolean) -> Unit) {
    Box(Modifier.width(SwitchColumn).height(40.dp), contentAlignment = Alignment.Center) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(20.dp).semantics { contentDescription = "$label is being toggled" }, strokeWidth = 2.dp)
        } else {
            Switch(checked = checked, onCheckedChange = onChange, enabled = enabled, modifier = Modifier.semantics { contentDescription = label })
        }
    }
}

@Composable
private fun ChannelAvatar(entry: ChannelEntry) {
    // The live dot sits outside the round crop, otherwise it would be cut in half.
    Box(Modifier.size(38.dp)) {
        Box(
            Modifier.fillMaxSize().clip(CircleShape)
                .background(Brush.linearGradient(listOf(Vault.SurfaceElevated, Vault.BannerFallbackStart)))
                .border(1.dp, Vault.Border, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(initialOf(entry.displayName), color = Vault.Text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            entry.avatarUrl?.takeIf { it.isNotBlank() }?.let { url ->
                AsyncImage(
                    model = url,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                    onError = { Log.e(TAG, "Channel avatar failed to load: ${entry.login}", it.result.throwable) },
                )
            }
        }
        if (entry.live) Box(
            Modifier.align(Alignment.BottomEnd).size(12.dp).clip(CircleShape)
                .background(Vault.SurfaceElevated).padding(2.dp).clip(CircleShape).background(Vault.Live),
        )
    }
}

private const val TAG = "StreamVaultChannelSettings"
