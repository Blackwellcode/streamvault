package io.github.blackwellcode.streamvault.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import io.github.blackwellcode.streamvault.ChannelManager
import io.github.blackwellcode.streamvault.ChannelManagerState
import io.github.blackwellcode.streamvault.TwitchBrowserModel
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.TwitchChannel
import io.github.blackwellcode.streamvault.live.LiveAlertCenter
import io.github.blackwellcode.streamvault.live.LiveAlertEntry
import io.github.blackwellcode.streamvault.live.LiveAlertNotifier
import io.github.blackwellcode.streamvault.live.LiveAlertSettings

/** Dependencies for channel management; [manager] and [twitch] are null for non-admin accounts. */
class ChannelControls(val alerts: LiveAlertCenter, val manager: ChannelManager?, val twitch: TwitchBrowserModel?) {
    /** Notice of the favorite menu until it is dismissed. */
    val message = MutableStateFlow<String?>(null)
}

/**
 * Channels and alerts: live alerts for this device with quiet hours at the top, followed by each channel once
 * with alert (this device) and recording toggles (server-side, admins only).
 */
@Composable
internal fun ChannelManageScreen(
    library: List<Channel>?,
    controls: ChannelControls,
    onBack: () -> Unit,
    onOpen: (ChannelEntry) -> Unit,
) {
    val context = LocalContext.current
    val alerts by controls.alerts.settings.collectAsState()
    val twitchState = controls.twitch?.state?.collectAsState()?.value
    val pins = twitchState?.pins?.items.orEmpty()
    val favorites = remember(controls, library) { favoriteScope(controls, library) }
    val server = controls.manager?.state?.collectAsState()?.value ?: ChannelManagerState()
    val admin = controls.manager != null
    LaunchedEffect(controls.manager) { controls.manager?.load() }
    LaunchedEffect(controls.twitch) { controls.twitch?.reloadPins() }
    // Show bell changes made on another device immediately, even when alerts are turned off.
    LaunchedEffect(controls.alerts) { controls.alerts.sync() }

    val sortPrefs = remember(context) { context.getSharedPreferences("channel_list", Context.MODE_PRIVATE) }
    var sort by remember {
        val saved = sortPrefs.getString("sort", null)
        mutableStateOf(ChannelSort.entries.firstOrNull { it.name == saved } ?: ChannelSort.Status)
    }
    var filter by rememberSaveable { mutableStateOf(ChannelFilter.All) }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var confirmRecord by remember { mutableStateOf<ChannelEntry?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    // Back closes the search first, only then the page.
    BackHandler(enabled = searching) {
        searching = false
        query = ""
    }

    val entries = remember(library, pins, server.sources) { channelEntries(library, pins, server.sources) }
    val switches = remember(entries, alerts, server.sources) { entries.associate { it.login to switchesOf(it, alerts, server.sources) } }
    // Keep selection and order steady when toggling, otherwise the row would jump away under the user's finger.
    val order = remember(entries.map { it.login to it.live }, sort, filter, query, server.sources != null) {
        sortChannels(entries, sort) { switches.getValue(it.login) }
            .filter { matchesQuery(it, query) && filter.matches(it, switches.getValue(it.login)) }
            .map { it.login }
    }
    val byLogin = entries.associateBy { it.login }
    val shown = order.mapNotNull(byLogin::get)

    LazyVerticalGrid(
        columns = GridCells.Adaptive(340.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp + LocalNavInset.current),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val full: (String, @Composable () -> Unit) -> Unit = { key, content ->
            item(key = key, span = { GridItemSpan(maxLineSpan) }) { content() }
        }
        full("head") {
            ManageHeader(
                searching = searching,
                query = query,
                onQuery = { query = it },
                onSearch = { open ->
                    searching = open
                    if (!open) query = ""
                },
                sort = sort,
                sorts = ChannelSort.entries.filter { admin || !it.admin },
                onSort = {
                    sort = it
                    sortPrefs.edit().putString("sort", it.name).apply()
                },
                onBack = onBack,
                // Only the loaded list tells which channels are already in it.
                onAdd = if (twitchState?.pins?.loaded == true) ({ adding = true }) else null,
            )
        }
        full("alerts") {
            AlertCard(alerts, controls.alerts, onOpenLogin = { login -> onOpen(historyEntry(login.login, login.name, byLogin[login.login])) })
        }
        full("filter") {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChannelFilter.entries.filter { admin || !it.admin }.forEach { f ->
                    val count = entries.count { f.matches(it, switches.getValue(it.login)) }
                    FilterPill(f, count, selected = f == filter) { filter = f }
                }
            }
        }
        if (alerts.enabled && shown.isNotEmpty()) {
            full("bulk") {
                val some = shown.size < entries.size
                BulkAlertLine(if (some) "Alerts for ${shown.size} shown" else "Alerts for all") { on ->
                    // Only channels that can send alerts; one tap must not add anyone to the favorites.
                    val channels = shown.filter { (it.own != null || it.pinned) && switches.getValue(it.login).alert != on }
                    controls.alerts.setChannels(channels.associate { it.login to (it.own != null) }, on)
                }
            }
        }
        if (server.error != null) full("error") { ReloadErrorCard(server.error, onRetry = { controls.manager?.load() }) }
        if (server.message != null) {
            full("message") { MessageCard(server.message, onDismiss = { controls.manager?.messageShown() }) }
        }
        items(shown, key = { "channel-${it.login}" }) { entry ->
            ChannelRow(
                entry = entry,
                switches = switches.getValue(entry.login),
                alertsEnabled = alerts.enabled,
                serverReady = admin && server.sources != null && entry.twitchSource,
                showServer = admin,
                busy = entry.login in server.busy,
                favorites = favorites,
                onOpen = { onOpen(entry) },
                onAlert = { on ->
                    controls.setNotify(entry.toTwitch(), own = entry.own != null, on = on)
                },
                onRecord = { confirmRecord = entry },
            )
        }
        if (shown.isEmpty()) {
            full("empty") {
                Text(
                    if (entries.isEmpty()) "No channels loaded yet" else "No channel matches the search and filter",
                    color = Vault.TextMuted,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(vertical = 32.dp, horizontal = 4.dp),
                )
            }
        }
    }
    if (adding) {
        AddChannelDialog(
            onDismiss = { adding = false },
            onAdd = { input ->
                val login = parseTwitchLogin(input)
                when {
                    login == null -> "Not a valid Twitch name."
                    byLogin[login]?.let { it.pinned || it.own != null } == true -> "${byLogin.getValue(login).displayName} is already in the list."
                    !controls.addFavorite(byLogin[login]?.toTwitch() ?: TwitchChannel(login, login, false, "", "", null)) -> {
                        controls.message.value = null
                        "$login cannot be added right now; please try again."
                    }
                    else -> {
                        adding = false
                        searching = false
                        query = ""
                        filter = ChannelFilter.All
                        null
                    }
                }
            },
        )
    }
    confirmRecord?.let { entry ->
        val recording = switches[entry.login]?.record == true
        RecordDialog(entry.displayName, recording, onDismiss = { confirmRecord = null }) {
            confirmRecord = null
            controls.manager?.setRecord(entry.login, entry.displayName, !recording)
        }
    }
}

