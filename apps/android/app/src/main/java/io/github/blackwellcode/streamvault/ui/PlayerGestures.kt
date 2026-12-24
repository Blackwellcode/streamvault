package io.github.blackwellcode.streamvault.ui

import android.content.Context
import android.media.AudioManager
import android.provider.Settings
import android.util.Log
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.Window
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure math functions for player gestures; free of Android dependencies and therefore testable.
 */
internal object GestureMath {

    const val HOLD_SPEED = 2f

    fun shouldHoldSpeed(isPlaying: Boolean, currentSpeed: Float): Boolean =
        isPlaying && currentSpeed < HOLD_SPEED

    /** Target position in ms, clamped to the valid range. Unknown duration (≤ 0) clamps only the lower bound. */
    fun seekTarget(positionMs: Long, durationMs: Long, deltaMs: Long): Long {
        val target = positionMs + deltaMs
        return if (durationMs <= 0L) target.coerceAtLeast(0L) else target.coerceIn(0L, durationMs)
    }

    /** Fraction of the height covered by a vertical movement; swiping up yields a positive value. */
    fun dragFraction(dyPx: Float, heightPx: Float): Float {
        if (heightPx <= 0f) return 0f
        return (-dyPx / heightPx).coerceIn(-1f, 1f)
    }

    /** Shift a level by a fraction, clamping the result to [0, 1]. */
    fun adjustLevel(start: Float, fraction: Float): Float = (start + fraction).coerceIn(0f, 1f)

    /** Map a level to an integer index clamped to [0, maxIndex]. */
    fun volumeIndex(level: Float, maxIndex: Int): Int {
        if (maxIndex <= 0) return 0
        return (level * maxIndex).roundToInt().coerceIn(0, maxIndex)
    }

    /** Side based on x-position; the exact center counts as right. */
    fun sideOf(x: Float, width: Float): GestureSide =
        if (x < width / 2f) GestureSide.Left else GestureSide.Right

    /** Seconds display: sums consecutive taps on the same side within the time window, otherwise resets. */
    fun accumulateSeconds(
        previous: Int,
        sameSide: Boolean,
        withinWindow: Boolean,
        step: Int = 10,
    ): Int = if (sameSide && withinWindow) previous + step else step

    /**
     * Scale at which the fitted video (frame [frameW]×[frameH]) completely fills the area
     * [viewW]×[viewH]; at least 1. Unknown dimensions (≤ 0) return 1.
     */
    fun fillScale(viewW: Float, viewH: Float, frameW: Float, frameH: Float): Float {
        if (viewW <= 0f || viewH <= 0f || frameW <= 0f || frameH <= 0f) return 1f
        return maxOf(viewW / frameW, viewH / frameH, 1f)
    }

    /** Scale for a zoom level: 0 = full frame (1×), 1 = area filled ([fillScale]×). */
    fun zoomScale(zoom: Float, fillScale: Float): Float =
        1f + zoom.coerceIn(0f, 1f) * (fillScale.coerceAtLeast(1f) - 1f)

    /**
     * Zoom level after a pinch step by [factor]: scale grows multiplicatively
     * and stays between 1× and [fillScale]×. Always 0 when there is no slack (aspect ratio matches).
     */
    fun zoomAfterPinch(zoom: Float, factor: Float, fillScale: Float): Float {
        if (fillScale <= 1f + MIN_ZOOM_RANGE || factor <= 0f) return 0f
        val scale = (zoomScale(zoom, fillScale) * factor).coerceIn(1f, fillScale)
        return ((scale - 1f) / (fillScale - 1f)).coerceIn(0f, 1f)
    }

    /** Slack threshold below which zoom is not offered (video fits practically exactly). */
    private const val MIN_ZOOM_RANGE = 0.01f
}

/** Side of the player window where a gesture starts. */
enum class GestureSide { Left, Right }

/** Type of level adjusted by a gesture (swipe: brightness/volume, pinch: zoom). */
enum class LevelKind { Brightness, Volume, Zoom }

/** Callbacks from the player gesture listener to the UI. */
interface PlayerGestureCallbacks {
    fun onSeekFeedback(side: GestureSide, seconds: Int)
    fun onLevel(kind: LevelKind, level: Float)
    fun onGestureEnd()
    fun onHoldSpeed(active: Boolean) = Unit
}

/**
 * Touch listener for the player: tap, double-tap, vertical swipe, and pinch.
 * The actual math lives in [GestureMath]; levels are applied directly to the window or
 * [AudioManager].
 */
