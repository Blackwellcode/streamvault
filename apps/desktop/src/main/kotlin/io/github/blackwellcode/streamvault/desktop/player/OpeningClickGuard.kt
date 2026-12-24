package io.github.blackwellcode.streamvault.desktop.player

/**
 * If you double-click a card, the second click already hits the new video surface; the video would then
 * be paused right after opening. Clicks shortly after [opened] therefore do not count.
 */
internal class OpeningClickGuard(private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 }) {
    @Volatile private var openedAt: Long? = null
    private var firstClickCounted = false

    fun opened() {
        openedAt = nowMs()
    }

    /** true if the click counts with [clickCount]; a double-click only if its first click also counted. */
    fun accepts(clickCount: Int): Boolean {
        val settled = openedAt.let { it == null || nowMs() - it >= SETTLE_MS }
        if (clickCount != 2) firstClickCounted = settled
        return settled && firstClickCounted
    }

    companion object {
        /** Slightly longer than the Windows double-click time (500 ms). */
        const val SETTLE_MS = 700L
    }
}