/** History entry as a channel to open; the stream was running at the time of the alert, the player checks it again. */
private fun historyEntry(login: String, name: String, known: ChannelEntry?): ChannelEntry = known?.copy(live = true)
    ?: ChannelEntry(login, name, null, live = true, own = null, pinned = false, twitchSource = true, game = "", viewers = null)

/** Turns alerts on or off for all shown channels at once. */
@Composable
private fun BulkAlertLine(title: String, onSet: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, color = Vault.Text2, fontSize = 13.sp, modifier = Modifier.weight(1f).padding(start = 4.dp))
        TimePill("On") { onSet(true) }
        TimePill("Off") { onSet(false) }
    }
}

/** Asks for a Twitch name; [onAdd] returns the error text or null. */
@Composable
private fun AddChannelDialog(onDismiss: () -> Unit, onAdd: (String) -> String?) {
    var input by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    val submit = { error = onAdd(input) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Vault.Surface,
        titleContentColor = Vault.Heading,
        title = { Text("Add channel", fontSize = 18.sp) },
        text = {
            OutlinedTextField(
                value = input,
                onValueChange = {
                    input = it
                    error = null
                },
                label = { Text("Twitch name or URL") },
                singleLine = true,
                isError = error != null,
                supportingText = error?.let { { Text(it, color = Vault.Error) } },
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = submit, enabled = input.isNotBlank()) { Text("Add", color = Vault.AccentBright) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Vault.Text2) } },
    )
}

