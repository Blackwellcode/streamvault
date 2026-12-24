package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import io.github.blackwellcode.streamvault.chat.ChatIndex
import io.github.blackwellcode.streamvault.chat.ChatPeak
import io.github.blackwellcode.streamvault.chat.LocalChatFilter
import io.github.blackwellcode.streamvault.chat.chatPeaks

/** Chat density and clickable jump targets for notable replay moments; [compact] shows only the jump targets. */
@Composable
internal fun ChatHighlights(
    index: ChatIndex,
    durationSec: Double,
    compact: Boolean,
    onJump: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val filter = LocalChatFilter.current
    val bucketCount = if (durationSec < 3600.0) (durationSec / 30.0).toInt().coerceAtLeast(20) else 120
    val currentIndex by rememberUpdatedState(index)
    val result by produceState(HighlightData(FloatArray(0), emptyList()), durationSec, filter, bucketCount) {
        // The index grows chunk by chunk; restarting on each chunk would leave the graph empty until loading finishes.
        snapshotFlow { currentIndex }.collect { index ->
            value = withContext(Dispatchers.Default) {
                val density = index.density(durationSec, bucketCount) { !it.isNotice && !filter.hidesLine(it.user, it.text, it.isNotice) }
                HighlightData(density, chatPeaks(density, durationSec))
            }
            delay(INDEX_REFRESH_MS)
        }
    }
    Column(modifier.fillMaxWidth().background(Vault.Background).padding(horizontal = 12.dp, vertical = 6.dp)) {
        if (!compact) Text(
            "Chat highlights" + if (index.complete) "" else " · loading ${index.loadedChunks}/${index.totalChunks} chunks",
            color = Vault.Text2,
            fontSize = 12.sp,
        )
        if (!compact) Canvas(
            Modifier.fillMaxWidth().padding(bottom = 6.dp).height(32.dp).clearAndSetSemantics {},
        ) {
            if (result.density.isNotEmpty()) {
                val slot = size.width / result.density.size
                val peakIndices = result.peaks.map { (it.relSec / durationSec * result.density.size).roundToInt().coerceIn(0, result.density.lastIndex) }.toSet()
                result.density.forEachIndexed { i, amount ->
                    val barHeight = size.height * amount.coerceIn(0f, 1f)
                    drawRect(
                        color = if (i in peakIndices) Vault.AccentBright else Vault.Accent,
                        topLeft = Offset(i * slot, size.height - barHeight),
                        size = Size((slot * 0.72f).coerceAtLeast(1f), barHeight),
                    )
                }
            }
        }
        if (result.peaks.isEmpty() && index.complete && result.density.isNotEmpty()) {
            Text("No notable moments", color = Vault.TextMuted, fontSize = 12.sp)
        } else if (result.peaks.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                result.peaks.forEach { peak ->
                    val time = formatDuration(peak.relSec.toLong())
                    AssistChip(
                        onClick = { onJump(jumpPositionMs(peak.relSec)) },
                        label = { Text(time) },
                        modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Highlight at $time" },
                        colors = AssistChipDefaults.assistChipColors(
                            labelColor = Vault.Text,
                            containerColor = Vault.Surface,
                        ),
                    )
                }
            }
        }
    }
}

private class HighlightData(val density: FloatArray, val peaks: List<ChatPeak>)
