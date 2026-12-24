package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.desktop.chat.ChatFilter
import io.github.blackwellcode.streamvault.desktop.chat.ChatFilterPrefs
import io.github.blackwellcode.streamvault.desktop.live.LiveAlertPrefs
import io.github.blackwellcode.streamvault.platform.AppDirs
import io.github.blackwellcode.streamvault.platform.Log
import io.github.blackwellcode.streamvault.platform.resolveLogDirectory
import io.github.blackwellcode.streamvault.player.PlaybackSpeed
import io.github.blackwellcode.streamvault.player.PlayerViewModel
import java.awt.Desktop
import java.io.File
import java.io.IOException

/** Autostart toggle; null when Windows autostart is not available here. */
class AutostartControl(val enabled: Boolean, val onChange: (Boolean) -> Unit)

/** Settings page: appearance, playback, system, storage locations, account. */
@Composable
fun SettingsScreen(
    playerVm: PlayerViewModel,
    theme: AppTheme,
    onPickTheme: () -> Unit,
    autostart: AutostartControl?,
    liveAlerts: LiveAlertPrefs,
    chatFilter: ChatFilterPrefs,
    channels: List<Channel>,
    appVersion: String,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier,
    favorites: FavoriteControls? = null,
    admin: Boolean = false,
    initialTab: SettingsTab = SettingsTab.General,
    /** Set for admins: "Channels" is part of the admin area, so there is no separate tab here. */
    onOpenChannels: (() -> Unit)? = null,
    channelList: ChannelListPrefs = ChannelListPrefs(),
) {
    var tab by remember { mutableStateOf(initialTab) }
    val playerState by playerVm.state.collectAsState()
    val prefs = playerVm.prefs
    var chatVisible by remember { mutableStateOf(prefs.chatVisible()) }
    var seekStep by remember { mutableIntStateOf(prefs.seekStepSec()) }
    val alertSettings by liveAlerts.state.collectAsState()
    val filter by chatFilter.state.collectAsState()
    val columns = if (rememberWindowWidthDp() >= 1100) 2 else 1
    // Keep inputs raw so commas and spaces do not disappear while typing; cleaned values are saved.
    var highlightRaw by remember { mutableStateOf(filter.highlightWords.joinToString(", ")) }
    var hiddenRaw by remember { mutableStateOf(filter.hiddenUsers.sorted().joinToString(", ")) }

    // Users can also be hidden in chat while this page is open (mini-player).
    LaunchedEffect(filter.hiddenUsers) {
        if (ChatFilter.parseList(hiddenRaw).toSet() != filter.hiddenUsers) hiddenRaw = filter.hiddenUsers.sorted().joinToString(", ")
    }

    val lookCard: @Composable () -> Unit = {
        SettingsCard("Appearance") {
            SettingRow("Look", theme.label) { OutlinedButton(onClick = onPickTheme) { Text("Choose look") } }
        }
    }
    val playbackCard: @Composable () -> Unit = {
        SettingsCard("Playback") {
            SwitchRow("Play the next part automatically", null, playerState.autoNextEnabled, onChange = playerVm::setAutoNextEnabled)
            SwitchRow("Show chat next to the video", "Applies the next time you open a VOD.", chatVisible) {
                chatVisible = it
                prefs.setChatVisible(it)
            }
            Text("Speed", color = Vault.Text2)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PlaybackSpeed.entries.forEach { s ->
                    FilterChip(selected = playerState.speed == s, onClick = { playerVm.setSpeed(s) }, label = { Text(s.label) })
                }
            }
            Text("Seek step of the arrow keys", color = Vault.Text2)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(10, 15, 30).forEach { sec ->
                    FilterChip(
                        selected = seekStep == sec,
                        onClick = {
                            seekStep = sec
                            prefs.setSeekStepSec(sec)
                        },
                        label = { Text("$sec s") },
                    )
                }
            }
        }
    }
    val chatCard: @Composable () -> Unit = {
        SettingsCard("Chat") {
            OutlinedTextField(
                value = highlightRaw,
                onValueChange = {
                    highlightRaw = it
                    chatFilter.setHighlightWords(it)
                },
                label = { Text("Highlight (words, separated by commas)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = hiddenRaw,
                onValueChange = {
                    hiddenRaw = it
                    chatFilter.setHiddenUsers(it)
                },
                label = { Text("Hide (user names, separated by commas)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            SwitchRow(
                "Hide known bots", "Nightbot, StreamElements, Streamlabs, Moobot, Fossabot …",
                filter.hideBots, onChange = chatFilter::setHideBots,
            )
            Text("Applies to chat replay and live chat. Subscription, raid and other system lines stay visible.", color = Vault.TextMuted, style = MaterialTheme.typography.bodySmall)
        }
    }
    val alertsCard: @Composable () -> Unit = {
        SettingsCard("Live alerts") {
            SwitchRow("Windows notification when a channel goes live", "Can also be toggled in the tray menu.", alertSettings.enabled) {
                liveAlerts.enabled = it
            }
            if (autostart?.enabled == false) {
                SettingRow("Autostart is off", "After a PC restart, notifications only arrive once the app is running.") {
                    OutlinedButton(onClick = { autostart.onChange(true) }) { Text("Turn on") }
                }
            }
            SettingRow(
                "Which channels alert",
                if (favorites != null) "Can be set for each channel; PC and phone share the choice." else "Can be set for each channel.",
            ) {
                OutlinedButton(onClick = { onOpenChannels?.invoke() ?: run { tab = SettingsTab.Channels } }) { Text("Channel settings") }
            }
        }
    }
    val systemCard: @Composable () -> Unit = {
        SettingsCard("System") {
            if (autostart != null) {
                SwitchRow("Start with Windows", "Starts silently in the notification area (tray).", autostart.enabled, onChange = autostart.onChange)
            } else {
                Text("Autostart is not available here.", color = Vault.TextMuted)
            }
            SettingRow("Close window", "The app stays in the tray; quit via the tray menu.") {}
        }
    }
    val storageCard: @Composable () -> Unit = {
        SettingsCard("Storage") {
            SettingRow("Clips", AppDirs.DEFAULT_CLIP_DIR.path) {
                OutlinedButton(onClick = { openFolder(AppDirs.DEFAULT_CLIP_DIR) }) { Text("Open") }
            }
            SettingRow("App data", AppDirs.dataDir.path) {
                OutlinedButton(onClick = { openFolder(AppDirs.dataDir) }) { Text("Open") }
            }
            SettingRow("Log", resolveLogDirectory().path) {
                OutlinedButton(onClick = { openFolder(resolveLogDirectory()) }) { Text("Open") }
            }
        }
    }
    val accountCard: @Composable () -> Unit = {
        SettingsCard("Account and app") {
            SettingRow("Version", appVersion) {}
            SettingRow("Sign out", "Deletes the saved sign-in on this PC.") {
                OutlinedButton(onClick = onLogout) { Text("Sign out", color = Vault.Live) }
            }
        }
    }

    val scroll = rememberScrollState()
    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = PagePadding).padding(bottom = 32.dp)) {
            PageHeader("Settings")
            if (onOpenChannels != null) {
                Spacer(Modifier.height(12.dp))
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp, bottom = 14.dp)) {
                    SettingsTab.entries.forEach { t ->
                        FilterChip(
                            selected = tab == t,
                            onClick = { tab = t },
                            label = { Text(t.label) },
                            modifier = Modifier.semantics { role = Role.Tab },
                        )
                    }
                }
            }
            when (tab) {
                SettingsTab.General -> {
                    // Two independent columns: a short card leaves no gap next to a long one.
                    val left = listOf(lookCard, playbackCard, chatCard)
                    val right = listOf(alertsCard, systemCard, storageCard, accountCard)
                    val lanes = if (columns == 2) listOf(left, right) else listOf(left + right)
                    Row(Modifier.widthIn(max = 1400.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        lanes.forEach { cards ->
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                cards.forEach { it() }
                            }
                        }
                    }
                }
                // Full width: several switches side by side for each channel.
                SettingsTab.Channels -> SettingsCard("Channels", wide = true) {
                    ChannelSettingsList(channels, favorites, liveAlerts, admin, listPrefs = channelList)
                }
            }
        }
        VerticalScrollbarFor(scroll, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

/** Subpages of the settings. */
enum class SettingsTab(val label: String) { General("General"), Channels("Channels") }

@Composable
private fun SettingsCard(title: String, wide: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .widthIn(max = if (wide) 1400.dp else 880.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Vault.SurfaceElevated)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = Vault.Text, fontWeight = FontWeight.SemiBold)
        content()
    }
}

/** Toggle row: clicking anywhere in the row toggles it, screen readers read text and state together. */
@Composable
private fun SwitchRow(label: String, detail: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    SettingRow(
        label, detail,
        Modifier.toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
    ) { Switch(checked = checked, enabled = enabled, onCheckedChange = null) }
}

@Composable
private fun SettingRow(label: String, detail: String?, modifier: Modifier = Modifier, trailing: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().then(modifier)) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(label, color = Vault.Text)
            if (detail != null) Text(detail, color = Vault.TextMuted, style = MaterialTheme.typography.bodySmall)
        }
        trailing()
    }
}

/** Opens a folder in Explorer; creates it if needed. */
internal fun openFolder(dir: File) {
    try {
        if (!dir.isDirectory && !dir.mkdirs()) {
            Log.e(TAG, "Folder is missing and cannot be created: ${dir.path}")
            return
        }
        Desktop.getDesktop().open(dir)
    } catch (e: IOException) {
        Log.e(TAG, "Folder could not be opened: ${dir.path}", e)
    } catch (e: UnsupportedOperationException) {
        Log.e(TAG, "Opening Explorer is not supported", e)
    }
}

private const val TAG = "Settings"
