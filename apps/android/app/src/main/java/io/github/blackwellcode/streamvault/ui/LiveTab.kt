package io.github.blackwellcode.streamvault.ui

import android.animation.ValueAnimator
import android.util.Log
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import io.github.blackwellcode.streamvault.data.Channel

/**
 * Live tab: header with pulsing dot and count, below it a large stage card per channel
 * (Twitch preview image, avatar with spinning ring, game, viewers, title in the image).
 * The whole card opens the native live player; pulling down refreshes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveTab(
    channels: List<Channel>?,
    refreshing: Boolean,
    error: String?,
    onOpen: (Channel) -> Unit,
    onRefresh: () -> Unit,
    /** Opens the Twitch browser; null = unavailable for this account. */
    onBrowse: (() -> Unit)? = null,
    /** Opens channels and alerts. */
    onManage: (() -> Unit)? = null,
    /** Favorites that are live and not listed as live in [channels]. */
    favorites: List<Channel> = emptyList(),
) {
    // Duplicate names would produce duplicate list keys and crash.
    val liveChannels = remember(channels, favorites) { (channels.orEmpty().filter { it.live } + favorites).distinctBy { it.name } }
    val previewBucket by rememberPreviewBucket()
    val animationsEnabled = remember { ValueAnimator.areAnimatorsEnabled() }
    val (rotationState, pulseState) = if (liveChannels.isNotEmpty() && animationsEnabled && LocalAmbientMotion.current) {
        val transition = rememberInfiniteTransition(label = "live")
        val rot = transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(2_400, easing = LinearEasing), RepeatMode.Restart),
            label = "liveRingRotation",
        )
        val pls = transition.animateFloat(
            initialValue = 1f,
            targetValue = 0.25f,
            animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "livePulse",
        )
        rot to pls
    } else {
        null to null
    }
    InsetPullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(340.dp),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp + LocalNavInset.current),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            fullLine { LiveHeader(count = liveChannels.size.takeIf { channels != null }, pulse = { pulseState?.value ?: 1f }, onBrowse = onBrowse, onManage = onManage) }
            if (channels != null && error != null) fullLine { ReloadErrorCard(error, onRetry = onRefresh) }
            if (channels == null && error != null) {
                // Initial load failed: show an error with retry instead of an endless spinner.
                fullLine {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(error, color = Vault.Error, fontSize = 14.sp)
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = onRefresh) {
                            Text("Try again", color = Vault.AccentBright, fontSize = 13.sp)
                        }
                    }
                }
            } else if (channels == null) {
                // Channel list is still loading: show progress instead of the empty state.
                fullLine {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(color = Vault.AccentBright)
                    }
                }
            } else if (liveChannels.isEmpty()) {
                fullLine { EmptyLive() }
            } else {
                items(liveChannels, key = { "live-${it.name}" }) { channel ->
                    LiveStageCard(
                        channel = channel,
                        previewUrl = livePreviewUrl(channel, previewBucket),
                        ringRotation = { rotationState?.value ?: 0f },
                        pulse = { pulseState?.value ?: 1f },
                        onClick = { onOpen(channel) },
                    )
                }
            }
        }
    }
}

/**
 * Public Twitch preview image for the running stream (same image server as chat emotes and
 * badges). Only used when the server reports the channel is live on Twitch; [bucket] bypasses the
 * image cache so the thumbnail does not stay stale for hours.
 */
internal fun livePreviewUrl(channel: Channel, bucket: Long): String? {
    if (!channel.twitchLive) return null
    val login = (channel.twitchLogin ?: channel.name).trim().lowercase()
    if (login.isEmpty() || !login.all { it in 'a'..'z' || it in '0'..'9' || it == '_' }) return null
    return "https://static-cdn.jtvnw.net/previews-ttv/live_user_$login-640x360.jpg?b=$bucket"
}

@Composable
private fun LiveHeader(count: Int?, pulse: () -> Float, onBrowse: (() -> Unit)?, onManage: (() -> Unit)?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 4.dp, top = 16.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "Live",
            color = Vault.Heading,
            fontSize = 30.sp,
            fontWeight = FontWeight.Black,
            modifier = Modifier.semantics { heading() },
        )
        if (count != null && count > 0) {
            Spacer(Modifier.width(14.dp))
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Vault.Live.copy(alpha = 0.16f))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .graphicsLayer { alpha = pulse() }
                        .background(Vault.Live, CircleShape),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    if (count == 1) "1 channel is live" else "$count channels are live",
                    color = LiveSoft,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Spacer(Modifier.weight(1f))
        if (onManage != null) RoundButton(VaultIcons.Bell, "Channels and alerts", onManage)
        if (onBrowse != null) {
            Spacer(Modifier.width(8.dp))
            RoundButton(VaultIcons.Search, "Browse Twitch", onBrowse)
        }
    }
}

