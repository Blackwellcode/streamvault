package io.github.blackwellcode.streamvault.ui

import android.app.PictureInPictureParams
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.util.Log
import android.util.Rational
import android.view.LayoutInflater
import android.view.Window
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.media3.common.Player
import io.github.blackwellcode.streamvault.data.Channel
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.util.Consumer
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import io.github.blackwellcode.streamvault.R

/* Shared building blocks for the VOD and live players: activity, picture-in-picture, fullscreen, video surface, overlays. */

internal tailrec fun Context.findActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

internal fun ComponentActivity.enterPip() {
    val params = PictureInPictureParams.Builder()
        .setAspectRatio(Rational(16, 9))
        .build()
    try {
        enterPictureInPictureMode(params)
    } catch (e: IllegalStateException) {
        Log.w(TAG, "Picture-in-picture not started: activity not in foreground", e)
    } catch (e: IllegalArgumentException) {
        Log.w(TAG, "Picture-in-picture not started: invalid parameters", e)
    }
}

/** Pre-configure picture-in-picture parameters; on Android 12+ enables auto-enter when leaving. */
internal fun ComponentActivity.updatePipParams(autoEnter: Boolean) {
    val builder = PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9))
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        builder.setAutoEnterEnabled(autoEnter).setSeamlessResizeEnabled(true)
    }
    try {
        setPictureInPictureParams(builder.build())
    } catch (e: IllegalStateException) {
        Log.w(TAG, "Picture-in-picture parameters not set", e)
    } catch (e: IllegalArgumentException) {
        Log.w(TAG, "Picture-in-picture parameters invalid", e)
    }
}

/** Hide system bars during fullscreen video and restore them when leaving (including layout changes). */
@Composable
internal fun FullscreenSystemBarsEffect(activity: ComponentActivity?, fullscreen: Boolean) {
    DisposableEffect(activity, fullscreen) {
        val window = activity?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        if (controller != null) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (fullscreen) {
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose { controller?.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

/** true while the activity is in picture-in-picture; tracks changes via listener. */
@Composable
internal fun rememberInPip(activity: ComponentActivity?): State<Boolean> {
    val inPip = remember(activity) { mutableStateOf(activity?.isInPictureInPictureMode == true) }
    DisposableEffect(activity) {
        val listener = Consumer<PictureInPictureModeChangedInfo> { info ->
            inPip.value = info.isInPictureInPictureMode
        }
        activity?.addOnPictureInPictureModeChangedListener(listener)
        onDispose { activity?.removeOnPictureInPictureModeChangedListener(listener) }
    }
    return inPip
}

/** Android 12+: automatically enter picture-in-picture on Home gesture while video is playing. */
@Composable
internal fun AutoPipEffect(activity: ComponentActivity?, isPlaying: Boolean) {
    DisposableEffect(activity, isPlaying) {
        activity?.updatePipParams(autoEnter = isPlaying)
        onDispose { activity?.updatePipParams(autoEnter = false) }
    }
}

/** Swipe-gesture brightness applies only inside the player; restores the system value on exit. */
@Composable
internal fun ResetBrightnessEffect(window: Window?) {
    DisposableEffect(window) {
        onDispose {
            window?.let { w ->
                val attributes = w.attributes
                attributes.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                w.attributes = attributes
            }
        }
    }
}

/**
 * PlayerView loaded from XML because surface type can only be chosen there (TextureView, see player_view.xml).
 * Always fit; framing is controlled by continuous pinch-to-zoom on the video frame.
 */
@OptIn(UnstableApi::class)
internal fun inflatePlayerView(ctx: Context): PlayerView =
    (LayoutInflater.from(ctx).inflate(R.layout.player_view, null) as PlayerView).apply {
        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
    }

/** Loading spinner shown once playback waits on data for more than a moment. */
@Composable
internal fun BufferingIndicator(player: Player?, modifier: Modifier = Modifier) {
    var buffering by remember { mutableStateOf(false) }
    DisposableEffect(player) {
        fun waits(p: Player) = p.playbackState == Player.STATE_BUFFERING && p.playWhenReady
        buffering = player != null && waits(player)
        val listener = object : Player.Listener {
            override fun onEvents(source: Player, events: Player.Events) {
                buffering = waits(source)
            }
        }
        player?.addListener(listener)
        onDispose { player?.removeListener(listener) }
    }
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(buffering) {
        // Avoid flashing during brief buffering on seek.
        if (buffering) delay(BUFFERING_DELAY_MS)
        shown = buffering
    }
    if (shown) CircularProgressIndicator(modifier, color = Color.White)
}

private const val BUFFERING_DELAY_MS = 500L

/** Keep the screen awake only while actively playing (not while buffering or paused). */
internal fun PlayerView.syncKeepScreenOn(playing: Boolean) {
    keepScreenOn = playing
}

/**
 * Video zoom level (0 = full frame, 1 = filled), persisted jointly for VOD and live.
 * Pinching reports continuously (final = false) and once more on release; only the final value is saved.
 */
@Stable
internal class VideoZoomState(private val store: ChatModeStore) {
    var zoom by mutableFloatStateOf(store.videoZoom)
        private set

    fun onChange(value: Float, final: Boolean) {
        zoom = value
        if (final) {
            store.videoZoom = value
            if (value > 0f) store.videoZoomLast = value
        }
    }

    /** Button: full frame ↔ last chosen zoom level (defaults to filled). */
    fun toggle() {
        val next = if (zoom > 0f) 0f else store.videoZoomLast
        zoom = next
        store.videoZoom = next
    }
}

@Composable
internal fun rememberVideoZoom(store: ChatModeStore): VideoZoomState = remember(store) { VideoZoomState(store) }

/** Info or error card centered over the video. */
@Composable
internal fun PlayerOverlayCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color.Black.copy(alpha = 0.85f))
            // Small video areas: every button stays reachable.
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) { content() }
    }
}

