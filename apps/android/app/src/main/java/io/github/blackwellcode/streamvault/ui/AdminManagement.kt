package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.blackwellcode.streamvault.admin.AdminGroup
import io.github.blackwellcode.streamvault.admin.AdminOverview
import io.github.blackwellcode.streamvault.admin.AdminUiState
import io.github.blackwellcode.streamvault.admin.AdminUser
import io.github.blackwellcode.streamvault.admin.AdminViewModel
import io.github.blackwellcode.streamvault.admin.ArchiveRow
import io.github.blackwellcode.streamvault.admin.ClipSettings
import io.github.blackwellcode.streamvault.admin.SourceRow

/** Clip limits of the server; it would silently adjust values outside of them. */
private val CLIP_PRE = 5..120
private val CLIP_POST = 0..30

/** Clip settings from the input fields; null if a number is missing or the server would change it. */
internal fun clipSettingsFrom(old: ClipSettings, pre: String, post: String, quality: String, audio: Boolean): ClipSettings? {
    val before = pre.toIntOrNull()?.takeIf { it in CLIP_PRE } ?: return null
    val after = post.toIntOrNull()?.takeIf { it in CLIP_POST } ?: return null
    return old.copy(prerollSec = before, postrollSec = after, quality = quality, includeAudio = audio)
}

// ---- Channels -----------------------------------------------------------------------------------------

internal fun LazyGridScope.channelsSection(
    o: AdminOverview,
    state: AdminUiState,
    model: AdminViewModel,
    pickImage: (archive: String, banner: Boolean) -> Unit,
    ask: (Confirmation) -> Unit,
) {
    val idle = state.busyAction == null
    item(key = "channel-add") { AddChannelCard(idle, model, ask) }
    item(key = "channel-service") {
        AdminCard("Recording service") {
            Muted("Only needed when recordings are stuck.")
            DangerButton("Restart", idle) {
                ask(Confirmation("Restart recording service?", restartText(o.archives), "Restart", model::restartRecorder))
            }
        }
    }
    if ("channels" in o.failed) {
        wide("channels-failed") { Muted("The server could not read the channels right now.") }
    } else if (o.archives.isEmpty()) {
        wide("channels-empty") { Muted("No channels added.") }
    }
    items(o.archives, key = { "channel-${it.archive}" }) { a -> ArchiveCard(a, idle, model, pickImage, ask) }
}

