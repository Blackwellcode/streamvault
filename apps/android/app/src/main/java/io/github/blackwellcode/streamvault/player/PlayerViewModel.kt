package io.github.blackwellcode.streamvault.player

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import io.github.blackwellcode.streamvault.StreamVaultApp
import io.github.blackwellcode.streamvault.live.StreamerPictures
import android.os.SystemClock
import io.github.blackwellcode.streamvault.data.ApiResult
import io.github.blackwellcode.streamvault.chat.ChatIndex
import io.github.blackwellcode.streamvault.data.ChatBadges
import io.github.blackwellcode.streamvault.data.ChatMessage
import io.github.blackwellcode.streamvault.data.ChatMeta
import io.github.blackwellcode.streamvault.data.ChatTimeline
import io.github.blackwellcode.streamvault.data.StreamVaultClient
import io.github.blackwellcode.streamvault.data.ProgressResult
import io.github.blackwellcode.streamvault.data.SlotResult
import io.github.blackwellcode.streamvault.data.Vod

/** What the player is currently doing; the UI shows video, a loading indicator or a message depending on the phase. */
sealed interface PlayerPhase {
    /** Slot is being requested. */
    data object Claiming : PlayerPhase
    data object Ready : PlayerPhase

    /** All viewer slots taken; automatic retry in [retryInSec] seconds. */
    data class Busy(val message: String, val retryInSec: Int) : PlayerPhase
    data class Error(val message: String) : PlayerPhase
}

/** Chat replay next to the video. */
data class ChatUiState(
    /** null = still being checked, false = this VOD has no chat. */
    val available: Boolean? = null,
    /** Visible messages up to the current video position, oldest first. */
    val messages: List<ChatMessage> = emptyList(),
    /** Badge images of the channel and the global ones; empty = placeholder tiles. */
    val badges: ChatBadges = ChatBadges.Empty,
    val error: String? = null,
    /** true once the messages for the current position have been calculated (loading done). */
    val loaded: Boolean = false,
)

data class PlayerUiState(
    val vod: Vod? = null,
    val phase: PlayerPhase = PlayerPhase.Claiming,
    /** While waiting for a slot: the video then starts by itself. */
    val startsWhenGranted: Boolean = true,
    /** Session expired: the UI closes the player and shows sign-in. */
    val loggedOut: Boolean = false,
    /** Selected playback speed; also applies to newly created players. */
    val speed: PlaybackSpeed = PlaybackSpeed.Normal,
    val autoNextEnabled: Boolean = true,
    val autoNext: AutoNextState? = null,
    /** Selection and remaining time of the sleep timer. */
    val sleepTimer: SleepTimerState = SleepTimerState.Off,
    /** Position before the last long jump, while it can still be returned to. */
    val undoJumpMs: Long? = null,
    /** The VOD has ended and no automatic change is coming up. */
    val ended: Boolean = false,
)

/**
 * Holds ExoPlayer and the server's viewer slot.
 * Flow: request slot → play → heartbeat every `heartbeat_sec` seconds,
 * while the app is visible. Invisible (ON_STOP): pause and release the slot.
 */
@OptIn(UnstableApi::class)
class PlayerViewModel(app: Application) : AndroidViewModel(app) {

    private val client: StreamVaultClient = (app as StreamVaultApp).client
    private val positions = PositionStore(app)
    private val resumeMeta = ResumeMeta(app)

    /** Most recently remembered VOD for "Continue watching"; avoids writing on every save. */
    private var rememberedKey: String? = null
    private val speedStore = PlaybackSpeedStore(app)
    private val autoNextStore = AutoNextStore(app)
    private var autoNextEnabled = autoNextStore.isEnabled()

    private val levelingSetting = (app as StreamVaultApp).volumeLeveling

    /** Switch “Normalize volume”; also applies to live streams. */
    val normalizeVolume: StateFlow<Boolean> = levelingSetting.enabled
    private val leveling = PlayerLeveling(viewModelScope, levelingSetting.enabled)

    /** Saved speed; new players start with it. */
    private var speed: PlaybackSpeed = speedStore.get()

    private val _state = MutableStateFlow(PlayerUiState(speed = speed, autoNextEnabled = autoNextEnabled))
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private val _chat = MutableStateFlow(ChatUiState())
    val chat: StateFlow<ChatUiState> = _chat.asStateFlow()

    private val _chatIndex = MutableStateFlow<ChatIndex?>(null)