/** Second line of a channel: game and viewers when live, otherwise what it offers. */
internal fun entryStatus(entry: ChannelEntry): String {
    val own = entry.own
    return when {
        entry.live -> listOfNotNull("Live", entry.game.ifBlank { null }, entry.viewers?.let(::formatViewers)).joinToString(" · ")
        own != null && own.vodCount > 0 -> formatVodCount(own.vodCount)
        own != null -> if (entry.twitchSource) "Server channel" else "Archive channel"
        entry.pinned -> if (entry.statusKnown) "Favorite" else "Status unknown"
        else -> "Server channel"
    }
}

internal fun ChannelEntry.toTwitch() = TwitchChannel(
    login, displayName, live, title = "", gameName = game, viewers = viewers, avatarUrl = avatarUrl, statusKnown = statusKnown,
)

@Composable
private fun ManageHeader(
    searching: Boolean,
    query: String,
    onQuery: (String) -> Unit,
    onSearch: (Boolean) -> Unit,
    sort: ChannelSort,
    sorts: List<ChannelSort>,
    onSort: (ChannelSort) -> Unit,
    onBack: () -> Unit,
    onAdd: (() -> Unit)?,
) {
    var sorting by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (searching) {
            SearchField(query, onQuery, Modifier.weight(1f))
            IconAction(VaultIcons.CloseLine, "Close search", onClick = { onSearch(false) }, tint = Vault.Text2)
        } else {
            IconAction(VaultIcons.ArrowLeft, "Back", onClick = onBack, tint = Vault.Text)
            Text(
                "Channels",
                color = Vault.Heading,
                fontSize = 26.sp,
                fontWeight = FontWeight.Black,
                maxLines = 1,
                modifier = Modifier.weight(1f).padding(start = 4.dp).semantics { heading() },
            )
            if (onAdd != null) IconAction(VaultIcons.Plus, "Add channel", onClick = onAdd, tint = Vault.Text2)
            IconAction(VaultIcons.Search, "Search channel", onClick = { onSearch(true) }, tint = Vault.Text2)
            Box {
                IconAction(VaultIcons.Sort, "Sort", onClick = { sorting = true }, tint = Vault.Text2, stateDescription = sort.label)
                DropdownMenu(expanded = sorting, onDismissRequest = { sorting = false }, containerColor = Vault.SurfaceElevated) {
                    sorts.forEach { s ->
                        DropdownMenuItem(
                            text = { Text(s.label, color = if (s == sort) Vault.AccentBright else Vault.Text, fontSize = 14.sp) },
                            trailingIcon = if (s == sort) {
                                { Icon(VaultIcons.Check, contentDescription = "Selected", tint = Vault.AccentBright, modifier = Modifier.size(18.dp)) }
                            } else {
                                null
                            },
                            onClick = {
                                sorting = false
                                onSort(s)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchField(query: String, onQuery: (String) -> Unit, modifier: Modifier) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { focus.requestFocus() }
    BasicTextField(
        value = query,
        onValueChange = onQuery,
        singleLine = true,
        textStyle = TextStyle(color = Vault.Text, fontSize = 15.sp),
        cursorBrush = SolidColor(Vault.AccentBright),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
        modifier = modifier.height(48.dp).focusRequester(focus),
        decorationBox = { field ->
            Box(
                Modifier.fillMaxSize().clip(CircleShape).background(Vault.SurfaceElevated).border(1.dp, Vault.Border, CircleShape)
                    .padding(horizontal = 18.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (query.isEmpty()) Text("Search channel", color = Vault.TextMuted, fontSize = 15.sp)
                field()
            }
        },
    )
}

/** Master toggle and quiet hours for live alerts on this device. */
@Composable
private fun AlertCard(settings: LiveAlertSettings, center: LiveAlertCenter, onOpenLogin: (LiveAlertEntry) -> Unit) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(LiveAlertNotifier.canPost(context)) }
    LifecycleResumeEffect(Unit) {
        // Re-check after returning from system settings.
        allowed = LiveAlertNotifier.canPost(context)
        onPauseOrDispose { }
    }
    var editing by remember { mutableStateOf<Boolean?>(null) }
    val quiet = settings.quiet
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Vault.Surface)
            .border(1.dp, Vault.Border, RoundedCornerShape(20.dp)).padding(16.dp),
    ) {
        SwitchLine(
            "Live alerts",
            "When the app is closed, your device checks about every 15 minutes, less often while idle. Channel bells apply across all devices.",
            settings.enabled,
            center::setEnabled,
        )
        if (settings.enabled && !allowed) {
            Spacer(Modifier.height(8.dp))
            Text("Notifications are turned off for this app.", color = Vault.Error, fontSize = 13.sp)
            TextButton(onClick = { openNotificationSettings(context) }, contentPadding = PaddingValues(0.dp)) {
                Text("Open settings", color = Vault.AccentBright, fontSize = 14.sp)
            }
        }
        if (settings.enabled) {
            Spacer(Modifier.height(12.dp))
            SwitchLine("Quiet hours", "No alerts are sent during this time, not even later.", quiet.enabled) {
                center.setQuiet(quiet.copy(enabled = it))
            }
            if (quiet.enabled) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                    TimePill("From ${formatMinute(quiet.from)}") { editing = true }
                    TimePill("To ${formatMinute(quiet.to)}") { editing = false }
                }
            }
            Spacer(Modifier.height(12.dp))
            PauseLine(settings.pausedUntil, center::pause)
            AlertHistory(center.history.collectAsState().value, onOpenLogin)
        }
    }
    editing?.let { from ->
        TimeDialog(
            title = if (from) "Quiet hours start at" else "Quiet hours end at",
            minute = if (from) quiet.from else quiet.to,
            onDismiss = { editing = null },
        ) { minute ->
            editing = null
            center.setQuiet(if (from) quiet.copy(from = minute) else quiet.copy(to = minute))
        }
    }
}

/** Alert pause: pick a duration or end the active pause. */
@Composable
private fun PauseLine(pausedUntil: Long, onPause: (Long) -> Unit) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(pausedUntil) {
        now = System.currentTimeMillis()
        // When the pause expires while the screen is open, the row resets.
        while (now < pausedUntil) {
            delay((pausedUntil - now).coerceAtMost(30_000))
            now = System.currentTimeMillis()
        }
    }
    val paused = now < pausedUntil
    Text("Pause", color = Vault.Heading, fontSize = 16.sp, fontWeight = FontWeight.Bold)
    Text(
        if (paused) "No alerts until ${pauseEndText(pausedUntil, now)}." else "Temporarily mute alerts.",
        color = Vault.Text2,
        fontSize = 13.sp,
    )
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()),
    ) {
        if (paused) {
            TimePill("End pause") { onPause(0) }
        } else {
            TimePill("1 hour") { onPause(System.currentTimeMillis() + 3_600_000) }
            TimePill("3 hours") { onPause(System.currentTimeMillis() + 3 * 3_600_000) }
            TimePill("Until 8:00 AM") { onPause(nextMorning(System.currentTimeMillis())) }
        }
    }
}

