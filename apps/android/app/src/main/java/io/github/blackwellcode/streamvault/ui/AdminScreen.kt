package io.github.blackwellcode.streamvault.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.blackwellcode.streamvault.admin.AdminOverview
import io.github.blackwellcode.streamvault.admin.AdminUiState
import io.github.blackwellcode.streamvault.admin.AdminViewModel
import io.github.blackwellcode.streamvault.admin.VodBrowser
import io.github.blackwellcode.streamvault.admin.loadImage
import io.github.blackwellcode.streamvault.data.Vod

private enum class AdminSection(val label: String) {
    Overview("Overview"),
    Channels("Channels"),
    Vods("VODs"),
    Users("Users"),
    Security("Security"),
    Clips("Clips"),
    Backups("Backups"),
}

/** Confirmation before an action that cannot be undone, or only with difficulty. */
internal data class Confirmation(val title: String, val text: String, val confirmLabel: String, val action: () -> Unit)

private enum class VodField { Title, FileName, Description }

/** Text input for a VOD. */
private data class VodEdit(val vod: Vod, val field: VodField)

/** Only channel, name and title survive a process restart; the dialog needs nothing more. */
private val VodEditSaver = listSaver<VodEdit?, String>(
    save = { e -> if (e == null) emptyList() else listOf(e.vod.channel, e.vod.name, e.vod.title, e.field.name) },
    restore = { (channel, name, title, field) -> VodEdit(Vod(channel, name, title, "", 0, 0, null, "", "", ""), VodField.valueOf(field)) },
)

