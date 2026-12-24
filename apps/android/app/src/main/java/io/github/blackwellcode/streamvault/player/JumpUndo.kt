package io.github.blackwellcode.streamvault.player

import kotlin.math.abs

/**
 * After a wide jump, remembers the starting position so that you can go back for a short time.
 * Several jumps in a row lead back to the first starting position.
 */
internal class JumpUndo {
    private var targetMs: Long? = null
    private var validUntilMs = 0L

    /** Reports a jump; the return value is the jump-back target, or null if there is nothing to undo. */
    fun onJump(fromMs: Long, toMs: Long, nowMs: Long): Long? {
        val pending = target(nowMs)
        if (abs(toMs - fromMs) >= MIN_JUMP_MS) {
            targetMs = pending ?: fromMs
            validUntilMs = nowMs + WINDOW_MS
        }
        val target = target(nowMs) ?: return null
        if (abs(toMs - target) < MIN_JUMP_MS) {
            clear()
            return null
        }
        return target
    }

    fun target(nowMs: Long): Long? = targetMs?.takeIf { nowMs < validUntilMs }

    fun remainingMs(nowMs: Long): Long = (validUntilMs - nowMs).coerceAtLeast(0L)

    fun clear() {
        targetMs = null
        validUntilMs = 0L
    }

    companion object {
        const val MIN_JUMP_MS = 60_000L
        const val WINDOW_MS = 8_000L
    }
}
