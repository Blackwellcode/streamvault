package io.github.blackwellcode.streamvault.data

import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong

/**
 * Schedule for live readiness polls (`/api/live/ready/<channel>`) and HLS reconnects.
 */
object LivePollSchedule {

    const val offlineAfterMs: Long = 20_000L
    const val giveUpAfterMs: Long = 90_000L

    private const val FAST_POLL_MS = 400L
    private const val MEDIUM_POLL_MS = 1_500L
    private const val SLOW_POLL_MS = 4_000L
    private const val MEDIUM_AFTER_MS = 15_000L
    private const val SLOW_AFTER_MS = 60_000L

    private const val RECONNECT_BASE_MS = 1_200.0
    private const val RECONNECT_FACTOR = 1.7
    private const val RECONNECT_MAX_MS = 15_000L

    sealed interface PollStep {
        data class Ready(val status: LiveStatus) : PollStep
        data class Wait(val delayMs: Long) : PollStep
        data object Offline : PollStep
        data object GiveUp : PollStep
    }

    /** Wait time until the next `ready` poll based on the wait time so far [elapsedMs]. */
    fun readyPollDelayMs(elapsedMs: Long): Long = when {
        elapsedMs >= SLOW_AFTER_MS -> SLOW_POLL_MS
        elapsedMs >= MEDIUM_AFTER_MS -> MEDIUM_POLL_MS
        else -> FAST_POLL_MS
    }

    /** Only treat as offline if at least [offlineAfterMs] has been waited and `twitchLive == false` applies. */
    fun shouldReportOffline(elapsedMs: Long, twitchLive: Boolean?): Boolean =
        elapsedMs >= offlineAfterMs && twitchLive == false

    /** Gives up waiting for the transcoder after [giveUpAfterMs]. */
    fun shouldGiveUp(elapsedMs: Long): Boolean = elapsedMs >= giveUpAfterMs

    /** Reconnect backoff `min(15000, 1200 * 1.7^n)` in milliseconds for attempt [attempt] (`n >= 0`). */
    fun reconnectDelayMs(attempt: Int): Long {
        val exp = attempt.coerceIn(0, 10)
        return min(RECONNECT_MAX_MS.toDouble(), RECONNECT_BASE_MS * RECONNECT_FACTOR.pow(exp)).roundToLong()
    }

    /** Combines `ready`, offline detection, timeout and the next poll wait time. */
    fun nextStep(elapsedMs: Long, status: LiveStatus): PollStep = when {
        status.ready -> PollStep.Ready(status)
        shouldReportOffline(elapsedMs, status.twitchLive) -> PollStep.Offline
        shouldGiveUp(elapsedMs) -> PollStep.GiveUp
        else -> PollStep.Wait(readyPollDelayMs(elapsedMs))
    }
}
