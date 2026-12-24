package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.blackwellcode.streamvault.admin.AdminViewModel
import io.github.blackwellcode.streamvault.admin.VodBrowser
import io.github.blackwellcode.streamvault.data.Vod
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

/** Image formats accepted by the banner and profile picture routes. */
internal val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif")

/**
 * Opens the Windows file dialog and returns the chosen file; null if cancelled or invalid extension.
 * [extensions] empty = all files. Runs modally on the UI thread like every Swing dialog.
 */
internal fun pickFile(
    title: String,
    extensions: Set<String> = emptySet(),
    onInvalidExtension: () -> Unit = {},
): File? {
    val dialog = FileDialog(null as Frame?, title, FileDialog.LOAD)
    if (extensions.isNotEmpty()) {
        dialog.file = extensions.joinToString(";") { "*.$it" }
        dialog.setFilenameFilter { _, name -> name.substringAfterLast('.', "").lowercase() in extensions }
    }
    dialog.isVisible = true
    val dir = dialog.directory ?: return null
    val name = dialog.file ?: return null
    val file = File(dir, name)
    if (!file.isFile) return null
    if (extensions.isNotEmpty() && file.extension.lowercase() !in extensions) {
        onInvalidExtension()
        return null
    }
    return file
}

/** Edit mode of a VOD row. */
private enum class VodEdit { Rename, Info }

/** VOD management of an archive (replaces the channel list in the “Channels” section while open). */
internal fun LazyListScope.vodSection(
    b: VodBrowser,
    idle: Boolean,
    vm: AdminViewModel,
    ask: (Confirmation) -> Unit,
) {
    item {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = vm::closeVods) { Text("Back to channels") }
            Text("VODs from ${b.archive}", style = MaterialTheme.typography.titleMedium, color = Vault.ChannelName,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (b.loading) CircularProgressIndicator(color = Vault.Accent, strokeWidth = 2.dp, modifier = Modifier.widthIn(max = 20.dp))
        }
    }
    b.error?.let { item { Text(it, color = Vault.Live) } }
    if (!b.loading && b.error == null && b.vods.isEmpty()) item { Muted("No VODs in this archive.") }
    items(b.vods, key = { it.name }) { v -> VodRow(v, idle && !b.loading, vm, ask) }
    if (b.totalPages > 1) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = { vm.vodPage(b.page - 1) }, enabled = !b.loading && b.page > 1) { Text("Back") }
                Text("Page ${b.page} of ${b.totalPages}", color = Vault.Text2)
                OutlinedButton(onClick = { vm.vodPage(b.page + 1) }, enabled = !b.loading && b.page < b.totalPages) { Text("Next") }
            }
        }
    }
}

private val VOD_ROW_ONE_LINE = 760.dp

@Composable
private fun VodText(v: Vod, textModifier: Modifier) {
    Column(textModifier) {
        Text(v.title.ifBlank { v.name }, color = Vault.Text, fontWeight = FontWeight.Medium,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Muted(
            listOfNotNull(
                v.name,
                v.recordedTs.takeIf { it > 0 }?.let(::formatRecordedTs),
                v.durationSec.takeIf { it > 0 }?.let(::formatDuration),
                v.sizeBytes?.let(::formatBytes),
            ).joinToString(" · "),
        )
    }
}

@Composable
private fun VodRow(v: Vod, idle: Boolean, vm: AdminViewModel, ask: (Confirmation) -> Unit) {
    var edit by remember(v.name) { mutableStateOf<VodEdit?>(null) }
    val buttons: @Composable () -> Unit = {
        OutlinedButton(onClick = { edit = if (edit == VodEdit.Info) null else VodEdit.Info }, enabled = idle) { Text("Title") }
        OutlinedButton(onClick = { edit = if (edit == VodEdit.Rename) null else VodEdit.Rename }, enabled = idle) { Text("Rename") }
        OutlinedButton(
            onClick = {
                ask(Confirmation("Remuxen?", "${v.name} will be repackaged (audio unchanged). This runs in the background.", "Remux") {
                    vm.remuxVod(v, reencodeAudio = false)
                })
            },
            enabled = idle,
        ) { Text("Remux") }
        DangerButton("Delete", idle) {
            ask(Confirmation("Delete VOD?", "${v.name} will be permanently deleted along with preview image and chat.", "Delete") {
                vm.deleteVod(v)
            })
        }
    }
    Card {
        // Narrow window: buttons below the title, otherwise hardly any room remains for the text.
        BoxWithConstraints {
            if (maxWidth < VOD_ROW_ONE_LINE) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    VodText(v, Modifier.fillMaxWidth())
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { buttons() }
                }
            } else {
                TableRow {
                    VodText(v, Modifier.weight(1f))
                    buttons()
                }
            }
        }
        when (edit) {
            VodEdit.Rename -> RenameForm(v, idle, onCancel = { edit = null }) { newName ->
                vm.renameVod(v, newName) { edit = null }
            }
            VodEdit.Info -> InfoForm(v, idle, onCancel = { edit = null }) { title, description ->
                vm.saveVodInfo(v, title, description) { edit = null }
            }
            null -> Unit
        }
    }
}

