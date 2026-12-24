package io.github.blackwellcode.streamvault.ui

import io.github.blackwellcode.streamvault.chat.ChatFilterPrefs
import io.github.blackwellcode.streamvault.chat.LocalChatFilter
import io.github.blackwellcode.streamvault.StreamVaultApp
import io.github.blackwellcode.streamvault.player.ClipUiState

import android.os.PowerManager
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import kotlinx.coroutines.delay
import io.github.blackwellcode.streamvault.chat.ChatIndex
import io.github.blackwellcode.streamvault.player.BackgroundPolicy
import io.github.blackwellcode.streamvault.player.endViewOf
import io.github.blackwellcode.streamvault.player.PlaybackSpeed
import io.github.blackwellcode.streamvault.player.PlayerPhase
import io.github.blackwellcode.streamvault.player.PlayerUiState
import io.github.blackwellcode.streamvault.player.PlayerViewModel
import io.github.blackwellcode.streamvault.player.SleepTimerOption
import io.github.blackwellcode.streamvault.player.SleepTimerState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider

/**
 * Video UI: PlayerView with its own control bar ([VodControlBar]), loading/busy indicator and error notice.
 * The player itself belongs to [PlayerViewModel]; this UI only displays it.
 * Portrait: video, info bar and chat stacked. Landscape (low landscape, wide from 840 dp):
 * video fullscreen, chat transparent over it or hidden depending on [ChatMode].
 */
