package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.desktop.live.LiveAlertPrefs
import io.github.blackwellcode.streamvault.admin.TaskRow
import io.github.blackwellcode.streamvault.admin.AdminGroup
import io.github.blackwellcode.streamvault.admin.AdminOverview
import io.github.blackwellcode.streamvault.admin.AdminUiState
import io.github.blackwellcode.streamvault.admin.AdminUser
import io.github.blackwellcode.streamvault.admin.AdminViewModel
import io.github.blackwellcode.streamvault.admin.ArchiveRow
import io.github.blackwellcode.streamvault.admin.ClipSettings
import java.util.Locale

/** Sections of the admin panel; order = order in the left sidebar. */
enum class AdminSection(val label: String) {
    Overview("Overview"),
    Channels("Channels"),
    Users("Users"),
    Security("Security"),
    Clips("Clips"),
    Backups("Backups"),
}

/** Confirmation prompt before an action that cannot be undone. */
internal data class Confirmation(val title: String, val text: String, val confirmLabel: String, val action: () -> Unit)

/** Bottom spacing so the floating library bar does not cover anything. */
private val NavClearance = 32.dp

/** More queue rows would push the remaining cards out of view. */
private const val MAX_TASKS = 12

/**
 * Admin section of the desktop app: the same features as `/admin`, `/channels`, and `/resources`
 * on the website. Destructive actions prompt first; while one action runs, all others are disabled.
 */
@Composable
fun AdminScreen(
    vm: AdminViewModel,
    modifier: Modifier = Modifier,
    channels: AdminChannelList? = null,
    requestedSection: AdminSection? = null,
    onSectionRequestHandled: () -> Unit = {},
) {
    AdminScreen(vm, AdminSection.Overview, modifier, channels, requestedSection, onSectionRequestHandled)
}

/**
 * What the shared channel list (also used on the settings page) needs in the admin area.
 * Without it, "Channels" shows the plain archive cards.
 */
class AdminChannelList(
    val library: () -> List<Channel>?,
    val favorites: FavoriteControls?,
    val liveAlerts: LiveAlertPrefs,
    val listPrefs: ChannelListPrefs = ChannelListPrefs(),
)

/** Like [AdminScreen], but starts in [initialSection] (checks the screen per section). */
@Composable
internal fun AdminScreen(
    vm: AdminViewModel,
    initialSection: AdminSection,
    modifier: Modifier = Modifier,
    channels: AdminChannelList? = null,
    requestedSection: AdminSection? = null,
    onSectionRequestHandled: () -> Unit = {},
) {
    val state by vm.state.collectAsState()
    // Reload fresh every time the tab is opened; existing data stays visible until the reply arrives.
    LaunchedEffect(Unit) { vm.refresh() }
    var section by rememberSaveable { mutableStateOf(initialSection) }
    // Jump from outside, e.g. "Channel settings" on the settings page.
    LaunchedEffect(requestedSection) {
        val requested = requestedSection ?: return@LaunchedEffect
        section = requested
        // Otherwise an open VOD browser would still cover the channel list.
        if (requested == AdminSection.Channels) vm.closeVods()
        onSectionRequestHandled()
    }
    var confirmation by remember { mutableStateOf<Confirmation?>(null) }
    val ask: (Confirmation) -> Unit = { confirmation = it }
    // Kept here instead of in the card: the list drops the card while scrolling or after a failed attempt.
    val newUserPassword = remember { mutableStateOf("") }

    Row(modifier = modifier.fillMaxSize()) {
        SectionRail(section, onSelect = { section = it })
        Column(Modifier.weight(1f).fillMaxHeight().padding(start = 8.dp, end = 24.dp, top = 20.dp)) {
            AdminHeader(section.label, state, onRefresh = vm::refresh)
            StatusBanners(state, onDismiss = vm::dismissResult)
            val overview = state.overview
            when {
                overview == null && state.loading -> CenteredHint { CircularProgressIndicator(color = Vault.Accent) }
                overview == null -> CenteredHint {
                    Text(
                        if (state.notSupported) "Admin data not available." else "No data loaded yet.",
                        color = Vault.Text2,
                    )
                }
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = NavClearance),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val idle = state.busyAction == null
                    when (section) {
                        AdminSection.Overview -> overviewSection(overview, idle, vm, ask)
                        AdminSection.Channels -> state.vodBrowser?.let { vodSection(it, idle, vm, ask) }
                            ?: if (channels != null) {
                                item(key = "channel-list") {
                                    SyncedServerFlags(overview.archives, channels.favorites, vm)
                                    Card {
                                        ChannelSettingsList(
                                            channels.library(), channels.favorites, channels.liveAlerts, admin = true,
                                            tools = adminChannelTools(overview.archives, idle, vm, ask, listHasRecord = channels.favorites != null),
                                            listPrefs = channels.listPrefs,
                                        )
                                    }
                                }
                            } else {
                                channelSection(overview.archives, idle, vm, ask)
                            }
                        AdminSection.Users -> userSection(state.users, state.groups, idle, newUserPassword, vm, ask)
                        AdminSection.Security -> securitySection(overview, idle, vm, ask)
                        AdminSection.Clips -> clipSection(overview, idle, vm)
                        AdminSection.Backups -> backupSection(overview, idle, vm, ask)
                    }
                }
            }
        }
    }

    confirmation?.let { c ->
        AppAlertDialog(
            onDismissRequest = { confirmation = null },
            title = { Text(c.title) },
            text = { Text(c.text) },
            confirmButton = {
                Button(
                    onClick = {
                        confirmation = null
                        c.action()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Vault.Live),
                ) { Text(c.confirmLabel) }
            },
            dismissButton = { TextButton(onClick = { confirmation = null }) { Text("Cancel") } },
        )
    }
}

