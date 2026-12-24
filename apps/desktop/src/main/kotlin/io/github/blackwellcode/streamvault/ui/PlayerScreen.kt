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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.produceState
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.desktop.chat.ChatIndex
import io.github.blackwellcode.streamvault.desktop.chat.ChatLine
import io.github.blackwellcode.streamvault.desktop.player.PlaybackState
import io.github.blackwellcode.streamvault.desktop.player.SurfaceInput
import io.github.blackwellcode.streamvault.desktop.player.VideoSurface
import io.github.blackwellcode.streamvault.desktop.player.VlcVideoPlayer
import io.github.blackwellcode.streamvault.player.ChatUiState
import io.github.blackwellcode.streamvault.player.PlaybackSpeed
import io.github.blackwellcode.streamvault.player.PlayerPhase
import io.github.blackwellcode.streamvault.player.endedEarly
import io.github.blackwellcode.streamvault.player.PlayerPrefs
import io.github.blackwellcode.streamvault.player.PlayerUiState
import io.github.blackwellcode.streamvault.player.PlayerViewModel
import io.github.blackwellcode.streamvault.player.SleepTimerOption

/** Width of the chat next to the video. */
private val CHAT_WIDTH = 360.dp

/** In fullscreen, bars and mouse pointer disappear after this idle time. */
private const val IDLE_HIDE_MS = 3_000L

/** Sections of the chat activity curve above the timeline. */
private const val ACTIVITY_BUCKETS = 160