@Composable
private fun AddChannelCard(idle: Boolean, model: AdminViewModel, ask: (Confirmation) -> Unit) {
    var channel by rememberSaveable { mutableStateOf("") }
    var archive by rememberSaveable { mutableStateOf("") }
    var record by rememberSaveable { mutableStateOf(true) }
    AdminCard("Add channel") {
        AdminField(channel, { channel = it }, "Channel or URL", KeyboardType.Uri)
        AdminField(archive, { archive = it }, "Archive (optional)", KeyboardType.Ascii)
        AdminSwitch("Record (off = live only)", record, true) { record = it }
        PlainButton("Add", idle && channel.isNotBlank()) {
            val name = channel.trim()
            val text = if (record) {
                "$name will be added and recorded from the next stream on. This needs storage space on the server."
            } else {
                "$name will be added for live only. If the channel already exists, it will no longer be recorded."
            }
            ask(Confirmation("Add channel?", text, "Add") {
                model.addChannel(name, archive, record) {
                    channel = ""
                    archive = ""
                }
            })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArchiveCard(
    a: ArchiveRow,
    idle: Boolean,
    model: AdminViewModel,
    pickImage: (archive: String, banner: Boolean) -> Unit,
    ask: (Confirmation) -> Unit,
) = AdminCard(a.archive) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PlainButton("Visible to members", idle) {
            ask(Confirmation("Visible to members?", "All members will then see ${a.archive} including its VODs.", "Show") { model.setVisibility(a.archive, adminOnly = false) })
        }
        PlainButton("Admins only", idle) {
            ask(Confirmation("Admins only?", "${a.archive} will be hidden from members.", "Hide") { model.setVisibility(a.archive, adminOnly = true) })
        }
        PlainButton("Upload banner", idle) { pickImage(a.archive, true) }
        PlainButton("Upload profile picture", idle) { pickImage(a.archive, false) }
        DangerButton("Reset banner", idle) {
            ask(Confirmation("Reset banner?", "The custom banner of ${a.archive} will be removed.", "Reset") { model.resetBanner(a.archive) })
        }
    }
    a.sources.forEach { s -> SourceBlock(a.archive, s, idle, model, ask) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourceBlock(archive: String, s: SourceRow, idle: Boolean, model: AdminViewModel, ask: (Confirmation) -> Unit) = Column {
    Strong(s.name)
    Muted(listOfNotNull(s.platform, "recording".takeIf { s.recording }, "live".takeIf { s.live }).filter(String::isNotBlank).joinToString(" · "))
    AdminSwitch("Recording", s.record, idle) { on ->
        ask(
            if (on) {
                Confirmation("Turn on recording?", "${s.name} will then be recorded on every stream. This needs storage space on the server.", "Turn on") { model.setSourceRecord(s.name, true) }
            } else {
                Confirmation("Turn off recording?", "${s.name} will then no longer be recorded.", "Turn off") { model.setSourceRecord(s.name, false) }
            },
        )
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (s.live) {
            DangerButton("Stop live stream", idle) {
                ask(Confirmation("Stop live stream?", "The live stream of ${s.name} will end for all viewers.", "Stop") { model.liveStop(s.name) })
            }
        } else {
            PlainButton("Start live stream", idle) {
                ask(Confirmation("Start live stream?", "The server fetches the live stream of ${s.name} for the viewers. This puts load on the server and its connection.", "Start") { model.liveStart(s.name) })
            }
        }
        DangerButton("Remove", idle) {
            ask(Confirmation("Remove source?", "${s.name} will be removed from $archive and no longer recorded. Existing VODs will stay.", "Remove") { model.removeSource(s.name) })
        }
    }
}

// ---- Users --------------------------------------------------------------------------------------------

/** Group, password and deletion of an account; approving and blocking are in `userSection`. */
@Composable
internal fun UserTools(u: AdminUser, groups: List<AdminGroup>, idle: Boolean, model: AdminViewModel, onPassword: () -> Unit, ask: (Confirmation) -> Unit) {
    val group = groups.firstOrNull { it.id == u.groupId }?.name ?: u.groupName.ifBlank { "none" }
    // No choice “without group”: the server ignores it and still reports success.
    if (groups.isNotEmpty()) {
        ChoiceButton("Group: $group", groups.filter { it.id != u.groupId }.map { it.name to it }, idle) { g ->
            ask(Confirmation("Change group?", "${u.username} moves from “$group” to “${g.name}” and gets its permissions.", "Change") { model.setUserGroup(u.username, g.id) })
        }
    }
    PlainButton("Set password", idle, onPassword)
    DangerButton("Delete", idle) {
        ask(Confirmation("Delete user?", "${u.username} will be permanently deleted along with all settings.", "Delete") { model.deleteUser(u.username) })
    }
}

/** Button with a list of choices. */
@Composable
private fun <T> ChoiceButton(label: String, choices: List<Pair<String, T>>, enabled: Boolean, onChoose: (T) -> Unit) = Box {
    var open by remember { mutableStateOf(false) }
    PlainButton(label, enabled && choices.isNotEmpty()) { open = true }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = Vault.SurfaceElevated) {
        choices.forEach { (text, value) ->
            DropdownMenuItem(text = { Text(text, color = Vault.Text) }, onClick = {
                open = false
                onChoose(value)
            })
        }
    }
}

/** Stays open until the server has created the account; [error] is its last refusal. */
@Composable
internal fun CreateUserDialog(
    groups: List<AdminGroup>,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onCreate: (username: String, password: String, email: String, groupId: Long?) -> Unit,
) {
    var username by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var groupId by rememberSaveable { mutableStateOf<Long?>(null) }
    // Deliberately not rememberSaveable: the password must never reach the disk.
    var password by remember { mutableStateOf("") }
    FormDialog(
        title = "Create user",
        confirmLabel = "Create",
        enabled = !busy && username.isNotBlank() && isValidNewPassword(password),
        error = error,
        onDismiss = onDismiss,
        onConfirm = { onCreate(username, password, email, groupId) },
    ) {
        AdminField(username, { username = it }, "Username", KeyboardType.Ascii)
        AdminField(password, { password = it }, "Password", KeyboardType.Password)
        Muted("At least $MIN_PASSWORD characters.")
        AdminField(email, { email = it }, "Email (optional)", KeyboardType.Email)
        if (groups.isNotEmpty()) {
            val choices = listOf<Pair<String, Long?>>(STANDARD_GROUP to null) + groups.map { it.name to it.id }
            ChoiceButton("Group: ${groups.firstOrNull { it.id == groupId }?.name ?: STANDARD_GROUP}", choices, !busy) { groupId = it }
        }
    }
}

private const val STANDARD_GROUP = "Default group"

@Composable
internal fun PasswordDialog(username: String, busy: Boolean, error: String?, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var password by remember { mutableStateOf("") }
    FormDialog(
        title = "Set password for $username?",
        confirmLabel = "Set",
        enabled = !busy && isValidNewPassword(password),
        error = error,
        onDismiss = onDismiss,
        onConfirm = { onSave(password) },
    ) {
        Muted("The current password of $username will then no longer work. At least $MIN_PASSWORD characters.")
        AdminField(password, { password = it }, "New password", KeyboardType.Password)
    }
}

@Composable
private fun FormDialog(
    title: String,
    confirmLabel: String,
    enabled: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) = AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = Vault.Surface,
    titleContentColor = Vault.Heading,
    title = { Text(title, fontSize = 18.sp) },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            content()
            if (error != null) Text(error, color = Vault.Error, fontSize = 13.sp)
        }
    },
    confirmButton = {
        TextButton(onClick = onConfirm, enabled = enabled) { Text(confirmLabel, color = if (enabled) Vault.AccentBright else Vault.TextMuted) }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Vault.Text2) } },
)

