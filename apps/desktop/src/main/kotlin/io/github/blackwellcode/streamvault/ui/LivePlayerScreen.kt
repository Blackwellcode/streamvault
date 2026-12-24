package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import io.github.blackwellcode.streamvault.admin.ActionMessage
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.ChatBadges
import io.github.blackwellcode.streamvault.data.ChatMessage
import io.github.blackwellcode.streamvault.data.LiveChatLine
import io.github.blackwellcode.streamvault.desktop.chat.toLine
import io.github.blackwellcode.streamvault.desktop.live.StreamInfo
import io.github.blackwellcode.streamvault.desktop.live.StreamInfoFormat
import io.github.blackwellcode.streamvault.desktop.player.PlaybackState
import io.github.blackwellcode.streamvault.desktop.player.SurfaceInput
import io.github.blackwellcode.streamvault.desktop.player.VideoSurface
import io.github.blackwellcode.streamvault.desktop.player.VlcVideoPlayer
import io.github.blackwellcode.streamvault.player.LivePhase
import io.github.blackwellcode.streamvault.player.LiveUiState
import io.github.blackwellcode.streamvault.player.LiveViewModel
import java.time.Instant
import java.time.ZoneId

private val LIVE_CHAT_WIDTH = 360.dp
private const val IDLE_HIDE_MS = 3_000L

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun LivePlayerScreen(
    vm: LiveViewModel,
    channel: Channel?,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    onClose: () -> Unit,
    onLoggedOut: () -> Unit,
    modifier: Modifier = Modifier,
    onClip: (() -> Unit)? = null,
    clipBusy: Boolean = false,
    mini: Boolean = false,
    onToggleMini: (() -> Unit)? = null,
    favorite: StreamFavorite? = null,
) {
    val state by vm.state.collectAsState()
    val lines by vm.chat.collectAsState()
    val badges by vm.badges.collectAsState()
    val muted by vm.muted.collectAsState()
    val player by vm.player.collectAsState()
    val streamInfo by vm.streamInfo.collectAsState()
    val playbackFlow = remember(player) { player?.state ?: MutableStateFlow(PlaybackState()) }
    val playback by playbackFlow.collectAsState()
    var chatVisible by remember { mutableStateOf(vm.prefs.chatVisible()) }
    // Clicked user: their card is shown in place of the chat list.
    var chatUser by remember(channel?.name) { mutableStateOf<String?>(null) }
    val chatActions = remember(channel?.name) { ChatActions(showUser = { chatUser = it }) }
    var barHeld by remember { mutableStateOf(false) }
    var favoriteOpen by remember { mutableStateOf(false) }
    val favoriteNotice = favorite?.let { streamFavoriteNotice(it) }
    var lastActivity by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var idle by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val heldKeys = remember { HeldKeys() }
    val currentFullscreen by rememberUpdatedState(fullscreen)
    val currentToggleFullscreen by rememberUpdatedState(onToggleFullscreen)
    val currentClose by rememberUpdatedState(onClose)
    val currentMini by rememberUpdatedState(mini)
    val currentWindowActions by rememberUpdatedState(LocalWindowActions.current)
    val currentToggleMini by rememberUpdatedState(onToggleMini)

    fun poke() { lastActivity = System.currentTimeMillis() }
    fun toggleChat() {
        chatVisible = !chatVisible
        vm.prefs.setChatVisible(chatVisible)
    }
    fun run(command: PlayerCommand) {
        poke()
        when (command) {
            PlayerCommand.TogglePause -> vm.togglePause()
            PlayerCommand.VolumeUp -> vm.setVolume((playback.volume + VOLUME_STEP).coerceIn(0, 100))
            PlayerCommand.VolumeDown -> vm.setVolume((playback.volume - VOLUME_STEP).coerceIn(0, 100))
            PlayerCommand.ToggleMute -> vm.toggleMute()
            PlayerCommand.ToggleFullscreen -> currentToggleFullscreen()
            PlayerCommand.Back -> when {
                chatUser != null && chatVisible && !currentMini -> chatUser = null
                currentFullscreen -> currentToggleFullscreen()
                currentMini -> currentToggleMini?.invoke()
                else -> currentClose()
            }
            PlayerCommand.ToggleMini -> currentToggleMini?.invoke()
            PlayerCommand.ToggleChat -> toggleChat()
            PlayerCommand.SeekBack, PlayerCommand.SeekForward, PlayerCommand.SeekBackLong,
            PlayerCommand.SeekForwardLong, PlayerCommand.Next, PlayerCommand.Previous,
            PlayerCommand.SpeedUp, PlayerCommand.SpeedDown -> Unit
        }
    }

    // Chat hidden or mini player: the user card should not reappear on its own later.
    LaunchedEffect(mini, chatVisible) { if (mini || !chatVisible) chatUser = null }
    LaunchedEffect(state.phase) { if (state.phase is LivePhase.LoggedOut) onLoggedOut() }
    val keepBars = barHeld || favoriteOpen || favoriteNotice != null
    // Only read lastActivity here: otherwise every mouse movement would recompose the entire player.
    LaunchedEffect(fullscreen, mini, playback.isPlaying, keepBars) {
        val mayHide = (fullscreen || mini) && playback.isPlaying && !keepBars
        snapshotFlow { lastActivity }.collectLatest {
            idle = false
            if (mayHide) { delay(IDLE_HIDE_MS); idle = true }
        }
    }
    LaunchedEffect(player, idle) { player?.setCursorHidden(idle) }
    DisposableEffect(player) {
        val p = player
        p?.surfaceInput = object : SurfaceInput {
            override fun click() { poke(); vm.togglePause(); focus.requestFocus() }
            override fun doubleClick() {
                // The first click already paused; a double-click should only toggle fullscreen.
                vm.togglePause()
                currentToggleFullscreen()
            }
            override fun moved() = poke()
            override fun dragged() { if (currentMini) currentWindowActions?.startMove() }
            override fun wheel(rotation: Int) { poke(); vm.setVolume((playback.volume + if (rotation < 0) 5 else -5).coerceIn(0, 100)) }
        }
        onDispose { p?.surfaceInput = null }
    }

    val channelName = state.displayName.ifBlank { channel?.displayName.orEmpty() }
    val barsVisible = !idle
    Box(
        modifier.fillMaxSize().background(Color.Black)
            .onPointerEvent(PointerEventType.Move) { poke() }
            .onPreviewKeyEvent { event ->
                val held = heldKeys.isRepeat(event)
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val command = playerCommandOf(event.key, event.isShiftPressed, event.isCtrlPressed, event.isAltPressed)
                    ?: return@onPreviewKeyEvent false
                // When held down, fullscreen, pause, etc. toggle only once; seeking and volume keep repeating.
                if (!held || command.repeats) run(command)
                true
            }.keepPlayerFocus(focus).focusable(),
    ) {
        Column(Modifier.fillMaxSize()) {
            if (barsVisible && !mini) {
                LiveInfoBar(
                    name = channelName, state = state, info = streamInfo,
                    onBack = onClose,
                    fullscreen = fullscreen, onToggleFullscreen = onToggleFullscreen,
                    onClip = onClip, clipBusy = clipBusy, channel = channel,
                    actions = {
                        if (favorite != null) StreamFavoriteButton(favorite) { favoriteOpen = it }
                    },
                    notice = favoriteNotice,
                )
            }
            Row(Modifier.weight(1f).fillMaxWidth()) {
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    if (player != null) {
                        val showVideo = state.phase is LivePhase.Playing && !playback.error
                        VideoSurface(player!!, if (showVideo) Modifier.fillMaxSize() else Modifier.size(1.dp).align(Alignment.TopStart))
                    }
                    if (state.phase !is LivePhase.Playing || playback.error) {
                        LivePhaseOverlay(state, channel, vm, onClose)
                    }
                }
                if (chatVisible && !mini) CompositionLocalProvider(LocalChatActions provides chatActions) {
                    ChatWithUserCard(
                        Modifier.width(LIVE_CHAT_WIDTH).fillMaxHeight(),
                        card = chatUser?.let { user -> { handle -> LiveUser(user, lines, badges, handle, onClose = { chatUser = null }) } },
                    ) {
                        LiveChatOverlay(lines, overlay = false, Modifier.background(Vault.Border).padding(start = 1.dp), badges)
                    }
                }
            }
            if (barsVisible) PlayerControlBar(
                playback = playback, muted = muted, chatVisible = chatVisible, chatAvailable = true,
                mini = mini, onToggleMini = onToggleMini,
                onTogglePause = vm::togglePause, onToggleMute = vm::toggleMute,
                onVolume = vm::setVolume, onToggleChat = ::toggleChat,
                onHold = { barHeld = it },
            ) {
                LivePill()
            }
        }
    }
}