// ---- Frame ---------------------------------------------------------------------------------

@Composable
private fun SectionRail(current: AdminSection, onSelect: (AdminSection) -> Unit) {
    Column(
        modifier = Modifier.width(200.dp).fillMaxHeight().padding(start = 16.dp, top = 20.dp, end = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            "Admin",
            style = MaterialTheme.typography.titleLarge,
            color = Vault.Heading,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 12.dp, bottom = 12.dp),
        )
        AdminSection.entries.forEach { s ->
            val active = s == current
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (active) Vault.Accent.copy(alpha = 0.22f) else Color.Transparent)
                    .clickable(role = Role.Tab, onClick = { onSelect(s) })
                    .semantics { selected = active }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Text(s.label, color = if (active) Vault.Heading else Vault.Text2)
            }
        }
    }
}

@Composable
private fun AdminHeader(title: String, state: AdminUiState, onRefresh: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp, end = LocalWindowControlsInset.current)) {
        Text(
            title,
            style = MaterialTheme.typography.headlineSmall,
            color = Vault.Heading,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        state.busyAction?.let { label ->
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Vault.Accent)
            Spacer(Modifier.width(8.dp))
            Text("$label …", color = Vault.Text2, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.width(12.dp))
        }
        if (state.loading && state.busyAction == null) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Vault.Accent)
            Spacer(Modifier.width(12.dp))
        }
        OutlinedButton(onClick = onRefresh, enabled = !state.loading) { Text("Reload") }
    }
}

@Composable
private fun StatusBanners(state: AdminUiState, onDismiss: () -> Unit) {
    if (state.notSupported) {
        Banner(
            "The server does not yet know the app's admin interface. The server update must be installed first.",
            Vault.NoticeText,
        )
    }
    state.error?.let { Banner(it, Vault.Live) }
    state.overview?.failed?.takeIf { it.isNotEmpty() }?.let { failed ->
        Banner("Not loaded: ${failed.joinToString()}", Vault.NoticeText)
    }
    state.lastResult?.let { result ->
        Banner(result.text, if (result.ok) Vault.Online else Vault.Live, onDismiss = onDismiss)
    }
}

@Composable
private fun Banner(text: String, color: Color, onDismiss: (() -> Unit)? = null) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(color.copy(alpha = 0.12f))
            .border(1.dp, color.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text(text, color = Vault.Text, modifier = Modifier.weight(1f))
        if (onDismiss != null) {
            IconAction(VaultIcons.CloseLine, "Close message", onDismiss, modifier = Modifier.size(32.dp))
        }
    }
}

