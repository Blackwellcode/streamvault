package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.blackwellcode.streamvault.player.AutoNextState

@Composable
fun AutoNextCard(
    state: AutoNextState,
    onPlayNow: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.widthIn(max = 440.dp).fillMaxWidth(0.82f).clip(RoundedCornerShape(18.dp))
            .background(Vault.Surface.copy(alpha = 0.96f)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Next part in ${state.remainingSec} s", color = Vault.Text)
        Text(state.target.title, color = Vault.Text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                Text("Cancel")
            }
            Button(onClick = onPlayNow, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                Text("Play now", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Maximum width 440 dp; next to the chat 8 dp remain free, and 16 dp at each edge. */
internal fun autoNextCardMaxWidth(maxWidth: Dp, chatWidth: Dp?): Dp {
    if (chatWidth == null) return 440.dp
    return (maxWidth - chatWidth - 8.dp - 16.dp - 16.dp).coerceIn(200.dp, 440.dp)
}

/** Width of the overlay chat: proportion of the area, limited to the setting. */
internal fun overlayChatWidth(maxWidth: Dp, width: ChatWidth = ChatWidth.Medium): Dp =
    (maxWidth * width.fraction).coerceIn(width.min, width.max)