    /** Full text of the chat replay for search and user card; null until [requestChatIndex] requests it. */
    val chatIndex: StateFlow<ChatIndex?> = _chatIndex.asStateFlow()
    private val chatIndexWanted = MutableStateFlow(false)
    private var chatJob: Job? = null
    private val _nextPart = MutableStateFlow<Vod?>(null)

    /** The next VOD of the channel in time; null = none. */
    val nextPart: StateFlow<Vod?> = _nextPart.asStateFlow()

    /** Player still holds the previous part's media: do not save a position for the new part. */
    private var mediaStale = false

    private val endFlow = EndFlow(viewModelScope, _state, { player?.playbackState }, { mediaStale }, ::openNext)

    /** For the UI (PlayerView); null while no VOD is open. */
    var player: ExoPlayer? = null
        private set

    /** Should the video play once the slot is granted? Applies to the latest [claimAndPlay]. */
    private var playWhenGranted = true
        set(value) {
            field = value
            _state.update { it.copy(startsWhenGranted = value) }
        }

    /** While waiting for a slot: switch between starting automatically and staying paused. */
    fun toggleStartWhenGranted() {
        playWhenGranted = !playWhenGranted
    }

    /**
     * Sleep timer in the ViewModel scope; the interface controls the current player
     * (volume for fading out, pause at the end).
     */
    private val sleepTimer = SleepTimer(
        scope = viewModelScope,
        target = object : SleepTimerTarget {
            override var volume: Float
                get() = this@PlayerViewModel.player?.volume ?: 1f
                set(value) {
                    this@PlayerViewModel.player?.volume = value
                }

            override fun pause() {
                // Sleep timer expired: do not start the next part either.
                cancelAutoNext()
                // Still waiting for the slot: do not start by itself afterwards.
                playWhenGranted = false
                this@PlayerViewModel.player?.pause()
            }
        },
    )

    init {
        viewModelScope.launch {
            sleepTimer.state.collect { timer -> _state.update { it.copy(sleepTimer = timer) } }
        }
    }

    private var slotJob: Job? = null
    private var visible = true
    private var background = false
    private var pauseReleaseJob: Job? = null
    private var holdsSlot = false

    private val jumpUndo = JumpUndo()
    private var undoJumpJob: Job? = null

    /** Its own jump back is currently running and does not itself count as a jump. */
    private var undoing = false

    /** Turns off the video track after a while of background audio. */
    private var backgroundVideoJob: Job? = null

    /** Running retry after a network error; null = none. */
    private var networkRetryJob: Job? = null

    /** Network error retries of the current media; counter only resets after stable playback. */
    private val networkRetry = NetworkRetry()

    /** Slot request underway: release even on cancellation, the server may have already assigned it. */
    /** Running slot requests; a counter because a cancelled one only ends after the next one starts. */
    private var claimsInFlight = 0

    /** Repeated 429 from /media despite an assigned slot; limits the loop of getting a slot ↔ 429. */
    private var mediaBusyStreak = 0

    /** Time of the last upload (elapsedRealtime) for [ProgressThrottle]; 0 = never yet. */
    private var lastProgressSentMs = 0L

    /** VOD (`channel/file`) and position of the last upload; allows resetting after jumping back to the start. */
    private var lastSentKey: String? = null
    private var lastSentPositionMs = 0L

