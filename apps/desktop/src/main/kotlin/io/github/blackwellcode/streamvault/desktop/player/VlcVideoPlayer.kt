package io.github.blackwellcode.streamvault.desktop.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import io.github.blackwellcode.streamvault.desktop.media.MediaProxy
import io.github.blackwellcode.streamvault.platform.Log
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter
import uk.co.caprica.vlcj.player.component.EmbeddedMediaPlayerComponent
import java.awt.Color
import java.awt.Cursor
import java.awt.Point
import java.awt.Toolkit
import java.awt.image.BufferedImage
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import javax.swing.SwingUtilities

/** Playback state as needed by the UI. */
data class PlaybackState(
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val isPlaying: Boolean = false,
    val buffering: Boolean = false,
    val ended: Boolean = false,
    /** Error from libVLC (stream not retrievable, broken format). */
    val error: Boolean = false,
    val volume: Int = 100,
    val muted: Boolean = false,
    val rate: Float = 1f,
)

/** Control of a player without the video surface; replaced by a fake in tests. */
interface VideoPlayer {
    val state: StateFlow<PlaybackState>

    /**
     * With [play] = false, playback starts only with [play]() or [togglePause], at the position selected by then;
     * until that point [knownDurationMs] applies, so that the timeline already works.
     */
    fun open(
        upstreamUrl: String,
        startMs: Long = 0,
        play: Boolean = true,
        extraOptions: List<String> = emptyList(),
        knownDurationMs: Long = 0,
    )
    fun play()
    fun pause()
    fun togglePause()
    fun seekTo(ms: Long)
    fun seekBy(deltaMs: Long)
    fun setRate(rate: Float)
    fun setVolume(volume: Int)

    /** Like [setVolume], but leaves the mute state unchanged (sleep timer fade-out). */
    fun setVolumeKeepingMute(volume: Int)
    fun setMuted(muted: Boolean)
    fun release()
}

/** Mouse input on the native video surface; calls arrive on the EDT. */
interface SurfaceInput {
    fun click()
    fun doubleClick()
    fun moved()

    /** [rotation] < 0 = wheel up. */
    fun wheel(rotation: Int)

    /** Left button pressed and mouse moved; exactly once per drag. */
    fun dragged() {}
}

/**
 * A libVLC player in a Swing component. All URLs go through [MediaProxy], so that the
 * session cookie is sent along. Events arrive on VLC threads; calls back into libVLC therefore go
 * via `submit` (vlcj rule: never call directly into libVLC from callbacks).
 */