/** Admin management: server state, channels, VODs, users, bans, clips and backups. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AdminScreen(model: AdminViewModel, onBack: () -> Unit) {
    val state by model.state.collectAsState()
    var section by rememberSaveable { mutableStateOf(AdminSection.Overview) }
    var confirm by remember { mutableStateOf<Confirmation?>(null) }
    var edit by rememberSaveable(stateSaver = VodEditSaver) { mutableStateOf<VodEdit?>(null) }
    var creatingUser by rememberSaveable { mutableStateOf(false) }
    var passwordFor by rememberSaveable { mutableStateOf<String?>(null) }
    // Target of the photo picker; saved because Android may end the app while it is open.
    var imageArchive by rememberSaveable { mutableStateOf("") }
    var imageIsBanner by rememberSaveable { mutableStateOf(false) }
    val resolver = LocalContext.current.applicationContext.contentResolver
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        val archive = imageArchive
        if (uri != null && archive.isNotEmpty()) {
            confirm = if (imageIsBanner) {
                Confirmation("Replace banner?", "The chosen image becomes the new banner of $archive.", "Upload") { model.uploadBanner(archive) { loadImage(resolver, uri) } }
            } else {
                Confirmation("Replace profile picture?", "The chosen image becomes the new profile picture of $archive.", "Upload") { model.uploadAvatar(archive) { loadImage(resolver, uri) } }
            }
        }
    }
    val refusal = state.lastResult?.takeIf { !it.ok }?.text
    val dialogOpen = edit != null || creatingUser || passwordFor != null
    val grid = rememberLazyGridState()
    // The message sits at the top; without this a refusal would go unnoticed further down the list.
    LaunchedEffect(refusal, dialogOpen) { if (refusal != null && !dialogOpen) grid.animateScrollToItem(0) }
    val browser = state.vodBrowser
    LaunchedEffect(model) { model.refresh() }
    BackHandler { if (browser != null && section == AdminSection.Vods) model.closeVods() else onBack() }

    InsetPullToRefreshBox(isRefreshing = state.loading && state.overview != null, onRefresh = model::refresh, modifier = Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(340.dp),
            state = grid,
            modifier = Modifier.fillMaxSize().imePadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp + LocalNavInset.current),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            wide("head") {
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding().padding(top = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconAction(VaultIcons.ArrowLeft, "Back", onClick = onBack, tint = Vault.Text)
                    Text("Admin", color = Vault.Heading, fontSize = 26.sp, fontWeight = FontWeight.Black, modifier = Modifier.weight(1f))
                    if (state.busyAction != null) {
                        CircularProgressIndicator(Modifier.padding(end = 12.dp).size(22.dp), color = Vault.AccentBright, strokeWidth = 2.dp)
                    }
                }
            }
            wide("sections") {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val waiting = pendingUsers(state.users).size
                    AdminSection.entries.forEach { s ->
                        val label = if (s == AdminSection.Users && waiting > 0) "${s.label} · $waiting new" else s.label
                        StatusChip(label, selected = s == section) { section = s }
                    }
                }
            }
            // An open dialog shows the refusal itself.
            state.lastResult?.takeIf { !dialogOpen }?.let { r -> wide("result") { MessageCard(r.text, onDismiss = model::dismissResult) } }
            state.error?.let { e -> wide("error") { ReloadErrorCard(e, onRetry = model::refresh) } }
            val overview = state.overview
            when {
                state.notSupported -> wide("unsupported") { Muted("The server does not know the app admin yet.") }
                overview == null -> if (state.error == null) wide("loading") { Loading() }
                section == AdminSection.Overview -> overviewSection(overview, state, model) { confirm = it }
                section == AdminSection.Channels -> channelsSection(overview, state, model, pickImage = { archive, banner ->
                    imageArchive = archive
                    imageIsBanner = banner
                    picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
                }) { confirm = it }
                section == AdminSection.Vods ->
                    if (browser == null) archiveSection(overview, state, model) { confirm = it } else vodSection(browser, state, model, {
                        model.dismissResult()
                        edit = it
                    }) { confirm = it }
                section == AdminSection.Users -> userSection(
                    state,
                    model,
                    onCreate = {
                        model.dismissResult()
                        creatingUser = true
                    },
                    onPassword = {
                        model.dismissResult()
                        passwordFor = it
                    },
                ) { confirm = it }
                section == AdminSection.Security -> securitySection(overview, state, model) { confirm = it }
                section == AdminSection.Clips -> clipSection(overview, state, model)
                section == AdminSection.Backups -> backupSection(overview, state, model) { confirm = it }
            }
        }
    }

    // Without loaded admin data (rights lost, still loading) no dialog may stay usable.
    if (state.overview == null) return
    confirm?.let { c ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            containerColor = Vault.Surface,
            titleContentColor = Vault.Heading,
            textContentColor = Vault.Text2,
            title = { Text(c.title, fontSize = 18.sp) },
            text = { Text(c.text) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    c.action()
                }) { Text(c.confirmLabel, color = Vault.Live) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel", color = Vault.Text2) } },
        )
    }
    val busy = state.busyAction != null
    edit?.let { e ->
        VodEditDialog(e, busy, refusal, onDismiss = { edit = null; model.dismissResult() }) { text ->
            // Close only after success, otherwise an error would discard the entered text.
            val close = { if (edit == e) edit = null }
            when (e.field) {
                VodField.Title -> model.saveVodTitle(e.vod, text, close)
                VodField.FileName -> model.renameVod(e.vod, text, close)
                VodField.Description -> model.saveVodDescription(e.vod, text, close)
            }
        }
    }
    if (creatingUser) {
        CreateUserDialog(state.groups, busy, refusal, onDismiss = { creatingUser = false; model.dismissResult() }) { name, password, email, group ->
            model.createUser(name, password, email, group) { creatingUser = false }
        }
    }
    passwordFor?.let { name ->
        PasswordDialog(name, busy, refusal, onDismiss = { passwordFor = null; model.dismissResult() }) { password ->
            model.setUserPassword(name, password) { if (passwordFor == name) passwordFor = null }
        }
    }
}

internal fun LazyGridScope.wide(key: String, content: @Composable () -> Unit) =
    item(key = key, span = { GridItemSpan(maxLineSpan) }) { content() }

// ---- Overview ----------------------------------------------------------------------------------------

private fun LazyGridScope.overviewSection(o: AdminOverview, state: AdminUiState, model: AdminViewModel, ask: (Confirmation) -> Unit) {
    item(key = "server") {
        AdminCard("Server") {
            Gauge("Memory", o.ramPct)
            Gauge("System drive", o.diskPct)
            o.storage?.let { Gauge("Archive", it.pct, "${it.freeStr} of ${it.totalStr} free") }
            if (o.load.isNotEmpty()) Muted("Load: " + o.load.joinToString(" · ") { "%.2f".format(java.util.Locale.US, it) })
            if (o.failed.isNotEmpty()) Muted("Unavailable: ${o.failed.joinToString()}")
        }
    }
    item(key = "recordings") {
        val running = o.archives.filter { a -> a.sources.any { it.recording } }
        AdminCard("Running recordings") {
            when {
                "channels" in o.failed -> Muted("The server could not read the recordings right now.")
                running.isEmpty() -> Muted("No running recordings.")
            }
            running.forEach { a ->
                val names = a.sources.filter { it.recording }.map { it.name }
                val health = o.recordingHealth.firstOrNull { h -> h.name.equals(a.archive, true) || names.any { it.equals(h.name, true) } }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Strong(a.archive)
                        if (health != null) {
                            if (health.title.isNotBlank()) Muted(health.title, maxLines = 2)
                            Muted(listOf(health.statusLabel, health.sizeStr, health.updatedAge).filter(String::isNotBlank).joinToString(" · "))
                        }
                    }
                    DangerButton("Stop", state.busyAction == null) {
                        ask(Confirmation("Stop recording?", "The recording for ${a.archive} will end soon and stay off, including for later streams. Turn it back on: in the Live tab via the bell.", "Stop") { model.stopRecording(a.archive) })
                    }
                }
            }
        }
    }
    item(key = "tasks") {
        AdminCard("Background tasks") {
            val q = o.taskQueue
            if (q.error.isNotBlank()) Text(q.error, color = Vault.Error, fontSize = 13.sp)
            val shown = visibleTasks(q.tasks)
            if (shown.isEmpty() && q.error.isBlank()) Muted("Nothing to do.")
            shown.forEach { t ->
                Column {
                    Text("${taskTypeLabel(t.type)} · ${taskStatusLabel(t.status)}", color = Vault.Text, fontSize = 14.sp)
                    Muted(listOf(taskFile(t), t.age).filter(String::isNotBlank).joinToString(" · "), maxLines = 1)
                    if (t.error.isNotBlank()) Text(t.error, color = Vault.Error, fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
    if (o.recentErrors.isNotEmpty()) {
        item(key = "errors") {
            AdminCard("Recent errors") {
                o.recentErrors.take(5).forEach { e ->
                    Column {
                        Text(listOf(taskTypeLabel(e.type), e.age).filter(String::isNotBlank).joinToString(" · "), color = Vault.Text, fontSize = 14.sp)
                        Muted(e.error, maxLines = 3)
                    }
                }
            }
        }
    }
}

@Composable
private fun Gauge(label: String, pct: Int, detail: String? = null) {
    val value = pct.coerceIn(0, 100)
    val color = when (gaugeLevel(value)) {
        GaugeLevel.Full -> Vault.Live
        GaugeLevel.High -> Vault.WatchedLive
        GaugeLevel.Ok -> Vault.Online
    }
    Column(Modifier.clearAndSetSemantics { contentDescription = listOfNotNull("$label: $value percent used", detail).joinToString(", ") }) {
        Row {
            Text(label, color = Vault.Text, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Text("$value %", color = color, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
        Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(6.dp).clip(CircleShape).background(Vault.SurfaceElevated)) {
            Box(Modifier.fillMaxWidth(value / 100f).height(6.dp).background(color, CircleShape))
        }
        if (detail != null) Muted(detail)
    }
}

// ---- VODs ---------------------------------------------------------------------------------------------

private fun LazyGridScope.archiveSection(o: AdminOverview, state: AdminUiState, model: AdminViewModel, ask: (Confirmation) -> Unit) {
    if (o.archives.isNotEmpty()) {
        wide("remux-all") {
            PlainButton("Remux all VODs", state.busyAction == null) {
                ask(Confirmation("Remux all VODs?", "The server converts the VODs of all archives in the background and re-encodes their audio. This puts load on it for longer.", "Remux", model::remuxAll))
            }
        }
    }
    if (o.archives.isEmpty()) {
        wide("no-archives") { Muted(if ("channels" in o.failed) "The server could not read the archives right now." else "No archives available.") }
    }
    items(o.archives, key = { "archive-${it.archive}" }) { a ->
        Row(
            Modifier.fillMaxWidth().clip(CARD).background(Vault.Surface).border(1.dp, Vault.Border, CARD)
                .clickable(role = Role.Button) { model.openVods(a.archive) }.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Strong(a.archive)
                if (a.sources.any { it.recording }) Text("Recording now", color = Vault.Live, fontSize = 13.sp)
            }
            Text("VODs", color = Vault.AccentBright, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
private fun LazyGridScope.vodSection(
    b: VodBrowser,
    state: AdminUiState,
    model: AdminViewModel,
    onEdit: (VodEdit) -> Unit,
    ask: (Confirmation) -> Unit,
) {
    val idle = state.busyAction == null && !b.loading
    wide("vod-head") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(b.archive, color = Vault.Heading, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = model::closeVods) { Text("All archives", color = Vault.AccentBright) }
        }
    }
    b.error?.let { e -> wide("vod-error") { ReloadErrorCard(e, onRetry = { model.vodPage(b.page) }) } }
    if (b.vods.isEmpty() && b.error == null) wide("vod-empty") { if (b.loading) Loading() else Muted("No VODs in this archive.") }
    items(b.vods, key = { "vod-${it.channel}/${it.name}" }) { v ->
        AdminCard(v.title.ifBlank { v.name }) {
            Muted(v.name, maxLines = 2)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PlainButton("Title", idle) { onEdit(VodEdit(v, VodField.Title)) }
                PlainButton("Rename", idle) { onEdit(VodEdit(v, VodField.FileName)) }
                PlainButton("Description", idle) { onEdit(VodEdit(v, VodField.Description)) }
                PlainButton("Remux", idle) {
                    ask(Confirmation("Remux VOD?", "${v.name} will be repackaged in the background (audio unchanged). This puts load on the server.", "Remux") { model.remuxVod(v) })
                }
                DangerButton("Delete", idle) {
                    ask(
                        Confirmation(
                            "Delete VOD?",
                            "“${v.title.ifBlank { v.name }}” (${v.name}) will be permanently deleted, including thumbnail and chat.",
                            "Delete",
                        ) { model.deleteVod(v) },
                    )
                }
            }
        }
    }
    if (b.totalPages > 1) {
        wide("vod-pages") {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PlainButton("Back", idle && b.page > 1) { model.vodPage(b.page - 1) }
                Text("Page ${b.page} of ${b.totalPages}", color = Vault.Text2, fontSize = 14.sp)
                PlainButton("Next", idle && b.page < b.totalPages) { model.vodPage(b.page + 1) }
            }
        }
    }
}

@Composable
private fun VodEditDialog(edit: VodEdit, busy: Boolean, error: String?, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    val rename = edit.field == VodField.FileName
    val old = when (edit.field) {
        VodField.Title -> edit.vod.title
        VodField.FileName -> edit.vod.name.substringBeforeLast('.')
        // The VOD list does not contain the current description.
        VodField.Description -> ""
    }
    var text by rememberSaveable(edit.vod.name, edit.field) { mutableStateOf(old) }
    val valid = !busy && text.trim() != old && if (rename) isValidVodBaseName(text) else text.isNotBlank()
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Vault.Surface,
        titleContentColor = Vault.Heading,
        title = {
            Text(
                when (edit.field) {
                    VodField.Title -> "Change title"
                    VodField.FileName -> "Rename VOD"
                    VodField.Description -> "Change description"
                },
                fontSize = 18.sp,
            )
        },
        text = {
            Column {
                when (edit.field) {
                    VodField.Title -> AdminField(text, { text = it }, "Title")
                    VodField.FileName -> {
                        AdminField(text, { text = it }, "File name without extension")
                        Muted("The extension stays. Not allowed: / \\ : * ? \" < > |")
                    }
                    VodField.Description -> {
                        AdminField(text, { text = it.take(MAX_DESCRIPTION) }, "New description")
                        Muted("Replaces the current description of ${edit.vod.title.ifBlank { edit.vod.name }}.")
                    }
                }
                if (error != null) Text(error, color = Vault.Error, fontSize = 13.sp)
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(text.trim()) }, enabled = valid) {
                Text(if (rename) "Rename" else "Save", color = if (valid) Vault.AccentBright else Vault.TextMuted)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Vault.Text2) } },
    )
}

/** The server silently cuts longer descriptions. */
private const val MAX_DESCRIPTION = 4000