@Composable
private fun CenteredHint(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().padding(bottom = NavClearance), contentAlignment = Alignment.Center) { content() }
}

@Composable
internal fun Card(title: String? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Vault.Surface)
            .border(1.dp, Vault.Border, RoundedCornerShape(12.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (title != null) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = Vault.Heading, fontWeight = FontWeight.SemiBold)
        }
        content()
    }
}

@Composable
internal fun Muted(text: String) = Text(text, color = Vault.TextMuted, style = MaterialTheme.typography.bodySmall)

@Composable
private fun Line(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, color = Vault.Text2, modifier = Modifier.width(180.dp))
        Text(value, color = Vault.Text, modifier = Modifier.weight(1f))
    }
}

/** Value with bar; yellow from 75%, red from 90%. */
@Composable
private fun Gauge(label: String, percent: Float, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Vault.Text2, modifier = Modifier.width(180.dp))
        LinearProgressIndicator(
            progress = { (percent / 100f).coerceIn(0f, 1f) },
            modifier = Modifier.width(160.dp).height(8.dp),
            color = when {
                percent >= 90f -> Vault.Live
                percent >= 75f -> Color(0xFFF5B942)
                else -> Vault.Online
            },
            trackColor = Vault.Border,
            gapSize = 0.dp,
            drawStopIndicator = {},
        )
        Text(value, color = Vault.Text, modifier = Modifier.padding(start = 14.dp))
    }
}

/** Running and waiting tasks first, then in server order; at most [MAX_TASKS]. */
internal fun visibleTasks(tasks: List<TaskRow>): List<TaskRow> =
    tasks.sortedBy { taskStatusLabel(it.status) !in setOf("running", "waiting") }.take(MAX_TASKS)

/** Human-readable server task status; unknown values pass through unchanged. */
internal fun taskStatusLabel(status: String): String = when (status.lowercase()) {
    "completed", "done", "success" -> "done"
    "running", "processing", "active" -> "running"
    "pending", "queued", "waiting" -> "waiting"
    "failed", "error" -> "Error"
    "cancelled", "canceled" -> "cancelled"
    else -> status
}

private fun taskStatusColor(status: String): Color = when (taskStatusLabel(status)) {
    "running" -> Vault.Online
    "Error" -> Vault.Live
    else -> Vault.Text2
}

@Composable
internal fun DangerButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Vault.Live),
    ) { Text(label) }
}

@Composable
private fun LabeledSwitch(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
        Spacer(Modifier.width(8.dp))
        Text(label, color = Vault.Text)
    }
}

@Composable
internal fun LabeledCheckbox(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = onChange, enabled = enabled)
        Text(label, color = Vault.Text)
    }
}

@Composable
internal fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    password: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        modifier = modifier,
    )
}

@Composable
internal fun TableRow(content: @Composable RowScope.() -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        content = content,
    )
}

// ---- Overview ------------------------------------------------------------------------------

