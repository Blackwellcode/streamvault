package io.github.blackwellcode.streamvault.player

/**
 * Decides after a rebuffer in a live stream whether to jump to the live edge. The player catches up small
 * lags on its own; jumping is only worthwhile when a stall cost more than [limitMs]. Viewers intentionally
 * watching further behind (more than [chosenMs]) or seeking manually stay at their position.
 */
class StallCatchUp(private val limitMs: Long = 10_000L, private val chosenMs: Long = 15_000L) {
    private var seeking = false
    private var offsetBefore: Long? = null

    /** Seeking by the user or the app: the following catch-up is not a stall. */
    fun onSeek() {
        seeking = true
        offsetBefore = null
    }

    /** Catch-up starts; [offsetMs] = distance to the live edge, null = unknown. */
    fun onBuffering(offsetMs: Long?) {
        if (!seeking && offsetBefore == null) offsetBefore = offsetMs?.takeIf { it <= chosenMs }
    }

    /** Playback ready; true if it should now jump to the live edge. */
    fun onReady(offsetMs: Long?): Boolean {
        val before = offsetBefore
        offsetBefore = null
        seeking = false
        return before != null && offsetMs != null && offsetMs - before > limitMs
    }

    fun reset() {
        seeking = false
        offsetBefore = null
    }
}
