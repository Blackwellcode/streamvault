package io.github.blackwellcode.streamvault.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import okhttp3.Request
import io.github.blackwellcode.streamvault.data.ApiResult
import io.github.blackwellcode.streamvault.data.ChatBadges
import io.github.blackwellcode.streamvault.data.ChatMessage
import io.github.blackwellcode.streamvault.data.ChatMeta
import io.github.blackwellcode.streamvault.data.ChatTimeline
import io.github.blackwellcode.streamvault.data.StreamVaultClient
import io.github.blackwellcode.streamvault.data.ProgressResult
import io.github.blackwellcode.streamvault.data.SlotResult
import io.github.blackwellcode.streamvault.data.Vod
import io.github.blackwellcode.streamvault.desktop.chat.ChatIndex
import io.github.blackwellcode.streamvault.desktop.player.PlaybackState
import io.github.blackwellcode.streamvault.desktop.player.VideoPlayer
import io.github.blackwellcode.streamvault.platform.Log
import java.io.IOException
import kotlin.math.roundToInt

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
    /** Session expired: the UI closes the player and shows sign-in. */
    val loggedOut: Boolean = false,
    /** Selected playback speed; also applies to newly opened VODs. */
    val speed: PlaybackSpeed = PlaybackSpeed.Normal,
    val autoNextEnabled: Boolean = true,
    val autoNext: AutoNextState? = null,
    /** Selection and remaining time of the sleep timer. */
    val sleepTimer: SleepTimerState = SleepTimerState.Off,
)

/**
 * true when libVLC reports the end, but the position is far before the end: connection or
 * drive lost, not a finished video. Position 0 does not count, as libVLC also reports it after a real end.
 */
internal fun PlaybackState.endedEarly(): Boolean =
    ended && positionMs >= 1_000L && durationMs - positionMs > PositionStore.END_MARGIN_MS

/**
 * Desktop version of the Android PlayerViewModel: holds the libVLC player and the viewer slot.
 * Flow: request slot → play → heartbeat every `heartbeat_sec` seconds while a VOD is open.
 * Unlike on Android, there is no background state: the window keeps playing even when minimized.
 *
 * libVLC does not provide HTTP status codes. On a playback error, [probeMedia] therefore queries
 * the server once itself (1 byte via Range) and maps the response the same way as on Android.
 */
