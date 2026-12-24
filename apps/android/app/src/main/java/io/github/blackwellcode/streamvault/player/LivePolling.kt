package io.github.blackwellcode.streamvault.player

/** Rules for the recurring live polls (keep-alive and chat poll). */
internal object LivePolling {
    /**
     * Polls run while playback is running; in the background they rest only
     * if playback is also paused.
     */
    fun pollsAllowed(playbackRunning: Boolean, foreground: Boolean): Boolean =
        playbackRunning || foreground

    /** The chat runs only while someone can see it; afterwards it catches up from the last timestamp. */
    fun chatAllowed(foreground: Boolean): Boolean = foreground
}