@Composable
internal fun PlayerLockOverlay(locked: Boolean, onUnlock: () -> Unit, showHint: Int = 0) {
    if (!locked) return
    val now = android.os.SystemClock.uptimeMillis()
    var lastTapAtMs by remember { mutableLongStateOf(0L) }
    // Start from the current counter so re-entry (e.g. after picture-in-picture) does not show the pill unexpectedly.
    var lastHandledBackTick by remember { mutableIntStateOf(showHint) }
    LaunchedEffect(showHint) {
        if (showHint != lastHandledBackTick) {
            lastHandledBackTick = showHint
            lastTapAtMs = android.os.SystemClock.uptimeMillis()
        }
    }
    LaunchedEffect(lastTapAtMs) {
        if (lastTapAtMs > 0L) {
            delay(3_000L)
            lastTapAtMs = 0L
        }
    }
    Box(Modifier.fillMaxSize().clickable(
        indication = null,
        interactionSource = remember { MutableInteractionSource() },
        onClick = { lastTapAtMs = android.os.SystemClock.uptimeMillis() },
    )) {
        if (lockHintVisible(lastTapAtMs, now)) {
            Row(
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp)
                    .clip(RoundedCornerShape(50)).background(Vault.Surface.copy(alpha = 0.9f))
                    .clickable(role = Role.Button, onClick = onUnlock)
                    .heightIn(min = 48.dp).padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(VaultIcons.Lock, contentDescription = null, tint = Vault.Text)
                Spacer(Modifier.width(8.dp))
                Text("Unlock", color = Vault.Text, fontSize = 14.sp)
            }
        }
    }
}

/** Width of the overlay chat in landscape; default Medium: 36% of the area, 240–380 dp. */
internal fun overlayChatWidth(maxWidth: Dp, width: ChatWidth = ChatWidth.Medium): Dp =
    (maxWidth * width.fraction).coerceIn(width.min, width.max)

/**
 * Container for the translucent chat along the right edge (VOD and live). Leaves room for the header
 * at the top and the control bar ([barHeight]) at the bottom while controls are visible; otherwise uses nearly the full height.
 */
