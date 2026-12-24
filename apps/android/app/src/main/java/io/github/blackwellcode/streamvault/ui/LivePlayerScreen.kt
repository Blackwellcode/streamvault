package io.github.blackwellcode.streamvault.ui

import io.github.blackwellcode.streamvault.chat.LocalChatFilter
import io.github.blackwellcode.streamvault.StreamVaultApp
import io.github.blackwellcode.streamvault.player.ClipUiState

import android.os.PowerManager
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import kotlinx.coroutines.delay
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.player.LivePhase
import io.github.blackwellcode.streamvault.player.BackgroundPolicy
import io.github.blackwellcode.streamvault.player.LiveUiState
import io.github.blackwellcode.streamvault.player.LiveViewModel
import io.github.blackwellcode.streamvault.player.SleepTimerOption
import androidx.compose.runtime.CompositionLocalProvider

/**
 * Live surface over the library: black background with [androidx.media3.ui.PlayerView] without
 * Media3 controls, custom control bar (Live has no timeline), phase alerts, chat and
 * “BACK TO LIVE” pill. Portrait: video, info bar, chat. Landscape: video in full screen with
 * the same header as the VOD player and overlay chat at the right edge.
 * The player belongs to [LiveViewModel]; it is only shown here.
 * [channel] is reopened for “Try again” after [LivePhase.GaveUp].
 */
