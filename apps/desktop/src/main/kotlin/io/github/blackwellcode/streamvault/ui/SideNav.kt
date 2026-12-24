package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun SideNav(
    activeHome: Boolean,
    activeTab: LibraryTab,
    showLabels: Boolean,
    onHome: () -> Unit,
    onLive: () -> Unit,
    /** null = the server does not offer the Twitch browser to this account. */
    onTwitch: (() -> Unit)?,
    onVods: (() -> Unit)?,
    onClips: (() -> Unit)?,
    onAdmin: (() -> Unit)?,
    onSettings: (() -> Unit)?,
    onTheme: () -> Unit,
) {
    val width = if (showLabels) 220.dp else 76.dp
    Column(
        Modifier.width(width).fillMaxHeight().background(Vault.Surface).padding(horizontal = 8.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SideNavItem(VaultIcons.Home, "Home", activeHome, showLabels, onHome)
        SideNavItem(VaultIcons.Live, "Live", activeTab == LibraryTab.Live, showLabels, onLive)
        onTwitch?.let { SideNavItem(VaultIcons.Twitch, "Twitch", activeTab == LibraryTab.Twitch, showLabels, it) }
        onVods?.let { SideNavItem(VaultIcons.HardDrive, "VODs", activeTab == LibraryTab.Vods, showLabels, it) }
        onClips?.let { SideNavItem(VaultIcons.Scissors, "Clips", activeTab == LibraryTab.Clips, showLabels, it) }
        // Management set off at the bottom, content at the top.
        Spacer(Modifier.weight(1f))
        onAdmin?.let { SideNavItem(VaultIcons.Shield, "Admin", activeTab == LibraryTab.Admin, showLabels, it) }
        SideNavItem(VaultIcons.Settings, if (onSettings == null) "Choose look" else "Settings",
            activeTab == LibraryTab.Settings, showLabels, onSettings ?: onTheme,
            if (onSettings == null) VaultIcons.Palette else VaultIcons.Settings)
    }
}

@Composable
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
private fun SideNavItem(icon: ImageVector, label: String, active: Boolean, showLabels: Boolean,
                        onClick: () -> Unit, image: ImageVector = icon) {
    val item: @Composable () -> Unit = {
    Row(
        Modifier.width(if (showLabels) 204.dp else 60.dp).clip(RoundedCornerShape(12.dp))
            .background(if (active) Vault.Accent.copy(alpha = 0.24f) else Color.Transparent)
            .springClick(role = Role.Tab, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label; selected = active }
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (showLabels) Arrangement.spacedBy(14.dp) else Arrangement.Center,
    ) {
        Icon(image, contentDescription = null, tint = if (active) Vault.AccentBright else Vault.Text2, modifier = Modifier.size(22.dp))
        if (showLabels) Text(label, color = if (active) Vault.AccentBright else Vault.Text2,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
    }
    }
    if (showLabels) item() else TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
    ) { item() }
}
