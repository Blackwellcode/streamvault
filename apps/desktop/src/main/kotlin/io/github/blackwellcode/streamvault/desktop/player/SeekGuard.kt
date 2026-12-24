package io.github.blackwellcode.streamvault.desktop.player

import kotlin.math.abs

/**
 * After a seek, libVLC briefly still reports the old position. Until the target is reached (at most
 * until the deadline expires), such reports do not count; otherwise the timeline would jump back.
 */
internal class SeekGuard(private val clockMs: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private class Pending(val targetMs: Long, val deadlineMs: Long)

    @Volatile private var pending: Pending? = null

    fun begin(targetMs: Long, timeoutMs: Long = SEEK_TIMEOUT_MS) {
        pending = Pending(targetMs, clockMs() + timeoutMs)
    }

    fun clear() {
        pending = null
    }

    /** false: [timeMs] still comes from before the seek. */
    fun accepts(timeMs: Long): Boolean {
        val p = pending ?: return true
        if (clockMs() < p.deadlineMs && abs(timeMs - p.targetMs) > TOLERANCE_MS) return false
        pending = null
        return true
    }

    companion object {
        const val SEEK_TIMEOUT_MS = 1_500L

        /** Start at remembered position: the media must be loaded first. */
        const val START_TIMEOUT_MS = 5_000L

        /** Seeks land on the next keyframe, so never exactly. */
        const val TOLERANCE_MS = 3_000L
    }
}
