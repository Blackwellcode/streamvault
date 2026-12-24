package io.github.blackwellcode.streamvault.player

/**
 * Measures how far live playback falls behind real time.
 *
 * While the picture runs smoothly, the playback position grows as fast as the clock. When playback stalls
 * (buffering, busy PC), the position stays behind and the lag grows. libVLC never catches up by itself; from
 * [limitMs] on, [sample] reports the lag so that the caller reopens the stream at the live edge.
 *
 * A pause by the user does not count: without playback, the measurement starts over afterwards.
 */
class LiveLagWatch(private val limitMs: Long = LIMIT_MS) {
    private var baseWallMs = NO_BASE
    private var basePosMs = 0L
    private var lastPosMs = 0L

    /** First position after a start or pause; measuring begins only once it moves. */
    private var armedPosMs = NO_BASE

    /** Newly opened stream: the measurement starts over with the next playback. */
    fun reset() {
        baseWallMs = NO_BASE
        armedPosMs = NO_BASE
    }

    /**
     * [nowMs] is a monotonic clock, [positionMs] the playback position, [playing] false while paused or before
     * playback has started. Returns the lag in ms once it exceeds [limitMs] (the measurement then starts over),
     * otherwise null.
     */
    fun sample(nowMs: Long, positionMs: Long, playing: Boolean): Long? {
        if (!playing) {
            reset()
            return null
        }
        if (baseWallMs == NO_BASE) {
            // libVLC often reports "playing" before the first real position: measure only once it moves,
            // otherwise the start delay would count as lag.
            if (armedPosMs == NO_BASE) armedPosMs = positionMs
            if (positionMs != armedPosMs) rebase(nowMs, positionMs)
            return null
        }
        // Timestamp jumps back (stream restarted): new base instead of an apparent lag.
        if (positionMs < lastPosMs - JUMP_TOLERANCE_MS) {
            rebase(nowMs, positionMs)
            return null
        }
        lastPosMs = positionMs
        val lag = (nowMs - baseWallMs) - (positionMs - basePosMs)
        if (lag < -JUMP_TOLERANCE_MS) {
            // libVLC jumped ahead by itself: continue measuring from here.
            rebase(nowMs, positionMs)
            return null
        }
        if (lag > limitMs) {
            reset()
            return lag
        }
        return null
    }

    private fun rebase(nowMs: Long, positionMs: Long) {
        baseWallMs = nowMs
        basePosMs = positionMs
        lastPosMs = positionMs
    }

    companion object {
        /** From this lag behind the live edge the stream is reopened. */
        const val LIMIT_MS = 10_000L
        private const val JUMP_TOLERANCE_MS = 3_000L
        private const val NO_BASE = Long.MIN_VALUE
    }
}
