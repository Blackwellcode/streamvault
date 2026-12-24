package io.github.blackwellcode.streamvault.player

import android.util.Log
import kotlin.math.ceil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import io.github.blackwellcode.streamvault.data.LiveChatBuffer
import io.github.blackwellcode.streamvault.data.LiveChatLine
import io.github.blackwellcode.streamvault.data.LivePollSchedule
import io.github.blackwellcode.streamvault.data.LiveResult
import io.github.blackwellcode.streamvault.data.LiveStatus
import io.github.blackwellcode.streamvault.data.StreamVaultClient

/** The live routes that [LiveSession] needs; the real client comes via [asLiveApi]. */
interface LiveApi {
    /** Checks whether the channel's transcoder is ready (`/api/live/ready/<key>`). */
    suspend fun ready(key: String): LiveResult<LiveStatus>

    /** Fetches chat lines from [since] Unix seconds (`/chat/live/<key>?since=`). */
    suspend fun chat(key: String, since: Double): LiveResult<List<LiveChatLine>>

    /** HLS playlist address as a fallback if readiness provides no URL of its own. */
    fun playlistUrl(key: String): String
}

/** Connects [LiveSession] with the existing live methods of [StreamVaultClient]. */
fun StreamVaultClient.asLiveApi(): LiveApi = object : LiveApi {
    override suspend fun ready(key: String): LiveResult<LiveStatus> = liveReady(key)

    override suspend fun chat(key: String, since: Double): LiveResult<List<LiveChatLine>> = liveChat(key, since)

    override fun playlistUrl(key: String): String = livePlaylistUrl(key)
}

/** State of the live player; the UI shows video, a waiting indicator, or an alert, depending on the phase. */
sealed interface LivePhase {
    /** No channel open. */
    data object Idle : LivePhase

    /** The transcoder is still starting; [elapsedSec] seconds have already been waited. */
    data class Waiting(val elapsedSec: Int) : LivePhase

    /** The player should play [url]. */
    data class Playing(val url: String) : LivePhase

    /** Playback interrupted; new attempt [attempt] in [inSec] seconds. */
    data class Reconnecting(val attempt: Int, val inSec: Int) : LivePhase

    /** Channel is not live right now. */
    data object Offline : LivePhase

    /** The server rejects the start; [tooMany] = already too many other channels, otherwise the permission is missing. */
    data class Refused(val tooMany: Boolean) : LivePhase

    /** Given up after 90 s without readiness. */
    data object GaveUp : LivePhase

    /** Session expired: the UI closes the player and shows sign-in. */
    data object LoggedOut : LivePhase
}

/** Is the stream running or currently being started? “Offline” and error cards do not count. */
val LivePhase.active: Boolean
    get() = this is LivePhase.Waiting || this is LivePhase.Playing || this is LivePhase.Reconnecting

/** What the live player is currently showing. */
data class LiveUiState(
    /** Channel key for all live calls; null = no channel open. */
    val key: String? = null,
    val displayName: String = "",
    val phase: LivePhase = LivePhase.Idle,
    val title: String = "",
    val game: String = "",
    /** Viewer count according to the last readiness poll; null = unknown. */
    val viewers: Int? = null,
)

/**
 * State machine of the live player: waits for the transcoder, plays the HLS playlist,
 * keeps the server bot warm via readiness polling and collects the live chat.
 *
 * All time measurements go through [clock] (milliseconds), so that tests can work with virtual time.
 */