private fun LazyListScope.overviewSection(
    o: AdminOverview,
    idle: Boolean,
    vm: AdminViewModel,
    ask: (Confirmation) -> Unit,
) {
    item {
        Card("System") {
            Line("Load (1/5/15 min)", o.load.joinToString(" / ") { String.format(Locale.US, "%.2f", it) })
            Gauge("RAM", o.ramPct.toFloat(), "${o.ramPct} %")
            val storage = o.storage
            if (storage == null) Gauge("Storage", o.diskPct.toFloat(), "${o.diskPct} %")
            else Gauge("Storage", storage.pct.toFloat(), "${storage.pct} % · ${storage.freeStr} free of ${storage.totalStr}")
        }
    }
    item {
        Card("Task queue") {
            Line("Active", o.taskQueue.totalActive.toString())
            if (o.taskQueue.error.isNotBlank()) Text(o.taskQueue.error, color = Vault.Live)
            if (o.taskQueue.tasks.isEmpty()) Muted("No tasks.")
            visibleTasks(o.taskQueue.tasks).forEach { t ->
                TableRow {
                    Text("#${t.id}", color = Vault.TextMuted, modifier = Modifier.width(56.dp))
                    Text(taskTypeLabel(t.type), color = Vault.Text2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(110.dp))
                    Text(taskFile(t), color = Vault.Text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(taskStatusLabel(t.status) + if (t.attempts > 1) " · ${t.attempts}×" else "",
                        color = taskStatusColor(t.status), maxLines = 1, modifier = Modifier.width(100.dp))
                    Text(t.age, color = Vault.TextMuted, modifier = Modifier.width(48.dp))
                }
                if (t.error.isNotBlank()) Muted(t.error)
            }
            val more = o.taskQueue.tasks.size - MAX_TASKS
            if (more > 0) Muted("… and $more more")
            Row { DangerButton("Remux all VODs", idle) {
                ask(Confirmation("Remux all?", "Starts converting all VODs. This puts load on the server for longer.", "Remux", vm::remuxAll))
            } }
        }
    }
    item {
        Card("Recording status") {
            if (o.recordingHealth.isEmpty()) Muted("No running recordings.")
            o.recordingHealth.forEach { r ->
                TableRow {
                    Text(r.name, color = Vault.ChannelName, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(160.dp))
                    Text(r.statusLabel.ifBlank { r.status }, color = if (r.fresh) Vault.Online else Vault.NoticeText, modifier = Modifier.width(140.dp))
                    Text(listOf(r.filename, r.sizeStr, r.updatedAge).filter { it.isNotBlank() && it != "-" }.joinToString(" · "),
                        color = Vault.Text2, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (r.statusMessage.isNotBlank()) Muted(r.statusMessage)
            }
        }
    }
    item {
        Card("Recent errors") {
            if (o.recentErrors.isEmpty()) Muted("None.")
            o.recentErrors.forEach { e ->
                TableRow {
                    Text(e.type, color = Vault.Text, modifier = Modifier.width(160.dp))
                    Text(e.error, color = Vault.Text2, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(e.age, color = Vault.TextMuted, modifier = Modifier.width(90.dp))
                }
            }
        }
    }
}

// ---- Channels ---------------------------------------------------------------------------------

private fun LazyListScope.channelSection(
    archives: List<ArchiveRow>,
    idle: Boolean,
    vm: AdminViewModel,
    ask: (Confirmation) -> Unit,
) {
    item { AddChannelCard(idle, vm, ask) }
    if (archives.isEmpty()) item { Muted("No channels added.") }
    items(archives, key = { it.archive }) { a -> ArchiveCard(a, idle, vm, ask) }
}

/** Archive row for a list entry: by archive name or, for plain server sources, by source name. */
internal fun archiveFor(entry: ChannelEntry, archives: List<ArchiveRow>): ArchiveRow? =
    archives.firstOrNull { it.archive == entry.archive } ?: archives.firstOrNull { a -> a.sources.any { it.name.equals(entry.login, ignoreCase = true) } }

/** Server tools in the shared channel list: create on top, management per row, remaining archives below. */
internal fun adminChannelTools(
    archives: List<ArchiveRow>,
    idle: Boolean,
    vm: AdminViewModel,
    ask: (Confirmation) -> Unit,
    /** Whether the list itself has a recording column. Without the Twitch page it does not; then the switch stays in the management. */
    listHasRecord: Boolean = true,
) = ChannelAdminTools(
    top = { ServerChannelBar(idle, vm, ask) },
    details = { entry ->
        archiveFor(entry, archives)?.let { a ->
            {
                Text("Archive ${a.archive}", color = Vault.ChannelName, fontWeight = FontWeight.SemiBold)
                ArchiveTools(a, if (listHasRecord) entry.login else null, idle, vm, ask)
            }
        }
    },
    bottom = { entries ->
        val rest = archives.filter { a -> entries.none { archiveFor(it, archives) == a } }
        if (rest.isNotEmpty()) {
            Text("Other server channels without a Twitch login", color = Vault.Text2, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
            rest.forEach { a -> ArchiveCard(a, idle, vm, ask) }
        }
    },
)

/**
 * The admin overview and the switches of the list read the same server flags separately: when one side
 * changes, the other reloads (recording toggled in the management -> list; in the list -> overview).
 */
@Composable
private fun SyncedServerFlags(archives: List<ArchiveRow>, favorites: FavoriteControls?, vm: AdminViewModel) {
    favorites ?: return
    val recorded = favorites.favorites.state.collectAsState().value.recorded
    var seenRecorded by remember { mutableStateOf(recorded) }
    val archiveFlags = archives.map { a -> a.sources.map { it.name to it.record } }
    // First composition: the list loads itself; after that only when the sources really changed.
    var seenArchives by remember { mutableStateOf(archiveFlags) }
    LaunchedEffect(archiveFlags) {
        if (archiveFlags != seenArchives) {
            seenArchives = archiveFlags
            favorites.favorites.refresh(force = true)
        }
    }
    LaunchedEffect(recorded) {
        if (recorded != seenRecorded && recorded != null && seenRecorded != null) vm.refresh()
        seenRecorded = recorded
    }
}

/** Create a server channel with recording (expandable) and restart the recording service. */
@Composable
private fun ServerChannelBar(idle: Boolean, vm: AdminViewModel, ask: (Confirmation) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { open = !open }) { Text(if (open) "Server channel: close" else "Create server channel …") }
            RestartRecorderButton(idle, vm, ask)
        }
        if (open) {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Vault.SurfaceElevated).padding(14.dp),
            ) {
                Muted("Creates the source on the server; \"Add\" next to it only sets a star.")
                AddChannelForm(idle, vm, restartButton = false, ask)
            }
        }
    }
}