@OptIn(UnstableApi::class)
@Composable
fun LivePlayerScreen(
    vm: LiveViewModel,
    channel: Channel?,
    onClose: () -> Unit,
    onLoggedOut: () -> Unit,
) {
    val state by vm.state.collectAsState()
    val chat by vm.chat.collectAsState()
    val badges by vm.badges.collectAsState()
    val sleepTimer by vm.sleepTimer.collectAsState()
    val muted by vm.muted.collectAsState()
    val streamInfo by vm.streamInfo.collectAsState()
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val clips = remember(context) { (context.applicationContext as StreamVaultApp).clips }
    val clipState by clips.state.collectAsState()
    val haptic = LocalHapticFeedback.current
    // Immediate haptic feedback when tapped; the server takes a few seconds to respond.
    val clipLive: () -> Unit = {
        state.key?.let {
            haptic.performHapticFeedback(HapticFeedbackType.Confirm)
            clips.clipLive(it, vm.liveBehindSec())
        }
    }
    // The server cannot clip other channels from the Twitch browser.
    val onClip: (() -> Unit)? = clipLive.takeUnless { channel?.foreign == true }

    var chatShown by rememberSaveable { mutableStateOf(true) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(true) }
    var touchTick by remember { mutableIntStateOf(0) }
    var behindLive by remember { mutableStateOf(false) }
    val inPip by rememberInPip(activity)
    val currentInPip by rememberUpdatedState(inPip)
    val chatModeStore = remember(context) { ChatModeStore(context) }
    var chatUser by rememberSaveable(state.key) { mutableStateOf<String?>(null) }
    val chatFilterPrefs = remember(context) { (context.applicationContext as StreamVaultApp).chatFilter }
    val chatFilter by chatFilterPrefs.state.collectAsState()
    val videoZoom = rememberVideoZoom(chatModeStore)
    val chatStyle = rememberChatStyle()
    val seekStepStore = remember(context) { SeekStepStore(context) }
    var seekStep by remember { mutableStateOf(seekStepStore.get()) }
    var locked by rememberSaveable { mutableStateOf(false) }
    var lockBackTick by remember { mutableIntStateOf(0) }

    val player = vm.player
    var isPlaying by remember { mutableStateOf(false) }
    // Unlike isPlaying, also true while buffering: the bar should not pop up then (as in the VOD player).
    var playRequested by remember { mutableStateOf(false) }
    DisposableEffect(player) {
        if (player == null) {
            isPlaying = false
            playRequested = false
            onDispose { }
        } else {
            isPlaying = player.isPlaying
            playRequested = !Util.shouldShowPlayButton(player)
            val listener = object : Player.Listener {
                override fun onIsPlayingChanged(playing: Boolean) {
                    isPlaying = playing
                }

                override fun onEvents(source: Player, events: Player.Events) {
                    playRequested = !Util.shouldShowPlayButton(source)
                }
            }
            player.addListener(listener)
            onDispose { player.removeListener(listener) }
        }
    }

    val currentOnClose by rememberUpdatedState(onClose)
    BackHandler(enabled = locked) { lockBackTick++ }
    BackHandler(enabled = !locked) { currentOnClose() }

    LaunchedEffect(state.phase) {
        if (state.phase is LivePhase.LoggedOut) onLoggedOut()
    }

    // ON_STOP lets live audio continue in the background; with the screen off, also in closed PiP.
    val lifecycle = activity?.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> vm.onStart()
                Lifecycle.Event.ON_STOP -> {
                    val screenOn = context.getSystemService(PowerManager::class.java)?.isInteractive ?: true
                    vm.onStop(
                        BackgroundPolicy.keepPlayingOnStop(
                            isPlaying = vm.player?.let { BackgroundPolicy.wantsPlayback(it.playWhenReady, it.playbackState) } == true,
                            inPip = currentInPip,
                            screenOn = screenOn,
                        ),
                    )
                }
                else -> Unit
            }
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }

    val configuration = LocalConfiguration.current
    val layout = rememberWindowLayout()
    // Wide from 840 dp width (inner display in landscape) and low in landscape: video in full screen.
    val wideLandscape = layout == WindowLayout.Wide && configuration.screenWidthDp >= 840
    val fullscreen = layout == WindowLayout.LowLandscape || wideLandscape

    FullscreenSystemBarsEffect(activity, fullscreen)
    AutoPipEffect(activity, isPlaying)

    var favoriteOpen by remember { mutableStateOf(false) }
    // Hide controls after 3 s without touch, but only during playback and not while the favorite menu is open;
    // while paused the Play button stays visible. Every control action restarts the timer.
    LaunchedEffect(controlsVisible, touchTick, playRequested, favoriteOpen) {
        if (controlsVisible && playRequested && !favoriteOpen) {
            delay(HEADER_TIMEOUT_MS)
            controlsVisible = false
        }
    }
    // Paused (also from outside, e.g. headphones unplugged): show the controls again.
    LaunchedEffect(playRequested, state.phase) {
        if (!playRequested && state.phase is LivePhase.Playing) controlsVisible = true
    }

    // Re-check the distance to the live edge every second; not in picture-in-picture and not in the background.
    LaunchedEffect(lifecycle, inPip) {
        if (inPip || lifecycle == null) {
            behindLive = false
            return@LaunchedEffect
        }
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                behindLive = vm.isBehindLive()
                delay(LIVE_EDGE_POLL_MS)
            }
        }
    }

    val onTap: () -> Unit = {
        controlsVisible = !controlsVisible
        touchTick++
    }
    val onInteract: () -> Unit = { touchTick++ }
    val onTogglePlay: () -> Unit = {
        Util.handlePlayPauseButtonAction(vm.player)
        onInteract()
    }
    val onEnterPip: () -> Unit = { activity?.enterPip() }
    val onOpenSettings: () -> Unit = {
        settingsOpen = true
        onInteract()
    }
    val sleepActive = sleepTimer.buttonLabel() != null
    val barShown = controlsVisible && !locked && !inPip && state.phase is LivePhase.Playing

    // Without a channel from the library, the initial serves as the avatar.
    val headerChannel = remember(channel, state.displayName) {
        channel ?: Channel(state.displayName, state.displayName, avatarUrl = null, live = true, vodCount = 0, latestTs = 0L)
    }
    val status = livePlayerStatus(streamInfo, LocalLiveWatch.current.channelSec(channel?.liveKey ?: state.key, headerChannel.name))
    // The readiness check is fresher; the stream info only fills gaps.
    val title = state.title.ifBlank { streamInfo?.title.orEmpty() }
    val viewers = state.viewers ?: streamInfo?.viewers

    val streamed = remember(headerChannel) { streamChannel(headerChannel) }
    val favorite: (@Composable () -> Unit)? = streamed?.takeIf { LocalFavorites.current != null }?.let { { FavoriteButton(it, onActive = { open -> favoriteOpen = open }) } }

    // Video surface with everything that lies in the center or at the bottom of the image.
    val stage: @Composable (Modifier, Boolean) -> Unit = { m, zoomAllowed ->
        Box(modifier = m) {
            LiveVideo(
                vm = vm,
                seekStepMs = seekStep.ms,
                locked = locked,
                zoom = videoZoom.zoom,
                onZoomChange = videoZoom::onChange,
                zoomAllowed = zoomAllowed && !inPip,
                isPlaying = isPlaying,
                onTap = { if (!inPip) onTap() },
                modifier = Modifier.fillMaxSize(),
            )
            if (!inPip) {
                PhaseOverlay(
                    state = state,
                    onClose = { currentOnClose() },
                    onRetry = { channel?.let(vm::open) },
                    modifier = Modifier.align(Alignment.Center),
                )
                val onLiveEdge = {
                    vm.seekToLiveEdge()
                    onInteract()
                }
                if (barShown) {
                    PlayerControlBar(
                        playing = playRequested,
                        // In portrait, the audio is in the info bar.
                        muted = if (zoomAllowed) muted else null,
                        fullscreen = zoomAllowed,
                        onTogglePlay = onTogglePlay,
                        onToggleMute = {
                            vm.toggleMute()
                            onInteract()
                        },
                        onTouch = onInteract,
                        modifier = Modifier.align(Alignment.BottomCenter),
                        trailing = { if (behindLive) LiveEdgePill(onLiveEdge) },
                    ) { LivePill() }
                } else if (behindLive && state.phase is LivePhase.Playing) {
                    LiveEdgePill(onLiveEdge, Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))
                }
            }
        }
    }
    // One video surface moves between layouts (folding, rotating, picture-in-picture) without being recreated.
    val currentStage by rememberUpdatedState(stage)
    val video = remember { movableContentOf { m: Modifier, zoomAllowed: Boolean -> currentStage(m, zoomAllowed) } }
    CompositionLocalProvider(
        LocalChatStyle provides chatStyle.style,
        LocalChatFilter provides chatFilter,
        LocalHideChatUser provides chatFilterPrefs::setUserHidden,
    ) {
    // Empty pointerInput: taps on empty areas must not reach the library underneath.
    Box(modifier = Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {}) {
        when {
            inPip -> video(Modifier.fillMaxSize(), false)

            fullscreen -> Box(modifier = Modifier.fillMaxSize()) {
                video(Modifier.fillMaxSize(), true)
                if (chatShown) {
                    OverlayChatFrame(controlsVisible = controlsVisible, barHeight = LIVE_BAR_HEIGHT) { frame ->
                        LiveChatWithUser(
                            lines = chat,
                            badges = badges,
                            overlay = true,
                            user = chatUser,
                            onUser = { chatUser = it },
                            backEnabled = !locked,
                            modifier = frame,
                        )
                    }
                }
                if (controlsVisible && !locked) {
                    PlayerTopBar(
                        name = state.displayName,
                        onClose = { currentOnClose() },
                        fill = videoZoom.zoom > 0f,
                        fillAvailable = true,
                        onToggleFill = {
                            videoZoom.toggle()
                            onInteract()
                        },
                        onEnterPip = onEnterPip,
                        sleepActive = sleepActive,
                        onOpenSettings = onOpenSettings,
                        chatShown = chatShown,
                        onToggleChat = {
                            chatShown = !chatShown
                            onInteract()
                        },
                        modifier = Modifier.align(Alignment.TopCenter),
                        live = true,
                        viewers = viewers,
                        title = title,
                        avatar = headerChannel,
                        status = status,
                        favorite = favorite,
                        onClip = onClip,
                        clipBusy = clipState is ClipUiState.Working,
                    )
                }
            }

            // Portrait: video 16:9, info bar, chat below it (always visible).
            else -> Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
                video(Modifier.fillMaxWidth().aspectRatio(16f / 9f), false)
                PlayerInfoBar(
                    name = state.displayName,
                    title = title,
                    meta = playerMetaParts(state.game.ifBlank { streamInfo?.game.orEmpty() }, viewers?.let(::formatViewers)),
                    avatar = headerChannel,
                    status = status,
                    favorite = favorite,
                    muted = muted,
                    sleepActive = sleepActive,
                    onBack = { currentOnClose() },
                    onToggleMute = vm::toggleMute,
                    onEnterPip = onEnterPip,
                    onOpenSettings = onOpenSettings,
                    live = true,
                    onClip = onClip,
                    clipBusy = clipState is ClipUiState.Working,
                )
                LiveChatWithUser(
                    lines = chat,
                    badges = badges,
                    overlay = false,
                    user = chatUser,
                    onUser = { chatUser = it },
                    backEnabled = !locked,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .navigationBarsPadding(),
                )
            }
        }
        LocalFavorites.current?.takeIf { !inPip && !locked }?.let {
            FavoriteNotices(
                it.controls, showServer = true, showTwitch = true,
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = LIVE_BAR_HEIGHT),
            )
        }
        // The lock is on top of everything (including the chat in portrait).
        ClipFeedback(
            Modifier.align(Alignment.BottomCenter).padding(bottom = if (fullscreen && barShown) LIVE_BAR_HEIGHT else 0.dp),
            visible = !inPip && !locked,
        )
        if (!inPip) PlayerLockOverlay(locked, { locked = false }, lockBackTick)
    }
    }

    if (settingsOpen) {
        PlayerSettingsSheet(
            speed = null,
            sleepTimer = sleepTimer,
            onSpeed = {},
            onSleep = vm::setSleepTimer,
            onDismiss = { settingsOpen = false },
            sleepOptions = SleepTimerOption.entries.filterNot { it == SleepTimerOption.EndOfVideo },
            chatStyle = chatStyle.style,
            onChatStyle = chatStyle::update,
            chatFilter = chatFilterPrefs,
            seekStep = seekStep,
            onSeekStep = { seekStep = it; seekStepStore.set(it) },
            onLock = { settingsOpen = false; lockBackTick = 0; locked = true },
        )
    }
}

