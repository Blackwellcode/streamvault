package io.github.blackwellcode.streamvault.ui

import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable

/** Actions in a VOD card's context menu. */
enum class VodMenuAction(val label: String) {
    MarkWatched("Mark as watched"),
    MarkUnwatched("Mark as unwatched"),
    RemoveFromContinue("Remove from Continue watching"),
}

/** Menu items matching the watched status, progress, and location of the card. */
fun vodMenuActions(watched: Boolean, progress: Float?, inContinueRail: Boolean): List<VodMenuAction> =
    if (watched) {
        listOf(VodMenuAction.MarkUnwatched)
    } else {
        buildList {
            add(VodMenuAction.MarkWatched)
            if (inContinueRail) {
                add(VodMenuAction.RemoveFromContinue)
            } else if (progress != null) {
                add(VodMenuAction.MarkUnwatched)
            }
        }
    }

/** Context menu for a VOD card on long press. */
@Composable
fun VodMenu(
    expanded: Boolean,
    actions: List<VodMenuAction>,
    onAction: (VodMenuAction) -> Unit,
    onDismiss: () -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        containerColor = Vault.SurfaceElevated,
    ) {
        actions.forEach { action ->
            DropdownMenuItem(
                text = { Text(action.label, color = Vault.Text) },
                onClick = { onAction(action) },
            )
        }
    }
}