@Composable
private fun RestartRecorderButton(idle: Boolean, vm: AdminViewModel, ask: (Confirmation) -> Unit) {
    OutlinedButton(
        onClick = {
            ask(Confirmation(
                "Restart recording service?",
                "Recorder and worker will restart; running recordings will be interrupted.",
                "Restart",
                vm::restartRecorder,
            ))
        },
        enabled = idle,
    ) { Text("Restart recording service") }
}

@Composable
private fun AddChannelCard(idle: Boolean, vm: AdminViewModel, ask: (Confirmation) -> Unit) {
    Card("Add channel") { AddChannelForm(idle, vm, restartButton = true, ask) }
}

@Composable
private fun AddChannelForm(idle: Boolean, vm: AdminViewModel, restartButton: Boolean, ask: (Confirmation) -> Unit) {
    var channel by rememberSaveable { mutableStateOf("") }
    var archive by rememberSaveable { mutableStateOf("") }
    var record by rememberSaveable { mutableStateOf(true) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Field("Channel or URL", channel, { channel = it }, Modifier.widthIn(min = 260.dp))
        Field("Archive (optional)", archive, { archive = it }, Modifier.widthIn(min = 200.dp))
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LabeledSwitch("Record (off = live only)", record, true) { record = it }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(
            onClick = {
                vm.addChannel(channel, archive, record) {
                    channel = ""
                    archive = ""
                }
            },
            enabled = idle && channel.isNotBlank(),
        ) { Text("Add") }
        if (restartButton) RestartRecorderButton(idle, vm, ask)
    }
}

@Composable
private fun ArchiveCard(a: ArchiveRow, idle: Boolean, vm: AdminViewModel, ask: (Confirmation) -> Unit) {
    Card {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(a.archive, style = MaterialTheme.typography.titleMedium, color = Vault.ChannelName,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        }
        ArchiveTools(a, skipRecordFor = null, idle, vm, ask)
    }
}

