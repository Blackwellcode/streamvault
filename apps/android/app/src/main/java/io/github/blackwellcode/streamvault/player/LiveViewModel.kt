package io.github.blackwellcode.streamvault.player

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.C
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import io.github.blackwellcode.streamvault.StreamVaultApp
import io.github.blackwellcode.streamvault.live.StreamInfo
import io.github.blackwellcode.streamvault.live.StreamInfoSource
import io.github.blackwellcode.streamvault.live.StreamInfoTracker
import io.github.blackwellcode.streamvault.live.StreamerPictures
import io.github.blackwellcode.streamvault.data.ApiResult
import io.github.blackwellcode.streamvault.data.ChatBadges
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.LiveChatLine
import io.github.blackwellcode.streamvault.data.StreamVaultClient

/**
 * Holds the live player: [LiveSession] provides phase, metadata and chat, this ViewModel
 * builds ExoPlayer for [LivePhase.Playing] and reports playback errors back.
 */
@OptIn(UnstableApi::class)
class LiveViewModel(app: Application) : AndroidViewModel(app) {

    private val client: StreamVaultClient = (app as StreamVaultApp).client
    private val alerts = (app as StreamVaultApp).liveAlerts
    private val leveling = PlayerLeveling(viewModelScope, (app as StreamVaultApp).volumeLeveling.enabled)

    private val session = LiveSession(
        scope = viewModelScope,
        api = client.asLiveApi(),
        clock = { SystemClock.elapsedRealtime() },
    )

    /** Phase, metadata and chat of the session; collected by the UI. */
    val state: StateFlow<LiveUiState> = session.state
    val chat: StateFlow<List<LiveChatLine>> = session.chat
    private val _badges = MutableStateFlow(ChatBadges.Empty)
    val badges: StateFlow<ChatBadges> = _badges.asStateFlow()
    private val streamInfoTracker = StreamInfoTracker(viewModelScope, StreamInfoSource(client::baseUrl, client.media)::fetch)

    /** Start time and recording status from `/api/twitch/stream/<login>`; null = not known (yet). */
    val streamInfo: StateFlow<StreamInfo?> = streamInfoTracker.info
    private var badgesJob: Job? = null
    private var badgesChannel: String? = null
    private val _muted = MutableStateFlow(false)
    val muted: StateFlow<Boolean> = _muted.asStateFlow()
    private val startPolicy = LiveStartPolicy()
    private val _sleepTimer = MutableStateFlow(SleepTimerState.Off)
    val sleepTimer: StateFlow<SleepTimerState> = _sleepTimer.asStateFlow()
    private val sleepController = SleepTimer(viewModelScope, object : SleepTimerTarget {
        override var volume: Float
            get() = player?.volume ?: if (_muted.value) 0f else 1f
            set(value) { player?.volume = value }
        override fun pause() {
            startPolicy.onSleepPause(hasPlayer = player != null)
            player?.pause()
        }
    })

    /**
     * For the UI (PlayerView); null while no playback is running. Compose state,
     * so that PlayerView reliably gets the player, which is only built at [LivePhase.Playing].
     */
    var player: ExoPlayer? by mutableStateOf(null)
        private set

    /** Channel that is actually playing or just starting; null also when paused, there the player only shows a stale frame. */
    val playingKey: String?
        get() = state.value.key?.takeIf { state.value.phase.active && player?.playWhenReady != false }

    private val catchUp = StallCatchUp()

    /** Distance to the live edge; null while it is unknown. */
    private fun liveOffsetMs(): Long? =
        player?.takeIf { it.isCurrentMediaItemLive }?.currentLiveOffset?.takeIf { it != C.TIME_UNSET }