// ---- Users -------------------------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
private fun LazyGridScope.userSection(
    state: AdminUiState,
    model: AdminViewModel,
    onCreate: () -> Unit,
    onPassword: (username: String) -> Unit,
    ask: (Confirmation) -> Unit,
) {
    val idle = state.busyAction == null
    wide("user-create") { PlainButton("Create user", idle, onCreate) }
    val pending = pendingUsers(state.users)
    if (state.users.isEmpty()) wide("no-users") { Muted("No users loaded.") }
    items(pending + (state.users - pending.toSet()), key = { "user-${it.username}" }) { u ->
        AdminCard(u.username) {
            Muted(userDetails(u))
            if (u.isSystemAdmin) return@AdminCard
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    u.active -> DangerButton("Block access", idle) {
                        ask(Confirmation("Block access?", "${u.username} will then no longer be able to sign in. The account remains.", "Block") { model.setUserActive(u, false) })
                    }
                    u.neverSeen -> {
                        PlainButton("Unblock", idle) {
                            ask(Confirmation("Approve account?", "${u.username} will then be able to sign in.", "Unblock") { model.approveUser(u.username) })
                        }
                        DangerButton("Reject", idle) {
                            ask(Confirmation("Reject ${u.username}'s account?", "An existing account may be removed.", "Reject") { model.denyUser(u.username) })
                        }
                    }
                    else -> PlainButton("Re-enable", idle) {
                        ask(Confirmation("Re-enable?", "${u.username} will then be able to sign in again.", "Unblock") { model.setUserActive(u, true) })
                    }
                }
                UserTools(u, state.groups, idle, model, onPassword = { onPassword(u.username) }, ask)
            }
        }
    }
}