@OptIn(UnstableApi::class)
class PlayerGestureListener(
    context: Context,
    private val view: PlayerView,
    private val playerProvider: () -> Player?,
    private val windowProvider: () -> Window?,
    private val callbacks: PlayerGestureCallbacks,
    /**
     * Pinch: new zoom level (0 = whole image, 1 = filled); [final] = gesture ended,
     * only save then.
     */
    private val onZoomChange: (zoom: Float, final: Boolean) -> Unit = { _, _ -> },
) : View.OnTouchListener {

    /** Turns off all gestures; when off, touches remain available to other receivers. */
    var enabled = true
        set(value) {
            field = value
            if (!value) endHoldSpeed()
        }

    var holdSpeedEnabled = false
        set(value) {
            field = value
            if (!value) endHoldSpeed()
        }

    private var speedBeforeHold: PlaybackParameters? = null

    var seekStepMs: Long = 10_000L

    /** Pinch zoom only where the video fills the whole area (landscape without chat column, no PiP). */
    var zoomEnabled = false
        set(value) {
            field = value
            applyZoom()
        }

    /** Current zoom level; the UI sets it, the listener then scales the image accordingly. */
    var zoom = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            applyZoom()
        }

    /** Frame of the fitted video (RESIZE_MODE_FIT); only it is scaled, PlayerView clips. */
    private val contentFrame: View? = view.findViewById(androidx.media3.ui.R.id.exo_content_frame)

    private val relayout = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> applyZoom() }

    init {
        // New video size (aspect ratio) or new area (rotation, chat mode) → rescale.
        view.addOnLayoutChangeListener(relayout)
        contentFrame?.addOnLayoutChangeListener(relayout)
    }

    private fun currentFillScale(): Float {
        val frame = contentFrame ?: return 1f
        return GestureMath.fillScale(
            view.width.toFloat(),
            view.height.toFloat(),
            frame.width.toFloat(),
            frame.height.toFloat(),
        )
    }

    /** Sets the magnification on the video frame; always 1× without zoom permission. */
    fun applyZoom() {
        val frame = contentFrame ?: return
        val scale = if (zoomEnabled) GestureMath.zoomScale(zoom, currentFillScale()) else 1f
        if (frame.scaleX != scale) frame.scaleX = scale
        if (frame.scaleY != scale) frame.scaleY = scale
    }

    private val appContext = context.applicationContext
    private val audioManager =
        appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val resolver = appContext.contentResolver

    private var startX = 0f
    private var startY = 0f
    private var activeSide: GestureSide? = null
    private var activeKind: LevelKind? = null
    private var startLevel: Float? = null

    private var lastSeekSide: GestureSide? = null
    private var lastSeekSeconds = 0
    private var lastSeekAtMs = 0L

    /** A single tap in the seek chain has seeked; the control bar then stays unchanged. */
    private var tapWasSeek = false

    /** After pinching, no brightness/volume swipe until release. */
    private var scaled = false

    /** Zoomed in this gesture; report once finally on release (save). */
    private var zoomed = false

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onLongPress(e: MotionEvent) {
                if (!holdSpeedEnabled || scaled || scaleDetector.isInProgress || activeSide != null) return
                val player = playerProvider() ?: return
                if (GestureMath.shouldHoldSpeed(player.isPlaying, player.playbackParameters.speed)) {
                    speedBeforeHold = player.playbackParameters
                    player.setPlaybackParameters(PlaybackParameters(GestureMath.HOLD_SPEED))
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    callbacks.onHoldSpeed(true)
                }
            }

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (speedBeforeHold != null) return true
                if (tapWasSeek) {
                    tapWasSeek = false
                    return true
                }
                view.performClick()
                return true
            }

            // Further taps shortly after a double tap continue the chain (10, 20, 30 s);
            // otherwise GestureDetector reports the third tap as a new single tap.
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                if (speedBeforeHold != null) return true
                tapWasSeek = SystemClock.uptimeMillis() - lastSeekAtMs <= DOUBLE_TAP_WINDOW_MS
                if (tapWasSeek) seekStep(e)
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (speedBeforeHold != null) return true
                seekStep(e)
                return true
            }

            override fun onScroll(
                e1: MotionEvent?,
                e2: MotionEvent,
                distanceX: Float,
                distanceY: Float,
            ): Boolean {
                if (speedBeforeHold != null || scaled || scaleDetector.isInProgress) return false
                val height = view.height.toFloat()
                val width = view.width.toFloat()
                if (height <= 0f || width <= 0f) return false
                if (startY < height * EDGE_FRACTION || startY > height * (1f - EDGE_FRACTION)) {
                    return false
                }

                val totalDy = e2.y - startY
                val totalDx = e2.x - startX
                if (activeSide == null && abs(totalDy) <= 1.5f * abs(totalDx)) return false

                val side = activeSide
                    ?: GestureMath.sideOf(startX, width).also { activeSide = it }
                val kind = activeKind ?: when (side) {
                    GestureSide.Left -> LevelKind.Brightness
                    GestureSide.Right -> LevelKind.Volume
                }.also { activeKind = it }

                val base = startLevel ?: currentLevel(kind)?.also { startLevel = it } ?: return false
                val level = GestureMath.adjustLevel(
                    base,
                    GestureMath.dragFraction(totalDy, height),
                )
                applyLevel(kind, level)
                callbacks.onLevel(kind, level)
                return true
            }
        },
    )

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (speedBeforeHold != null) return true
                scaled = true
                if (!zoomEnabled) return true
                // Continuous: fingers apart enlarges, together shrinks, up to at most filled.
                val next = GestureMath.zoomAfterPinch(zoom, detector.scaleFactor, currentFillScale())
                // Report nothing if unchanged (e.g. video fits exactly), otherwise the saved zoom would be lost.
                if (next == zoom) return true
                zoom = next
                zoomed = true
                onZoomChange(next, false)
                callbacks.onLevel(LevelKind.Zoom, next)
                return true
            }
        },
    ).apply { isQuickScaleEnabled = false }

    override fun onTouch(v: View, event: MotionEvent): Boolean {
        if (!enabled) return false

        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            startX = event.x
            startY = event.y
            activeSide = null
            activeKind = null
            startLevel = null
            scaled = false
        }

        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                endHoldSpeed()
                if (zoomed) {
                    zoomed = false
                    onZoomChange(zoom, true)
                }
                activeSide = null
                activeKind = null
                startLevel = null
                callbacks.onGestureEnd()
            }
        }
        return true
    }

    fun endHoldSpeed() {
        val before = speedBeforeHold ?: return
        speedBeforeHold = null
        playerProvider()?.setPlaybackParameters(before)
        callbacks.onHoldSpeed(false)
    }

    /** One seek step; the display accumulates within the chain (10, 20, 30 s). */
    private fun seekStep(e: MotionEvent) {
        val side = GestureMath.sideOf(e.x, view.width.toFloat())
        val now = SystemClock.uptimeMillis()
        val sameSide = side == lastSeekSide
        val withinWindow = now - lastSeekAtMs <= DOUBLE_TAP_WINDOW_MS
        val stepSeconds = (seekStepMs / 1_000L).toInt()
        val seconds = GestureMath.accumulateSeconds(lastSeekSeconds, sameSide, withinWindow, stepSeconds)
        lastSeekSide = side
        lastSeekSeconds = seconds
        lastSeekAtMs = now
        val deltaMs = if (side == GestureSide.Left) -seekStepMs else seekStepMs
        playerProvider()?.let { player ->
            player.seekTo(GestureMath.seekTarget(player.currentPosition, player.duration, deltaMs))
        }
        callbacks.onSeekFeedback(side, seconds)
    }

    /** Current level before the gesture; brightness prefers the window override. */
    private fun currentLevel(kind: LevelKind): Float? = when (kind) {
        LevelKind.Brightness -> {
            val window = windowProvider() ?: return null
            val override = window.attributes.screenBrightness
            if (override >= 0f) override else systemBrightness()
        }

        LevelKind.Volume -> {
            val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            if (max <= 0) 0f else audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
        }

        // Zoom is via pinching, never via swiping.
        LevelKind.Zoom -> null
    }

    /** System brightness as fallback when the window sets no value of its own. */
    private fun systemBrightness(): Float = try {
        (Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS) / 255f).coerceIn(0f, 1f)
    } catch (e: Settings.SettingNotFoundException) {
        Log.w(TAG, "System brightness not readable, using 0.5", e)
        0.5f
    }

    /** Sets the calculated level on the window (brightness) or on AudioManager (volume). */
    private fun applyLevel(kind: LevelKind, level: Float) {
        when (kind) {
            LevelKind.Brightness -> {
                val window = windowProvider() ?: return
                val attributes = window.attributes
                // Never fully 0: some devices then turn the screen black.
                attributes.screenBrightness = level.coerceAtLeast(MIN_BRIGHTNESS)
                window.attributes = attributes
            }

            LevelKind.Volume -> {
                val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                audioManager.setStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    GestureMath.volumeIndex(level, max),
                    0,
                )
            }

            LevelKind.Zoom -> Unit
        }
    }

    private companion object {
        const val TAG = "StreamVaultGestures"
        const val DOUBLE_TAP_WINDOW_MS = 800L
        const val MIN_BRIGHTNESS = 0.01f
        const val EDGE_FRACTION = 0.08f
    }
}