    private val listener = object : Player.Listener {
        override fun onPlayerError(error: PlaybackException) {
            val code = (error.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
            Log.e(TAG, "Live playback error (HTTP ${code ?: "-"})", error)
            session.onPlayerError()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            session.setPollConditions(playbackRunning = isPlaying, foreground = appForeground)
            trackWatching(isPlaying)
            if (isPlaying) session.onPlaying()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_ENDED -> session.onStreamEnded()
                Player.STATE_BUFFERING -> catchUp.onBuffering(liveOffsetMs())
                Player.STATE_READY -> if (catchUp.onReady(liveOffsetMs())) {
                    Log.i(TAG, "Too far back after an interruption, jumping to the live edge")
                    seekToLiveEdge()
                }
            }
        }

        override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK) catchUp.onSeek()
        }
    }

    /** App visible? Together with playback, this decides keep-alive and chat polling. */
    private var appForeground = true

    private var backgroundVideoJob: Job? = null

    private val watchLog = LiveWatchLog(app)
    private var watchJob: Job? = null

    /** Channel (as in the library) whose playback is recorded for the later VOD. */
    private var watchChannel: String? = null

    /** Other people's channels from the Twitch browser cannot be clipped. */
    private var clippable = true

    init {
        viewModelScope.launch { sleepController.state.collect { _sleepTimer.value = it } }
        // Here instead of in the UI: it rests in the background, audio can still be playing then.
        viewModelScope.launch { session.watched.collect { alerts.watching(it?.lowercase()) } }
        // Only phase changes trigger: new metadata during playback does not reload the stream.
        viewModelScope.launch {
            session.state.map { it.phase }.distinctUntilChanged().collect { phase ->
                if (phase is LivePhase.Playing) play(phase.url)
            }
        }
    }

    /** Opens the channel's live stream. */
    fun open(channel: Channel) {
        badgesJob?.cancel()
        badgesChannel = channel.name
        startPolicy.onOpen()
        _badges.value = ChatBadges.Empty
        // Different channel (tap on an alert): the old stream must not keep playing until the new one is ready.
        if (state.value.key != channel.liveKey) releasePlayer() else stopWatching()
        // Same channel opened again: an earlier pause no longer applies.
        player?.playWhenReady = true
        watchChannel = channel.name.takeUnless { channel.foreign }
        clippable = !channel.foreign
        session.start(channel.liveKey, channel.displayName)
        streamInfoTracker.start(channel.liveKey)
        badgesJob = viewModelScope.launch {
            when (val result = client.chatBadges(channel.name)) {
                is ApiResult.Ok -> if (badgesChannel == channel.name) _badges.value = result.value
                ApiResult.LoggedOut -> Log.w(TAG, "Live chat badges could not be loaded because the session expired")
                else -> Log.e(TAG, "Live chat badges could not be loaded: $result")
            }
        }
    }

    /** Closes the stream and releases the player. */
    fun close() {
        badgesJob?.cancel()
        badgesJob = null
        badgesChannel = null
        _badges.value = ChatBadges.Empty
        sleepController.cancel()
        session.stop()
        streamInfoTracker.stop()
        releasePlayer()
    }

    fun toggleMute() {
        _muted.value = !_muted.value
        player?.volume = if (_muted.value) 0f else 1f
    }

    fun setSleepTimer(option: SleepTimerOption) {
        sleepController.select(option)
    }

    /** Jumps to the live edge of the playlist. */
    fun seekToLiveEdge() {
        player?.seekToDefaultPosition()
    }

    /** true when playback is more than 15 s behind the live edge. */
    fun isBehindLive(): Boolean {
        val p = player ?: return false
        return p.isCurrentMediaItemLive && p.currentLiveOffset > 15_000L
    }

    /**
     * Seconds between playback position and the end of the live playlist, so that a clip ends
     * where the viewer currently is; null without running live playback.
     */
    fun liveBehindSec(): Double? = player?.let(ClipTrigger::liveBehindSec)

    /** App visible again: only resume what was playing before leaving (a pause stays paused). */
    fun onStart() {
        appForeground = true
        streamInfoTracker.setForeground(true)
        restoreVideoTrack()
        session.setPollConditions(playbackRunning = player?.isPlaying == true, foreground = true)
        // During a reconnect too: the player then starts as soon as the stream is back.
        if (startPolicy.onReturn()) player?.play()
    }

    /** App invisible: pause so that no data is used in the background. */
    fun onStop(keepPlaying: Boolean) {
        appForeground = false
        streamInfoTracker.setForeground(false)
        val p = player
        if (p == null) {
            // Stream still loading: only start playing on return.
            if (keepPlaying) startPolicy.onKeptPlaying() else startPolicy.onPaused(wasPlaying = null)
            session.setPollConditions(playbackRunning = false, foreground = false)
            return
        }
        // If a reconnect is currently running, that counts as running playback (the player is then on IDLE).
        val reconnecting = state.value.phase is LivePhase.Reconnecting && p.playWhenReady
        if (keepPlaying && (reconnecting || BackgroundPolicy.wantsPlayback(p.playWhenReady, p.playbackState))) {
            startPolicy.onKeptPlaying()
            session.setPollConditions(playbackRunning = true, foreground = false)
            backgroundVideoJob?.cancel()
            backgroundVideoJob = viewModelScope.launch {
                delay(BackgroundPolicy.VIDEO_OFF_MS)
                // Audio only: do not keep decoding the invisible picture (battery).
                if (!appForeground) player?.let { setVideoTrackEnabled(it, false) }
            }
            return
        }
        restoreVideoTrack()
        startPolicy.onPaused(wasPlaying = p.playWhenReady)
        p.pause()
        session.setPollConditions(playbackRunning = false, foreground = false)
    }

    private fun restoreVideoTrack() {
        backgroundVideoJob?.cancel()
        backgroundVideoJob = null
        player?.let { setVideoTrackEnabled(it, true) }
    }

    override fun onCleared() {
        close()
        alerts.watching(null)
    }

    /** Plays [url]; an existing player reloads the new media. */
    private fun play(url: String) {
        catchUp.reset()
        val existing = player
        if (existing == null) {
            val p = newPlayer(getApplication(), client.media, leveling, listener)
            p.setMediaItem(mediaItem(url))
            BackgroundPlayback.attach(getApplication(), p) { state.value.key?.takeIf { clippable }?.let(ClipTarget::Live) }
            p.volume = if (_muted.value) 0f else 1f
            p.prepare()
            p.playWhenReady = startPolicy.startsNewPlayer
            player = p
        } else {
            existing.setMediaItem(mediaItem(url))
            existing.volume = if (_muted.value) 0f else 1f
            // playWhenReady stays as it is: a pause survives the reconnect.
            existing.prepare()
        }
    }

    private fun mediaItem(url: String): MediaItem = MediaItem.Builder()
        .setUri(Uri.parse(url))
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(state.value.title.ifBlank { state.value.displayName })
                .setArtist(state.value.displayName)
                .setArtworkUri(state.value.key?.let(StreamerPictures::artworkUri))
                .build(),
        )
        // The server playlist `/live/playlist/<k>` has no .m3u8 extension; without a type,
        // ExoPlayer would treat it as a plain file (UnrecognizedInputFormatException).
        .setMimeType(MimeTypes.APPLICATION_M3U8)
        .setLiveConfiguration(MediaItem.LiveConfiguration.Builder().setTargetOffsetMs(LIVE_TARGET_OFFSET_MS).build())
        .build()

    /** Records during playback which part of the stream was watched live. */
    private fun trackWatching(playing: Boolean) {
        if (!playing) {
            stopWatching()
            return
        }
        if (watchJob?.isActive == true) return
        watchJob = viewModelScope.launch {
            while (true) {
                recordWatched()
                delay(LiveWatchLog.TICK_MS)
            }
        }
    }

    private fun stopWatching() {
        if (watchJob == null) return
        watchJob?.cancel()
        watchJob = null
        recordWatched()
    }

    private fun recordWatched() {
        val channel = watchChannel ?: return
        val behindMs = ((liveBehindSec() ?: return) * 1_000).toLong()
        watchLog.record(channel, System.currentTimeMillis() - behindMs)
    }

    private fun releasePlayer() {
        stopWatching()
        backgroundVideoJob?.cancel()
        backgroundVideoJob = null
        player?.shutDown(leveling, listener)
        player = null
    }

    private companion object {
        const val TAG = "StreamVaultLivePlayer"
        const val LIVE_TARGET_OFFSET_MS = 6_000L
    }
}
