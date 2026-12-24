package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.blackwellcode.streamvault.player.EndView

/** Card at the end of a VOD. Kept flat: in portrait only about 100 dp remain above the control bar. */
@Composable
internal fun EndCard(view: EndView, onReplay: () -> Unit, onNext: () -> Unit, modifier: Modifier = Modifier) {
    val padding = PaddingValues(horizontal = 14.dp)
    Column(
        modifier = modifier.widthIn(max = 440.dp).clip(RoundedCornerShape(18.dp))
            .background(Vault.Surface.copy(alpha = 0.96f)).padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Video ended", color = Vault.Text, fontSize = 14.sp, lineHeight = 18.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onReplay, Modifier.weight(1f, fill = false).heightIn(min = 48.dp), contentPadding = padding) {
                Text("Watch again", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (view == EndView.ReplayAndNext) {
                OutlinedButton(onNext, Modifier.weight(1f, fill = false).heightIn(min = 48.dp), contentPadding = padding) {
                    Text("Next part", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
