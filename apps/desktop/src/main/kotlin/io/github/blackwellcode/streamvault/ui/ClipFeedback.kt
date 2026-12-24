package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import io.github.blackwellcode.streamvault.data.ClipJob
import io.github.blackwellcode.streamvault.platform.Log
import io.github.blackwellcode.streamvault.player.ClipController
import io.github.blackwellcode.streamvault.player.ClipUiState
import java.awt.Desktop
import java.io.File
import java.io.IOException

private const val SAVED_VISIBLE_MS = 10_000L
private const val FAILED_VISIBLE_MS = 6_000L

@Composable
internal fun ClipFeedback(
    controller: ClipController,
    mediaUrl: (String) -> String?,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
) {
    val state by controller.state.collectAsState()
    var trimJob by remember { mutableStateOf<ClipJob?>(null) }

    LaunchedEffect(state, trimJob, visible) {
        if (!visible || trimJob != null) return@LaunchedEffect
        when (state) {
            is ClipUiState.Saved -> { delay(SAVED_VISIBLE_MS); controller.dismiss() }
            is ClipUiState.Failed -> { delay(FAILED_VISIBLE_MS); controller.dismiss() }
            else -> Unit
        }
    }
    DisposableEffect(controller) { onDispose { controller.dismiss() } }
    if (!visible) return

    when (val current = state) {
        ClipUiState.Idle -> Unit
        is ClipUiState.Working -> ClipPill(modifier) {
            CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
            Spacer(Modifier.width(12.dp))
            PillText(current.message)
        }
        is ClipUiState.Failed -> ClipPill(modifier) { PillText(current.message) }
        is ClipUiState.Saved -> ClipPill(modifier) {
            PillText(if (current.trimmed) "Trimmed clip saved to folder" else "Clip saved to folder")
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = { openClipFolder(current.galleryUri) }) {
                Text("Open folder", color = Vault.AccentBright)
            }
            if (current.job.mediaUrl != null && current.job.clipFilename != null) {
                TextButton(onClick = { trimJob = current.job }) { Text("Trim", color = Vault.AccentBright) }
            }
        }
    }

    trimJob?.let { job ->
        val url = job.mediaUrl?.let(mediaUrl)
        if (url == null) {
            trimJob = null
        } else {
            ClipTrimDialog(
                mediaUrl = url,
                initialDurationSec = job.durationSec,
                onSave = { start, end -> trimJob = null; controller.trim(job, start, end) },
                onDismiss = { trimJob = null },
            )
        }
    }
}

@Composable
private fun ClipPill(modifier: Modifier, content: @Composable () -> Unit) {
    Row(
        modifier = modifier.navigationBarsPadding().padding(16.dp).widthIn(max = 560.dp)
            .clip(RoundedCornerShape(12.dp)).background(Color(0xE6151320))
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) { content() }
}

@Composable
private fun PillText(text: String) {
    Text(text, color = Color.White, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(vertical = 10.dp))
}

internal fun openClipFolder(path: String, open: (File) -> Unit = { Desktop.getDesktop().open(it) }) {
    try {
        val file = File(path)
        open(file.parentFile ?: file)
    } catch (e: IOException) {
        Log.e("ClipFeedback", "Could not open clip folder", e)
    } catch (e: IllegalArgumentException) {
        Log.e("ClipFeedback", "Clip folder no longer exists", e)
    } catch (e: UnsupportedOperationException) {
        Log.e("ClipFeedback", "Cannot open clip folder on this system", e)
    }
}