@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    vm: PlayerViewModel,
    onClose: () -> Unit,
    onLoggedOut: () -> Unit,
    onPrev: (() -> Unit)? = null,
    onNext: (() -> Unit)? = null,
) {
    val state by vm.state.collectAsState()
    val chat by vm.chat.collectAsState()
    val chatIndex by vm.chatIndex.collectAsState()
    val normalizeVolume by vm.normalizeVolume.collectAsState()
    // No early return: otherwise the number of remember/effect calls changes between compositions.
    val vod = state.vod
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    var controlsWanted by remember { mutableStateOf(true) }
    var touchTick by remember { mutableIntStateOf(0) }
    var timelineHeld by remember { mutableStateOf(false) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    val inPip by rememberInPip(activity)
    val currentInPip by rememberUpdatedState(inPip)
    val chatModeStore = remember(context) { ChatModeStore(context) }
    var modeLow by remember { mutableStateOf(chatModeStore.get(ChatModeSlot.LowLandscape)) }
    var modeWide by remember { mutableStateOf(chatModeStore.get(ChatModeSlot.Wide)) }
    val chatUi = rememberReplayChatState(vod?.let { "${it.channel}/${it.name}" })
    val chatFilterPrefs = remember(context) { (context.applicationContext as StreamVaultApp).chatFilter }
    val chatFilter by chatFilterPrefs.state.collectAsState()
    val videoZoom = rememberVideoZoom(chatModeStore)
    val chatStyle = rememberChatStyle()
    val seekStepStore = remember(context) { SeekStepStore(context) }
    val clips = remember(context) { (context.applicationContext as StreamVaultApp).clips }
    val clipState by clips.state.collectAsState()
    val haptic = LocalHapticFeedback.current
    val onClip: () -> Unit = {
        state.vod?.let { v ->
            haptic.performHapticFeedback(HapticFeedbackType.Confirm)
            clips.clipVod(v.channel, v.name, (vm.player?.currentPosition ?: 0L) / 1000.0)
        }
    }
    var seekStep by remember { mutableStateOf(seekStepStore.get()) }
    var locked by rememberSaveable { mutableStateOf(false) }
    var lockBackTick by remember { mutableStateOf(0) }

    // Pause/sound control the existing Media3 instance; state comes back via Player.Listener.
    val player = vm.player
    var isPlaying by remember { mutableStateOf(false) }
    var volume by remember { mutableStateOf(1f) }
    // Unlike isPlaying, also true while buffering: the bar should not pop up every time then.
    var playRequested by remember { mutableStateOf(false) }
    DisposableEffect(player) {
        if (player == null) {
            isPlaying = false
            playRequested = false
            volume = 1f
            onDispose { }
        } else {
            isPlaying = player.isPlaying
            playRequested = !Util.shouldShowPlayButton(player)
            volume = player.volume
            val listener = object : Player.Listener {
                override fun onIsPlayingChanged(playing: Boolean) {
                    isPlaying = playing
                }

                override fun onEvents(source: Player, events: Player.Events) {
                    playRequested = !Util.shouldShowPlayButton(source)
                }

                override fun onVolumeChanged(newVolume: Float) {
                    volume = newVolume
                }
            }
            player.addListener(listener)
            onDispose { player.removeListener(listener) }
        }
    }

    // No controls during the countdown: otherwise the card would lie over timeline and buttons.
    val controlsVisible by remember { derivedStateOf { controlsWanted && !inPip && !locked && state.autoNext == null } }
    val autoHide = controlsAutoHide(playRequested, timelineHeld, settingsOpen)
    LaunchedEffect(controlsVisible, touchTick, autoHide) {
        if (controlsVisible && autoHide) {
            delay(CONTROLS_TIMEOUT_MS)
            controlsWanted = false
        }
    }
    // Paused (also from outside, e.g. headphones unplugged) or ended: show controls again.
    LaunchedEffect(playRequested) { if (!playRequested) controlsWanted = true }

    BackHandler(enabled = locked) { lockBackTick++ }
    BackHandler(enabled = !locked) { onClose() }

    LaunchedEffect(state.loggedOut) {
        if (state.loggedOut) onLoggedOut()
    }

    // ON_STOP keeps audio playing in the background; with screen off, PiP also keeps playing.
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
    // Wide from 840 dp width (inner display landscape): fullscreen video like low landscape.
    val wideLandscape = layout == WindowLayout.Wide && configuration.screenWidthDp >= 840
    val slot: ChatModeSlot? = when {
        layout == WindowLayout.LowLandscape -> ChatModeSlot.LowLandscape
        wideLandscape -> ChatModeSlot.Wide
        else -> null
    }
    val chatMode: ChatMode? = when (slot) {
        ChatModeSlot.LowLandscape -> modeLow
        ChatModeSlot.Wide -> modeWide
        null -> null
    }
    // Landscape (both displays): video always fullscreen without system bars.
    val fullscreen = slot != null
    val currentSlot by rememberUpdatedState(slot)
    val currentChatMode by rememberUpdatedState(chatMode)
    val onChatMode: (ChatMode) -> Unit = remember(chatModeStore) {
        { mode ->
            when (currentSlot) {
                ChatModeSlot.LowLandscape -> modeLow = mode
                ChatModeSlot.Wide -> modeWide = mode
                null -> Unit
            }
            currentSlot?.let { chatModeStore.set(it, mode) }
        }
    }
    val onToggleChat: () -> Unit = remember(onChatMode) {
        { currentChatMode?.let { onChatMode(it.toggled()) } }
    }

    val currentChatUi by rememberUpdatedState(chatUi)
    val currentChatAvailable by rememberUpdatedState(chat.available == true)

    FullscreenSystemBarsEffect(activity, fullscreen)
    AutoPipEffect(activity, isPlaying)

    val onToggleMute: () -> Unit = { vm.player?.let { p -> p.volume = if (p.volume > 0f) 0f else 1f } }
    val currentOnClose by rememberUpdatedState(onClose)
    val sleepActive = state.sleepTimer.buttonLabel() != null

    // One and the same video surface moves between the layouts (chat on/off, rotation, picture-in-picture),
    // without PlayerView being recreated. Delegated states are read fresh when executed.
    val video = remember {
        movableContentOf { m: Modifier, overlay: Boolean ->
            VideoBox(
                modifier = m,
                vm = vm,
                state = state,
                isPlaying = isPlaying,
                inPip = inPip,
                controlsVisible = controlsVisible,
                playRequested = playRequested,
                muted = volume <= 0f,
                onToggleMute = onToggleMute,
                chatIndex = chatIndex,
                onTap = {
                    // No bar shows during the countdown; a tap should not hide it afterwards.
                    if (state.autoNext == null) {
                        controlsWanted = !controlsWanted
                        touchTick++
                    }
                },
                onTouch = { touchTick++ },
                onHold = { timelineHeld = it },
                // Fill only in landscape, where the video has the whole screen.
                fillAvailable = currentChatMode != null,
                // The overlay chat lies on the right over the video: countdown card then on the left.
                chatOverlayShown = overlay && currentChatMode == ChatMode.Overlay,
                chatStyleWidth = chatStyle.style.width,
                seekStepMs = seekStep.ms,
                locked = locked,
                zoom = videoZoom.zoom,
                onZoomChange = videoZoom::onChange,
                onClose = { currentOnClose() },
                topBar = {
                    val currentVod = state.vod
                    if (currentVod != null && overlay) {
                        PlayerTopBar(
                            name = currentVod.channel,
                            onClose = { currentOnClose() },
                            fill = videoZoom.zoom > 0f,
                            fillAvailable = currentChatMode != null,
                            onToggleFill = videoZoom::toggle,
                            onEnterPip = { activity?.enterPip() },
                            sleepActive = state.sleepTimer.buttonLabel() != null,
                            onOpenSettings = { settingsOpen = true },
                            chatShown = currentChatMode == ChatMode.Overlay,
                            onToggleChat = onToggleChat,
                            onSearchChat = if (currentChatAvailable) {
                                {
                                    currentChatUi.user = null
                                    currentChatUi.searchOpen = true
                                    if (currentChatMode == ChatMode.Off) onChatMode(ChatMode.Overlay)
                                }
                            } else {
                                null
                            },
                            onClip = onClip,
                            clipBusy = clipState is ClipUiState.Working,
                            status = PlayerStatus(watchedSec = watchedLiveOf(currentVod)?.watchedSec ?: 0L),
                        )
                    }
                },
            )
        }
    }
    CompositionLocalProvider(
        LocalChatStyle provides chatStyle.style,
        LocalChatFilter provides chatFilter,
        LocalHideChatUser provides chatFilterPrefs::setUserHidden,
    ) {
    // Empty pointerInput: taps on empty areas must not reach the library underneath.
    Box(modifier = Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {}) {
        when {
            inPip -> video(Modifier.fillMaxSize(), false)

            // Landscape without chat: video fullscreen.
            chatMode == ChatMode.Off -> video(Modifier.fillMaxSize(), true)

            // Landscape with chat over the video.
            chatMode == ChatMode.Overlay -> Box(modifier = Modifier.fillMaxSize()) {
                video(Modifier.fillMaxSize(), true)
                OverlayChatFrame(controlsVisible = controlsVisible, barHeight = VOD_BAR_HEIGHT) { frame ->
                    ReplayChat(
                        state = chat,
                        index = chatIndex,
                        ui = chatUi,
                        durationSec = (vod?.durationSec ?: 0L).toDouble(),
                        onNeedIndex = vm::requestChatIndex,
                        onJump = vm::jumpTo,
                        backEnabled = !locked,
                        modifier = frame.imePadding(),
                        overlay = true,
                    )
                }
            }

            // Narrow or Wide < 840: video, info bar, chat stacked.
            else -> Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
                video(Modifier.fillMaxWidth().aspectRatio(16f / 9f), false)
                if (vod != null) {
                    PlayerInfoBar(
                        name = vod.channel,
                        title = vod.title,
                        // Channel here too: in the header there is hardly room for the name next to seven icons.
                        meta = listOf(MetaPart(vod.channel, highlight = true)) + playerMetaParts(vod.category, formatRecordedTs(vod.recordedTs)),
                        muted = volume <= 0f,
                        sleepActive = sleepActive,
                        onBack = { currentOnClose() },
                        onToggleMute = onToggleMute,
                        onEnterPip = { activity?.enterPip() },
                        onOpenSettings = { settingsOpen = true },
                        onPrev = onPrev,
                        onNext = onNext,
                        onClip = onClip,
                        clipBusy = clipState is ClipUiState.Working,
                        status = PlayerStatus(watchedSec = watchedLiveOf(vod)?.watchedSec ?: 0L),
                    )
                }
                PlayerChat(modifier = Modifier.weight(1f).fillMaxWidth().navigationBarsPadding().imePadding()) {
                    ReplayChat(
                        state = chat,
                        index = chatIndex,
                        ui = chatUi,
                        durationSec = (vod?.durationSec ?: 0L).toDouble(),
                        onNeedIndex = vm::requestChatIndex,
                        onJump = vm::jumpTo,
                        backEnabled = !locked,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        // Lock lies over everything (also info bar and chat in portrait).
        ClipFeedback(
            Modifier.align(Alignment.BottomCenter).padding(bottom = if (fullscreen && controlsVisible) VOD_BAR_HEIGHT else 0.dp),
            visible = !inPip && !locked,
        )
        if (!inPip) PlayerLockOverlay(locked, { locked = false }, lockBackTick)
    }
    }

    if (settingsOpen) {
        PlayerSettingsSheet(
            speed = state.speed,
            sleepTimer = state.sleepTimer,
            onSpeed = vm::setSpeed,
            onSleep = vm::setSleepTimer,
            sleepOptions = SleepTimerOption.entries,
            onDismiss = { settingsOpen = false },
            autoNextEnabled = state.autoNextEnabled,
            onAutoNext = vm::setAutoNextEnabled,
            normalizeVolume = normalizeVolume,
            onNormalizeVolume = vm::setNormalizeVolume,
            chatStyle = chatStyle.style,
            onChatStyle = chatStyle::update,
            chatFilter = chatFilterPrefs,
            seekStep = seekStep,
            onSeekStep = { seekStep = it; seekStepStore.set(it) },
            onLock = { settingsOpen = false; lockBackTick = 0; locked = true },
        )
    }
}

/** Chat below the video (portrait), a divider line at the top. */
@Composable
private fun PlayerChat(
    modifier: Modifier = Modifier,
    chat: @Composable () -> Unit,
) {
    Box(modifier = modifier) {
        chat()
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(1.dp)
                .background(Vault.Border),
        )
    }
}

/**
 * Player settings sheet: speed and sleep timer as rows of chips.
 * The content scrolls so both sections remain reachable in landscape on small displays.
 */
@kotlin.OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun PlayerSettingsSheet(
    speed: PlaybackSpeed?,
    sleepTimer: SleepTimerState,
    onSpeed: (PlaybackSpeed) -> Unit,
    onSleep: (SleepTimerOption) -> Unit,
    onDismiss: () -> Unit,
    sleepOptions: List<SleepTimerOption>,
    autoNextEnabled: Boolean? = null,
    onAutoNext: (Boolean) -> Unit = {},
    normalizeVolume: Boolean? = null,
    onNormalizeVolume: (Boolean) -> Unit = {},
    chatStyle: ChatStyle? = null,
    onChatStyle: (ChatStyle) -> Unit = {},
    chatFilter: ChatFilterPrefs? = null,
    seekStep: SeekStep? = null,
    onSeekStep: (SeekStep) -> Unit = {},
    onLock: (() -> Unit)? = null,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Vault.Surface,
        contentColor = Vault.Text,
        dragHandle = { BottomSheetDefaults.DragHandle(color = Vault.Border) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        ) {
            if (speed != null) {
                SheetSectionTitle("Speed")
                FlowRow(
                    modifier = Modifier.fillMaxWidth().selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PlaybackSpeed.entries.forEach { option ->
                        SheetChip(
                            label = option.label,
                            selected = option == speed,
                            onClick = { onSpeed(option) },
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
            val remaining = if (sleepTimer.option.durationMs != null) sleepTimer.buttonLabel() else null
            SheetSectionTitle("Sleep-Timer", detail = remaining?.let { "$it left" })
            FlowRow(
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                sleepOptions.forEach { option ->
                    SheetChip(
                        label = sleepChipLabel(option),
                        selected = option == sleepTimer.option,
                        onClick = { onSleep(option) },
                    )
                }
            }
            if (autoNextEnabled != null) {
                Spacer(Modifier.height(16.dp))
                SheetSectionTitle("Continue automatically")
                FlowRow(
                    modifier = Modifier.fillMaxWidth().selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(true to "An", false to "Off").forEach { (enabled, label) ->
                        SheetChip(label, autoNextEnabled == enabled) { onAutoNext(enabled) }
                    }
                }
            }
            if (normalizeVolume != null) {
                SheetChoice("Normalize volume", listOf(true, false), normalizeVolume, { if (it) "On" else "Off" }, onNormalizeVolume)
            }
            if (chatStyle != null) {
                SheetChoice("Chat font", ChatFontSize.entries, chatStyle.font, { it.label }) {
                    onChatStyle(chatStyle.copy(font = it))
                }
                SheetChoice("Chat background", ChatBackground.entries, chatStyle.background, { it.label }) {
                    onChatStyle(chatStyle.copy(background = it))
                }
                SheetChoice("Chat width", ChatWidth.entries, chatStyle.width, { it.label }) {
                    onChatStyle(chatStyle.copy(width = it))
                }
            }
            if (chatFilter != null) ChatFilterSettings(chatFilter)
            if (seekStep != null) {
                SheetChoice("Seek distance", SeekStep.entries, seekStep, { it.label }, onSeekStep)
            }
            if (onLock != null) {
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(24.dp))
                        .background(Vault.SurfaceElevated).border(1.dp, Vault.Border, RoundedCornerShape(24.dp))
                        .clickable(role = Role.Button, onClick = onLock).padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(VaultIcons.Lock, contentDescription = null, tint = Vault.Text)
                    Spacer(Modifier.width(10.dp))
                    Text("Lock screen", color = Vault.Text, fontSize = 14.sp)
                }
            }
        }
    }
}

/** Chat filter: hide bots and users, highlight words. */
@Composable
internal fun ChatFilterSettings(prefs: ChatFilterPrefs) {
    val filter by prefs.state.collectAsState()
    // Keep inputs raw so commas and spaces do not disappear while typing; cleaned values are saved.
    var highlightRaw by remember { mutableStateOf(filter.highlightWords.joinToString(", ")) }
    var hiddenRaw by remember { mutableStateOf(filter.hiddenUsers.sorted().joinToString(", ")) }
    SheetChoice("Chat bots", listOf(false, true), filter.hideBots, { if (it) "Hide" else "Show" }, prefs::setHideBots)
    SheetChoice("Chat commands (!…)", listOf(false, true), filter.hideCommands, { if (it) "Hide" else "Show" }, prefs::setHideCommands)
    Spacer(Modifier.height(16.dp))
    SheetSectionTitle("Chat filter")
    OutlinedTextField(
        value = highlightRaw,
        onValueChange = {
            highlightRaw = it
            prefs.setHighlightWords(it)
        },
        label = { Text("Highlight words (comma-separated)") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        value = hiddenRaw,
        onValueChange = {
            hiddenRaw = it
            prefs.setHiddenUsers(it)
        },
        label = { Text("Hide users (comma-separated)") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** Short chip label; the enum labels stay unchanged for announcements and tests. */
internal fun sleepChipLabel(option: SleepTimerOption): String = when (option) {
    SleepTimerOption.Off -> "Off"
    SleepTimerOption.Min15 -> "15 min"
    SleepTimerOption.Min30 -> "30 min"
    SleepTimerOption.Min60 -> "60 min"
    SleepTimerOption.EndOfVideo -> "End of video"
}

/** Section with title and a row of chips for a selection from [options]. */
@Composable
internal fun <T> SheetChoice(
    title: String,
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
) {
    Spacer(Modifier.height(16.dp))
    SheetSectionTitle(title)
    FlowRow(
        modifier = Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { option -> SheetChip(label(option), option == selected) { onSelect(option) } }
    }
}

@Composable
private fun SheetSectionTitle(text: String, detail: String? = null) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            color = Vault.Text2,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        if (detail != null) {
            Text(detail, color = Vault.TextMuted, fontSize = 12.sp)
        }
    }
}

/** Selection chip: 48 dp high, active in accent colour, otherwise dark with a thin border. */
@Composable
private fun SheetChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Box(
        modifier = Modifier
            .height(48.dp)
            .clip(shape)
            .background(if (selected) Vault.Accent else Vault.SurfaceElevated)
            .border(1.dp, if (selected) Vault.Accent else Vault.Border, shape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) Color.White else Vault.Text2,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun VideoBox(
    modifier: Modifier,
    vm: PlayerViewModel,
    state: PlayerUiState,
    isPlaying: Boolean,
    inPip: Boolean,
    controlsVisible: Boolean,
    playRequested: Boolean,
    muted: Boolean,
    onToggleMute: () -> Unit,
    chatIndex: ChatIndex?,
    onTap: () -> Unit,
    onTouch: () -> Unit,
    onHold: (Boolean) -> Unit,
    fillAvailable: Boolean,
    chatOverlayShown: Boolean,
    chatStyleWidth: ChatWidth,
    seekStepMs: Long,
    locked: Boolean,
    zoom: Float,
    onZoomChange: (Float, Boolean) -> Unit,
    onClose: () -> Unit,
    topBar: @Composable () -> Unit,
) {
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnZoomChange by rememberUpdatedState(onZoomChange)
    val context = LocalContext.current
    val window = remember(context) { context.findActivity()?.window }
    val feedback = remember { GestureFeedbackState() }
    ResetBrightnessEffect(window)
    BoxWithConstraints(modifier = modifier.background(Color.Black)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                inflatePlayerView(ctx).apply {
                    useController = false
                    setPlayer(vm.player)
                    // Tap, double tap (±10 s), swipe (brightness/volume), pinch (zoom).
                    val gestures = PlayerGestureListener(
                        ctx,
                        this,
                        { vm.player },
                        { window },
                        feedback,
                        onZoomChange = { z, final -> currentOnZoomChange(z, final) },
                    )
                    gestures.holdSpeedEnabled = true
                    setOnTouchListener(gestures)
                    tag = gestures
                    setOnClickListener { currentOnTap() }
                }
            },
            update = { view ->
                view.syncKeepScreenOn(isPlaying)
                (view.tag as? PlayerGestureListener)?.let { gestures ->
                    gestures.enabled = !locked && !inPip
                    gestures.seekStepMs = seekStepMs
                    gestures.zoomEnabled = fillAvailable && !inPip
                    if (gestures.zoom != zoom) gestures.zoom = zoom
                }
                // Reconcile on every state change; after close(), vm.player is null.
                state.phase
                if (view.player !== vm.player) view.player = vm.player
            },
            onRelease = { view ->
                (view.tag as? PlayerGestureListener)?.endHoldSpeed()
                view.player = null
            },
        )

        BufferingIndicator(vm.player, Modifier.align(Alignment.Center))
        if (!inPip) GestureFeedback(feedback)

        if (!inPip) state.autoNext?.let { countdown ->
            AutoNextCard(
                state = countdown,
                onPlayNow = vm::playNextNow,
                onCancel = vm::cancelAutoNext,
                modifier = Modifier
                    .align(if (chatOverlayShown) Alignment.BottomStart else Alignment.BottomEnd)
                    .padding(16.dp)
                    .widthIn(max = autoNextCardMaxWidth(maxWidth, if (chatOverlayShown) overlayChatWidth(maxWidth, chatStyleWidth) else null)),
            )
        }

        val nextPart by vm.nextPart.collectAsState()
        val endView = if (inPip || locked) null else endViewOf(state, nextPart != null)
        if (endView != null) {
            // Between the header and the control bar, next to the overlay chat: the seek bar stays usable.
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .padding(
                        start = 8.dp,
                        top = if (fillAvailable) 64.dp else 0.dp,
                        end = if (chatOverlayShown) overlayChatWidth(maxWidth, chatStyleWidth) + 16.dp else 8.dp,
                        bottom = VOD_BAR_HEIGHT,
                    ),
            ) { EndCard(endView, onReplay = vm::replay, onNext = vm::playNextPart) }
        }

        if (controlsVisible) {
            topBar()
            VodControlBar(
                player = vm.player,
                playing = playRequested,
                // In portrait, the audio is in the info bar.
                muted = if (fillAvailable) muted else null,
                fullscreen = fillAvailable,
                seekStepMs = seekStepMs,
                chatIndex = chatIndex,
                marks = state.vod?.let { watchedLiveOf(it) }?.ranges.orEmpty(),
                onToggleMute = onToggleMute,
                onTouch = onTouch,
                onHold = onHold,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }

        // The last target remains for hiding.
        var lastUndoMs by remember { mutableStateOf(0L) }
        state.undoJumpMs?.let { lastUndoMs = it }
        AnimatedVisibility(
            visible = state.undoJumpMs != null && endView == null && !inPip && !locked,
            enter = fadeIn(),
            exit = fadeOut(),
            // Below the header; timeline and countdown are at the bottom, overlay chat on the right.
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 12.dp, top = if (fillAvailable) 64.dp else 12.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .height(48.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color.Black.copy(alpha = 0.7f))
                    .clickable(role = Role.Button, onClick = vm::undoJump)
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .padding(horizontal = 18.dp),
            ) {
                Text(
                    "Back to ${formatDuration(lastUndoMs / 1_000)}",
                    color = Vault.AccentBright,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        if (!inPip) {
            when (val phase = state.phase) {
                PlayerPhase.Claiming -> CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.Center),
                    color = Color.White,
                )

                is PlayerPhase.Busy -> PlayerOverlayCard(modifier = Modifier.align(Alignment.Center)) {
                    Text(phase.message, color = Color.White, fontSize = 13.sp, lineHeight = 17.sp, textAlign = TextAlign.Center)
                    TextButton(onClick = vm::toggleStartWhenGranted) {
                        Text(
                            if (state.startsWhenGranted) "Then starts automatically · change" else "Then stays paused · change",
                            color = Color.White,
                            fontSize = 13.sp,
                        )
                    }
                    Button(onClick = vm::retry) { Text("Try now (${phase.retryInSec} s)") }
                }

                is PlayerPhase.Error -> PlayerOverlayCard(modifier = Modifier.align(Alignment.Center)) {
                    Text(phase.message, color = Color.White)
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = vm::retry) { Text("Try again") }
                        OutlinedButton(onClick = onClose) { Text("Close") }
                    }
                }

                PlayerPhase.Ready -> Unit
            }
        }
    }
}