/** Server management of an archive: visibility, media, sources with recording, live stream and removal. */
@Composable
private fun ArchiveTools(a: ArchiveRow, skipRecordFor: String?, idle: Boolean, vm: AdminViewModel, ask: (Confirmation) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { vm.setVisibility(a.archive, adminOnly = false) }, enabled = idle) { Text("Visible to members") }
        OutlinedButton(
            onClick = {
                ask(Confirmation("Admins only?", "${a.archive} will be hidden from members.", "Hide") {
                    vm.setVisibility(a.archive, adminOnly = true)
                })
            },
            enabled = idle,
        ) { Text("Admins only") }
        ArchiveMediaButtons(a.archive, idle, vm, ask)
        if (a.sources.any { it.recording }) {
            DangerButton("Stop recording", idle) {
                ask(Confirmation("Stop recording?", "The running recording of ${a.archive} will be stopped.", "Stop") {
                    vm.stopRecording(a.archive)
                })
            }
        }
    }
    a.sources.forEach { s ->
        TableRow {
            Column(Modifier.weight(1f)) {
                Text(s.name, color = Vault.Text, fontWeight = FontWeight.Medium)
                Muted(
                    listOfNotNull(
                        s.platform.ifBlank { null },
                        if (s.recording) "recording" else null,
                        if (s.live) "live" else null,
                    ).joinToString(" · "),
                )
            }
            // The Twitch source of the row is already toggled by the recording switch in the list.
            if (!s.name.equals(skipRecordFor, ignoreCase = true)) LabeledSwitch("Recording", s.record, idle) { on ->
                if (on) {
                    vm.setSourceRecord(s.name, true)
                } else {
                    ask(Confirmation("Turn off recording?", "${s.name} will then no longer be recorded.", "Turn off") {
                        vm.setSourceRecord(s.name, false)
                    })
                }
            }
            if (s.live) {
                OutlinedButton(
                    onClick = {
                        ask(Confirmation("Stop live?", "The live stream of ${s.name} will end for all viewers.", "Stop") {
                            vm.liveStop(s.name)
                        })
                    },
                    enabled = idle,
                ) { Text("Stop live stream") }
            } else {
                OutlinedButton(onClick = { vm.liveStart(s.name) }, enabled = idle) { Text("Start live stream") }
            }
            DangerButton("Remove", idle) {
                ask(Confirmation("Remove source?", "${s.name} will be removed from ${a.archive}. Existing VODs will stay.", "Remove") {
                    vm.removeSource(s.name)
                })
            }
        }
    }
}

// ---- Users ---------------------------------------------------------------------------------

private fun LazyListScope.userSection(
    users: List<AdminUser>,
    groups: List<AdminGroup>,
    idle: Boolean,
    newUserPassword: MutableState<String>,
    vm: AdminViewModel,
    ask: (Confirmation) -> Unit,
) {
    item { CreateUserCard(groups, idle, newUserPassword, vm) }
    val pending = users.filter { !it.active && !it.isSystemAdmin }
    if (pending.isNotEmpty()) {
        item {
            Card("Inactive / awaiting activation") {
                pending.forEach { u ->
                    TableRow {
                        Text(u.username, color = Vault.Text, modifier = Modifier.weight(1f))
                        Text(u.email, color = Vault.Text2, modifier = Modifier.weight(1f))
                        Button(onClick = { vm.approveUser(u.username) }, enabled = idle) { Text("Unblock") }
                        DangerButton("Reject", idle) {
                            ask(Confirmation("Reject ${u.username}'s account?", "An existing account may be removed.", "Reject") { vm.denyUser(u.username) })
                        }
                    }
                }
            }
        }
    }
    items(users, key = { it.username }) { u -> UserRow(u, groups, idle, vm, ask) }
}

@Composable
private fun CreateUserCard(groups: List<AdminGroup>, idle: Boolean, newPassword: MutableState<String>, vm: AdminViewModel) {
    var username by rememberSaveable { mutableStateOf("") }
    var password by newPassword
    var email by rememberSaveable { mutableStateOf("") }
    var groupId by rememberSaveable { mutableStateOf<Long?>(null) }
    Card("Create user") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Field("Username", username, { username = it })
            Field("Password", password, { password = it }, password = true)
            Field("Email (optional)", email, { email = it })
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GroupPicker(groups, groupId, enabled = true) { groupId = it }
            Button(
                onClick = {
                    vm.createUser(username, password, email, groupId) {
                        username = ""
                        password = ""
                        email = ""
                    }
                },
                enabled = idle && username.isNotBlank() && password.isNotEmpty(),
            ) { Text("Create") }
        }
    }
}