/** User card in live chat: the user's messages still in the chat window. */
@Composable
private fun LiveUser(user: String, lines: List<LiveChatLine>, badges: ChatBadges, dragHandle: Modifier, onClose: () -> Unit) {
    val own = remember(user, lines) { lines.filter { it.user.equals(user, ignoreCase = true) } }
    // Color and badges are kept even when the last message drops out of the buffer.
    val sample = remember(user) { arrayOfNulls<ChatMessage>(1) }
    own.lastOrNull { !it.isNotice }?.let { sample[0] = it.toChatMessage() }
    ChatUserPanel(
        user = sample[0]?.user ?: user,
        lines = remember(own) { own.map { it.toChatMessage().toLine() } },
        sample = sample[0],
        badges = badges,
        timeLabel = ::formatChatTime,
        onClose = onClose,
        dragHandle = dragHandle,
        note = " in loaded chat",
        stickToEnd = true,
    )
}

/**
 * Live player header with stream info. Uptime ticks every second here
 * so only this bar recomposes, not the entire player.
 */
@Composable
internal fun LiveInfoBar(
    name: String, state: LiveUiState, info: StreamInfo?,
    onBack: () -> Unit, fullscreen: Boolean, onToggleFullscreen: () -> Unit,
    onClip: (() -> Unit)?, clipBusy: Boolean, channel: Channel? = null,
    actions: @Composable () -> Unit = {}, notice: ActionMessage? = null,
) {
    val ticking = info?.live == true && info.startedAt != null
    val now by produceState(Instant.now(), ticking) {
        value = Instant.now()
        while (ticking) {
            delay(1_000L - System.currentTimeMillis() % 1_000L)
            value = Instant.now()
        }
    }
    val headerChannel = remember(channel, name) {
        channel ?: Channel(name = name, displayName = name, avatarUrl = null, live = true, vodCount = 0, latestTs = 0L)
    }
    val headerStats = liveHeaderStats(state, info, now)
        .copy(watchedSec = LocalLiveWatch.current.channelSec(headerChannel.liveKey, headerChannel.name))
    PlayerHeader(
        channel = headerChannel, title = state.title.ifBlank { info?.title.orEmpty() },
        subtitle = headerStats.game,
        live = info?.live ?: true,
        onBack = onBack,
        fullscreen = fullscreen, onToggleFullscreen = onToggleFullscreen,
        onClip = onClip, clipBusy = clipBusy, actions = actions, notice = notice,
        stats = {
            val parts = liveMetaParts(state, info, now).map { it.text } +
                listOfNotNull(headerStats.watchedSec.takeIf { it > 0 }?.let(::watchedLiveLabel))
            LiveStats(headerStats, parts.joinToString(" · "),
                Modifier.padding(end = 12.dp))
        },
    )
}