/** PlayerView without a controller; gestures like in the VOD player, zoom saved jointly. */
@OptIn(UnstableApi::class)
@Composable
private fun LiveVideo(
    vm: LiveViewModel,
    seekStepMs: Long,
    locked: Boolean,
    zoom: Float,
    onZoomChange: (Float, Boolean) -> Unit,
    zoomAllowed: Boolean,
    isPlaying: Boolean,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentZoom by rememberUpdatedState(zoom)
    val currentZoomAllowed by rememberUpdatedState(zoomAllowed)
    val currentOnZoomChange by rememberUpdatedState(onZoomChange)
    val currentOnTap by rememberUpdatedState(onTap)
    val context = LocalContext.current
    val window = remember(context) { context.findActivity()?.window }
    val feedback = remember { GestureFeedbackState() }
    ResetBrightnessEffect(window)

    Box(modifier = modifier.background(Color.Black)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                inflatePlayerView(ctx).apply {
                    useController = false
                    setPlayer(vm.player)
                    // Tap (controls), double tap (±10 s), swipe (brightness/volume), pinch (zoom).
                    val gestures = PlayerGestureListener(
                        ctx,
                        this,
                        { vm.player },
                        { window },
                        feedback,
                        onZoomChange = { z, final -> currentOnZoomChange(z, final) },
                    )
                    setOnTouchListener(gestures)
                    tag = gestures
                    setOnClickListener { currentOnTap() }
                }
            },
            update = { view ->
                view.syncKeepScreenOn(isPlaying)
                view.useController = false
                (view.tag as? PlayerGestureListener)?.let { gestures ->
                    gestures.enabled = !locked
                    gestures.seekStepMs = seekStepMs
                    gestures.zoomEnabled = currentZoomAllowed
                    if (gestures.zoom != currentZoom) gestures.zoom = currentZoom
                }
                // Sync on every recomposition; after close(), vm.player is null.
                if (view.player !== vm.player) view.player = vm.player
            },
            onRelease = { view -> view.player = null },
        )

        BufferingIndicator(vm.player, Modifier.align(Alignment.Center))
        GestureFeedback(feedback)
    }
}