class PlayerViewModel(
    private val client: StreamVaultClient,
    private val positions: PositionStore,
    /** Saved player settings; the UI reads chat visibility and seek step from them. */
    val prefs: PlayerPrefs,
    private val newPlayer: () -> VideoPlayer,
    /** Outlives closing the player (sending progress, releasing the slot). */
    private val appScope: CoroutineScope,
    private val elapsedMs: () -> Long = { System.nanoTime() / 1_000_000 },
) : ViewModel() {

    private var autoNextEnabled = prefs.autoNextEnabled()
    private var speed: PlaybackSpeed = prefs.speed()

    private val _state = MutableStateFlow(PlayerUiState(speed = speed, autoNextEnabled = autoNextEnabled))
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private val _chat = MutableStateFlow(ChatUiState())
    val chat: StateFlow<ChatUiState> = _chat.asStateFlow()

    private val _chatIndex = MutableStateFlow<ChatIndex?>(null)

    /** Full text of the entire chat replay for search and activity graph; populates in the background. */
    val chatIndex: StateFlow<ChatIndex?> = _chatIndex.asStateFlow()

    private val _player = MutableStateFlow<VideoPlayer?>(null)

    /** For the UI (VideoSurface); null while no VOD is open. */
    val player: StateFlow<VideoPlayer?> = _player.asStateFlow()

    private var chatJob: Job? = null
    private var playerJob: Job? = null
    private var nextPart: Vod? = null
    private var autoNextJob: Job? = null

    /** `channel/file` of the VOD currently loaded by the player; null = none. */
    private var loadedKey: String? = null

    /** Selected position (`channel/file` and ms) where an interrupted VOD resumes after reloading. */
    private var seekAfterReload: Pair<String, Long>? = null

    private val sleepTimer = SleepTimer(
        scope = viewModelScope,
        target = object : SleepTimerTarget {
            override var volume: Float
                get() = (_player.value?.state?.value?.volume ?: 100) / 100f
                set(value) {
                    _player.value?.setVolumeKeepingMute((value * 100).roundToInt())
                }

            override fun pause() {
                // Sleep timer expired: do not start the next part either.
                cancelAutoNext()
                val p = _player.value
                // Still waiting for the slot or reloading: do not start playing on its own afterwards.
                holdStart = _state.value.phase != PlayerPhase.Ready || p?.state?.value?.let { it.error || it.endedEarly() } == true
                p?.pause()
            }
        },
        clockMs = elapsedMs,
    )

    /** Sleep timer expired before the start: prepare the video, but play it only on request. */
    private var holdStart = false

    init {
        viewModelScope.launch {
            sleepTimer.state.collect { timer -> _state.update { it.copy(sleepTimer = timer) } }
        }
    }

    private var slotJob: Job? = null

    /** Last release; a new slot is only requested afterwards, otherwise the release would remove it again. */
    private var releaseJob: Job? = null
    private var holdsSlot = false

    /**
     * Slot request in flight: release even on cancellation, as the server may have already granted it.
     * Counter instead of boolean: the finally block of a cancelled claim must not mark a new one as finished.
     */
    private var claimsInFlight = 0

    /** Repeated 429 from /media despite an assigned slot; limits the loop of getting a slot ↔ 429. */
    private var mediaBusyStreak = 0

    /** Set while a local file is playing: no slot, no heartbeat, no account progress. */
    private var localChat: (suspend () -> List<ChatMessage>)? = null

    /** true if the open VOD is a local file. */
    val isLocal: Boolean get() = localChat != null

    private var lastProgressSentMs = 0L
    private var lastSentKey: String? = null
    private var lastSentPositionMs = 0L

    fun open(vod: Vod) = openInternal(vod, local = null)

    /**
     * Plays a local file ([Vod.mediaUrl] as a `file:` URI). [loadChat] returns the full
     * chat replay (empty = no chat); the position is stored only in [positions].
     */
    fun openLocal(vod: Vod, loadChat: suspend () -> List<ChatMessage>) = openInternal(vod, loadChat)

    private fun openInternal(vod: Vod, local: (suspend () -> List<ChatMessage>)?) {
        cancelAutoNext()
        if (_state.value.vod?.let { it.channel == vod.channel && it.name == vod.name } == true) return
        sleepTimer.resetEndOfVideo()
        release(keepSleepTimer = true)
        holdStart = false
        localChat = local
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
        volumeSaveJob?.cancel()
        saveVolume()
        slotJob?.cancel()
        chatJob?.cancel()
        if (!keepSleepTimer) sleepTimer.cancel()
        _chat.value = ChatUiState()
        _chatIndex.value = null
        savePosition(force = true)
        playerJob?.cancel()
        _player.value?.release()
        _player.value = null
        loadedKey = null
        releaseSlot()
        mediaBusyStreak = 0
        localChat = null
        _state.value = PlayerUiState(speed = speed, autoNextEnabled = autoNextEnabled, sleepTimer = sleepTimer.state.value)
    }

    fun setNextPart(vod: Vod?) {
        nextPart = vod
    }

    fun setAutoNextEnabled(enabled: Boolean) {
        autoNextEnabled = enabled
        prefs.setAutoNextEnabled(enabled)
        _state.update { it.copy(autoNextEnabled = enabled) }
        if (!enabled) cancelAutoNext()
    }

    fun cancelAutoNext() {
        autoNextJob?.cancel()
        autoNextJob = null
        _state.update { it.copy(autoNext = null) }
    }

    fun playNextNow() {
        val target = _state.value.autoNext?.target ?: return
        cancelAutoNext()
        openNext(target)
    }

    private fun openNext(vod: Vod) {
        slotJob?.cancel()
        chatJob?.cancel()
        savePosition(force = true)
        releaseSlot()
        _chat.value = ChatUiState()
        _chatIndex.value = null
        sleepTimer.resetEndOfVideo()
        holdStart = false
        // Until preparePlayer sets the new media, the player still holds the old (finished) video.
        loadedKey = null
        _state.value = PlayerUiState(
            vod = vod, phase = PlayerPhase.Claiming, speed = speed,
            autoNextEnabled = autoNextEnabled, sleepTimer = sleepTimer.state.value,
        )
        claimAndPlay(startPlayback = true)
        startChat(vod)
    }

    /** Saves the playback speed and applies it immediately to the active player. */
    fun setSpeed(speed: PlaybackSpeed) {
        this.speed = speed
        prefs.setSpeed(speed)
        _player.value?.setRate(speed.factor)
        _state.update { it.copy(speed = speed) }
    }

    private var volumeSaveJob: Job? = null
    private var unsavedVolume: Int? = null

    /** Takes effect immediately; saved only after a short pause, since the slider reports every intermediate value. */
    fun setVolume(volume: Int) {
        _player.value?.setVolume(volume)
        unsavedVolume = volume
        volumeSaveJob?.cancel()
        volumeSaveJob = viewModelScope.launch {
            delay(VOLUME_SAVE_DELAY_MS)
            saveVolume()
        }
    }

    private fun saveVolume() {
        val volume = unsavedVolume ?: return
        unsavedVolume = null
        prefs.setVolume(volume)
    }

    fun toggleMute() {
        val p = _player.value ?: return
        p.setMuted(!p.state.value.muted)
    }

    /** Starts, changes, or stops the sleep timer; its state is returned via [state]. */
    fun setSleepTimer(option: SleepTimerOption) {
        if (option == SleepTimerOption.EndOfVideo) cancelAutoNext()
        sleepTimer.select(option)
    }

    /** Try again (e.g. button in the busy/error notice). */
    fun retry() {
        if (_state.value.vod == null) return
        mediaBusyStreak = 0
        loadedKey = null
        holdStart = false
        claimAndPlay(startPlayback = true)
    }

    fun togglePause() {
        val p = _player.value ?: return
        if (p.state.value.endedEarly()) {
            retry()
            return
        }
        if (p.state.value.ended) {
            p.seekTo(0)
            resumeAfterEnd(p)
            return
        }
        if (!isLocal && !holdsSlot && slotJob?.isActive != true && !p.state.value.isPlaying) {
            holdStart = false
            claimAndPlay(startPlayback = true)
            return
        }
        // Slot lost and still queuing: do not resume without a slot.
        if (!isLocal && !holdsSlot && !p.state.value.isPlaying) return
        holdStart = false
        p.togglePause()
    }

    fun seekTo(ms: Long) = seek { it.seekTo(ms) }

    fun seekBy(deltaMs: Long) = seek { it.seekBy(deltaMs) }

    private fun seek(jump: (VideoPlayer) -> Unit) {
        cancelAutoNext()
        val p = _player.value ?: return
        val before = p.state.value
        jump(p)
        if (before.endedEarly()) {
            // Interrupted media: reload starting from the selected position.
            val vod = _state.value.vod ?: return
            seekAfterReload = "${vod.channel}/${vod.name}" to p.state.value.positionMs
            retry()
            return
        }
        // Playback had already ended before seeking back: resume from the new position.
        if (before.ended) resumeAfterEnd(p)
    }

    /** After the end, the slot is released: queue again to continue watching. */
    private fun resumeAfterEnd(p: VideoPlayer) {
        holdStart = false
        if (holdsSlot || isLocal) p.play() else claimAndPlay(startPlayback = true)
    }

    private fun claimAndPlay(startPlayback: Boolean) {
        val vod = _state.value.vod ?: return
        slotJob?.cancel()
        _state.update { it.copy(phase = PlayerPhase.Claiming) }
        if (isLocal) {
            slotJob = viewModelScope.launch {
                preparePlayer(vod, startPlayback)
                _state.update { it.copy(phase = PlayerPhase.Ready) }
            }
            return
        }
        slotJob = viewModelScope.launch {
            // Bounded: a hanging release (network lost) must not block the next start.
            withTimeoutOrNull(RELEASE_WAIT_MS) { releaseJob?.join() }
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
            preparePlayer(vod, startPlayback)
            _state.update { it.copy(phase = PlayerPhase.Ready) }
            heartbeatLoop(heartbeatSec)
        }
    }

    private suspend fun heartbeatLoop(intervalSec: Int) {
        while (viewModelScope.isActive && holdsSlot) {
            delay(intervalSec.coerceAtLeast(MIN_HEARTBEAT_SEC) * 1_000L)
            if (!holdsSlot) return
            if (_player.value?.state?.value?.isPlaying == true) savePosition()
            when (val r = client.slotHeartbeat()) {
                is SlotResult.Granted -> Unit
                is SlotResult.Busy -> {
                    // Slot lost (e.g. server restart): pause and request a new one.
                    holdsSlot = false
                    _player.value?.pause()
                    claimAndPlay(startPlayback = false)
                    return
                }
                SlotResult.LoggedOut -> {
                    holdsSlot = false
                    _player.value?.pause()
                    _state.update { it.copy(loggedOut = true) }
                    return
                }
                // Network error: keep trying; the server holds the slot for 90 s.
                is SlotResult.Failed -> Log.e(TAG, "Heartbeat failed: ${r.reason}")
            }
        }
    }

    private suspend fun preparePlayer(vod: Vod, startPlayback: Boolean) {
        val key = "${vod.channel}/${vod.name}"
        val existing = _player.value
        if (existing != null && loadedKey == key && !existing.state.value.error) {
            if (startPlayback && !holdStart) existing.play()
            return
        }
        if (!isLocal) syncProgress(vod)
        val p = existing ?: newPlayer().also { created ->
            created.setRate(speed.factor)
            created.setVolume(prefs.volume())
            _player.value = created
            observe(created)
        }
        p.setRate(speed.factor)
        val startMs = seekAfterReload?.takeIf { it.first == key }?.second ?: positions.get(vod.channel, vod.name)
        seekAfterReload = null
        p.open(vod.mediaUrl, startMs, play = startPlayback && !holdStart, knownDurationMs = vod.durationSec * 1_000L)
        loadedKey = key
        // The adopted position counts as reported: seeking back to the start must then also sync to the account.
        lastSentKey = key
        lastSentPositionMs = startMs
    }

    /** Responds to player state changes (runs on the main thread). */
    private fun observe(p: VideoPlayer) {
        playerJob?.cancel()
        playerJob = viewModelScope.launch {
            launch {
                p.state.map { it.isPlaying }.distinctUntilChanged().collect { playing ->
                    if (playing) {
                        mediaBusyStreak = 0
                        cancelAutoNext()
                    } else {
                        savePosition(force = !p.state.value.buffering)
                    }
                }
            }
            launch {
                // Local files have no heartbeat that remembers the position along the way.
                while (true) {
                    delay(LOCAL_SAVE_MS)
                    if (isLocal && p.state.value.isPlaying) savePosition()
                }
            }
            launch {
                p.state.map { it.ended }.distinctUntilChanged().collect { ended -> if (ended) onEnded() }
            }
            launch {
                p.state.map { it.error }.distinctUntilChanged().collect { error -> if (error) onPlayerError() }
            }
        }
    }

    private fun onEnded() {
        if (_player.value?.state?.value?.endedEarly() == true) {
            Log.w(TAG, "Playback ended far before the end: connection or drive lost?")
            savePosition(force = true)
            onPlayerError()
            return
        }
        val stopHere = sleepTimer.state.value.option == SleepTimerOption.EndOfVideo ||
            sleepTimer.state.value.fadingOut
        sleepTimer.onVideoEnded()
        slotJob?.cancel()
        savePosition(force = true)
        releaseSlot()
        // Local files have no “next part” from the server.
        val target = nextPart.takeUnless { isLocal }
        if (shouldStartAutoNext(_state.value.autoNextEnabled, stopHere, target != null) && target != null) {
            cancelAutoNext()
            autoNextJob = viewModelScope.launch {
                for (remaining in AUTO_NEXT_COUNTDOWN_SEC downTo 1) {
                    _state.update { it.copy(autoNext = AutoNextState(target, remaining)) }
                    delay(1_000)
                }
                _state.update { it.copy(autoNext = null) }
                autoNextJob = null
                openNext(target)
            }
        } else {
            cancelAutoNext()
        }
    }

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

    private fun onPlayerError() {
        val vod = _state.value.vod ?: return
        if (isLocal) {
            Log.e(TAG, "Local file cannot be played: ${vod.mediaUrl}")
            loadedKey = null
            _state.update {
                it.copy(phase = PlayerPhase.Error("File cannot be played. Is the drive connected?"))
            }
            return
        }
        viewModelScope.launch {
            val code = probeMedia(vod.mediaUrl)
            Log.e(TAG, "Playback error (HTTP ${code ?: "-"})")
            // Another VOD opened, reloaded, or player closed during the check: the old error no longer counts.
            val stillBroken = _player.value?.state?.value?.let { it.error || it.endedEarly() } == true
            if (_state.value.vod != vod || !stillBroken) return@launch
            loadedKey = null
            when (code) {
                429 -> {
                    holdsSlot = false
                    mediaBusyStreak++
                    if (mediaBusyStreak <= 2) {
                        claimAndPlay(startPlayback = true)
                    } else {
                        _state.update {
                            it.copy(phase = PlayerPhase.Error("All viewer slots are occupied. Please try again later."))
                        }
                    }
                }
                // A single 401 (for example during a server restart) does not mean signed out yet.
                401, 302, 303 -> if (client.sessionExpired()) {
                    _state.update { it.copy(loggedOut = true) }
                } else if (_state.value.vod == vod) {
                    _state.update { it.copy(phase = PlayerPhase.Error("Playback rejected. Please try again.")) }
                }
                403 -> {
                    // Permanent: release the slot immediately instead of holding it until closing.
                    slotJob?.cancel()
                    releaseSlot()
                    _state.update { it.copy(phase = PlayerPhase.Error("Your account is not allowed to watch VODs.")) }
                }
                404 -> {
                    slotJob?.cancel()
                    releaseSlot()
                    _state.update { it.copy(phase = PlayerPhase.Error("This VOD no longer exists.")) }
                }
                null -> _state.update { it.copy(phase = PlayerPhase.Error("Connection lost.")) }
                in 500..599 -> _state.update {
                    it.copy(phase = PlayerPhase.Error("Server currently unreachable (HTTP $code). Please try again shortly."))
                }
                // The server is responding (again): the connection was only lost briefly.
                200, 206 -> _state.update {
                    it.copy(phase = PlayerPhase.Error("Playback interrupted. “Try again” resumes from this position."))
                }
                else -> _state.update { it.copy(phase = PlayerPhase.Error("Playback failed (HTTP $code).")) }
            }
        }
    }

    /** HTTP status of [url] for 1 byte (without redirects); null on network error. */
    private suspend fun probeMedia(url: String): Int? = withContext(Dispatchers.IO) {
        try {
            client.media.newCall(Request.Builder().url(url).header("Range", "bytes=0-0").build()).execute().use { it.code }
        } catch (e: IOException) {
            Log.e(TAG, "Media check failed", e)
            null
        } catch (e: IllegalArgumentException) {
            Log.e(TAG, "Invalid media URL", e)
            null
        }
    }

    /** Loads chat chunks matching the video position and updates the visible messages. */
    private fun startChat(vod: Vod) {
        chatJob?.cancel()
        _chat.value = ChatUiState()
        _chatIndex.value = null
        localChat?.let { load ->
            chatJob = viewModelScope.launch { runLocalChat(vod, load) }
            return
        }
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
            _chatIndex.value = ChatIndex(meta.totalChunks)
            // All chunks stay loaded: otherwise older lines would disappear once the video moves two chunks ahead.
            val timeline = ChatTimeline(meta)
            launch { fillChatIndex(vod, meta.totalChunks, timeline) }
            launch {
                when (val r = client.chatBadges(vod.channel)) {
                    is ApiResult.Ok -> _chat.update { it.copy(badges = r.value) }
                    ApiResult.LoggedOut -> _state.update { it.copy(loggedOut = true) }
                    else -> Log.e(TAG, "Failed to load chat badges: $r")
                }
            }
            var failedUntil = 0L
            fun showVisible(posSec: Double) {
                val visibleNow = timeline.visible(posSec, CHAT_HISTORY)
                if (visibleNow != _chat.value.messages || !_chat.value.loaded) {
                    _chat.update { it.copy(messages = visibleNow, loaded = true) }
                }
            }
            while (true) {
                val posSec = currentPositionMs() / 1000.0
                val wanted = timeline.wanted(posSec)
                val missing = wanted.firstOrNull { !timeline.has(it) }
                // After a seek, show what is available immediately; previous and next chunks load afterward.
                if (missing != null && missing != wanted.first()) showVisible(posSec)
                if (missing != null && elapsedMs() >= failedUntil) {
                    when (val r = client.chatChunk(vod.chatUrl, missing)) {
                        is ApiResult.Ok -> {
                            timeline.put(missing, r.value)
                            _chatIndex.update { it?.put(missing, r.value) }
                            _chat.update { it.copy(error = null) }
                        }
                        ApiResult.LoggedOut -> {
                            _state.update { it.copy(loggedOut = true) }
                            return@launch
                        }
                        else -> {
                            Log.e(TAG, "Failed to load chat chunk $missing: $r")
                            failedUntil = elapsedMs() + CHAT_RETRY_MS
                            // Nobody misses a preloaded chunk; only the chunk at the current video position counts as an error.
                            if (missing == wanted.first()) {
                                _chat.update { it.copy(error = "Could not load chat, retrying …") }
                            }
                        }
                    }
                    continue
                }
                showVisible(posSec)
                delay(CHAT_TICK_MS)
            }
        }
    }

    /**
     * Chat for a local file: load everything at once, then follow the position like server chat.
     * Badge images come from the server when possible; without signing in, placeholder tiles remain.
     */
    private suspend fun runLocalChat(vod: Vod, load: suspend () -> List<ChatMessage>) = coroutineScope {
        val messages = withContext(Dispatchers.IO) { load() }
        if (messages.isEmpty()) {
            _chat.value = ChatUiState(available = false)
            return@coroutineScope
        }
        _chat.value = ChatUiState(available = true)
        _chatIndex.value = ChatIndex(1).put(0, messages)
        launch {
            when (val r = client.chatBadges(vod.channel)) {
                is ApiResult.Ok -> _chat.update { it.copy(badges = r.value) }
                ApiResult.LoggedOut -> Log.w(TAG, "Chat badges for local file: not signed in")
                else -> Log.e(TAG, "Could not load chat badges for local file: $r")
            }
        }
        val timeline = ChatTimeline(ChatMeta(chunkDurationSec = Int.MAX_VALUE, totalChunks = 1, totalMessages = messages.size))
        timeline.put(0, messages)
        while (true) {
            val visibleNow = timeline.visible(currentPositionMs() / 1000.0, CHAT_HISTORY)
            if (visibleNow != _chat.value.messages || !_chat.value.loaded) {
                _chat.update { it.copy(messages = visibleNow, loaded = true) }
            }
            delay(CHAT_TICK_MS)
        }
    }

    /**
     * Loads all chat chunks sequentially with a short pause into [chatIndex] and [timeline] (activity over
     * video position); skips chunks that are already loaded.
     * A chunk that fails three times is then missing from search and the graph.
     */
    private suspend fun fillChatIndex(vod: Vod, totalChunks: Int, timeline: ChatTimeline) {
        for (index in 0 until totalChunks) {
            var attempts = 0
            while (_chatIndex.value?.has(index) == false && attempts < CHAT_INDEX_ATTEMPTS) {
                attempts++
                when (val r = client.chatChunk(vod.chatUrl, index)) {
                    is ApiResult.Ok -> {
                        timeline.put(index, r.value)
                        _chatIndex.update { it?.put(index, r.value) }
                    }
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

    /** Position for chat and progress; before loading, the saved position. */
    private fun currentPositionMs(): Long {
        val vod = _state.value.vod ?: return 0
        val p = _player.value
        if (p == null || loadedKey != "${vod.channel}/${vod.name}") return positions.get(vod.channel, vod.name)
        return p.state.value.positionMs
    }

    /**
     * Saves the position locally and reports it to the user account with throttling (at most every 15 s).
     * [force] applies to pause, end, and close; network or server errors remain local.
     */
    private fun savePosition(force: Boolean = false) {
        val vod = _state.value.vod ?: return
        val p = _player.value ?: return
        if (loadedKey != "${vod.channel}/${vod.name}") return
        val durationMs = p.state.value.durationMs.coerceAtLeast(0)
        // After the end, libVLC may report 0; that would save the VOD as unwatched.
        val playback = p.state.value
        val positionMs = if (playback.ended && durationMs > 0 && !playback.endedEarly()) durationMs else playback.positionMs
        positions.put(vod.channel, vod.name, positionMs, durationMs)
        sendProgress(vod, positionMs, durationMs, force)
    }

    private fun sendProgress(vod: Vod, positionMs: Long, durationMs: Long, force: Boolean) {
        if (durationMs <= 0 || isLocal) return
        val key = "${vod.channel}/${vod.name}"
        if (key != lastSentKey) {
            lastSentKey = key
            lastSentPositionMs = 0L
        }
        val done = durationMs - positionMs < PositionStore.END_MARGIN_MS
        val nearStart = !done && positionMs < PositionStore.MIN_RESUME_MS
        // At the start, only send if a later position was previously reported (seek back).
        if (nearStart && lastSentPositionMs < PositionStore.MIN_RESUME_MS) return
        val now = elapsedMs()
        if (!ProgressThrottle.shouldSend(lastProgressSentMs, now, force)) return
        lastProgressSentMs = now
        val sentPositionMs = if (nearStart) 0L else positionMs
        lastSentPositionMs = sentPositionMs
        appScope.launch {
            val saved = client.saveProgress(
                channel = vod.channel,
                filename = vod.name,
                positionSec = sentPositionMs / 1_000.0,
                durationSec = durationMs / 1_000.0,
                done = done,
            )
            if (saved != null) positions.restamp(vod.channel, vod.name, saved * 1_000L)
        }
    }

    private fun releaseSlot() {
        if (!holdsSlot && claimsInFlight == 0) return
        holdsSlot = false
        releaseJob = appScope.launch { client.releaseSlot() }
    }

    override fun onCleared() {
        sleepTimer.cancel()
        close()
    }

    private companion object {
        const val TAG = "StreamVaultPlayer"
        /** Lower bound in case the server reports 0: otherwise an infinite loop against the server. */
        const val MIN_HEARTBEAT_SEC = 5
        const val LOCAL_SAVE_MS = 15_000L
        const val CHAT_TICK_MS = 400L
        const val CHAT_RETRY_MS = 5_000L
        const val CHAT_META_RETRY_MS = 10_000L
        const val CHAT_INDEX_GAP_MS = 600L
        const val CHAT_INDEX_ATTEMPTS = 3
        const val VOLUME_SAVE_DELAY_MS = 500L
        const val RELEASE_WAIT_MS = 5_000L
        const val PROGRESS_TIMEOUT_MS = 1_500L
    }
}
