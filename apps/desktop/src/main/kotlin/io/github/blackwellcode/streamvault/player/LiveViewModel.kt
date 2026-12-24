package io.github.blackwellcode.streamvault.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import io.github.blackwellcode.streamvault.data.ApiResult
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.ChatBadges
import io.github.blackwellcode.streamvault.data.StreamVaultClient
import io.github.blackwellcode.streamvault.desktop.live.StreamInfo
import io.github.blackwellcode.streamvault.desktop.live.StreamInfoSource
import io.github.blackwellcode.streamvault.desktop.live.StreamInfoTracker
import io.github.blackwellcode.streamvault.desktop.player.VlcVideoPlayer
import io.github.blackwellcode.streamvault.platform.Log
import java.io.IOException

/** Live session and libVLC playback for a channel. */
class LiveViewModel(
    private val client: StreamVaultClient,
    private val newPlayer: () -> VlcVideoPlayer,
    /** The live player shares volume and chat visibility with the VOD player. */
    val prefs: PlayerPrefs,
    private val elapsedMs: () -> Long = { System.nanoTime() / 1_000_000 },
) : ViewModel() {
    private val session = LiveSession(viewModelScope, client.asLiveApi(), elapsedMs, chatHistory = CHAT_HISTORY)
    val state = session.state
    val chat = session.chat
    private val _badges = MutableStateFlow(ChatBadges.Empty)
    val badges: StateFlow<ChatBadges> = _badges.asStateFlow()
    private val _muted = MutableStateFlow(false)
    val muted: StateFlow<Boolean> = _muted.asStateFlow()
    private val _player = MutableStateFlow<VlcVideoPlayer?>(null)
    val player: StateFlow<VlcVideoPlayer?> = _player.asStateFlow()
    private val streamInfoTracker = StreamInfoTracker(viewModelScope, StreamInfoSource(client::baseUrl, client.media)::fetch)
    /** Start time, recording status, etc. from `/api/twitch/stream/<login>`; null = not yet known. */
    val streamInfo: StateFlow<StreamInfo?> = streamInfoTracker.info

    private var badgesJob: Job? = null
    private var playerJob: Job? = null
    private var lagJob: Job? = null
    private var badgesChannel: String? = null
    private var stableJob: Job? = null
    private var volumeSaveJob: Job? = null
    private var unsavedVolume: Int? = null

    init {
        viewModelScope.launch {
            session.state.map { it.phase }.distinctUntilChanged().collect { phase ->
                if (phase is LivePhase.Playing) play(phase.url)
                else if (phase !is LivePhase.Reconnecting) releasePlayer()
            }
        }
    }

    fun open(channel: Channel) {
        badgesJob?.cancel()
        badgesChannel = channel.name
        _badges.value = ChatBadges.Empty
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

    fun close() {
        badgesJob?.cancel()
        badgesJob = null
        badgesChannel = null
        volumeSaveJob?.cancel()
        saveVolume()
        _badges.value = ChatBadges.Empty
        session.stop()
        streamInfoTracker.stop()
        releasePlayer()
    }

    fun retry(channel: Channel) = open(channel)

    fun togglePause() { _player.value?.togglePause() }

    /** Unmutes just like in the player; also applies to a player recreated after an error. */
    fun setVolume(volume: Int) {
        _muted.value = false
        _player.value?.setVolume(volume)
        unsavedVolume = volume
        volumeSaveJob?.cancel()
        // The slider reports every intermediate value: save only after a short pause.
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
        val next = !_muted.value
        _muted.value = next
        _player.value?.setMuted(next)
    }

    private fun play(url: String) {
        val p = _player.value ?: newPlayer().also { created ->
            // The slider only goes up to 100 here; the VOD player allows up to 200.
            created.setVolume((unsavedVolume ?: prefs.volume()).coerceAtMost(100))
            created.setMuted(_muted.value)
            _player.value = created
            observe(created)
        }
        p.open(url, 0, play = true, extraOptions = LIVE_OPTIONS)
        watchLag(p, url)
    }

    /**
     * When playback stalls (buffering, busy PC), libVLC falls behind the live edge and never catches up;
     * after a while the segments are gone from the server. From [LiveLagWatch.LIMIT_MS] behind, the stream is
     * therefore reopened at the live edge.
     */
    private fun watchLag(p: VlcVideoPlayer, url: String) {
        lagJob?.cancel()
        val watch = LiveLagWatch()
        lagJob = viewModelScope.launch {
            while (true) {
                delay(LAG_SAMPLE_MS)
                val s = p.state.value
                val lag = watch.sample(elapsedMs(), s.positionMs, s.isPlaying && !s.ended && !s.error) ?: continue
                if (_player.value !== p || (state.value.phase as? LivePhase.Playing)?.url != url) return@launch
                Log.w(TAG, "Live playback ${lag / 1000} s behind, jumping to the live edge")
                watch.reset()
                p.open(url, 0, play = true, extraOptions = LIVE_OPTIONS)
            }
        }
    }

    private fun observe(p: VlcVideoPlayer) {
        // VLC fires callbacks on its own threads; LiveSession is mutated only on Main.
        // An already released player (channel switch) must no longer affect the new stream.
        p.onPlaying = { viewModelScope.launch { if (_player.value === p) onPlaying() } }
        p.onEnded = {
            viewModelScope.launch {
                if (_player.value !== p) return@launch
                stableJob?.cancel()
                session.onStreamEnded()
            }
        }
        playerJob?.cancel()
        playerJob = viewModelScope.launch {
            p.state.map { it.error }.distinctUntilChanged().collect { error -> if (error) onPlayerError() }
        }
    }

    /**
     * Only stable playback resets the failed-attempt count: otherwise a stream that starts briefly
     * and drops again would reconnect forever.
     */
    private fun onPlaying() {
        stableJob?.cancel()
        stableJob = viewModelScope.launch {
            delay(STABLE_AFTER_MS)
            session.onPlaying()
        }
    }

    private fun onPlayerError() {
        stableJob?.cancel()
        val url = (state.value.phase as? LivePhase.Playing)?.url ?: return
        viewModelScope.launch {
            val code = probeMedia(url)
            Log.e(TAG, "Live playback error (HTTP ${code ?: "-"})")
            // Channel changed during the check: the old error must not affect the new stream.
            if ((state.value.phase as? LivePhase.Playing)?.url != url) return@launch
            session.onPlayerError()
        }
    }

    private suspend fun probeMedia(url: String): Int? = withContext(Dispatchers.IO) {
        try {
            client.media.newCall(Request.Builder().url(url).header("Range", "bytes=0-0").build()).execute().use { it.code }
        } catch (e: IOException) {
            Log.e(TAG, "Live media check failed", e)
            null
        } catch (e: IllegalArgumentException) {
            Log.e(TAG, "Invalid live media URL", e)
            null
        }
    }

    private fun releasePlayer() {
        playerJob?.cancel()
        playerJob = null
        lagJob?.cancel()
        lagJob = null
        stableJob?.cancel()
        _player.value?.release()
        _player.value = null
    }

    override fun onCleared() = close()

    private companion object {
        const val TAG = "StreamVaultLivePlayer"
        const val STABLE_AFTER_MS = 30_000L
        const val VOLUME_SAVE_DELAY_MS = 500L
        const val LAG_SAMPLE_MS = 1_000L

        /** 3 s buffer instead of the libVLC default of 1 s, so that short dropouts are bridged. */
        val LIVE_OPTIONS = listOf(":network-caching=3000")
    }
}
