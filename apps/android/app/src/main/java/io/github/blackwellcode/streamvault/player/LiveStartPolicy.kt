package io.github.blackwellcode.streamvault.player

/**
 * Decides whether the live player may start on its own: when a stream becomes ready and when the app returns.
 * Once a player exists, its own play/pause state counts and survives every reconnect.
 */
class LiveStartPolicy {
    /** Was playback running when the app became invisible? Only then does it resume on return. */
    private var resumeOnReturn = false

    /** Left the app while the stream was still loading: do not start playing invisibly. */
    private var stopped = false

    /** Sleep timer expired while the stream was still loading. */
    private var held = false

    /** May a player that is created now start immediately? */
    val startsNewPlayer: Boolean get() = !stopped && !held

    fun onOpen() {
        stopped = false
        held = false
    }

    /** The sleep timer pauses; [hasPlayer] false = there is nothing to pause yet. */
    fun onSleepPause(hasPlayer: Boolean) {
        held = !hasPlayer
    }

    /** App invisible and playback paused; [wasPlaying] null = the stream is still loading. */
    fun onPaused(wasPlaying: Boolean?) {
        stopped = true
        resumeOnReturn = wasPlaying ?: !held
    }

    /** App invisible, but playback continues in the background. */
    fun onKeptPlaying() {
        stopped = false
        resumeOnReturn = false
    }

    /** App visible again; true = resume the existing player. */
    fun onReturn(): Boolean {
        val resume = resumeOnReturn
        stopped = false
        resumeOnReturn = false
        return resume
    }
}