@Composable
private fun AlertHistory(history: List<LiveAlertEntry>, onOpen: (LiveAlertEntry) -> Unit) {
    if (history.isEmpty()) return
    Spacer(Modifier.height(16.dp))
    Text("Last went live", color = Vault.Heading, fontSize = 16.sp, fontWeight = FontWeight.Bold)
    val now = System.currentTimeMillis()
    history.forEach { entry ->
        Row(
            Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).clip(RoundedCornerShape(12.dp))
                .clickable(role = Role.Button, onClickLabel = "Watch live") { onOpen(entry) },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(entry.name, color = Vault.Text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(alertTimeText(entry, now), color = Vault.TextMuted, fontSize = 13.sp, maxLines = 1)
        }
    }
}

private fun openNotificationSettings(context: Context) {
    try {
        context.startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
        )
    } catch (e: ActivityNotFoundException) {
        Log.e("ChannelManage", "Notification settings not available", e)
    }
}

@Composable
internal fun SwitchLine(title: String, text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).clickable(role = Role.Switch) { onChange(!checked) }
            .semantics(mergeDescendants = true) { },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = Vault.Heading, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(text, color = Vault.Text2, fontSize = 13.sp, lineHeight = 18.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Vault.Heading,
                checkedTrackColor = Vault.Accent,
                uncheckedThumbColor = Vault.Text2,
                uncheckedTrackColor = Vault.SurfaceElevated,
                uncheckedBorderColor = Vault.Border,
            ),
        )
    }
}