@Composable
private fun UserRow(u: AdminUser, groups: List<AdminGroup>, idle: Boolean, vm: AdminViewModel, ask: (Confirmation) -> Unit) {
    var settingPassword by remember { mutableStateOf(false) }
    Card {
        TableRow {
            Column(Modifier.weight(1f)) {
                Text(u.username, color = Vault.Heading, fontWeight = FontWeight.SemiBold)
                Muted(
                    listOfNotNull(
                        u.role.ifBlank { null },
                        u.email.ifBlank { null },
                        formatRecordedTs(u.lastSeenAt).ifBlank { null }?.let { "last seen $it" },
                    ).joinToString(" · "),
                )
            }
            if (u.isSystemAdmin) {
                Muted("System admin")
            } else {
                LabeledSwitch("Active", u.active, idle) { vm.updateUser(u.username, it, u.groupId, null) }
                GroupPicker(groups, u.groupId, enabled = idle) { vm.updateUser(u.username, u.active, it, null) }
            }
            OutlinedButton(onClick = { settingPassword = true }, enabled = idle) { Text("Set password") }
            if (!u.isSystemAdmin) {
                DangerButton("Delete", idle) {
                    ask(Confirmation("Delete user?", "${u.username} will be permanently deleted.", "Delete") { vm.deleteUser(u.username) })
                }
            }
        }
    }
    if (settingPassword) {
        var pw by remember { mutableStateOf("") }
        var sent by remember { mutableStateOf(false) }
        val state by vm.state.collectAsState()
        AppAlertDialog(
            onDismissRequest = { settingPassword = false },
            title = { Text("New password for ${u.username}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Field("New password", pw, { pw = it }, Modifier.fillMaxWidth(), password = true)
                    // The banner of the page is hidden behind the dialog.
                    state.lastResult?.takeIf { sent && !it.ok }?.let { Text(it.text, color = Vault.Live) }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        sent = true
                        vm.updateUser(u.username, u.active, u.groupId, pw) { settingPassword = false }
                    },
                    enabled = idle && pw.isNotEmpty(),
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { settingPassword = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun GroupPicker(groups: List<AdminGroup>, selected: Long?, enabled: Boolean, onSelect: (Long?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val label = groups.firstOrNull { it.id == selected }?.name ?: "No group"
    Box {
        OutlinedButton(onClick = { open = true }, enabled = enabled, modifier = Modifier.semantics { contentDescription = "Group: $label" }) {
            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.width(4.dp))
            Icon(VaultIcons.ChevronRight, contentDescription = null, modifier = Modifier.size(16.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("No group") }, onClick = {
                open = false
                if (selected != null) onSelect(null)
            })
            groups.forEach { g ->
                DropdownMenuItem(text = { Text("${g.name} (${g.memberCount})") }, onClick = {
                    open = false
                    if (g.id != selected) onSelect(g.id)
                })
            }
        }
    }
}

// ---- Security -----------------------------------------------------------------------------

private fun LazyListScope.securitySection(
    o: AdminOverview,
    idle: Boolean,
    vm: AdminViewModel,
    ask: (Confirmation) -> Unit,
) {
    item {
        var ip by rememberSaveable { mutableStateOf("") }
        Card("IP bans") {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Field("IP address", ip, { ip = it })
                Button(
                    onClick = {
                        val target = ip
                        ask(Confirmation("Ban IP?", "$target will be banned from the entire site.", "Block") {
                            vm.banIp(target) { ip = "" }
                        })
                    },
                    enabled = idle && ip.isNotBlank(),
                ) { Text("Block") }
            }
            if (o.bans.isEmpty()) Muted("No bans.")
            o.bans.forEach { banned ->
                TableRow {
                    Text(banned, color = Vault.Text, modifier = Modifier.weight(1f))
                    OutlinedButton(onClick = { vm.unbanIp(banned) }, enabled = idle) { Text("Unban") }
                }
            }
        }
    }
    item {
        Card("Sign-ins (latest ${o.loginLogs.size})") {
            if (o.loginLogs.isEmpty()) Muted("No entries.")
            o.loginLogs.forEach { l ->
                TableRow {
                    Text(formatRecordedTs(l.ts), color = Vault.TextMuted, modifier = Modifier.width(140.dp))
                    Text(l.username.ifBlank { "—" }, color = Vault.Text, modifier = Modifier.width(160.dp))
                    Text(l.ip, color = Vault.Text2, modifier = Modifier.weight(1f))
                    Text(if (l.success) "successful" else "failed", color = if (l.success) Vault.Online else Vault.Live)
                }
            }
        }
    }
}

// ---- Clips ----------------------------------------------------------------------------------

private fun LazyListScope.clipSection(o: AdminOverview, idle: Boolean, vm: AdminViewModel) {
    // A failed part returns default values; saving would overwrite the real setting.
    item {
        if ("clip_settings" in o.failed) NotLoadedCard("Clip settings") else ClipSettingsCard(o.clipSettings, idle, vm)
    }
}

@Composable
private fun NotLoadedCard(title: String) {
    Card(title) { Text("Could not be loaded; editing is locked. Please reload.", color = Vault.NoticeText) }
}

@Composable
private fun ClipSettingsCard(clip: ClipSettings, idle: Boolean, vm: AdminViewModel) {
    var pre by remember(clip) { mutableStateOf(clip.prerollSec.toString()) }
    var post by remember(clip) { mutableStateOf(clip.postrollSec.toString()) }
    var quality by remember(clip) { mutableStateOf(clip.quality) }
    var audio by remember(clip) { mutableStateOf(clip.includeAudio) }
    val preSec = pre.toIntOrNull()
    val postSec = post.toIntOrNull()
    Card("Clip settings") {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Field("Seconds before", pre, { v -> pre = v.filter(Char::isDigit).take(4) }, Modifier.width(180.dp))
            Field("Seconds after", post, { v -> post = v.filter(Char::isDigit).take(4) }, Modifier.width(180.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = quality == "fast", onClick = { quality = "fast" })
            Text("Fast", color = Vault.Text)
            Spacer(Modifier.width(16.dp))
            RadioButton(selected = quality == "high", onClick = { quality = "high" })
            Text("High quality", color = Vault.Text)
        }
        LabeledSwitch("Include audio", audio, true) { audio = it }
        Row {
            Button(
                onClick = { vm.saveClipSettings(clip, preSec ?: 0, postSec ?: 0, quality, audio) },
                enabled = idle && preSec != null && postSec != null,
            ) { Text("Save") }
        }
    }
}

// ---- Backups --------------------------------------------------------------------------------

private fun LazyListScope.backupSection(
    o: AdminOverview,
    idle: Boolean,
    vm: AdminViewModel,
    ask: (Confirmation) -> Unit,
) {
    item { Row { Button(onClick = vm::createBackup, enabled = idle) { Text("Create backup now") } } }
    if (o.backups.isEmpty()) item { Muted("No backups available.") }
    items(o.backups, key = { it.filename }) { b ->
        Card {
            TableRow {
                Column(Modifier.weight(1f)) {
                    Text(b.filename, color = Vault.Text)
                    Muted(listOf(b.dateStr, b.sizeStr, if (b.onDisk) "" else "File missing").filter { it.isNotBlank() }.joinToString(" · "))
                }
                DangerButton("Delete", idle) {
                    ask(Confirmation("Delete backup?", "${b.filename} will be permanently deleted.", "Delete") { vm.deleteBackup(b.filename) })
                }
            }
        }
    }
}



/** Conversion and preview image run once per recording each; without the type the rows would look the same. */
internal fun taskTypeLabel(type: String): String = when (type) {
    "thumbnail" -> "Thumbnail"
    "remux_vod" -> "Conversion"
    else -> type.replace('_', ' ').replaceFirstChar { it.uppercase() }
}

/** "pixelharbor / pixelharbor_tw_….mp4" → "pixelharbor_tw_….mp4": the filename already names the channel. */
internal fun taskFile(task: TaskRow): String {
    val parts = task.label.split(" / ", limit = 2)
    return if (parts.size == 2 && parts[1].startsWith("${parts[0].trimEnd('_')}_", ignoreCase = true)) parts[1] else task.label
}

/** 1536 → "1,5 KB"; for display only. */
internal fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = listOf("KB", "MB", "GB", "TB")
    var value = bytes / 1024.0
    var i = 0
    while (value >= 1024 && i < units.lastIndex) {
        value /= 1024
        i++
    }
    return String.format(Locale.US, "%.1f %s", value, units[i])
}