/**
 * VOD player for the desktop. The video is a native surface (libVLC) that Compose cannot draw
 * over; bars, chat and hints therefore sit beside and above and below the video instead of on it.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun PlayerScreen(
    vm: PlayerViewModel,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    onClose: () -> Unit,
    onLoggedOut: () -> Unit,
    onPrev: (() -> Unit)?,
    onNext: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onClip: (() -> Unit)? = null,
    clipBusy: Boolean = false,
    mini: Boolean = false,
    onToggleMini: (() -> Unit)? = null,
    /** Real channel for profile picture and live ring; without one, a substitute from [vod.channel]. */
    channel: Channel? = null,
) {
    val state by vm.state.collectAsState()
    val chat by vm.chat.collectAsState()
    val chatIndex by vm.chatIndex.collectAsState()
    val videoPlayer by vm.player.collectAsState()
    val player = videoPlayer as? VlcVideoPlayer
    val playbackFlow = remember(player) { player?.state ?: MutableStateFlow(PlaybackState()) }
    val playback by playbackFlow.collectAsState()
    val prefs = vm.prefs

    var chatVisible by remember { mutableStateOf(prefs.chatVisible()) }
    var seekStepMs by remember { mutableLongStateOf(prefs.seekStepSec() * 1_000L) }
    var normalizeVolume by remember { mutableStateOf(prefs.normalizeVolume()) }
    var settingsOpen by remember { mutableStateOf(false) }
    var chatQuery by remember(state.vod) { mutableStateOf("") }
    var searchOpen by remember(state.vod) { mutableStateOf(false) }
    // Clicked user: their card is shown in place of the chat list.
    var chatUser by remember(state.vod) { mutableStateOf<String?>(null) }
    // While the search field has focus, keys belong to the field, not to the player.
    var searchFocused by remember { mutableStateOf(false) }
    var barHeld by remember { mutableStateOf(false) }
    var lastActivity by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var idle by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val heldKeys = remember { HeldKeys() }

    val currentFullscreen by rememberUpdatedState(fullscreen)
    val currentToggleFullscreen by rememberUpdatedState(onToggleFullscreen)
    val currentClose by rememberUpdatedState(onClose)
    val currentPrev by rememberUpdatedState(onPrev)
    val currentNext by rememberUpdatedState(onNext)
    val currentMini by rememberUpdatedState(mini)
    val currentWindowActions by rememberUpdatedState(LocalWindowActions.current)
    val currentToggleMini by rememberUpdatedState(onToggleMini)

    fun poke() {
        lastActivity = System.currentTimeMillis()
    }

    fun toggleChat() {
        chatVisible = !chatVisible
        prefs.setChatVisible(chatVisible)
    }

    fun changeVolume(delta: Int) {
        vm.setVolume((playback.volume + delta).coerceIn(0, MAX_UI_VOLUME))
    }

    fun changeSpeed(steps: Int) {
        val entries = PlaybackSpeed.entries
        val index = (entries.indexOf(state.speed) + steps).coerceIn(0, entries.lastIndex)
        vm.setSpeed(entries[index])
    }

    fun run(command: PlayerCommand) {
        poke()
        when (command) {
            PlayerCommand.TogglePause -> vm.togglePause()
            PlayerCommand.SeekBack -> vm.seekBy(-seekStepMs)
            PlayerCommand.SeekForward -> vm.seekBy(seekStepMs)
            PlayerCommand.SeekBackLong -> vm.seekBy(-LONG_SEEK_MS)
            PlayerCommand.SeekForwardLong -> vm.seekBy(LONG_SEEK_MS)
            PlayerCommand.VolumeUp -> changeVolume(VOLUME_STEP)
            PlayerCommand.VolumeDown -> changeVolume(-VOLUME_STEP)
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
            PlayerCommand.Next -> currentNext?.invoke()
            PlayerCommand.Previous -> currentPrev?.invoke()
            PlayerCommand.SpeedUp -> changeSpeed(1)
            PlayerCommand.SpeedDown -> changeSpeed(-1)
        }
    }

    // Chat hidden or mini player: the user card should not reappear on its own later.
    LaunchedEffect(mini, chatVisible) { if (mini || !chatVisible) chatUser = null }
    LaunchedEffect(state.loggedOut) { if (state.loggedOut) onLoggedOut() }

    // Fullscreen: hide bars and pointer after a short idle time while the video is playing.
    // Read lastActivity only here: otherwise every mouse movement would recompose the whole player.
    LaunchedEffect(fullscreen, mini, playback.isPlaying, settingsOpen, barHeld) {
        val mayHide = (fullscreen || mini) && playback.isPlaying && !settingsOpen && !barHeld
        snapshotFlow { lastActivity }.collectLatest {
            idle = false
            if (mayHide) {
                delay(IDLE_HIDE_MS)
                idle = true
            }
        }
    }
    LaunchedEffect(player, idle) { player?.setCursorHidden(idle) }

    // Mouse events of the native video surface.
    DisposableEffect(player) {
        val p = player
        p?.surfaceInput = object : SurfaceInput {
            override fun click() {
                poke()
                vm.togglePause()
                focus.requestFocus()
            }

            override fun doubleClick() {
                // The first click already paused; a double-click should only toggle fullscreen.
                vm.togglePause()
                currentToggleFullscreen()
            }

            override fun moved() = poke()

            override fun dragged() {
                if (currentMini) currentWindowActions?.startMove()
            }

            override fun wheel(rotation: Int) {
                poke()
                changeVolume(if (rotation < 0) VOLUME_STEP / 2 else -VOLUME_STEP / 2)
            }
        }
        onDispose { p?.surfaceInput = null }
    }

    val barsVisible = !idle
    val vod = state.vod ?: return
    val headerChannel = remember(channel, vod.channel) { playerHeaderChannel(channel, vod.channel) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPointerEvent(PointerEventType.Move) { poke() }
            .onPreviewKeyEvent { event ->
                val held = heldKeys.isRepeat(event)
                if (event.type != KeyEventType.KeyDown || searchFocused) return@onPreviewKeyEvent false
                val percent = seekPercentOf(event.key, event.isShiftPressed, event.isCtrlPressed, event.isAltPressed)
                if (percent != null) {
                    poke()
                    percentPositionMs(playback.durationMs, percent)?.let(vm::seekTo)
                    return@onPreviewKeyEvent true
                }
                val command = playerCommandOf(event.key, event.isShiftPressed, event.isCtrlPressed, event.isAltPressed)
                    ?: return@onPreviewKeyEvent false
                // When held down, fullscreen, pause, etc. toggle only once; seeking and volume keep repeating.
                if (!held || command.repeats) run(command)
                true
            }
            .keepPlayerFocus(focus)
            .focusable(),
    ) {
        Column(Modifier.fillMaxSize()) {
            if (barsVisible && !mini) {
                PlayerHeader(
                    channel = headerChannel,
                    title = vod.title,
                    subtitle = vod.category,
                    live = false,
                    onBack = onClose,
                    fullscreen = fullscreen,
                    onToggleFullscreen = onToggleFullscreen,
                    stats = { RecordedStats(vod.recordedTs, watchedLiveOf(vod)?.watchedSec ?: 0L, Modifier.padding(end = 12.dp)) },
                    onPrev = onPrev,
                    onNext = onNext,
                    onClip = onClip,
                    clipBusy = clipBusy,
                    onSettings = { settingsOpen = true },
                    settingsBadge = state.sleepTimer.option != SleepTimerOption.Off,
                )
            }
            Row(Modifier.weight(1f).fillMaxWidth()) {
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    VideoArea(
                        state = state,
                        playback = playback,
                        player = player,
                        onRetry = vm::retry,
                        onClose = onClose,
                        onReplay = vm::togglePause,
                        onPlayNextNow = vm::playNextNow,
                        onCancelAutoNext = vm::cancelAutoNext,
                        onNext = onNext,
                    )
                }
                if (chatVisible && !mini && chat.available != false) {
                    PlayerChat(
                        state = chat,
                        index = chatIndex,
                        query = chatQuery,
                        onQuery = { chatQuery = it },
                        user = chatUser,
                        onUser = { chatUser = it },
                        onSearchFocus = { searchFocused = it },
                        searchOpen = searchOpen,
                        onOpenSearch = { searchOpen = true },
                        onCloseSearch = {
                            searchOpen = false
                            focus.requestFocus()
                        },
                        onJump = { ms ->
                            poke()
                            // Chat can run longer than the video: do not seek past the end.
                            val last = playback.durationMs - 1_000L
                            vm.seekTo(if (last > 0) ms.coerceAtMost(last) else ms)
                        },
                        modifier = Modifier.width(CHAT_WIDTH).fillMaxHeight(),
                    )
                }
            }
            if (barsVisible) {
                ControlBar(
                    playback = playback,
                    watchedLive = state.vod?.let { watchedLiveOf(it)?.ranges }.orEmpty(),
                    seekStepMs = seekStepMs,
                    chatVisible = chatVisible,
                    chatAvailable = chat.available != false,
                    chatIndex = chatIndex,
                    mini = mini,
                    onToggleMini = onToggleMini,
                    onTogglePause = vm::togglePause,
                    onSeekBy = vm::seekBy,
                    onSeekTo = vm::seekTo,
                    onToggleMute = vm::toggleMute,
                    onVolume = vm::setVolume,
                    onToggleChat = ::toggleChat,
                    onHold = { barHeld = it },
                )
            }
        }
        // Anchor at the top right for the settings menu (opens as its own window over the video).
        Box(Modifier.align(Alignment.TopEnd).padding(top = 84.dp, end = 8.dp)) {
            SettingsMenu(
                expanded = settingsOpen,
                state = state,
                seekStepMs = seekStepMs,
                onDismiss = {
                    settingsOpen = false
                    focus.requestFocus()
                },
                onSpeed = vm::setSpeed,
                onSleep = vm::setSleepTimer,
                onAutoNext = vm::setAutoNextEnabled,
                onSeekStep = { sec ->
                    prefs.setSeekStepSec(sec)
                    seekStepMs = sec * 1_000L
                },
                normalizeVolume = normalizeVolume,
                onNormalizeVolume = { on ->
                    prefs.setNormalizeVolume(on)
                    normalizeVolume = on
                },
            )
        }
    }
}

