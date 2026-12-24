package io.github.blackwellcode.streamvault.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.datasource.okhttp.OkHttpDataSource
import kotlinx.coroutines.delay
import io.github.blackwellcode.streamvault.StreamVaultApp
import io.github.blackwellcode.streamvault.data.ClipJob
import io.github.blackwellcode.streamvault.player.ClipUiState

/** How long success and error messages stay visible. */
private const val SAVED_VISIBLE_MS = 10_000L
private const val FAILED_VISIBLE_MS = 6_000L

/**
 * Feedback for the clip workflow at the bottom of the player: “Creating clip…”, then
 * “Clip saved to gallery” with Share and Trim, or the error message.
 */
@Composable
internal fun ClipFeedback(modifier: Modifier = Modifier, visible: Boolean = true) {
    val context = LocalContext.current
    val app = context.applicationContext as StreamVaultApp
    val controller = app.clips
    val state by controller.state.collectAsState()
    var trimJob by remember { mutableStateOf<ClipJob?>(null) }

    // trimJob as key: after “Cancel” in the trim dialog, the display timer restarts.
    LaunchedEffect(state, trimJob) {
        if (trimJob != null) return@LaunchedEffect
        when (state) {
            is ClipUiState.Saved -> { delay(SAVED_VISIBLE_MS); controller.dismiss() }
            is ClipUiState.Failed -> { delay(FAILED_VISIBLE_MS); controller.dismiss() }
            else -> Unit
        }
    }

    // Leaving the player: do not show finished messages again in the next player.
    // Picture-in-picture and lock only hide them (visible = false); the message is kept.
    DisposableEffect(controller) { onDispose { controller.dismiss() } }
    if (!visible) return

    when (val s = state) {
        ClipUiState.Idle -> Unit
        is ClipUiState.Working -> ClipPill(modifier) {
            CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
            Spacer(Modifier.width(12.dp))
            PillText(s.message)
        }
        is ClipUiState.Failed -> ClipPill(modifier) { PillText(s.message) }
        is ClipUiState.Saved -> ClipPill(modifier) {
            // Lower priority than the buttons: on narrow displays the text wraps instead of squeezing them.
            PillText(
                if (s.trimmed) "Trimmed clip saved to gallery" else "Clip saved to gallery",
                Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = { shareClip(context, s.galleryUri) }) { Text("Share", color = Vault.AccentBright) }
            if (s.job.mediaUrl != null && s.job.clipFilename != null) {
                TextButton(onClick = { trimJob = s.job }) { Text("Trim", color = Vault.AccentBright) }
            }
        }
    }

    val job = trimJob
    if (job != null) {
        val url = job.mediaUrl?.let { app.client.clipMediaUrl(it) }
        if (url == null) {
            trimJob = null
        } else {
            val factory = remember(app) { OkHttpDataSource.Factory(app.client.media) }
            ClipTrimDialog(
                mediaUrl = url.toString(),
                dataSourceFactory = factory,
                initialDurationSec = job.durationSec,
                onSave = { start, end ->
                    trimJob = null
                    controller.trim(job, start, end)
                },
                onDismiss = { trimJob = null },
            )
        }
    }
}

@Composable
private fun ClipPill(modifier: Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = modifier
            .navigationBarsPadding()
            .padding(16.dp)
            .widthIn(max = 560.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xE6151320))
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) { content() }
}

@Composable
private fun PillText(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        color = Color.White,
        fontSize = 14.sp,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.padding(vertical = 10.dp),
    )
}

/** Android share sheet for the gallery entry (content URI, read permission for the target app). */
internal fun shareClip(context: Context, galleryUri: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "video/mp4"
        putExtra(Intent.EXTRA_STREAM, Uri.parse(galleryUri))
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try {
        context.startActivity(Intent.createChooser(send, "Share clip").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        Log.e("ClipFeedback", "No share target found", e)
    }
}