@Composable
internal fun OverlayChatFrame(
    controlsVisible: Boolean,
    barHeight: Dp,
    content: @Composable (Modifier) -> Unit,
) {
    val insets = playerBarInsets()
    val bar = barHeight + with(LocalDensity.current) { insets.getBottom(this).toDp() } + 4.dp
    val top by animateDpAsState(if (controlsVisible) 72.dp else 12.dp, label = "chatTop")
    val bottom by animateDpAsState(if (controlsVisible) bar else 12.dp, label = "chatBottom")
    val style = LocalChatStyle.current
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
    ) {
        content(
            Modifier
                .align(Alignment.TopEnd)
                .padding(top = top, bottom = bottom, end = 8.dp)
                .width(overlayChatWidth(maxWidth, style.width))
                .fillMaxHeight()
                .clip(RoundedCornerShape(12.dp))
                .background(Color.Black.copy(alpha = style.background.alpha)),
        )
    }
}

/**
 * Landscape header shared by VOD and live: a single 64 dp row with Close, name
 * (live: avatar, LIVE chip and viewers, stream title below), [status], and icon-only actions on the right: Fill · Picture-in-picture · Settings · Chat.
 */
@Composable
internal fun PlayerTopBar(
    name: String,
    onClose: () -> Unit,
    fill: Boolean,
    fillAvailable: Boolean,
    onToggleFill: () -> Unit,
    onEnterPip: () -> Unit,
    sleepActive: Boolean,
    onOpenSettings: () -> Unit,
    chatShown: Boolean,
    onToggleChat: () -> Unit,
    modifier: Modifier = Modifier,
    onSearchChat: (() -> Unit)? = null,
    live: Boolean = false,
    viewers: Int? = null,
    title: String = "",
    onClip: (() -> Unit)? = null,
    clipBusy: Boolean = false,
    avatar: Channel? = null,
    status: PlayerStatus = PlayerStatus(),
    favorite: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.8f), Color.Transparent)))
            .statusBarsPadding()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .heightIn(min = 64.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconAction(VaultIcons.CloseLine, "Close", onClose)
        Spacer(Modifier.width(8.dp))
        if (avatar != null) {
            AvatarCircle(avatar, 36.dp, 15)
            Spacer(Modifier.width(10.dp))
        }
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    name,
                    color = Color.White,
                    fontSize = 15.sp,
                    // Fixed line heights: this way three lines fit into the 64 dp.
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (live) {
                    Spacer(Modifier.width(10.dp))
                    LiveChip()
                    if (viewers != null) {
                        Spacer(Modifier.width(10.dp))
                        Text(
                            formatViewers(viewers),
                            color = Color.White.copy(alpha = 0.85f),
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            maxLines = 1,
                        )
                    }
                }
            }
            if (title.isNotBlank()) {
                Text(
                    title,
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val statusText = rememberStatusLine(status)
            if (statusText.isNotEmpty()) {
                Text(
                    statusText,
                    color = Color.White.copy(alpha = 0.75f),
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        favorite?.invoke()
        if (fillAvailable) {
            IconAction(
                icon = if (fill) VaultIcons.Fit else VaultIcons.Fill,
                contentDescription = if (fill) "Show full frame" else "Fill screen",
                onClick = onToggleFill,
            )
        }
        if (onClip != null) {
            IconAction(
                VaultIcons.Scissors,
                "Create clip",
                onClip,
                active = clipBusy,
                stateDescription = if (clipBusy) "Clip in progress" else null,
            )
        }
        IconAction(VaultIcons.Pip, "Picture-in-picture", onEnterPip)
        IconAction(
            VaultIcons.Settings,
            "Settings",
            onOpenSettings,
            badge = sleepActive,
            stateDescription = if (sleepActive) "Sleep timer running" else null,
        )
        if (onSearchChat != null) IconAction(VaultIcons.Search, "Search chat", onSearchChat)
        IconAction(
            icon = VaultIcons.ChatBubble,
            contentDescription = "Chat",
            onClick = onToggleChat,
            active = chatShown,
            stateDescription = if (chatShown) "on" else "off",
        )
    }
}

private const val TAG = "StreamVaultPlayerUi"