// ---- Clips --------------------------------------------------------------------------------------------

internal fun LazyGridScope.clipSection(o: AdminOverview, state: AdminUiState, model: AdminViewModel) {
    item(key = "clip-settings") {
        // A failed section delivers default values; saving would overwrite the real ones.
        if ("clip_settings" in o.failed) {
            AdminCard("Clip settings") { Muted("Could not be loaded; editing is locked. Please reload.") }
        } else {
            ClipCard(o.clipSettings, state.busyAction == null, model)
        }
    }
}

@Composable
private fun ClipCard(clip: ClipSettings, idle: Boolean, model: AdminViewModel) {
    // New values from the server replace the input, a mere reload does not.
    val key = clip.toString()
    var pre by rememberSaveable(key) { mutableStateOf(clip.prerollSec.toString()) }
    var post by rememberSaveable(key) { mutableStateOf(clip.postrollSec.toString()) }
    var quality by rememberSaveable(key) { mutableStateOf(clip.quality) }
    var audio by rememberSaveable(key) { mutableStateOf(clip.includeAudio) }
    val edited = clipSettingsFrom(clip, pre, post, quality, audio)
    AdminCard("Clip settings") {
        AdminField(pre, { v -> pre = v.filter(Char::isDigit).take(4) }, "Seconds before (${CLIP_PRE.first} to ${CLIP_PRE.last})", KeyboardType.Number)
        AdminField(post, { v -> post = v.filter(Char::isDigit).take(4) }, "Seconds after (${CLIP_POST.first} to ${CLIP_POST.last})", KeyboardType.Number)
        Column(Modifier.selectableGroup()) {
            QualityRow("Fast", quality == "fast") { quality = "fast" }
            QualityRow("High quality", quality == "high") { quality = "high" }
        }
        AdminSwitch("Include audio", audio, true) { audio = it }
        PlainButton("Save", idle && edited != null && edited != clip) { edited?.let(model::saveClipSettings) }
    }
}

@Composable
private fun QualityRow(label: String, selected: Boolean, onSelect: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected, role = Role.RadioButton, onClick = onSelect),
    verticalAlignment = Alignment.CenterVertically,
) {
    RadioButton(selected, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = Vault.AccentBright, unselectedColor = Vault.Text2))
    Text(label, color = Vault.Text, fontSize = 14.sp, modifier = Modifier.padding(start = 12.dp))
}

// ---- Backups ------------------------------------------------------------------------------------------

internal fun LazyGridScope.backupSection(o: AdminOverview, state: AdminUiState, model: AdminViewModel, ask: (Confirmation) -> Unit) {
    val idle = state.busyAction == null
    wide("backup-create") {
        PlainButton("Create backup now", idle) {
            ask(Confirmation("Create backup?", "The server creates a new system backup. This puts load on it and takes up to two minutes.", "Create", model::createBackup))
        }
    }
    if ("backups" in o.failed) {
        wide("backups-failed") { Muted("The server could not read the backups right now.") }
    } else if (o.backups.isEmpty()) {
        wide("backups-empty") { Muted("No backups available.") }
    }
    items(o.backups, key = { "backup-${it.filename}" }) { b ->
        AdminCard(b.filename) {
            Muted(listOf(b.dateStr, b.sizeStr, if (b.onDisk) "" else "File missing").filter(String::isNotBlank).joinToString(" · "))
            DangerButton("Delete", idle) {
                ask(Confirmation("Delete backup?", "${b.filename} will be permanently deleted.", "Delete") { model.deleteBackup(b.filename) })
            }
        }
    }
}

/** Switch whose whole row can be tapped. */
@Composable
private fun AdminSwitch(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(label, color = if (enabled) Vault.Text else Vault.TextMuted, fontSize = 14.sp, modifier = Modifier.weight(1f).padding(end = 12.dp))
    Switch(
        checked = checked,
        onCheckedChange = null,
        enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedThumbColor = Vault.Heading,
            checkedTrackColor = Vault.Accent,
            uncheckedThumbColor = Vault.Text2,
            uncheckedTrackColor = Vault.SurfaceElevated,
            uncheckedBorderColor = Vault.Border,
        ),
    )
}
