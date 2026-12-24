package io.github.blackwellcode.streamvault.player

/**
 * Network error retries in the VOD player: at most [MAX_ATTEMPTS] attempts with 2/4/8 s
 * wait time. The counter only resets after [STABLE_PLAYBACK_MS] of uninterrupted playback,
 * so that a flaky stream does not reconnect endlessly.
 * Pure calculation logic with timestamps, so it stays testable without a player.
 */
internal class NetworkRetry {

    /** Attempts already made since the last stable playback. */
    private var attempts = 0

    /** Start of the stability window; null = no playback reported since the last error. */
    private var readySinceMs: Long? = null

    /** Number of attempts already made. */
    val attemptsUsed: Int get() = attempts

    /** Reports playback from [nowMs]; a running stability window does not restart. */
    fun onReady(nowMs: Long) {
        if (readySinceMs == null) readySinceMs = nowMs
    }

    /** true when playback has been running without a new error for at least [STABLE_PLAYBACK_MS]. */
    fun isStable(nowMs: Long): Boolean {
        val sinceMs = readySinceMs ?: return false
        return nowMs - sinceMs >= STABLE_PLAYBACK_MS
    }

    /**
     * Reports a network error at [nowMs] and returns the wait time until the next attempt;
     * null = [MAX_ATTEMPTS] used up, the error message should be shown.
     */
    fun onError(nowMs: Long): Long? {
        if (isStable(nowMs)) reset()
        readySinceMs = null
        val delayMs = delayMsFor(attempts) ?: return null
        attempts++
        return delayMs
    }

    /** Resets counter and stability window (manual restart, channel change, release). */
    fun reset() {
        attempts = 0
        readySinceMs = null
    }

    companion object {
        const val MAX_ATTEMPTS = 3

        /** From this duration without a new error, playback counts as stable. */
        const val STABLE_PLAYBACK_MS = 10_000L

        private val BACKOFF_MS = longArrayOf(2_000L, 4_000L, 8_000L)

        /** Wait time before attempt [attempt] (0-based); null = no attempts left. */
        fun delayMsFor(attempt: Int): Long? = BACKOFF_MS.getOrNull(attempt)
    }
}