// ---- Security -----------------------------------------------------------------------------------------

private fun LazyGridScope.securitySection(o: AdminOverview, state: AdminUiState, model: AdminViewModel, ask: (Confirmation) -> Unit) {
    val idle = state.busyAction == null
    item(key = "bans") {
        var ip by rememberSaveable { mutableStateOf("") }
        AdminCard("Banned IP addresses") {
            AdminField(ip, { ip = it }, "IP address", KeyboardType.Ascii)
            DangerButton("Block", idle && ip.isNotBlank()) {
                val target = ip.trim()
                ask(Confirmation("Ban IP?", "$target will be banned from the entire site.", "Block") { model.banIp(target) { ip = "" } })
            }
            if (o.bans.isEmpty()) Muted("No bans.")
            o.bans.forEach { banned ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(banned, color = Vault.Text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    PlainButton("Unban", idle) {
                        ask(Confirmation("Lift ban?", "$banned will then be able to access the site again.", "Unban") { model.unbanIp(banned) })
                    }
                }
            }
        }
    }
    item(key = "logins") {
        AdminCard("Recent sign-ins") {
            if (o.loginLogs.isEmpty()) Muted("No entries.")
            o.loginLogs.take(MAX_LOGINS).forEach { l ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(l.username.ifBlank { "(no name)" }, color = Vault.Text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Muted("${l.ip} · ${dateTimeText(l.ts)}")
                    }
                    Text(if (l.success) "successful" else "rejected", color = if (l.success) Vault.Online else Vault.Error, fontSize = 13.sp)
                }
            }
        }
    }
}