/** Video or, while none is playing, the matching hint. The video surface stays (native window). */
@Composable
private fun VideoArea(
    state: PlayerUiState,
    playback: PlaybackState,
    player: VlcVideoPlayer?,
    onRetry: () -> Unit,
    onClose: () -> Unit,
    onReplay: () -> Unit,
    onPlayNextNow: () -> Unit,
    onCancelAutoNext: () -> Unit,
    onNext: (() -> Unit)?,
) {
    val showVideo = state.phase == PlayerPhase.Ready && !playback.ended && !playback.error
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (player != null) {
            // When hiding, only shrink, do not remove: libVLC still needs the native window.
            VideoSurface(player, if (showVideo) Modifier.fillMaxSize() else Modifier.size(1.dp).align(Alignment.TopStart))
        }
        if (!showVideo) {
            Column(
                modifier = Modifier.widthIn(max = 520.dp).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (val phase = state.phase) {
                    PlayerPhase.Claiming -> {
                        CircularProgressIndicator(color = Vault.Accent)
                        HintText("Requesting viewer slot …")
                    }
                    is PlayerPhase.Busy -> {
                        HintText(phase.message)
                        HintText("New attempt in ${phase.retryInSec} s", muted = true)
                        Button(onClick = onRetry) { Text("Try now") }
                    }
                    is PlayerPhase.Error -> {
                        HintText(phase.message)
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(onClick = onRetry) { Text("Try again") }
                            OutlinedButton(onClick = onClose) { Text("Close") }
                        }
                    }
                    PlayerPhase.Ready -> {
                        val autoNext = state.autoNext
                        when {
                            autoNext != null -> AutoNextCard(autoNext, onPlayNow = onPlayNextNow, onCancel = onCancelAutoNext)
                            playback.ended && !playback.endedEarly() -> {
                                HintText("Video ended")
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Button(onClick = onReplay) { Text("Watch again") }
                                    if (onNext != null) OutlinedButton(onClick = onNext) { Text("Next part") }
                                }
                            }
                            // Error is currently being checked (PlayerViewModel asks the server for the reason).
                            else -> CircularProgressIndicator(color = Vault.Accent)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HintText(text: String, muted: Boolean = false) {
    Text(
        text,
        color = if (muted) Vault.TextMuted else Vault.Text,
        fontSize = if (muted) 13.sp else 15.sp,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun PlayerChat(
    state: ChatUiState,
    index: ChatIndex?,
    query: String,
    onQuery: (String) -> Unit,
    user: String?,
    onUser: (String?) -> Unit,
    onSearchFocus: (Boolean) -> Unit,
    searchOpen: Boolean,
    onOpenSearch: () -> Unit,
    onCloseSearch: () -> Unit,
    onJump: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier.background(Vault.Surface)) {
        Box(Modifier.width(1.dp).fillMaxHeight().background(Vault.Border))
        SearchableChat(
            available = index != null,
            open = searchOpen,
            query = query,
            onOpen = onOpenSearch,
            onClose = onCloseSearch,
            onQuery = onQuery,
            onFocusChange = onSearchFocus,
            modifier = Modifier.fillMaxSize(),
        ) {
            val currentOnJump by rememberUpdatedState(onJump)
            val currentOnUser by rememberUpdatedState(onUser)
            val actions = remember {
                ChatActions(showUser = { currentOnUser(it) }, jumpTo = { currentOnJump(jumpPositionMs(it)) })
            }
            CompositionLocalProvider(LocalChatActions provides actions) {
                ChatWithUserCard(
                    Modifier.fillMaxSize(),
                    card = user?.let { name -> { handle -> ReplayUser(name, state, index, handle, onClose = { onUser(null) }) } },
                ) {
                    if (index != null && query.trim().length >= ChatIndex.MIN_QUERY) {
                        ChatSearchResults(index, query, onJump)
                    } else {
                        ChatPane(state = state)
                    }
                }
            }
        }
    }
}

/** User card in replay: all messages from the user in the VOD, as far as loaded. */
@Composable
private fun ReplayUser(user: String, state: ChatUiState, index: ChatIndex?, dragHandle: Modifier, onClose: () -> Unit) {
    val sample = index?.sampleOf(user)
        ?: remember(user) { state.messages.lastOrNull { !it.isNotice && it.user.equals(user, ignoreCase = true) } }
    val startAt = remember(user) { state.messages.lastOrNull()?.relSec }
    // Different user: start empty, otherwise the previous user's lines would briefly appear under the new name.
    val lines by key(user) {
        produceState<List<ChatLine>?>(null, index) {
            // Long replays have hundreds of thousands of lines: do not search on the UI thread.
            value = withContext(Dispatchers.Default) { index?.byUser(user).orEmpty() }
        }
    }
    ChatUserPanel(
        user = sample?.user ?: user,
        lines = lines.orEmpty(),
        loading = lines == null,
        incomplete = index != null && !index.complete,
        sample = sample,
        badges = state.badges,
        timeLabel = { formatPlayerTime((it * 1000).toLong()) },
        onClose = onClose,
        dragHandle = dragHandle,
        startAt = startAt,
        note = when {
            index == null -> " · chat still loading"
            index.complete -> " in this VOD"
            else -> " · searched ${index.loadedChunks}/${index.totalChunks}"
        },
    )
}

@Composable
private fun ControlBar(
    playback: PlaybackState,
    watchedLive: List<ClosedFloatingPointRange<Float>>,
    seekStepMs: Long,
    chatVisible: Boolean,
    chatAvailable: Boolean,
    chatIndex: ChatIndex?,
    mini: Boolean,
    onToggleMini: (() -> Unit)?,
    onTogglePause: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onSeekTo: (Long) -> Unit,
    onToggleMute: () -> Unit,
    onVolume: (Int) -> Unit,
    onToggleChat: () -> Unit,
    onHold: (Boolean) -> Unit,
) {
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val duration = playback.durationMs
    val fraction = dragFraction ?: if (duration > 0) (playback.positionMs.toFloat() / duration).coerceIn(0f, 1f) else 0f
    val shownPosition = dragFraction?.let { (it * duration).toLong() } ?: playback.positionMs
    // Chat activity above the timeline; grows with every loaded chat block.
    val activity by produceState<FloatArray?>(null, chatIndex, duration) {
        val index = chatIndex?.takeIf { it.loadedChunks > 0 && duration > 0 }
        value = withContext(Dispatchers.Default) { index?.density(duration / 1000.0, ACTIVITY_BUCKETS) }
    }
    PlayerControlBar(
        playback = playback,
        muted = playback.muted,
        chatVisible = chatVisible,
        chatAvailable = chatAvailable,
        mini = mini,
        onToggleMini = onToggleMini,
        onTogglePause = onTogglePause,
        onToggleMute = onToggleMute,
        onVolume = onVolume,
        onToggleChat = onToggleChat,
        onHold = onHold,
        timeline = {
            PlayerTimeline(
                fraction = fraction,
                enabled = duration > 0,
                activity = activity,
                watchedLive = watchedLive,
                onDrag = {
                    dragFraction = it
                    onHold(it != null)
                },
                onSeek = { if (duration > 0) onSeekTo((it * duration).toLong()) },
            )
        },
        skip = {
            SkipButton(forward = false, seconds = seekStepMs / 1000) { onSeekBy(-seekStepMs) }
            SkipButton(forward = true, seconds = seekStepMs / 1000) { onSeekBy(seekStepMs) }
        },
    ) { PlayerTime(shownPosition, duration) }
}

@Composable
private fun SettingsMenu(
    expanded: Boolean,
    state: PlayerUiState,
    seekStepMs: Long,
    onDismiss: () -> Unit,
    onSpeed: (PlaybackSpeed) -> Unit,
    onSleep: (SleepTimerOption) -> Unit,
    onAutoNext: (Boolean) -> Unit,
    onSeekStep: (Int) -> Unit,
    normalizeVolume: Boolean,
    onNormalizeVolume: (Boolean) -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        MenuTitle("Speed")
        PlaybackSpeed.entries.forEach { speed ->
            CheckItem(speed.label, speed == state.speed) { onSpeed(speed) }
        }
        HorizontalDivider()
        MenuTitle("Sleep-Timer")
        SleepTimerOption.entries.forEach { option ->
            CheckItem(option.label, option == state.sleepTimer.option) { onSleep(option) }
        }
        HorizontalDivider()
        MenuTitle("Seek step")
        PlayerPrefs.SEEK_STEPS.forEach { sec ->
            CheckItem("$sec seconds", sec * 1_000L == seekStepMs) { onSeekStep(sec) }
        }
        HorizontalDivider()
        DropdownMenuItem(
            text = { Text("Continue automatically", color = Vault.Text) },
            trailingIcon = { Checkbox(checked = state.autoNextEnabled, onCheckedChange = null) },
            onClick = { onAutoNext(!state.autoNextEnabled) },
        )
        DropdownMenuItem(
            text = {
                Column {
                    Text("Match volume", color = Vault.Text)
                    Text("from the next video", color = Vault.TextMuted, fontSize = 11.sp)
                }
            },
            trailingIcon = { Checkbox(checked = normalizeVolume, onCheckedChange = null) },
            onClick = { onNormalizeVolume(!normalizeVolume) },
        )
    }
}

@Composable
private fun MenuTitle(text: String) {
    Text(
        text,
        color = Vault.TextMuted,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

@Composable
private fun CheckItem(label: String, selected: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label, color = if (selected) Vault.AccentBright else Vault.Text) },
        trailingIcon = if (selected) {
            { Icon(VaultIcons.Check, contentDescription = "selected", tint = Vault.AccentBright) }
        } else {
            null
        },
        onClick = onClick,
    )
}