@Composable
private fun RoundButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(Vault.SurfaceElevated)
            .border(1.dp, Vault.Border, CircleShape)
            .springClick(onClickLabel = label, pressedScale = 0.9f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = Vault.Text2, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun EmptyLive() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(CircleShape)
                .background(Vault.SurfaceElevated),
            contentAlignment = Alignment.Center,
        ) {
            Icon(VaultIcons.Live, contentDescription = null, tint = Vault.Text2, modifier = Modifier.size(32.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text("No one is live right now.", color = Vault.Text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Text("Pull down to refresh.", color = Vault.Text2, fontSize = 13.sp)
    }
}

/** Light live red for text on dark surfaces (live red itself is too dark there for 13 sp). */
internal val LiveSoft = Color(0xFFFF9AA6)

private val StageTextShadow = Shadow(color = Color.Black.copy(alpha = 0.9f), offset = Offset(0f, 2f), blurRadius = 10f)

/**
 * Stage card: edge-to-edge thumbnail (fallback channel banner, then gradient), LIVE and
 * viewers at the top, centered play button, avatar with ring, name, game, and stream title at the bottom.
 */
@Composable
private fun LiveStageCard(
    channel: Channel,
    previewUrl: String?,
    ringRotation: () -> Float,
    pulse: () -> Float,
    onClick: () -> Unit,
) {
    var previewFailed by remember(previewUrl) { mutableStateOf(false) }
    val shape = RoundedCornerShape(24.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 10f)
            .shadow(18.dp, shape, ambientColor = Vault.Live, spotColor = Vault.Live)
            .clip(shape)
            .background(Brush.linearGradient(listOf(Vault.BannerFallbackStart, Vault.BannerFallbackEnd)))
            .springClick(onClickLabel = "Watch live", onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = buildString {
                    append(channel.displayName).append(", live")
                    channel.twitchGame?.takeIf { it.isNotBlank() }?.let { append(", ").append(it) }
                    channel.viewers?.let { append(", ").append(formatViewers(it)) }
                    channel.twitchTitle?.takeIf { it.isNotBlank() }?.let { append(", ").append(it) }
                }
            },
    ) {
        val banner = channel.bannerUrl?.takeIf { it.isNotBlank() }
        if (banner != null) {
            AsyncImage(
                model = banner,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                onError = { Log.e(TAG, "Failed to load live banner: ${channel.name}", it.result.throwable) },
            )
        }
        if (previewUrl != null && !previewFailed) {
            AsyncImage(
                model = previewUrl,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                onError = {
                    previewFailed = true
                    Log.e(TAG, "Failed to load live preview: ${channel.name}", it.result.throwable)
                },
            )
        }
        // Readability: darken lightly at the top, strongly at the bottom.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.45f),
                        0.25f to Color.Transparent,
                        0.45f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.92f),
                    ),
                ),
        )
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PulsingLiveChip(pulse)
            channel.viewers?.let { viewers ->
                Spacer(Modifier.width(8.dp))
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(VaultIcons.Eye, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(formatCount(viewers), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .offset(y = (-22).dp)
                .size(58.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.35f))
                .border(1.5.dp, Color.White.copy(alpha = 0.55f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(VaultIcons.Play, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LiveAvatar(channel = channel, ringRotation = ringRotation)
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        channel.displayName,
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(shadow = StageTextShadow),
                    )
                    channel.twitchGame?.takeIf { it.isNotBlank() }?.let { game ->
                        Text(
                            game,
                            color = Vault.AccentBright,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = TextStyle(shadow = StageTextShadow),
                        )
                    }
                }
            }
            channel.twitchTitle?.takeIf { it.isNotBlank() }?.let { title ->
                Spacer(Modifier.height(8.dp))
                Text(
                    title,
                    color = Color.White.copy(alpha = 0.92f),
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = TextStyle(shadow = StageTextShadow),
                )
            }
        }
    }
}

/** Avatar (40 dp) inside a rotating live ring; falls back to initials while no image can be loaded. */
@Composable
private fun LiveAvatar(channel: Channel, ringRotation: () -> Float) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .glowRing(listOf(Vault.Live, Color(0xFFFFA24D), Vault.Live), ringRotation, width = 2.5.dp)
            .padding(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(Vault.SurfaceElevated),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                initialOf(channel.displayName),
                color = Vault.Text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
            channel.avatarUrl?.takeIf { it.isNotBlank() }?.let { url ->
                AsyncImage(
                    model = url,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                    onError = { Log.e(TAG, "Failed to load live avatar: ${channel.name}", it.result.throwable) },
                )
            }
        }
    }
}

@Composable
private fun PulsingLiveChip(pulse: () -> Float) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Vault.Live)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .graphicsLayer { alpha = pulse() }
                .background(Color.White, CircleShape),
        )
        Spacer(Modifier.width(5.dp))
        Text("LIVE", color = Color.White, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.8.sp)
    }
}

/** Red LIVE chip matching the channel header. */
@Composable
internal fun LiveChip(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Vault.Live)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .background(Vault.Heading, CircleShape),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            "LIVE",
            color = Vault.Heading,
            fontSize = 10.sp,
            // Without its own line height, the default text line height (24 sp) applies, making the badge three times as tall and covering the avatar.
            lineHeight = 12.sp,
            fontWeight = FontWeight.ExtraBold,
        )
    }
}

private const val TAG = "StreamVaultLiveUi"
private const val PREVIEW_REFRESH_MS = 5 * 60_000L

/** Counter that rises roughly every 5 minutes on the interval boundary: thumbnails then reload. */
@Composable
internal fun rememberPreviewBucket(): State<Long> = produceState(System.currentTimeMillis() / PREVIEW_REFRESH_MS) {
    while (true) {
        delay(PREVIEW_REFRESH_MS - (System.currentTimeMillis() % PREVIEW_REFRESH_MS))
        value = System.currentTimeMillis() / PREVIEW_REFRESH_MS
    }
}

private val previewLiveChannel = Channel(
    name = "testchannel",
    displayName = "testchannel",
    avatarUrl = null,
    bannerUrl = null,
    live = true,
    vodCount = 12,
    latestTs = 1_765_000_000L,
    twitchLive = true,
    viewers = 1234,
    twitchTitle = "Sample test session with a two-line placeholder title",
    twitchGame = "Test game",
)

@Preview(showBackground = true, widthDp = 360, heightDp = 800)
@Composable
private fun LiveTabPreview() {
    StreamVaultTheme {
        LiveTab(
            channels = listOf(previewLiveChannel),
            refreshing = false,
            error = null,
            onOpen = {},
            onRefresh = {},
        )
    }
}