/**
 * Visible state of the gesture feedback. The Composable [GestureFeedback] hides
 * the indicators itself after the timeouts expire.
 */
class GestureFeedbackState : PlayerGestureCallbacks {

    var holdSpeed by mutableStateOf(false)
        private set

    override fun onHoldSpeed(active: Boolean) {
        holdSpeed = active
    }

    var seekSide by mutableStateOf<GestureSide?>(null)
        private set
    var seekSeconds by mutableStateOf(0)
        private set
    var seekTimestampMs by mutableStateOf(0L)
        private set
    var seekVisible by mutableStateOf(false)
        private set

    var levelKind by mutableStateOf<LevelKind?>(null)
        private set
    var level by mutableStateOf(0f)
        private set
    var levelVisible by mutableStateOf(false)
        private set
    var levelEndTimestampMs by mutableStateOf(0L)
        private set

    override fun onSeekFeedback(side: GestureSide, seconds: Int) {
        seekSide = side
        seekSeconds = seconds
        seekTimestampMs = SystemClock.uptimeMillis()
        seekVisible = true
    }

    override fun onLevel(kind: LevelKind, level: Float) {
        levelKind = kind
        this.level = level
        levelVisible = true
        levelEndTimestampMs = 0L
    }

    override fun onGestureEnd() {
        if (levelVisible) levelEndTimestampMs = SystemClock.uptimeMillis()
    }

