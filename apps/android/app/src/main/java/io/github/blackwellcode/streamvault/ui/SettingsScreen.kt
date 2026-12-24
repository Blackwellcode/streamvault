package io.github.blackwellcode.streamvault.ui

import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.blackwellcode.streamvault.StreamVaultApp
import io.github.blackwellcode.streamvault.live.LiveAlertCenter
import io.github.blackwellcode.streamvault.player.PlaybackSpeed

/** Playback settings of the player that also apply without an open video. */
data class PlaybackSettings(
    val autoNext: Boolean = true,
    val onAutoNext: (Boolean) -> Unit = {},
    val speed: PlaybackSpeed = PlaybackSpeed.Normal,
    val onSpeed: (PlaybackSpeed) -> Unit = {},
    val normalizeVolume: Boolean = false,
    val onNormalizeVolume: (Boolean) -> Unit = {},
)

/** Settings as cards like in the desktop app; two columns on wide screens. */
@Composable
internal fun SettingsScreen(
    playback: PlaybackSettings,
    alerts: LiveAlertCenter?,
    onTheme: () -> Unit,
    onManage: (() -> Unit)?,
    onAdmin: (() -> Unit)?,
    onLogout: () -> Unit,
) {
    val app = LocalContext.current.applicationContext as StreamVaultApp
    LazyVerticalStaggeredGrid(
        columns = StaggeredGridCells.Adaptive(340.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp + LocalNavInset.current),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalItemSpacing = 14.dp,
    ) {
        item(key = "head", span = StaggeredGridItemSpan.FullLine) {
            Text(
                "Settings",
                color = Vault.Heading,
                fontSize = 26.sp,
                fontWeight = FontWeight.Black,
                modifier = Modifier.statusBarsPadding().padding(start = 4.dp, top = 20.dp, bottom = 6.dp).semantics { heading() },
            )
        }
        item(key = "look") {
            SettingsCard("Appearance") { SettingsLink(VaultIcons.Palette, "Choose look", Vault.theme.label, onTheme) }
        }
        item(key = "playback") { SettingsCard("Playback") { PlaybackCard(playback) } }
        if (alerts != null) item(key = "alerts") { SettingsCard("Live alerts") { AlertsCard(alerts, app, onManage, admin = onAdmin != null) } }
        item(key = "chat") {
            SettingsCard("Chat") {
                ChatFilterSettings(app.chatFilter)
                SettingsNote("Applies to chat replay and live chat. Subscription, raid and other system lines stay visible.")
            }
        }
        if (onAdmin != null) {
            item(key = "admin") {
                SettingsCard("Administration") {
                    SettingsLink(VaultIcons.Shield, "Open administration", "Channels, users, clips, backups and server.", onAdmin)
                }
            }
        }
        item(key = "account") {
            val version = remember(app) { appVersion(app) }
            SettingsCard("Account and app") {
                SettingsNote("Server: ${app.client.baseUrl.toString().removeSuffix("/")}")
                if (version != null) SettingsNote("StreamVault $version")
                SettingsLink(VaultIcons.Logout, "Sign out", null, onLogout)
            }
        }
    }
}

@Composable
private fun ColumnScope.PlaybackCard(playback: PlaybackSettings) {
    val context = LocalContext.current
    val seekStore = remember(context) { SeekStepStore(context) }
    val chatStore = remember(context) { ChatModeStore(context) }
    var seekStep by remember { mutableStateOf(seekStore.get()) }
    SwitchLine("Play the next part automatically", "For recordings with several parts.", playback.autoNext, playback.onAutoNext)
    Spacer(Modifier.height(8.dp))
    SwitchLine("Normalize volume", "Quiet parts louder, loud parts quieter.", playback.normalizeVolume, playback.onNormalizeVolume)
    SheetChoice("Speed", PlaybackSpeed.entries, playback.speed, { it.label }, playback.onSpeed)
    SheetChoice("Seek distance", SeekStep.entries, seekStep, { it.label }) {
        seekStep = it
        seekStore.set(it)
    }
    ChatModeSlot.entries.forEach { slot ->
        var mode by remember { mutableStateOf(chatStore.get(slot)) }
        val title = if (slot == ChatModeSlot.Wide) "Chat over the video on wide screens" else "Chat over the video in landscape"
        SheetChoice(title, ChatMode.entries, mode, { if (it == ChatMode.Overlay) "On" else "Off" }) {
            mode = it
            chatStore.set(slot, it)
        }
    }
}

@Composable
private fun ColumnScope.AlertsCard(center: LiveAlertCenter, app: StreamVaultApp, onManage: (() -> Unit)?, admin: Boolean) {
    val settings by center.settings.collectAsState()
    var blocked by rememberSaveable { mutableStateOf(false) }
    SwitchLine("Alert when a channel goes live", "Also while the app is closed, then about every 15 minutes.", settings.enabled, center::setEnabled)
    SettingsLink(VaultIcons.Bell, "Show test alert", null) { blocked = !app.liveNotifier.showTest() }
    if (blocked) Text("Notifications are turned off for this app.", color = Vault.Error, fontSize = 13.sp)
    if (onManage != null) {
        SettingsLink(VaultIcons.Star, "Set up channels", if (admin) "Alerts and recording for each channel." else "Alerts for each channel.", onManage)
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Vault.Surface)
            .border(1.dp, Vault.Border, RoundedCornerShape(20.dp)).padding(16.dp),
    ) {
        Text(
            title,
            color = Vault.AccentBright,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 8.dp).semantics { heading() },
        )
        content()
    }
}

@Composable
private fun SettingsNote(text: String) {
    Text(text, color = Vault.Text2, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun SettingsLink(icon: ImageVector, title: String, text: String?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp).clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(icon, contentDescription = null, tint = Vault.Text2, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Vault.Heading, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            if (text != null) Text(text, color = Vault.Text2, fontSize = 13.sp, lineHeight = 18.sp)
        }
        Icon(VaultIcons.ChevronRight, contentDescription = null, tint = Vault.TextMuted, modifier = Modifier.size(18.dp))
    }
}

private fun appVersion(context: Context): String? = try {
    context.packageManager.getPackageInfo(context.packageName, 0).versionName
} catch (e: PackageManager.NameNotFoundException) {
    Log.e("Settings", "Own version cannot be read", e)
    null
}
