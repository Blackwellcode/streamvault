package io.github.blackwellcode.streamvault.player

/**
 * Throttles playback position uploads: at most every [INTERVAL_MS] during playback.
 * Events like pause, close, and app switch send immediately with `force = true`.
 * Pure function so the rule can be tested without a player.
 */
object ProgressThrottle {
    const val INTERVAL_MS = 15_000L

    /**
     * @param lastSentAtMs Timestamp of the last upload (ms, `elapsedRealtime`); 0 = never.
     * @param nowMs Current timestamp in ms, same clock as [lastSentAtMs].
     */
    fun shouldSend(lastSentAtMs: Long, nowMs: Long, force: Boolean): Boolean =
        force || lastSentAtMs <= 0L || nowMs - lastSentAtMs >= INTERVAL_MS
}