class VlcVideoPlayer(
    private val proxy: MediaProxy,
    /** Additional libVLC startup arguments for this player (e.g. [vlcAudioArgs]); empty = default. */
    private val libvlcArgs: Array<String> = emptyArray(),
) : VideoPlayer {

    private val _state = MutableStateFlow(PlaybackState())
    override val state: StateFlow<PlaybackState> = _state.asStateFlow()

    /** Called after playback ends (VLC thread). */
    @Volatile var onEnded: (() -> Unit)? = null

    /** Called on a playback error (VLC thread). */
    @Volatile var onError: (() -> Unit)? = null

    /** Called as soon as playback is running (VLC thread). */
    @Volatile var onPlaying: (() -> Unit)? = null

    /**
     * Mouse input on the video surface (EDT). The surface is a native window, Compose does not see
     * these events; the UI therefore hooks in here.
     */
    @Volatile var surfaceInput: SurfaceInput? = null

    private val clickGuard = OpeningClickGuard()

    val component: EmbeddedMediaPlayerComponent = onEdt {
        (if (libvlcArgs.isEmpty()) EmbeddedMediaPlayerComponent() else EmbeddedMediaPlayerComponent(*libvlcArgs)).apply {
            background = Color.BLACK
            val surface = videoSurfaceComponent()
            surface.background = Color.BLACK
            // Keyboard stays with Compose (player shortcuts).
            surface.isFocusable = false
            val mouse = object : MouseAdapter() {
                private var pressedAt: Point? = null

                override fun mousePressed(e: MouseEvent) {
                    pressedAt = e.point.takeIf { e.button == MouseEvent.BUTTON1 }
                }

                override fun mouseReleased(e: MouseEvent) {
                    pressedAt = null
                }

                override fun mouseDragged(e: MouseEvent) {
                    if ((pressedAt ?: return).distance(e.point) <= DRAG_SLOP_PX) return
                    pressedAt = null
                    surfaceInput?.dragged()
                }

                override fun mouseClicked(e: MouseEvent) {
                    if (e.button != MouseEvent.BUTTON1 || !clickGuard.accepts(e.clickCount)) return
                    when (e.clickCount) {
                        1 -> surfaceInput?.click()
                        2 -> surfaceInput?.doubleClick()
                    }
                }

                override fun mouseMoved(e: MouseEvent) {
                    surfaceInput?.moved()
                }

                override fun mouseWheelMoved(e: MouseWheelEvent) {
                    surfaceInput?.wheel(e.wheelRotation)
                }
            }
            surface.addMouseListener(mouse)
            surface.addMouseMotionListener(mouse)
            surface.addMouseWheelListener(mouse)
        }
    }

    private val mp: MediaPlayer get() = component.mediaPlayer()

    @Volatile private var released = false

    private val seekGuard = SeekGuard()

    /** Most recently opened URL; after the end, libVLC must open it again. */
    @Volatile private var openedUrl: String? = null

    /** Media played to the end or not started yet: libVLC accepts no seeks until it is opened (again). */
    @Volatile private var needsOpen = false

    init {
        mp.events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
            override fun playing(mediaPlayer: MediaPlayer) {
                // Events arriving after release() must no longer keep the screen awake.
                if (released) return
                needsOpen = false
                _state.update { it.copy(isPlaying = true, buffering = false, ended = false, error = false) }
                DisplayKeepAwake.hold(this@VlcVideoPlayer)
                onPlaying?.invoke()
            }

            override fun paused(mediaPlayer: MediaPlayer) {
                _state.update { it.copy(isPlaying = false) }
                DisplayKeepAwake.release(this@VlcVideoPlayer)
            }

            override fun stopped(mediaPlayer: MediaPlayer) {
                _state.update { it.copy(isPlaying = false, buffering = false) }
                DisplayKeepAwake.release(this@VlcVideoPlayer)
            }

            override fun finished(mediaPlayer: MediaPlayer) {
                needsOpen = true
                _state.update { it.copy(isPlaying = false, buffering = false, ended = true) }
                DisplayKeepAwake.release(this@VlcVideoPlayer)
                onEnded?.invoke()
            }

            override fun error(mediaPlayer: MediaPlayer) {
                _state.update { it.copy(isPlaying = false, buffering = false, error = true) }
                DisplayKeepAwake.release(this@VlcVideoPlayer)
                onError?.invoke()
            }

            override fun buffering(mediaPlayer: MediaPlayer, newCache: Float) =
                _state.update { it.copy(buffering = newCache < 100f) }

            override fun timeChanged(mediaPlayer: MediaPlayer, newTime: Long) {
                if (seekGuard.accepts(newTime)) _state.update { it.copy(positionMs = newTime) }
            }

            override fun lengthChanged(mediaPlayer: MediaPlayer, newLength: Long) =
                _state.update { it.copy(durationMs = newLength) }
        })
    }

    /**
     * Opens [upstreamUrl] (absolute server URL) via the proxy. [startMs] > 0 seeks directly there
     * at start.
     */
    override fun open(upstreamUrl: String, startMs: Long, play: Boolean, extraOptions: List<String>, knownDurationMs: Long) {
        if (released) return
        openedUrl = upstreamUrl
        needsOpen = !play
        clickGuard.opened()
        if (!play) {
            _state.update { PlaybackState(startMs, knownDurationMs, volume = it.volume, muted = it.muted, rate = it.rate) }
            seekGuard.clear()
            return
        }
        // libVLC plays local files (file: URI) directly; only server media goes through the proxy.
        val mrl = try {
            if (upstreamUrl.startsWith("file:")) upstreamUrl else proxy.proxyUrl(upstreamUrl)
        } catch (e: IllegalStateException) {
            Log.e(TAG, "Media URL cannot be played via the proxy", e)
            _state.update { it.copy(isPlaying = false, buffering = false, error = true) }
            return
        }
        val options = buildList {
            if (startMs > 0) add(":start-time=${startMs / 1000.0}")
            addAll(extraOptions)
        }.toTypedArray()
        _state.update { PlaybackState(positionMs = startMs, volume = it.volume, muted = it.muted, rate = it.rate, buffering = true) }
        if (startMs > 0) seekGuard.begin(startMs, SeekGuard.START_TIMEOUT_MS) else seekGuard.clear()
        whenDisplayable {
            mp.submit {
                if (released) return@submit
                mp.media().play(mrl, *options)
                mp.controls().setRate(_state.value.rate)
                mp.audio().setVolume(_state.value.volume)
                mp.audio().isMute = _state.value.muted
            }
        }
    }

    /**
     * At startup vlcj attaches the video to the native window of the surface; that only exists once
     * Compose has inserted the SwingPanel. Until then, startup waits.
     */
    private fun whenDisplayable(block: () -> Unit) = SwingUtilities.invokeLater {
        val surface = component.videoSurfaceComponent()
        if (surface.isDisplayable) {
            if (!released) block()
            return@invokeLater
        }
        surface.addHierarchyListener(object : HierarchyListener {
            override fun hierarchyChanged(e: HierarchyEvent) {
                if (e.changeFlags and HierarchyEvent.DISPLAYABILITY_CHANGED.toLong() == 0L) return
                if (!surface.isDisplayable) return
                surface.removeHierarchyListener(this)
                if (!released) block()
            }
        })
    }

    /** Control command to libVLC; after [release] (e.g. late key presses, sleep fade) it has no effect. */
    private fun vlc(block: () -> Unit) {
        if (released) return
        mp.submit { if (!released) block() }
    }

    /** After the end or before the first start, the media is opened at the position chosen (via [seekTo]). */
    override fun play() {
        val url = openedUrl
        if (needsOpen && url != null) open(url, _state.value.positionMs) else vlc { mp.controls().play() }
    }

    override fun pause() = vlc { mp.controls().setPause(true) }

    override fun togglePause() = if (needsOpen) play() else vlc { mp.controls().pause() }

    override fun seekTo(ms: Long) {
        val target = ms.coerceAtLeast(0)
        _state.update { it.copy(positionMs = target, ended = false) }
        // After the end, setTime has no effect; play() then starts at that position.
        if (needsOpen) return
        seekGuard.begin(target)
        vlc { mp.controls().setTime(target) }
    }

    override fun seekBy(deltaMs: Long) = seekTo(_state.value.positionMs + deltaMs)

    override fun setRate(rate: Float) {
        _state.update { it.copy(rate = rate) }
        vlc { mp.controls().setRate(rate) }
    }

    override fun setVolume(volume: Int) {
        val v = volume.coerceIn(0, 200)
        _state.update { it.copy(volume = v, muted = false) }
        vlc {
            mp.audio().setVolume(v)
            mp.audio().isMute = false
        }
    }

    override fun setVolumeKeepingMute(volume: Int) {
        val v = volume.coerceIn(0, 200)
        _state.update { it.copy(volume = v) }
        vlc { mp.audio().setVolume(v) }
    }

    override fun setMuted(muted: Boolean) {
        _state.update { it.copy(muted = muted) }
        vlc { mp.audio().isMute = muted }
    }

    /** Hides the mouse pointer over the video (idle in fullscreen). */
    fun setCursorHidden(hidden: Boolean) = SwingUtilities.invokeLater {
        if (released) return@invokeLater
        component.videoSurfaceComponent().cursor = if (hidden) blankCursor else Cursor.getDefaultCursor()
    }

    fun stop() {
        if (released) return
        mp.submit { mp.controls().stop() }
    }

    override fun release() {
        if (released) return
        released = true
        DisplayKeepAwake.release(this)
        onEnded = null
        onError = null
        onPlaying = null
        surfaceInput = null
        onEdt { component.release() }
    }

    private companion object {
        const val TAG = "VlcVideoPlayer"

        /** Only from this distance is a press on the video a drag and not a click. */
        const val DRAG_SLOP_PX = 6.0

        val blankCursor: Cursor by lazy {
            Toolkit.getDefaultToolkit().createCustomCursor(
                BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB),
                Point(0, 0),
                "blank",
            )
        }

        fun <T> onEdt(block: () -> T): T {
            if (SwingUtilities.isEventDispatchThread()) return block()
            var result: Result<T>? = null
            SwingUtilities.invokeAndWait { result = runCatching(block) }
            return result!!.getOrThrow()
        }
    }
}

/** Shows the video of [player] (heavyweight Swing surface). */
@Composable
fun VideoSurface(player: VlcVideoPlayer, modifier: Modifier = Modifier) {
    // SwingPanel calls factory only once: otherwise a new player would never get its window and would not start.
    key(player) {
        SwingPanel(
            background = androidx.compose.ui.graphics.Color.Black,
            modifier = modifier,
            factory = { player.component },
        )
    }
}

/**
 * libVLC arguments for "normalize volume": normvol filter (included in plugins/audio_filter).
 * In vlcj, custom arguments replace the player's default arguments; that is why these are included.
 * Empty = vlcj default (constructor without arguments).
 */
fun vlcAudioArgs(normalize: Boolean): Array<String> =
    if (normalize) VLCJ_EMBEDDED_DEFAULT_ARGS + "--audio-filter=normvol" else emptyArray()

/** Like `MediaPlayerComponentDefaults.EMBEDDED_MEDIA_PLAYER_ARGS` in vlcj 4.12 (not public there). */
internal val VLCJ_EMBEDDED_DEFAULT_ARGS = arrayOf(
    "--video-title=vlcj video output",
    "--no-snapshot-preview",
    "--quiet",
    "--intf=dummy",
)
