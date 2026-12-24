package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Side margin of all tabs: header and content start at the same edge everywhere. */
internal val PagePadding = 20.dp

/** Shared header of the tabs; the page sets the side margin ([PagePadding]). */
@Composable
fun PageHeader(
    title: String,
    subtitle: String? = null,
    onRefresh: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp, end = LocalWindowControlsInset.current),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Vault.Heading, fontSize = 24.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() })
            subtitle?.let { Text(it, color = Vault.Text2, fontSize = 13.sp) }
        }
        actions()
        onRefresh?.let { callback ->
            HoverHint("Refresh") {
                IconButton(onClick = callback) {
                    Icon(VaultIcons.Refresh, contentDescription = "Refresh", tint = Vault.AccentBright)
                }
            }
        }
    }
}

/** Empty tab: icon, short heading and one sentence on what you can do. */
@Composable
internal fun EmptyState(icon: ImageVector, title: String, text: String) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier.size(72.dp).clip(CircleShape).background(Vault.SurfaceElevated),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = Vault.Text2, modifier = Modifier.size(32.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text(title, color = Vault.Text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Text(text, color = Vault.Text2, fontSize = 13.sp, textAlign = TextAlign.Center)
    }
}