/**
 * Metadata line in the live player: game · viewers · live since … (started …) · recording.
 * Game and viewers come preferentially from the more frequent readiness poll, otherwise from [info].
 */
internal fun liveMetaParts(
    state: LiveUiState, info: StreamInfo?, now: Instant, zone: ZoneId = ZoneId.systemDefault(),
): List<MetaPart> = buildList {
    val viewers = state.viewers ?: info?.viewers
    addAll(playerMetaParts(state.game.ifBlank { info?.game.orEmpty() }, viewers?.let(::formatViewers)))
    StreamInfoFormat.liveSince(info, now, zone)?.let { add(MetaPart(it)) }
    if (info?.recording == true) add(MetaPart("Recording"))
}

@Composable
private fun LivePhaseOverlay(state: LiveUiState, channel: Channel?, vm: LiveViewModel, onClose: () -> Unit) {
    Column(Modifier.widthIn(max = 520.dp).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (val phase = state.phase) {
            LivePhase.Idle -> Text("Opening live stream", color = Vault.Text)
            is LivePhase.Waiting -> {
                CircularProgressIndicator(color = Vault.Accent)
                Text("Preparing stream … (${phase.elapsedSec} s)", color = Vault.Text, textAlign = TextAlign.Center)
            }
            is LivePhase.Reconnecting -> Text("Connection interrupted – retrying in ${phase.inSec} s", color = Vault.Text, textAlign = TextAlign.Center)
            LivePhase.Offline -> {
                Text("Channel is not live right now", color = Vault.Text)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { channel?.let(vm::retry) }) { Text("Try again") }
                    OutlinedButton(onClick = onClose) { Text("Close") }
                }
            }
            LivePhase.GaveUp -> {
                Text("Stream is not starting", color = Vault.Text)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { channel?.let(vm::retry) }) { Text("Try again") }
                    OutlinedButton(onClick = onClose) { Text("Close") }
                }
            }
            is LivePhase.Refused -> {
                Text(
                    if (phase.tooMany) "Too many Twitch channels are already running.\nClose one and try again in a minute."
                    else "Your account is not allowed to start this channel.",
                    color = Vault.Text, textAlign = TextAlign.Center,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (phase.tooMany) Button(onClick = { channel?.let(vm::retry) }) { Text("Try again") }
                    OutlinedButton(onClick = onClose) { Text("Close") }
                }
            }
            LivePhase.LoggedOut -> Unit
            is LivePhase.Playing -> {
                Text("Restoring playback", color = Vault.Text)
                Button(onClick = { channel?.let(vm::retry) }) { Text("Try again") }
            }
        }
    }
}