    /** Hides the seek indicator if no new update has come since. */
    internal fun hideSeek(timestampMs: Long) {
        if (seekTimestampMs == timestampMs) seekVisible = false
    }

    /** Hides the level indicator after the gesture ends. */
    internal fun hideLevel(timestampMs: Long) {
        if (levelEndTimestampMs == timestampMs && timestampMs != 0L) levelVisible = false
    }
}

/**
 * Overlay for seek and level feedback. Takes no touches so the
 * player underneath remains usable.
 */
@Composable
fun GestureFeedback(state: GestureFeedbackState, modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxSize()) {
        LaunchedEffect(state.seekTimestampMs) {
            val timestamp = state.seekTimestampMs
            if (state.seekVisible) {
                delay(FEEDBACK_HIDE_MS)
                state.hideSeek(timestamp)
            }
        }
        LaunchedEffect(state.levelEndTimestampMs) {
            val timestamp = state.levelEndTimestampMs
            if (timestamp != 0L) {
                delay(FEEDBACK_HIDE_MS)
                state.hideLevel(timestamp)
            }
        }

        SeekIndicator(state)

        AnimatedVisibility(
            visible = state.levelVisible && !state.holdSpeed,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            LevelIndicator(state)
        }

        AnimatedVisibility(
            visible = state.holdSpeed && !state.levelVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Text(
                text = "2×",
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
                modifier = Modifier
                    .padding(top = 24.dp)
                    .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
    }
}

@Composable
private fun BoxScope.SeekIndicator(state: GestureFeedbackState) {
    val side = state.seekSide ?: return
    val atLeft = side == GestureSide.Left
    AnimatedVisibility(
        visible = state.seekVisible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.align(
            if (atLeft) Alignment.CenterStart else Alignment.CenterEnd,
        ),
    ) {
        val shape = if (atLeft) {
            RoundedCornerShape(topEnd = 40.dp, bottomEnd = 40.dp)
        } else {
            RoundedCornerShape(topStart = 40.dp, bottomStart = 40.dp)
        }
        Box(
            modifier = Modifier
                .width(72.dp)
                .height(180.dp)
                .background(Color.Black.copy(alpha = 0.35f), shape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = (if (atLeft) "-" else "+") + state.seekSeconds + " s",
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp,
            )
        }
    }
}

@Composable
private fun LevelIndicator(state: GestureFeedbackState) {
    val kind = state.levelKind ?: return
    Column(
        modifier = Modifier
            .padding(top = 24.dp)
            .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = when (kind) {
                LevelKind.Brightness -> "Brightness"
                LevelKind.Volume -> "Volume"
                LevelKind.Zoom -> "Zoom"
            },
            color = Color.White,
            fontSize = 14.sp,
        )
        LinearProgressIndicator(
            progress = { state.level },
            color = FEEDBACK_ACCENT,
            modifier = Modifier
                .padding(top = 8.dp)
                .width(200.dp),
        )
        Text(
            text = (state.level * 100).roundToInt().toString() + " %",
            color = Color.White,
            fontSize = 12.sp,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

private const val FEEDBACK_HIDE_MS = 700L
private val FEEDBACK_ACCENT get() = Vault.Accent