    private val listener = object : Player.Listener {
        override fun onPlayerError(error: PlaybackException) = handlePlayerError(error)

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                pauseReleaseJob?.cancel()
                if (!holdsSlot && slotJob?.isActive != true) {
                    if (!visible) {
                        // Play from the notification after the slot was released: only play after assignment.
                        player?.pause()
                        background = true
                    }
                    claimAndPlay(startPlayback = true)
                } else if (!holdsSlot) {
                    // Still waiting: do not play without a slot, but remember the wish.
                    player?.pause()
                    playWhenGranted = true
                }
            } else {
                // Send immediately only on a real pause; buffering and seeking (playWhenReady stays true) are throttled.
                savePosition(force = player?.playWhenReady == false)
                // In the background every stall (pause, error, constant buffering) is limited: afterwards the slot is freed.
                if (background && holdsSlot) {
                    pauseReleaseJob?.cancel()
                    pauseReleaseJob = viewModelScope.launch {
                        delay(BackgroundPolicy.PAUSE_RELEASE_MS)
                        if (player?.isPlaying != true) {
                            slotJob?.cancel()
                            player?.pause()
                            savePosition(force = true)
                            releaseSlot()
                            background = false
                        }
                    }
                }
            }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            if (reason != Player.DISCONTINUITY_REASON_SEEK || undoing || mediaStale) return
            if (oldPosition.mediaItem?.mediaId != newPosition.mediaItem?.mediaId) return
            val now = SystemClock.elapsedRealtime()
            val target = jumpUndo.onJump(oldPosition.positionMs, newPosition.positionMs, now)
            undoJumpJob?.cancel()
            _state.update { it.copy(undoJumpMs = target) }
            if (target != null) {
                undoJumpJob = viewModelScope.launch {
                    delay(jumpUndo.remainingMs(now))
                    clearUndoJump()
                }
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_READY -> {
                    mediaBusyStreak = 0
                    // Playback ready: start the stability window; the network error counter only resets
                    // after 10 s without a new error (see [NetworkRetry]).
                    networkRetry.onReady(SystemClock.elapsedRealtime())
                }
                Player.STATE_ENDED -> {
                    val wasBackground = background
                    // Sleep timer "End of video" or a minute timer when fading out: stop here.
                    val stopHere = sleepTimer.state.value.option == SleepTimerOption.EndOfVideo ||
                        sleepTimer.state.value.fadingOut
                    pauseReleaseJob?.cancel()
                    background = false
                    sleepTimer.onVideoEnded()
                    slotJob?.cancel()
                    savePosition(force = true)
                    releaseSlot()
                    endFlow.onEnded(_nextPart.value, stopHere, wasBackground)
                }
                else -> cancelAutoNext()
            }
        }
    }

    fun open(vod: Vod) {
        cancelAutoNext()
        if (_state.value.vod?.let { it.channel == vod.channel && it.name == vod.name } == true) return
        // Different VOD: "End of video" only applies to the previous VOD; a minute timer keeps running,
        // so that the next video also stops when falling asleep.
        sleepTimer.resetEndOfVideo()
        release(keepSleepTimer = true)
        _state.value = PlayerUiState(
            vod = vod,
            phase = PlayerPhase.Claiming,
            speed = speed,
            autoNextEnabled = autoNextEnabled,
            sleepTimer = sleepTimer.state.value,
        )
        claimAndPlay(startPlayback = true)
        startChat(vod)
    }

    fun close() = release(keepSleepTimer = false)

    private fun release(keepSleepTimer: Boolean) {
        cancelAutoNext()
        clearUndoJump()
        backgroundVideoJob?.cancel()
        pauseReleaseJob?.cancel()
        networkRetryJob?.cancel()
        networkRetryJob = null
        networkRetry.reset()
        background = false
        slotJob?.cancel()
        chatJob?.cancel()
        if (!keepSleepTimer) sleepTimer.cancel()
        resetChat()
        savePosition(force = true)
        rememberedKey = null
        player?.shutDown(leveling, listener)
        player = null
        mediaStale = false
        releaseSlot()
        _state.value = PlayerUiState(speed = speed, autoNextEnabled = autoNextEnabled, sleepTimer = sleepTimer.state.value)
    }

    fun setNextPart(vod: Vod?) { _nextPart.value = vod }

    fun setNormalizeVolume(on: Boolean) = levelingSetting.setEnabled(on)

    fun setAutoNextEnabled(enabled: Boolean) {
        autoNextEnabled = enabled
        autoNextStore.setEnabled(enabled)
        _state.update { it.copy(autoNextEnabled = enabled) }
        if (!enabled) cancelAutoNext()
    }

    fun cancelAutoNext() = endFlow.cancelAutoNext()

    /** “Watch again”: claim a new slot; [preparePlayer] then jumps to the start. */
    fun replay() = endFlow.replay {
        clearUndoJump()
        claimAndPlay(startPlayback = true)
    }

    /** “Next part” in the end view. */
    fun playNextPart() {
        val target = _nextPart.value ?: return
        cancelAutoNext()
        openNext(target)
    }

    fun playNextNow() {
        val target = _state.value.autoNext?.target ?: return
        cancelAutoNext()
        openNext(target)
    }

    private fun openNext(vod: Vod, continueInBackground: Boolean = false) {
        if (player == null) { open(vod); return }
        clearUndoJump()
        pauseReleaseJob?.cancel()
        slotJob?.cancel()
        chatJob?.cancel()
        networkRetryJob?.cancel()
        networkRetryJob = null
        networkRetry.reset()
        savePosition(force = true)
        releaseSlot()
        resetChat()
        sleepTimer.resetEndOfVideo()
        // Until preparePlayer sets the new MediaItem, the player still holds the old (ended) video.
        mediaStale = true
        background = continueInBackground && !visible
        _state.value = PlayerUiState(vod = vod, phase = PlayerPhase.Claiming, speed = speed,
            autoNextEnabled = autoNextEnabled, sleepTimer = sleepTimer.state.value)
        claimAndPlay(startPlayback = true)
        startChat(vod)
    }

    /** Saves the playback speed and applies it immediately to the active player. */
    fun setSpeed(speed: PlaybackSpeed) {
        this.speed = speed
        speedStore.set(speed)
        player?.setPlaybackParameters(PlaybackParameters(speed.factor))
        _state.update { it.copy(speed = speed) }
    }

    /** Starts, changes, or stops the sleep timer; its state is returned via [state]. */
    fun setSleepTimer(option: SleepTimerOption) {
        // "End of video" during the countdown: the current video has already ended.
        if (option == SleepTimerOption.EndOfVideo) cancelAutoNext()
        sleepTimer.select(option)
    }

    /** Try again (e.g. button in the busy/error notice). */
    fun retry() {
        if (_state.value.vod == null) return
        mediaBusyStreak = 0
        networkRetry.reset()
        claimAndPlay(startPlayback = SlotWait.startsAfterRetry(_state.value.phase, playWhenGranted))
    }

    /** App visible again: reacquire the slot, but do not resume playback automatically. */
    fun onStart() {
        visible = true
        background = false
        restoreVideoTrack()
        pauseReleaseJob?.cancel()
        // Watched to the end: only claim a slot again when playback really continues.
        val ended = endFlow.onReturn(slotRequested = slotJob?.isActive == true)
        if (_state.value.vod != null && !ended && !holdsSlot && slotJob?.isActive != true) {
            claimAndPlay(startPlayback = false)
        }
    }

    /** App hidden: pause and release the slot so others can watch. */
    fun onStop(keepPlaying: Boolean) {
        if (!keepPlaying) cancelAutoNext()
        val p = player
        // A pending network retry counts as active playback (the player is in IDLE then).
        val retrying = networkRetryJob?.isActive == true && p?.playWhenReady == true
        if (keepPlaying && p != null && (retrying || BackgroundPolicy.wantsPlayback(p.playWhenReady, p.playbackState))) {
            visible = false
            background = true
            savePosition(force = true)
            backgroundVideoJob?.cancel()
            backgroundVideoJob = viewModelScope.launch {
                delay(BackgroundPolicy.VIDEO_OFF_MS)
                // Audio only: do not keep decoding the invisible picture (battery).
                if (background) player?.let { setVideoTrackEnabled(it, false) }
            }
            return
        }
        visible = false
        background = false
        restoreVideoTrack()
        slotJob?.cancel()
        // Otherwise the video would start playing again on its own after closing picture-in-picture.
        networkRetryJob?.cancel()
        networkRetryJob = null
        networkRetry.reset()
        player?.pause()
        savePosition(force = true)
        releaseSlot()
    }

    private fun claimAndPlay(startPlayback: Boolean) {
        val vod = _state.value.vod ?: return
        slotJob?.cancel()
        playWhenGranted = startPlayback
        _state.update { it.copy(phase = PlayerPhase.Claiming) }
        slotJob = viewModelScope.launch {
            var heartbeatSec: Int
            while (true) {
                claimsInFlight++
                val claim = try {
                    client.claimSlot(vod.channel, vod.name)
                } finally {
                    claimsInFlight--
                }
                when (val r = claim) {
                    is SlotResult.Granted -> {
                        heartbeatSec = r.heartbeatSec
                        break
                    }
                    is SlotResult.Busy -> {
                        for (left in r.retryAfterSec downTo 1) {
                            _state.update { it.copy(phase = PlayerPhase.Busy(r.message, left)) }
                            delay(1_000)
                        }
                        _state.update { it.copy(phase = PlayerPhase.Claiming) }
                    }
                    SlotResult.LoggedOut -> {
                        _state.update { it.copy(loggedOut = true) }
                        return@launch
                    }
                    is SlotResult.Failed -> {
                        _state.update { it.copy(phase = PlayerPhase.Error("Could not acquire slot: ${r.reason}")) }
                        return@launch
                    }
                }
            }
            holdsSlot = true
            preparePlayer(vod)
            _state.update { it.copy(phase = PlayerPhase.Ready) }
            heartbeatLoop(heartbeatSec)
        }
    }

    private suspend fun heartbeatLoop(intervalSec: Int) {
        while (viewModelScope.isActive && (visible || background) && holdsSlot) {
            delay(intervalSec * 1_000L)
            // Ended or hidden during the wait: do not request a slot anymore.
            if ((!visible && !background) || !holdsSlot) return
            if (player?.isPlaying == true) savePosition()
            when (val r = client.slotHeartbeat()) {
                is SlotResult.Granted -> Unit
                is SlotResult.Busy -> {
                    // Slot lost (e.g. server restart): pause and request a new one.
                    holdsSlot = false
                    player?.pause()
                    // Do not reacquire in the background: onStart() or Play will reacquire the slot.
                    if (background) {
                        background = false
                        return
                    }
                    claimAndPlay(startPlayback = false)
                    return
                }
                SlotResult.LoggedOut -> {
                    holdsSlot = false
                    player?.pause()
                    _state.update { it.copy(loggedOut = true) }
                    return
                }
                // Network error: keep trying; the server holds the slot for 90 s.
                is SlotResult.Failed -> Log.e(TAG, "Heartbeat failed: ${r.reason}")
            }
        }
    }

    private suspend fun preparePlayer(vod: Vod) {
        val existing = player
        if (existing != null) {
            if (existing.currentMediaItem?.mediaId != "${vod.channel}/${vod.name}") {
                syncProgress(vod)
                if (visible) restoreVideoTrack()
                existing.setMediaItem(mediaItemFor(vod), positions.get(vod.channel, vod.name))
                mediaStale = false
                existing.prepare()
                existing.playWhenReady = playWhenGranted
                return
            }
            // On returning to the app: keep the current playback and only clear the error.
            if (existing.playerError != null) existing.prepare()
            if (playWhenGranted && existing.playbackState == Player.STATE_ENDED) {
                // Only jump once the slot is there; before that, /media would refuse to load the start.
                undoing = true
                existing.seekTo(0L)
                undoing = false
            }
            existing.playWhenReady = playWhenGranted
            return
        }
        syncProgress(vod)
        val p = newPlayer(getApplication(), client.media, leveling, listener) {
            // Keep the last 30 s in memory: seeking back is instant and uses no extra data.
            setLoadControl(DefaultLoadControl.Builder().setBackBuffer(BACK_BUFFER_MS, true).build())
        }
        p.setPlaybackParameters(PlaybackParameters(speed.factor))
        p.setMediaItem(mediaItemFor(vod), positions.get(vod.channel, vod.name))
        p.prepare()
        p.playWhenReady = playWhenGranted
        player = p
        BackgroundPlayback.attach(getApplication(), p) { state.value.vod?.let { ClipTarget.Vod(it.channel, it.name) } }
    }

    private fun mediaItemFor(vod: Vod): MediaItem = MediaItem.Builder()
        .setUri(Uri.parse(vod.mediaUrl))
        .setMediaId("${vod.channel}/${vod.name}")
        .setMediaMetadata(
            MediaMetadata.Builder().setTitle(vod.title).setArtist(vod.channel)
                .setArtworkUri(StreamerPictures.artworkUri(vod.channel)).build(),
        )
        .build()

    /**
     * Fetches this VOD's playback position from the account and merges it with the local one.
     * Short timeout; if the endpoint is missing (404) or there is no network, playback starts locally only.
     */
    private suspend fun syncProgress(vod: Vod) {
        when (val r = client.progress(vod.channel, vod.name, timeoutMs = PROGRESS_TIMEOUT_MS)) {
            is ProgressResult.Ok -> positions.merge(r.items)
            ProgressResult.NotSupported -> Unit
            ProgressResult.LoggedOut -> Log.e(TAG, "Playback position: session expired, using local position")
            is ProgressResult.Failed -> Log.e(TAG, "Could not fetch playback position: ${r.reason}")
        }
    }

    private fun handlePlayerError(error: PlaybackException) {
        val code = (error.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
        Log.e(TAG, "Playback error (HTTP ${code ?: "-"})", error)
        when (code) {
            // /media checks the slot itself: 429 = full.
            429 -> {
                holdsSlot = false
                mediaBusyStreak++
                when {
                    // Do not request a slot in the background: onStart() will reacquire it.
                    !visible && !background -> Unit
                    // A paused video (e.g. while scrubbing) stays paused.
                    mediaBusyStreak <= 2 -> claimAndPlay(startPlayback = player?.playWhenReady == true)
                    else -> _state.update {
                        it.copy(phase = PlayerPhase.Error("All viewer slots are occupied. Please try again later."))
                    }
                }
            }
            401, 302, 303 -> _state.update { it.copy(loggedOut = true) }
            403 -> _state.update { it.copy(phase = PlayerPhase.Error("Your account is not allowed to watch VODs.")) }
            404 -> _state.update { it.copy(phase = PlayerPhase.Error("This VOD no longer exists.")) }
            // Network error: try up to three times with backoff first, then show an error.
            else -> if (!retryNetworkError(error)) showPlaybackError(error)
        }
    }

    /**
     * Retries after a network error from the last played position.
     * Backoff 2/4/8 s (see [NetworkRetry]); true = a retry is scheduled.
     */
    private fun retryNetworkError(error: PlaybackException): Boolean {
        if (error.errorCode !in NETWORK_ERRORS) return false
        val p = player ?: return false
        val vod = _state.value.vod ?: return false
        val delayMs = networkRetry.onError(SystemClock.elapsedRealtime()) ?: return false
        val positionMs = p.currentPosition.coerceAtLeast(0L)
        Log.i(
            TAG,
            "Network error: attempt ${networkRetry.attemptsUsed}/${NetworkRetry.MAX_ATTEMPTS} in $delayMs ms from $positionMs ms",
        )
        networkRetryJob?.cancel()
        networkRetryJob = viewModelScope.launch {
            delay(delayMs)
            // Closed in the meantime or switched to another VOD: leave it alone.
            if (player !== p || _state.value.vod != vod) return@launch
            p.seekTo(positionMs)
            // Without play(): a pause during the wait (manual or sleep timer) remains in effect.
            p.prepare()
        }
        return true
    }

    /** Shows the error message; for network errors only after the last retry. */
    private fun showPlaybackError(error: PlaybackException) {
        _state.update {
            it.copy(
                phase = PlayerPhase.Error(
                    if (error.errorCode in NETWORK_ERRORS) "Connection lost." else "Playback failed.",
                ),
            )
        }
    }

    /**
     * Loads chat chunks matching the video position and updates the visible messages.
     * Runs on the main thread (ExoPlayer access); network and JSON run on the client's IO thread.
     */
    private fun startChat(vod: Vod) {
        chatJob?.cancel()
        resetChat()
        chatJob = viewModelScope.launch {
            var loadedMeta: ChatMeta? = null
            while (loadedMeta == null) {
                when (val r = client.chatMeta(vod.chatUrl)) {
                    is ApiResult.Ok -> loadedMeta = r.value
                    ApiResult.LoggedOut -> {
                        _state.update { it.copy(loggedOut = true) }
                        return@launch
                    }
                    // Transient: keep retrying instead of disabling chat for this VOD.
                    is ApiResult.NetworkError, is ApiResult.ServerError, is ApiResult.RateLimited -> {
                        Log.e(TAG, "Failed to load chat index, retrying: $r")
                        _chat.update { it.copy(error = "Could not load chat, retrying …") }
                        delay(CHAT_META_RETRY_MS)
                        while (!visible) delay(CHAT_TICK_MS)
                    }
                    else -> {
                        Log.e(TAG, "Failed to load chat index: $r")
                        _chat.value = ChatUiState(available = false, error = "Chat unavailable.")
                        return@launch
                    }
                }
            }
            val meta: ChatMeta = loadedMeta
            if (meta.totalChunks == 0) {
                _chat.value = ChatUiState(available = false)
                return@launch
            }
            _chat.value = ChatUiState(available = true)
            launch {
                chatIndexWanted.first { it }
                _chatIndex.value = ChatIndex(meta.totalChunks)
                repeat(CHAT_INDEX_ROUNDS) {
                    fillChatIndex(vod, meta.totalChunks)
                    if (_chatIndex.value?.complete != false || _state.value.loggedOut) return@launch
                    delay(CHAT_INDEX_PAUSE_MS) // Dead zone: retry gaps later
                }
            }
            // Badges are supplementary: load in the background, falling back to the built-in Twitch images until then.
            launch {
                when (val r = client.chatBadges(vod.channel)) {
                    is ApiResult.Ok -> _chat.update { it.copy(badges = r.value) }
                    ApiResult.LoggedOut -> _state.update { it.copy(loggedOut = true) }
                    else -> Log.e(TAG, "Failed to load chat badges: $r")
                }
            }
            val timeline = ChatTimeline(meta)
            val retryAt = HashMap<Int, Long>()
            fun showVisible(posSec: Double) {
                val visibleNow = timeline.visible(posSec)
                if (visibleNow != _chat.value.messages || !_chat.value.loaded) {
                    _chat.update { it.copy(messages = visibleNow, loaded = true) }
                }
            }
            while (true) {
                // Without a player or with the previous video loaded, the position does not apply to this VOD.
                if (!visible || player == null || mediaStale) {
                    delay(CHAT_TICK_MS)
                    continue
                }
                val posSec = (player?.currentPosition ?: 0L) / 1000.0
                val wanted = timeline.wanted(posSec)
                // After a seek, show what is available immediately; previous and next chunks load afterward.
                val current = wanted.firstOrNull()
                if (current == null || timeline.has(current)) {
                    showVisible(posSec)
                } else if (_chat.value.messages.lastOrNull()?.let { it.relSec > posSec || it.relSec < posSec - CHAT_STALE_SEC } != false) {
                    // Lines from a far-off position would be misleading.
                    _chat.update { it.copy(messages = emptyList(), loaded = false) }
                }
                val missing = wanted.firstOrNull { !timeline.has(it) && SystemClock.elapsedRealtime() >= (retryAt[it] ?: 0L) }
                if (missing != null) {
                    val started = SystemClock.elapsedRealtime()
                    when (val r = client.chatChunk(vod.chatUrl, missing)) {
                        is ApiResult.Ok -> {
                            timeline.put(missing, r.value)
                            _chatIndex.update { it?.put(missing, r.value) }
                            Log.i(TAG, "Chat chunk $missing: ${r.value.size} messages in ${SystemClock.elapsedRealtime() - started} ms")
                            if (missing == current) _chat.update { it.copy(error = null) }
                        }
                        ApiResult.LoggedOut -> {
                            _state.update { it.copy(loggedOut = true) }
                            return@launch
                        }
                        else -> {
                            Log.e(TAG, "Failed to load chat chunk $missing: $r")
                            retryAt[missing] = SystemClock.elapsedRealtime() + CHAT_RETRY_MS
                            // Nobody misses a preloaded chunk; only the chunk at the current video position counts as an error.
                            if (missing == current) {
                                _chat.update { it.copy(error = "Could not load chat, retrying …") }
                            }
                        }
                    }
                    timeline.retainOnly(timeline.wanted((player?.currentPosition ?: 0L) / 1000.0))
                    continue
                }
                delay(CHAT_TICK_MS)
            }
        }
    }

    private fun resetChat() {
        _chat.value = ChatUiState()
        _chatIndex.value = null
        chatIndexWanted.value = false
    }

    /** Starts loading the full VOD chat (search, user card); only on demand to save mobile data. */
    fun requestChatIndex() {
        chatIndexWanted.value = true
    }

    /** Jumps to [positionMs] (tapping a timestamp or chat search hit). */
    fun jumpTo(positionMs: Long) {
        val p = player ?: return
        if (mediaStale) return
        cancelAutoNext()
        p.seekTo(positionMs)
        // A pending network retry would jump back to the old position.
        networkRetryJob?.cancel()
        if (p.playerError != null) p.prepare()
        p.play()
    }

    /** Returns to the position before the long jump; a paused video stays paused. */
    fun undoJump() {
        val target = jumpUndo.target(SystemClock.elapsedRealtime())
        clearUndoJump()
        val p = player ?: return
        if (target == null || mediaStale) return
        cancelAutoNext()
        networkRetryJob?.cancel()
        undoing = true
        p.seekTo(target)
        undoing = false
        if (p.playerError != null) p.prepare()
    }

    private fun clearUndoJump() {
        undoJumpJob?.cancel()
        undoJumpJob = null
        jumpUndo.clear()
        _state.update { it.copy(undoJumpMs = null) }
    }

    private fun restoreVideoTrack() {
        backgroundVideoJob?.cancel()
        backgroundVideoJob = null
        player?.let { setVideoTrackEnabled(it, true) }
    }

    /**
     * Loads all chat chunks sequentially with a short pause into [chatIndex]; skips already loaded ones.
     * A chunk that fails three times is missing from search and the user card until the next pass.
     */
    private suspend fun fillChatIndex(vod: Vod, totalChunks: Int) {
        for (index in 0 until totalChunks) {
            var attempts = 0
            while (_chatIndex.value?.has(index) == false && attempts < CHAT_INDEX_ATTEMPTS) {
                while (!visible) delay(CHAT_TICK_MS)
                attempts++
                when (val r = client.chatChunk(vod.chatUrl, index)) {
                    is ApiResult.Ok -> _chatIndex.update { it?.put(index, r.value) }
                    ApiResult.LoggedOut -> {
                        _state.update { it.copy(loggedOut = true) }
                        return
                    }
                    else -> {
                        Log.e(TAG, "Failed to load chat chunk $index for search (attempt $attempts): $r")
                        delay(CHAT_RETRY_MS)
                    }
                }
            }
            delay(CHAT_INDEX_GAP_MS)
        }
    }

    /**
     * Saves the position locally and reports it to the user account throttled (at most every 15 s).
     * [force] applies on pause, end, close, and app switch; network or server errors remain local.
     */
    private fun savePosition(force: Boolean = false) {
        if (mediaStale) return
        val vod = _state.value.vod ?: return
        val p = player ?: return
        val positionMs = p.currentPosition
        val durationMs = p.duration.coerceAtLeast(0)
        positions.put(vod.channel, vod.name, positionMs, durationMs)
        val key = "${vod.channel}/${vod.name}"
        if (rememberedKey != key && positions.get(vod.channel, vod.name) > 0L) {
            rememberedKey = key
            resumeMeta.put(vod)
        }
        sendProgress(vod, positionMs, durationMs, force)
    }

    private fun sendProgress(vod: Vod, positionMs: Long, durationMs: Long, force: Boolean) {
        if (durationMs <= 0) return
        val key = "${vod.channel}/${vod.name}"
        if (key != lastSentKey) {
            lastSentKey = key
            lastSentPositionMs = 0L
        }
        val done = durationMs - positionMs < PositionStore.END_MARGIN_MS
        val nearStart = !done && positionMs < PositionStore.MIN_RESUME_MS
        // At the start, only send if a later position was already reported here (rewind):
        // then send position 0 so the server forgets the old position. Otherwise merely starting
        // playback without server sync (offline) would overwrite positions from other devices.
        if (nearStart && lastSentPositionMs < PositionStore.MIN_RESUME_MS) return
        val now = SystemClock.elapsedRealtime()
        if (!ProgressThrottle.shouldSend(lastProgressSentMs, now, force)) return
        lastProgressSentMs = now
        val sentPositionMs = if (nearStart) 0L else positionMs
        lastSentPositionMs = sentPositionMs
        // App scope: sending must survive closing and onStop; networking runs in the client on Dispatchers.IO.
        (getApplication<StreamVaultApp>()).appScope.launch {
            val saved = client.saveProgress(
                channel = vod.channel,
                filename = vod.name,
                positionSec = sentPositionMs / 1_000.0,
                durationSec = durationMs / 1_000.0,
                done = done,
            )
            // The client logs errors; on success, the server clock takes over from now on.
            if (saved != null) positions.restamp(vod.channel, vod.name, saved * 1_000L)
        }
    }

    private fun releaseSlot() {
        if (!holdsSlot && claimsInFlight == 0) return
        holdsSlot = false
        // Separate scope: releasing the slot should still go out after onCleared().
        (getApplication<StreamVaultApp>()).appScope.launch { client.releaseSlot() }
    }

    override fun onCleared() {
        sleepTimer.cancel()
        close()
    }

    private companion object {
        const val TAG = "StreamVaultPlayer"
        const val CHAT_TICK_MS = 400L
        const val CHAT_RETRY_MS = 5_000L
        const val CHAT_META_RETRY_MS = 5_000L
        const val CHAT_INDEX_ATTEMPTS = 3
        const val CHAT_INDEX_GAP_MS = 60L
        const val CHAT_INDEX_ROUNDS = 10
        const val CHAT_INDEX_PAUSE_MS = 30_000L
        const val CHAT_STALE_SEC = 600.0
        const val PROGRESS_TIMEOUT_MS = 1_500L
        const val BACK_BUFFER_MS = 30_000
        val NETWORK_ERRORS = setOf(
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        )
    }
}