/** Phase alerts centered over the video; waiting, restarting, offline, or finally failed. */
@Composable
private fun PhaseOverlay(
    state: LiveUiState,
    onClose: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (val phase = state.phase) {
        is LivePhase.Waiting -> PlayerOverlayCard(modifier = modifier) {
            CircularProgressIndicator(color = Color.White)
            Spacer(Modifier.height(10.dp))
            Text(
                "Preparing stream… (${phase.elapsedSec} s)",
                color = Color.White,
                fontSize = 14.sp,
            )
        }

        is LivePhase.Reconnecting -> PlayerOverlayCard(modifier = modifier) {
            Text(
                "Connection interrupted – retrying in ${phase.inSec} s",
                color = Color.White,
                fontSize = 14.sp,
            )
        }

        LivePhase.Offline -> PlayerOverlayCard(modifier = modifier) {
            Text("Channel is not live right now", color = Color.White, fontSize = 14.sp)
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = onClose) { Text("Close") }
        }

        is LivePhase.Refused -> PlayerOverlayCard(modifier = modifier) {
            Text(
                if (phase.tooMany) {
                    "Too many Twitch channels are already running.\nClose one and try again in a minute."
                } else {
                    "Your account is not allowed to start this channel."
                },
                color = Color.White,
                fontSize = 14.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (phase.tooMany) Button(onClick = onRetry) { Text("Try again") }
                OutlinedButton(onClick = onClose) { Text("Close") }
            }
        }

        LivePhase.GaveUp -> PlayerOverlayCard(modifier = modifier) {
            Text("Stream is not starting", color = Color.White, fontSize = 14.sp)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onRetry) { Text("Try again") }
                OutlinedButton(onClick = onClose) { Text("Close") }
            }
        }

        is LivePhase.Playing -> Unit
        LivePhase.Idle -> Unit
        LivePhase.LoggedOut -> Unit
    }
}

/** Jump to the live edge, only if playback is more than 15 s behind. */
@Composable
private fun LiveEdgePill(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(Color.Black.copy(alpha = 0.65f))
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "BACK TO LIVE",
            color = Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

private const val HEADER_TIMEOUT_MS = 3_000L
private const val LIVE_EDGE_POLL_MS = 1_000L