// ---- Components ---------------------------------------------------------------------------------------

private val CARD = RoundedCornerShape(20.dp)

@Composable
internal fun AdminCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(CARD).background(Vault.Surface).border(1.dp, Vault.Border, CARD).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, color = Vault.Heading, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        content()
    }
}

@Composable
internal fun Strong(text: String) =
    Text(text, color = Vault.Heading, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)

@Composable
internal fun Muted(text: String, maxLines: Int = Int.MAX_VALUE) =
    Text(text, color = Vault.Text2, fontSize = 13.sp, lineHeight = 18.sp, maxLines = maxLines, overflow = TextOverflow.Ellipsis)

@Composable
private fun Loading() = Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
    CircularProgressIndicator(color = Vault.AccentBright)
}

@Composable
internal fun PlainButton(label: String, enabled: Boolean, onClick: () -> Unit) = ActionButton(label, enabled, Vault.Text, onClick)

@Composable
internal fun DangerButton(label: String, enabled: Boolean, onClick: () -> Unit) = ActionButton(label, enabled, Vault.Error, onClick)

@Composable
private fun ActionButton(label: String, enabled: Boolean, color: Color, onClick: () -> Unit) =
    OutlinedButton(onClick = onClick, enabled = enabled, contentPadding = PaddingValues(horizontal = 16.dp), modifier = Modifier.height(48.dp)) {
        Text(label, color = if (enabled) color else Vault.TextMuted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }

@Composable
internal fun AdminField(value: String, onChange: (String) -> Unit, label: String, keyboard: KeyboardType = KeyboardType.Text) =
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = keyboard != KeyboardType.Text,
        maxLines = if (keyboard == KeyboardType.Text) 4 else 1,
        visualTransformation = if (keyboard == KeyboardType.Password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Vault.Heading,
            unfocusedTextColor = Vault.Text,
            focusedBorderColor = Vault.Accent,
            unfocusedBorderColor = Vault.Border,
            focusedLabelColor = Vault.AccentBright,
            unfocusedLabelColor = Vault.Text2,
            cursorColor = Vault.AccentBright,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