@Composable
private fun TimePill(text: String, onClick: () -> Unit) {
    Box(
        Modifier.height(48.dp).clip(CircleShape).background(Vault.SurfaceElevated).border(1.dp, Vault.Border, CircleShape)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = Vault.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(title: String, minute: Int, onDismiss: () -> Unit, onDone: (Int) -> Unit) {
    val time = rememberTimePickerState(initialHour = minute / 60, initialMinute = minute % 60, is24Hour = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Vault.Surface,
        titleContentColor = Vault.Heading,
        title = { Text(title, fontSize = 18.sp) },
        text = { TimeInput(time) },
        confirmButton = { TextButton(onClick = { onDone(time.hour * 60 + time.minute) }) { Text("Apply", color = Vault.AccentBright) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Vault.Text2) } },
    )
}

@Composable
private fun FilterPill(filter: ChannelFilter, count: Int, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.height(48.dp).clip(CircleShape)
            .background(if (selected) Vault.Accent else Vault.SurfaceElevated)
            .border(1.dp, if (selected) Vault.Accent else Vault.Border, CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val color = if (selected) Vault.Heading else Vault.Text
        // Same icons as on the rows: the bar doubles as their legend.
        filter.icon()?.let { Icon(it, contentDescription = null, tint = color, modifier = Modifier.size(18.dp)) }
        Text("${filter.label} $count", color = color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

private fun ChannelFilter.icon(): ImageVector? = when (this) {
    ChannelFilter.All, ChannelFilter.Live -> null
    ChannelFilter.Alert -> VaultIcons.Bell
    ChannelFilter.Record -> VaultIcons.Record
    ChannelFilter.Starred -> VaultIcons.Star
}

@Composable
internal fun MessageCard(text: String, onDismiss: () -> Unit) {
    LaunchedEffect(text) {
        delay(8_000)
        onDismiss()
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Vault.SurfaceElevated).padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            color = Vault.Text,
            fontSize = 14.sp,
            modifier = Modifier.weight(1f).padding(vertical = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
        )
        IconAction(VaultIcons.CloseLine, "Close message", onClick = onDismiss, tint = Vault.Text2)
    }
}

@Composable
private fun ChannelRow(
    entry: ChannelEntry,
    switches: ChannelSwitches,
    alertsEnabled: Boolean,
    serverReady: Boolean,
    showServer: Boolean,
    busy: Boolean,
    favorites: FavoriteScope,
    onOpen: () -> Unit,
    onAlert: (Boolean) -> Unit,
    onRecord: () -> Unit,
) {
    val watchedSec = LocalLiveWatch.current.channelSec(entry.own?.name, entry.login)
    // Favorites are reserved for administrators.
    val canFavorite = favorites.controls.twitch != null
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Vault.Surface).padding(start = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(52.dp).then(
                if (!canFavorite) Modifier
                else Modifier.clip(CircleShape).clickable(role = Role.Button, onClickLabel = "Favorite and recording") { menu = true }
                    .semantics {
                        contentDescription = "Menu for ${entry.displayName}"
                        stateDescription = if (entry.pinned) "Favorite" else "Not a favorite"
                    },
            ),
            contentAlignment = Alignment.Center,
        ) {
            AvatarCircle(entry.avatarChannel(), size = 44.dp, fontSize = 17)
            if (entry.pinned) {
                Icon(
                    VaultIcons.StarFilled,
                    contentDescription = null,
                    tint = Vault.AccentBright,
                    modifier = Modifier.align(Alignment.BottomEnd).size(20.dp).clip(CircleShape).background(Vault.Surface).padding(3.dp),
                )
            }
            if (canFavorite) FavoriteMenu(favorites, entry.toTwitch(), menu) { menu = false }
        }
        Row(
            Modifier.weight(1f).defaultMinSize(minHeight = 68.dp)
                .clickable(enabled = entry.live || entry.own != null, onClickLabel = if (entry.live) "Watch live" else "Open channel", onClick = onOpen)
                .semantics(mergeDescendants = true) { }
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(entry.displayName, color = Vault.Heading, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    entryStatus(entry),
                    color = if (entry.live) LiveSoft else Vault.Text2,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (watchedSec > 0) {
                    Text(watchedLiveLabel(watchedSec), color = Vault.WatchedLive, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        ToggleIcon(VaultIcons.Bell, "Alert for ${entry.displayName}", switches.alert, enabled = alertsEnabled) { onAlert(!switches.alert) }
        when {
            !showServer -> Unit
            busy -> Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(22.dp), color = Vault.AccentBright, strokeWidth = 2.dp)
            }
            else -> {
                ToggleIcon(VaultIcons.Record, "Recording for ${entry.displayName}", switches.record, serverReady, onRecord)
            }
        }
    }
}

private fun ChannelEntry.avatarChannel() =
    own?.copy(avatarUrl = avatarUrl) ?: Channel(login, displayName, avatarUrl, live = live, vodCount = 0, latestTs = 0L, foreign = true)

@Composable
private fun ToggleIcon(icon: ImageVector, label: String, on: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp).clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Switch, onClickLabel = if (on) "Turn off" else "Turn on", onClick = onClick)
            .semantics {
                contentDescription = label
                stateDescription = if (on) "On" else "Off"
            },
        contentAlignment = Alignment.Center,
    ) {
        if (on) Box(Modifier.size(38.dp).clip(CircleShape).background(Vault.Accent.copy(alpha = if (enabled) 0.45f else 0.2f)))
        val tint = if (on) Vault.Heading else Vault.TextMuted
        Icon(icon, contentDescription = null, tint = tint.copy(alpha = if (enabled) 1f else 0.4f), modifier = Modifier.size(20.dp))
    }
}

/** Confirmation dialog before changing recording status. */
@Composable
internal fun RecordDialog(name: String, recording: Boolean, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Vault.Surface,
        titleContentColor = Vault.Heading,
        textContentColor = Vault.Text2,
        title = { Text(if (recording) "Stop recording $name?" else "Record $name?", fontSize = 18.sp) },
        text = {
            Text(
                if (recording) "$name is no longer recorded, and a running recording ends. Existing videos stay."
                else "From now on the server records every stream of $name. " +
                    "The channel appears in StreamVault and needs storage space there.",
            )
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(if (recording) "Stop" else "Record", color = Vault.AccentBright) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Vault.Text2) } },
    )
}
