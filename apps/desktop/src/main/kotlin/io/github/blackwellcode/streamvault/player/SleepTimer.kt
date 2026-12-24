package io.github.blackwellcode.streamvault.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Options for the sleep timer in the player.
 */
enum class SleepTimerOption(val label: String, val durationMs: Long?) {
    Off("Off", null),
    Min15("15 minutes", 15 * 60_000L),
    Min30("30 minutes", 30 * 60_000L),
    Min60("60 minutes", 60 * 60_000L),
    EndOfVideo("End of video", null),
}

/**
 * Current state of the sleep timer for the UI.
 */
data class SleepTimerState(
    val option: SleepTimerOption = SleepTimerOption.Off,
    /** Remaining milliseconds for minute timers; null for [SleepTimerOption.Off] and [SleepTimerOption.EndOfVideo]. */
    val remainingMs: Long? = null,
    /** true during the 10-second volume fade-out after expiration. */
    val fadingOut: Boolean = false,
) {
    val isActive: Boolean get() = option != SleepTimerOption.Off

    /**
     * Short label for the control bar button (e.g. "23 min" or "End"),
     * or null when no sleep timer is active.
     */
    fun buttonLabel(): String? = when (option) {
        SleepTimerOption.Off -> null
        SleepTimerOption.EndOfVideo -> "End"
        SleepTimerOption.Min15,
        SleepTimerOption.Min30,
        SleepTimerOption.Min60 -> {
            val ms = remainingMs ?: option.durationMs ?: return null
            formatRemainingMinutes(ms)
        }
    }

    companion object {
        val Off = SleepTimerState()

        /** Rounded-up minute display (e.g. "23 min"); at least "1 min" while active. */
        fun formatRemainingMinutes(remainingMs: Long): String {
            val clamped = remainingMs.coerceAtLeast(0L)
            val minutes = ((clamped + 59_999L) / 60_000L).coerceAtLeast(1L)
            return "$minutes min"
        }
    }
}

/**
 * Minimal interface for player control so [SleepTimer] can be tested without ExoPlayer/Android.
 */
interface SleepTimerTarget {
    var volume: Float
    fun pause()
}

/**
 * Controls the sleep timer including a 10-second linear volume fade-out before pausing
 * and restoring the original volume afterward. Pure logic without Android logging.
 *
 * @param scope Owner's CoroutineScope (`viewModelScope` in production).
 * @param target Control interface for volume and pause.
 * @param clockMs Injectable monotonic clock in milliseconds.
 */
class SleepTimer(
    private val scope: CoroutineScope,
    private val target: SleepTimerTarget,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private val _state = MutableStateFlow(SleepTimerState.Off)
    val state: StateFlow<SleepTimerState> = _state.asStateFlow()

    private var job: Job? = null
    private var restoreVolume: Float? = null

    /** Sets or changes the sleep timer option; [SleepTimerOption.Off] cancels immediately. */
    fun select(option: SleepTimerOption) {
        cancel()
        when (option) {
            SleepTimerOption.Off -> Unit
            SleepTimerOption.EndOfVideo -> {
                _state.value = SleepTimerState(option = SleepTimerOption.EndOfVideo)
            }
            SleepTimerOption.Min15,
            SleepTimerOption.Min30,
            SleepTimerOption.Min60 -> {
                val durationMs = option.durationMs ?: return
                _state.value = SleepTimerState(
                    option = option,
                    remainingMs = durationMs,
                    fadingOut = false,
                )
                lateinit var newJob: Job
                newJob = scope.launch(start = CoroutineStart.LAZY) {
                    runCountdownAndFade(option, durationMs, newJob)
                }
                job = newJob
                newJob.start()
            }
        }
    }

    /** Cancels a running timer and immediately restores any lowered volume. */
    fun cancel() {
        job?.cancel()
        job = null
        restorePendingVolume()
        _state.value = SleepTimerState.Off
    }

    /** When switching to another VOD: clear "End of video", leave minute timers untouched. */
    fun resetEndOfVideo() {
        if (_state.value.option == SleepTimerOption.EndOfVideo) cancel()
    }

    /** Call from the player on `STATE_ENDED`: for "End of video", pauses after this VOD and resets. */
    fun onVideoEnded() {
        if (_state.value.option == SleepTimerOption.EndOfVideo) {
            target.pause()
            cancel()
        }
    }

    private suspend fun runCountdownAndFade(
        option: SleepTimerOption,
        durationMs: Long,
        ownJob: Job,
    ) {
        try {
            val deadlineMs = clockMs() + durationMs
            while (true) {
                val remaining = deadlineMs - clockMs()
                if (remaining <= 0L) break
                _state.value = SleepTimerState(
                    option = option,
                    remainingMs = remaining,
                    fadingOut = false,
                )
                delay(minOf(TICK_MS, remaining))
            }

            val saved = (restoreVolume ?: target.volume).coerceAtLeast(0f)
            restoreVolume = saved
            val fadeStartMs = clockMs()
            _state.value = SleepTimerState(
                option = option,
                remainingMs = 0L,
                fadingOut = true,
            )

            while (true) {
                val elapsed = (clockMs() - fadeStartMs).coerceAtLeast(0L)
                if (elapsed >= FADE_DURATION_MS) break
                target.volume = fadeVolume(saved, elapsed, FADE_DURATION_MS)
                delay(minOf(FADE_STEP_MS, FADE_DURATION_MS - elapsed))
            }

            target.volume = 0f
            target.pause()
            restorePendingVolume()
            if (job === ownJob) {
                job = null
                _state.value = SleepTimerState.Off
            }
        } finally {
            if (job === ownJob) {
                restorePendingVolume()
                job = null
                _state.value = SleepTimerState.Off
            }
        }
    }

    private fun restorePendingVolume() {
        val saved = restoreVolume ?: return
        restoreVolume = null
        target.volume = saved
    }

    companion object {
        const val TICK_MS = 1_000L
        const val FADE_DURATION_MS = 10_000L
        const val FADE_STEP_MS = 100L

        /** Linear fade from [initialVolume] down to 0 over [fadeDurationMs]. */
        fun fadeVolume(
            initialVolume: Float,
            elapsedMs: Long,
            fadeDurationMs: Long = FADE_DURATION_MS,
        ): Float {
            val clampedInitial = initialVolume.coerceAtLeast(0f)
            if (fadeDurationMs <= 0L || elapsedMs >= fadeDurationMs) return 0f
            if (elapsedMs <= 0L) return clampedInitial
            val remainingFraction = 1f - (elapsedMs.toFloat() / fadeDurationMs.toFloat())
            return (clampedInitial * remainingFraction).coerceIn(0f, clampedInitial)
        }
    }
}