class LiveSession(
    private val scope: CoroutineScope,
    private val api: LiveApi,
    private val clock: () -> Long,
) {

    private val _state = MutableStateFlow(LiveUiState())
    val state: StateFlow<LiveUiState> = _state.asStateFlow()

    private val _chat = MutableStateFlow<List<LiveChatLine>>(emptyList())
    val chat: StateFlow<List<LiveChatLine>> = _chat.asStateFlow()

    private val buffer = LiveChatBuffer(LiveChatBuffer.MAX_LINES)

    /** Counts starts and stops; outdated coroutines tell from this that they no longer apply. */
    private var generation = 0

    private var key: String? = null
    private var pollJob: Job? = null
    private var keepAliveJob: Job? = null
    private var chatJob: Job? = null
    private var reconnectJob: Job? = null

    /** Consecutive playback failures; [onPlaying] resets. */
    private var consecutiveErrors = 0

    /** When the playlist last ended (for [onStreamEnded]). */
    private var lastEndMs: Long? = null

    /** Reported playback and visibility; together they control keep-alive and chat poll. */
    private var playbackRunning = true
    private var foreground = true
    private val attended = MutableStateFlow(true)

    /** Channel key while someone is watching or listening: stream active and app visible or audio in the background. */
    val watched: Flow<String?> = combine(_state, attended) { s, on -> s.key?.takeIf { on && s.phase.active } }
        .distinctUntilChanged()

    /** Opens a channel: cancel previous jobs, clear the chat and wait for the transcoder. */
    fun start(key: String, displayName: String) {
        cancelJobs()
        generation++
        this.key = key
        consecutiveErrors = 0
        lastEndMs = null
        // After a channel change, assume again that playback is running and visible; the
        // player reports the real position right afterwards via [setPollConditions].
        playbackRunning = true
        foreground = true
        attended.value = true
        buffer.clear()
        _chat.value = emptyList()
        _state.value = LiveUiState(key = key, displayName = displayName, phase = LivePhase.Waiting(0))
        launchWaiting(key, generation, clock())
    }

    /** Closes the channel: cancel all jobs and reset the state. */
    fun stop() {
        cancelJobs()
        generation++
        key = null
        consecutiveErrors = 0
        buffer.clear()
        _chat.value = emptyList()
        _state.value = LiveUiState()
    }

    /**
     * Reports whether playback is running and whether the app is visible. Keep-alive and chat poll
     * rest when playback is paused and the app is in the background; on resume
     * they start again.
     */
    fun setPollConditions(playbackRunning: Boolean, foreground: Boolean) {
        this.playbackRunning = playbackRunning
        this.foreground = foreground
        attended.value = playbackRunning || foreground
        updatePollers()
    }

    /**
     * The player has reached the end of the playlist. This also happens if the streamer briefly drops or the
     * server restarts: reconnect first, the server then says “offline”. If the stream ends again shortly afterwards,
     * it really is over; otherwise its last seconds (the playlist holds around 40 s) would loop.
     */
    fun onStreamEnded() {
        if (key == null || _state.value.phase !is LivePhase.Playing) return
        val now = clock()
        val again = lastEndMs?.let { now - it < REPEATED_END_MS } == true
        lastEndMs = now
        if (again) return enterOffline(generation)
        reconnect(afterEnd = true)
    }

    /**
     * The player reports a playback error. Reconnection with backoff happens only during [LivePhase.Playing] and
     * [LivePhase.Reconnecting]; after eight consecutive failed attempts
     * the stream is considered not startable.
     */
    fun onPlayerError() = reconnect(afterEnd = false)

    /** [afterEnd]: If Twitch reports the channel as offline after the end, the old playlist is not played again. */
    private fun reconnect(afterEnd: Boolean) {
        val currentKey = key ?: return
        val phase = _state.value.phase
        if (phase !is LivePhase.Playing && phase !is LivePhase.Reconnecting) return
        consecutiveErrors++
        val gen = generation
        keepAliveJob?.cancel()
        keepAliveJob = null
        if (consecutiveErrors >= MAX_CONSECUTIVE_ERRORS) {
            enterGaveUp(gen)
            return
        }
        val delayMs = LivePollSchedule.reconnectDelayMs(consecutiveErrors - 1)
        val inSec = ceil(delayMs / 1000.0).toInt()
        _state.update { it.copy(phase = LivePhase.Reconnecting(consecutiveErrors, inSec)) }
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(delayMs)
            when (val result = api.ready(currentKey)) {
                is LiveResult.Ok -> {
                    applyStatus(result.value)
                    if (afterEnd && result.value.twitchLive == false) {
                        enterOffline(gen)
                    } else if (result.value.ready) {
                        enterPlaying(gen, result.value.playlistUrl ?: api.playlistUrl(currentKey))
                    } else {
                        enterWaiting(gen, currentKey)
                    }
                }
                LiveResult.LoggedOut -> enterLoggedOut(gen)
                LiveResult.NotFound -> enterOffline(gen)
                LiveResult.Forbidden -> enterRefused(gen, tooMany = false)
                LiveResult.TooManyLive -> enterRefused(gen, tooMany = true)
                is LiveResult.Failed -> {
                    Log.w(TAG, "Readiness not retrievable after restart: ${result.reason}")
                    enterWaiting(gen, currentKey)
                }
            }
        }
    }

    /** Playback is running: reset the counter of failed attempts. */
    fun onPlaying() {
        consecutiveErrors = 0
    }

    private fun launchWaiting(key: String, gen: Int, startedAtMs: Long) {
        pollJob = scope.launch {
            when (val outcome = awaitReady(key, startedAtMs)) {
                is ReadyOutcome.Ready -> enterPlaying(gen, outcome.url)
                ReadyOutcome.Offline -> enterOffline(gen)
                ReadyOutcome.GaveUp -> enterGaveUp(gen)
                is ReadyOutcome.Refused -> enterRefused(gen, outcome.tooMany)
                ReadyOutcome.LoggedOut -> enterLoggedOut(gen)
            }
        }
    }

    /**
     * Polls `ready` until the switch. `Failed` counts like “not ready”, but gives up after
     * [LivePollSchedule.giveUpAfterMs]; empty metadata does not overwrite existing values.
     */
    private suspend fun awaitReady(key: String, startedAtMs: Long): ReadyOutcome {
        while (true) {
            val elapsedMs = clock() - startedAtMs
            val step = when (val result = api.ready(key)) {
                is LiveResult.Ok -> {
                    applyStatus(result.value)
                    LivePollSchedule.nextStep(elapsedMs, result.value)
                }
                LiveResult.LoggedOut -> return ReadyOutcome.LoggedOut
                LiveResult.NotFound -> return ReadyOutcome.Offline
                LiveResult.Forbidden -> return ReadyOutcome.Refused(tooMany = false)
                LiveResult.TooManyLive -> return ReadyOutcome.Refused(tooMany = true)
                is LiveResult.Failed -> {
                    Log.w(TAG, "Live readiness not retrievable: ${result.reason}")
                    LivePollSchedule.nextStep(elapsedMs, NOT_READY)
                }
            }
            when (step) {
                is LivePollSchedule.PollStep.Ready ->
                    return ReadyOutcome.Ready(step.status.playlistUrl ?: api.playlistUrl(key))
                is LivePollSchedule.PollStep.Wait -> {
                    _state.update { it.copy(phase = LivePhase.Waiting((elapsedMs / 1000L).toInt())) }
                    delay(step.delayMs)
                }
                LivePollSchedule.PollStep.Offline -> return ReadyOutcome.Offline
                LivePollSchedule.PollStep.GiveUp -> return ReadyOutcome.GaveUp
            }
        }
    }

    private fun enterPlaying(gen: Int, url: String) {
        if (gen != generation) return
        _state.update { it.copy(phase = LivePhase.Playing(url)) }
        updatePollers()
    }

    private fun enterWaiting(gen: Int, key: String) {
        if (gen != generation) return
        _state.update { it.copy(phase = LivePhase.Waiting(0)) }
        launchWaiting(key, gen, clock())
    }

    private fun enterOffline(gen: Int) {
        if (gen != generation) return
        _state.update { it.copy(phase = LivePhase.Offline) }
        cancelJobs()
    }

    private fun enterRefused(gen: Int, tooMany: Boolean) {
        if (gen != generation) return
        _state.update { it.copy(phase = LivePhase.Refused(tooMany)) }
        cancelJobs()
    }

    private fun enterGaveUp(gen: Int) {
        if (gen != generation) return
        _state.update { it.copy(phase = LivePhase.GaveUp) }
        cancelJobs()
    }

    private fun enterLoggedOut(gen: Int) {
        if (gen != generation) return
        _state.update { it.copy(phase = LivePhase.LoggedOut) }
        cancelJobs()
    }

    /** Starts or stops the recurring polls to match playback and visibility. */
    private fun updatePollers() {
        val currentKey = key ?: return
        if (_state.value.phase !is LivePhase.Playing) return
        if (LivePolling.pollsAllowed(playbackRunning, foreground)) {
            if (keepAliveJob?.isActive != true) launchKeepAlive(generation, currentKey)
        } else {
            keepAliveJob?.cancel()
            keepAliveJob = null
        }
        if (LivePolling.chatAllowed(foreground)) {
            if (chatJob?.isActive != true) launchChat(generation, currentKey)
        } else {
            chatJob?.cancel()
            chatJob = null
        }
    }

    /** Keeps the server bot warm: every 10 s `ready` and update metadata; only log errors. */
    private fun launchKeepAlive(gen: Int, key: String) {
        keepAliveJob?.cancel()
        keepAliveJob = scope.launch {
            while (isActive) {
                delay(KEEP_ALIVE_MS)
                when (val result = api.ready(key)) {
                    is LiveResult.Ok -> applyStatus(result.value)
                    LiveResult.LoggedOut -> {
                        enterLoggedOut(gen)
                        return@launch
                    }
                    LiveResult.NotFound -> Log.w(TAG, "Keep-alive: channel not found")
                    // If the stream is already running, it is not aborted because of the limit.
                    LiveResult.Forbidden, LiveResult.TooManyLive -> Log.w(TAG, "Keep-alive rejected: $result")
                    is LiveResult.Failed -> Log.w(TAG, "Keep-alive failed: ${result.reason}")
                }
            }
        }
    }

    /** From the start of playback, fetches chat lines every 3 s from the largest known timestamp. */
    private fun launchChat(gen: Int, key: String) {
        if (chatJob?.isActive == true) return
        chatJob = scope.launch {
            while (isActive) {
                when (val result = api.chat(key, buffer.since())) {
                    is LiveResult.Ok -> {
                        buffer.add(result.value)
                        _chat.value = buffer.lines()
                    }
                    LiveResult.LoggedOut -> {
                        enterLoggedOut(gen)
                        return@launch
                    }
                    LiveResult.NotFound -> Log.w(TAG, "Live chat not found")
                    LiveResult.Forbidden, LiveResult.TooManyLive -> Log.w(TAG, "Live chat rejected: $result")
                    is LiveResult.Failed -> Log.w(TAG, "Live chat not retrievable: ${result.reason}")
                }
                delay(CHAT_POLL_MS)
            }
        }
    }

    /** Adopts title, game and viewers; empty values leave the previous state as it is. */
    private fun applyStatus(status: LiveStatus) {
        _state.update { current ->
            current.copy(
                title = status.title.ifBlank { current.title },
                game = status.game.ifBlank { current.game },
                viewers = status.viewers ?: current.viewers,
            )
        }
    }

    private fun cancelJobs() {
        pollJob?.cancel()
        pollJob = null
        keepAliveJob?.cancel()
        keepAliveJob = null
        chatJob?.cancel()
        chatJob = null
        reconnectJob?.cancel()
        reconnectJob = null
    }

    /** Result of the readiness loop, before the state is switched. */
    private sealed interface ReadyOutcome {
        data class Ready(val url: String) : ReadyOutcome
        data object Offline : ReadyOutcome
        data object GaveUp : ReadyOutcome
        data class Refused(val tooMany: Boolean) : ReadyOutcome
        data object LoggedOut : ReadyOutcome
    }

    private companion object {
        const val TAG = "StreamVaultLive"
        const val KEEP_ALIVE_MS = 10_000L
        const val CHAT_POLL_MS = 3_000L
        const val REPEATED_END_MS = 90_000L
        const val MAX_CONSECUTIVE_ERRORS = 8

        /** Fallback status for `Failed`: neither ready nor reported as offline, so just wait. */
        val NOT_READY = LiveStatus(
            ready = false,
            twitchLive = null,
            title = "",
            game = "",
            viewers = null,
            playlistUrl = null,
        )
    }
}