private val FORBIDDEN_NAME_CHARS = setOf('/', '\\', ':', '*', '?', '"', '<', '>', '|')

/** New file name without extension: not empty, no path separators or characters forbidden on Windows, not "." or "..". */
internal fun isValidVodBaseName(name: String): Boolean {
    val n = name.trim()
    return n.isNotEmpty() && n != "." && n != ".." && n.none { it in FORBIDDEN_NAME_CHARS || it.isISOControl() }
}

@Composable
private fun RenameForm(v: Vod, idle: Boolean, onCancel: () -> Unit, onSave: (String) -> Unit) {
    var name by remember(v.name) { mutableStateOf(v.name.substringBeforeLast('.')) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()) {
        Field("New file name (extension stays)", name, { name = it }, Modifier.widthIn(min = 420.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { onSave(name) }, enabled = idle && isValidVodBaseName(name) && name.trim() != v.name.substringBeforeLast('.')) {
                Text("Rename")
            }
            TextButton(onClick = onCancel) { Text("Cancel") }
        }
    }
}

@Composable
private fun InfoForm(v: Vod, idle: Boolean, onCancel: () -> Unit, onSave: (String, String?) -> Unit) {
    var title by remember(v.name) { mutableStateOf(v.title) }
    var description by remember(v.name) { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Field("Title", title, { title = it }, Modifier.widthIn(min = 420.dp))
            Field("Description (empty = unchanged)", description, { description = it }, Modifier.widthIn(min = 420.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // No empty title; save only if something changes.
            val changed = title.trim() != v.title.trim() || description.isNotBlank()
            Button(onClick = { onSave(title, description.ifBlank { null }) }, enabled = idle && title.isNotBlank() && changed) {
                Text("Save")
            }
            TextButton(onClick = onCancel) { Text("Cancel") }
        }
    }
}

/** Banner and profile picture of an archive (part of the archive card). */
@Composable
internal fun ArchiveMediaButtons(archive: String, idle: Boolean, vm: AdminViewModel, ask: (Confirmation) -> Unit) {
    if (vm.canManageVods) OutlinedButton(onClick = { vm.openVods(archive) }, enabled = idle) { Text("Manage VODs") }
    OutlinedButton(
        onClick = {
            pickFile("Choose banner for $archive", IMAGE_EXTENSIONS, onInvalidExtension = {
                vm.showActionError("Only jpg, png, webp, gif.")
            })?.let { vm.uploadBanner(archive, it) }
        },
        enabled = idle,
    ) { Text("Upload banner") }
    OutlinedButton(
        onClick = {
            ask(Confirmation("Reset banner?", "The custom banner of $archive will be removed.", "Reset") {
                vm.resetBanner(archive)
            })
        },
        enabled = idle,
    ) { Text("Reset banner") }
    OutlinedButton(
        onClick = {
            pickFile("Choose profile picture for $archive", IMAGE_EXTENSIONS, onInvalidExtension = {
                vm.showActionError("Only jpg, png, webp, gif.")
            })?.let { vm.uploadAvatar(archive, it) }
        },
        enabled = idle,
    ) { Text("Upload profile picture") }
}
